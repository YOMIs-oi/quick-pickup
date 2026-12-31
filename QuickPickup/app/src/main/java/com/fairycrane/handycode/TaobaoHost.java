package com.fairycrane.handycode;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.net.http.SslError;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Encapsulates the Taobao / Cainiao official WebView, merged dashboard projection,
 * login transition guard, error panel, and inline popup/phone-management workflow.
 */
final class TaobaoHost {
    private static final long LOGIN_THEME_GRACE_MS = 3500L;

    interface Host {
        boolean isDark();
        boolean isFullPageMode();
        boolean isSelected();
        boolean isOpened();
        boolean isActivityResumed();
        boolean isLoginRequired();
        boolean canResetSiteData();
        void onSignedInChanged(boolean signedIn);
        void onSettled();
        void onSyncIdentityBadge();
        void onUpdateNavigationEnabled();
        void onRequestLogout();
        void onRequestOpenTaobaoIdentity();
        void onBackPressed();
    }

    private final Activity activity;
    private final Host host;
    private final FrameLayout frame;
    private final PickupLoadingView transitionPanel;
    private final TextView inlineBackButton;
    private final View errorPanelView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TaobaoLoadGuard loadGuard = new TaobaoLoadGuard();
    private final Runnable deadlineRunnable = this::checkDeadline;
    private final Runnable loginFallbackRunnable = this::revealLoginFallback;

    private WebView browser;
    private WebView popupView;
    private WebView phoneAddView;
    private String combinedMarkup;
    private String combinedGateScript;
    private String officialIdentityScript;
    private String taobaoLoginChromeScript;
    private String phoneThemeScript;
    private int combineGeneration;
    private int popupGeneration;
    private int transitionGeneration;
    private long transitionStarted;
    private long lastBlockedNotice;
    private boolean combinedDisplayed;
    private boolean loadFailed;
    private boolean loginVisible;
    private boolean transitionRevealQueued;
    private boolean phoneAddPageStarted;
    private boolean popupInlineWorkflow;
    private boolean needsUpgradeCacheClear;
    private boolean needsFreshLoad;
    private volatile boolean forceRawEntry;
    private volatile boolean servedDirectCombined;

    TaobaoHost(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        boolean dark = host.isDark();

        frame = new FrameLayout(activity);
        frame.setBackgroundColor(AppTheme.bg(dark));

        errorPanelView = buildErrorPanel(dark);

        transitionPanel = new PickupLoadingView(activity, false);
        transitionPanel.setDark(dark);
        transitionPanel.setVisibility(View.GONE);
        frame.addView(transitionPanel, new FrameLayout.LayoutParams(-1, -1));

        inlineBackButton = UiStyle.label(activity, "‹ 返回", 14, AppTheme.ink(dark), true);
        inlineBackButton.setGravity(Gravity.CENTER);
        inlineBackButton.setPadding(dp(12), 0, dp(12), 0);
        inlineBackButton.setContentDescription("返回取件页");
        inlineBackButton.setBackground(UiStyle.ripplePill(activity, AppTheme.surface(dark), AppTheme.border(dark), 19, dark));
        inlineBackButton.setElevation(dp(3));
        inlineBackButton.setVisibility(View.GONE);
        inlineBackButton.setOnClickListener(v -> host.onBackPressed());
        FrameLayout.LayoutParams inlineBackLp = new FrameLayout.LayoutParams(dp(76), dp(38));
        inlineBackLp.gravity = Gravity.TOP | Gravity.START;
        inlineBackLp.setMargins(dp(12), dp(10), 0, 0);
        frame.addView(inlineBackButton, inlineBackLp);
    }

    FrameLayout view() { return frame; }
    boolean isCombinedDisplayed() { return combinedDisplayed; }
    boolean hasPopup() { return popupView != null; }
    boolean isShowingLoginOrError() { return loginVisible || loadFailed || popupView != null; }
    boolean isTransitionVisible() { return transitionPanel != null && transitionPanel.getVisibility() == View.VISIBLE; }
    void setNeedsUpgradeCacheClear(boolean needed) {
        this.needsUpgradeCacheClear = needed;
        if (needed) this.needsFreshLoad = true;
    }

    boolean hasBrowser() { return browser != null; }

    void afterThemePaint(boolean dark, Runnable painted) {
        if (browser != null) TaobaoLoginTheme.afterPaint(browser, dark, painted);
        else painted.run();
    }

    void onSignedInUpdated(boolean signedIn) {
        if (signedIn) forceRawEntry = false;
        if (combinedDisplayed && browser != null) {
            browser.evaluateJavascript("document.getElementById('hc-logout')?.toggleAttribute('hidden',"
                + !signedIn + ")", null);
        }
    }

    boolean canShowScanCode() {
        return popupView == null && combinedDisplayed && !isTransitionVisible();
    }

    void checkVisibleScanCode(ValueCallback<String> cb) {
        if (browser != null) browser.evaluateJavascript(ScanCodeVisibility.SCRIPT, cb);
        else cb.onReceiveValue("false");
    }

    void readDashboardParcels(ValueCallback<String> cb) {
        if (browser != null && combinedDisplayed) {
            browser.evaluateJavascript("(function(){try{return window.HandyCodeDashboardParcels"
                + "?window.HandyCodeDashboardParcels():null}catch(e){return null}})()", cb);
        }
    }

    void refreshParcelsForDashboard(boolean loginRequired) {
        if (browser == null && !loginRequired) {
            ensureBrowser();
        }
        if (browser != null) browser.onResume();
        if (browser != null && combinedDisplayed) {
            browser.evaluateJavascript("(function(){if(window.HandyCodeRefreshParcels)"
                + "{window.HandyCodeRefreshParcels();return true}if(window.HandyCodeRefresh)"
                + "{window.HandyCodeRefresh();return true}return false})()", null);
        }
    }

    void setDashboardMode(boolean compact) {
        if (browser != null && combinedDisplayed) {
            browser.evaluateJavascript("(function(){if(document.documentElement)"
                + "document.documentElement.toggleAttribute('data-hc-dashboard'," + compact + ");})()", null);
        }
    }

    void scrollDashboardTop() {
        if (browser != null && combinedDisplayed) {
            browser.scrollTo(0, 0);
            browser.evaluateJavascript("window.scrollTo(0,0)", null);
        }
    }

    void readIdentityExpanded(ValueCallback<String> cb) {
        if (browser != null && combinedDisplayed) {
            browser.evaluateJavascript("(function(){return !!document.querySelector('#identity-content [aria-expanded=\"true\"]')})()", cb);
        } else {
            cb.onReceiveValue("false");
        }
    }

    void collapseIdentityZoom() {
        if (browser != null && combinedDisplayed) {
            browser.evaluateJavascript("(function(){var e=document.querySelector('#identity-content [aria-expanded=\"true\"]');"
                + "if(e){e.click();return true}return false})()", null);
        }
    }

    void scrollFocusedInput() {
        final WebView web = activeInputView();
        if (web == null) return;
        web.post(() -> {
            if (activity.isFinishing() || activity.isDestroyed() || activeInputView() != web || !host.isSelected()) return;
            web.evaluateJavascript("(function(){var e=document.activeElement;if(e&&e.matches('input,textarea,[contenteditable=true]'))e.scrollIntoView({block:'center',inline:'nearest'});})()", null);
        });
    }

    private WebView activeInputView() {
        if (phoneAddView != null && phoneAddView.getVisibility() == View.VISIBLE) return phoneAddView;
        if (popupInlineWorkflow && popupView != null && popupView.getVisibility() == View.VISIBLE) return popupView;
        return combinedDisplayed ? null : browser;
    }

    void applyThemeChrome(int bg) {
        frame.setBackgroundColor(bg);
    }

    void applyThemeContent(boolean dark) {
        int bg = AppTheme.bg(dark), surface = AppTheme.surface(dark);
        frame.setBackgroundColor(bg);
        transitionPanel.setDark(dark);
        if (errorPanelView != null) {
            errorPanelView.setBackgroundColor(surface);
            TextView title = errorPanelView.findViewWithTag("error_title");
            TextView detail = errorPanelView.findViewWithTag("error_detail");
            if (title != null) title.setTextColor(AppTheme.ink(dark));
            if (detail != null) detail.setTextColor(AppTheme.muted(dark));
            Button openId = errorPanelView.findViewWithTag("error_open_identity");
            if (openId != null) {
                openId.setTextColor(AppTheme.ink(dark));
                openId.setBackground(UiStyle.background(activity, AppTheme.elevated(dark), 12));
            }
            Button resetBtn = errorPanelView.findViewWithTag("error_reset_taobao");
            if (resetBtn != null) {
                resetBtn.setTextColor(AppTheme.ink(dark));
                resetBtn.setBackground(UiStyle.background(activity, AppTheme.elevated(dark), 12));
            }
        }
        inlineBackButton.setTextColor(AppTheme.ink(dark));
        inlineBackButton.setBackground(UiStyle.ripplePill(activity, surface, AppTheme.border(dark), 19, dark));
        if (browser != null) {
            browser.setBackgroundColor(bg);
            browser.evaluateJavascript(
                "(function(d){if(document.documentElement)document.documentElement.setAttribute('data-hc-theme',d?'dark':'light');"
                + "if(typeof window.HandyCodeSetDark==='function')window.HandyCodeSetDark(d);})(" + dark + ")",
                null
            );
            TaobaoLoginTheme.apply(browser, dark);
        }
        if (popupView != null) {
            TaobaoLoginTheme.apply(popupView, dark);
            if (popupInlineWorkflow) syncInlineTheme(popupView, dark);
        }
        if (phoneAddView != null) {
            TaobaoLoginTheme.apply(phoneAddView, dark);
            if (popupInlineWorkflow) syncInlineTheme(phoneAddView, dark);
        }
    }

    void preparePreview(boolean opened) {
        if (!opened) {
            transitionPanel.setVisibility(View.VISIBLE);
            transitionPanel.setAlpha(1f);
            transitionPanel.resetGeometry();
        }
    }

    void startShimmer() {
        transitionPanel.setAnimating(host.isActivityResumed() && host.isSelected() && host.isOpened());
    }

    void stopShimmer() {
        transitionPanel.setAnimating(false);
    }

    void onTabSelected(boolean loginRequired) {
        if (combinedDisplayed && loginRequired) loadCombined();
        else ensureBrowser();
        if (browser != null) browser.onResume();
        if (transitionPanel.getVisibility() == View.VISIBLE) startShimmer();
    }

    void onTabDeselected() {
        stopShimmer();
        if (browser != null && (combinedDisplayed || loginVisible || loadFailed)) {
            browser.onPause();
        }
    }

    void ensureBrowser() {
        if (browser != null) return;
        browser = createBrowser(false);
        frame.addView(browser, 0, new FrameLayout.LayoutParams(-1, -1));
        loadCombined();
    }

    void loadCombined() {
        transitionStarted = SystemClock.elapsedRealtime();
        combineGeneration++;
        resetLoad();
        hideError();
        host.onUpdateNavigationEnabled();
        combinedMarkup = null;
        try {
            AssetManager assets = activity.getAssets();
            officialIdentityScript = WebAssets.readText(assets, "official-identity.js");
            taobaoLoginChromeScript = WebAssets.readText(assets, "taobao-login-chrome.js");
            phoneThemeScript = WebAssets.readText(assets, "phone-theme.js");
            combinedGateScript = WebAssets.readText(assets, "login-ready.js").trim();
            String rawHtml = WebAssets.readText(assets, "taobao.html");
            rawHtml = rawHtml.replace("<html lang=\"zh-CN\">", "<html lang=\"zh-CN\" data-hc-theme=\""
                + (host.isDark() ? "dark" : "light") + "\"" + (host.isFullPageMode() ? "" : " data-hc-dashboard") + ">");
            combinedMarkup = rawHtml
                .replace("@@REFRESH_CONTROLLER@@", WebAssets.readText(assets, "refresh-controller.js"))
                .replace("@@OFFICIAL_IDENTITY@@", officialIdentityScript)
                .replace("@@PICKUP_MOTION@@", WebAssets.readText(assets, "pickup-motion.js"))
                .replace("@@IDENTITY_URL@@", TextUtils.htmlEncode(UrlPolicy.TAOBAO_ENTRY))
                .replace("@@ADD_PACKAGE_URL@@", TextUtils.htmlEncode(UrlPolicy.TAOBAO_ADD_PACKAGE_ENTRY))
                .replace("@@PARCELS_URL@@", TextUtils.htmlEncode(UrlPolicy.TAOBAO_PARCELS_ENTRY))
                .replace("</body>", "<script>" + WebAssets.readText(assets, "dashboard-parcels.js") + "</script>\n</body>");
            combinedDisplayed = false;
            servedDirectCombined = false;
            showTransition();
            browser.loadUrl(UrlPolicy.TAOBAO_ENTRY);
        } catch (IOException error) {
            loadFailure(false, "无法读取本地取件页面，请重新安装应用后重试。");
        }
    }

    boolean hasSessionCookie() {
        try {
            CookieManager cm = CookieManager.getInstance();
            return UrlPolicy.hasTaobaoSessionCookie(cm.getCookie("https://pages-fast.m.taobao.com"))
                || UrlPolicy.hasTaobaoSessionCookie(cm.getCookie("https://m.taobao.com"))
                || UrlPolicy.hasTaobaoSessionCookie(cm.getCookie("https://taobao.com"));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    void updateDeadline() {
        handler.removeCallbacks(deadlineRunnable);
        long now = SystemClock.elapsedRealtime();
        if (host.isActivityResumed() && host.isSelected() && popupView == null) loadGuard.resume(now);
        else loadGuard.pause(now);
        long delay = loadGuard.delay(now);
        if (delay >= 0) handler.postDelayed(deadlineRunnable, delay);
    }

    void updateInlineBackButton() {
        boolean visible = (phoneAddView != null && phoneAddView.getVisibility() == View.VISIBLE)
            || (popupView != null && popupView.getVisibility() == View.VISIBLE);
        inlineBackButton.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) inlineBackButton.bringToFront();
    }

    boolean goBack() {
        if (popupView != null) {
            if (phoneAddView != null) closePhoneAdd(true);
            else if (popupView.canGoBack()) popupView.goBack();
            else closePopup();
            return true;
        }
        if (browser != null && browser.canGoBack()) {
            if (loadFailed) resetLoad();
            hideError();
            browser.goBack();
            return true;
        }
        return false;
    }

    void onLogoutStarted() {
        ++combineGeneration;
        ++popupGeneration;
        resetLoad();
        combinedMarkup = null;
        combinedDisplayed = false;
        servedDirectCombined = false;
        forceRawEntry = false;
        closePopup();
        if (browser != null) {
            browser.stopLoading();
            browser.setWebViewClient(new WebViewClient());
            browser.setWebChromeClient(null);
            frame.removeView(browser);
            browser.destroy();
            browser = null;
        }
        hideError();
        stopShimmer();
    }

    void onPause() {
        updateDeadline();
        stopShimmer();
        if (browser != null) browser.onPause();
        if (popupView != null) popupView.onPause();
        if (phoneAddView != null) phoneAddView.onPause();
    }

    void onResume() {
        updateDeadline();
        if (browser != null && (host.isSelected() || (!combinedDisplayed && !loginVisible && !loadFailed))) {
            browser.onResume();
        }
        if (popupView != null) popupView.onResume();
        if (phoneAddView != null) phoneAddView.onResume();
        if (transitionPanel.getVisibility() == View.VISIBLE) startShimmer();
    }

    void onDestroy() {
        stopShimmer();
        stopDeadline();
        handler.removeCallbacks(loginFallbackRunnable);
        combineGeneration++;
        popupGeneration++;
        closePopup();
        if (browser != null) {
            frame.removeView(browser);
            browser.destroy();
            browser = null;
        }
    }

    private void showTransition() {
        if (combinedMarkup == null || loadFailed) return;
        if (!loginVisible) {
            loadGuard.begin();
            updateDeadline();
        }
        transitionGeneration++;
        transitionRevealQueued = false;
        transitionPanel.animate().cancel();
        transitionPanel.stopMorph();
        if (transitionPanel.getVisibility() != View.VISIBLE) transitionPanel.resetGeometry();
        transitionPanel.setAlpha(1f);
        transitionPanel.setVisibility(View.VISIBLE);
        transitionPanel.bringToFront();
        startShimmer();
    }

    private void hideTransition(boolean fade) {
        final int token = ++transitionGeneration;
        transitionPanel.animate().cancel();
        if (!fade) {
            stopShimmer();
            transitionPanel.setVisibility(View.GONE);
            transitionPanel.setAlpha(1f);
            return;
        }
        transitionPanel.animate().alpha(0f).setDuration(PickupLoadingView.FADE_DURATION).withEndAction(() -> {
            if (token == transitionGeneration) {
                stopShimmer();
                transitionPanel.setVisibility(View.GONE);
                transitionPanel.setAlpha(1f);
            }
        }).start();
    }

    private void stopDeadline() {
        handler.removeCallbacks(deadlineRunnable);
        handler.removeCallbacks(loginFallbackRunnable);
        loadGuard.stop();
    }

    private void resetLoad() {
        stopDeadline();
        loadFailed = loginVisible = false;
    }

    private void checkDeadline() {
        if (loadGuard.delay(SystemClock.elapsedRealtime()) != 0) {
            updateDeadline();
            return;
        }
        if (loginVisible) {
            failLoad("淘宝登录页暂未加载完成",
                "请检查网络后点“重新打开网页”重试。若仍无法打开，请检查 Android System WebView 是否需要更新。重新打开会保留已有登录状态。", false);
        } else {
            failLoad("淘宝取件信息暂未加载完成",
                "官方网页暂未准备就绪，请检查网络后点“重新打开网页”重试。重新打开会保留已有登录状态。", true);
        }
    }

    private View buildErrorPanel(boolean dark) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout errorPanel = new LinearLayout(activity);
        errorPanel.setGravity(Gravity.CENTER);
        errorPanel.setOrientation(LinearLayout.VERTICAL);
        errorPanel.setPadding(dp(28), dp(24), dp(28), dp(80));
        errorPanel.setBackgroundColor(AppTheme.surface(dark));

        TextView errorTitle = UiStyle.label(activity, "", 16, AppTheme.ink(dark), true);
        errorTitle.setTag("error_title");
        errorTitle.setGravity(Gravity.CENTER);
        errorPanel.addView(errorTitle, UiStyle.size(activity, -1, -2));

        TextView errorDetail = UiStyle.label(activity, "", 12, AppTheme.muted(dark), false);
        errorDetail.setTag("error_detail");
        errorDetail.setPadding(0, dp(16), 0, dp(24));
        errorDetail.setGravity(Gravity.CENTER);
        errorDetail.setLineSpacing(dp(5), 1f);
        errorPanel.addView(errorDetail, UiStyle.size(activity, -1, -2));

        Button openIdentity = actionButton("打开淘宝身份码", false, dark);
        openIdentity.setTag("error_open_identity");
        openIdentity.setVisibility(View.GONE);
        openIdentity.setOnClickListener(v -> host.onRequestOpenTaobaoIdentity());
        LinearLayout.LayoutParams actionSize = UiStyle.size(activity, -1, 48);
        actionSize.bottomMargin = dp(10);
        errorPanel.addView(openIdentity, actionSize);

        Button retry = actionButton("重新打开网页", true, dark);
        retry.setOnClickListener(v -> reload());
        errorPanel.addView(retry, UiStyle.size(activity, -1, 48));

        Button resetTaobao = actionButton("清除淘宝缓存并重新登录", false, dark);
        resetTaobao.setTag("error_reset_taobao");
        resetTaobao.setVisibility(View.GONE);
        resetTaobao.setOnClickListener(v -> confirmResetSiteData());
        LinearLayout.LayoutParams resetSize = UiStyle.size(activity, -1, 48);
        resetSize.topMargin = dp(10);
        errorPanel.addView(resetTaobao, resetSize);

        scroll.addView(errorPanel);
        scroll.setTag("error_overlay");
        scroll.setVisibility(View.GONE);
        frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        return errorPanel;
    }

    private Button actionButton(String text, boolean primary, boolean dark) {
        Button view = new Button(activity);
        view.setText(text);
        view.setAllCaps(false);
        view.setTextSize(14);
        view.setTextColor(primary ? Color.WHITE : AppTheme.ink(dark));
        view.setBackground(UiStyle.background(activity, primary ? AppTheme.ACCENT : AppTheme.elevated(dark), 12));
        view.setMinHeight(0);
        view.setMinimumHeight(0);
        view.setPadding(dp(10), 0, dp(10), 0);
        return view;
    }

    private void waitForMergedPresentation(WebView view, final int generation) {
        if (activity.isFinishing() || activity.isDestroyed() || generation != combineGeneration || browser != view || combinedMarkup == null) return;
        String ready = "(function(){var a=document.getElementById('identity-content'),b=document.getElementById('parcels-content');"
            + "if(!a||!b||!window.HandyPickupMotion)return null;"
            + "var r=!!(a.dataset.ready&&b.dataset.ready);if(r){HandyPickupMotion.cancel(a);HandyPickupMotion.cancel(b);}"
            + "return {width:innerWidth,identity:a.getBoundingClientRect().height,parcels:b.getBoundingClientRect().height,"
            + "heading:document.querySelector('.hc-heading').getBoundingClientRect().height,ready:r,"
            + "settled:HandyPickupMotion.isSettled(a)&&HandyPickupMotion.isSettled(b)};})()";
        view.evaluateJavascript(ready, complete -> {
            if (generation != combineGeneration || browser != view || activity.isFinishing() || activity.isDestroyed()) return;
            boolean readyCards = false;
            try {
                JSONObject geometry = new JSONObject(complete);
                readyCards = geometry.getBoolean("ready");
                if (!transitionRevealQueued && transitionPanel.getVisibility() == View.VISIBLE
                        && (readyCards && geometry.optBoolean("settled") || SystemClock.elapsedRealtime() - transitionStarted >= 12000)) {
                    final int token = transitionGeneration;
                    transitionRevealQueued = true;
                    view.postVisualStateCallback(generation, new WebView.VisualStateCallback() {
                        @Override public void onComplete(long requestId) {
                            if (generation != combineGeneration || browser != view || token != transitionGeneration
                                    || activity.isFinishing() || activity.isDestroyed()) return;
                            if (!host.isSelected()) {
                                stopDeadline();
                                hideTransition(false);
                                view.onPause();
                                host.onSettled();
                                return;
                            }
                            transitionPanel.morphTo((float) geometry.optDouble("width"), (float) geometry.optDouble("identity"),
                                (float) geometry.optDouble("parcels"), (float) geometry.optDouble("heading"), () -> {
                                    if (generation == combineGeneration && browser == view && token == transitionGeneration) {
                                        hideTransition(true);
                                        host.onSettled();
                                    }
                                });
                        }
                    });
                }
            } catch (JSONException ignored) {}
            if (transitionRevealQueued || SystemClock.elapsedRealtime() - transitionStarted >= 12000) {
                stopDeadline();
                if (!transitionRevealQueued && transitionPanel.getVisibility() == View.VISIBLE) {
                    hideTransition(host.isSelected());
                    if (!host.isSelected()) view.onPause();
                    host.onSettled();
                }
            } else {
                view.postDelayed(() -> waitForMergedPresentation(view, generation), 60);
            }
        });
    }

    private boolean sameIdentityPage(String url) {
        return UrlPolicy.isTaobaoIdentityEntry(url);
    }

    private void renderCombined(WebView view, String url) {
        if (view != browser || loadFailed || combinedDisplayed || combinedMarkup == null
                || combinedGateScript == null || !UrlPolicy.isAllowed(url)) return;
        waitForOfficialIdentity(view, ++combineGeneration);
    }

    private void waitForOfficialIdentity(WebView view, final int generation) {
        if (activity.isFinishing() || activity.isDestroyed() || generation != combineGeneration
                || browser != view || combinedMarkup == null || !UrlPolicy.isAllowed(view.getUrl())) return;
        if (sameIdentityPage(view.getUrl())) {
            applyCombined(view, generation);
            return;
        }
        view.evaluateJavascript(officialIdentityScript + "\n" + combinedGateScript, ready -> {
            if (generation != combineGeneration || browser != view || activity.isFinishing() || activity.isDestroyed()) return;
            if ("true".equals(ready) && sameIdentityPage(view.getUrl())) applyCombined(view, generation);
            else retryOfficialIdentity(view, generation, false);
        });
    }

    private void applyCombined(WebView view, final int generation) {
        if (combinedMarkup == null || !sameIdentityPage(view.getUrl())) return;
        if (needsFreshLoad) {
            needsFreshLoad = false;
            view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
        }
        String script = officialIdentityScript + "\n(function(){if(document.getElementById('handycode-merged'))return true;"
            + "if(!(" + combinedGateScript + "))return false;"
            + "document.open();document.write(" + JSONObject.quote(combinedMarkup) + ");document.close();"
            + "if(typeof window.HandyCodeSetDark==='function')window.HandyCodeSetDark(" + host.isDark() + ");"
            + "if(document.documentElement)document.documentElement.toggleAttribute('data-hc-dashboard',"
            + (!host.isFullPageMode()) + ");"
            + "return true;})()";
        view.evaluateJavascript(script, result -> {
            if (generation != combineGeneration || browser != view || activity.isFinishing() || activity.isDestroyed()) return;
            combinedDisplayed = "true".equals(result);
            if (combinedDisplayed) {
                host.onSignedInChanged(true);
                waitForMergedPresentation(view, generation);
            } else {
                retryOfficialIdentity(view, generation, false);
            }
        });
    }

    private void prewarmParcels(WebView view) {
        view.evaluateJavascript("(function(){if(document.getElementById('hc-parcels-prefetch')||!document.head)return;"
            + "var l=document.createElement('link');l.id='hc-parcels-prefetch';l.rel='prefetch';"
            + "l.href=" + JSONObject.quote(UrlPolicy.TAOBAO_PARCELS_ENTRY) + ";document.head.appendChild(l);})()", null);
    }

    private void refreshAfterLogin() {
        final WebView view = browser;
        final int generation = combineGeneration;
        view.evaluateJavascript("(function(){if(typeof window.HandyCodeRefresh==='function'){window.HandyCodeRefresh();return true;}return false;})()", handled -> {
            if (view != browser || generation != combineGeneration || activity.isFinishing() || activity.isDestroyed()) return;
            if (!"true".equals(handled)) loadCombined();
        });
    }

    private WebView createBrowser(boolean popup) {
        WebView web = new WebView(activity);
        web.setBackgroundColor(AppTheme.bg(host.isDark()));
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setTextZoom(100);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setSafeBrowsingEnabled(true);
        if (!popup && needsUpgradeCacheClear) {
            web.clearCache(true);
            needsUpgradeCacheClear = false;
        }
        if (!popup && needsFreshLoad) {
            settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        }
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        TaobaoLoginTheme.apply(web, host.isDark());
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (popup || view != browser) return null;
                String url = request.getUrl().toString();
                if (request.isForMainFrame()) {
                    if (!host.isLoginRequired() && !forceRawEntry && !needsFreshLoad
                            && combinedMarkup != null && "GET".equals(request.getMethod())
                            && UrlPolicy.isTaobaoIdentityEntry(url)
                            && hasSessionCookie()) {
                        servedDirectCombined = true;
                        Map<String, String> headers = new HashMap<>();
                        headers.put("Cache-Control", "no-store");
                        return new WebResourceResponse("text/html", "UTF-8", 200, "OK", headers,
                            new ByteArrayInputStream(combinedMarkup.getBytes(StandardCharsets.UTF_8)));
                    }
                    servedDirectCombined = false;
                } else if (servedDirectCombined && !forceRawEntry) {
                    Map<String, String> reqHeaders = request.getRequestHeaders();
                    String dest = reqHeaders != null ? reqHeaders.get("Sec-Fetch-Dest") : null;
                    String accept = reqHeaders != null ? reqHeaders.get("Accept") : null;
                    boolean docRequest = "iframe".equalsIgnoreCase(dest) || (accept != null && accept.contains("text/html"));
                    if (docRequest && UrlPolicy.isTaobaoAuthUrl(url)) {
                        view.post(() -> fallbackToRawEntry(view));
                    }
                }
                return null;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (UrlPolicy.LOCAL_LOGOUT_ACTION.equals(request.getUrl().toString())) {
                    if (request.isForMainFrame() && request.hasGesture() && view == browser && combinedDisplayed) {
                        view.post(() -> { if (view == browser && combinedDisplayed) host.onRequestLogout(); });
                    }
                    return true;
                }
                if (request.isForMainFrame() && rejectPhoneAddNavigation(view, request.getUrl().toString())) return true;
                if (UrlPolicy.isAllowed(request.getUrl().toString())) return false;
                if (request.isForMainFrame()) blockedNavigation();
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (UrlPolicy.LOCAL_LOGOUT_ACTION.equals(url)) return true;
                if (rejectPhoneAddNavigation(view, url)) return true;
                if (UrlPolicy.isAllowed(url)) return false;
                blockedNavigation();
                return true;
            }
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                TaobaoLoginTheme.pageStarted(view);
                if ("about:blank".equals(url) && popup) return;
                if (rejectPhoneAddNavigation(view, url)) { view.stopLoading(); return; }
                if (!UrlPolicy.isAllowed(url)) {
                    view.stopLoading();
                    blockedNavigation();
                    return;
                }
                if (view == phoneAddView) {
                    phoneAddPageStarted = true;
                } else if (!popup) {
                    if (view != browser || loadFailed) return;
                    combinedDisplayed = false;
                    combineGeneration++;
                    loginVisible = false;
                    handler.removeCallbacks(loginFallbackRunnable);
                    host.onUpdateNavigationEnabled();
                    if (combinedMarkup != null) showTransition();
                } else {
                    popupGeneration++;
                    if (popupView == view) {
                        popupInlineWorkflow = UrlPolicy.isTaobaoPhonePage(url) || UrlPolicy.isTaobaoAddPackagePage(url);
                    }
                }
            }
            @Override public void onPageFinished(WebView view, String url) {
                CookieManager.getInstance().flush();
                if (!popup && needsFreshLoad) {
                    needsFreshLoad = false;
                    view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
                }
                TaobaoLoginTheme.apply(view, host.isDark());
                prepareInlinePage(view, url);
                if (popup && !popupInlineWorkflow) installPresentationObserver(view);
                if (!popup) {
                    installPresentationObserver(view);
                    if (!loadFailed && UrlPolicy.isTaobaoAuthUrl(url)) revealOfficialLogin(view);
                    else renderCombined(view, url);
                } else {
                    waitForPopupIdentity(view, ++popupGeneration);
                }
            }
            @Override public void onPageCommitVisible(WebView view, String url) {
                if (!popup && needsFreshLoad) {
                    needsFreshLoad = false;
                    view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
                }
                TaobaoLoginTheme.apply(view, host.isDark());
                prepareInlinePage(view, url);
                if (!popup || !popupInlineWorkflow) installPresentationObserver(view);
                if (!popup && !loadFailed) {
                    if (UrlPolicy.isTaobaoAuthUrl(url)) revealOfficialLogin(view);
                    else if (!combinedDisplayed && !loginVisible) {
                        if (!servedDirectCombined && sameIdentityPage(url)) prewarmParcels(view);
                        renderCombined(view, url);
                    }
                }
            }
            @Override public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                if (combinedMarkup != null) {
                    if (popup) waitForPopupIdentity(view, ++popupGeneration);
                    else if (!combinedDisplayed) renderCombined(view, url);
                }
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) loadFailure(popup, "请检查网络后重试，或稍后重新打开网页。");
            }
            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (request.isForMainFrame()) loadFailure(popup, "官方页面返回 HTTP " + response.getStatusCode() + "，请稍后重试。");
            }
            @Override public void onReceivedSslError(WebView view, SslErrorHandler sslHandler, SslError error) {
                sslHandler.cancel();
                loadFailure(popup, "页面的安全连接验证失败。请检查手机日期、网络或稍后重试。");
            }
            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                view.post(() -> recoverBrowser(view, popup));
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage message) {
                if (TaobaoLoginTheme.acceptReady(web, message)) {
                    if (!popup && loginVisible) revealOfficialLogin(web);
                    return true;
                }
                String value = message.message();
                if ((popup ? popupView != web || popupInlineWorkflow : browser != web) || combinedMarkup == null
                        || value == null || !value.startsWith("__HANDYCODE_PHASE__:")) return false;
                String phase = value.substring("__HANDYCODE_PHASE__:".length());
                if (popup) {
                    if ("login".equals(phase)) host.onSignedInChanged(false);
                    else if ("ready".equals(phase) || "merged".equals(phase)) host.onSignedInChanged(true);
                } else if (!loadFailed) {
                    if ("login".equals(phase)) {
                        if (servedDirectCombined && !forceRawEntry) fallbackToRawEntry(web);
                        else revealOfficialLogin(web);
                    } else if (!combinedDisplayed && ("loading".equals(phase) || "identity-loading".equals(phase)
                            || "ready".equals(phase))) {
                        loginVisible = false;
                        if ("ready".equals(phase)) host.onSignedInChanged(true);
                        showTransition();
                        if ("ready".equals(phase)) renderCombined(web, web.getUrl());
                    } else if ("merged".equals(phase) && !combinedDisplayed) {
                        combinedDisplayed = true;
                        host.onSignedInChanged(true);
                        waitForMergedPresentation(web, combineGeneration);
                    }
                }
                return true;
            }
            @Override public boolean onCreateWindow(WebView view, boolean dialog, boolean userGesture, Message message) {
                if (!userGesture) return false;
                if (popup) {
                    if (view != popupView || !popupInlineWorkflow || phoneAddView != null
                            || !UrlPolicy.isTaobaoPhonePage(view.getUrl())) return false;
                    openPhoneAdd(message);
                    return true;
                }
                if (popupView != null) return false;
                openPopup(message);
                return true;
            }
            @Override public void onCloseWindow(WebView window) {
                if (window == phoneAddView) closePhoneAdd(true);
                else if (window == popupView) closePopup();
            }
            @Override public void onPermissionRequest(PermissionRequest request) { request.deny(); }
        });
        return web;
    }

    private void openPopup(Message message) {
        popupInlineWorkflow = false;
        popupView = createBrowser(true);
        popupView.setVisibility(View.INVISIBLE);
        frame.addView(popupView, new FrameLayout.LayoutParams(-1, -1));
        updateDeadline();
        attachPopup(message, popupView);
    }

    private void prepareInlinePage(WebView view, String url) {
        if ((view != popupView && view != phoneAddView) || !UrlPolicy.isAllowed(url)) return;
        if (!UrlPolicy.isTaobaoPhonePage(url) && !UrlPolicy.isTaobaoAddPhonePage(url) && !UrlPolicy.isTaobaoAddPackagePage(url)) {
            revealInlinePage(view);
            return;
        }
        view.evaluateJavascript(phoneThemeScript + "\nHandyCodePhoneTheme.setDark(" + host.isDark() + ");"
            + "(function(){if(document.getElementById('hc-phone-spacing'))return;"
            + "var style=document.createElement('style');style.id='hc-phone-spacing';"
            + "style.textContent=\"#quick-menu-container:empty,#quick-menu-container:empty + div[class^='space--']{display:none!important}\";"
            + "(document.head||document.documentElement).appendChild(style);})()", ignored -> {
                if (url.equals(view.getUrl())) revealInlinePage(view);
            });
    }

    private void syncInlineTheme(WebView view, boolean dark) {
        if (view == null || phoneThemeScript == null) return;
        view.setBackgroundColor(AppTheme.bg(dark));
        view.evaluateJavascript(phoneThemeScript + "\nHandyCodePhoneTheme.setDark(" + dark + ");", null);
    }

    private void revealInlinePage(WebView view) {
        if (view == phoneAddView && phoneAddPageStarted) {
            popupView.setVisibility(View.INVISIBLE);
        } else if (view != popupView || phoneAddView != null && phoneAddView.getVisibility() == View.VISIBLE) {
            return;
        }
        if (browser != null) browser.setVisibility(View.INVISIBLE);
        view.setVisibility(View.VISIBLE);
        updateInlineBackButton();
    }

    private void closePopup() {
        if (popupView == null) return;
        popupGeneration++;
        final boolean inlineWorkflow = popupInlineWorkflow;
        closePhoneAdd(false);
        WebView closed = popupView;
        popupView = null;
        popupInlineWorkflow = false;
        closed.stopLoading();
        ((ViewGroup) closed.getParent()).removeView(closed);
        closed.destroy();
        updateInlineBackButton();
        updateDeadline();
        if (browser != null) browser.setVisibility(View.VISIBLE);
        if (browser != null && combinedMarkup != null && !loadFailed) {
            final WebView parent = browser;
            final int generation = combineGeneration;
            CookieManager.getInstance().flush();
            parent.postDelayed(() -> {
                if (activity.isFinishing() || activity.isDestroyed() || browser != parent
                        || generation != combineGeneration || popupView != null) return;
                if (inlineWorkflow && combinedDisplayed) parent.evaluateJavascript("window.HandyCodeRefreshParcels?.()", null);
                else if (combinedDisplayed) refreshAfterLogin();
                else parent.loadUrl(UrlPolicy.TAOBAO_ENTRY);
            }, 300);
        }
    }

    private void openPhoneAdd(Message message) {
        phoneAddView = createBrowser(true);
        phoneAddView.setVisibility(View.INVISIBLE);
        frame.addView(phoneAddView, new FrameLayout.LayoutParams(-1, -1));
        attachPopup(message, phoneAddView);
    }

    private boolean rejectPhoneAddNavigation(WebView view, String url) {
        if (view != phoneAddView || phoneAddPageStarted || UrlPolicy.isTaobaoAddPhonePage(url)) return false;
        view.post(() -> { if (view == phoneAddView) closePhoneAdd(false); });
        return true;
    }

    private void closePhoneAdd(boolean reloadManager) {
        WebView child = phoneAddView;
        if (child == null) return;
        phoneAddView = null;
        boolean opened = phoneAddPageStarted;
        phoneAddPageStarted = false;
        child.stopLoading();
        ((ViewGroup) child.getParent()).removeView(child);
        child.destroy();
        popupView.setVisibility(View.VISIBLE);
        updateInlineBackButton();
        if (opened && reloadManager) {
            CookieManager.getInstance().flush();
            popupView.reload();
        }
    }

    private static void attachPopup(Message message, WebView view) {
        WebView.WebViewTransport transport = (WebView.WebViewTransport) message.obj;
        transport.setWebView(view);
        message.sendToTarget();
    }

    private void waitForPopupIdentity(WebView view, final int generation) {
        if (activity.isFinishing() || activity.isDestroyed() || generation != popupGeneration || popupView != view
                || popupInlineWorkflow || combinedMarkup == null || combinedGateScript == null || !UrlPolicy.isAllowed(view.getUrl())) return;
        view.evaluateJavascript(officialIdentityScript + "\n" + combinedGateScript, ready -> {
            if (generation != popupGeneration || popupView != view || activity.isFinishing() || activity.isDestroyed()) return;
            if ("true".equals(ready) && sameIdentityPage(view.getUrl())) {
                CookieManager.getInstance().flush();
                closePopup();
            } else {
                retryOfficialIdentity(view, generation, true);
            }
        });
    }

    private void retryOfficialIdentity(WebView view, final int generation, boolean popup) {
        Runnable next = () -> {
            if (popup) waitForPopupIdentity(view, generation);
            else waitForOfficialIdentity(view, generation);
        };
        if (UrlPolicy.isAllowed(view.getUrl()) && officialIdentityScript != null) {
            view.evaluateJavascript(officialIdentityScript + "\nHandyCodeOfficialIdentity.recover(document,Date.now())",
                status -> {
                    if (popup ? generation != popupGeneration || view != popupView
                            : generation != combineGeneration || view != browser || combinedDisplayed) return;
                    if (!popup && "\"login\"".equals(status)) revealOfficialLogin(view);
                    view.postDelayed(next, 180);
                });
        } else {
            view.postDelayed(next, 180);
        }
    }

    private void installPresentationObserver(WebView view) {
        if (combinedMarkup == null || officialIdentityScript == null || !UrlPolicy.isAllowed(view.getUrl())) return;
        view.evaluateJavascript(taobaoLoginChromeScript + "\n" + officialIdentityScript + "\nHandyCodeOfficialIdentity.watch(document)", null);
    }

    private void fallbackToRawEntry(WebView view) {
        if (browser != view || !servedDirectCombined || forceRawEntry || activity.isFinishing() || activity.isDestroyed()) return;
        servedDirectCombined = false;
        forceRawEntry = true;
        host.onSignedInChanged(false);
        loadCombined();
    }

    private void revealOfficialLogin(WebView view) {
        if (browser != view || loadFailed) return;
        if (servedDirectCombined && !forceRawEntry) {
            fallbackToRawEntry(view);
            return;
        }
        if (!loginVisible) {
            loginVisible = true;
            host.onSignedInChanged(false);
            handler.removeCallbacks(loginFallbackRunnable);
            handler.postDelayed(loginFallbackRunnable, LOGIN_THEME_GRACE_MS);
        }
        if (!TaobaoLoginTheme.ready(view)) return;
        commitRevealOfficialLogin(view);
    }

    private void revealLoginFallback() {
        final WebView view = browser;
        if (activity.isFinishing() || activity.isDestroyed() || view == null || !loginVisible || loadFailed
                || combinedDisplayed || !UrlPolicy.isAllowed(view.getUrl())) return;
        commitRevealOfficialLogin(view);
    }

    private void commitRevealOfficialLogin(WebView view) {
        if (browser != view || loadFailed || combinedDisplayed) return;
        handler.removeCallbacks(loginFallbackRunnable);
        if (transitionPanel.getVisibility() != View.VISIBLE) {
            stopDeadline();
            return;
        }
        final int expected = combineGeneration;
        if (taobaoLoginChromeScript == null) {
            stopDeadline();
            hideTransition(false);
            return;
        }
        view.evaluateJavascript(taobaoLoginChromeScript, ignored -> {
            if (browser != view || expected != combineGeneration || activity.isFinishing() || activity.isDestroyed()) return;
            view.postVisualStateCallback(expected, new WebView.VisualStateCallback() {
                @Override public void onComplete(long requestId) {
                    if (browser == view && expected == combineGeneration && loginVisible
                            && !loadFailed && !combinedDisplayed && !activity.isFinishing() && !activity.isDestroyed()) {
                        stopDeadline();
                        hideTransition(false);
                        host.onSyncIdentityBadge();
                        if (!host.isSelected()) view.onPause();
                        host.onSettled();
                    }
                }
            });
        });
    }

    private void loadFailure(boolean popup, String description) {
        if (popup) {
            new AlertDialog.Builder(activity).setTitle("登录网页暂时无法打开")
                .setMessage(description).setPositiveButton("知道了", null).show();
        } else {
            failLoad("网页暂时无法打开", description, false);
        }
    }

    private void failLoad(String title, String detail, boolean offerIdentityLink) {
        if (loadFailed) return;
        loadFailed = true;
        loginVisible = false;
        combineGeneration++;
        stopDeadline();
        hideTransition(false);
        showError(title, detail, offerIdentityLink);
        host.onSyncIdentityBadge();
        host.onUpdateNavigationEnabled();
        if (!host.isSelected() && browser != null) browser.onPause();
        host.onSettled();
    }

    private void recoverBrowser(WebView view, boolean popup) {
        if (popup) {
            if (view == popupView || view == phoneAddView) closePopup();
            return;
        }
        if (browser != view) return;
        failLoad("网页组件已停止", "点击“重新打开网页”即可恢复。", false);
        frame.removeView(view);
        view.destroy();
        browser = null;
    }

    private void blockedNavigation() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastBlockedNotice < 2500) return;
        lastBlockedNotice = now;
        new AlertDialog.Builder(activity).setTitle("无法打开此链接")
            .setMessage("此网页链接需要其他应用，或不在淘宝官方网页范围内。")
            .setPositiveButton("留在当前页面", null).show();
    }

    private void hideError() {
        View overlay = frame.findViewWithTag("error_overlay");
        if (overlay != null) overlay.setVisibility(View.GONE);
    }

    private void showError(String title, String detail, boolean offerIdentityLink) {
        ((TextView) frame.findViewWithTag("error_title")).setText(title);
        ((TextView) frame.findViewWithTag("error_detail")).setText(detail);
        frame.findViewWithTag("error_open_identity").setVisibility(offerIdentityLink ? View.VISIBLE : View.GONE);
        View resetButton = frame.findViewWithTag("error_reset_taobao");
        if (resetButton != null) resetButton.setVisibility(SiteDataClearer.isSupported() ? View.VISIBLE : View.GONE);
        View overlay = frame.findViewWithTag("error_overlay");
        overlay.setVisibility(View.VISIBLE);
        overlay.bringToFront();
    }

    private void confirmResetSiteData() {
        if (!SiteDataClearer.isSupported()) {
            Toast.makeText(activity, "请先更新 Android System WebView / Chrome", Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(activity)
            .setTitle("重置淘宝登录态？")
            .setMessage("只清除应用内淘宝和菜鸟的站点缓存与登录态，不影响拼多多和京东。清除后将自动重新加载淘宝页面。")
            .setNegativeButton("取消", null)
            .setPositiveButton("清除并重试", (d, w) -> resetSiteData())
            .show();
    }

    private void resetSiteData() {
        if (!host.canResetSiteData()) return;
        needsFreshLoad = true;
        if (browser != null) browser.clearCache(true);
        SiteDataClearer.start(1);
    }

    private void reload() {
        hideError();
        needsFreshLoad = true;
        if (browser != null) {
            browser.stopLoading();
            browser.clearCache(true);
            browser.setWebViewClient(new WebViewClient());
            browser.setWebChromeClient(null);
            frame.removeView(browser);
            browser.destroy();
            browser = null;
        }
        ensureBrowser();
    }

    private int dp(int value) { return UiStyle.dp(activity, value); }
}
