package com.fairycrane.handycode;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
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
    private static final String EXTRA_OPEN_MY_CODES = "open_my_codes";
    private static final int DASHBOARD_IDENTITY_DP = 276;
    private static final int DASH_TAB_PICKUP = ParcelCoordinator.TAB_PICKUP;
    private static final int DASH_TAB_TRANSIT = ParcelCoordinator.TAB_TRANSIT;
    private static final String KEY_DASH_TAB = "dash_tab";
    private static final int REQUEST_EXPORT_BACKUP = 4101;
    private static final int REQUEST_IMPORT_BACKUP = 4102;
    private static final int REQUEST_SCAN_BARCODE = 4103;
    private static final int REQUEST_POST_NOTIFICATIONS = 4104;
    private static final long PREWARM_FALLBACK_DELAY_MS = 1200L, PREWARM_STAGGER_MS = 250L;
    private boolean pendingScanTransitMode = true;

    private final Handler scanHandler = new Handler(Looper.getMainLooper());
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
            && (taobaoHost == null || !taobaoHost.hasPopup()) && !SiteDataClearer.isBusy()
            && (selected == TAB_CAINIAO || selected == TAB_PDD || selected == TAB_JD
                || (selected == TAB_TAOBAO && taobaoHost != null && taobaoHost.canShowScanCode()));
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
        else if (taobaoHost != null) taobaoHost.checkVisibleScanCode(callback);
        else callback.onReceiveValue("false");
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) { ++scanGeneration; setScanBrightness(false); }
        if (activityResumed) { scanHandler.removeCallbacks(scanWatch); scanHandler.post(scanWatch); }
    }

    private final Button[] navigation = new Button[PAGE_COUNT];
    private FrameLayout pinduoduoFrame;
    private TaobaoHost taobaoHost;
    private PddPage pddPage;
    private JdPage jdPage;
    private CainiaoPage cainiaoPage;
    private ParcelCoordinator parcelCoordinator;

    private boolean needsUpgradeCacheClear;
    private int selected = 0;
    private int activeDashboardTab = DASH_TAB_PICKUP;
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
    private FrameLayout identityFrame;
    private LinearLayout identityBadge;
    private ImageView identityBadgeIcon;
    private TextView identityBadgeLabel, brandTitle, fullPageToggle, dashboardSummary, dashboardRefresh, dashboardAdd, loginExpandPill, pullRefreshHint;
    private LinearLayout segTabContainer, segPickupBtn, segTransitBtn, searchRow;
    private EditText searchInput;
    private TextView segPickupLabel, segPickupBadge, segTransitLabel, segTransitBadge, searchClearBtn;
    private FrameLayout dashboardSwitchDock;
    private LinearLayout dashboardSwitchRow, dashboardPanel, parcelList;
    private PullRefreshScrollView parcelScroll;
    private final LinearLayout[] platformTabItems = new LinearLayout[PAGE_COUNT];
    private final ImageView[] platformTabIcons = new ImageView[PAGE_COUNT];
    private final TextView[] platformTabLabels = new TextView[PAGE_COUNT];
    private final int[] platformIcons = {R.drawable.ic_cainiao_official, R.drawable.ic_taobao, R.drawable.ic_pinduoduo, R.drawable.ic_jd};

    private final Handler parcelHandler = new Handler(Looper.getMainLooper());
    private final Runnable parcelPoll = this::pollParcels;
    private final Runnable zoomPoll = this::pollIdentityZoom;
    private final Runnable initialLoadTimer = () -> { if (parcelCoordinator != null) parcelCoordinator.markInitialLoadSettled(); };
    private final Runnable refreshIndicatorReset = this::resetRefreshIndicator;
    private boolean parcelPolling, fullPageMode, zoomPolling, zoomCheckPending, zoomExpanded, manualRefreshing;

    private final boolean[] signedIn = new boolean[PAGE_COUNT];
    private SwitchMotion switchMotion;
    private android.animation.ValueAnimator switchAnimation;
    private boolean selectionInitialized, pageDragging, activityResumed;
    private final boolean[] opened = new boolean[PAGE_COUNT];
    private float dragStart;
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
                if (taobaoHost != null) taobaoHost.onLogoutStarted();
            }
            prewarmArmed = false;
            prewarmHandler.removeCallbacks(prewarmNextRunnable);
            if (parcelCoordinator != null) {
                parcelCoordinator.clearPrewarm();
                if (page == TAB_PDD) parcelCoordinator.removePlatformSnapshot("拼多多");
                else if (page == TAB_JD) parcelCoordinator.removePlatformSnapshot("京东");
                else parcelCoordinator.removePlatformSnapshot("菜鸟 · 淘宝");
            }
            preparePreview();
            renderSwitchPosition();
        }
        @Override public void onFinished(int page, boolean success) {
            updateNavigationEnabled();
            if (!success) Toast.makeText(MainActivity.this,
                "退出未完成，请检查 WebView 更新后重试", Toast.LENGTH_LONG).show();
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
        if (pinduoduoFrame != null) pinduoduoFrame.setBackgroundColor(bg);
        if (brandTitle != null) brandTitle.setTextColor(ink);
        if (fullPageToggle != null) {
            fullPageToggle.setTextColor(AppTheme.accentText(dark));
            fullPageToggle.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 17, dark));
        }
        if (dashboardPanel != null) dashboardPanel.setBackgroundColor(bg);
        if (dashboardSwitchDock != null) dashboardSwitchDock.setBackgroundColor(bg);
        if (dashboardSwitchRow != null) {
            GradientDrawable dockBg = background(surface, 18);
            dockBg.setStroke(dp(1), AppTheme.border(dark));
            dashboardSwitchRow.setBackground(dockBg);
            dashboardSwitchRow.setElevation(dark ? 0f : dp(2));
        }
        updateDashboardTabStyles(dark);
        if (dashboardSummary != null) dashboardSummary.setTextColor(muted);
        if (searchRow != null) {
            GradientDrawable sb = background(surface, 14);
            sb.setStroke(dp(1), AppTheme.border(dark));
            searchRow.setBackground(sb);
        }
        if (searchInput != null) {
            searchInput.setTextColor(ink);
            searchInput.setHintTextColor(muted);
        }
        if (searchClearBtn != null) {
            searchClearBtn.setTextColor(muted);
            searchClearBtn.setBackground(background(AppTheme.elevated(dark), 11));
        }
        if (dashboardRefresh != null) {
            dashboardRefresh.setTextColor(manualRefreshing ? muted : AppTheme.accentText(dark));
            dashboardRefresh.setBackground(ripplePill(surface, AppTheme.border(dark), 17, dark));
        }
        if (dashboardAdd != null) {
            dashboardAdd.setTextColor(Color.WHITE);
            dashboardAdd.setBackground(rippleFilled(AppTheme.ACCENT, 17));
        }
        updateDashboardSelection(dark);
        if (parcelCoordinator != null) parcelCoordinator.renderList();

        if (taobaoHost != null) taobaoHost.applyThemeContent(dark);
        if (pddPage != null) pddPage.setDark(dark);
        if (jdPage != null) jdPage.setDark(dark);
        if (cainiaoPage != null) cainiaoPage.setDark(dark);
        if (bottomBar != null) bottomBar.setDark(dark);
        if (myCodesButton != null) {
            myCodesButton.setTextColor(ink);
            myCodesButton.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 17, dark));
        }
        updateNavigationEnabled();
    }

    private void applyThemeContentAndWait(boolean dark, Runnable painted) {
        applyThemeContent(dark);
        if (selected == TAB_TAOBAO && taobaoHost != null && taobaoHost.hasBrowser()) {
            taobaoHost.afterThemePaint(dark, painted);
        } else {
            viewport.postOnAnimation(painted);
        }
    }

    private void logoutPage(int page) {
        if (selected != page || !signedIn[page] || SiteDataClearer.isBusy() || switchAnimation != null || pageDragging) return;
        if (!SiteDataClearer.isSupported()) {
            Toast.makeText(this, "请先更新 Android System WebView / Chrome，再退出登录", Toast.LENGTH_LONG).show();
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
                setTaobaoLoginRequired(!value);
                if (taobaoHost != null) taobaoHost.onSignedInUpdated(value);
            }
            if (changed) {
                syncIdentityBadgeVisibility();
                if (parcelCoordinator != null) parcelCoordinator.renderList();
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
        SharedPreferences ui = getSharedPreferences(PREF_UI, MODE_PRIVATE);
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
        if (state != null) {
            int savedDashTab = state.getInt(KEY_DASH_TAB, DASH_TAB_PICKUP);
            activeDashboardTab = savedDashTab == DASH_TAB_TRANSIT ? DASH_TAB_TRANSIT : DASH_TAB_PICKUP;
        }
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

    private void detectAppUpgrade(SharedPreferences ui) {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            long currentVersion = android.os.Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            long currentUpdateTime = info.lastUpdateTime;
            long storedVersion = ui.getLong(KEY_APP_VERSION_CODE, -1L);
            long storedUpdateTime = ui.getLong(KEY_APP_UPDATE_TIME, -1L);
            if (storedUpdateTime != -1L && (storedVersion != currentVersion || storedUpdateTime != currentUpdateTime)) {
                needsUpgradeCacheClear = true;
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

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || parcelCoordinator == null) return;
        if (requestCode == REQUEST_SCAN_BARCODE) {
            String scanned = data.getStringExtra(BarcodeScannerActivity.EXTRA_SCANNED_WAYBILL);
            if (scanned != null && !scanned.trim().isEmpty()) {
                parcelCoordinator.showAddWaybillDialog(pendingScanTransitMode, scanned.trim());
            }
            return;
        }
        if (data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQUEST_EXPORT_BACKUP) {
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new java.io.IOException("openOutputStream null");
                byte[] bytes = parcelCoordinator.exportBackupJson().getBytes(StandardCharsets.UTF_8);
                out.write(bytes);
                out.flush();
                Toast.makeText(this, "备份已成功导出", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "导出备份失败，请重试", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQUEST_IMPORT_BACKUP) {
            try (InputStream in = getContentResolver().openInputStream(uri);
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                if (in == null) throw new java.io.IOException("openInputStream null");
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (out.size() + n > 2 * 1024 * 1024) throw new java.io.IOException("file too large");
                    out.write(buf, 0, n);
                }
                parcelCoordinator.importBackupJson(new String(out.toByteArray(), StandardCharsets.UTF_8));
            } catch (Exception e) {
                Toast.makeText(this, "读取备份文件失败，请确认文件有效", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_POST_NOTIFICATIONS) {
            boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (granted) {
                ArrivalNotifier.ensureChannel(this);
                TransitMonitorJobService.syncSchedule(this);
                Toast.makeText(this, "已开启快递到站系统通知", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void launchBarcodeScanner(boolean defaultTransitMode) {
        pendingScanTransitMode = defaultTransitMode;
        try {
            startActivityForResult(new Intent(this, BarcodeScannerActivity.class), REQUEST_SCAN_BARCODE);
        } catch (Exception e) {
            Toast.makeText(this, "无法启动扫码页面", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !ArrivalNotifier.hasPermission(this)) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQUEST_POST_NOTIFICATIONS);
        } else {
            ArrivalNotifier.ensureChannel(this);
            TransitMonitorJobService.syncSchedule(this);
        }
    }

    private void launchExportBackup() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "quickpickup-backup.json");
        try {
            startActivityForResult(intent, REQUEST_EXPORT_BACKUP);
        } catch (Exception e) {
            Toast.makeText(this, "系统未提供文件选择器，无法导出", Toast.LENGTH_LONG).show();
        }
    }

    private void launchImportBackup() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain"});
        try {
            startActivityForResult(intent, REQUEST_IMPORT_BACKUP);
        } catch (Exception e) {
            Toast.makeText(this, "系统未提供文件选择器，无法导入", Toast.LENGTH_LONG).show();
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
        getSharedPreferences(PREF_UI, MODE_PRIVATE).edit().putString(KEY_LAST_TAB, TAB_KEYS[clamped]).apply();
    }

    private int dp(int value) { return UiStyle.dp(this, value); }
    private TextView label(String text, int size, int color, boolean bold) { return UiStyle.label(this, text, size, color, bold); }
    private GradientDrawable background(int fill, int radius) { return UiStyle.background(this, fill, radius); }
    private GradientDrawable borderedPill(int fill, int stroke, int radius) { return UiStyle.borderedPill(this, fill, stroke, radius); }
    private android.graphics.drawable.Drawable ripplePill(int fill, int stroke, int radius, boolean dark) { return UiStyle.ripplePill(this, fill, stroke, radius, dark); }
    private android.graphics.drawable.Drawable rippleFilled(int fill, int radius) { return UiStyle.rippleFilled(this, fill, radius); }
    private void clipRounded(View view, int radiusDp) { UiStyle.clipRounded(this, view, radiusDp); }
    private LinearLayout.LayoutParams size(int width, int height) { return UiStyle.size(this, width, height); }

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

        taobaoHost = new TaobaoHost(this, new TaobaoHost.Host() {
            @Override public boolean isDark() { return MainActivity.this.isDark(); }
            @Override public boolean isFullPageMode() { return fullPageMode; }
            @Override public boolean isSelected() { return selected == TAB_TAOBAO; }
            @Override public boolean isOpened() { return opened[TAB_TAOBAO]; }
            @Override public boolean isActivityResumed() { return activityResumed; }
            @Override public boolean isLoginRequired() { return cainiaoPage != null && cainiaoPage.isLoginRequired(); }
            @Override public boolean canResetSiteData() {
                return selected == TAB_TAOBAO && !SiteDataClearer.isBusy()
                    && switchAnimation == null && !pageDragging && SiteDataClearer.isSupported();
            }
            @Override public void onSignedInChanged(boolean s) { setSignedIn(TAB_TAOBAO, s); }
            @Override public void onSettled() { onTabSettled(TAB_TAOBAO); }
            @Override public void onSyncIdentityBadge() { syncIdentityBadgeVisibility(); }
            @Override public void onUpdateNavigationEnabled() { updateNavigationEnabled(); }
            @Override public void onRequestLogout() { logoutPage(TAB_TAOBAO); }
            @Override public void onRequestOpenTaobaoIdentity() { openTaobaoIdentity(); }
            @Override public void onBackPressed() { goBack(); }
        });
        if (needsUpgradeCacheClear) {
            taobaoHost.setNeedsUpgradeCacheClear(true);
            needsUpgradeCacheClear = false;
        }
        viewport.addView(taobaoHost.view(), new FrameLayout.LayoutParams(-1, -1));

        pinduoduoFrame = new FrameLayout(this);
        pddPage = new PddPage(this, this::openPinduoduoIdentity, this::openPinduoduoApp,
            value -> setSignedIn(TAB_PDD, value), () -> logoutPage(TAB_PDD));
        pddPage.setOnSettled(() -> onTabSettled(TAB_PDD));
        pinduoduoFrame.addView(pddPage, new FrameLayout.LayoutParams(-1, -1));
        viewport.addView(pinduoduoFrame, new FrameLayout.LayoutParams(-1, -1));

        jdPage = new JdPage(this, value -> setSignedIn(TAB_JD, value), () -> logoutPage(TAB_JD));
        jdPage.setOnSettled(() -> onTabSettled(TAB_JD));
        jdPage.setOnOrdersChanged(() -> {
            if (jdPage != null && parcelCoordinator != null && !isFinishing() && !isDestroyed()) {
                JSONArray rows = jdPage.dashboardParcels();
                if (rows != null) parcelCoordinator.submitParcelArray("京东", rows);
            }
        });
        viewport.addView(jdPage, new FrameLayout.LayoutParams(-1, -1));

        cainiaoPage = new CainiaoPage(this, () -> openPlatformLogin(TAB_TAOBAO), () -> setSignedIn(TAB_TAOBAO, false));
        cainiaoPage.setOnSettled(() -> onTabSettled(TAB_CAINIAO));
        cainiaoPage.setLoginRequired(getSharedPreferences(PREF_UI, MODE_PRIVATE).getBoolean(KEY_TAOBAO_LOGIN_REQUIRED, false));
        viewport.addView(cainiaoPage, new FrameLayout.LayoutParams(-1, -1));
        platformPages = new View[] {cainiaoPage, taobaoHost.view(), pinduoduoFrame, jdPage};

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

        parcelCoordinator = new ParcelCoordinator(this, activityContainer, new ParcelCoordinator.Host() {
            @Override public boolean isDark() { return MainActivity.this.isDark(); }
            @Override public int activeDashboardTab() { return activeDashboardTab; }
            @Override public void selectDashboardTab(int tab) { MainActivity.this.selectDashboardTab(tab); }
            @Override public boolean isTaobaoSignedIn() { return signedIn[TAB_TAOBAO]; }
            @Override public boolean isPddSignedIn() { return signedIn[TAB_PDD]; }
            @Override public boolean anyPlatformSignedIn() { return MainActivity.this.anyPlatformSignedIn(); }
            @Override public boolean canUseTaobaoFallback() {
                return signedIn[TAB_TAOBAO] || (taobaoHost != null && taobaoHost.hasSessionCookie());
            }
            @Override public void setFullPageMode(boolean full) { MainActivity.this.setFullPageMode(full); }
            @Override public void openPlatformLogin(int tab) { MainActivity.this.openPlatformLogin(tab); }
            @Override public void scheduleParcelPoll(long delayMs) {
                if (parcelPolling) {
                    parcelHandler.removeCallbacks(parcelPoll);
                    parcelHandler.postDelayed(parcelPoll, delayMs);
                }
            }
            @Override public void scrollListToTop(boolean smooth) {
                if (parcelScroll != null) {
                    parcelScroll.post(() -> {
                        if (smooth) parcelScroll.smoothScrollTo(0, 0);
                        else parcelScroll.scrollTo(0, 0);
                    });
                }
            }
            @Override public void launchExportBackup() { MainActivity.this.launchExportBackup(); }
            @Override public void launchImportBackup() { MainActivity.this.launchImportBackup(); }
            @Override public void launchBarcodeScanner(boolean transitMode) { MainActivity.this.launchBarcodeScanner(transitMode); }
            @Override public void requestNotificationPermissionIfNeeded() { MainActivity.this.requestNotificationPermissionIfNeeded(); }
            @Override public void updateTabBadgesAndSummary(int pickupCount, int transitCount, String summary) {
                if (segPickupBadge != null) {
                    segPickupBadge.setText(String.valueOf(pickupCount));
                    segPickupBadge.setVisibility(pickupCount > 0 ? View.VISIBLE : View.GONE);
                }
                if (segTransitBadge != null) {
                    segTransitBadge.setText(String.valueOf(transitCount));
                    segTransitBadge.setVisibility(transitCount > 0 ? View.VISIBLE : View.GONE);
                }
                if (dashboardSummary != null) dashboardSummary.setText(summary);
            }
            @Override public LinearLayout parcelListContainer() { return parcelList; }
        });
        parcelCoordinator.bindSearchViews(searchRow, searchInput, searchClearBtn);

        applyDashboardPageMode(!fullPageMode);
        updateDashboardSelection();
        parcelCoordinator.renderList();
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

        loginExpandPill = label("展开完整页面登录 ›", 12, Color.WHITE, true);
        loginExpandPill.setGravity(Gravity.CENTER);
        loginExpandPill.setSingleLine(true);
        loginExpandPill.setPadding(dp(16), 0, dp(16), 0);
        loginExpandPill.setBackground(rippleFilled(AppTheme.ACCENT, 18));
        loginExpandPill.setElevation(dp(4));
        loginExpandPill.setVisibility(View.GONE);
        loginExpandPill.setContentDescription("展开完整页面以完成当前平台登录");
        loginExpandPill.setOnClickListener(v -> setFullPageMode(true));
        FrameLayout.LayoutParams expandLp = new FrameLayout.LayoutParams(-2, dp(36));
        expandLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        expandLp.bottomMargin = dp(10);
        identityFrame.addView(loginExpandPill, expandLp);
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
        top.setPadding(dp(12), dp(2), dp(12), dp(4));

        segTabContainer = new LinearLayout(this);
        segTabContainer.setOrientation(LinearLayout.HORIZONTAL);
        segTabContainer.setGravity(Gravity.CENTER_VERTICAL);
        segTabContainer.setPadding(dp(3), dp(3), dp(3), dp(3));

        segPickupBtn = new LinearLayout(this);
        segPickupBtn.setOrientation(LinearLayout.HORIZONTAL);
        segPickupBtn.setGravity(Gravity.CENTER);
        segPickupBtn.setClickable(true);
        segPickupBtn.setFocusable(true);
        segPickupBtn.setPadding(dp(6), 0, dp(6), 0);
        segPickupBtn.setContentDescription("查看待取包裹列表");
        segPickupLabel = label("待取包裹", 13, AppTheme.ink(dark), true);
        segPickupLabel.setSingleLine(true);
        segPickupBtn.addView(segPickupLabel);
        segPickupBadge = label("0", 10, AppTheme.accentText(dark), true);
        segPickupBadge.setGravity(Gravity.CENTER);
        segPickupBadge.setPadding(dp(5), dp(1), dp(5), dp(1));
        segPickupBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(-2, -2);
        pbLp.setMarginStart(dp(5));
        segPickupBtn.addView(segPickupBadge, pbLp);
        segPickupBtn.setOnClickListener(v -> selectDashboardTab(DASH_TAB_PICKUP));
        segTabContainer.addView(segPickupBtn, new LinearLayout.LayoutParams(0, -1, 1f));

        segTransitBtn = new LinearLayout(this);
        segTransitBtn.setOrientation(LinearLayout.HORIZONTAL);
        segTransitBtn.setGravity(Gravity.CENTER);
        segTransitBtn.setClickable(true);
        segTransitBtn.setFocusable(true);
        segTransitBtn.setPadding(dp(6), 0, dp(6), 0);
        segTransitBtn.setContentDescription("查看在途物流列表");
        segTransitLabel = label("在途物流", 13, AppTheme.muted(dark), true);
        segTransitLabel.setSingleLine(true);
        segTransitBtn.addView(segTransitLabel);
        segTransitBadge = label("0", 10, AppTheme.sourceAccent("查询中", dark), true);
        segTransitBadge.setGravity(Gravity.CENTER);
        segTransitBadge.setPadding(dp(5), dp(1), dp(5), dp(1));
        segTransitBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(-2, -2);
        tbLp.setMarginStart(dp(5));
        segTransitBtn.addView(segTransitBadge, tbLp);
        segTransitBtn.setOnClickListener(v -> selectDashboardTab(DASH_TAB_TRANSIT));
        segTabContainer.addView(segTransitBtn, new LinearLayout.LayoutParams(0, -1, 1f));

        top.addView(segTabContainer, new LinearLayout.LayoutParams(0, dp(38), 1f));

        dashboardAdd = label("＋ 添加", 12, Color.WHITE, true);
        dashboardAdd.setGravity(Gravity.CENTER);
        dashboardAdd.setSingleLine(true);
        dashboardAdd.setPadding(dp(11), 0, dp(11), 0);
        dashboardAdd.setBackground(rippleFilled(AppTheme.ACCENT, 17));
        dashboardAdd.setElevation(dark ? 0f : dp(2));
        dashboardAdd.setContentDescription("输入快递单号，后台查询物流或取件码");
        dashboardAdd.setOnClickListener(v -> { if (parcelCoordinator != null) parcelCoordinator.showAddWaybillDialog(); });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-2, dp(34));
        addLp.setMarginStart(dp(8));
        addLp.setMarginEnd(dp(5));
        top.addView(dashboardAdd, addLp);

        dashboardRefresh = label("刷新", 12, AppTheme.accentText(dark), true);
        dashboardRefresh.setGravity(Gravity.CENTER);
        dashboardRefresh.setSingleLine(true);
        dashboardRefresh.setPadding(dp(10), 0, dp(10), 0);
        dashboardRefresh.setBackground(ripplePill(AppTheme.surface(dark), AppTheme.border(dark), 17, dark));
        dashboardRefresh.setContentDescription("刷新全部待取包裹与在途物流；长按打开本地备份");
        dashboardRefresh.setOnClickListener(v -> refreshAllParcels());
        dashboardRefresh.setOnLongClickListener(v -> {
            if (parcelCoordinator != null) parcelCoordinator.showBackupDialog();
            return true;
        });
        top.addView(dashboardRefresh, new LinearLayout.LayoutParams(-2, dp(34)));
        dashboardPanel.addView(top, new LinearLayout.LayoutParams(-1, -2));

        dashboardSummary = label("四平台自动聚合 · 同单去重", 11, AppTheme.muted(dark), false);
        dashboardSummary.setSingleLine(true);
        dashboardSummary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        dashboardSummary.setPadding(dp(16), dp(2), dp(14), dp(5));
        dashboardPanel.addView(dashboardSummary, new LinearLayout.LayoutParams(-1, -2));

        // Compact auto-visible search/filter bar (shown automatically when active tab has >= 4 items)
        searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(dp(12), dp(2), dp(8), dp(2));
        GradientDrawable searchBg = background(AppTheme.surface(dark), 14);
        searchBg.setStroke(dp(1), AppTheme.border(dark));
        searchRow.setBackground(searchBg);
        searchRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(-1, dp(36));
        searchLp.setMargins(dp(12), 0, dp(12), dp(6));

        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setHint("筛选驿站、取件码、备注或单号…");
        searchInput.setHintTextColor(AppTheme.muted(dark));
        searchInput.setTextColor(AppTheme.ink(dark));
        searchInput.setTextSize(12);
        searchInput.setBackgroundColor(Color.TRANSPARENT);
        searchInput.setPadding(0, 0, dp(6), 0);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (parcelCoordinator != null) parcelCoordinator.setSearchQuery(s == null ? "" : s.toString());
            }
        });
        searchRow.addView(searchInput, new LinearLayout.LayoutParams(0, -1, 1f));

        searchClearBtn = label("×", 13, AppTheme.muted(dark), true);
        searchClearBtn.setGravity(Gravity.CENTER);
        searchClearBtn.setBackground(background(AppTheme.elevated(dark), 11));
        searchClearBtn.setVisibility(View.GONE);
        searchClearBtn.setOnClickListener(v -> {
            if (parcelCoordinator != null) parcelCoordinator.clearSearch();
        });
        searchRow.addView(searchClearBtn, new LinearLayout.LayoutParams(dp(22), dp(22)));
        dashboardPanel.addView(searchRow, searchLp);

        updateDashboardTabStyles(dark);

        FrameLayout parcelScrollHost = new FrameLayout(this);
        pullRefreshHint = label("下拉刷新", 11, AppTheme.muted(dark), true);
        pullRefreshHint.setGravity(Gravity.CENTER);
        pullRefreshHint.setPadding(dp(12), dp(6), dp(12), dp(6));
        pullRefreshHint.setAlpha(0f);
        pullRefreshHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(-2, -2);
        hintLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        hintLp.topMargin = dp(6);
        parcelScrollHost.addView(pullRefreshHint, hintLp);

        parcelScroll = new PullRefreshScrollView(this);
        parcelScroll.setFillViewport(true);
        parcelScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        parcelScroll.setVerticalScrollBarEnabled(true);
        parcelScroll.setPullListener(new PullRefreshScrollView.Listener() {
            @Override public void onPull(float progress, boolean ready) {
                if (pullRefreshHint == null) return;
                if (progress <= 0.02f) {
                    pullRefreshHint.setVisibility(View.GONE);
                    pullRefreshHint.setAlpha(0f);
                    return;
                }
                pullRefreshHint.setVisibility(View.VISIBLE);
                pullRefreshHint.setAlpha(Math.min(1f, progress * 1.25f));
                pullRefreshHint.setText(ready ? "↑ 松手立即刷新" : "↓ 下拉刷新列表");
                pullRefreshHint.setTextColor(ready ? AppTheme.accentText(isDark()) : AppTheme.muted(isDark()));
            }
            @Override public void onRelease(boolean triggered) {
                if (pullRefreshHint != null) {
                    pullRefreshHint.setVisibility(View.GONE);
                    pullRefreshHint.setAlpha(0f);
                }
                if (triggered && !manualRefreshing) refreshAllParcels();
            }
        });
        parcelList = new LinearLayout(this);
        parcelList.setOrientation(LinearLayout.VERTICAL);
        parcelList.setPadding(dp(12), dp(2), dp(12), dp(18));
        parcelScroll.addView(parcelList, new ScrollView.LayoutParams(-1, -2));
        parcelScrollHost.addView(parcelScroll, new FrameLayout.LayoutParams(-1, -1));
        dashboardPanel.addView(parcelScrollHost, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    private void selectDashboardTab(int tab) {
        if (activeDashboardTab == tab) return;
        SwipeActionRow.closeAnyOpen();
        activeDashboardTab = tab;
        updateDashboardTabStyles(isDark());
        if (parcelCoordinator != null) {
            parcelCoordinator.invalidateSignature();
            parcelCoordinator.renderList();
        }
        if (parcelScroll != null) parcelScroll.post(() -> parcelScroll.scrollTo(0, 0));
        if (tab == DASH_TAB_TRANSIT && parcelCoordinator != null) {
            parcelCoordinator.maybeAutoRefreshTransit();
        }
    }

    private void updateDashboardTabStyles(boolean dark) {
        if (segTabContainer == null || segPickupBtn == null || segTransitBtn == null) return;
        GradientDrawable containerBg = background(AppTheme.elevated(dark), 14);
        containerBg.setStroke(dp(1), AppTheme.border(dark));
        segTabContainer.setBackground(containerBg);

        boolean pickupActive = activeDashboardTab == DASH_TAB_PICKUP;
        int ink = AppTheme.ink(dark), muted = AppTheme.muted(dark), surface = AppTheme.surface(dark), border = AppTheme.border(dark);

        if (pickupActive) {
            GradientDrawable activeBg = background(surface, 11);
            activeBg.setStroke(dp(1), border);
            segPickupBtn.setBackground(activeBg);
            segPickupBtn.setElevation(dark ? 0f : dp(1));
            segPickupLabel.setTextColor(ink);
            segPickupLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        } else {
            segPickupBtn.setBackgroundColor(Color.TRANSPARENT);
            segPickupBtn.setElevation(0f);
            segPickupLabel.setTextColor(muted);
            segPickupLabel.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
        }
        segPickupBadge.setTextColor(pickupActive ? AppTheme.accentText(dark) : muted);
        segPickupBadge.setBackground(background(
            pickupActive ? AppTheme.accentSoft(dark) : (dark ? 0x1affffff : 0x10000000), 9));

        boolean transitActive = activeDashboardTab == DASH_TAB_TRANSIT;
        int transitBlue = AppTheme.transitAccent(LogisticsParser.State.IN_TRANSIT, dark);
        if (transitActive) {
            GradientDrawable activeBg = background(surface, 11);
            activeBg.setStroke(dp(1), border);
            segTransitBtn.setBackground(activeBg);
            segTransitBtn.setElevation(dark ? 0f : dp(1));
            segTransitLabel.setTextColor(ink);
            segTransitLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        } else {
            segTransitBtn.setBackgroundColor(Color.TRANSPARENT);
            segTransitBtn.setElevation(0f);
            segTransitLabel.setTextColor(muted);
            segTransitLabel.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
        }
        segTransitBadge.setTextColor(transitActive ? transitBlue : muted);
        segTransitBadge.setBackground(background(
            transitActive ? AppTheme.softTint(transitBlue, dark) : (dark ? 0x1affffff : 0x10000000), 9));
    }

    private void openPlatformLogin(int tab) {
        if (!fullPageMode) setFullPageMode(true);
        selectPage(tab);
    }

    private boolean isCurrentPlatformShowingLoginOrError() {
        if (selected == TAB_TAOBAO && taobaoHost != null) return taobaoHost.isShowingLoginOrError();
        if (selected == TAB_CAINIAO && cainiaoPage != null) return cainiaoPage.isShowingLoginOrError();
        if (selected == TAB_PDD && pddPage != null) return pddPage.isShowingLoginOrError();
        if (selected == TAB_JD && jdPage != null) return jdPage.isShowingLoginOrError();
        return false;
    }

    private void syncIdentityBadgeVisibility() {
        if (identityBadge == null) return;
        boolean loginOrError = isCurrentPlatformShowingLoginOrError();
        boolean hide = fullPageMode || loginOrError;
        identityBadge.setVisibility(hide ? View.GONE : View.VISIBLE);
        if (loginExpandPill != null) {
            boolean showExpand = !fullPageMode && !zoomExpanded && loginOrError && selected != TAB_CAINIAO;
            loginExpandPill.setVisibility(showExpand ? View.VISIBLE : View.GONE);
            if (showExpand) {
                loginExpandPill.setText("展开完整页面登录" + TAB_NAMES[selected] + " ›");
                loginExpandPill.bringToFront();
            }
        }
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
        if (taobaoHost != null) taobaoHost.setDashboardMode(compact);
    }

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
        if (!full) {
            scrollDashboardTop();
            if (parcelCoordinator != null) parcelCoordinator.renderList();
        }
        if (rootLayout != null) rootLayout.post(rootLayout::requestApplyInsets);
    }

    private void scrollDashboardTop() {
        if (taobaoHost != null) taobaoHost.scrollDashboardTop();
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
        if (page == TAB_TAOBAO && taobaoHost != null) {
            taobaoHost.readIdentityExpanded(value -> callback.accept("true".equals(value)));
        } else if (page == TAB_PDD && pddPage != null) {
            pddPage.readIdentityExpanded(value -> callback.accept("true".equals(value)));
        } else if (page == TAB_CAINIAO && cainiaoPage != null) {
            cainiaoPage.readIdentityExpanded(value -> callback.accept("true".equals(value)));
        } else if (page == TAB_JD && jdPage != null) {
            jdPage.readIdentityExpanded(value -> callback.accept("true".equals(value)));
        } else callback.accept(false);
    }

    private void collapseCurrentIdentityZoom() {
        if (selected == TAB_TAOBAO && taobaoHost != null) taobaoHost.collapseIdentityZoom();
        else if (selected == TAB_PDD && pddPage != null) pddPage.collapseIdentityZoom();
        else if (selected == TAB_CAINIAO && cainiaoPage != null) cainiaoPage.collapseIdentityZoom();
        else if (selected == TAB_JD && jdPage != null) jdPage.collapseIdentityZoom();
    }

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
        if (!parcelPolling || !activityResumed || isFinishing() || isDestroyed() || parcelCoordinator == null) return;
        syncIdentityBadgeVisibility();
        if (taobaoHost != null) {
            taobaoHost.readDashboardParcels(value -> parcelCoordinator.submitParcelValue("菜鸟 · 淘宝", value));
        }
        if (pddPage != null) {
            pddPage.readDashboardParcels(value -> parcelCoordinator.submitParcelValue("拼多多", value));
        }
        if (jdPage != null) {
            JSONArray rows = jdPage.dashboardParcels();
            if (rows != null) parcelCoordinator.submitParcelArray("京东", rows);
        }
        parcelHandler.postDelayed(parcelPoll, 1500L);
    }

    private void resetRefreshIndicator() {
        manualRefreshing = false;
        if (dashboardRefresh != null) {
            dashboardRefresh.setText("刷新");
            dashboardRefresh.setTextColor(AppTheme.accentText(isDark()));
            dashboardRefresh.setEnabled(true);
        }
    }

    private void refreshAllParcels() {
        manualRefreshing = true;
        if (dashboardRefresh != null) {
            dashboardRefresh.setText("刷新中…");
            dashboardRefresh.setTextColor(AppTheme.muted(isDark()));
            dashboardRefresh.setEnabled(false);
        }
        parcelHandler.removeCallbacks(refreshIndicatorReset);
        parcelHandler.postDelayed(refreshIndicatorReset, 1100L);

        if (taobaoHost != null) {
            boolean loginReq = cainiaoPage != null && cainiaoPage.isLoginRequired();
            if (!loginReq) opened[TAB_TAOBAO] = true;
            taobaoHost.refreshParcelsForDashboard(loginReq);
        }
        if (pddPage != null) pddPage.refreshDashboardParcels(selected == TAB_PDD);
        if (jdPage != null) jdPage.refreshFromDashboard(selected == TAB_JD);
        if (parcelCoordinator != null) parcelCoordinator.enqueueBatchRefresh();

        parcelHandler.removeCallbacks(parcelPoll);
        if (parcelPolling) parcelHandler.postDelayed(parcelPoll, 300L);
    }

    private boolean anyPlatformSignedIn() {
        for (boolean s : signedIn) if (s) return true;
        return false;
    }

    private View platformTitle(int index, String name, int icon) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView image = new ImageView(this);
        image.setImageResource(icon);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        clipRounded(image, 7);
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
        if (bottomBar != null) bottomBar.setSwipeEnabled(!imeOpen && !SiteDataClearer.isBusy());
        viewport.setPadding(0, 0, 0, padding);
        if (padding > 0 && selected == TAB_PDD) pddPage.post(pddPage::scrollFocusedInput);
        if (imeOpen && selected == TAB_JD) jdPage.post(jdPage::scrollFocusedInput);
        if (imeOpen && selected == TAB_CAINIAO) cainiaoPage.post(cainiaoPage::scrollFocusedInput);
        if (padding > 0 && selected == TAB_TAOBAO && taobaoHost != null) taobaoHost.scrollFocusedInput();
    }

    private void openMyCodes() {
        startActivity(new Intent(this, CustomIdentityActivity.class));
    }

    private void openTaobaoIdentity() {
        Intent link = new Intent(Intent.ACTION_VIEW, Uri.parse(UrlPolicy.TAOBAO_ENTRY));
        link.addCategory(Intent.CATEGORY_BROWSABLE);
        link.setPackage(TAOBAO_PACKAGE);
        try {
            startActivity(link);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, "无法打开淘宝身份码，请确认已安装或更新淘宝 App", Toast.LENGTH_LONG).show();
        }
    }

    private void openPinduoduoIdentity() {
        Intent direct = new Intent(Intent.ACTION_VIEW, Uri.parse(UrlPolicy.PDD_IDENTITY_APP_LINK));
        direct.addCategory(Intent.CATEGORY_BROWSABLE);
        direct.setPackage(PDD_PACKAGE);
        try {
            startActivity(direct);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, "无法打开身份码，请先安装或更新拼多多 App", Toast.LENGTH_LONG).show();
        }
    }

    private void openPinduoduoApp() {
        Intent scanner = new Intent(Intent.ACTION_VIEW, Uri.parse(UrlPolicy.PDD_QR_SCAN_APP_LINK));
        scanner.addCategory(Intent.CATEGORY_BROWSABLE);
        scanner.setPackage(PDD_PACKAGE);
        scanner.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(scanner);
            Toast.makeText(this, "二维码已存相册，请点「相册」选择最新二维码确认", Toast.LENGTH_LONG).show();
            return;
        } catch (android.content.ActivityNotFoundException | SecurityException ignored) {}

        Intent launch = getPackageManager().getLaunchIntentForPackage(PDD_PACKAGE);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        } else {
            launch = new Intent(Intent.ACTION_VIEW, Uri.parse("pinduoduo://com.xunmeng.pinduoduo/"));
            launch.addCategory(Intent.CATEGORY_BROWSABLE);
            launch.setPackage(PDD_PACKAGE);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            startActivity(launch);
            Toast.makeText(this, "二维码已保存到相册，请在拼多多「扫一扫 → 相册」选择确认", Toast.LENGTH_LONG).show();
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, "二维码已保存到系统相册，可用其他设备打开拼多多扫码", Toast.LENGTH_LONG).show();
        }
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
        if (taobaoHost != null) taobaoHost.preparePreview(opened[TAB_TAOBAO]);
        if (!opened[TAB_PDD] && pddPage != null) pddPage.idlePage();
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
        if (taobaoHost != null) taobaoHost.updateDeadline();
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
        if (taobaoHost != null) taobaoHost.updateInlineBackButton();
        if (SiteDataClearer.isBusy()) return;
        if (changed) {
            android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(viewport.getWindowToken(), 0);
        }
        if (selected != TAB_JD) jdPage.pausePage();
        if (selected != TAB_CAINIAO) cainiaoPage.pausePage();
        if (selected != TAB_TAOBAO && taobaoHost != null) taobaoHost.onTabDeselected();
        try {
            if (selected == TAB_TAOBAO) {
                pddPage.idlePage();
                opened[TAB_TAOBAO] = true;
                if (taobaoHost != null) taobaoHost.onTabSelected(cainiaoPage.isLoginRequired());
            } else if (selected == TAB_JD) {
                pddPage.idlePage();
                jdPage.showPage();
                opened[TAB_JD] = true;
            } else if (selected == TAB_CAINIAO) {
                pddPage.idlePage();
                cainiaoPage.showPage();
                opened[TAB_CAINIAO] = true;
            } else {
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
            if (tab == TAB_TAOBAO && taobaoHost != null) taobaoHost.ensureBrowser();
            else if (tab == TAB_PDD) pddPage.prewarmPage();
            else if (tab == TAB_CAINIAO) cainiaoPage.prewarmPage();
            else if (tab == TAB_JD) jdPage.prewarmPage();
            prewarmHandler.postDelayed(prewarmNextRunnable, PREWARM_STAGGER_MS);
            return;
        }
    }

    private void goBack() {
        if (SiteDataClearer.isBusy()) return;
        if (switchAnimation != null || pageDragging) {
            cancelSwitchAnimation();
            pageDragging = false;
            switchMotion.commit(selected);
            renderSwitchPosition();
            return;
        }
        if (zoomExpanded) {
            collapseCurrentIdentityZoom();
            return;
        }
        if (selected == TAB_TAOBAO && taobaoHost != null && taobaoHost.goBack()) return;
        if (selected == TAB_JD && jdPage.goBack()) return;
        if (selected == TAB_CAINIAO && cainiaoPage.goBack()) return;
        if (selected == TAB_PDD && pddPage.goBack()) return;
        if (fullPageMode) setFullPageMode(false);
        else finish();
    }

    @Override public void onBackPressed() { goBack(); }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString(KEY_LAST_TAB, TAB_KEYS[selected]);
        out.putInt(KEY_DASH_TAB, activeDashboardTab);
        super.onSaveInstanceState(out);
    }

    @Override protected void onPause() {
        activityResumed = false;
        stopParcelPolling();
        stopZoomPolling();
        prewarmHandler.removeCallbacks(prewarmNextRunnable);
        themePreview = false;
        if (themeTransition != null) themeTransition.cancel();
        ++scanGeneration;
        scanHandler.removeCallbacks(scanWatch);
        setScanBrightness(false);
        cancelSwitchAnimation();
        pageDragging = false;
        switchMotion.commit(selected);
        renderSwitchPosition();
        CookieManager.getInstance().flush();
        if (taobaoHost != null) taobaoHost.onPause();
        if (parcelCoordinator != null) parcelCoordinator.pause();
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
        scanHandler.removeCallbacks(scanWatch);
        scanHandler.post(scanWatch);
        applyTheme();
        if (SiteDataClearer.isBusy()) { updateNavigationEnabled(); return; }
        if (taobaoHost != null) taobaoHost.onResume();
        if (parcelCoordinator != null) {
            parcelCoordinator.resume();
            if (activeDashboardTab == DASH_TAB_TRANSIT) parcelCoordinator.maybeAutoRefreshTransit();
        }
        pddPage.resumePage(selected == TAB_PDD);
        jdPage.resumePage(selected == TAB_JD);
        if (selected == TAB_CAINIAO && opened[TAB_CAINIAO]) cainiaoPage.showPage();
        if (!opened[selected]) { completeSelection(selected); return; }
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
        pddPage.destroyPage();
        jdPage.destroyPage();
        cainiaoPage.resetSessionView();
        if (taobaoHost != null) taobaoHost.onDestroy();
        if (parcelCoordinator != null) parcelCoordinator.destroy();
        super.onDestroy();
    }
}
