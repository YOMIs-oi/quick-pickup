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
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Multi-stage background courier logistics query manager.
 * Stage 0 (Fast Concurrent HTTP): resolves top candidate couriers via autoComNum
 * and queries m.kuaidi100.com/query directly over HTTPS (typically 0.3-0.8s,
 * supporting up to 3 concurrent refreshes and multi-courier retry on numeric waybills).
 * Stage 1 (WebView fallback): falls back to m.kuaidi100.com mobile page when HTTP
 * is rate-limited or returns an unexpected format.
 * Stage 2 (Official fallback): falls back to the authorized Taobao/Cainiao query
 * page (school-search-ssr) to capture Cainiao-only parcels or arrived pickup codes.
 */
final class LogisticsQueryManager {
    interface Listener {
        void onProgress(String waybill, String statusText);
        void onFinished(Result result);
    }

    static final class Result {
        final boolean success;
        final boolean needsPhoneTail;
        final String waybill;
        final String courier;
        final LogisticsParser.State state;
        final List<LogisticsParser.Node> nodes;
        final String pickupCode;
        final String station;
        final String message;

        private Result(boolean success, boolean needsPhoneTail, String waybill, String courier,
                LogisticsParser.State state, List<LogisticsParser.Node> nodes,
                String pickupCode, String station, String message) {
            this.success = success;
            this.needsPhoneTail = needsPhoneTail;
            this.waybill = waybill == null ? "" : waybill;
            this.courier = courier == null ? "" : courier;
            this.state = state == null ? LogisticsParser.State.UNKNOWN : state;
            this.nodes = nodes == null ? Collections.emptyList() : Collections.unmodifiableList(nodes);
            this.pickupCode = pickupCode == null ? "" : pickupCode;
            this.station = station == null ? "" : station;
            this.message = message == null ? "" : message;
        }

        static Result found(LogisticsParser.Parsed parsed) {
            return new Result(true, false, parsed.waybill, parsed.courier, parsed.state,
                parsed.nodes, parsed.pickupCode, parsed.station, "");
        }

        static Result phoneTailRequired(String waybill, String courier, String message) {
            return new Result(false, true, waybill, courier, LogisticsParser.State.UNKNOWN,
                Collections.emptyList(), "", "", message);
        }

        static Result failed(String waybill, String message) {
            return new Result(false, false, waybill, "", LogisticsParser.State.UNKNOWN,
                Collections.emptyList(), "", "", message);
        }
    }

    private static final class Task {
        final String waybill;
        final String phone4;
        final String forcedComCode;
        final boolean allowTaobaoFallback;
        int channel; // 0 = kuaidi100 WebView, 1 = taobao fallback
        String primaryError = "";

        Task(String waybill, String phone4, String forcedComCode, boolean allowTaobaoFallback, int startChannel) {
            this.waybill = waybill;
            this.phone4 = phone4 == null ? "" : phone4.replaceAll("\\D", "");
            this.forcedComCode = forcedComCode == null ? "" : forcedComCode.trim().toLowerCase(Locale.ROOT);
            this.allowTaobaoFallback = allowTaobaoFallback;
            this.channel = startChannel;
        }
    }

    private static final int CHANNEL_KUAIDI100 = 0;
    private static final int CHANNEL_TAOBAO = 1;
    private static final long KUAIDI100_TIMEOUT_MS = 10000L;
    private static final long TAOBAO_TIMEOUT_MS = 10000L;
    private static final long PAGE_START_FALLBACK_MS = 2200L;
    private static final String MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService httpPool = Executors.newFixedThreadPool(6);
    private final ExecutorService racePool = Executors.newCachedThreadPool();
    private final java.util.concurrent.atomic.AtomicInteger httpSeq = new java.util.concurrent.atomic.AtomicInteger();
    private final Map<String, Integer> activeHttpTokens = new ConcurrentHashMap<>();
    private final WebView web;
    private final Listener listener;
    private final Deque<Task> queue = new ArrayDeque<>();
    private final Runnable tick = this::runTick;

    private Task currentTask;
    private int generation;
    private boolean active, pageStarted, phoneSubmitted, taobaoSubmitted, paused, destroyed;
    private long startedAt, deadline, phoneSubmittedAt, taobaoSubmittedAt, remainingDeadlineMs;

    LogisticsQueryManager(Context context, FrameLayout host, Listener listener) {
        this.listener = listener;
        web = new WebView(context);
        web.setBackgroundColor(Color.TRANSPARENT);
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
        String ua = settings.getUserAgentString();
        if (ua != null && ua.contains("; wv)")) {
            settings.setUserAgentString(ua.replace("; wv)", ")"));
        }

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                if (scheme == null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))) {
                    return true;
                }
                if (active && currentTask != null && currentTask.channel == CHANNEL_KUAIDI100) {
                    String hostName = extractHost(request.getUrl().toString());
                    if (!hostName.isEmpty() && !hostName.contains("kuaidi100")) {
                        return true;
                    }
                }
                return false;
            }
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (active && currentTask != null && urlMatchesChannel(url, currentTask.channel)) {
                    pageStarted = true;
                }
            }
            @Override public void onPageCommitVisible(WebView view, String url) {
                if (active && currentTask != null && urlMatchesChannel(url, currentTask.channel)) {
                    pageStarted = true;
                    if (!paused) {
                        handler.removeCallbacks(tick);
                        handler.postDelayed(tick, 120L);
                    }
                }
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (active && currentTask != null && urlMatchesChannel(url, currentTask.channel)) {
                    pageStarted = true;
                    if (!paused) {
                        handler.removeCallbacks(tick);
                        handler.postDelayed(tick, 80L);
                    }
                }
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (active && request.isForMainFrame() && currentTask != null
                        && urlMatchesChannel(request.getUrl().toString(), currentTask.channel)) {
                    failChannel("物流查询服务暂时无法连接，请检查网络后重试。");
                }
            }
            @Override public void onReceivedSslError(WebView view, SslErrorHandler sslHandler, android.net.http.SslError error) {
                sslHandler.cancel();
                if (active && currentTask != null) {
                    failChannel("物流查询安全连接失败，请稍后重试。");
                }
            }
            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                if (active) {
                    failChannel("物流查询组件已停止，请重试。");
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

    boolean isBusy() {
        return !activeHttpTokens.isEmpty() || active || !queue.isEmpty();
    }

    int pendingCount() {
        return activeHttpTokens.size() + (active ? 1 : 0) + queue.size();
    }

    boolean isQuerying(String waybill) {
        String normalized = normalizeWaybill(waybill);
        if (normalized.isEmpty()) return false;
        if (activeHttpTokens.containsKey(normalized)) return true;
        if (currentTask != null && currentTask.waybill.equalsIgnoreCase(normalized)) return true;
        for (Task t : queue) {
            if (t.waybill.equalsIgnoreCase(normalized)) return true;
        }
        return false;
    }

    void enqueue(String waybill, String phone4, boolean allowTaobaoFallback) {
        enqueue(waybill, phone4, "", allowTaobaoFallback);
    }

    void enqueue(String waybill, String phone4, String forcedComCode, boolean allowTaobaoFallback) {
        if (destroyed) return;
        final String normalized = normalizeWaybill(waybill);
        if (normalized.isEmpty()) return;
        if (isQuerying(normalized)) return;

        final String cleanPhone4 = phone4 == null ? "" : phone4.replaceAll("\\D", "");
        final String cleanCom = forcedComCode == null ? "" : forcedComCode.trim().toLowerCase(Locale.ROOT);
        final int reqToken = httpSeq.incrementAndGet();
        activeHttpTokens.put(normalized, reqToken);
        if (listener != null) {
            listener.onProgress(normalized, activeHttpTokens.size() <= 5
                ? "正在高速查询物流轨迹…"
                : "排队等待查询物流…");
        }
        try {
            httpPool.execute(() -> runFastHttpLookup(normalized, cleanPhone4, cleanCom, allowTaobaoFallback, reqToken));
        } catch (RuntimeException rejected) {
            activeHttpTokens.remove(normalized, reqToken);
        }
    }

    void cancel(String waybill) {
        String normalized = normalizeWaybill(waybill);
        if (normalized.isEmpty()) return;
        activeHttpTokens.remove(normalized);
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

    private boolean isTokenActive(String waybill, int reqToken) {
        return !destroyed && Integer.valueOf(reqToken).equals(activeHttpTokens.get(waybill));
    }

    private void runFastHttpLookup(String waybill, String phone4, String forcedComCode,
            boolean allowTaobaoFallback, int reqToken) {
        boolean cleanEmptyFromServer = false;
        boolean hadRateLimitOrChallenge = false;
        boolean hadNetworkError = false;
        Result immediate = null;
        try {
            if (!isTokenActive(waybill, reqToken)) return;
            java.util.Set<String> triedCodes = new java.util.HashSet<>();
            int tried = 0;

            // 0ms fast-path: if courier is already known (user-forced or reliable waybill prefix),
            // hit m.kuaidi100.com/query immediately without paying the autoComNum RTT first.
            String directCode = (forcedComCode != null && !forcedComCode.isEmpty())
                ? forcedComCode
                : LogisticsParser.guessComCodeByPrefix(waybill);
            if (!directCode.isEmpty()) {
                String directName = (forcedComCode != null && !forcedComCode.isEmpty())
                    ? LogisticsParser.courierNameForCode(directCode)
                    : LogisticsParser.guessCourierByPrefix(waybill);
                triedCodes.add(directCode);
                tried++;
                HttpQueryOutcome directOutcome = queryKuaidi100Http(directCode, directName, waybill, phone4);
                if (directOutcome.result != null) {
                    immediate = directOutcome.result;
                } else if (directOutcome.kind == HttpQueryOutcome.KIND_EMPTY) {
                    cleanEmptyFromServer = true;
                } else if (directOutcome.kind == HttpQueryOutcome.KIND_RATE_LIMIT) {
                    hadRateLimitOrChallenge = true;
                } else {
                    hadNetworkError = true;
                }
            }

            if (immediate == null && isTokenActive(waybill, reqToken)) {
                Map<String, String> candidates = resolveAutoComCouriers(waybill);
                List<Map.Entry<String, String>> remaining = new ArrayList<>();
                for (Map.Entry<String, String> entry : candidates.entrySet()) {
                    if (triedCodes.add(entry.getKey()) && remaining.size() < Math.max(0, 3 - tried)) {
                        remaining.add(entry);
                    }
                }
                if (remaining.size() >= 2) {
                    // True completion-order race of top 2 candidate couriers: returns as soon as either hits!
                    java.util.concurrent.ExecutorCompletionService<HttpQueryOutcome> ecs =
                        new java.util.concurrent.ExecutorCompletionService<>(racePool);
                    List<java.util.concurrent.Future<HttpQueryOutcome>> futures = new ArrayList<>(2);
                    for (int i = 0; i < 2; i++) {
                        final Map.Entry<String, String> c = remaining.get(i);
                        futures.add(ecs.submit(() -> queryKuaidi100Http(c.getKey(), c.getValue(), waybill, phone4)));
                    }
                    long raceDeadline = SystemClock.elapsedRealtime() + 5200L;
                    for (int i = 0; i < 2; i++) {
                        if (!isTokenActive(waybill, reqToken)) break;
                        long left = Math.max(50L, raceDeadline - SystemClock.elapsedRealtime());
                        try {
                            java.util.concurrent.Future<HttpQueryOutcome> done =
                                ecs.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS);
                            if (done == null) {
                                hadNetworkError = true;
                                break;
                            }
                            HttpQueryOutcome outcome = done.get();
                            if (outcome != null && outcome.result != null) {
                                immediate = outcome.result;
                                break;
                            } else if (outcome != null) {
                                if (outcome.kind == HttpQueryOutcome.KIND_EMPTY) cleanEmptyFromServer = true;
                                else if (outcome.kind == HttpQueryOutcome.KIND_RATE_LIMIT) hadRateLimitOrChallenge = true;
                                else hadNetworkError = true;
                            }
                        } catch (Exception ignored) {
                            hadNetworkError = true;
                        }
                    }
                    for (java.util.concurrent.Future<HttpQueryOutcome> f : futures) {
                        if (!f.isDone()) f.cancel(true);
                    }
                    if (immediate == null && remaining.size() >= 3 && isTokenActive(waybill, reqToken)) {
                        Map.Entry<String, String> third = remaining.get(2);
                        HttpQueryOutcome outcome = queryKuaidi100Http(third.getKey(), third.getValue(), waybill, phone4);
                        if (outcome.result != null) immediate = outcome.result;
                        else if (outcome.kind == HttpQueryOutcome.KIND_EMPTY) cleanEmptyFromServer = true;
                        else if (outcome.kind == HttpQueryOutcome.KIND_RATE_LIMIT) hadRateLimitOrChallenge = true;
                        else hadNetworkError = true;
                    }
                } else if (remaining.size() == 1) {
                    Map.Entry<String, String> only = remaining.get(0);
                    HttpQueryOutcome outcome = queryKuaidi100Http(only.getKey(), only.getValue(), waybill, phone4);
                    if (outcome.result != null) immediate = outcome.result;
                    else if (outcome.kind == HttpQueryOutcome.KIND_EMPTY) cleanEmptyFromServer = true;
                    else if (outcome.kind == HttpQueryOutcome.KIND_RATE_LIMIT) hadRateLimitOrChallenge = true;
                    else hadNetworkError = true;
                }
            }
        } catch (Exception ignored) {
            hadNetworkError = true;
        }

        final Result finalResult = immediate;
        final boolean hadTransportOrChallengeError = hadRateLimitOrChallenge || hadNetworkError;
        final boolean skipKuaidiWebView = cleanEmptyFromServer && !hadTransportOrChallengeError;
        final String fallbackHint = hadRateLimitOrChallenge
            ? "接口限流或触发校验，已自动切备用通道…"
            : (hadNetworkError ? "网络连接波动，正在尝试备用通道…" : "");
        final String errSummary = skipKuaidiWebView
            ? "暂未查到该单号的物流轨迹（可能刚发货尚未揽收）。"
            : (hadNetworkError && !hadRateLimitOrChallenge ? "网络连接超时，请检查网络后点「刷新」重试。" : "");
        handler.post(() -> {
            if (destroyed || !activeHttpTokens.remove(waybill, reqToken)) return;
            if (finalResult != null) {
                if (listener != null) listener.onFinished(finalResult);
                return;
            }
            if (skipKuaidiWebView && !allowTaobaoFallback) {
                if (listener != null) {
                    listener.onFinished(Result.failed(waybill,
                        "暂未查到该单号的物流轨迹（可能刚发货尚未揽收，或快递公司不匹配，可点「换快递」重试）。"));
                }
                return;
            }
            if (!fallbackHint.isEmpty() && listener != null) {
                listener.onProgress(waybill, fallbackHint);
            }
            int startChannel = skipKuaidiWebView ? CHANNEL_TAOBAO : CHANNEL_KUAIDI100;
            enqueueWebViewFallback(waybill, phone4, forcedComCode, allowTaobaoFallback, startChannel, errSummary);
        });
    }

    /** Lightweight synchronous HTTPS probe usable from the home-screen widget refresh. */
    static Result fastHttpProbe(String rawWaybill, String phone4, String forcedComCode) {
        String waybill = normalizeWaybill(rawWaybill);
        if (waybill.isEmpty()) return null;
        String cleanPhone4 = phone4 == null ? "" : phone4.replaceAll("\\D", "");
        String cleanCom = forcedComCode == null ? "" : forcedComCode.trim().toLowerCase(Locale.ROOT);
        String directCode = !cleanCom.isEmpty() ? cleanCom : LogisticsParser.guessComCodeByPrefix(waybill);
        if (!directCode.isEmpty()) {
            String directName = !cleanCom.isEmpty()
                ? LogisticsParser.courierNameForCode(directCode)
                : LogisticsParser.guessCourierByPrefix(waybill);
            HttpQueryOutcome outcome = queryKuaidi100HttpStatic(directCode, directName, waybill, cleanPhone4);
            if (outcome.result != null) return outcome.result;
        }
        Map<String, String> auto = resolveAutoComCouriersStatic(waybill);
        int tried = 0;
        for (Map.Entry<String, String> entry : auto.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(directCode)) continue;
            if (++tried > 2) break;
            HttpQueryOutcome outcome = queryKuaidi100HttpStatic(entry.getKey(), entry.getValue(), waybill, cleanPhone4);
            if (outcome.result != null) return outcome.result;
        }
        return null;
    }

    private void enqueueWebViewFallback(String waybill, String phone4, String forcedComCode,
            boolean allowTaobaoFallback, int startChannel, String primaryError) {
        if (destroyed) return;
        if (currentTask != null && currentTask.waybill.equalsIgnoreCase(waybill)) return;
        for (Task existing : queue) {
            if (existing.waybill.equalsIgnoreCase(waybill)) return;
        }
        Task task = new Task(waybill, phone4, forcedComCode, allowTaobaoFallback, startChannel);
        task.primaryError = primaryError == null ? "" : primaryError;
        queue.addLast(task);
        if (listener != null && active) {
            listener.onProgress(waybill, "排队等待深度查询物流…");
        }
        if (!active) startNextTask();
    }

    private Map<String, String> resolveAutoComCouriers(String waybill) {
        return resolveAutoComCouriersStatic(waybill);
    }

    private static Map<String, String> resolveAutoComCouriersStatic(String waybill) {
        Map<String, String> candidates = new LinkedHashMap<>();
        String encoded = Uri.encode(waybill);
        // Prefer same-host m.kuaidi100.com endpoint so TLS keep-alive socket is shared with /query.
        String[] endpoints = {
            "https://m.kuaidi100.com/apicenter/kdquerytools.do?method=autoComNum&text=" + encoded,
            "https://www.kuaidi100.com/autonumber/autoComNum?text=" + encoded
        };
        for (String url : endpoints) {
            try {
                String body = httpGet(url, "https://m.kuaidi100.com/", 3500, 3800);
                if (body == null || body.isEmpty()) continue;
                JSONObject json = new JSONObject(body);
                JSONArray auto = json.optJSONArray("auto");
                if (auto != null) {
                    for (int i = 0; i < auto.length() && candidates.size() < 4; i++) {
                        JSONObject item = auto.optJSONObject(i);
                        if (item == null) continue;
                        String code = item.optString("comCode", "").trim();
                        String name = item.optString("name", "").trim();
                        if (!code.isEmpty() && !candidates.containsKey(code)) {
                            candidates.put(code, name);
                        }
                    }
                }
                if (!candidates.isEmpty()) break;
            } catch (Exception ignored) {}
        }
        return candidates;
    }

    private static final class HttpQueryOutcome {
        static final int KIND_OK = 0;
        static final int KIND_EMPTY = 1;
        static final int KIND_RATE_LIMIT = 2;
        static final int KIND_NETWORK = 3;

        final Result result;
        final int kind;

        HttpQueryOutcome(Result result, int kind) {
            this.result = result;
            this.kind = kind;
        }
    }

    private HttpQueryOutcome queryKuaidi100Http(String comCode, String courierName, String waybill, String phone4) {
        return queryKuaidi100HttpStatic(comCode, courierName, waybill, phone4);
    }

    private static HttpQueryOutcome queryKuaidi100HttpStatic(String comCode, String courierName, String waybill, String phone4) {
        try {
            String url = "https://m.kuaidi100.com/query?type=" + Uri.encode(comCode)
                + "&postid=" + Uri.encode(waybill)
                + "&id=1&valicode=&temp=" + Math.random()
                + "&phone=" + Uri.encode(phone4 == null ? "" : phone4);
            String referer = "https://m.kuaidi100.com/app/query/?nu=" + Uri.encode(waybill);
            String body = httpGet(url, referer, 3500, 4500);
            if (body == null || body.isEmpty()) {
                return new HttpQueryOutcome(null, HttpQueryOutcome.KIND_NETWORK);
            }
            JSONObject json = new JSONObject(body);
            String status = json.optString("status", "");
            if ("408".equals(status)) {
                String label = courierName.isEmpty() ? LogisticsParser.guessCourierByPrefix(waybill) : courierName;
                String msg = (phone4 != null && phone4.length() == 4)
                    ? "手机号后4位校验未通过，请核对收件人手机尾号后重试。"
                    : "该快递（如顺丰）需要提供收件人手机后4位才能查询物流。";
                return new HttpQueryOutcome(Result.phoneTailRequired(waybill, label, msg), HttpQueryOutcome.KIND_OK);
            }
            if ("200".equals(status)) {
                JSONArray arr = json.optJSONArray("data");
                List<LogisticsParser.Node> nodes = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length() && i < 60; i++) {
                        JSONObject item = arr.optJSONObject(i);
                        if (item == null) continue;
                        String tm = item.optString("ftime", item.optString("time", ""));
                        String ctx = item.optString("context", "");
                        if (!ctx.trim().isEmpty()) {
                            nodes.add(new LogisticsParser.Node(tm, ctx));
                        }
                    }
                }
                String stateCode = json.optString("state", "");
                boolean isFinish = "3".equals(stateCode) || "4".equals(stateCode);
                LogisticsParser.Parsed parsed = LogisticsParser.parse(waybill, courierName, nodes, isFinish);
                if (!parsed.nodes.isEmpty()) {
                    return new HttpQueryOutcome(Result.found(parsed), HttpQueryOutcome.KIND_OK);
                }
                return new HttpQueryOutcome(null, HttpQueryOutcome.KIND_EMPTY);
            }
            String msg = json.optString("message", "");
            if ("201".equals(status) || msg.contains("查无结果") || msg.contains("暂无") || msg.contains("参数异常")) {
                return new HttpQueryOutcome(null, HttpQueryOutcome.KIND_EMPTY);
            }
            if ("403".equals(status) || "429".equals(status) || msg.contains("频繁") || msg.contains("验证") || msg.contains("限制")) {
                return new HttpQueryOutcome(null, HttpQueryOutcome.KIND_RATE_LIMIT);
            }
            return new HttpQueryOutcome(null, HttpQueryOutcome.KIND_RATE_LIMIT);
        } catch (IOException io) {
            return new HttpQueryOutcome(null, HttpQueryOutcome.KIND_NETWORK);
        } catch (Exception ignored) {
            return new HttpQueryOutcome(null, HttpQueryOutcome.KIND_RATE_LIMIT);
        }
    }

    private static String httpGet(String address, String referer, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(address).openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("User-Agent", MOBILE_UA);
            conn.setRequestProperty("Referer", referer);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("X-Requested-With", "XMLHttpRequest");
            conn.setRequestProperty("Accept-Encoding", "gzip");
            try {
                String cookie = CookieManager.getInstance().getCookie(address);
                if (cookie != null && !cookie.isEmpty()) {
                    conn.setRequestProperty("Cookie", cookie);
                }
            } catch (RuntimeException ignored) {}
            int code = conn.getResponseCode();
            try {
                Map<String, List<String>> headers = conn.getHeaderFields();
                if (headers != null) {
                    for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                        if ("Set-Cookie".equalsIgnoreCase(entry.getKey()) && entry.getValue() != null) {
                            CookieManager cm = CookieManager.getInstance();
                            for (String sc : entry.getValue()) {
                                if (sc != null && !sc.isEmpty()) cm.setCookie(address, sc);
                            }
                        }
                    }
                }
            } catch (RuntimeException ignored) {}
            if (code != 200) return null;
            InputStream raw = conn.getInputStream();
            if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) {
                raw = new GZIPInputStream(raw);
            }
            try (InputStream in = raw; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (out.size() + n > 512 * 1024) return null;
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void startNextTask() {
        if (destroyed) return;
        currentTask = queue.pollFirst();
        if (currentTask == null) {
            active = false;
            handler.removeCallbacks(tick);
            web.stopLoading();
            web.loadUrl("about:blank");
            web.setVisibility(View.INVISIBLE);
            web.onPause();
            return;
        }
        startChannelAttempt();
    }

    private void startChannelAttempt() {
        Task task = currentTask;
        if (task == null || destroyed) return;
        generation++;
        active = true;
        pageStarted = false;
        phoneSubmitted = false;
        taobaoSubmitted = false;
        startedAt = SystemClock.elapsedRealtime();
        phoneSubmittedAt = 0L;
        taobaoSubmittedAt = 0L;
        deadline = startedAt + (task.channel == CHANNEL_KUAIDI100 ? KUAIDI100_TIMEOUT_MS : TAOBAO_TIMEOUT_MS);
        handler.removeCallbacks(tick);

        String url;
        if (task.channel == CHANNEL_KUAIDI100) {
            if (listener != null) listener.onProgress(task.waybill, "正在通过网页通道深度查询物流…");
            url = "https://m.kuaidi100.com/app/query/?nu=" + Uri.encode(task.waybill)
                + (task.forcedComCode.isEmpty() ? "" : ("&com=" + Uri.encode(task.forcedComCode)));
        } else {
            if (listener != null) listener.onProgress(task.waybill, "正在通过官方通道补充查询…");
            url = UrlPolicy.TAOBAO_ADD_PACKAGE_ENTRY;
        }

        web.setVisibility(View.VISIBLE);
        if (!paused) web.onResume();
        web.stopLoading();
        web.loadUrl(url);
        if (!paused) handler.postDelayed(tick, 280L);
        else remainingDeadlineMs = task.channel == CHANNEL_KUAIDI100 ? KUAIDI100_TIMEOUT_MS : TAOBAO_TIMEOUT_MS;
    }

    void pause() {
        if (destroyed || paused) return;
        paused = true;
        handler.removeCallbacks(tick);
        if (active) {
            remainingDeadlineMs = Math.max(4000L, deadline - SystemClock.elapsedRealtime());
            web.onPause();
        }
    }

    void resume() {
        if (destroyed || !paused) return;
        paused = false;
        if (active && currentTask != null) {
            long fallbackMs = currentTask.channel == CHANNEL_KUAIDI100 ? KUAIDI100_TIMEOUT_MS : TAOBAO_TIMEOUT_MS;
            deadline = SystemClock.elapsedRealtime() + (remainingDeadlineMs > 0 ? remainingDeadlineMs : fallbackMs);
            web.onResume();
            handler.removeCallbacks(tick);
            handler.postDelayed(tick, 400L);
        }
    }

    private void runTick() {
        if (!active || currentTask == null || destroyed) return;
        final Task task = currentTask;
        long now = SystemClock.elapsedRealtime();
        if (now > deadline) {
            failChannel(task.channel == CHANNEL_KUAIDI100
                ? "公共物流查询超时，暂未返回轨迹。"
                : "官方查询页超时，暂未获取到物流信息。");
            return;
        }
        if (!pageStarted && now - startedAt < PAGE_START_FALLBACK_MS) {
            handler.postDelayed(tick, 200L);
            return;
        }
        final int token = generation;
        if (task.channel == CHANNEL_KUAIDI100) {
            pollKuaidi100(task, token);
        } else {
            pollTaobaoFallback(task, token);
        }
    }

    private void pollKuaidi100(Task task, int token) {
        boolean canSubmitPhone = !phoneSubmitted && task.phone4.length() == 4;
        String js = kuaidi100PollScript(canSubmitPhone ? task.phone4 : "");
        web.evaluateJavascript(js, raw -> {
            if (!active || destroyed || token != generation || currentTask != task || raw == null) return;
            try {
                JSONObject data = parseJsObject(raw);
                String stage = data.optString("stage");
                if ("stale".equals(stage) || "blank".equals(stage)) {
                    handler.postDelayed(tick, 220L);
                    return;
                }
                if ("captcha".equals(stage)) {
                    failChannel("物流查询触发安全校验，已自动尝试备用通道。");
                    return;
                }
                if ("phone-submitted".equals(stage)) {
                    phoneSubmitted = true;
                    phoneSubmittedAt = SystemClock.elapsedRealtime();
                    if (listener != null) listener.onProgress(task.waybill, "已提交手机号后4位校验，等待轨迹返回…");
                    handler.postDelayed(tick, 500L);
                    return;
                }
                if ("needs-phone-tail".equals(stage)) {
                    if (phoneSubmitted && SystemClock.elapsedRealtime() - phoneSubmittedAt < 1800L) {
                        handler.postDelayed(tick, 240L);
                        return;
                    }
                    String courier = data.optString("courier", "");
                    if (courier.isEmpty()) courier = LogisticsParser.guessCourierByPrefix(task.waybill);
                    String msg = phoneSubmitted
                        ? "手机号后4位校验未通过，请核对收件人手机尾号后重试。"
                        : "该快递（如顺丰）需要提供收件人手机后4位才能查询物流。";
                    completeTask(Result.phoneTailRequired(task.waybill, courier, msg));
                    return;
                }
                if ("found".equals(stage)) {
                    String courier = data.optString("courier", "");
                    boolean isFinish = data.optBoolean("isFinish", false);
                    JSONArray arr = data.optJSONArray("nodes");
                    List<LogisticsParser.Node> nodes = new ArrayList<>();
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject n = arr.optJSONObject(i);
                            if (n == null) continue;
                            String t = n.optString("time", "");
                            String c = n.optString("text", "");
                            if (!c.trim().isEmpty()) {
                                nodes.add(new LogisticsParser.Node(t, c));
                            }
                        }
                    }
                    LogisticsParser.Parsed parsed = LogisticsParser.parse(task.waybill, courier, nodes, isFinish);
                    if (!parsed.nodes.isEmpty()) {
                        completeTask(Result.found(parsed));
                        return;
                    }
                }
                if ("fail".equals(stage)) {
                    String msg = data.optString("message", "").trim();
                    if (LogisticsParser.needsPhoneTail(msg)) {
                        String courier = data.optString("courier", "");
                        if (courier.isEmpty()) courier = LogisticsParser.guessCourierByPrefix(task.waybill);
                        completeTask(Result.phoneTailRequired(task.waybill, courier,
                            "该快递需要收件人手机号后4位才能查看物流。"));
                        return;
                    }
                    failChannel(msg.isEmpty() ? "暂未查到该单号的物流轨迹（可能刚发货尚未揽收）。" : msg);
                    return;
                }
                handler.postDelayed(tick, 240L);
            } catch (Exception ignored) {
                handler.postDelayed(tick, 240L);
            }
        });
    }

    private void pollTaobaoFallback(Task task, int token) {
        String js = taobaoSubmitted ? taobaoPollScript() : taobaoFillScript(task.waybill, token);
        web.evaluateJavascript(js, raw -> {
            if (!active || destroyed || token != generation || currentTask != task || raw == null) return;
            try {
                JSONObject data = parseJsObject(raw);
                String stage = data.optString("stage");
                String url = data.optString("url", "");
                String text = data.optString("text", "");
                String extra = data.optString("extra", "");

                if ("blank".equals(stage) || "stale".equals(stage) || !urlMatchesChannel(url, CHANNEL_TAOBAO)) {
                    handler.postDelayed(tick, 220L);
                    return;
                }
                String combined = extra.isEmpty() ? text : (extra + "\n" + text);
                long elapsed = taobaoSubmitted ? (SystemClock.elapsedRealtime() - taobaoSubmittedAt) : 0L;
                boolean inputActive = "filled".equals(stage) || "submitted-just-now".equals(stage) || "submitted-auto".equals(stage);
                WaybillResultParser.Problem problem = WaybillResultParser.detectProblem(combined, url, taobaoSubmitted, elapsed);

                if ("login".equals(stage) || (!inputActive && problem == WaybillResultParser.Problem.LOGIN_REQUIRED)
                        || problem == WaybillResultParser.Problem.CAPTCHA_REQUIRED) {
                    failChannel("");
                    return;
                }
                if (!taobaoSubmitted) {
                    if ("filled".equals(stage)) {
                        handler.postDelayed(tick, 180L);
                        return;
                    }
                    if ("submitted-just-now".equals(stage) || "submitted-auto".equals(stage)) {
                        taobaoSubmitted = true;
                        taobaoSubmittedAt = SystemClock.elapsedRealtime();
                        handler.postDelayed(tick, 320L);
                        return;
                    }
                    handler.postDelayed(tick, 240L);
                    return;
                }

                WaybillResultParser.Parsed arrived = WaybillResultParser.parse(combined, task.waybill, elapsed >= 350L);
                if (arrived != null) {
                    String station = arrived.station == null ? "" : arrived.station;
                    String summary = (station.isEmpty() ? "包裹已到站" : ("包裹已到达【" + station + "】"))
                        + "，取件码 " + arrived.code;
                    List<LogisticsParser.Node> nodes = Collections.singletonList(
                        new LogisticsParser.Node("刚刚", summary));
                    LogisticsParser.Parsed parsed = LogisticsParser.parse(
                        task.waybill, arrived.courier, nodes, false);
                    completeTask(Result.found(new LogisticsParser.Parsed(
                        parsed.waybill,
                        parsed.courier,
                        LogisticsParser.State.ARRIVED,
                        parsed.nodes,
                        arrived.code,
                        station.isEmpty() ? parsed.station : station
                    )));
                    return;
                }

                JSONArray trackArr = data.optJSONArray("tracks");
                if (trackArr != null && trackArr.length() > 0 && elapsed >= 350L) {
                    List<LogisticsParser.Node> nodes = new ArrayList<>();
                    for (int i = 0; i < trackArr.length(); i++) {
                        JSONObject row = trackArr.optJSONObject(i);
                        if (row == null) continue;
                        String t = row.optString("time", "");
                        String c = row.optString("text", "");
                        if (!c.trim().isEmpty()) nodes.add(new LogisticsParser.Node(t, c));
                    }
                    LogisticsParser.Parsed parsed = LogisticsParser.parse(task.waybill, "", nodes, false);
                    if (!parsed.nodes.isEmpty()) {
                        completeTask(Result.found(parsed));
                        return;
                    }
                }

                if (problem == WaybillResultParser.Problem.ALREADY_PICKED_UP) {
                    List<LogisticsParser.Node> nodes = Collections.singletonList(
                        new LogisticsParser.Node("最新", "官方页面显示该包裹已签收或已取走"));
                    completeTask(Result.found(LogisticsParser.parse(task.waybill, "", nodes, true)));
                    return;
                }
                if (problem == WaybillResultParser.Problem.IN_TRANSIT) {
                    List<LogisticsParser.Node> nodes = Collections.singletonList(
                        new LogisticsParser.Node("最新", "淘宝/菜鸟显示包裹运输中，暂未到站"));
                    completeTask(Result.found(LogisticsParser.parse(task.waybill, "", nodes, false)));
                    return;
                }
                if (problem == WaybillResultParser.Problem.NOT_FOUND) {
                    failChannel("");
                    return;
                }
                handler.postDelayed(tick, 240L);
            } catch (Exception ignored) {
                handler.postDelayed(tick, 240L);
            }
        });
    }

    private void failChannel(String message) {
        if (!active || currentTask == null) return;
        Task task = currentTask;
        if (task.channel == CHANNEL_KUAIDI100) {
            task.primaryError = message == null ? "" : message;
            if (task.allowTaobaoFallback) {
                task.channel = CHANNEL_TAOBAO;
                startChannelAttempt();
                return;
            }
        }
        String finalMsg = (message != null && !message.isEmpty())
            ? message
            : (!task.primaryError.isEmpty() ? task.primaryError : "暂未查到该单号的物流信息，请稍后刷新重试。");
        completeTask(Result.failed(task.waybill, finalMsg));
    }

    private void completeTask(Result result) {
        active = false;
        generation++;
        handler.removeCallbacks(tick);
        currentTask = null;
        if (listener != null) listener.onFinished(result);
        startNextTask();
    }

    private static JSONObject parseJsObject(String raw) throws Exception {
        String json = raw;
        Object value = new JSONTokener(raw).nextValue();
        if (value instanceof String) json = (String) value;
        return new JSONObject(json);
    }

    private static boolean urlMatchesChannel(String url, int channel) {
        if (url == null || url.isEmpty() || "about:blank".equals(url)) return false;
        String host = extractHost(url);
        if (host.isEmpty()) return false;
        if (channel == CHANNEL_KUAIDI100) {
            return host.contains("kuaidi100");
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

    private static String normalizeWaybill(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").replace("-", "").toUpperCase(Locale.ROOT);
    }

    private static String kuaidi100PollScript(String phone4ToSubmit) {
        String p4 = JSONObject.quote(phone4ToSubmit == null ? "" : phone4ToSubmit);
        return "(function(){try{"
            + "var u=location.href||'',h=(location.hostname||'').toLowerCase();"
            + "if(!u||u==='about:blank')return JSON.stringify({stage:'blank'});"
            + "if(h.indexOf('kuaidi100')<0)return JSON.stringify({stage:'stale',url:u});"
            + "var bodyText=(document.body?document.body.innerText:'');"
            + "if(/安全验证|滑动验证|滑块验证|人机验证|点击完成验证/.test(bodyText))return JSON.stringify({stage:'captcha'});"
            + "var main=document.getElementById('main');"
            + "var vm=main&&main.__vue__?main.__vue__:null;"
            + "var courier='';"
            + "if(vm&&vm.cominfo&&(vm.cominfo.name||vm.cominfo.shortname))courier=String(vm.cominfo.name||vm.cominfo.shortname);"
            + "if(!courier){var ci=document.querySelector('.cominfo,.com-name,.company-name');if(ci)courier=(ci.textContent||'').replace(/\\s+/g,' ').trim();}"
            + "var checkShow=!!(vm&&vm.checkCode&&vm.checkCode.show);"
            + "if(!checkShow){var chkEl=document.querySelector('.check-code,.checkCode,.phone-check,[class*=\"check-code\"]');if(chkEl){var r=chkEl.getBoundingClientRect();if(r.width>40&&r.height>20)checkShow=true;}}"
            + "if(checkShow){"
            + " var p4=" + p4 + ";"
            + " if(p4&&p4.length===4){"
            + "  var didSubmit=false;"
            + "  if(vm&&vm.checkCode&&typeof vm.query==='function'){"
            + "   vm.checkCode.value=p4;vm.query();didSubmit=true;"
            + "  }"
            + "  if(!didSubmit){"
            + "   var inp=document.querySelector('.check-code input,.checkCode input,input[maxlength=\"4\"],input[placeholder*=\"后4位\"],input[placeholder*=\"后四位\"]');"
            + "   if(inp){"
            + "    var desc=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');"
            + "    if(desc&&desc.set)desc.set.call(inp,p4);else inp.value=p4;"
            + "    inp.dispatchEvent(new Event('input',{bubbles:true}));inp.dispatchEvent(new Event('change',{bubbles:true}));"
            + "    var btn=document.querySelector('.check-code button,.checkCode button,.check-code .btn,.check-code .submit');"
            + "    if(btn){btn.click();didSubmit=true;}"
            + "   }"
            + "  }"
            + "  if(didSubmit)return JSON.stringify({stage:'phone-submitted',courier:courier});"
            + " }"
            + " return JSON.stringify({stage:'needs-phone-tail',courier:courier});"
            + "}"
            + "var nodes=[];"
            + "var src=(vm&&Array.isArray(vm.alllists)&&vm.alllists.length)?vm.alllists:(vm&&Array.isArray(vm.lists)&&vm.lists.length?vm.lists:null);"
            + "if(src){"
            + " for(var i=0;i<src.length&&i<60;i++){"
            + "  var it=src[i];if(!it)continue;"
            + "  var txt=String(it.context||it.text||'').replace(/\\s+/g,' ').trim();"
            + "  var tm=String(it.ftime||it.time||'').replace(/\\s+/g,' ').trim();"
            + "  if(txt)nodes.push({time:tm,text:txt});"
            + " }"
            + "}"
            + "if(!nodes.length){"
            + " var lis=document.querySelectorAll('.result-list li');"
            + " for(var j=0;j<lis.length&&j<60;j++){"
            + "  var li=lis[j];if(li.querySelector('.dot.gift,.gift'))continue;"
            + "  var tEl=li.querySelector('.time'),cEl=li.querySelector('.text');"
            + "  var tm2=tEl?(tEl.textContent||'').replace(/\\s+/g,' ').trim():'';"
            + "  var tx2=cEl?(cEl.textContent||'').replace(/\\s+/g,' ').trim():(li.textContent||'').replace(/\\s+/g,' ').trim();"
            + "  if(tx2)nodes.push({time:tm2,text:tx2});"
            + " }"
            + "}"
            + "if(nodes.length){"
            + " return JSON.stringify({stage:'found',courier:courier,isFinish:!!(vm&&vm.isFinish),nodes:nodes});"
            + "}"
            + "var loading=!!(vm&&vm.loading);"
            + "if(!loading){"
            + " var errTitle=(vm&&vm.errors&&vm.errors.title)?String(vm.errors.title).trim():'';"
            + " var errMsg=(vm&&vm.errors&&vm.errors.message)?String(vm.errors.message).trim():'';"
            + " var failEl=document.querySelector('.result-fail');"
            + " var failText=failEl?(failEl.textContent||'').replace(/\\s+/g,' ').trim():'';"
            + " if(errTitle||failText){"
            + "  var combinedErr=(errTitle+(errMsg?' '+errMsg:'')).trim()||failText;"
            + "  return JSON.stringify({stage:'fail',courier:courier,message:combinedErr});"
            + " }"
            + "}"
            + "return JSON.stringify({stage:'loading',courier:courier});"
            + "}catch(e){return JSON.stringify({stage:'loading'});}})()";
    }

    private static String taobaoFillScript(String waybill, int gen) {
        String w = JSONObject.quote(waybill);
        String g = JSONObject.quote(String.valueOf(gen));
        return "(function(){try{"
            + "var h=(location.hostname||'').toLowerCase(),u=location.href||'';"
            + "if(!u||u==='about:blank')return JSON.stringify({stage:'blank',url:u});"
            + "var isTb=h.indexOf('taobao')>=0||h.indexOf('tmall')>=0||h.indexOf('cainiao')>=0||h.indexOf('alipay')>=0||h.indexOf('alibaba')>=0;"
            + "if(!isTb)return JSON.stringify({stage:'stale',url:u});"
            + "if(/\\/login|login\\.|passport|signin/.test(u.toLowerCase()))return JSON.stringify({stage:'login',url:u});"
            + "var i=document.getElementById('J-search')||document.querySelector('input[type=\"search\"],input[placeholder*=\"单号\"]');"
            + "var bodyText=(document.body?document.body.innerText:'').slice(0,12000);"
            + "if(!i)return JSON.stringify({stage:'missing',url:u,text:bodyText.slice(0,4000)});"
            + "var w=" + w + ",gen=" + g + ",root=document.documentElement;"
            + "if(root.getAttribute('data-hc-lg-gen')!==gen){root.setAttribute('data-hc-lg-gen',gen);root.setAttribute('data-hc-lg','');root.setAttribute('data-hc-lg-wait','0');}"
            + "var st=HTMLInputElement.prototype,desc=Object.getOwnPropertyDescriptor(st,'value'),setter=desc&&desc.set;"
            + "function setVal(val){if(setter)setter.call(i,val);else i.value=val;i.dispatchEvent(new Event('input',{bubbles:true}));i.dispatchEvent(new Event('change',{bubbles:true}));}"
            + "var s=root.getAttribute('data-hc-lg')||'';"
            + "if(!s){i.focus();setVal(w);root.setAttribute('data-hc-lg','filled');"
            + " setTimeout(function(){try{if(root.getAttribute('data-hc-lg-gen')!==gen||root.getAttribute('data-hc-lg')==='submitted')return;"
            + "  var b0=document.querySelector('[class*=\"loading--\"]');"
            + "  if(b0&&(b0.textContent||'').indexOf('搜索并添加')>=0){b0.click();root.setAttribute('data-hc-lg','submitted');}"
            + " }catch(ig){}},70);"
            + " return JSON.stringify({stage:'filled',url:u,text:bodyText});}"
            + "if(s==='submitted'){return JSON.stringify({stage:'submitted-auto',url:u,text:bodyText});}"
            + "if(s==='filled'){"
            + " var b=document.querySelector('[class*=\"loading--\"]');"
            + " if(b&&(b.textContent||'').indexOf('搜索并添加')>=0){try{b.click();}catch(ig){}"
            + "  root.setAttribute('data-hc-lg','submitted');return JSON.stringify({stage:'submitted-just-now',url:u,text:bodyText});}"
            + " var wt=parseInt(root.getAttribute('data-hc-lg-wait')||'0',10)+1;"
            + " root.setAttribute('data-hc-lg-wait',String(wt));"
            + " if(wt<2)return JSON.stringify({stage:'filled',url:u,text:bodyText});"
            + " i.focus();['keydown','keypress','keyup'].forEach(function(k){i.dispatchEvent(new KeyboardEvent(k,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));});"
            + " root.setAttribute('data-hc-lg','submitted');return JSON.stringify({stage:'submitted-just-now',url:u,text:bodyText});"
            + "}"
            + "return JSON.stringify({stage:'poll',url:u,text:bodyText});"
            + "}catch(e){return JSON.stringify({stage:'error',url:''});}})()";
    }

    private static String taobaoPollScript() {
        return "(function(){try{"
            + "var h=(location.hostname||'').toLowerCase(),u=location.href||'';"
            + "var isTb=h.indexOf('taobao')>=0||h.indexOf('tmall')>=0||h.indexOf('cainiao')>=0||h.indexOf('alipay')>=0||h.indexOf('alibaba')>=0;"
            + "if(!isTb)return JSON.stringify({stage:'stale',url:u,extra:'',text:''});"
            + "var extras=[];"
            + "var codes=document.querySelectorAll('[class*=\"loading-title-text--\"],[class*=\"pickup-code\"],.package-code-value');"
            + "for(var k=0;k<codes.length&&k<8;k++){var t=(codes[k].textContent||'').replace(/\\s+/g,' ').trim();if(t&&t.length<=24)extras.push('取件码 '+t);}"
            + "var sts=document.querySelectorAll('[class*=\"package-desc--\"],.station-name');"
            + "for(var s=0;s<sts.length&&s<4;s++){var st=(sts[s].textContent||'').replace(/\\s+/g,' ').trim();if(st&&st.length>=2&&st.length<=70&&st.indexOf('未添加包裹')<0)extras.push('驿站：'+st);}"
            + "var infos=document.querySelectorAll('[class*=\"package-info--\"]');"
            + "for(var m=0;m<infos.length&&m<4;m++){var inf=(infos[m].textContent||'').replace(/\\s+/g,' ').trim();if(inf)extras.push(inf);}"
            + "var tracks=[];"
            + "var items=document.querySelectorAll('[class*=\"track-item\"],[class*=\"logistics-item\"],[class*=\"trace-item\"],[class*=\"step-item\"]');"
            + "for(var r=0;r<items.length&&r<30;r++){"
            + " var raw=(items[r].innerText||items[r].textContent||'').replace(/\\s+/g,' ').trim();"
            + " if(raw.length>=4){var tmMatch=raw.match(/\\d{2,4}[-/]\\d{1,2}[-/]\\d{1,2}(?:\\s+\\d{1,2}:\\d{2}(?::\\d{2})?)?|\\d{1,2}-\\d{1,2}\\s+\\d{1,2}:\\d{2}/);"
            + "  var tm=tmMatch?tmMatch[0]:'';"
            + "  var desc=tm?raw.replace(tm,'').trim():raw;"
            + "  if(desc)tracks.push({time:tm,text:desc});"
            + " }"
            + "}"
            + "return JSON.stringify({stage:'poll',url:u,extra:extras.join('\\n'),text:(document.body?document.body.innerText:'').slice(0,16000),tracks:tracks});"
            + "}catch(e){return JSON.stringify({stage:'error',url:'',extra:'',text:''});}})()";
    }

    void destroy() {
        destroyed = true;
        active = false;
        currentTask = null;
        queue.clear();
        activeHttpTokens.clear();
        httpPool.shutdownNow();
        racePool.shutdownNow();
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
