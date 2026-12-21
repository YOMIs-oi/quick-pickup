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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Dual-channel background courier logistics query manager.
 * Channel 1 queries the public mobile tracking page (m.kuaidi100.com) inside an
 * occluded full-viewport WebView. If Channel 1 returns no timeline or encounters
 * a challenge/error, Channel 2 automatically falls back to the authorized
 * Taobao/Cainiao query page (school-search-ssr).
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
        final boolean allowTaobaoFallback;
        int channel; // 0 = kuaidi100, 1 = taobao fallback
        String primaryError = "";

        Task(String waybill, String phone4, boolean allowTaobaoFallback) {
            this.waybill = waybill;
            this.phone4 = phone4 == null ? "" : phone4.replaceAll("\\D", "");
            this.allowTaobaoFallback = allowTaobaoFallback;
            this.channel = 0;
        }
    }

    private static final int CHANNEL_KUAIDI100 = 0;
    private static final int CHANNEL_TAOBAO = 1;
    private static final long KUAIDI100_TIMEOUT_MS = 18000L;
    private static final long TAOBAO_TIMEOUT_MS = 16000L;
    private static final long PAGE_START_FALLBACK_MS = 4500L;

    private final Handler handler = new Handler(Looper.getMainLooper());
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
                // Block navigation to ad/download pages on public query channel
                if (active && currentTask != null && currentTask.channel == CHANNEL_KUAIDI100) {
                    String host = extractHost(request.getUrl().toString());
                    if (!host.isEmpty() && !host.contains("kuaidi100")) {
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
            @Override public void onPageFinished(WebView view, String url) {
                if (active && currentTask != null && urlMatchesChannel(url, currentTask.channel)) {
                    pageStarted = true;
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
        return active || !queue.isEmpty();
    }

    int pendingCount() {
        return (active ? 1 : 0) + queue.size();
    }

    boolean isQuerying(String waybill) {
        String normalized = normalizeWaybill(waybill);
        if (normalized.isEmpty()) return false;
        if (currentTask != null && currentTask.waybill.equalsIgnoreCase(normalized)) return true;
        for (Task t : queue) {
            if (t.waybill.equalsIgnoreCase(normalized)) return true;
        }
        return false;
    }

    void enqueue(String waybill, String phone4, boolean allowTaobaoFallback) {
        if (destroyed) return;
        String normalized = normalizeWaybill(waybill);
        if (normalized.isEmpty()) return;
        if (currentTask != null && currentTask.waybill.equalsIgnoreCase(normalized)) return;
        for (Task existing : queue) {
            if (existing.waybill.equalsIgnoreCase(normalized)) return;
        }
        Task task = new Task(normalized, phone4, allowTaobaoFallback);
        queue.addLast(task);
        if (listener != null && active) {
            listener.onProgress(normalized, "排队等待刷新物流…");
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
            if (listener != null) listener.onProgress(task.waybill, "正在后台查询物流轨迹…");
            url = "https://m.kuaidi100.com/app/query/?nu=" + Uri.encode(task.waybill);
        } else {
            if (listener != null) listener.onProgress(task.waybill, "切换至官方查件通道补充查询…");
            url = UrlPolicy.TAOBAO_ADD_PACKAGE_ENTRY;
        }

        web.setVisibility(View.VISIBLE);
        if (!paused) web.onResume();
        web.stopLoading();
        web.loadUrl(url);
        if (!paused) handler.postDelayed(tick, 900L);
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
            handler.postDelayed(tick, 500L);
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
            handler.postDelayed(tick, 450L);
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
                    handler.postDelayed(tick, 500L);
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
                    handler.postDelayed(tick, 1200L);
                    return;
                }
                if ("needs-phone-tail".equals(stage)) {
                    if (phoneSubmitted && SystemClock.elapsedRealtime() - phoneSubmittedAt < 2200L) {
                        handler.postDelayed(tick, 600L);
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
                handler.postDelayed(tick, 650L);
            } catch (Exception ignored) {
                handler.postDelayed(tick, 650L);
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
                    handler.postDelayed(tick, 500L);
                    return;
                }
                String combined = extra.isEmpty() ? text : (extra + "\n" + text);
                long elapsed = taobaoSubmitted ? (SystemClock.elapsedRealtime() - taobaoSubmittedAt) : 0L;
                boolean inputActive = "filled".equals(stage) || "submitted-just-now".equals(stage);
                WaybillResultParser.Problem problem = WaybillResultParser.detectProblem(combined, url, taobaoSubmitted, elapsed);

                if ("login".equals(stage) || (!inputActive && problem == WaybillResultParser.Problem.LOGIN_REQUIRED)
                        || problem == WaybillResultParser.Problem.CAPTCHA_REQUIRED) {
                    failChannel("");
                    return;
                }
                if (!taobaoSubmitted) {
                    if ("filled".equals(stage)) {
                        handler.postDelayed(tick, 500L);
                        return;
                    }
                    if ("submitted-just-now".equals(stage)) {
                        taobaoSubmitted = true;
                        taobaoSubmittedAt = SystemClock.elapsedRealtime();
                        handler.postDelayed(tick, 950L);
                        return;
                    }
                    handler.postDelayed(tick, 650L);
                    return;
                }

                // 1. Arrived at station with pickup code!
                WaybillResultParser.Parsed arrived = WaybillResultParser.parse(combined, task.waybill, elapsed >= 750L);
                if (arrived != null) {
                    String station = arrived.station == null ? "" : arrived.station;
                    String summary = (station.isEmpty() ? "包裹已到站" : ("包裹已到达【" + station + "】"))
                        + "，取件码 " + arrived.code;
                    List<LogisticsParser.Node> nodes = Collections.singletonList(
                        new LogisticsParser.Node("刚刚", summary));
                    LogisticsParser.Parsed parsed = LogisticsParser.parse(
                        task.waybill, arrived.courier, nodes, false);
                    // Ensure pickupCode and station from official page are preserved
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

                // 2. Check structured timeline rows returned by school-search-ssr
                JSONArray trackArr = data.optJSONArray("tracks");
                if (trackArr != null && trackArr.length() > 0 && elapsed >= 900L) {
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

                // 3. Definitive official states without timeline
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
                handler.postDelayed(tick, 650L);
            } catch (Exception ignored) {
                handler.postDelayed(tick, 650L);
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
            + "if(root.getAttribute('data-hc-lg-gen')!==gen){root.setAttribute('data-hc-lg-gen',gen);root.setAttribute('data-hc-lg','');}"
            + "var st=HTMLInputElement.prototype,desc=Object.getOwnPropertyDescriptor(st,'value'),setter=desc&&desc.set;"
            + "function setVal(val){if(setter)setter.call(i,val);else i.value=val;i.dispatchEvent(new Event('input',{bubbles:true}));i.dispatchEvent(new Event('change',{bubbles:true}));}"
            + "var s=root.getAttribute('data-hc-lg')||'';"
            + "if(!s){i.focus();setVal(w);root.setAttribute('data-hc-lg','filled');return JSON.stringify({stage:'filled',url:u,text:bodyText});}"
            + "if(s==='filled'){"
            + " var b=document.querySelector('[class*=\"loading--\"]');"
            + " if(b&&(b.textContent||'').indexOf('搜索并添加')>=0){try{b.click();}catch(ig){}}"
            + " else{i.focus();['keydown','keypress','keyup'].forEach(function(k){i.dispatchEvent(new KeyboardEvent(k,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));});}"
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
