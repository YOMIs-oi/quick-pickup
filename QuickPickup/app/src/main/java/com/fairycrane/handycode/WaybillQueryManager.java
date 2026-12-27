package com.fairycrane.handycode;

import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Queries waybill numbers on already-authorized official mobile pages in an
 * occluded full-viewport WebView behind the opaque main UI. Supports FIFO
 * queueing, automatic Taobao/Pinduoduo fallback, and strict per-platform host
 * isolation so a previous platform's page can never contaminate the next query.
 */
final class WaybillQueryManager {
    interface Listener {
        void onProgress(String waybill, String platform, String statusText);
        void onFinished(Result result);
    }

    static final class Result {
        final boolean success;
        final String platform, waybill, code, station, courier, detail, message;
        final WaybillResultParser.Problem problem;

        private Result(boolean success, String platform, String waybill, String code,
                String station, String courier, String detail, String message,
                WaybillResultParser.Problem problem) {
            this.success = success;
            this.platform = platform == null ? "" : platform;
            this.waybill = waybill == null ? "" : waybill;
            this.code = code == null ? "" : code;
            this.station = station == null ? "" : station;
            this.courier = courier == null ? "" : courier;
            this.detail = detail == null ? "" : detail;
            this.message = message == null ? "" : message;
            this.problem = problem == null ? WaybillResultParser.Problem.NONE : problem;
        }

        static Result found(String platform, String waybill, String code,
                String station, String courier, String detail) {
            return new Result(true, platform, waybill, code, station, courier, detail, "",
                WaybillResultParser.Problem.NONE);
        }

        static Result failed(String platform, String waybill, String message,
                WaybillResultParser.Problem problem) {
            return new Result(false, platform, waybill, "", "", "", "", message, problem);
        }
    }

    private static final class AttemptOutcome {
        final WaybillResultParser.Problem problem;
        final String message;

        AttemptOutcome(WaybillResultParser.Problem problem, String message) {
            this.problem = problem == null ? WaybillResultParser.Problem.NONE : problem;
            this.message = message == null ? "" : message;
        }
    }

    private static final class Task {
        final String waybill;
        final String requestedPlatform;
        final List<String> platforms;
        final Map<String, AttemptOutcome> outcomes = new LinkedHashMap<>();
        int platformIndex;

        Task(String waybill, String requestedPlatform, List<String> platforms) {
            this.waybill = waybill;
            this.requestedPlatform = requestedPlatform;
            this.platforms = platforms;
        }

        String currentPlatform() {
            return platformIndex >= 0 && platformIndex < platforms.size()
                ? platforms.get(platformIndex) : "taobao";
        }
    }

    private static final long SINGLE_PLATFORM_TIMEOUT_MS = 12000L;
    private static final long PAGE_START_FALLBACK_MS = 2200L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Context appContext;
    private final WebView web;
    private final Listener listener;
    private final Deque<Task> queue = new ArrayDeque<>();
    private final Map<String, byte[]> pddAppBundleCache = new ConcurrentHashMap<>();
    private final String pddSameOriginScript;
    private final Runnable tick = this::runTick;
    private Task currentTask;
    private int generation;
    private boolean active, pageStarted, submitted, paused, destroyed;
    private String prewarmedPlatform = "";
    private boolean prewarmedClean;
    private long startedAt, deadline, submittedAt, remainingDeadlineMs;
    private String lastStage = "", lastUrl = "";

    WaybillQueryManager(Context context, FrameLayout host, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        String sameOrigin = "";
        try {
            sameOrigin = WebAssets.readText(context.getAssets(), "pdd-same-origin.js");
        } catch (IOException ignored) {}
        this.pddSameOriginScript = sameOrigin;
        web = new WebView(context);
        web.setBackgroundColor(Color.TRANSPARENT);
        // Keep the WebView on-screen and non-zero alpha behind the opaque rootLayout
        // so OEM WebView builds do not throttle React hydration, layout, or timers.
        web.setAlpha(0.01f);
        web.setClickable(false);
        web.setFocusable(false);
        web.setFocusableInTouchMode(false);
        web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        web.setVisibility(View.INVISIBLE);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setTextZoom(100);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setLoadsImagesAutomatically(false);
        settings.setBlockNetworkImage(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSafeBrowsingEnabled(true);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (pddSameOriginScript.isEmpty() || !"GET".equals(request.getMethod())) return null;
                String url = request.getUrl().toString();
                if (!UrlPolicy.isPddAppBundle(url)) return null;
                byte[] bytes = loadPddAppBundle(url);
                if (bytes == null) return null;
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-store");
                headers.put("Access-Control-Allow-Origin", "https://m.pinduoduo.net");
                return new WebResourceResponse("application/javascript", "UTF-8", 200, "OK",
                    headers, new ByteArrayInputStream(bytes));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return scheme == null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"));
            }
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (active && currentTask != null && urlMatchesPlatform(url, currentTask.currentPlatform())) {
                    pageStarted = true;
                }
            }
            @Override public void onPageCommitVisible(WebView view, String url) {
                if (active && currentTask != null && urlMatchesPlatform(url, currentTask.currentPlatform())) {
                    pageStarted = true;
                    if (!paused) {
                        handler.removeCallbacks(tick);
                        handler.postDelayed(tick, 120L);
                    }
                }
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (!active && !prewarmedPlatform.isEmpty() && urlMatchesPlatform(url, prewarmedPlatform)
                        && !isAuthRedirectUrl(url)) {
                    prewarmedClean = true;
                }
                if (active && currentTask != null && urlMatchesPlatform(url, currentTask.currentPlatform())) {
                    pageStarted = true;
                    CookieManager.getInstance().flush();
                    if (!paused) {
                        handler.removeCallbacks(tick);
                        handler.postDelayed(tick, 80L);
                    }
                }
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (active && request.isForMainFrame()
                        && currentTask != null && urlMatchesPlatform(request.getUrl().toString(), currentTask.currentPlatform())) {
                    failAttempt(platformName(currentTask.currentPlatform()) + "查询页暂时无法打开，请检查网络后重试。",
                        WaybillResultParser.Problem.NONE);
                }
            }
            @Override public void onReceivedSslError(WebView view, SslErrorHandler sslHandler, android.net.http.SslError error) {
                sslHandler.cancel();
                if (active && currentTask != null) {
                    failAttempt(platformName(currentTask.currentPlatform()) + "查询页安全连接失败，请稍后重试。",
                        WaybillResultParser.Problem.NONE);
                }
            }
            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                if (active) {
                    failAttempt("官方查询页组件已停止，请重试。", WaybillResultParser.Problem.NONE);
                }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) { request.deny(); }
        });
        host.addView(web, 0, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.onPause();
    }

    private static boolean urlMatchesPlatform(String url, String platform) {
        if (url == null || url.isEmpty() || "about:blank".equals(url)) return false;
        String host = extractHost(url);
        if (host.isEmpty()) return false;
        if ("pdd".equals(platform)) {
            return host.contains("pinduoduo") || host.contains("yangkeduo");
        }
        return host.contains("taobao") || host.contains("tmall") || host.contains("cainiao")
            || host.contains("alipay") || host.contains("alibaba");
    }

    private static String extractHost(String url) {
        try {
            String host = Uri.parse(url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    boolean isBusy() { return active || !queue.isEmpty(); }

    boolean isQuerying(String waybill) {
        String normalized = normalizeWaybill(waybill);
        if (normalized.isEmpty()) return false;
        if (currentTask != null && currentTask.waybill.equalsIgnoreCase(normalized)) return true;
        for (Task task : queue) {
            if (task.waybill.equalsIgnoreCase(normalized)) return true;
        }
        return false;
    }

    /** Enqueues a background query. Platform may be "auto", "taobao", or "pdd". */
    void enqueue(String requestedPlatform, String waybill, boolean preferPddFirst) {
        if (destroyed) return;
        String normalized = normalizeWaybill(waybill);
        if (normalized.isEmpty()) return;
        if (currentTask != null && currentTask.waybill.equalsIgnoreCase(normalized)) return;
        for (Task existing : queue) {
            if (existing.waybill.equalsIgnoreCase(normalized)) return;
        }
        List<String> platforms = new ArrayList<>(2);
        if ("taobao".equals(requestedPlatform)) {
            platforms.add("taobao");
        } else if ("pdd".equals(requestedPlatform)) {
            platforms.add("pdd");
        } else {
            boolean hasTb = hasTaobaoSession();
            boolean hasPdd = hasPddSession();
            if (hasTb && !hasPdd) {
                platforms.add("taobao");
            } else if (hasPdd && !hasTb) {
                platforms.add("pdd");
            } else if (preferPddFirst) {
                platforms.add("pdd");
                platforms.add("taobao");
            } else {
                platforms.add("taobao");
                platforms.add("pdd");
            }
        }
        Task task = new Task(normalized, requestedPlatform == null ? "auto" : requestedPlatform, platforms);
        queue.addLast(task);
        if (listener != null && active) {
            listener.onProgress(normalized, task.currentPlatform(), "排队等待后台查询…");
        }
        if (!active) startNextTask();
    }

    void cancel(String waybill) {
        String normalized = normalizeWaybill(waybill);
        if (normalized.isEmpty()) return;
        Iterator<Task> it = queue.iterator();
        while (it.hasNext()) {
            if (it.next().waybill.equalsIgnoreCase(normalized)) {
                it.remove();
            }
        }
        if (currentTask != null && currentTask.waybill.equalsIgnoreCase(normalized)) {
            currentTask = null;
            active = false;
            generation++;
            handler.removeCallbacks(tick);
            web.stopLoading();
            startNextTask();
        }
    }

    private static boolean isAuthRedirectUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("/login") || lower.contains("login.") || lower.contains("passport") || lower.contains("signin");
    }

    /** Preloads the target official add-package page while the user types in the dialog. */
    void prewarm(String requestedPlatform, boolean preferPddFirst) {
        if (destroyed || active || paused || !queue.isEmpty()) return;
        String target;
        if ("pdd".equals(requestedPlatform)) {
            target = "pdd";
        } else if ("taobao".equals(requestedPlatform)) {
            target = "taobao";
        } else {
            boolean hasTb = hasTaobaoSession();
            boolean hasPdd = hasPddSession();
            if (hasTb && !hasPdd) target = "taobao";
            else if (hasPdd && !hasTb) target = "pdd";
            else if (preferPddFirst) target = "pdd";
            else if (hasTb) target = "taobao";
            else return;
        }
        if (target.equals(prewarmedPlatform) && prewarmedClean && urlMatchesPlatform(web.getUrl(), target)) {
            return;
        }
        prewarmedPlatform = target;
        prewarmedClean = false;
        String url = "pdd".equals(target)
            ? "https://m.pinduoduo.net/mdkd/add-package"
            : UrlPolicy.TAOBAO_ADD_PACKAGE_ENTRY;
        web.setVisibility(View.VISIBLE);
        web.onResume();
        web.stopLoading();
        web.loadUrl(url);
    }

    void clearPrewarm() {
        prewarmedPlatform = "";
        prewarmedClean = false;
        if (!active && !destroyed) {
            web.stopLoading();
            web.loadUrl("about:blank");
            web.setVisibility(View.INVISIBLE);
            web.onPause();
        }
    }

    private void startNextTask() {
        if (destroyed) return;
        currentTask = queue.pollFirst();
        if (currentTask == null) {
            active = false;
            prewarmedPlatform = "";
            prewarmedClean = false;
            handler.removeCallbacks(tick);
            web.stopLoading();
            web.loadUrl("about:blank");
            web.setVisibility(View.INVISIBLE);
            web.onPause();
            return;
        }
        startCurrentAttempt();
    }

    private void startCurrentAttempt() {
        Task task = currentTask;
        if (task == null || destroyed) return;
        String platform = task.currentPlatform();
        generation++;
        active = true;
        submitted = false;
        lastStage = "";
        lastUrl = "";
        startedAt = SystemClock.elapsedRealtime();
        submittedAt = 0L;
        deadline = startedAt + SINGLE_PLATFORM_TIMEOUT_MS;
        handler.removeCallbacks(tick);
        if (listener != null) {
            String label = platformName(platform);
            String prefix = task.platformIndex > 0 ? "自动切换至" : "正在后台通过";
            listener.onProgress(task.waybill, platform, prefix + label + "查询取件码…");
        }
        CookieManager.getInstance().flush();
        // Reuse the clean prewarmed page if it is already loading or loaded for this platform!
        boolean reusePrewarm = platform.equals(prewarmedPlatform) && urlMatchesPlatform(web.getUrl(), platform)
            && !isAuthRedirectUrl(web.getUrl());
        prewarmedPlatform = "";
        if (reusePrewarm) {
            pageStarted = prewarmedClean;
            prewarmedClean = false;
            web.setVisibility(View.VISIBLE);
            if (!paused) {
                web.onResume();
                handler.postDelayed(tick, pageStarted ? 60L : 200L);
            } else {
                remainingDeadlineMs = SINGLE_PLATFORM_TIMEOUT_MS;
            }
            return;
        }
        prewarmedClean = false;
        pageStarted = false;
        String url = "pdd".equals(platform)
            ? "https://m.pinduoduo.net/mdkd/add-package"
            : UrlPolicy.TAOBAO_ADD_PACKAGE_ENTRY;
        web.setVisibility(View.VISIBLE);
        if (!paused) web.onResume();
        web.stopLoading();
        web.loadUrl(url);
        if (!paused) handler.postDelayed(tick, 300L);
        else remainingDeadlineMs = SINGLE_PLATFORM_TIMEOUT_MS;
    }

    private static boolean hasTaobaoSession() {
        try {
            CookieManager cm = CookieManager.getInstance();
            return UrlPolicy.hasTaobaoSessionCookie(cm.getCookie("https://pages-fast.m.taobao.com"))
                || UrlPolicy.hasTaobaoSessionCookie(cm.getCookie("https://m.taobao.com"))
                || UrlPolicy.hasTaobaoSessionCookie(cm.getCookie("https://taobao.com"));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean hasPddSession() {
        try {
            String header = CookieManager.getInstance().getCookie("https://m.pinduoduo.net");
            return !UrlPolicy.extractCookieValue(header, "PDDAccessToken").isEmpty();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    void pause() {
        if (destroyed || paused) return;
        paused = true;
        handler.removeCallbacks(tick);
        if (active) {
            remainingDeadlineMs = Math.max(4000L, deadline - SystemClock.elapsedRealtime());
            web.onPause();
        } else if (!prewarmedPlatform.isEmpty()) {
            clearPrewarm();
        }
    }

    void resume() {
        if (destroyed || !paused) return;
        paused = false;
        if (active && currentTask != null) {
            deadline = SystemClock.elapsedRealtime() + (remainingDeadlineMs > 0 ? remainingDeadlineMs : SINGLE_PLATFORM_TIMEOUT_MS);
            web.onResume();
            handler.removeCallbacks(tick);
            handler.postDelayed(tick, 500L);
        }
    }

    private static String normalizeWaybill(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").replace("-", "").toUpperCase(Locale.ROOT);
    }

    private static String platformName(String platform) {
        return "pdd".equals(platform) ? "拼多多" : "淘宝/菜鸟";
    }

    private void runTick() {
        if (!active || currentTask == null || destroyed) return;
        final Task task = currentTask;
        final String platform = task.currentPlatform();
        long now = SystemClock.elapsedRealtime();
        if (now > deadline) {
            String stageHint = submitted ? "已提交但未返回结果" : ("页面未就绪:" + (lastStage.isEmpty() ? "loading" : lastStage));
            failAttempt(platformName(platform) + "暂未查到取件码（" + stageHint + "）。",
                WaybillResultParser.Problem.NOT_FOUND);
            return;
        }
        if (!pageStarted && now - startedAt < PAGE_START_FALLBACK_MS) {
            handler.postDelayed(tick, 220L);
            return;
        }
        final int token = generation;
        String js = submitted ? pollScript(platform) : fillScript(platform, task.waybill, token);
        web.evaluateJavascript(js, raw -> {
            if (!active || destroyed || token != generation || currentTask != task || raw == null) return;
            String json = raw;
            try {
                Object value = new JSONTokener(raw).nextValue();
                if (value instanceof String) json = (String) value;
                JSONObject data = new JSONObject(json);
                String stage = data.optString("stage");
                String url = data.optString("url", "");
                String text = data.optString("text", "");
                String extra = data.optString("extra", "");
                lastStage = stage;
                lastUrl = url;

                // Ignore stale page from a previous attempt or about:blank until target platform loads.
                if ("blank".equals(stage) || "stale".equals(stage) || !urlMatchesPlatform(url, platform)) {
                    handler.postDelayed(tick, 220L);
                    return;
                }

                String combinedText = extra.isEmpty() ? text : (extra + "\n" + text);
                long elapsedAfterSubmit = submitted ? (SystemClock.elapsedRealtime() - submittedAt) : 0L;

                boolean inputActive = "filled".equals(stage) || "submitted-just-now".equals(stage)
                    || "submitted-auto".equals(stage);
                WaybillResultParser.Problem problem = WaybillResultParser.detectProblem(
                    combinedText, url, submitted, elapsedAfterSubmit);
                if ("login".equals(stage) || (!inputActive && problem == WaybillResultParser.Problem.LOGIN_REQUIRED)) {
                    String host = extractHost(url);
                    String detail = host.isEmpty() ? "" : ("（" + host + "）");
                    failAttempt(platformName(platform) + "需要登录后才能查询" + detail + "。",
                        WaybillResultParser.Problem.LOGIN_REQUIRED);
                    return;
                }
                if (problem == WaybillResultParser.Problem.CAPTCHA_REQUIRED) {
                    failAttempt(platformName(platform) + "需要安全验证，请到「完整页面」手动查询。",
                        WaybillResultParser.Problem.CAPTCHA_REQUIRED);
                    return;
                }

                if (!submitted) {
                    if ("filled".equals(stage)) {
                        handler.postDelayed(tick, 180L);
                        return;
                    }
                    if ("submitted-just-now".equals(stage)) {
                        submitted = true;
                        submittedAt = SystemClock.elapsedRealtime();
                        if (listener != null) {
                            listener.onProgress(task.waybill, platform,
                                "已提交单号，等待" + platformName(platform) + "返回取件码…");
                        }
                        handler.postDelayed(tick, 350L);
                        return;
                    }
                    handler.postDelayed(tick, 240L);
                    return;
                }

                WaybillResultParser.Parsed parsed = WaybillResultParser.parse(
                    combinedText, task.waybill, elapsedAfterSubmit >= 350L);
                if (parsed != null) {
                    completeTask(Result.found(platform, task.waybill, parsed.code,
                        parsed.station, parsed.courier, parsed.detail));
                    return;
                }
                if (problem == WaybillResultParser.Problem.PHONE_VERIFY_REQUIRED) {
                    failAttempt("收件手机号与当前" + platformName(platform) + "账号不同，请点「完整页面 → 添加包裹」核验尾号后查看取件码。",
                        WaybillResultParser.Problem.PHONE_VERIFY_REQUIRED);
                    return;
                }
                if (problem == WaybillResultParser.Problem.ALREADY_PICKED_UP) {
                    failAttempt("该包裹已签收或已取走，官方页面不再提供取件码。",
                        WaybillResultParser.Problem.ALREADY_PICKED_UP);
                    return;
                }
                if (problem == WaybillResultParser.Problem.IN_TRANSIT) {
                    failAttempt(platformName(platform) + "显示包裹暂未到站（已开启追踪，到站后点重试即可更新取件码）。",
                        WaybillResultParser.Problem.IN_TRANSIT);
                    return;
                }
                if (problem == WaybillResultParser.Problem.NOT_FOUND) {
                    failAttempt(platformName(platform) + "暂未查到该单号的取件码（可能未到站或无记录）。",
                        WaybillResultParser.Problem.NOT_FOUND);
                    return;
                }
                handler.postDelayed(tick, 240L);
            } catch (Exception ignored) {
                handler.postDelayed(tick, 240L);
            }
        });
    }

    private void failAttempt(String message, WaybillResultParser.Problem problem) {
        if (!active || currentTask == null) return;
        Task task = currentTask;
        String current = task.currentPlatform();
        task.outcomes.put(current, new AttemptOutcome(problem, message));

        // Definitive hits on this platform (parcel exists, just picked up, not arrived, or needs phone verify):
        if (problem == WaybillResultParser.Problem.ALREADY_PICKED_UP
                || problem == WaybillResultParser.Problem.IN_TRANSIT
                || problem == WaybillResultParser.Problem.PHONE_VERIFY_REQUIRED) {
            completeTask(Result.failed(current, task.waybill, message, problem));
            return;
        }

        if (task.platformIndex + 1 < task.platforms.size()) {
            task.platformIndex++;
            startCurrentAttempt();
            return;
        }

        if (task.platforms.size() == 1) {
            completeTask(Result.failed(current, task.waybill, message, problem));
            return;
        }

        int loginCount = 0;
        String loggedInPlatform = null;
        AttemptOutcome loggedInOutcome = null;
        String unloggedPlatform = null;
        String captchaPlatform = null;
        for (Map.Entry<String, AttemptOutcome> entry : task.outcomes.entrySet()) {
            WaybillResultParser.Problem p = entry.getValue().problem;
            if (p == WaybillResultParser.Problem.LOGIN_REQUIRED) {
                loginCount++;
                unloggedPlatform = entry.getKey();
            } else {
                loggedInPlatform = entry.getKey();
                loggedInOutcome = entry.getValue();
                if (p == WaybillResultParser.Problem.CAPTCHA_REQUIRED) {
                    captchaPlatform = entry.getKey();
                }
            }
        }

        if (loginCount == task.platforms.size()) {
            AttemptOutcome tbOut = task.outcomes.get("taobao");
            String tbDetail = tbOut != null ? tbOut.message : "";
            completeTask(Result.failed("auto", task.waybill,
                "淘宝和拼多多均提示需登录。" + (tbDetail.isEmpty() ? "" : tbDetail),
                WaybillResultParser.Problem.LOGIN_REQUIRED));
        } else if (captchaPlatform != null) {
            completeTask(Result.failed(captchaPlatform, task.waybill,
                platformName(captchaPlatform) + "需要完成安全验证，请到「完整页面」查看。",
                WaybillResultParser.Problem.CAPTCHA_REQUIRED));
        } else if (loggedInPlatform != null && unloggedPlatform != null) {
            String note = (loggedInOutcome != null && !loggedInOutcome.message.isEmpty()
                ? loggedInOutcome.message : (platformName(loggedInPlatform) + "暂未查到取件码。"))
                + "（" + platformName(unloggedPlatform) + "未登录）";
            completeTask(Result.failed(unloggedPlatform, task.waybill, note,
                loggedInOutcome != null ? loggedInOutcome.problem : WaybillResultParser.Problem.NOT_FOUND));
        } else {
            completeTask(Result.failed("auto", task.waybill,
                "淘宝和拼多多均暂未查到取件码（可能尚未到站，可稍后点重试）。",
                WaybillResultParser.Problem.NOT_FOUND));
        }
    }

    private void completeTask(Result result) {
        active = false;
        generation++;
        handler.removeCallbacks(tick);
        currentTask = null;
        if (listener != null) listener.onFinished(result);
        startNextTask();
    }

    private String fillScript(String expectedPlatform, String waybill, int gen) {
        String ep = JSONObject.quote(expectedPlatform);
        String w = JSONObject.quote(waybill);
        String g = JSONObject.quote(String.valueOf(gen));
        return "(function(){try{"
            + "var h=(location.hostname||'').toLowerCase(),u=location.href||'',ep=" + ep + ";"
            + "if(!u||u==='about:blank')return JSON.stringify({stage:'blank',url:u});"
            + "var isPddHost=h.indexOf('pinduoduo')>=0||h.indexOf('yangkeduo')>=0;"
            + "var isTbHost=h.indexOf('taobao')>=0||h.indexOf('tmall')>=0||h.indexOf('cainiao')>=0||h.indexOf('alipay')>=0||h.indexOf('alibaba')>=0;"
            + "if((ep==='pdd'&&!isPddHost)||(ep!=='pdd'&&!isTbHost))return JSON.stringify({stage:'stale',url:u});"
            + "if(/\\/login|login\\.|passport|signin/.test(u.toLowerCase()))return JSON.stringify({stage:'login',url:u});"
            + "var tb=ep!=='pdd',pdd=ep==='pdd';"
            + "function findInput(){"
            + " var el=tb?document.getElementById('J-search'):document.getElementById('id111s');"
            + " if(el)return el;"
            + " var list=document.querySelectorAll('input[type=\"search\"],input[placeholder*=\"单号\"],input[placeholder*=\"运单\"],input[placeholder*=\"快递\"],textarea[placeholder*=\"单号\"],input:not([type=\"hidden\"]):not([type=\"checkbox\"]):not([type=\"radio\"]):not([type=\"button\"]):not([type=\"submit\"])');"
            + " for(var k=0;k<list.length;k++){var r=list[k].getBoundingClientRect();if(r.width>30&&r.height>12)return list[k];}"
            + " return list.length?list[0]:null;"
            + "}"
            + "function findButton(){"
            + " if(tb){"
            + "  var tbRow=document.querySelector('[class*=\"loading--\"]');"
            + "  if(tbRow&&(tbRow.textContent||'').indexOf('搜索并添加')>=0)return tbRow;"
            + "  var tbLbl=document.querySelector('[class*=\"loading-label--\"]');"
            + "  if(tbLbl)return tbLbl.closest('[class*=\"loading--\"]')||tbLbl;"
            + " }"
            + " var btn=document.querySelector('.submit-btn,button[type=\"submit\"],[class*=\"submit-btn\"],[class*=\"search-btn\"],[class*=\"confirm-btn\"]');"
            + " if(btn)return btn;"
            + " var nodes=document.querySelectorAll('button,[role=\"button\"],a,div,span');"
            + " for(var k=0;k<nodes.length;k++){var n=nodes[k];if(n.children&&n.children.length>2)continue;"
            + "  var t=(n.textContent||'').replace(/\\s+/g,'');"
            + "  if(/^(搜索并添加|查询|搜索|确定|确认|添加|提交|添加包裹|查快递)$/.test(t)){var r=n.getBoundingClientRect();if(r.width>24&&r.height>16)return n;}"
            + " }return null;"
            + "}"
            + "var i=findInput(),b=findButton();"
            + "var bodyText=(document.body?document.body.innerText:'').slice(0,20000);"
            + "if(!i||(pdd&&!b))return JSON.stringify({stage:'missing',url:u,text:bodyText.slice(0,6000)});"
            + "var w=" + w + ",gen=" + g + ",root=document.documentElement;"
            + "if(root.getAttribute('data-hc-wq-gen')!==gen){root.setAttribute('data-hc-wq-gen',gen);root.setAttribute('data-hc-wq','');root.setAttribute('data-hc-wq-wait','0');}"
            + "var st=i.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;"
            + "var desc=Object.getOwnPropertyDescriptor(st,'value'),setter=desc&&desc.set;"
            + "var s=root.getAttribute('data-hc-wq')||'';"
            + "function setVal(val){if(setter)setter.call(i,val);else i.value=val;i.dispatchEvent(new Event('input',{bubbles:true}));i.dispatchEvent(new Event('change',{bubbles:true}));}"
            + "if(!s){i.focus();setVal(w);root.setAttribute('data-hc-wq','filled');"
            + " if(tb){setTimeout(function(){if(root.getAttribute('data-hc-wq-gen')!==gen||root.getAttribute('data-hc-wq')!=='filled')return;"
            + "  var tbBtn=findButton();if(tbBtn){try{tbBtn.click();root.setAttribute('data-hc-wq','submitted-auto');}catch(ig){}}},70);}"
            + " else if(b){try{b.click();root.setAttribute('data-hc-wq','submitted');return JSON.stringify({stage:'submitted-just-now',url:u,text:bodyText});}catch(ig){}}"
            + " return JSON.stringify({stage:'filled',url:u,text:bodyText});}"
            + "if(s==='submitted-auto'){root.setAttribute('data-hc-wq','submitted');return JSON.stringify({stage:'submitted-just-now',url:u,text:bodyText});}"
            + "if(s==='filled'){if((i.value||'').replace(/\\s+/g,'').toUpperCase()!==w){setVal(w);return JSON.stringify({stage:'filled',url:u});}"
            + " if(tb){"
            + "  if(b){try{b.click();}catch(ig){}"
            + "   root.setAttribute('data-hc-wq','submitted');return JSON.stringify({stage:'submitted-just-now',url:u,text:bodyText});}"
            + "  var wt=parseInt(root.getAttribute('data-hc-wq-wait')||'0',10)+1;"
            + "  root.setAttribute('data-hc-wq-wait',String(wt));"
            + "  if(wt<3)return JSON.stringify({stage:'filled',url:u,text:bodyText});"
            + "  i.focus();['keydown','keypress','keyup'].forEach(function(k){var ev=new KeyboardEvent(k,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true});i.dispatchEvent(ev);});"
            + "  if(i.form){try{i.form.dispatchEvent(new Event('submit',{bubbles:true,cancelable:true}));}catch(ig){}}"
            + " }else if(b){b.click();}"
            + " root.setAttribute('data-hc-wq','submitted');return JSON.stringify({stage:'submitted-just-now',url:u,text:bodyText});}"
            + "return JSON.stringify({stage:'poll',url:u,text:bodyText});"
            + "}catch(e){return JSON.stringify({stage:'error',message:String(e||'')});}})()";
    }

    private String pollScript(String expectedPlatform) {
        String ep = JSONObject.quote(expectedPlatform);
        return "(function(){try{"
            + "var h=(location.hostname||'').toLowerCase(),u=location.href||'',ep=" + ep + ";"
            + "var isPddHost=h.indexOf('pinduoduo')>=0||h.indexOf('yangkeduo')>=0;"
            + "var isTbHost=h.indexOf('taobao')>=0||h.indexOf('tmall')>=0||h.indexOf('cainiao')>=0||h.indexOf('alipay')>=0||h.indexOf('alibaba')>=0;"
            + "if((ep==='pdd'&&!isPddHost)||(ep!=='pdd'&&!isTbHost))return JSON.stringify({stage:'stale',url:u,extra:'',text:''});"
            + "var extras=[];"
            + "var codeSels='.package-code-value,[data-hc-code],[class*=\"loading-title-text--\"],[class*=\"pickup-code\"],[class*=\"pickupCode\"],[class*=\"pick-code\"],[class*=\"pickCode\"],[class*=\"take-code\"],[class*=\"takeCode\"]';"
            + "var nodes=document.querySelectorAll(codeSels);"
            + "for(var k=0;k<nodes.length&&k<12;k++){var t=(nodes[k].textContent||'').replace(/\\s+/g,' ').trim();if(t&&t.length<=24)extras.push('取件码 '+t);}"
            + "var stNodes=document.querySelectorAll('[class*=\"package-desc--\"],.station-name');"
            + "for(var s=0;s<stNodes.length&&s<6;s++){var st=(stNodes[s].textContent||'').replace(/\\s+/g,' ').trim();if(st&&st.length>=2&&st.length<=70&&st.indexOf('未添加包裹')<0)extras.push('驿站：'+st);}"
            + "var infoNodes=document.querySelectorAll('[class*=\"package-info--\"]');"
            + "for(var m=0;m<infoNodes.length&&m<6;m++){var inf=(infoNodes[m].textContent||'').replace(/\\s+/g,' ').trim();if(inf)extras.push(inf);}"
            + "return JSON.stringify({stage:'poll',url:u,extra:extras.join('\\n'),text:(document.body?document.body.innerText:'').slice(0,20000)});"
            + "}catch(e){return JSON.stringify({stage:'error',url:'',extra:'',text:''});}})()";
    }

    private java.io.File pddBundleDiskFile(String address) {
        try {
            java.io.File dir = new java.io.File(appContext.getCacheDir(), "pdd_wq_bundles_v1");
            if (!dir.exists() && !dir.mkdirs()) return null;
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((pddSameOriginScript.hashCode() + "|" + address).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b));
            return new java.io.File(dir, hex + ".js");
        } catch (Exception ignored) {
            return null;
        }
    }

    private byte[] loadPddAppBundle(String address) {
        byte[] cached = pddAppBundleCache.get(address);
        if (cached != null) return cached;
        java.io.File disk = pddBundleDiskFile(address);
        if (disk != null && disk.isFile() && disk.length() > 0 && disk.length() <= 6 * 1024 * 1024) {
            try (java.io.FileInputStream in = new java.io.FileInputStream(disk);
                 ByteArrayOutputStream out = new ByteArrayOutputStream((int) disk.length())) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                byte[] loaded = out.toByteArray();
                pddAppBundleCache.put(address, loaded);
                return loaded;
            } catch (IOException ignored) {}
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(address).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Accept-Encoding", "gzip");
            if (conn.getResponseCode() != 200) return null;
            String type = conn.getContentType();
            if (type == null || !(type.contains("javascript") || type.contains("ecmascript"))) return null;
            InputStream raw = conn.getInputStream();
            if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) raw = new GZIPInputStream(raw);
            try (InputStream in = raw; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                out.write(pddSameOriginScript.getBytes(StandardCharsets.UTF_8));
                out.write('\n');
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (out.size() + n > 6 * 1024 * 1024) return null;
                    out.write(buf, 0, n);
                }
                byte[] merged = out.toByteArray();
                if (pddAppBundleCache.size() > 4) pddAppBundleCache.clear();
                pddAppBundleCache.put(address, merged);
                if (disk != null) {
                    try {
                        java.io.File tmp = new java.io.File(disk.getParentFile(), disk.getName() + ".tmp");
                        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp)) { fos.write(merged); }
                        if (!tmp.renameTo(disk)) tmp.delete();
                    } catch (Exception ignored) {}
                }
                return merged;
            }
        } catch (IOException ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    void destroy() {
        destroyed = true;
        active = false;
        currentTask = null;
        queue.clear();
        generation++;
        handler.removeCallbacks(tick);
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
        web.onPause();
        web.stopLoading();
        web.setWebChromeClient(null);
        web.setWebViewClient(new WebViewClient());
        web.destroy();
    }
}
