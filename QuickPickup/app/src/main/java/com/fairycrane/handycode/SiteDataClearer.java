package com.fairycrane.handycode;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import androidx.webkit.WebStorageCompat;
import androidx.webkit.WebViewFeature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Site-scoped logout clearer. Uses AndroidX WebStorageCompat DELETE_BROWSING_DATA
 * when supported by WebView, and falls back to per-site CookieManager expiration
 * + WebStorage origin deletion on older/vendor WebView builds so logout works
 * without requiring a system WebView update and without affecting other platforms.
 */
public final class SiteDataClearer {
    public interface Observer {
        void onStarted(int page);
        void onFinished(int page, boolean success);
    }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Observer> OBSERVERS = new ArrayList<>();
    private static int busyPage = -1;
    private SiteDataClearer() {}

    public static boolean hasNativeSiteDeletion() {
        try { return WebViewFeature.isFeatureSupported("DELETE_BROWSING_DATA"); }
        catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    public static boolean isSupported() {
        return true;
    }

    public static boolean isBusy() { return busyPage != -1; }
    public static void observe(Observer observer) {
        OBSERVERS.add(observer);
        if (isBusy()) observer.onStarted(busyPage);
    }
    public static void removeObserver(Observer observer) { OBSERVERS.remove(observer); }
    public static void start(int page) {
        if (isBusy()) return;
        final String[] sites = LogoutSites.forPage(page);
        busyPage = page;
        for (Observer observer : new ArrayList<>(OBSERVERS)) observer.onStarted(page);
        clearSites(sites, () -> finish(page, true), error -> finish(page, false));
    }
    private static void finish(int page, boolean success) {
        busyPage = -1;
        for (Observer observer : new ArrayList<>(OBSERVERS)) observer.onFinished(page, success);
    }

    /** Also exercised against reserved .invalid fixture sites by device tests. */
    public static void clearSites(String[] sites, Runnable success, Consumer<Throwable> failure) {
        if (hasNativeSiteDeletion()) {
            SiteClearQueue.run(sites, (site, complete) -> WebStorageCompat.deleteBrowsingDataForSite(
                WebStorage.getInstance(), site, command -> MAIN.post(command), complete), success, failure);
            return;
        }
        clearSitesCompat(sites, success, failure);
    }

    private static void clearSitesCompat(String[] sites, Runnable success, Consumer<Throwable> failure) {
        final String[] copy = sites == null ? new String[0] : sites.clone();
        final AtomicBoolean done = new AtomicBoolean(false);
        final Runnable completeOnce = () -> {
            if (done.compareAndSet(false, true)) {
                MAIN.post(success);
            }
        };
        try {
            CookieManager cookies = CookieManager.getInstance();
            for (String site : copy) {
                for (String host : candidateHostsForSite(site)) {
                    expireCookiesForHost(cookies, host, site);
                }
            }
            cookies.flush();

            // Also clear matching WebStorage origins and any cookies on discovered subdomains.
            MAIN.postDelayed(completeOnce, 2000L);
            WebStorage storage = WebStorage.getInstance();
            storage.getOrigins(origins -> {
                try {
                    if (origins != null) {
                        for (Object key : origins.keySet()) {
                            if (!(key instanceof String)) continue;
                            String origin = (String) key;
                            String matchedSite = matchingSite(origin, copy);
                            if (matchedSite != null) {
                                String host = extractHost(origin);
                                if (!host.isEmpty()) expireCookiesForHost(cookies, host, matchedSite);
                                storage.deleteOrigin(origin);
                            }
                        }
                        cookies.flush();
                    }
                } catch (RuntimeException ignored) {}
                completeOnce.run();
            });
        } catch (RuntimeException error) {
            if (done.compareAndSet(false, true)) {
                MAIN.post(() -> failure.accept(error));
            }
        }
    }

    private static List<String> candidateHostsForSite(String site) {
        String s = site == null ? "" : site.trim().toLowerCase(Locale.ROOT);
        Set<String> hosts = new LinkedHashSet<>();
        if (s.isEmpty()) return new ArrayList<>();
        hosts.add(s);
        hosts.add("www." + s);
        hosts.add("m." + s);
        hosts.add("login." + s);
        hosts.add("login.m." + s);
        hosts.add("passport." + s);
        if ("taobao.com".equals(s)) {
            hosts.addAll(Arrays.asList(
                "pages-fast.m.taobao.com", "pages.m.taobao.com", "h5api.m.taobao.com",
                "acs.m.taobao.com", "h5.m.taobao.com", "main.m.taobao.com", "my.m.taobao.com",
                "market.m.taobao.com", "havana.taobao.com", "aq.taobao.com", "sec.taobao.com"));
        } else if ("cainiao.com".equals(s)) {
            hosts.addAll(Arrays.asList("page.cainiao.com", "guoguo.cainiao.com", "h5.cainiao.com"));
        } else if ("tmall.com".equals(s)) {
            hosts.addAll(Arrays.asList("login.tmall.com", "pages.tmall.com", "h5api.m.tmall.com"));
        } else if ("alibaba.com".equals(s)) {
            hosts.addAll(Arrays.asList("login.alibaba.com", "passport.alibaba.com"));
        } else if ("alipay.com".equals(s)) {
            hosts.addAll(Arrays.asList("auth.alipay.com", "my.alipay.com"));
        } else if ("pinduoduo.net".equals(s)) {
            hosts.addAll(Arrays.asList("mobile.pinduoduo.net", "api.pinduoduo.net", "yangkeduo.com", "m.yangkeduo.com"));
        } else if ("jd.com".equals(s)) {
            hosts.addAll(Arrays.asList(
                "plogin.m.jd.com", "wq.jd.com", "wqs.jd.com", "api.m.jd.com",
                "home.m.jd.com", "bean.m.jd.com", "order.jd.com", "p.m.jd.com", "m.jdl.com"));
        }
        return new ArrayList<>(hosts);
    }

    private static void expireCookiesForHost(CookieManager cookies, String host, String rootDomain) {
        String url = "https://" + host + "/";
        String header = cookies.getCookie(url);
        if (header == null || header.trim().isEmpty()) return;
        String[] pairs = header.split(";");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            String name = (eq > 0 ? pair.substring(0, eq) : pair).trim();
            if (name.isEmpty()) continue;
            String base = name + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/";
            cookies.setCookie(url, base);
            cookies.setCookie(url, base + "; Secure");
            cookies.setCookie(url, base + "; Domain=" + host);
            cookies.setCookie(url, base + "; Domain=" + host + "; Secure");
            if (rootDomain != null && !rootDomain.isEmpty()) {
                cookies.setCookie(url, base + "; Domain=." + rootDomain);
                cookies.setCookie(url, base + "; Domain=." + rootDomain + "; Secure");
                cookies.setCookie(url, base + "; Domain=" + rootDomain);
                cookies.setCookie(url, base + "; Domain=" + rootDomain + "; Secure");
            }
        }
    }

    private static String extractHost(String origin) {
        try {
            String host = Uri.parse(origin).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static String matchingSite(String origin, String[] sites) {
        String host = extractHost(origin);
        if (host.isEmpty()) return null;
        for (String site : sites) {
            if (site == null || site.isEmpty()) continue;
            String lower = site.toLowerCase(Locale.ROOT);
            if (host.equals(lower) || host.endsWith("." + lower)) return lower;
        }
        return null;
    }
}
