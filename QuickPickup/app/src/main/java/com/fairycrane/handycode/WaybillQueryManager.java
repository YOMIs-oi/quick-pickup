package com.fairycrane.handycode;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import java.util.Locale;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Queries one waybill on the already-authorized official mobile page in an
 * invisible WebView. It only reads the result the official page renders; it
 * never writes to a platform account. A result is shown as a local, manually
 * queried item and is deliberately not mixed into any official pending list.
 */
final class WaybillQueryManager {
    interface Callback { void onFinished(Result result); }

    static final class Result {
        final boolean success;
        final String code, station, detail, message;

        private Result(boolean success, String code, String station, String detail, String message) {
            this.success = success;
            this.code = code == null ? "" : code;
            this.station = station == null ? "" : station;
            this.detail = detail == null ? "" : detail;
            this.message = message == null ? "" : message;
        }

        static Result found(String code, String station, String detail) {
            return new Result(true, code, station, detail, "");
        }

        static Result failed(String message) {
            return new Result(false, "", "", "", message);
        }
    }

    private static final long QUERY_TIMEOUT_MS = 30000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WebView web;
    private final Runnable tick = this::runTick;
    private Callback callback;
    private String platform = "", waybill = "";
    private int generation;
    private boolean active, submitted;
    private long deadline, submittedAt;

    WaybillQueryManager(Context context, LinearLayout host, Callback callback) {
        this.callback = callback;
        web = new WebView(context);
        web.setBackgroundColor(Color.TRANSPARENT);
        web.setAlpha(0.01f);
        web.setFocusable(false);
        web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return scheme == null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"));
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) finish(Result.failed("官方查询页暂时无法打开，请检查网络后重试。"));
            }
            @Override public void onReceivedSslError(WebView view, SslErrorHandler handler, android.net.http.SslError error) {
                handler.cancel();
                finish(Result.failed("官方查询页安全连接失败，请稍后重试。"));
            }
            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                finish(Result.failed("官方查询页组件已停止，请重试。"));
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) { request.deny(); }
        });
        host.addView(web, new LinearLayout.LayoutParams(1, 1));
    }

    boolean isBusy() { return active; }

    void query(String platform, String waybill, Callback callback) {
        if (active) {
            callback.onFinished(Result.failed("上一个单号还在查询，请稍候。"));
            return;
        }
        this.platform = platform;
        this.waybill = normalizeWaybill(waybill);
        this.callback = callback;
        generation++;
        active = true;
        submitted = false;
        submittedAt = 0L;
        deadline = SystemClock.elapsedRealtime() + QUERY_TIMEOUT_MS;
        handler.removeCallbacks(tick);
        String url = "pdd".equals(platform)
            ? "https://m.pinduoduo.net/mdkd/add-package"
            : UrlPolicy.TAOBAO_ADD_PACKAGE_ENTRY;
        web.stopLoading();
        web.loadUrl(url);
        handler.postDelayed(tick, 900L);
    }

    private static String normalizeWaybill(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private void runTick() {
        if (!active) return;
        long now = SystemClock.elapsedRealtime();
        if (now > deadline) {
            finish(Result.failed("没有查到取件码。可能单号还没到站、需要官方验证，或官方页面暂时没有返回。请稍后重试或到“完整页面”查询。"));
            return;
        }
        final int token = generation;
        String js = submitted ? pollScript() : fillScript(waybill);
        web.evaluateJavascript(js, raw -> {
            if (!active || token != generation || raw == null) return;
            String json = raw;
            try {
                Object value = new JSONTokener(raw).nextValue();
                if (value instanceof String) json = (String) value;
                JSONObject data = new JSONObject(json);
                String stage = data.optString("stage");
                String text = data.optString("text", "");
                if ("login".equals(stage)) {
                    finish(Result.failed("查询需要登录。请先点右上角“完整页面”，在淘宝或拼多多官方页面登录后再试。"));
                    return;
                }
                if (!submitted && text.contains("您需要登录才能继续访问")) {
                    finish(Result.failed("查询需要登录。请先点右上角“完整页面”，在淘宝或拼多多官方页面登录后再试。"));
                    return;
                }
                if (!submitted) {
                    if ("filled".equals(stage)) {
                        handler.postDelayed(tick, 520L);
                        return;
                    }
                    if ("submitted-just-now".equals(stage)) {
                        submitted = true;
                        submittedAt = SystemClock.elapsedRealtime();
                        handler.postDelayed(tick, 900L);
                        return;
                    }
                    handler.postDelayed(tick, 700L);
                    return;
                }
                WaybillResultParser.Parsed parsed = WaybillResultParser.parse(
                    text, waybill, SystemClock.elapsedRealtime() - submittedAt >= 900L);
                if (parsed != null) {
                    finish(Result.found(parsed.code, parsed.station, parsed.detail));
                    return;
                }
                handler.postDelayed(tick, 700L);
            } catch (Exception ignored) {
                handler.postDelayed(tick, 700L);
            }
        });
    }

    private void finish(Result result) {
        if (!active) return;
        active = false;
        generation++;
        handler.removeCallbacks(tick);
        Callback target = callback;
        callback = null;
        if (target != null) target.onFinished(result);
    }

    private String fillScript(String waybill) {
        String w = JSONObject.quote(waybill);
        return "(function(){try{"
            + "var h=(location.hostname||'').toLowerCase(),u=location.href;"
            + "if(/\\/login|login\\.|passport|signin/.test(u.toLowerCase()))return JSON.stringify({stage:'login',url:u});"
            + "var pdd=h.indexOf('pinduoduo')>=0||h.indexOf('yangkeduo')>=0;"
            + "var tb=h.indexOf('taobao')>=0||h.indexOf('tmall')>=0;"
            + "var i=tb?document.getElementById('J-search'):document.getElementById('id111s');"
            + "var b=tb?null:document.querySelector('.submit-btn');"
            + "if(!i||(!tb&&!b))return JSON.stringify({stage:'missing',url:u,text:(document.body?document.body.innerText:'').slice(0,4000)});"
            + "var w=" + w + ",st=i.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;"
            + "var setter=Object.getOwnPropertyDescriptor(st,'value').set,root=document.documentElement;"
            + "var s=root.getAttribute('data-hc-wq')||'';"
            + "if(!s){setter.call(i,w);i.dispatchEvent(new Event('input',{bubbles:true}));i.dispatchEvent(new Event('change',{bubbles:true}));root.setAttribute('data-hc-wq','filled');return JSON.stringify({stage:'filled',url:u,text:(document.body?document.body.innerText:'').slice(0,20000)});}"
            + "if(s==='filled'){if((i.value||'').trim()!==w){setter.call(i,w);i.dispatchEvent(new Event('input',{bubbles:true}));return JSON.stringify({stage:'filled',url:u});}"
            + "if(tb){i.focus();['keydown','keypress','keyup'].forEach(function(k){i.dispatchEvent(new KeyboardEvent(k,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));});}else if(b){b.click();}"
            + "root.setAttribute('data-hc-wq','submitted');return JSON.stringify({stage:'submitted-just-now',url:u,text:(document.body?document.body.innerText:'').slice(0,20000)});}"
            + "return JSON.stringify({stage:'poll',url:u,text:(document.body?document.body.innerText:'').slice(0,20000)});"
            + "}catch(e){return JSON.stringify({stage:'error',message:String(e||'')});}})()";
    }

    private String pollScript() {
        return "(function(){try{return JSON.stringify({url:location.href,text:(document.body?document.body.innerText:'').slice(0,20000)});}catch(e){return JSON.stringify({text:''});}})()";
    }

    void destroy() {
        active = false;
        generation++;
        handler.removeCallbacks(tick);
        callback = null;
        if (web.getParent() != null) ((android.view.ViewGroup) web.getParent()).removeView(web);
        web.stopLoading();
        web.setWebChromeClient(null);
        web.setWebViewClient(new WebViewClient());
        web.destroy();
    }
}
