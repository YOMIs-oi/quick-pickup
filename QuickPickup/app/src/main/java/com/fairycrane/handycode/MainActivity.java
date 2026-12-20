package com.fairycrane.handycode;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;

public final class MainActivity extends Activity {
    private static final String PDD_PACKAGE = "com.xunmeng.pinduoduo";
    private static final String TAOBAO_PACKAGE = "com.taobao.taobao";
    private static final int TAB_CAINIAO = 0, TAB_TAOBAO = 1, TAB_PDD = 2, TAB_JD = 3, PAGE_COUNT = 4;
    private static final String[] TAB_KEYS = {"cainiao", "taobao", "pinduoduo", "jd"};
    private static final String[] TAB_NAMES = {"菜鸟", "淘宝", "拼多多", "京东"};
    private static final String PREF_UI = "ui_state", KEY_LAST_TAB = "last_tab", KEY_THEME_MODE = "theme_mode";
    private static final String KEY_TAOBAO_LOGIN_REQUIRED = "taobao_login_required";
    private static final String KEY_APP_VERSION_CODE = "app_version_code", KEY_APP_UPDATE_TIME = "app_update_time";
    private static final long LOGIN_THEME_GRACE_MS = 3500L;
    private static final String EXTRA_OPEN_MY_CODES = "open_my_codes";
    private static final int DASHBOARD_IDENTITY_DP = 276;

    private final android.os.Handler scanHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean scanBright;
    private float previousBrightness;
    private int scanGeneration;
    private final Runnable scanWatch = this::checkScanBrightness;

    private void setScanBrightness(boolean enabled) {
        if (scanBright == enabled) return;
        android.view.WindowManager.LayoutParams attrs = getWindow().getAttributes();
        if (enabled) previousBrightness = attrs.screenBrightness;
        attrs.screenBrightness = enabled ? 1f : previousBrightness;
        scanBright = enabled;
        getWindow().setAttributes(attrs);
    }

    private boolean canShowScanCode() {
        return activityResumed && switchMotion != null && hasWindowFocus() && !pageDragging && switchAnimation == null
            && Math.abs(switchMotion.position() - selected) < 0.001f
            && popupView == null && !SiteDataClearer.isBusy()
            && (selected == TAB_CAINIAO || selected == TAB_PDD || selected == TAB_JD || (selected == TAB_TAOBAO && combinedDisplayed
                && transitionPanel != null && transitionPanel.getVisibility() != View.VISIBLE));
    }

    private void checkScanBrightness() {
        scanHandler.removeCallbacks(scanWatch);
        final int generation = ++scanGeneration;
        final int page = selected;
        if (!canShowScanCode()) {
            setScanBrightness(false);
            if (activityResumed) scanHandler.postDelayed(scanWatch, 500);
            return;
        }
        android.webkit.ValueCallback<String> callback = value -> {
            if (generation != scanGeneration) return;
            setScanBrightness(page == selected && canShowScanCode() && "true".equals(value));
            if (activityResumed) scanHandler.postDelayed(scanWatch, 500);
        };
        if (page == TAB_PDD) pddPage.checkVisibleScanCode(callback);
        else if (page == TAB_CAINIAO) cainiaoPage.checkVisibleScanCode(callback);
        else if (page == TAB_JD) jdPage.checkVisibleScanCode(callback);
        else if (browser != null) browser.evaluateJavascript(ScanCodeVisibility.SCRIPT, callback);
        else callback.onReceiveValue("false");
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) { ++scanGeneration; setScanBrightness(false); }
        if (activityResumed) { scanHandler.removeCallbacks(scanWatch); scanHandler.post(scanWatch); }
    }

    private WebView browser;
    private final Button[] navigation = new Button[PAGE_COUNT];
    private FrameLayout browserFrame, pinduoduoFrame;
    private PddPage pddPage;
    private JdPage jdPage;
    private CainiaoPage cainiaoPage;
    private String combinedMarkup;
    private String combinedGateScript;
    private String officialIdentityScript;
    private String taobaoLoginChromeScript;
    private String phoneThemeScript;
    private int combineGeneration;
    private int popupGeneration;
    private boolean combinedDisplayed;
    private final Handler taobaoHandler = new Handler(Looper.getMainLooper());
    private final TaobaoLoadGuard taobaoLoad = new TaobaoLoadGuard();
    private final Runnable taobaoDeadline = this::checkTaobaoDeadline;
    private final Runnable taobaoLoginFallback = this::revealTaobaoLoginFallback;
    private boolean taobaoLoadFailed, taobaoLoginVisible;
    private boolean needsUpgradeCacheClear, needsFreshTaobaoLoad;
    private int selected = 0;
    private int themeMode;
    private float chromeLight;
    private ThemeTransition themeTransition;
    private boolean themePreview;
    private FrameLayout activityContainer;
    private LinearLayout rootLayout;
    private LinearLayout headerLayout;
    private View headerDivider;
    private SwipeFrameLayout viewport;
    private View[] platformPages;
    private LiquidGlassBar bottomBar;
    private FrameLayout titleViewport;
    private final View[] titleRows = new View[PAGE_COUNT];
    private final TextView[] titleLabels = new TextView[PAGE_COUNT];
    private GlassThemeSwitch themeButton;
    private TextView myCodesButton;
    private TextView inlineBackButton;
    private FrameLayout identityFrame;
    private LinearLayout identityBadge;
    private ImageView identityBadgeIcon;
    private TextView identityBadgeLabel, brandTitle, fullPageToggle, dashboardTitle, dashboardCountBadge, dashboardSummary, dashboardRefresh, dashboardAdd;
    private FrameLayout dashboardSwitchDock;
    private LinearLayout dashboardSwitchRow, dashboardPanel, parcelList;
    private ScrollView parcelScroll;
    private final LinearLayout[] platformTabItems = new LinearLayout[PAGE_COUNT];
    private final ImageView[] platformTabIcons = new ImageView[PAGE_COUNT];
    private final TextView[] platformTabLabels = new TextView[PAGE_COUNT];
    private final int[] platformIcons = {R.drawable.ic_cainiao_official, R.drawable.ic_taobao, R.drawable.ic_pinduoduo, R.drawable.ic_jd};
    private final java.util.Map<String, java.util.List<PickupEntry>> parcelSnapshots = new java.util.LinkedHashMap<>();
    private final Handler parcelHandler = new Handler(Looper.getMainLooper());
    private final Runnable parcelPoll = this::pollParcels;
    private final Runnable zoomPoll = this::pollIdentityZoom;
    private final Runnable initialLoadTimer = this::markInitialLoadSettled;
    private final Runnable refreshIndicatorReset = this::resetRefreshIndicator;
    private boolean parcelPolling, fullPageMode, zoomPolling, zoomCheckPending, zoomExpanded;
    private boolean initialLoadSettled, manualRefreshing;
    private String parcelListSignature = "";
    private int parcelRefreshGeneration;
    private WaybillQueryManager waybillQueryManager;
    private final java.util.List<ManualQuery> manualQueries = new java.util.ArrayList<>();
    private static final String KEY_MANUAL_QUERIES = "manual_queries";
    private final boolean[] signedIn = new boolean[PAGE_COUNT];
    private SwitchMotion switchMotion;
    private android.animation.ValueAnimator switchAnimation;
    private boolean selectionInitialized, pageDragging, activityResumed;
    private final boolean[] opened = new boolean[PAGE_COUNT];
    private float dragStart;
    private PickupLoadingView transitionPanel;
    private View errorPanelView;
    private long transitionStarted;
    private int transitionGeneration;
    private boolean transitionRevealQueued;
    private WebView popupView;
    private WebView phoneAddView;
    private boolean phoneAddPageStarted;
    private boolean popupInlineWorkflow;
    private long lastBlockedNotice = 0;
    private volatile boolean taobaoForceRawEntry, servedDirectCombined;
    private static final long PREWARM_FALLBACK_DELAY_MS = 2000L, PREWARM_STAGGER_MS = 450L;
    private final Handler prewarmHandler = new Handler(Looper.getMainLooper());
    private boolean prewarmArmed;
    private final Runnable prewarmNextRunnable = this::prewarmNextTab;

    private final SiteDataClearer.Observer logoutListener = new SiteDataClearer.Observer() {
        @Override public void onStarted(int page) {
            cancelSwitchAnimation();
            pageDragging = false;
            switchMotion.commit(selected);
            if (page >= 0 && page < PAGE_COUNT) {
                opened[page] = false;
                signedIn[page] = false;
            }
            if (page == TAB_PDD) {
                pddPage.resetSessionView();
            } else if (page == TAB_JD) {
                jdPage.resetSessionView();
            } else {
                opened[TAB_CAINIAO] = false;
                setTaobaoLoginRequired(true);
                ++combineGeneration;
                ++popupGeneration;
                resetTaobaoLoad();
                combinedMarkup = null;
                combinedDisplayed = false;
                servedDirectCombined = false;
                taobaoForceRawEntry = false;
                closePopup();
                if (browser != null) {
                    browser.stopLoading();
                    browser.setWebViewClient(new WebViewClient());
                    browser.setWebChromeClient(null);
                    browserFrame.removeView(browser);
                    browser.destroy();
                    browser = null;
                }
                hideError();
            }
            prewarmArmed = false;
            prewarmHandler.removeCallbacks(prewarmNextRunnable);
            parcelSnapshots.clear();
            parcelListSignature = "";
            renderParcelList();
            stopShimmer();
            preparePreview();
            renderSwitchPosition();
        }
        @Override public void onFinished(int page, boolean success) {
            updateNavigationEnabled();
            if (!success) android.widget.Toast.makeText(MainActivity.this,
                "退出未完成，请检查 WebView 更新后重试", android.widget.Toast.LENGTH_LONG).show();
            if (activityResumed && !isFinishing() && !isDestroyed()) completeSelection(selected);
        }
    };

    private boolean isDark() {
        return themeMode == AppTheme.MODE_DARK;
    }

    private void toggleThemeMode() {
        themeMode = isDark() ? AppTheme.MODE_LIGHT : AppTheme.MODE_DARK;
        getSharedPreferences(PREF_UI, MODE_PRIVATE).edit().putInt(KEY_THEME_MODE, themeMode).apply();
        themeButton.setDark(isDark());
        if (themePreview) return;
        if (!activityResumed || themeTransition == null) {
            applyTheme();
            return;
        }
        float start = chromeLight;
        float end = isDark() ? 0f : 1f;
        themeTransition.start(painted -> applyThemeContentAndWait(isDark(), painted),
            value -> applyThemeChrome(start + (end - start) * value));
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyTheme();
    }

    private void updateSystemBars(boolean dark) {
        Window window = getWindow();
        if (window == null) return;
        View decor = window.getDecorView();
        if (decor == null) return;
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(dark ? 0 : mask, mask);
            }
        }
        int systemUi = dark ? 0 : (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (android.os.Build.VERSION.SDK_INT < 30) {
            systemUi |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        }
        decor.setSystemUiVisibility(systemUi);
    }

    private void applyTheme() {
        themePreview = false;
        if (themeTransition != null) themeTransition.cancel();
        applyThemeChrome(isDark() ? 0f : 1f);
        if (themeButton != null) themeButton.setDark(isDark());
        applyThemeContent(isDark());
    }

    private void applyThemeChrome(float light) {
        boolean darkInk = light >= .5f;
        boolean changedInk = darkInk != (chromeLight >= .5f);
        chromeLight = light;
        int bg = blendThemeColor(AppTheme.bg(true), AppTheme.bg(false), light);
        int surface = blendThemeColor(AppTheme.surface(true), AppTheme.surface(false), light);
        if (rootLayout != null) rootLayout.setBackgroundColor(bg);
        if (headerLayout != null) headerLayout.setBackgroundColor(surface);
        if (headerDivider != null) {
            headerDivider.setBackgroundColor(blendThemeColor(AppTheme.divider(true), AppTheme.divider(false), light));
        }
        if (brandTitle != null) brandTitle.setTextColor(AppTheme.ink(!darkInk));
        if (fullPageToggle != null) {
            int pillBg = blendThemeColor(AppTheme.elevated(true), AppTheme.elevated(false), light);
            int pillBorder = blendThemeColor(AppTheme.border(true), AppTheme.border(false), light);
            fullPageToggle.setTextColor(blendThemeColor(AppTheme.accentText(true), AppTheme.accentText(false), light));
            fullPageToggle.setBackground(borderedPill(pillBg, pillBorder, 17));
        }
        Window window = getWindow();
        window.setStatusBarColor(surface);
        window.setNavigationBarColor(bg);
        if (changedInk || light == 0f || light == 1f) {
            for (TextView label : titleLabels) {
                if (label != null) label.setTextColor(AppTheme.ink(!darkInk));
            }
            updateSystemBars(!darkInk);
        }
        if (myCodesButton != null) {
            int pillBg = blendThemeColor(AppTheme.elevated(true), AppTheme.elevated(false), light);
            int pillBorder = blendThemeColor(AppTheme.border(true), AppTheme.border(false), light);
            myCodesButton.setTextColor(AppTheme.ink(!darkInk));
            myCodesButton.setBackground(borderedPill(pillBg, pillBorder, 17));
        }
    }

    private static int blendThemeColor(int dark, int light, float amount) {
        return Color.rgb(
            Math.round(Color.red(dark) + (Color.red(light) - Color.red(dark)) * amount),
            Math.round(Color.green(dark) + (Color.green(light) - Color.green(dark)) * amount),
            Math.round(Color.blue(dark) + (Color.blue(light) - Color.blue(dark)) * amount));
    }

    private void applyThemeContent(boolean dark) {
        int bg = AppTheme.bg(dark);
        int surface = AppTheme.surface(dark);
        int ink = AppTheme.ink(dark);
        int muted = AppTheme.muted(dark);

        if (viewport != null) viewport.setBackgroundColor(bg);
        if (identityFrame != null) identityFrame.setBackgroundColor(bg);
        if (browserFrame != null) browserFrame.setBackgroundColor(bg);
        if (pinduoduoFrame != null) pinduoduoFrame.setBackgroundColor(bg);
        if (brandTitle != null) brandTitle.setTextColor(ink);
        if (fullPageToggle != null) {
            fullPageToggle.setTextColor(AppTheme.accentText(dark));
            fullPageToggle.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 17, dark));
        }
        if (dashboardPanel != null) dashboardPanel.setBackgroundColor(bg);
        if (dashboardSwitchDock != null) {
            dashboardSwitchDock.setBackgroundColor(bg);
        }
        if (dashboardSwitchRow != null) {
            GradientDrawable dockBg = background(AppTheme.surface(dark), 18);
            dockBg.setStroke(dp(1), AppTheme.border(dark));
            dashboardSwitchRow.setBackground(dockBg);
            dashboardSwitchRow.setElevation(dark ? 0f : dp(2));
        }
        if (dashboardTitle != null) dashboardTitle.setTextColor(ink);
        if (dashboardCountBadge != null) {
            dashboardCountBadge.setTextColor(AppTheme.accentText(dark));
            dashboardCountBadge.setBackground(background(AppTheme.accentSoft(dark), 11));
        }
        if (dashboardSummary != null) dashboardSummary.setTextColor(muted);
        if (dashboardRefresh != null) {
            dashboardRefresh.setTextColor(manualRefreshing ? muted : AppTheme.accentText(dark));
            dashboardRefresh.setBackground(ripplePill(AppTheme.surface(dark), AppTheme.border(dark), 17, dark));
        }
        if (dashboardAdd != null) {
            dashboardAdd.setTextColor(Color.WHITE);
            dashboardAdd.setBackground(rippleFilled(AppTheme.ACCENT, 17));
        }
        updateDashboardSelection(dark);
        renderParcelList();

        if (transitionPanel != null) transitionPanel.setDark(dark);

        if (errorPanelView != null && browserFrame != null) {
            errorPanelView.setBackgroundColor(surface);
            TextView errTitle = browserFrame.findViewWithTag("error_title");
            TextView errDetail = browserFrame.findViewWithTag("error_detail");
            if (errTitle != null) errTitle.setTextColor(ink);
            if (errDetail != null) errDetail.setTextColor(muted);
            for (String tag : new String[]{"error_open_identity", "error_reset_taobao"}) {
                View action = browserFrame.findViewWithTag(tag);
                if (action instanceof Button) {
                    ((Button) action).setTextColor(ink);
                    action.setBackground(background(AppTheme.elevated(dark), 12));
                }
            }
        }

        if (browser != null) {
            browser.setBackgroundColor(bg);
            browser.evaluateJavascript(
                "(function(d){if(document.documentElement)document.documentElement.setAttribute('data-hc-theme',d?'dark':'light');"
                + "if(typeof window.HandyCodeSetDark==='function')window.HandyCodeSetDark(d);})(" + dark + ")",
                null
            );
        }
        if (popupInlineWorkflow) {
            syncInlineTheme(popupView, dark);
            syncInlineTheme(phoneAddView, dark);
        }
        TaobaoLoginTheme.apply(browser, dark);
        TaobaoLoginTheme.apply(popupView, dark);
        TaobaoLoginTheme.apply(phoneAddView, dark);
        if (pddPage != null) pddPage.setDark(dark);
        if (jdPage != null) jdPage.setDark(dark);
        if (cainiaoPage != null) cainiaoPage.setDark(dark);
        if (bottomBar != null) bottomBar.setDark(dark);
        if (myCodesButton != null) {
            myCodesButton.setTextColor(ink);
            myCodesButton.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 17, dark));
        }
        if (inlineBackButton != null) {
            inlineBackButton.setTextColor(ink);
            inlineBackButton.setBackground(ripplePill(AppTheme.surface(dark), AppTheme.border(dark), 19, dark));
        }
        updateNavigationEnabled();
    }

    private void applyThemeContentAndWait(boolean dark, Runnable painted) {
        applyThemeContent(dark);
        // Keep the captured source palette until the visible WebView, including
        // official auth frames, has committed the target palette to its surface.
        if (selected == TAB_TAOBAO && browser != null) {
            TaobaoLoginTheme.afterPaint(browser, dark, painted);
        } else viewport.postOnAnimation(painted);
    }

    private void logoutPage(int page) {
        if (selected != page || !signedIn[page] || SiteDataClearer.isBusy() || switchAnimation != null || pageDragging) return;
        if (!SiteDataClearer.isSupported()) {
            android.widget.Toast.makeText(this, "请先更新 Android System WebView / Chrome，再退出登录",
                android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        SiteDataClearer.start(page);
    }

    private void updateNavigationEnabled() {
        boolean busy = SiteDataClearer.isBusy();
        for (Button tab : navigation) if (tab != null) tab.setEnabled(!busy);
        if (viewport != null) viewport.setSwipeEnabled(!busy && !zoomExpanded && viewport.getPaddingBottom() == 0);
        if (bottomBar != null) bottomBar.setSwipeEnabled(!busy && !zoomExpanded && viewport.getPaddingBottom() == 0);
    }

    private void setSignedIn(int page, boolean value) {
        if (value && SiteDataClearer.isBusy()) return;
        if (page >= 0 && page < PAGE_COUNT) {
            boolean changed = signedIn[page] != value;
            signedIn[page] = value;
            if (page == TAB_TAOBAO) {
                if (value) taobaoForceRawEntry = false;
                setTaobaoLoginRequired(!value);
                if (combinedDisplayed && browser != null) {
                    browser.evaluateJavascript("document.getElementById('hc-logout')?.toggleAttribute('hidden',"
                        + !value + ")", null);
                }
            }
            if (changed) {
                syncIdentityBadgeVisibility();
                renderParcelList();
            }
        }
    }

    private void setTaobaoLoginRequired(boolean required) {
        if (cainiaoPage.isLoginRequired() == required) return;
        getSharedPreferences(PREF_UI, MODE_PRIVATE).edit().putBoolean(KEY_TAOBAO_LOGIN_REQUIRED, required).apply();
        cainiaoPage.setLoginRequired(required);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        WebAssets.preload(getAssets());
        android.content.SharedPreferences ui = getSharedPreferences(PREF_UI, MODE_PRIVATE);
        detectAppUpgrade(ui);
        themeMode = ui.getInt(KEY_THEME_MODE, 0);
        if (themeMode != AppTheme.MODE_LIGHT && themeMode != AppTheme.MODE_DARK) {
            themeMode = AppTheme.systemDefault(this);
            ui.edit().putInt(KEY_THEME_MODE, themeMode).apply();
        }
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        getWindow().getDecorView();
        if (android.os.Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        WebView.setWebContentsDebuggingEnabled(
            (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        int restored = state == null ? -1 : tabIndexForKey(state.getString(KEY_LAST_TAB));
        selected = restored >= 0 ? restored : initialTab(getIntent());
        switchMotion = new SwitchMotion(selected, PAGE_COUNT);
        buildUi();
        applyTheme();
        SiteDataClearer.observe(logoutListener);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        selectPage(selected);
        if (state == null && getIntent() != null
                && "1".equals(getIntent().getStringExtra(EXTRA_OPEN_MY_CODES))) {
            getIntent().removeExtra(EXTRA_OPEN_MY_CODES);
            openMyCodes();
        }
    }

    private void detectAppUpgrade(android.content.SharedPreferences ui) {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            long currentVersion = android.os.Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            long currentUpdateTime = info.lastUpdateTime;
            long storedVersion = ui.getLong(KEY_APP_VERSION_CODE, -1L);
            long storedUpdateTime = ui.getLong(KEY_APP_UPDATE_TIME, -1L);
            if (storedUpdateTime != -1L && (storedVersion != currentVersion || storedUpdateTime != currentUpdateTime)) {
                needsUpgradeCacheClear = true;
                needsFreshTaobaoLoad = true;
                ui.edit().putBoolean(KEY_TAOBAO_LOGIN_REQUIRED, false).apply();
            }
            if (storedVersion != currentVersion || storedUpdateTime != currentUpdateTime) {
                ui.edit()
                    .putLong(KEY_APP_VERSION_CODE, currentVersion)
                    .putLong(KEY_APP_UPDATE_TIME, currentUpdateTime)
                    .apply();
            }
        } catch (Exception ignored) {}
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra("provider")) {
            selectPage(initialTab(intent));
        }
        if (intent != null && "1".equals(intent.getStringExtra(EXTRA_OPEN_MY_CODES))) {
            intent.removeExtra(EXTRA_OPEN_MY_CODES);
            openMyCodes();
        }
    }

    private int initialTab(Intent intent) {
        String requested = intent != null ? intent.getStringExtra("provider") : null;
        int fromIntent = tabIndexForKey(requested);
        if (fromIntent >= 0) return fromIntent;
        int fromSaved = tabIndexForKey(lastTab());
        return fromSaved >= 0 ? fromSaved : TAB_TAOBAO;
    }

    private static int tabIndexForKey(String key) {
        if (key == null) return -1;
        for (int i = 0; i < TAB_KEYS.length; i++) {
            if (TAB_KEYS[i].equals(key)) return i;
        }
        return -1;
    }

    private String lastTab() {
        return getSharedPreferences(PREF_UI, MODE_PRIVATE).getString(KEY_LAST_TAB, null);
    }

    private void rememberTab(int tab) {
        int clamped = Math.max(0, Math.min(PAGE_COUNT - 1, tab));
        getSharedPreferences(PREF_UI, MODE_PRIVATE).edit()
            .putString(KEY_LAST_TAB, TAB_KEYS[clamped]).apply();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private GradientDrawable background(int fill, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private GradientDrawable borderedPill(int fill, int stroke, int radius) {
        GradientDrawable shape = background(fill, radius);
        shape.setStroke(dp(1), stroke);
        return shape;
    }

    private android.graphics.drawable.Drawable ripplePill(int fill, int stroke, int radius, boolean dark) {
        GradientDrawable content = borderedPill(fill, stroke, radius);
        GradientDrawable mask = background(Color.WHITE, radius);
        int ripple = dark ? 0x24ffffff : 0x16000000;
        return new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(ripple), content, mask);
    }

    private android.graphics.drawable.Drawable rippleFilled(int fill, int radius) {
        GradientDrawable content = background(fill, radius);
        GradientDrawable mask = background(Color.WHITE, radius);
        return new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x30ffffff), content, mask);
    }

    private void clipRounded(View view, int radiusDp) {
        view.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(radiusDp));
                outline.setAlpha(1f);
            }
        });
        view.setClipToOutline(true);
    }

    private Button button(String text, boolean primary) {
        boolean dark = isDark();
        Button view = new Button(this);
        view.setText(text);
        view.setAllCaps(false);
        view.setTextSize(14);
        view.setTextColor(primary ? Color.WHITE : AppTheme.ink(dark));
        view.setBackground(background(primary ? AppTheme.ACCENT : AppTheme.elevated(dark), 12));
        view.setMinHeight(0);
        view.setMinimumHeight(0);
        view.setPadding(dp(10), 0, dp(10), 0);
        return view;
    }

    private LinearLayout.LayoutParams size(int width, int height) {
        return new LinearLayout.LayoutParams(width < 0 ? width : dp(width),
                height < 0 ? height : dp(height));
    }

    private void buildUi() {
        boolean dark = isDark();
        activityContainer = new FrameLayout(this);
        activityContainer.setBackgroundColor(AppTheme.bg(dark));
        LinearLayout root = new LinearLayout(this);
        rootLayout = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(AppTheme.bg(dark));
        root.setFitsSystemWindows(false);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout());
                int keyboard = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                applyKeyboardPadding(keyboard, bars.bottom);
                return insets;
            });
        } else {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                view.setPadding(insets.getStableInsetLeft(), insets.getStableInsetTop(),
                    insets.getStableInsetRight(), insets.getStableInsetBottom());
                return insets;
            });
            root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                android.graphics.Rect visible = new android.graphics.Rect();
                root.getWindowVisibleDisplayFrame(visible);
                int[] position = new int[2];
                root.getLocationOnScreen(position);
                applyKeyboardPadding(Math.max(0, position[1] + root.getHeight() - visible.bottom), root.getPaddingBottom());
            });
        }
        activityContainer.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(activityContainer);

        LinearLayout header = new LinearLayout(this);
        headerLayout = header;
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(8), dp(10), dp(8));
        header.setMinimumHeight(dp(56));
        header.setBackgroundColor(AppTheme.surface(dark));
        FrameLayout headerTitleHost = new FrameLayout(this);
        titleViewport = new FrameLayout(this);
        titleViewport.setClipChildren(true);
        for (int i = 0; i < PAGE_COUNT; i++) {
            titleRows[i] = platformTitle(i, TAB_NAMES[i], platformIcons[i]);
            titleViewport.addView(titleRows[i], new FrameLayout.LayoutParams(-1, -1));
        }
        titleViewport.setVisibility(View.GONE);
        brandTitle = label("取件快码", 19, AppTheme.ink(dark), true);
        brandTitle.setGravity(Gravity.CENTER_VERTICAL);
        brandTitle.setSingleLine(true);
        headerTitleHost.addView(brandTitle, new FrameLayout.LayoutParams(-1, -1));
        headerTitleHost.addView(titleViewport, new FrameLayout.LayoutParams(-1, -1));
        header.addView(headerTitleHost, new LinearLayout.LayoutParams(0, dp(38), 1f));

        fullPageToggle = label("完整页面", 12, AppTheme.accentText(dark), true);
        fullPageToggle.setGravity(Gravity.CENTER);
        fullPageToggle.setSingleLine(true);
        fullPageToggle.setPadding(dp(11), 0, dp(11), 0);
        fullPageToggle.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 17, dark));
        fullPageToggle.setContentDescription("打开完整平台页面，可登录、添加包裹、管理手机号或退出");
        fullPageToggle.setOnClickListener(v -> setFullPageMode(!fullPageMode));
        LinearLayout.LayoutParams fullLp = new LinearLayout.LayoutParams(-2, dp(34));
        fullLp.setMarginEnd(dp(7));
        header.addView(fullPageToggle, fullLp);

        myCodesButton = label("我的码", 12, AppTheme.ink(dark), true);
        myCodesButton.setGravity(Gravity.CENTER);
        myCodesButton.setSingleLine(true);
        myCodesButton.setPadding(dp(11), 0, dp(11), 0);
        myCodesButton.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 17, dark));
        myCodesButton.setContentDescription("打开我的身份码");
        myCodesButton.setOnClickListener(v -> openMyCodes());
        LinearLayout.LayoutParams myCodesLp = new LinearLayout.LayoutParams(-2, dp(34));
        myCodesLp.setMarginEnd(dp(5));
        header.addView(myCodesButton, myCodesLp);

        themeButton = new GlassThemeSwitch(this, dark);
        themeButton.setOnClickListener(v -> toggleThemeMode());
        themeButton.setPreview(new GlassThemeSwitch.Preview() {
            private boolean sourceDark;

            @Override public void begin() {
                if (themePreview || themeTransition == null || !activityResumed) return;
                sourceDark = isDark();
                themePreview = true;
                themeTransition.begin(painted -> applyThemeContentAndWait(!sourceDark, painted),
                    value -> applyThemeChrome(sourceDark ? value : 1f - value));
            }

            @Override public void blend(float light) {
                if (themePreview) themeTransition.seek(sourceDark ? light : 1f - light);
            }

            @Override public void finish() {
                if (themePreview) {
                    themePreview = false;
                    themeTransition.finish(painted -> {
                        applyThemeChrome(isDark() ? 0f : 1f);
                        themeButton.setDark(isDark());
                        applyThemeContentAndWait(isDark(), painted);
                    });
                }
            }
        });
        LinearLayout.LayoutParams themeLp = size(70, 40);
        themeLp.setMarginStart(dp(2));
        header.addView(themeButton, themeLp);
        root.addView(header);

        headerDivider = new View(this);
        headerDivider.setBackgroundColor(AppTheme.divider(dark));
        root.addView(headerDivider, size(-1, 1));

        identityFrame = new FrameLayout(this);
        identityFrame.setClipChildren(true);
        identityFrame.setBackgroundColor(AppTheme.bg(dark));
        viewport = new SwipeFrameLayout(this);
        viewport.setListener(pageSwipeListener());
        viewport.setCaptureSettlingTouches(true);
        viewport.setBackgroundColor(AppTheme.bg(dark));
        identityFrame.addView(viewport, new FrameLayout.LayoutParams(-1, -1));
        root.addView(identityFrame, new LinearLayout.LayoutParams(-1, dp(DASHBOARD_IDENTITY_DP)));
        buildIdentityBadge();

        browserFrame = new FrameLayout(this);
        browserFrame.setBackgroundColor(AppTheme.bg(dark));
        buildErrorPanel();
        buildTransitionPanel();
        inlineBackButton = label("‹ 返回", 14, AppTheme.ink(dark), true);
        inlineBackButton.setGravity(Gravity.CENTER);
        inlineBackButton.setPadding(dp(12), 0, dp(12), 0);
        inlineBackButton.setContentDescription("返回取件页");
        inlineBackButton.setBackground(ripplePill(AppTheme.surface(dark), AppTheme.border(dark), 19, dark));
        inlineBackButton.setElevation(dp(3));
        inlineBackButton.setVisibility(View.GONE);
        inlineBackButton.setOnClickListener(v -> goBack());
        FrameLayout.LayoutParams inlineBackLp = new FrameLayout.LayoutParams(dp(76), dp(38));
        inlineBackLp.gravity = Gravity.TOP | Gravity.START;
        inlineBackLp.setMargins(dp(12), dp(10), 0, 0);
        browserFrame.addView(inlineBackButton, inlineBackLp);
        viewport.addView(browserFrame, new FrameLayout.LayoutParams(-1, -1));

        pinduoduoFrame = new FrameLayout(this);
        pddPage = new PddPage(this, this::openPinduoduoIdentity, this::openPinduoduoApp,
            value -> setSignedIn(TAB_PDD, value), () -> logoutPage(TAB_PDD));
        pddPage.setOnSettled(() -> onTabSettled(TAB_PDD));
        pinduoduoFrame.addView(pddPage, new FrameLayout.LayoutParams(-1, -1));
        viewport.addView(pinduoduoFrame, new FrameLayout.LayoutParams(-1, -1));
        jdPage = new JdPage(this, value -> setSignedIn(TAB_JD, value), () -> logoutPage(TAB_JD));
        jdPage.setOnSettled(() -> onTabSettled(TAB_JD));
        viewport.addView(jdPage, new FrameLayout.LayoutParams(-1, -1));
        cainiaoPage = new CainiaoPage(this, () -> openPlatformLogin(TAB_TAOBAO), () -> setSignedIn(TAB_TAOBAO, false));
        cainiaoPage.setOnSettled(() -> onTabSettled(TAB_CAINIAO));
        cainiaoPage.setLoginRequired(getSharedPreferences(PREF_UI, MODE_PRIVATE).getBoolean(KEY_TAOBAO_LOGIN_REQUIRED, false));
        viewport.addView(cainiaoPage, new FrameLayout.LayoutParams(-1, -1));
        platformPages = new View[] {cainiaoPage, browserFrame, pinduoduoFrame, jdPage};

        bottomBar = new LiquidGlassBar(this);
        bottomBar.setListener(barScrubListener());
        bottomBar.setCaptureSettlingTouches(true);
        bottomBar.setBackdropSource(viewport);
        bottomBar.setPadding(dp(16), dp(5), dp(16), dp(9));
        bottomBar.setBackgroundColor(Color.TRANSPARENT);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < PAGE_COUNT; i++) {
            final int page = i;
            navigation[i] = button(TAB_NAMES[i], false);
            navigation[i].setBackgroundColor(Color.TRANSPARENT);
            navigation[i].setTextColor(Color.TRANSPARENT);
            navigation[i].setStateListAnimator(null);
            navigation[i].setElevation(0);
            navigation[i].setContentDescription("切换到" + TAB_NAMES[i]);
            navigation[i].setOnClickListener(v -> selectPage(page));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            tabRow.addView(navigation[i], lp);
        }
        bottomBar.addView(tabRow, new FrameLayout.LayoutParams(-1, dp(48)));
        bottomBar.bindTabs(navigation);

        buildDashboardSwitch();
        buildDashboardPanel();
        root.addView(dashboardSwitchDock, new LinearLayout.LayoutParams(-1, -2));
        root.addView(dashboardPanel, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(bottomBar, size(-1, 64));
        bottomBar.setVisibility(View.GONE);
        themeTransition = new ThemeTransition(getWindow(), root, viewport);

        viewport.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> renderSwitchPosition());
        titleViewport.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> renderSwitchPosition());
        tabRow.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> renderSwitchPosition());
        bottomBar.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (b - t != ob - ot) root.requestApplyInsets();
        });
        loadManualQueries();
        waybillQueryManager = new WaybillQueryManager(this, activityContainer, new WaybillQueryManager.Listener() {
            @Override public void onProgress(String waybill, String platform, String statusText) {
                onWaybillQueryProgress(waybill, platform, statusText);
            }
            @Override public void onFinished(WaybillQueryManager.Result result) {
                onWaybillQueryResult(result);
            }
        });
        applyDashboardPageMode(!fullPageMode);
        updateDashboardSelection();
        renderParcelList();
        parcelHandler.postDelayed(initialLoadTimer, 4500L);
        root.post(root::requestApplyInsets);
    }

    private void buildIdentityBadge() {
        identityBadge = new LinearLayout(this);
        identityBadge.setOrientation(LinearLayout.HORIZONTAL);
        identityBadge.setGravity(Gravity.CENTER_VERTICAL);
        identityBadge.setPadding(dp(4), dp(2), dp(8), dp(2));
        identityBadge.setBackground(background(AppTheme.surface(isDark()), 12));
        identityBadge.setClickable(false);
        identityBadgeIcon = new ImageView(this);
        identityBadgeIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        identityBadgeIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        clipRounded(identityBadgeIcon, 6);
        LinearLayout.LayoutParams iconLp = size(22, 22);
        iconLp.setMarginEnd(dp(7));
        identityBadge.addView(identityBadgeIcon, iconLp);
        identityBadgeLabel = label("", 15, AppTheme.ink(isDark()), true);
        identityBadgeLabel.setSingleLine(true);
        identityBadge.addView(identityBadgeLabel);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, dp(34));
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setMargins(dp(22), dp(21), 0, 0);
        identityFrame.addView(identityBadge, lp);
    }

    private void buildDashboardSwitch() {
        boolean dark = isDark();
        dashboardSwitchDock = new FrameLayout(this);
        dashboardSwitchDock.setBackgroundColor(AppTheme.bg(dark));
        dashboardSwitchDock.setPadding(dp(12), dp(2), dp(12), dp(8));

        dashboardSwitchRow = new LinearLayout(this);
        dashboardSwitchRow.setOrientation(LinearLayout.HORIZONTAL);
        dashboardSwitchRow.setGravity(Gravity.CENTER_VERTICAL);
        dashboardSwitchRow.setPadding(dp(5), dp(5), dp(5), dp(5));
        GradientDrawable dockBg = background(AppTheme.surface(dark), 18);
        dockBg.setStroke(dp(1), AppTheme.border(dark));
        dashboardSwitchRow.setBackground(dockBg);
        dashboardSwitchRow.setElevation(dark ? 0f : dp(2));
        for (int i = 0; i < PAGE_COUNT; i++) {
            final int page = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setFocusable(true);
            item.setPadding(dp(3), dp(5), dp(3), dp(5));
            item.setContentDescription("切换到" + TAB_NAMES[i] + "身份码");
            ImageView icon = new ImageView(this);
            icon.setImageResource(platformIcons[i]);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            clipRounded(icon, 7);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(24), dp(24));
            iconLp.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(icon, iconLp);
            TextView caption = label(TAB_NAMES[i], 11, AppTheme.muted(dark), true);
            caption.setSingleLine(true);
            caption.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(-2, -2);
            textLp.topMargin = dp(4);
            textLp.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(caption, textLp);
            item.setOnClickListener(v -> selectPage(page));
            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(0, dp(52), 1f);
            itemLp.setMargins(dp(2), 0, dp(2), 0);
            dashboardSwitchRow.addView(item, itemLp);
            platformTabItems[i] = item;
            platformTabIcons[i] = icon;
            platformTabLabels[i] = caption;
        }
        dashboardSwitchDock.addView(dashboardSwitchRow, new FrameLayout.LayoutParams(-1, dp(62)));
    }

    private void buildDashboardPanel() {
        boolean dark = isDark();
        dashboardPanel = new LinearLayout(this);
        dashboardPanel.setOrientation(LinearLayout.VERTICAL);
        dashboardPanel.setBackgroundColor(AppTheme.bg(dark));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(4), dp(12), dp(8));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        dashboardTitle = label("待取包裹", 17, AppTheme.ink(dark), true);
        titleRow.addView(dashboardTitle);

        dashboardCountBadge = label("0", 11, AppTheme.accentText(dark), true);
        dashboardCountBadge.setGravity(Gravity.CENTER);
        dashboardCountBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        dashboardCountBadge.setBackground(background(AppTheme.accentSoft(dark), 11));
        dashboardCountBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(-2, -2);
        countLp.setMarginStart(dp(7));
        titleRow.addView(dashboardCountBadge, countLp);
        titles.addView(titleRow);

        dashboardSummary = label("四平台自动聚合 · 同单去重", 11, AppTheme.muted(dark), false);
        dashboardSummary.setSingleLine(true);
        dashboardSummary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams summaryLp = new LinearLayout.LayoutParams(-1, -2);
        summaryLp.topMargin = dp(3);
        titles.addView(dashboardSummary, summaryLp);
        top.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        dashboardAdd = label("＋ 添加", 12, Color.WHITE, true);
        dashboardAdd.setGravity(Gravity.CENTER);
        dashboardAdd.setSingleLine(true);
        dashboardAdd.setPadding(dp(13), 0, dp(13), 0);
        dashboardAdd.setBackground(rippleFilled(AppTheme.ACCENT, 17));
        dashboardAdd.setElevation(dark ? 0f : dp(2));
        dashboardAdd.setContentDescription("输入快递单号，后台自动查询取件码并添加到列表");
        dashboardAdd.setOnClickListener(v -> showAddWaybillDialog());
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-2, dp(34));
        addLp.setMarginStart(dp(8));
        addLp.setMarginEnd(dp(6));
        top.addView(dashboardAdd, addLp);

        dashboardRefresh = label("刷新", 12, AppTheme.accentText(dark), true);
        dashboardRefresh.setGravity(Gravity.CENTER);
        dashboardRefresh.setSingleLine(true);
        dashboardRefresh.setPadding(dp(12), 0, dp(12), 0);
        dashboardRefresh.setBackground(ripplePill(AppTheme.surface(dark), AppTheme.border(dark), 17, dark));
        dashboardRefresh.setContentDescription("刷新全部平台的待取包裹和身份码");
        dashboardRefresh.setOnClickListener(v -> refreshAllParcels());
        top.addView(dashboardRefresh, new LinearLayout.LayoutParams(-2, dp(34)));
        dashboardPanel.addView(top, new LinearLayout.LayoutParams(-1, -2));

        parcelScroll = new ScrollView(this);
        parcelScroll.setFillViewport(true);
        parcelScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        parcelScroll.setVerticalScrollBarEnabled(true);
        parcelList = new LinearLayout(this);
        parcelList.setOrientation(LinearLayout.VERTICAL);
        parcelList.setPadding(dp(12), dp(2), dp(12), dp(18));
        parcelScroll.addView(parcelList, new ScrollView.LayoutParams(-1, -2));
        dashboardPanel.addView(parcelScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    private void openPlatformLogin(int tab) {
        if (!fullPageMode) setFullPageMode(true);
        selectPage(tab);
    }

    private boolean isCurrentPlatformShowingLoginOrError() {
        if (selected == TAB_TAOBAO) {
            return taobaoLoginVisible || taobaoLoadFailed || popupView != null;
        }
        if (selected == TAB_CAINIAO && cainiaoPage != null) {
            return cainiaoPage.isShowingLoginOrError();
        }
        if (selected == TAB_PDD && pddPage != null) {
            return pddPage.isShowingLoginOrError();
        }
        if (selected == TAB_JD && jdPage != null) {
            return jdPage.isShowingLoginOrError();
        }
        return false;
    }

    private void syncIdentityBadgeVisibility() {
        if (identityBadge == null) return;
        boolean hide = fullPageMode || isCurrentPlatformShowingLoginOrError();
        identityBadge.setVisibility(hide ? View.GONE : View.VISIBLE);
    }

    private void updateDashboardSelection() {
        updateDashboardSelection(isDark());
    }

    private void updateDashboardSelection(boolean dark) {
        if (identityBadge == null || dashboardSwitchRow == null) return;
        identityBadgeIcon.setImageResource(platformIcons[selected]);
        identityBadgeLabel.setText(TAB_NAMES[selected] + "身份码");
        identityBadgeLabel.setTextColor(AppTheme.ink(dark));
        identityBadge.setBackground(background(AppTheme.surface(dark), 12));
        syncIdentityBadgeVisibility();
        for (int i = 0; i < PAGE_COUNT; i++) {
            if (platformTabItems[i] == null) continue;
            boolean active = i == selected;
            platformTabItems[i].setSelected(active);
            if (active) {
                platformTabItems[i].setBackground(ripplePill(AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 14, dark));
            } else {
                GradientDrawable mask = background(Color.WHITE, 14);
                platformTabItems[i].setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(dark ? 0x18ffffff : 0x10000000), null, mask));
            }
            platformTabLabels[i].setTextColor(active ? AppTheme.accentText(dark) : AppTheme.muted(dark));
            platformTabLabels[i].setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            platformTabIcons[i].setAlpha(active ? 1f : .68f);
        }
    }

    private void applyDashboardPageMode(boolean compact) {
        if (pddPage != null) pddPage.setDashboardMode(compact);
        if (jdPage != null) jdPage.setDashboardMode(compact);
        if (cainiaoPage != null) cainiaoPage.setDashboardMode(compact);
        if (browser != null && combinedDisplayed) {
            browser.evaluateJavascript("(function(){if(document.documentElement)"
                + "document.documentElement.toggleAttribute('data-hc-dashboard'," + compact + ");})()", null);
        }
    }

    /** The dashboard shows only the identity box; the original full page stays
     *  available for login, adding a parcel, phone management and logout. */
    private void setFullPageMode(boolean full) {
        if (full && zoomExpanded) {
            collapseCurrentIdentityZoom();
            return;
        }
        if (fullPageMode == full) return;
        fullPageMode = full;
        if (brandTitle != null) brandTitle.setVisibility(full ? View.GONE : View.VISIBLE);
        if (titleViewport != null) titleViewport.setVisibility(full ? View.VISIBLE : View.GONE);
        if (dashboardSwitchDock != null) dashboardSwitchDock.setVisibility(full ? View.GONE : View.VISIBLE);
        if (dashboardPanel != null) dashboardPanel.setVisibility(full ? View.GONE : View.VISIBLE);
        syncIdentityBadgeVisibility();
        if (bottomBar != null) bottomBar.setVisibility(full ? View.VISIBLE : View.GONE);
        if (fullPageToggle != null) {
            fullPageToggle.setText(full ? "聚合视图" : "完整页面");
            fullPageToggle.setContentDescription(full ? "返回身份码与四平台合并待取列表" : "打开完整平台页面，可登录、添加包裹、管理手机号或退出");
        }
        if (identityFrame != null) {
            ViewGroup.LayoutParams raw = identityFrame.getLayoutParams();
            if (raw instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) raw;
                lp.height = full ? 0 : dp(DASHBOARD_IDENTITY_DP);
                lp.weight = full ? 1f : 0f;
                identityFrame.setLayoutParams(lp);
            }
        }
        applyDashboardPageMode(!full);
        if (browser != null && combinedDisplayed) {
            browser.evaluateJavascript("window.scrollTo(0,0);", null);
        }
        if (pddPage != null) pddPage.scrollDashboardTop();
        if (jdPage != null) jdPage.scrollDashboardTop();
        if (cainiaoPage != null) cainiaoPage.scrollDashboardTop();
        if (!full) {
            parcelListSignature = "";
            renderParcelList();
        }
    }

    private void scrollDashboardTop() {
        if (browser != null && combinedDisplayed) browser.evaluateJavascript("window.scrollTo(0,0);", null);
        if (pddPage != null) pddPage.scrollDashboardTop();
        if (jdPage != null) jdPage.scrollDashboardTop();
        if (cainiaoPage != null) cainiaoPage.scrollDashboardTop();
    }

    private void startParcelPolling() {
        if (parcelPolling) return;
        parcelPolling = true;
        parcelHandler.removeCallbacks(parcelPoll);
        parcelHandler.postDelayed(parcelPoll, 900L);
    }

    private void stopParcelPolling() {
        parcelPolling = false;
        parcelHandler.removeCallbacks(parcelPoll);
    }

    private void startZoomPolling() {
        if (zoomPolling) return;
        zoomPolling = true;
        parcelHandler.removeCallbacks(zoomPoll);
        parcelHandler.post(zoomPoll);
    }

    private void stopZoomPolling() {
        zoomPolling = false;
        zoomCheckPending = false;
        parcelHandler.removeCallbacks(zoomPoll);
    }

    private void pollIdentityZoom() {
        parcelHandler.removeCallbacks(zoomPoll);
        if (!zoomPolling || !activityResumed || isFinishing() || isDestroyed()) return;
        boolean canCheck = selectionInitialized && !fullPageMode && switchAnimation == null && !pageDragging
            && !SiteDataClearer.isBusy();
        if (canCheck && !zoomCheckPending) {
            zoomCheckPending = true;
            final int checkedPage = selected;
            requestIdentityExpanded(checkedPage, expanded -> {
                zoomCheckPending = false;
                if (!zoomPolling || !activityResumed || fullPageMode || checkedPage != selected) return;
                if (expanded && !zoomExpanded) setIdentityZoomExpanded(true);
                else if (!expanded && zoomExpanded) setIdentityZoomExpanded(false);
            });
        }
        parcelHandler.postDelayed(zoomPoll, 250L);
    }

    private void requestIdentityExpanded(int page, java.util.function.Consumer<Boolean> callback) {
        if (page == TAB_TAOBAO) {
            if (browser == null || !combinedDisplayed) {
                callback.accept(false);
                return;
            }
            browser.evaluateJavascript("(function(){return !!document.querySelector('#identity-content [aria-expanded=\"true\"]')})()",
                value -> callback.accept("true".equals(value)));
        } else if (page == TAB_PDD && pddPage != null) {
            pddPage.readIdentityExpanded(value -> callback.accept("true".equals(value)));
        } else if (page == TAB_CAINIAO && cainiaoPage != null) {
            cainiaoPage.readIdentityExpanded(value -> callback.accept("true".equals(value)));
        } else if (page == TAB_JD && jdPage != null) {
            jdPage.readIdentityExpanded(value -> callback.accept("true".equals(value)));
        } else callback.accept(false);
    }

    private void collapseCurrentIdentityZoom() {
        if (selected == TAB_TAOBAO) {
            if (browser != null) browser.evaluateJavascript("(function(){var e=document.querySelector('#identity-content [aria-expanded=\"true\"]');"
                + "if(e){e.click();return true}return false})()", null);
        } else if (selected == TAB_PDD && pddPage != null) pddPage.collapseIdentityZoom();
        else if (selected == TAB_CAINIAO && cainiaoPage != null) cainiaoPage.collapseIdentityZoom();
        else if (selected == TAB_JD && jdPage != null) jdPage.collapseIdentityZoom();
    }

    /** Clicking the identity barcode temporarily frees it from the compact
     *  dashboard clipping so the existing official zoom can fill the page. */
    private void setIdentityZoomExpanded(boolean expanded) {
        if (zoomExpanded == expanded) return;
        zoomExpanded = expanded;
        if (dashboardSwitchDock != null) dashboardSwitchDock.setVisibility(expanded ? View.GONE : View.VISIBLE);
        if (dashboardPanel != null) dashboardPanel.setVisibility(expanded ? View.GONE : View.VISIBLE);
        if (bottomBar != null) bottomBar.setVisibility(View.GONE);
        if (identityFrame != null) {
            ViewGroup.LayoutParams raw = identityFrame.getLayoutParams();
            if (raw instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) raw;
                lp.height = expanded ? 0 : dp(DASHBOARD_IDENTITY_DP);
                lp.weight = expanded ? 1f : 0f;
                identityFrame.setLayoutParams(lp);
            }
            if (expanded && selected == TAB_JD && jdPage != null) {
                identityFrame.postDelayed(() -> {
                    if (zoomExpanded && selected == TAB_JD && !fullPageMode) jdPage.refreshZoomBounds();
                }, 140L);
            }
        }
        updateNavigationEnabled();
        if (!expanded) scrollDashboardTop();
    }

    private void pollParcels() {
        parcelHandler.removeCallbacks(parcelPoll);
        if (!parcelPolling || !activityResumed || isFinishing() || isDestroyed()) return;
        syncIdentityBadgeVisibility();
        if (browser != null && combinedDisplayed) {
            browser.evaluateJavascript("(function(){try{return window.HandyCodeDashboardParcels"
                + "?window.HandyCodeDashboardParcels():null}catch(e){return null}})()",
                value -> submitParcelValue("菜鸟 · 淘宝", value));
        }
        if (pddPage != null) {
            pddPage.readDashboardParcels(value -> submitParcelValue("拼多多", value));
        }
        if (jdPage != null) {
            JSONArray rows = jdPage.dashboardParcels();
            if (rows != null) submitParcelArray("京东", rows);
        }
        parcelHandler.postDelayed(parcelPoll, 1500L);
    }

    private void markInitialLoadSettled() {
        if (initialLoadSettled) return;
        initialLoadSettled = true;
        renderParcelList();
    }

    private void resetRefreshIndicator() {
        manualRefreshing = false;
        if (dashboardRefresh != null) {
            dashboardRefresh.setText("刷新");
            dashboardRefresh.setTextColor(AppTheme.accentText(isDark()));
            dashboardRefresh.setEnabled(true);
        }
    }

    private void submitParcelValue(String source, String value) {
        if (value == null) return;
        String text = value.trim();
        if (text.isEmpty() || "null".equals(text) || "undefined".equals(text)) return;
        try {
            submitParcelArray(source, new JSONArray(text));
        } catch (org.json.JSONException ignored) {}
    }

    private void submitParcelArray(String source, JSONArray rows) {
        java.util.List<PickupEntry> entries = PickupEntry.fromJson(source, rows);
        parcelSnapshots.put(source, entries);
        initialLoadSettled = true;
        renderParcelList();
    }

    private void refreshAllParcels() {
        manualRefreshing = true;
        if (dashboardRefresh != null) {
            dashboardRefresh.setText("刷新中…");
            dashboardRefresh.setTextColor(AppTheme.muted(isDark()));
            dashboardRefresh.setEnabled(false);
        }
        parcelHandler.removeCallbacks(refreshIndicatorReset);
        parcelHandler.postDelayed(refreshIndicatorReset, 1800L);

        if (browser == null && !cainiaoPage.isLoginRequired()) {
            ensureBrowser();
            opened[TAB_TAOBAO] = true;
        }
        if (browser != null) browser.onResume();
        if (browser != null && combinedDisplayed) {
            browser.evaluateJavascript("(function(){if(window.HandyCodeRefreshParcels)"
                + "{window.HandyCodeRefreshParcels();return true}if(window.HandyCodeRefresh)"
                + "{window.HandyCodeRefresh();return true}return false})()", null);
        }
        if (pddPage != null) pddPage.refreshDashboardParcels(selected == TAB_PDD);
        if (jdPage != null) jdPage.refreshFromDashboard(selected == TAB_JD);

        // Also re-query any active pending/in-transit manual parcels (skip already picked-up or phone-verify items).
        boolean queuedPending = false;
        if (waybillQueryManager != null) {
            for (ManualQuery q : manualQueries) {
                if (q.code.isEmpty()
                        && !ManualQuery.STATUS_QUERYING.equals(q.status)
                        && !ManualQuery.STATUS_PICKED_UP.equals(q.status)
                        && !ManualQuery.STATUS_PHONE_VERIFY.equals(q.status)) {
                    q.status = ManualQuery.STATUS_QUERYING;
                    q.statusMessage = "正在重新后台查询取件码…";
                    waybillQueryManager.enqueue(q.platform, q.waybill, preferPddFirst());
                    queuedPending = true;
                }
            }
        }
        if (queuedPending) {
            parcelListSignature = "";
            renderParcelList();
        }
        parcelHandler.removeCallbacks(parcelPoll);
        if (parcelPolling) parcelHandler.postDelayed(parcelPoll, 650L);
    }

    private boolean preferPddFirst() {
        return signedIn[TAB_PDD] && !signedIn[TAB_TAOBAO];
    }

    private boolean anyPlatformSignedIn() {
        for (boolean s : signedIn) if (s) return true;
        return false;
    }

    private java.util.List<PickupEntry> officialParcels() {
        java.util.List<java.util.List<PickupEntry>> groups = new java.util.ArrayList<>();
        groups.add(parcelSnapshots.get("菜鸟 · 淘宝"));
        groups.add(parcelSnapshots.get("拼多多"));
        groups.add(parcelSnapshots.get("京东"));
        return PickupEntry.merge(groups);
    }

    private java.util.List<PickupEntry> mergedParcels() {
        java.util.List<PickupEntry> merged = officialParcels();
        java.util.List<PickupEntry> manual = PickupEntry.merge(
            java.util.Collections.singletonList(manualQueryEntries()));
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (PickupEntry entry : merged) keys.add(entry.key);
        for (PickupEntry entry : manual) {
            if (keys.add(entry.key)) merged.add(entry);
        }
        return merged;
    }

    private PickupEntry findOfficialByWaybill(String waybill) {
        String key = "waybill:" + waybill.toLowerCase(java.util.Locale.ROOT);
        for (PickupEntry entry : officialParcels()) {
            if (key.equals(entry.key)) return entry;
        }
        return null;
    }

    private static String platformDisplayName(String platform) {
        if ("pdd".equals(platform)) return "拼多多";
        if ("auto".equals(platform)) return "自动";
        return "淘宝";
    }

    private java.util.List<PickupEntry> manualQueryEntries() {
        java.util.List<PickupEntry> result = new java.util.ArrayList<>();
        for (ManualQuery query : manualQueries) {
            if (query.code.isEmpty()) continue;
            try {
                JSONArray rows = new JSONArray();
                org.json.JSONObject row = new org.json.JSONObject();
                row.put("key", "waybill:" + query.waybill.toUpperCase(java.util.Locale.ROOT));
                row.put("code", query.code);
                row.put("station", query.station.isEmpty()
                    ? "手动添加 · " + platformDisplayName(query.platform) : query.station);
                row.put("detail", query.detail);
                rows.put(row);
                result.addAll(PickupEntry.fromJson("手动查询 · " + platformDisplayName(query.platform), rows));
            } catch (org.json.JSONException ignored) {}
        }
        return result;
    }

    private void loadManualQueries() {
        manualQueries.clear();
        String raw = getSharedPreferences(PREF_UI, MODE_PRIVATE).getString(KEY_MANUAL_QUERIES, "");
        if (raw.isEmpty()) return;
        try {
            JSONArray rows = new JSONArray(raw);
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                String platform = row.optString("platform", "auto");
                String waybill = row.optString("waybill", "");
                String code = row.optString("code", "");
                String station = row.optString("station", "");
                String detail = row.optString("detail", "");
                String status = row.optString("status", code.isEmpty() ? ManualQuery.STATUS_PENDING : ManualQuery.STATUS_FOUND);
                String statusMessage = row.optString("statusMessage", "");
                if (ManualQuery.STATUS_QUERYING.equals(status)) {
                    status = code.isEmpty() ? ManualQuery.STATUS_PENDING : ManualQuery.STATUS_FOUND;
                    if (code.isEmpty()) statusMessage = "上次查询未完成，点重试继续查询";
                }
                if (!waybill.isEmpty()) {
                    manualQueries.add(new ManualQuery(platform, waybill, code, station, detail, status, statusMessage));
                }
            }
        } catch (org.json.JSONException ignored) {}
    }

    private void saveManualQueries() {
        JSONArray rows = new JSONArray();
        for (ManualQuery query : manualQueries) {
            try {
                org.json.JSONObject row = new org.json.JSONObject();
                row.put("platform", query.platform);
                row.put("waybill", query.waybill);
                row.put("code", query.code);
                row.put("station", query.station);
                row.put("detail", query.detail);
                row.put("status", query.status);
                row.put("statusMessage", query.statusMessage);
                rows.put(row);
            } catch (org.json.JSONException ignored) {}
        }
        getSharedPreferences(PREF_UI, MODE_PRIVATE).edit().putString(KEY_MANUAL_QUERIES, rows.toString()).apply();
    }

    private ManualQuery findManualQuery(String waybill) {
        for (ManualQuery q : manualQueries) {
            if (q.waybill.equalsIgnoreCase(waybill)) return q;
        }
        return null;
    }

    private ManualQuery findManualQueryByEntry(PickupEntry entry) {
        if (entry == null || entry.key == null || !entry.key.startsWith("waybill:")) return null;
        String waybill = entry.key.substring("waybill:".length());
        return findManualQuery(waybill);
    }

    private void showAddWaybillDialog() {
        if (isFinishing() || isDestroyed()) return;
        final boolean dark = isDark();
        final int ink = AppTheme.ink(dark), muted = AppTheme.muted(dark), surface = AppTheme.surface(dark);
        final String[] platform = {"auto"};

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(20), dp(20), dp(18));
        GradientDrawable dialogBg = background(surface, 24);
        dialogBg.setStroke(dp(1), AppTheme.border(dark));
        content.setBackground(dialogBg);

        TextView title = label("添加包裹", 19, ink, true);
        content.addView(title);
        TextView description = label("输入或粘贴快递单号，将在后台自动查询取件码并加入待取列表。",
            12, muted, false);
        description.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams descriptionLp = new LinearLayout.LayoutParams(-1, -2);
        descriptionLp.topMargin = dp(6);
        content.addView(description, descriptionLp);

        // 3-way segmented platform selector
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabs.setBackground(background(AppTheme.elevated(dark), 14));
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(-1, dp(42));
        tabsLp.topMargin = dp(14);
        content.addView(tabs, tabsLp);

        final String[] tabValues = {"auto", "taobao", "pdd"};
        final String[] tabTitles = {"自动识别", "淘宝 · 菜鸟", "拼多多"};
        final TextView[] platformTabs = new TextView[tabValues.length];
        Runnable updateTabs = () -> {
            for (int i = 0; i < platformTabs.length; i++) {
                boolean active = tabValues[i].equals(platform[0]);
                platformTabs[i].setTextColor(active ? AppTheme.accentText(dark) : muted);
                platformTabs[i].setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
                if (active) {
                    GradientDrawable activeBg = background(surface, 11);
                    activeBg.setStroke(dp(1), AppTheme.border(dark));
                    platformTabs[i].setBackground(activeBg);
                    platformTabs[i].setElevation(dark ? 0f : dp(1));
                } else {
                    platformTabs[i].setBackgroundColor(Color.TRANSPARENT);
                    platformTabs[i].setElevation(0f);
                }
            }
        };
        for (int i = 0; i < tabValues.length; i++) {
            final String value = tabValues[i];
            TextView tab = label(tabTitles[i], 13, muted, true);
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setClickable(true);
            tab.setOnClickListener(v -> { platform[0] = value; updateTabs.run(); });
            platformTabs[i] = tab;
            tabs.addView(tab, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        updateTabs.run();

        // Rounded input box with inline Paste pill
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(14), dp(4), dp(8), dp(4));
        GradientDrawable inputBoxBg = background(AppTheme.bg(dark), 14);
        inputBoxBg.setStroke(dp(1), AppTheme.border(dark));
        inputRow.setBackground(inputBoxBg);
        LinearLayout.LayoutParams inputRowLp = new LinearLayout.LayoutParams(-1, dp(50));
        inputRowLp.topMargin = dp(14);
        content.addView(inputRow, inputRowLp);

        android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setHint("输入快递单号（5–32 位字母/数字）");
        input.setHintTextColor(muted);
        input.setTextColor(ink);
        input.setTextSize(15);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(64)});
        inputRow.addView(input, new LinearLayout.LayoutParams(0, -1, 1f));

        TextView pasteBtn = label("粘贴", 12, AppTheme.accentText(dark), true);
        pasteBtn.setGravity(Gravity.CENTER);
        pasteBtn.setPadding(dp(10), 0, dp(10), 0);
        pasteBtn.setBackground(ripplePill(AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 12, dark));
        pasteBtn.setContentDescription("从剪贴板粘贴并识别快递单号");
        LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(-2, dp(32));
        pasteLp.setMarginStart(dp(6));
        inputRow.addView(pasteBtn, pasteLp);

        TextView error = label("", 12, AppTheme.accentText(dark), false);
        error.setVisibility(View.GONE);
        LinearLayout.LayoutParams errorLp = new LinearLayout.LayoutParams(-1, -2);
        errorLp.topMargin = dp(7);
        content.addView(error, errorLp);

        TextView platformNote = label("提示：自动识别会优先用已登录的淘宝/菜鸟或拼多多后台查件；结果保存在本机列表。",
            11, muted, false);
        platformNote.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(8);
        content.addView(platformNote, noteLp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(-1, dp(44));
        buttonsLp.topMargin = dp(16);
        content.addView(buttons, buttonsLp);

        TextView cancel = label("取消", 14, muted, true);
        TextView confirm = label("后台查询并添加", 14, Color.WHITE, true);
        cancel.setGravity(Gravity.CENTER);
        confirm.setGravity(Gravity.CENTER);
        cancel.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 22, dark));
        confirm.setBackground(rippleFilled(AppTheme.ACCENT, 22));
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(44), 1f));
        LinearLayout.LayoutParams confirmLp = new LinearLayout.LayoutParams(0, dp(44), 1.45f);
        confirmLp.setMarginStart(dp(10));
        buttons.addView(confirm, confirmLp);

        AlertDialog dialog = new AlertDialog.Builder(this).setView(content).create();
        dialog.setCanceledOnTouchOutside(true);

        pasteBtn.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) {
                error.setText("剪贴板里暂时没有内容");
                error.setVisibility(View.VISIBLE);
                return;
            }
            CharSequence clipText = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            String rawClip = clipText == null ? "" : clipText.toString();
            String extracted = WaybillResultParser.extractWaybill(rawClip);
            if (extracted.isEmpty()) {
                error.setText("未从剪贴板识别到快递单号，请手动输入");
                error.setVisibility(View.VISIBLE);
                return;
            }
            error.setVisibility(View.GONE);
            input.setText(extracted);
            input.setSelection(extracted.length());
        });

        Runnable submitAction = () -> {
            String rawText = input.getText().toString();
            String waybill = WaybillResultParser.extractWaybill(rawText);
            if (waybill.isEmpty()) {
                waybill = rawText.replaceAll("\\s+", "").replace("-", "").toUpperCase(java.util.Locale.ROOT);
            }
            if (!waybill.matches("[A-Z0-9]{5,32}")) {
                error.setText("请输入 5–32 位字母或数字的完整快递单号");
                error.setVisibility(View.VISIBLE);
                return;
            }
            PickupEntry existingOfficial = findOfficialByWaybill(waybill);
            if (existingOfficial != null && !existingOfficial.code.isEmpty()) {
                dialog.dismiss();
                android.widget.Toast.makeText(this,
                    "该包裹已在列表中，取件码：" + existingOfficial.code, android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            dialog.dismiss();
            startBackgroundWaybillQuery(platform[0], waybill);
        };

        cancel.setOnClickListener(v -> dialog.dismiss());
        confirm.setOnClickListener(v -> submitAction.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                    || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                submitAction.run();
                return true;
            }
            return false;
        });

        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
    }

    private void startBackgroundWaybillQuery(String platform, String waybill) {
        if (waybillQueryManager == null) return;
        ManualQuery existing = findManualQuery(waybill);
        if (existing != null) {
            manualQueries.remove(existing);
        }
        String initialStatus = "auto".equals(platform)
            ? "正在后台自动查询取件码…"
            : "正在后台通过" + platformDisplayName(platform) + "查询取件码…";
        ManualQuery item = new ManualQuery(
            platform, waybill,
            existing != null ? existing.code : "",
            existing != null ? existing.station : "",
            existing != null ? existing.detail : "快递单号 " + waybill,
            ManualQuery.STATUS_QUERYING, initialStatus);
        manualQueries.add(0, item);
        saveManualQueries();
        parcelListSignature = "";
        renderParcelList();
        if (parcelScroll != null) parcelScroll.post(() -> parcelScroll.smoothScrollTo(0, 0));
        waybillQueryManager.enqueue(platform, waybill, preferPddFirst());
    }

    private void onWaybillQueryProgress(String waybill, String platform, String statusText) {
        ManualQuery item = findManualQuery(waybill);
        if (item == null) return;
        item.status = ManualQuery.STATUS_QUERYING;
        item.statusMessage = statusText;
        parcelListSignature = "";
        renderParcelList();
    }

    private void onWaybillQueryResult(WaybillQueryManager.Result result) {
        ManualQuery item = findManualQuery(result.waybill);
        if (item == null) {
            // User already cancelled or deleted it while querying.
            return;
        }
        if (result.success && !result.code.isEmpty()) {
            item.platform = result.platform.isEmpty() ? item.platform : result.platform;
            item.code = result.code;
            item.station = result.station;
            item.detail = result.detail.isEmpty() ? ("快递单号 " + result.waybill) : result.detail;
            item.status = ManualQuery.STATUS_FOUND;
            item.statusMessage = "";
            saveManualQueries();
            parcelListSignature = "";
            renderParcelList();
            android.widget.Toast.makeText(this,
                "已添加到列表 · 取件码：" + result.code, android.widget.Toast.LENGTH_LONG).show();
            // Gently refresh official parcels too in case the official page added it to the account.
            if (parcelPolling) {
                parcelHandler.removeCallbacks(parcelPoll);
                parcelHandler.postDelayed(parcelPoll, 900L);
            }
            return;
        }
        if (result.problem == WaybillResultParser.Problem.LOGIN_REQUIRED) {
            item.status = ManualQuery.STATUS_LOGIN_REQUIRED;
        } else if (result.problem == WaybillResultParser.Problem.CAPTCHA_REQUIRED) {
            item.status = ManualQuery.STATUS_CAPTCHA_REQUIRED;
        } else if (result.problem == WaybillResultParser.Problem.PHONE_VERIFY_REQUIRED) {
            item.status = ManualQuery.STATUS_PHONE_VERIFY;
        } else if (result.problem == WaybillResultParser.Problem.ALREADY_PICKED_UP) {
            item.code = "";
            item.status = ManualQuery.STATUS_PICKED_UP;
        } else if (result.problem == WaybillResultParser.Problem.IN_TRANSIT) {
            item.status = ManualQuery.STATUS_IN_TRANSIT;
        } else {
            item.status = ManualQuery.STATUS_PENDING;
        }
        item.statusMessage = result.message.isEmpty() ? "暂未查到取件码，请稍后重试" : result.message;
        saveManualQueries();
        parcelListSignature = "";
        renderParcelList();
    }

    private void cancelManualQuery(ManualQuery query) {
        if (waybillQueryManager != null) waybillQueryManager.cancel(query.waybill);
        if (query.code.isEmpty()) {
            manualQueries.remove(query);
        } else {
            query.status = ManualQuery.STATUS_FOUND;
            query.statusMessage = "";
        }
        saveManualQueries();
        parcelListSignature = "";
        renderParcelList();
    }

    private void retryManualQuery(ManualQuery query) {
        startBackgroundWaybillQuery(query.platform.isEmpty() ? "auto" : query.platform, query.waybill);
    }

    private void confirmRemoveManualWaybill(String waybill) {
        new AlertDialog.Builder(this).setTitle("删除该包裹记录？")
            .setMessage("只删除本机列表中的这条记录（单号 " + waybill + "），不会影响平台账号中的快递。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (dialog, which) -> {
                if (waybillQueryManager != null) waybillQueryManager.cancel(waybill);
                for (int i = manualQueries.size() - 1; i >= 0; i--) {
                    if (manualQueries.get(i).waybill.equalsIgnoreCase(waybill)) {
                        manualQueries.remove(i);
                    }
                }
                saveManualQueries();
                parcelListSignature = "";
                renderParcelList();
            }).show();
    }

    private void copyToClipboard(String labelText, String value, String toastText) {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null && value != null && !value.isEmpty()) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText(labelText, value));
            android.widget.Toast.makeText(this, toastText, android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private String parcelSignature(java.util.List<PickupEntry> merged,
            java.util.List<ManualQuery> querying, java.util.List<ManualQuery> pending) {
        StringBuilder signature = new StringBuilder(isDark() ? "dark:" : "light:");
        signature.append(parcelSnapshots.isEmpty()).append('|')
            .append(initialLoadSettled).append('|')
            .append(anyPlatformSignedIn()).append('|');
        for (ManualQuery q : querying) {
            signature.append("Q:").append(q.waybill).append('\u0001').append(q.platform)
                .append('\u0001').append(q.statusMessage).append('\u0002');
        }
        for (PickupEntry entry : merged) {
            signature.append("E:").append(entry.key).append('\u0001').append(entry.code).append('\u0001')
                .append(entry.station).append('\u0001').append(entry.detail).append('\u0001')
                .append(entry.sourceLabel()).append('\u0002');
        }
        for (ManualQuery q : pending) {
            signature.append("P:").append(q.waybill).append('\u0001').append(q.platform)
                .append('\u0001').append(q.status).append('\u0001').append(q.statusMessage).append('\u0002');
        }
        return signature.toString();
    }

    private void renderParcelList() {
        if (parcelList == null) return;
        java.util.List<PickupEntry> merged = mergedParcels();
        java.util.Set<String> activeKeys = new java.util.HashSet<>();
        for (PickupEntry e : merged) activeKeys.add(e.key);

        java.util.List<ManualQuery> querying = new java.util.ArrayList<>();
        java.util.List<ManualQuery> pending = new java.util.ArrayList<>();
        for (ManualQuery q : manualQueries) {
            if (ManualQuery.STATUS_QUERYING.equals(q.status)) {
                querying.add(q);
            } else if (q.code.isEmpty() && !activeKeys.contains("waybill:" + q.waybill.toLowerCase(java.util.Locale.ROOT))) {
                pending.add(q);
            }
        }

        // Update header count badge & subtitle
        int totalVisible = merged.size() + querying.size() + pending.size();
        if (dashboardCountBadge != null) {
            if (totalVisible > 0) {
                dashboardCountBadge.setText(String.valueOf(totalVisible));
                dashboardCountBadge.setVisibility(View.VISIBLE);
            } else {
                dashboardCountBadge.setVisibility(View.GONE);
            }
        }
        if (dashboardSummary != null) {
            if (!querying.isEmpty()) {
                dashboardSummary.setText("正在后台查询 " + querying.size() + " 个包裹…");
            } else if (!merged.isEmpty()) {
                dashboardSummary.setText("四平台自动聚合 · 点按卡片复制取件码");
            } else {
                dashboardSummary.setText("四平台自动聚合 · 同单去重");
            }
        }

        String signature = parcelSignature(merged, querying, pending);
        if (signature.equals(parcelListSignature)) return;
        parcelListSignature = signature;
        parcelList.removeAllViews();
        boolean dark = isDark();

        if (totalVisible == 0) {
            parcelList.addView(buildEmptyParcelState(dark), new LinearLayout.LayoutParams(-1, -2));
        } else {
            for (ManualQuery q : querying) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = dp(10);
                parcelList.addView(queryingParcelCard(q, dark), lp);
            }
            for (PickupEntry entry : merged) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = dp(10);
                parcelList.addView(parcelCard(entry, dark), lp);
            }
            for (ManualQuery q : pending) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = dp(10);
                parcelList.addView(pendingParcelCard(q, dark), lp);
            }
        }
        TextView footnote = label("跨平台同单自动去重 · 账号登录与号码管理请点右上角「完整页面」",
            11, AppTheme.muted(dark), false);
        footnote.setGravity(Gravity.CENTER);
        footnote.setLineSpacing(dp(2), 1f);
        footnote.setPadding(dp(8), dp(6), dp(8), dp(10));
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(-1, -2);
        footLp.topMargin = dp(2);
        parcelList.addView(footnote, footLp);
    }

    private LinearLayout buildEmptyParcelState(boolean dark) {
        boolean anySigned = anyPlatformSignedIn();
        boolean stillLoading = parcelSnapshots.isEmpty() && !initialLoadSettled;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(20), dp(24), dp(20), dp(22));
        GradientDrawable shape = background(AppTheme.surface(dark), 20);
        shape.setStroke(dp(1), AppTheme.border(dark));
        card.setBackground(shape);
        card.setElevation(dark ? 0f : dp(1));

        FrameLayout iconBadge = new FrameLayout(this);
        iconBadge.setBackground(background(AppTheme.accentSoft(dark), 24));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_station);
        icon.setColorFilter(AppTheme.ACCENT);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp(24), dp(24));
        iconLp.gravity = Gravity.CENTER;
        iconBadge.addView(icon, iconLp);
        card.addView(iconBadge, new LinearLayout.LayoutParams(dp(48), dp(48)));

        String heading;
        String desc;
        if (stillLoading) {
            heading = "正在同步各平台待取包裹…";
            desc = "稍等片刻即可自动汇总，也可以直接按快递单号后台查件。";
        } else if (!anySigned) {
            heading = "登录平台自动同步待取包裹";
            desc = "在「完整页面」登录淘宝、拼多多或京东后，到站取件码会自动汇总到这里。";
        } else {
            heading = "暂无待取包裹";
            desc = "包裹到站后会自动显示在这里，也可点「＋ 添加」直接按单号查件。";
        }

        TextView title = label(heading, 15, AppTheme.ink(dark), true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1, -2);
        titleLp.topMargin = dp(12);
        card.addView(title, titleLp);

        TextView note = label(desc, 12, AppTheme.muted(dark), false);
        note.setGravity(Gravity.CENTER);
        note.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(6);
        card.addView(note, noteLp);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams actionRowLp = new LinearLayout.LayoutParams(-2, -2);
        actionRowLp.topMargin = dp(16);

        if (!anySigned) {
            TextView loginBtn = label("去登录", 13, Color.WHITE, true);
            loginBtn.setGravity(Gravity.CENTER);
            loginBtn.setPadding(dp(18), 0, dp(18), 0);
            loginBtn.setBackground(rippleFilled(AppTheme.ACCENT, 18));
            loginBtn.setOnClickListener(v -> setFullPageMode(true));
            LinearLayout.LayoutParams loginLp = new LinearLayout.LayoutParams(-2, dp(36));
            loginLp.setMarginEnd(dp(10));
            actionRow.addView(loginBtn, loginLp);
        }

        TextView addBtn = label("＋ 按单号添加", 13, AppTheme.accentText(dark), true);
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setPadding(dp(16), 0, dp(16), 0);
        addBtn.setBackground(ripplePill(AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 18, dark));
        addBtn.setOnClickListener(v -> showAddWaybillDialog());
        actionRow.addView(addBtn, new LinearLayout.LayoutParams(-2, dp(36)));

        card.addView(actionRow, actionRowLp);
        return card;
    }

    private LinearLayout cardShell(boolean dark, int accentColor) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setBaselineAligned(false);
        outer.setGravity(Gravity.FILL_VERTICAL);
        GradientDrawable shape = background(AppTheme.surface(dark), 18);
        shape.setStroke(dp(1), AppTheme.border(dark));
        outer.setBackground(shape);
        outer.setElevation(dark ? 0f : dp(1));
        outer.setPadding(dp(10), dp(12), dp(14), dp(12));

        View strip = new View(this);
        strip.setMinimumHeight(dp(40));
        strip.setBackground(background(accentColor, 3));
        LinearLayout.LayoutParams stripLp = new LinearLayout.LayoutParams(dp(4), -1);
        stripLp.setMarginEnd(dp(11));
        stripLp.topMargin = dp(2);
        stripLp.bottomMargin = dp(2);
        outer.addView(strip, stripLp);
        return outer;
    }

    private LinearLayout queryingParcelCard(ManualQuery query, boolean dark) {
        int accent = AppTheme.sourceAccent("查询中", dark);
        LinearLayout card = cardShell(dark, accent);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        card.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView wb = label("单号 " + query.waybill, 14, AppTheme.ink(dark), true);
        wb.setFontFeatureSettings("tnum");
        wb.setSingleLine(true);
        wb.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        top.addView(wb, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView badge = label("后台查询中", 10, accent, true);
        badge.setSingleLine(true);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(background(AppTheme.sourceSoftBg("查询中", dark), 10));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.setMarginStart(dp(8));
        top.addView(badge, badgeLp);
        body.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams statusRowLp = new LinearLayout.LayoutParams(-1, -2);
        statusRowLp.topMargin = dp(10);

        android.widget.ProgressBar spinner = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent));
        LinearLayout.LayoutParams spinLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        spinLp.setMarginEnd(dp(8));
        statusRow.addView(spinner, spinLp);

        TextView statusText = label(
            query.statusMessage.isEmpty() ? "正在后台查询取件码…" : query.statusMessage,
            12, AppTheme.muted(dark), false);
        statusText.setMaxLines(2);
        statusRow.addView(statusText, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView cancelBtn = label("取消", 12, AppTheme.muted(dark), true);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setPadding(dp(10), 0, dp(10), 0);
        cancelBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 14, dark));
        cancelBtn.setOnClickListener(v -> cancelManualQuery(query));
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-2, dp(28));
        cancelLp.setMarginStart(dp(8));
        statusRow.addView(cancelBtn, cancelLp);

        body.addView(statusRow, statusRowLp);
        return card;
    }

    private LinearLayout pendingParcelCard(ManualQuery query, boolean dark) {
        boolean needLogin = ManualQuery.STATUS_LOGIN_REQUIRED.equals(query.status);
        boolean inTransit = ManualQuery.STATUS_IN_TRANSIT.equals(query.status);
        boolean pickedUp = ManualQuery.STATUS_PICKED_UP.equals(query.status);
        boolean needPhoneVerify = ManualQuery.STATUS_PHONE_VERIFY.equals(query.status);
        int accent;
        int badgeBg;
        if (pickedUp) {
            accent = dark ? 0xff4ade80 : 0xff15803d;
            badgeBg = dark ? 0x264ade80 : 0x1615803d;
        } else if (inTransit) {
            accent = AppTheme.sourceAccent("查询中", dark);
            badgeBg = AppTheme.sourceSoftBg("查询中", dark);
        } else {
            accent = AppTheme.accentText(dark);
            badgeBg = AppTheme.accentSoft(dark);
        }
        LinearLayout card = cardShell(dark, accent);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        card.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView wb = label("单号 " + query.waybill, 14, AppTheme.ink(dark), true);
        wb.setFontFeatureSettings("tnum");
        wb.setSingleLine(true);
        wb.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        top.addView(wb, new LinearLayout.LayoutParams(0, -2, 1f));

        String badgeLabel;
        if (pickedUp) badgeLabel = "已取件";
        else if (needLogin) badgeLabel = "需登录查询";
        else if (inTransit) badgeLabel = "包裹未到站";
        else if (needPhoneVerify) badgeLabel = "需核验尾号";
        else badgeLabel = "暂未查到";
        TextView badge = label(badgeLabel, 10, accent, true);
        badge.setSingleLine(true);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(background(badgeBg, 10));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.setMarginStart(dp(8));
        top.addView(badge, badgeLp);
        body.addView(top, new LinearLayout.LayoutParams(-1, -2));

        TextView msg = label(
            query.statusMessage.isEmpty() ? "暂未查到取件码（可能未到站）" : query.statusMessage,
            12, AppTheme.muted(dark), false);
        msg.setLineSpacing(dp(2), 1f);
        msg.setMaxLines(3);
        LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(-1, -2);
        msgLp.topMargin = dp(6);
        body.addView(msg, msgLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, -2);
        actionsLp.topMargin = dp(10);

        if (needLogin || needPhoneVerify) {
            TextView actionBtn = label(needPhoneVerify ? "去核验" : "去登录", 12, Color.WHITE, true);
            actionBtn.setGravity(Gravity.CENTER);
            actionBtn.setPadding(dp(12), 0, dp(12), 0);
            actionBtn.setBackground(rippleFilled(AppTheme.ACCENT, 14));
            actionBtn.setOnClickListener(v -> {
                int targetTab = "pdd".equals(query.platform) ? TAB_PDD
                    : ("taobao".equals(query.platform) ? TAB_TAOBAO : (signedIn[TAB_TAOBAO] && !signedIn[TAB_PDD] ? TAB_PDD : TAB_TAOBAO));
                openPlatformLogin(targetTab);
            });
            LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(-2, dp(30));
            actionLp.setMarginEnd(dp(8));
            actions.addView(actionBtn, actionLp);
        }

        if (!pickedUp) {
            TextView retryBtn = label("重新查询", 12, AppTheme.accentText(dark), true);
            retryBtn.setGravity(Gravity.CENTER);
            retryBtn.setPadding(dp(12), 0, dp(12), 0);
            retryBtn.setBackground(ripplePill(AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 14, dark));
            retryBtn.setOnClickListener(v -> retryManualQuery(query));
            LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, dp(30));
            retryLp.setMarginEnd(dp(8));
            actions.addView(retryBtn, retryLp);
        }

        TextView delBtn = label("删除", 12, AppTheme.muted(dark), true);
        delBtn.setGravity(Gravity.CENTER);
        delBtn.setPadding(dp(10), 0, dp(10), 0);
        delBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 14, dark));
        delBtn.setOnClickListener(v -> confirmRemoveManualWaybill(query.waybill));
        actions.addView(delBtn, new LinearLayout.LayoutParams(-2, dp(30)));

        body.addView(actions, actionsLp);
        card.setOnLongClickListener(v -> {
            confirmRemoveManualWaybill(query.waybill);
            return true;
        });
        return card;
    }

    private LinearLayout parcelCard(PickupEntry entry, boolean dark) {
        String sourceText = entry.sourceLabel();
        int accent = AppTheme.sourceAccent(sourceText, dark);
        LinearLayout card = cardShell(dark, accent);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        card.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView station = label(entry.station.isEmpty() ? "待取包裹" : entry.station, 13, AppTheme.ink(dark), true);
        station.setMaxLines(2);
        station.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams stationLp = new LinearLayout.LayoutParams(0, -2, 1f);
        stationLp.rightMargin = dp(8);
        top.addView(station, stationLp);

        TextView badge = label(sourceText, 10, accent, true);
        badge.setSingleLine(true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(background(AppTheme.sourceSoftBg(sourceText, dark), 10));
        badge.setContentDescription("来源平台：" + sourceText);
        top.addView(badge, new LinearLayout.LayoutParams(-2, -2));
        body.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout codeRow = new LinearLayout(this);
        codeRow.setOrientation(LinearLayout.HORIZONTAL);
        codeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams codeRowLp = new LinearLayout.LayoutParams(-1, -2);
        codeRowLp.topMargin = dp(8);

        TextView code = label(entry.code.isEmpty() ? "官方页面暂无取件码" : entry.code,
            entry.code.isEmpty() ? 15 : 26, AppTheme.ink(dark), true);
        code.setFontFeatureSettings("tnum");
        if (!entry.code.isEmpty()) code.setLetterSpacing(0.03f);
        codeRow.addView(code, new LinearLayout.LayoutParams(0, -2, 1f));

        if (!entry.code.isEmpty()) {
            TextView copyBtn = label("复制", 11, AppTheme.muted(dark), true);
            copyBtn.setGravity(Gravity.CENTER);
            copyBtn.setPadding(dp(10), 0, dp(10), 0);
            copyBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 13, dark));
            copyBtn.setOnClickListener(v -> copyToClipboard("取件码", entry.code, "已复制取件码：" + entry.code));
            LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(-2, dp(26));
            copyLp.setMarginStart(dp(8));
            codeRow.addView(copyBtn, copyLp);
        }
        body.addView(codeRow, codeRowLp);

        ManualQuery manual = sourceText.contains("手动查询") ? findManualQueryByEntry(entry) : null;
        if (!entry.detail.isEmpty() || manual != null) {
            LinearLayout footer = new LinearLayout(this);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(-1, -2);
            footerLp.topMargin = dp(6);

            if (!entry.detail.isEmpty()) {
                TextView detail = label(entry.detail, 12, AppTheme.muted(dark), false);
                detail.setMaxLines(3);
                detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
                detail.setLineSpacing(dp(2), 1f);
                footer.addView(detail, new LinearLayout.LayoutParams(0, -2, 1f));
            } else {
                footer.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            }

            if (manual != null) {
                TextView recheck = label("重查", 11, AppTheme.accentText(dark), true);
                recheck.setPadding(dp(6), dp(2), dp(6), dp(2));
                recheck.setOnClickListener(v -> retryManualQuery(manual));
                LinearLayout.LayoutParams recheckLp = new LinearLayout.LayoutParams(-2, -2);
                recheckLp.setMarginStart(dp(6));
                footer.addView(recheck, recheckLp);

                TextView remove = label("删除", 11, AppTheme.muted(dark), false);
                remove.setPadding(dp(6), dp(2), dp(2), dp(2));
                remove.setOnClickListener(v -> confirmRemoveManualWaybill(manual.waybill));
                LinearLayout.LayoutParams removeLp = new LinearLayout.LayoutParams(-2, -2);
                removeLp.setMarginStart(dp(4));
                footer.addView(remove, removeLp);
            }
            body.addView(footer, footerLp);
        }

        if (!entry.code.isEmpty()) {
            card.setClickable(true);
            card.setOnClickListener(v -> copyToClipboard("取件码", entry.code, "已复制取件码：" + entry.code));
        }
        card.setContentDescription((entry.station.isEmpty() ? "" : entry.station + "，")
            + (entry.code.isEmpty() ? "暂无取件码" : "取件码 " + entry.code)
            + "，来源 " + sourceText);
        if (manual != null) {
            card.setOnLongClickListener(v -> {
                confirmRemoveManualWaybill(manual.waybill);
                return true;
            });
        }
        return card;
    }

    private View platformTitle(int index, String name, int icon) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView image = new ImageView(this);
        image.setImageResource(icon);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(7));
                outline.setAlpha(1f);
            }
        });
        image.setClipToOutline(true);
        LinearLayout.LayoutParams iconLayout = size(28, 28);
        iconLayout.setMarginEnd(dp(8));
        row.addView(image, iconLayout);
        TextView title = label(name, 18, AppTheme.ink(isDark()), true);
        title.setSingleLine(true);
        titleLabels[index] = title;
        row.addView(title);
        return row;
    }

    private void applyKeyboardPadding(int keyboardBottom, int systemBottom) {
        if (viewport == null) return;
        int footer = bottomBar == null || bottomBar.getHeight() == 0 ? dp(64) : bottomBar.getHeight();
        int padding = Math.max(0, keyboardBottom - systemBottom - footer - dp(1));
        if (viewport.getPaddingBottom() == padding) return;
        boolean imeOpen = padding > 0;
        viewport.setSwipeEnabled(!imeOpen && !SiteDataClearer.isBusy());
        if (bottomBar != null) {
            bottomBar.setSwipeEnabled(!imeOpen && !SiteDataClearer.isBusy());
        }
        viewport.setPadding(0, 0, 0, padding);
        if (padding > 0 && selected == TAB_PDD) pddPage.post(pddPage::scrollFocusedInput);
        if (imeOpen && selected == TAB_JD) jdPage.post(jdPage::scrollFocusedInput);
        if (imeOpen && selected == TAB_CAINIAO) cainiaoPage.post(cainiaoPage::scrollFocusedInput);
        final WebView web = taobaoInputView();
        if (padding > 0 && selected == TAB_TAOBAO && web != null) {
            web.post(() -> {
                if (isFinishing() || isDestroyed() || taobaoInputView() != web || selected != TAB_TAOBAO) return;
                web.evaluateJavascript("(function(){var e=document.activeElement;if(e&&e.matches('input,textarea,[contenteditable=true]'))e.scrollIntoView({block:'center',inline:'nearest'});})()", null);
            });
        }
    }

    private WebView taobaoInputView() {
        if (phoneAddView != null && phoneAddView.getVisibility() == View.VISIBLE) return phoneAddView;
        if (popupInlineWorkflow && popupView != null && popupView.getVisibility() == View.VISIBLE) return popupView;
        return combinedDisplayed ? null : browser;
    }

    private void openMyCodes() {
        startActivity(new Intent(this, CustomIdentityActivity.class));
    }

    private void openTaobaoIdentity() {
        android.content.Intent link = new android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse(UrlPolicy.TAOBAO_ENTRY));
        link.addCategory(android.content.Intent.CATEGORY_BROWSABLE);
        link.setPackage(TAOBAO_PACKAGE);
        try {
            startActivity(link);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            android.widget.Toast.makeText(this, "无法打开淘宝身份码，请确认已安装或更新淘宝 App",
                android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void openPinduoduoIdentity() {
        android.content.Intent direct = new android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse(UrlPolicy.PDD_IDENTITY_APP_LINK));
        direct.addCategory(android.content.Intent.CATEGORY_BROWSABLE);
        direct.setPackage(PDD_PACKAGE);
        try {
            startActivity(direct);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            android.widget.Toast.makeText(this, "无法打开身份码，请先安装或更新拼多多 App",
                android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void openPinduoduoApp() {
        Intent scanner = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(UrlPolicy.PDD_QR_SCAN_APP_LINK));
        scanner.addCategory(Intent.CATEGORY_BROWSABLE);
        scanner.setPackage(PDD_PACKAGE);
        scanner.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(scanner);
            android.widget.Toast.makeText(this,
                "二维码已存相册，请点「相册」选择最新二维码确认",
                android.widget.Toast.LENGTH_LONG).show();
            return;
        } catch (android.content.ActivityNotFoundException | SecurityException ignored) {}

        Intent launch = getPackageManager().getLaunchIntentForPackage(PDD_PACKAGE);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        } else {
            launch = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("pinduoduo://com.xunmeng.pinduoduo/"));
            launch.addCategory(Intent.CATEGORY_BROWSABLE);
            launch.setPackage(PDD_PACKAGE);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            startActivity(launch);
            android.widget.Toast.makeText(this,
                "二维码已保存到相册，请在拼多多「扫一扫 → 相册」选择确认",
                android.widget.Toast.LENGTH_LONG).show();
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            android.widget.Toast.makeText(this, "二维码已保存到系统相册，可用其他设备打开拼多多扫码",
                android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void buildTransitionPanel() {
        transitionPanel = new PickupLoadingView(this, false);
        transitionPanel.setDark(isDark());
        transitionPanel.setVisibility(View.GONE);
        browserFrame.addView(transitionPanel, new FrameLayout.LayoutParams(-1, -1));
    }

    private void startShimmer() {
        transitionPanel.setAnimating(activityResumed && selected == TAB_TAOBAO && opened[TAB_TAOBAO]);
    }

    private void stopShimmer() {
        transitionPanel.setAnimating(false);
    }

    private void showTransition() {
        if (transitionPanel == null || combinedMarkup == null || taobaoLoadFailed) return;
        if (!taobaoLoginVisible) {
            taobaoLoad.begin();
            updateTaobaoDeadline();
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
        if (transitionPanel == null) return;
        final int token = ++transitionGeneration;
        transitionPanel.animate().cancel();
        if (!fade) { stopShimmer(); transitionPanel.setVisibility(View.GONE); transitionPanel.setAlpha(1f); return; }
        transitionPanel.animate().alpha(0f).setDuration(PickupLoadingView.FADE_DURATION).withEndAction(() -> {
            if (token == transitionGeneration) { stopShimmer(); transitionPanel.setVisibility(View.GONE); transitionPanel.setAlpha(1f); }
        }).start();
    }

    private void waitForMergedPresentation(WebView view, final int generation) {
        if (isFinishing() || isDestroyed() || generation != combineGeneration || browser != view || combinedMarkup == null) return;
        String ready = "(function(){var a=document.getElementById('identity-content'),b=document.getElementById('parcels-content');"
            + "if(!a||!b||!window.HandyPickupMotion)return null;"
            + "var r=!!(a.dataset.ready&&b.dataset.ready);if(r){HandyPickupMotion.cancel(a);HandyPickupMotion.cancel(b);}"
            + "return {width:innerWidth,identity:a.getBoundingClientRect().height,parcels:b.getBoundingClientRect().height,"
            + "heading:document.querySelector('.hc-heading').getBoundingClientRect().height,ready:r,"
            + "settled:HandyPickupMotion.isSettled(a)&&HandyPickupMotion.isSettled(b)};})()";
        view.evaluateJavascript(ready, complete -> {
            if (generation != combineGeneration || browser != view || isFinishing() || isDestroyed()) return;
            boolean readyCards = false;
            try {
                org.json.JSONObject geometry = new org.json.JSONObject(complete);
                readyCards = geometry.getBoolean("ready");
                if (!transitionRevealQueued && transitionPanel.getVisibility() == View.VISIBLE
                        && (readyCards && geometry.optBoolean("settled") || SystemClock.elapsedRealtime() - transitionStarted >= 12000)) {
                    final int token = transitionGeneration;
                    transitionRevealQueued = true;
                    view.postVisualStateCallback(generation, new WebView.VisualStateCallback() {
                        @Override public void onComplete(long requestId) {
                            if (generation != combineGeneration || browser != view || token != transitionGeneration
                                    || isFinishing() || isDestroyed()) return;
                            if (selected != TAB_TAOBAO) {
                                stopTaobaoDeadline();
                                hideTransition(false);
                                view.onPause();
                                onTabSettled(TAB_TAOBAO);
                                return;
                            }
                            transitionPanel.morphTo((float)geometry.optDouble("width"), (float)geometry.optDouble("identity"),
                                (float)geometry.optDouble("parcels"), (float)geometry.optDouble("heading"), () -> {
                                    if (generation == combineGeneration && browser == view && token == transitionGeneration) {
                                        hideTransition(true);
                                        onTabSettled(TAB_TAOBAO);
                                    }
                                });
                        }
                    });
                }
            } catch (org.json.JSONException notReady) { /* The merged document is still being prepared. */ }
            if (transitionRevealQueued || SystemClock.elapsedRealtime() - transitionStarted >= 12000) {
                stopTaobaoDeadline();
                if (!transitionRevealQueued && transitionPanel.getVisibility() == View.VISIBLE) {
                    hideTransition(selected == TAB_TAOBAO);
                    if (selected != TAB_TAOBAO) view.onPause();
                    onTabSettled(TAB_TAOBAO);
                }
            } else view.postDelayed(() -> waitForMergedPresentation(view, generation), 60);
        });
    }

    private void updateTaobaoDeadline() {
        taobaoHandler.removeCallbacks(taobaoDeadline);
        long now = SystemClock.elapsedRealtime();
        if (activityResumed && selected == TAB_TAOBAO && popupView == null) taobaoLoad.resume(now);
        else taobaoLoad.pause(now);
        long delay = taobaoLoad.delay(now);
        if (delay >= 0) taobaoHandler.postDelayed(taobaoDeadline, delay);
    }

    private void stopTaobaoDeadline() {
        taobaoHandler.removeCallbacks(taobaoDeadline);
        taobaoHandler.removeCallbacks(taobaoLoginFallback);
        taobaoLoad.stop();
    }

    private void resetTaobaoLoad() {
        stopTaobaoDeadline();
        taobaoHandler.removeCallbacks(taobaoLoginFallback);
        taobaoLoadFailed = taobaoLoginVisible = false;
    }

    private void checkTaobaoDeadline() {
        if (taobaoLoad.delay(SystemClock.elapsedRealtime()) != 0) {
            updateTaobaoDeadline();
            return;
        }
        if (taobaoLoginVisible) {
            failTaobaoLoad("淘宝登录页暂未加载完成",
                "请检查网络后点“重新打开网页”重试。若仍无法打开，请检查 Android System WebView 是否需要更新。重新打开会保留已有登录状态。", false);
        } else {
            failTaobaoLoad("淘宝取件信息暂未加载完成",
                "官方网页暂未准备就绪，请检查网络后点“重新打开网页”重试。重新打开会保留已有登录状态。", true);
        }
    }

    private void buildErrorPanel() {
        boolean dark = isDark();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout errorPanel = new LinearLayout(this);
        errorPanelView = errorPanel;
        errorPanel.setGravity(Gravity.CENTER);
        errorPanel.setOrientation(LinearLayout.VERTICAL);
        errorPanel.setPadding(dp(28), dp(24), dp(28), dp(80));
        errorPanel.setBackgroundColor(AppTheme.surface(dark));
        TextView errorTitle = label("", 16, AppTheme.ink(dark), true);
        errorTitle.setTag("error_title");
        errorTitle.setGravity(Gravity.CENTER);
        errorPanel.addView(errorTitle, size(-1, -2));
        TextView errorDetail = label("", 12, AppTheme.muted(dark), false);
        errorDetail.setTag("error_detail");
        errorDetail.setPadding(0, dp(16), 0, dp(24));
        errorDetail.setGravity(Gravity.CENTER);
        errorDetail.setLineSpacing(dp(5), 1f);
        errorPanel.addView(errorDetail, size(-1, -2));
        Button openIdentity = button("打开淘宝身份码", false);
        openIdentity.setTag("error_open_identity");
        openIdentity.setVisibility(View.GONE);
        openIdentity.setOnClickListener(v -> openTaobaoIdentity());
        LinearLayout.LayoutParams actionSize = size(-1, 48);
        actionSize.bottomMargin = dp(10);
        errorPanel.addView(openIdentity, actionSize);
        Button retry = button("重新打开网页", true);
        retry.setOnClickListener(v -> reloadTaobao());
        errorPanel.addView(retry, size(-1, 48));
        Button resetTaobao = button("清除淘宝缓存并重新登录", false);
        resetTaobao.setTag("error_reset_taobao");
        resetTaobao.setVisibility(View.GONE);
        resetTaobao.setOnClickListener(v -> confirmResetTaobaoSiteData());
        LinearLayout.LayoutParams resetSize = size(-1, 48);
        resetSize.topMargin = dp(10);
        errorPanel.addView(resetTaobao, resetSize);
        scroll.addView(errorPanel);
        scroll.setTag("error_overlay");
        scroll.setVisibility(View.GONE);
        browserFrame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    }

    private void selectPage(int index) {
        if (SiteDataClearer.isBusy()) return;
        int target = Math.max(0, Math.min(PAGE_COUNT - 1, index));
        preparePreview();
        if (!selectionInitialized) {
            selectionInitialized = true;
            completeSelection(target);
        } else {
            if (bottomBar != null) bottomBar.setGlassActive(true);
            if (target != selected && identityBadge != null) identityBadge.setAlpha(0f);
            animateSwitch(target);
        }
    }

    private void preparePreview() {
        if (!opened[TAB_TAOBAO]) {
            transitionPanel.setVisibility(View.VISIBLE);
            transitionPanel.setAlpha(1f);
            transitionPanel.resetGeometry();
        }
        if (!opened[TAB_PDD]) pddPage.idlePage();
    }

    private SwipeFrameLayout.Listener pageSwipeListener() {
        return new SwipeFrameLayout.Listener() {
            @Override public boolean allowsSwipe() { return selected != TAB_JD || !jdPage.blocksPageSwipe(); }
            @Override public boolean isSettling() { return switchAnimation != null; }
            @Override public void onDragStarted() {
                cancelSwitchAnimation();
                preparePreview();
                pageDragging = true;
                dragStart = switchMotion.position();
                if (identityBadge != null) identityBadge.setAlpha(0f);
                if (bottomBar != null) bottomBar.setGlassActive(true);
            }
            @Override public void onDrag(float deltaX) {
                if (!pageDragging) return;
                switchMotion.drag(dragStart, deltaX, viewport.getWidth());
                renderSwitchPosition();
            }
            @Override public void onRelease(boolean cancelled, float velocityX, float distanceX) {
                if (!pageDragging) return;
                pageDragging = false;
                float density = getResources().getDisplayMetrics().density;
                animateSwitch(switchMotion.target(cancelled, velocityX / density, distanceX / density));
            }
        };
    }

    private SwipeFrameLayout.Listener barScrubListener() {
        return new SwipeFrameLayout.Listener() {
            @Override public boolean isSettling() { return switchAnimation != null; }
            @Override public void onDragStarted() {
                cancelSwitchAnimation();
                preparePreview();
                pageDragging = true;
                dragStart = switchMotion.position();
                if (bottomBar != null) bottomBar.setGlassActive(true);
            }
            @Override public void onDrag(float deltaX) {
                if (!pageDragging) return;
                switchMotion.scrub(dragStart, deltaX, bottomBar.slotSpan());
                renderSwitchPosition();
            }
            @Override public void onRelease(boolean cancelled, float velocityX, float distanceX) {
                if (!pageDragging) return;
                pageDragging = false;
                float density = getResources().getDisplayMetrics().density;
                animateSwitch(switchMotion.target(cancelled, -velocityX / density, -distanceX / density));
            }
        };
    }

    private void cancelSwitchAnimation() {
        android.animation.ValueAnimator old = switchAnimation;
        switchAnimation = null;
        if (old != null) old.cancel();
    }

    private void animateSwitch(final int target) {
        cancelSwitchAnimation();
        pageDragging = false;
        if (switchMotion.position() == target || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            completeSelection(target);
            return;
        }
        final android.animation.ValueAnimator animation = android.animation.ValueAnimator.ofFloat(switchMotion.position(), target);
        switchAnimation = animation;
        updateNavigationEnabled();
        animation.setDuration(SwitchMotion.duration(target - switchMotion.position()));
        animation.setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f));
        animation.addUpdateListener(value -> {
            switchMotion.position((float) value.getAnimatedValue());
            renderSwitchPosition();
        });
        animation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator value) {
                if (switchAnimation != animation) return;
                switchAnimation = null;
                completeSelection(target);
            }
        });
        animation.start();
    }

    private void renderSwitchPosition() {
        if (switchMotion == null || viewport == null || bottomBar == null) return;
        float position = switchMotion.position();
        boolean moving = pageDragging || switchAnimation != null || Math.abs(position - Math.round(position)) > 0.001f;
        float width = viewport.getWidth();
        int titleHeight = titleViewport.getHeight() > 0 ? titleViewport.getHeight() : dp(40);
        int nearest = Math.round(position);
        for (int i = 0; i < PAGE_COUNT; i++) {
            View page = platformPages[i];
            page.setTranslationX(switchMotion.offset(i, width));
            page.setVisibility(opened[i] || (moving && width > 0 && Math.abs(i - position) <= 1.25f) || i == nearest
                ? View.VISIBLE : View.INVISIBLE);
            page.setImportantForAccessibility(!moving && i == selected
                ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            titleRows[i].setTranslationY(switchMotion.offset(i, titleHeight));
            titleRows[i].setAlpha(Math.max(0f, 1f - Math.abs(i - position)));
            titleRows[i].setImportantForAccessibility(!moving && i == selected
                ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
        if (moving) {
            ++scanGeneration;
            setScanBrightness(false);
            scanHandler.removeCallbacks(scanWatch);
            if (activityResumed) scanHandler.postDelayed(scanWatch, 500);
        }
        bottomBar.setSwitchPosition(position, moving);
        updateNavigationEnabled();
    }
    private void completeSelection(int target) {
        selectionInitialized = true;
        boolean changed = selected != target;
        selected = target;
        updateTaobaoDeadline();
        rememberTab(target);
        switchMotion.commit(target);
        for (int i = 0; i < navigation.length; i++) {
            boolean active = i == selected;
            navigation[i].setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            navigation[i].setSelected(active);
        }
        updateDashboardSelection();
        if (identityBadge != null) identityBadge.setAlpha(1f);
        if (bottomBar != null) bottomBar.setGlassActive(false);
        renderSwitchPosition();
        updateInlineBackButton();
        if (SiteDataClearer.isBusy()) return;
        if (changed) {
            android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(viewport.getWindowToken(), 0);
        }
        if (selected != TAB_JD) jdPage.pausePage();
        if (selected != TAB_CAINIAO) cainiaoPage.pausePage();
        if (selected != TAB_TAOBAO && browser != null && (combinedDisplayed || taobaoLoginVisible || taobaoLoadFailed)) {
            browser.onPause();
        }
        try {
            if (selected == TAB_TAOBAO) {
                pddPage.idlePage();
                if (combinedDisplayed && cainiaoPage.isLoginRequired()) loadCombined();
                else ensureBrowser();
                opened[TAB_TAOBAO] = true;
                if (browser != null) browser.onResume();
                if (transitionPanel.getVisibility() == View.VISIBLE) startShimmer();
            } else if (selected == TAB_JD) {
                stopShimmer();
                pddPage.idlePage();
                jdPage.showPage();
                opened[TAB_JD] = true;
            } else if (selected == TAB_CAINIAO) {
                stopShimmer();
                pddPage.idlePage();
                cainiaoPage.showPage();
                opened[TAB_CAINIAO] = true;
            } else {
                stopShimmer();
                pddPage.showPage();
                opened[TAB_PDD] = true;
            }
            armPrewarmFallback();
        } catch (RuntimeException error) {
            new AlertDialog.Builder(this).setTitle("无法启动网页组件")
                .setMessage("请在手机系统或应用商店更新 Android System WebView / Chrome 后重试。")
                .setPositiveButton("知道了", (d, w) -> finish()).show();
        }
    }

    private void ensureBrowser() {
        if (browser != null) return;
        browser = createBrowser(false);
        browserFrame.addView(browser, 0, new FrameLayout.LayoutParams(-1, -1));
        loadCombined();
    }

    private void loadCombined() {
        transitionStarted = SystemClock.elapsedRealtime();
        combineGeneration++;
        resetTaobaoLoad();
        hideError();
        updateNavigationEnabled();
        combinedMarkup = null;
        try {
            AssetManager assets = getAssets();
            officialIdentityScript = WebAssets.readText(assets, "official-identity.js");
            taobaoLoginChromeScript = WebAssets.readText(assets, "taobao-login-chrome.js");
            phoneThemeScript = WebAssets.readText(assets, "phone-theme.js");
            combinedGateScript = WebAssets.readText(assets, "login-ready.js").trim();
            String rawHtml = WebAssets.readText(assets, "taobao.html");
            rawHtml = rawHtml.replace("<html lang=\"zh-CN\">", "<html lang=\"zh-CN\" data-hc-theme=\""
                + (isDark() ? "dark" : "light") + "\"" + (fullPageMode ? "" : " data-hc-dashboard") + ">");
            combinedMarkup = rawHtml
                .replace("@@REFRESH_CONTROLLER@@", WebAssets.readText(assets, "refresh-controller.js"))
                .replace("@@OFFICIAL_IDENTITY@@", officialIdentityScript)
                .replace("@@PICKUP_MOTION@@", WebAssets.readText(assets, "pickup-motion.js"))
                .replace("@@DASHBOARD_PARCELS@@", WebAssets.readText(assets, "dashboard-parcels.js"))
                .replace("@@IDENTITY_URL@@", android.text.TextUtils.htmlEncode(UrlPolicy.TAOBAO_ENTRY))
                .replace("@@ADD_PACKAGE_URL@@", android.text.TextUtils.htmlEncode(UrlPolicy.TAOBAO_ADD_PACKAGE_ENTRY))
                .replace("@@PARCELS_URL@@", android.text.TextUtils.htmlEncode(UrlPolicy.TAOBAO_PARCELS_ENTRY))
                .replace("</body>", "<script>" + WebAssets.readText(assets, "dashboard-parcels.js") + "</script>\n</body>");
            combinedDisplayed = false;
            servedDirectCombined = false;
            showTransition();
            browser.loadUrl(UrlPolicy.TAOBAO_ENTRY);
        } catch (java.io.IOException error) {
            loadFailure(false, "无法读取本地取件页面，请重新安装应用后重试。");
        }
    }

    private boolean sameIdentityPage(String url) {
        return UrlPolicy.isTaobaoIdentityEntry(url);
    }

    private void renderCombined(WebView view, String url) {
        if (view != browser || taobaoLoadFailed || combinedDisplayed || combinedMarkup == null
                || combinedGateScript == null || !UrlPolicy.isAllowed(url)) return;
        waitForOfficialIdentity(view, ++combineGeneration);
    }

    private void waitForOfficialIdentity(WebView view, final int generation) {
        if (isFinishing() || isDestroyed() || generation != combineGeneration
                || browser != view || combinedMarkup == null || !UrlPolicy.isAllowed(view.getUrl())) return;
        if (sameIdentityPage(view.getUrl())) {
            applyCombined(view, generation);
            return;
        }
        view.evaluateJavascript(officialIdentityScript + "\n" + combinedGateScript, ready -> {
            if (generation != combineGeneration || browser != view || isFinishing() || isDestroyed()) return;
            if ("true".equals(ready) && sameIdentityPage(view.getUrl())) applyCombined(view, generation);
            else retryOfficialIdentity(view, generation, false);
        });
    }

    private void applyCombined(WebView view, final int generation) {
        if (combinedMarkup == null || !sameIdentityPage(view.getUrl())) return;
        if (needsFreshTaobaoLoad) {
            needsFreshTaobaoLoad = false;
            view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
        }
        String script = officialIdentityScript + "\n(function(){if(document.getElementById('handycode-merged'))return true;"
            + "if(!(" + combinedGateScript + "))return false;"
            + "document.open();document.write(" + org.json.JSONObject.quote(combinedMarkup)
            + ");document.close();"
            + "if(typeof window.HandyCodeSetDark==='function')window.HandyCodeSetDark(" + isDark() + ");"
            + "if(document.documentElement)document.documentElement.toggleAttribute('data-hc-dashboard',"
            + (!fullPageMode) + ");"
            + "return true;})()";
        view.evaluateJavascript(script, result -> {
            if (generation != combineGeneration || browser != view || isFinishing() || isDestroyed()) return;
            combinedDisplayed = "true".equals(result);
            if (combinedDisplayed) setSignedIn(TAB_TAOBAO, true);
            if (combinedDisplayed) waitForMergedPresentation(view, generation);
            if (!combinedDisplayed) retryOfficialIdentity(view, generation, false);
        });
    }

    private void prewarmTaobaoParcels(WebView view) {
        view.evaluateJavascript("(function(){if(document.getElementById('hc-parcels-prefetch')||!document.head)return;"
            + "var l=document.createElement('link');l.id='hc-parcels-prefetch';l.rel='prefetch';"
            + "l.href=" + org.json.JSONObject.quote(UrlPolicy.TAOBAO_PARCELS_ENTRY) + ";document.head.appendChild(l);})()", null);
    }

    private void refreshAfterLogin() {
        final WebView view = browser;
        final int generation = combineGeneration;
        view.evaluateJavascript("(function(){if(typeof window.HandyCodeRefresh==='function'){window.HandyCodeRefresh();return true;}return false;})()", handled -> {
            if (view != browser || generation != combineGeneration || isFinishing() || isDestroyed()) return;
            if (!"true".equals(handled)) loadCombined();
        });
    }

    private WebView createBrowser(boolean popup) {
        WebView web = new WebView(this);
        web.setBackgroundColor(AppTheme.bg(isDark()));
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
        if (!popup && needsFreshTaobaoLoad) {
            settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        }
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        TaobaoLoginTheme.apply(web, isDark());
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (popup || view != browser) return null;
                String url = request.getUrl().toString();
                if (request.isForMainFrame()) {
                    if (!cainiaoPage.isLoginRequired() && !taobaoForceRawEntry && !needsFreshTaobaoLoad
                            && combinedMarkup != null && "GET".equals(request.getMethod())
                            && UrlPolicy.isTaobaoIdentityEntry(url)) {
                        servedDirectCombined = true;
                        java.util.Map<String, String> headers = new java.util.HashMap<>();
                        headers.put("Cache-Control", "no-store");
                        return new WebResourceResponse("text/html", "UTF-8", 200, "OK", headers,
                            new java.io.ByteArrayInputStream(combinedMarkup.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    }
                    servedDirectCombined = false;
                } else if (servedDirectCombined && !taobaoForceRawEntry) {
                    java.util.Map<String, String> reqHeaders = request.getRequestHeaders();
                    String dest = reqHeaders != null ? reqHeaders.get("Sec-Fetch-Dest") : null;
                    String accept = reqHeaders != null ? reqHeaders.get("Accept") : null;
                    boolean docRequest = "iframe".equalsIgnoreCase(dest) || (accept != null && accept.contains("text/html"));
                    if (docRequest && UrlPolicy.isTaobaoAuthUrl(url)) {
                        view.post(() -> fallbackToRawTaobaoEntry(view));
                    }
                }
                return null;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (UrlPolicy.LOCAL_LOGOUT_ACTION.equals(request.getUrl().toString())) {
                    if (request.isForMainFrame() && request.hasGesture() && view == browser && combinedDisplayed) {
                        view.post(() -> { if (view == browser && combinedDisplayed) logoutPage(TAB_TAOBAO); });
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
                    if (view != browser || taobaoLoadFailed) return;
                    combinedDisplayed = false;
                    combineGeneration++;
                    taobaoLoginVisible = false;
                    taobaoHandler.removeCallbacks(taobaoLoginFallback);
                    updateNavigationEnabled();
                    if (combinedMarkup != null) showTransition();
                } else {
                    popupGeneration++;
                    if (popupView == view) {
                        // The transport only supplies the destination after the window is created.
                        // Keep it hidden until we know whether it belongs inline or in the login dialog.
                        popupInlineWorkflow = UrlPolicy.isTaobaoPhonePage(url) || UrlPolicy.isTaobaoAddPackagePage(url);
                    }
                }
            }
            @Override public void onPageFinished(WebView view, String url) {
                CookieManager.getInstance().flush();
                if (!popup && needsFreshTaobaoLoad) {
                    needsFreshTaobaoLoad = false;
                    view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
                }
                TaobaoLoginTheme.apply(view, isDark());
                prepareInlinePage(view, url);
                if (popup && !popupInlineWorkflow) installPresentationObserver(view);
                if (!popup) {
                    installPresentationObserver(view);
                    if (!taobaoLoadFailed && UrlPolicy.isTaobaoAuthUrl(url)) revealOfficialLogin(view);
                    else renderCombined(view, url);
                } else waitForPopupIdentity(view, ++popupGeneration);
            }
            @Override public void onPageCommitVisible(WebView view, String url) {
                if (!popup && needsFreshTaobaoLoad) {
                    needsFreshTaobaoLoad = false;
                    view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
                }
                TaobaoLoginTheme.apply(view, isDark());
                prepareInlinePage(view, url);
                if (!popup || !popupInlineWorkflow) installPresentationObserver(view);
                if (!popup && !taobaoLoadFailed) {
                    if (UrlPolicy.isTaobaoAuthUrl(url)) revealOfficialLogin(view);
                    else if (!combinedDisplayed && !taobaoLoginVisible) {
                        if (!servedDirectCombined && sameIdentityPage(url)) prewarmTaobaoParcels(view);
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
            @Override public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
                loadFailure(popup, "页面的安全连接验证失败。请检查手机日期、网络或稍后重试。");
            }
            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                view.post(() -> recoverBrowser(view, popup));
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(android.webkit.ConsoleMessage message) {
                if (TaobaoLoginTheme.acceptReady(web, message)) {
                    if (!popup && taobaoLoginVisible) revealOfficialLogin(web);
                    return true;
                }
                String value = message.message();
                if ((popup ? popupView != web || popupInlineWorkflow : browser != web) || combinedMarkup == null
                        || value == null || !value.startsWith("__HANDYCODE_PHASE__:")) return false;
                String phase = value.substring("__HANDYCODE_PHASE__:".length());
                if (popup) {
                    if ("login".equals(phase)) setSignedIn(TAB_TAOBAO, false);
                    else if ("ready".equals(phase) || "merged".equals(phase)) setSignedIn(TAB_TAOBAO, true);
                } else if (!taobaoLoadFailed) {
                    if ("login".equals(phase)) {
                        if (servedDirectCombined && !taobaoForceRawEntry) fallbackToRawTaobaoEntry(web);
                        else revealOfficialLogin(web);
                    } else if (!combinedDisplayed && ("loading".equals(phase) || "identity-loading".equals(phase)
                            || "ready".equals(phase))) {
                        taobaoLoginVisible = false;
                        if ("ready".equals(phase)) setSignedIn(TAB_TAOBAO, true);
                        showTransition();
                        if ("ready".equals(phase)) renderCombined(web, web.getUrl());
                    } else if ("merged".equals(phase) && !combinedDisplayed) {
                        combinedDisplayed = true;
                        setSignedIn(TAB_TAOBAO, true);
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
            @Override public void onPermissionRequest(android.webkit.PermissionRequest request) {
                request.deny();
            }
        });
        return web;
    }

    private void openPopup(Message message) {
        popupInlineWorkflow = false;
        popupView = createBrowser(true);
        popupView.setVisibility(View.INVISIBLE);
        browserFrame.addView(popupView, new FrameLayout.LayoutParams(-1, -1));
        updateTaobaoDeadline();
        attachPopup(message, popupView);
    }

    private void prepareInlinePage(WebView view, String url) {
        if ((view != popupView && view != phoneAddView) || !UrlPolicy.isAllowed(url)) return;
        if (!UrlPolicy.isTaobaoPhonePage(url) && !UrlPolicy.isTaobaoAddPhonePage(url) && !UrlPolicy.isTaobaoAddPackagePage(url)) {
            revealInlinePage(view);
            return;
        }
        // In WebView the official quick menu is empty, but still reserves its header height.
        view.evaluateJavascript(phoneThemeScript + "\nHandyCodePhoneTheme.setDark(" + isDark() + ");"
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
        disposePopup();
    }

    private void disposePopup() {
        if (popupView == null) return;
        popupGeneration++;
        final boolean inlineWorkflow = popupInlineWorkflow;
        closePhoneAdd(false);
        WebView closed = popupView;
        popupView = null; popupInlineWorkflow = false;
        closed.stopLoading();
        ((ViewGroup) closed.getParent()).removeView(closed);
        closed.destroy();
        updateInlineBackButton();
        updateTaobaoDeadline();
        if (browser != null) browser.setVisibility(View.VISIBLE);
        if (browser != null && combinedMarkup != null && !taobaoLoadFailed) {
            final WebView parent = browser;
            final int generation = combineGeneration;
            CookieManager.getInstance().flush();
            parent.postDelayed(() -> {
                if (isFinishing() || isDestroyed() || browser != parent || generation != combineGeneration || popupView != null) return;
                if (inlineWorkflow && combinedDisplayed) parent.evaluateJavascript("window.HandyCodeRefreshParcels?.()", null);
                else if (combinedDisplayed) refreshAfterLogin();
                else parent.loadUrl(UrlPolicy.TAOBAO_ENTRY);
            }, 300);
        }
    }

    private void openPhoneAdd(Message message) {
        phoneAddView = createBrowser(true);
        phoneAddView.setVisibility(View.INVISIBLE);
        browserFrame.addView(phoneAddView, new FrameLayout.LayoutParams(-1, -1));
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

    private void attachPopup(Message message, WebView view) {
        WebView.WebViewTransport transport = (WebView.WebViewTransport) message.obj;
        transport.setWebView(view);
        message.sendToTarget();
    }

    private void updateInlineBackButton() {
        if (inlineBackButton == null) return;
        boolean visible = (phoneAddView != null && phoneAddView.getVisibility() == View.VISIBLE)
            || (popupView != null && popupView.getVisibility() == View.VISIBLE);
        inlineBackButton.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) inlineBackButton.bringToFront();
    }

    private void waitForPopupIdentity(WebView view, final int generation) {
        if (isFinishing() || isDestroyed() || generation != popupGeneration || popupView != view
                || popupInlineWorkflow || combinedMarkup == null || combinedGateScript == null || !UrlPolicy.isAllowed(view.getUrl())) return;
        view.evaluateJavascript(officialIdentityScript + "\n" + combinedGateScript, ready -> {
            if (generation != popupGeneration || popupView != view || isFinishing() || isDestroyed()) return;
            if ("true".equals(ready) && sameIdentityPage(view.getUrl())) {
                CookieManager.getInstance().flush();
                closePopup();
            } else retryOfficialIdentity(view, generation, true);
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
        } else view.postDelayed(next, 180);
    }

    private void installPresentationObserver(WebView view) {
        if (combinedMarkup == null || officialIdentityScript == null || !UrlPolicy.isAllowed(view.getUrl())) return;
        view.evaluateJavascript(taobaoLoginChromeScript + "\n" + officialIdentityScript + "\nHandyCodeOfficialIdentity.watch(document)", null);
    }

    private void fallbackToRawTaobaoEntry(WebView view) {
        if (browser != view || !servedDirectCombined || taobaoForceRawEntry || isFinishing() || isDestroyed()) return;
        servedDirectCombined = false;
        taobaoForceRawEntry = true;
        setSignedIn(TAB_TAOBAO, false);
        loadCombined();
    }

    private void revealOfficialLogin(WebView view) {
        if (browser != view || taobaoLoadFailed) return;
        if (servedDirectCombined && !taobaoForceRawEntry) {
            fallbackToRawTaobaoEntry(view);
            return;
        }
        if (!taobaoLoginVisible) {
            taobaoLoginVisible = true;
            // Discovering an iframe or auth page does not mean its themed controls have painted.
            // Keep the foreground deadline alive for a bounded grace window so unstyled/slow login UIs recover.
            setSignedIn(TAB_TAOBAO, false);
            taobaoHandler.removeCallbacks(taobaoLoginFallback);
            taobaoHandler.postDelayed(taobaoLoginFallback, LOGIN_THEME_GRACE_MS);
        }
        if (!TaobaoLoginTheme.ready(view)) return;
        commitRevealOfficialLogin(view);
    }

    private void revealTaobaoLoginFallback() {
        final WebView view = browser;
        if (isFinishing() || isDestroyed() || view == null || !taobaoLoginVisible || taobaoLoadFailed
                || combinedDisplayed || !UrlPolicy.isAllowed(view.getUrl())) return;
        final int expected = combineGeneration;
        String url = view.getUrl();
        if (officialIdentityScript == null) {
            if (UrlPolicy.isTaobaoAuthUrl(url)) commitRevealOfficialLogin(view);
            return;
        }
        view.evaluateJavascript(officialIdentityScript + "\nHandyCodeOfficialIdentity.loginVisible(document)", result -> {
            if (browser != view || expected != combineGeneration || !taobaoLoginVisible
                    || taobaoLoadFailed || combinedDisplayed || isFinishing() || isDestroyed()) return;
            if ("true".equals(result) || UrlPolicy.isTaobaoAuthUrl(view.getUrl())) {
                commitRevealOfficialLogin(view);
            }
        });
    }

    private void commitRevealOfficialLogin(WebView view) {
        if (browser != view || taobaoLoadFailed || combinedDisplayed) return;
        taobaoHandler.removeCallbacks(taobaoLoginFallback);
        if (transitionPanel.getVisibility() != View.VISIBLE) {
            stopTaobaoDeadline();
            return;
        }
        final int expected = combineGeneration;
        if (taobaoLoginChromeScript == null) {
            stopTaobaoDeadline();
            hideTransition(false);
            return;
        }
        view.evaluateJavascript(taobaoLoginChromeScript, ignored -> {
            if (browser != view || expected != combineGeneration || isFinishing() || isDestroyed()) return;
            view.postVisualStateCallback(expected, new WebView.VisualStateCallback() {
                @Override public void onComplete(long requestId) {
                    if (browser == view && expected == combineGeneration && taobaoLoginVisible
                            && !taobaoLoadFailed && !combinedDisplayed && !isFinishing() && !isDestroyed()) {
                        stopTaobaoDeadline();
                        hideTransition(false);
                        syncIdentityBadgeVisibility();
                        if (selected != TAB_TAOBAO) view.onPause();
                        onTabSettled(TAB_TAOBAO);
                    }
                }
            });
        });
    }

    private void loadFailure(boolean popup, String description) {
        if (popup) {
            new AlertDialog.Builder(this).setTitle("登录网页暂时无法打开")
                .setMessage(description).setPositiveButton("知道了", null).show();
        } else {
            failTaobaoLoad("网页暂时无法打开", description, false);
        }
    }

    private void failTaobaoLoad(String title, String detail, boolean offerIdentityLink) {
        if (taobaoLoadFailed) return;
        taobaoLoadFailed = true;
        taobaoLoginVisible = false;
        combineGeneration++;
        stopTaobaoDeadline();
        hideTransition(false);
        showError(title, detail, offerIdentityLink);
        syncIdentityBadgeVisibility();
        updateNavigationEnabled();
        if (selected != TAB_TAOBAO && browser != null) browser.onPause();
        onTabSettled(TAB_TAOBAO);
    }

    private void armPrewarmFallback() {
        if (prewarmArmed || !activityResumed || SiteDataClearer.isBusy() || isFinishing() || isDestroyed()) return;
        prewarmArmed = true;
        prewarmHandler.removeCallbacks(prewarmNextRunnable);
        prewarmHandler.postDelayed(prewarmNextRunnable, PREWARM_FALLBACK_DELAY_MS);
    }

    private void onTabSettled(int tab) {
        if (!activityResumed || SiteDataClearer.isBusy() || isFinishing() || isDestroyed()) return;
        if (tab == selected) {
            prewarmArmed = true;
            prewarmHandler.removeCallbacks(prewarmNextRunnable);
            prewarmHandler.postDelayed(prewarmNextRunnable, 150L);
        }
    }

    private void prewarmNextTab() {
        if (!activityResumed || SiteDataClearer.isBusy() || isFinishing() || isDestroyed()) return;
        int[] order = {TAB_TAOBAO, TAB_PDD, TAB_CAINIAO, TAB_JD};
        for (int tab : order) {
            if (tab == selected || opened[tab]) continue;
            if ((tab == TAB_TAOBAO || tab == TAB_CAINIAO) && cainiaoPage.isLoginRequired()) continue;
            opened[tab] = true;
            renderSwitchPosition();
            if (tab == TAB_TAOBAO) ensureBrowser();
            else if (tab == TAB_PDD) pddPage.prewarmPage();
            else if (tab == TAB_CAINIAO) cainiaoPage.prewarmPage();
            else if (tab == TAB_JD) jdPage.prewarmPage();
            prewarmHandler.postDelayed(prewarmNextRunnable, PREWARM_STAGGER_MS);
            return;
        }
    }

    private void recoverBrowser(WebView view, boolean popup) {
        if (popup) {
            if (view == popupView || view == phoneAddView) closePopup();
            return;
        }
        if (browser != view) return;
        failTaobaoLoad("网页组件已停止", "点击“重新打开网页”即可恢复。", false);
        browserFrame.removeView(view);
        view.destroy();
        browser = null;
    }

    private void blockedNavigation() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastBlockedNotice < 2500) return;
        lastBlockedNotice = now;
        new AlertDialog.Builder(this).setTitle("无法打开此链接")
            .setMessage("此网页链接需要其他应用，或不在淘宝官方网页范围内。")
            .setPositiveButton("留在当前页面", null).show();
    }

    private void hideError() {
        View overlay = browserFrame.findViewWithTag("error_overlay");
        if (overlay != null) overlay.setVisibility(View.GONE);
    }

    private void showError(String title, String detail, boolean offerIdentityLink) {
        ((TextView) browserFrame.findViewWithTag("error_title")).setText(title);
        ((TextView) browserFrame.findViewWithTag("error_detail")).setText(detail);
        browserFrame.findViewWithTag("error_open_identity").setVisibility(offerIdentityLink ? View.VISIBLE : View.GONE);
        View resetButton = browserFrame.findViewWithTag("error_reset_taobao");
        if (resetButton != null) resetButton.setVisibility(SiteDataClearer.isSupported() ? View.VISIBLE : View.GONE);
        View overlay = browserFrame.findViewWithTag("error_overlay");
        overlay.setVisibility(View.VISIBLE);
        overlay.bringToFront();
    }

    private void confirmResetTaobaoSiteData() {
        if (!SiteDataClearer.isSupported()) {
            android.widget.Toast.makeText(this, "请先更新 Android System WebView / Chrome",
                android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle("重置淘宝登录态？")
            .setMessage("只清除应用内淘宝和菜鸟的站点缓存与登录态，不影响拼多多和京东。清除后将自动重新加载淘宝页面。")
            .setNegativeButton("取消", null)
            .setPositiveButton("清除并重试", (d, w) -> resetTaobaoSiteData())
            .show();
    }

    private void resetTaobaoSiteData() {
        if (selected != TAB_TAOBAO || SiteDataClearer.isBusy() || switchAnimation != null
                || pageDragging || !SiteDataClearer.isSupported()) return;
        needsFreshTaobaoLoad = true;
        if (browser != null) browser.clearCache(true);
        SiteDataClearer.start(TAB_TAOBAO);
    }

    private void reloadTaobao() {
        hideError();
        needsFreshTaobaoLoad = true;
        if (browser != null) {
            browser.stopLoading();
            browser.clearCache(true);
            browser.setWebViewClient(new WebViewClient());
            browser.setWebChromeClient(null);
            browserFrame.removeView(browser);
            browser.destroy();
            browser = null;
        }
        ensureBrowser();
    }

    private void goBack() {
        if (SiteDataClearer.isBusy()) return;
        if (switchAnimation != null || pageDragging) {
            cancelSwitchAnimation(); pageDragging = false;
            switchMotion.commit(selected); renderSwitchPosition(); return;
        }
        if (zoomExpanded) {
            collapseCurrentIdentityZoom();
            return;
        }
        if (selected == TAB_TAOBAO && popupView != null) {
            if (phoneAddView != null) closePhoneAdd(true);
            else if (popupView.canGoBack()) popupView.goBack();
            else closePopup();
        } else if (selected == TAB_JD && jdPage.goBack()) {
            return;
        } else if (selected == TAB_CAINIAO && cainiaoPage.goBack()) {
            return;
        } else if (selected == TAB_PDD && pddPage.goBack()) {
            return;
        } else if (selected == TAB_TAOBAO && browser != null && browser.canGoBack()) {
            if (taobaoLoadFailed) resetTaobaoLoad();
            hideError();
            browser.goBack();
        } else if (fullPageMode) {
            setFullPageMode(false);
        } else finish();
    }

    @Override public void onBackPressed() { goBack(); }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString(KEY_LAST_TAB, TAB_KEYS[selected]);
        super.onSaveInstanceState(out);
    }
    @Override protected void onPause() {
        activityResumed = false;
        stopParcelPolling();
        stopZoomPolling();
        prewarmHandler.removeCallbacks(prewarmNextRunnable);
        themePreview = false;
        if (themeTransition != null) themeTransition.cancel();
        updateTaobaoDeadline();
        ++scanGeneration;
        scanHandler.removeCallbacks(scanWatch);
        setScanBrightness(false);
        cancelSwitchAnimation(); pageDragging = false;
        switchMotion.commit(selected); renderSwitchPosition();
        stopShimmer();
        CookieManager.getInstance().flush();
        if (browser != null) browser.onPause();
        if (popupView != null) popupView.onPause();
        if (phoneAddView != null) phoneAddView.onPause();
        pddPage.pausePage();
        jdPage.pausePage();
        cainiaoPage.pausePage();
        super.onPause();
    }
    @Override protected void onResume() {
        super.onResume();
        activityResumed = true;
        startParcelPolling();
        startZoomPolling();
        updateTaobaoDeadline();
        scanHandler.removeCallbacks(scanWatch);
        scanHandler.post(scanWatch);
        applyTheme();
        if (SiteDataClearer.isBusy()) { updateNavigationEnabled(); return; }
        if (browser != null && (selected == TAB_TAOBAO || (!combinedDisplayed && !taobaoLoginVisible && !taobaoLoadFailed))) {
            browser.onResume();
        }
        if (popupView != null) popupView.onResume();
        if (phoneAddView != null) phoneAddView.onResume();
        pddPage.resumePage(selected == TAB_PDD);
        jdPage.resumePage(selected == TAB_JD);
        if (selected == TAB_CAINIAO && opened[TAB_CAINIAO]) cainiaoPage.showPage();
        if (!opened[selected]) { completeSelection(selected); return; }
        if (transitionPanel != null && transitionPanel.getVisibility() == View.VISIBLE) startShimmer();
        prewarmHandler.removeCallbacks(prewarmNextRunnable);
        if (!prewarmArmed) armPrewarmFallback();
        else prewarmHandler.postDelayed(prewarmNextRunnable, PREWARM_STAGGER_MS);
    }
    @Override protected void onDestroy() {
        stopParcelPolling();
        stopZoomPolling();
        parcelHandler.removeCallbacks(initialLoadTimer);
        parcelHandler.removeCallbacks(refreshIndicatorReset);
        prewarmHandler.removeCallbacks(prewarmNextRunnable);
        if (themeTransition != null) themeTransition.cancel();
        if (themeButton != null) themeButton.destroyRenderer();
        scanHandler.removeCallbacks(scanWatch);
        ++scanGeneration;
        setScanBrightness(false);
        SiteDataClearer.removeObserver(logoutListener);
        cancelSwitchAnimation();
        stopShimmer();
        stopTaobaoDeadline();
        taobaoHandler.removeCallbacks(taobaoLoginFallback);
        combineGeneration++;
        popupGeneration++;
        pddPage.destroyPage();
        jdPage.destroyPage();
        cainiaoPage.resetSessionView();
        if (waybillQueryManager != null) waybillQueryManager.destroy();
        closePopup();
        if (browser != null) {
            browserFrame.removeView(browser);
            browser.destroy();
            browser = null;
        }
        super.onDestroy();
    }

    private static final class ManualQuery {
        static final String STATUS_QUERYING = "querying";
        static final String STATUS_FOUND = "found";
        static final String STATUS_PENDING = "pending";
        static final String STATUS_IN_TRANSIT = "in_transit";
        static final String STATUS_PICKED_UP = "picked_up";
        static final String STATUS_PHONE_VERIFY = "phone_verify";
        static final String STATUS_LOGIN_REQUIRED = "login_required";
        static final String STATUS_CAPTCHA_REQUIRED = "captcha_required";

        String platform, waybill, code, station, detail, status, statusMessage;

        ManualQuery(String platform, String waybill, String code, String station, String detail,
                String status, String statusMessage) {
            this.platform = platform == null ? "auto" : platform;
            this.waybill = waybill == null ? "" : waybill;
            this.code = code == null ? "" : code;
            this.station = station == null ? "" : station;
            this.detail = detail == null ? "" : detail;
            this.status = status == null ? STATUS_PENDING : status;
            this.statusMessage = statusMessage == null ? "" : statusMessage;
        }
    }
}
