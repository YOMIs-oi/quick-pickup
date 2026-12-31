package com.fairycrane.handycode;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Adaptive multi-size home screen widget supporting 4x2, 2x2, 2x1 (horizontal bar),
 * and 1x2 (vertical pill) layouts with automatic resize adaptation and one-tap refresh.
 */
public class PickupWidgetProvider extends AppWidgetProvider {
    static final String ACTION_WIDGET_REFRESH = "com.fairycrane.handycode.ACTION_WIDGET_REFRESH";
    static final int MODE_4X2 = 0;
    static final int MODE_2X2 = 1;
    static final int MODE_2X1 = 2;
    static final int MODE_1X2 = 3;

    private static final String PREF_UI = "ui_state";
    private static final String KEY_WIDGET_CACHE = "widget_parcels_cache";
    private static final AtomicBoolean REFRESHING = new AtomicBoolean(false);
    private static final int[] ROW_IDS = {R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3};
    private static final int[] CODE_IDS = {R.id.widget_code_1, R.id.widget_code_2, R.id.widget_code_3};
    private static final int[] STATION_IDS = {R.id.widget_station_1, R.id.widget_station_2, R.id.widget_station_3};

    private static final Class<?>[] ALL_PROVIDERS = {
        PickupWidgetProvider.class,
        PickupWidget2x2Provider.class,
        PickupWidget2x1Provider.class,
        PickupWidget1x2Provider.class
    };

    private static final int[] ALL_DEFAULT_MODES = {
        MODE_4X2,
        MODE_2X2,
        MODE_2X1,
        MODE_1X2
    };

    protected int defaultSizeMode() {
        return MODE_4X2;
    }

    @Override public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (appWidgetIds == null || appWidgetIds.length == 0) return;
        for (int appWidgetId : appWidgetIds) {
            Bundle opts = appWidgetManager.getAppWidgetOptions(appWidgetId);
            int mode = resolveSizeMode(context, opts, defaultSizeMode());
            appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, mode, false));
        }
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager appWidgetManager,
            int appWidgetId, Bundle newOptions) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions);
        int mode = resolveSizeMode(context, newOptions, defaultSizeMode());
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, mode, false));
    }

    @Override public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (context == null || intent == null) return;
        if (ACTION_WIDGET_REFRESH.equals(intent.getAction())) {
            handleOneTapRefresh(context);
        }
    }

    static int resolveSizeMode(Context context, Bundle options, int fallbackMode) {
        if (options == null) return fallbackMode;
        int minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
        int maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0);
        int minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
        int maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
        boolean landscape = context != null
            && context.getResources() != null
            && context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int activeW = landscape ? (maxW > 0 ? maxW : minW) : (minW > 0 ? minW : maxW);
        int activeH = landscape ? (minH > 0 ? minH : maxH) : (maxH > 0 ? maxH : minH);
        return resolveSizeModeDp(activeW, activeH, fallbackMode);
    }

    static int resolveSizeModeDp(int widthDp, int heightDp, int fallbackMode) {
        if (widthDp <= 0 || heightDp <= 0) return fallbackMode;
        if (heightDp < 115) return MODE_2X1;
        if (widthDp < 115) return MODE_1X2;
        if (widthDp < 235) return MODE_2X2;
        return MODE_4X2;
    }

    private void handleOneTapRefresh(Context context) {
        if (!REFRESHING.compareAndSet(false, true)) return;
        final Context appCtx = context.getApplicationContext();
        pushWidgetViews(appCtx, true);
        final PendingResult pending = goAsync();
        Thread worker = new Thread(() -> {
            try {
                ParcelRepository repo = new ParcelRepository(appCtx);
                repo.loadAll();
                int checked = 0;
                boolean transitChanged = false;
                boolean manualChanged = false;
                long now = System.currentTimeMillis();
                for (int i = repo.transitParcels.size() - 1; i >= 0 && checked < 4; i--) {
                    ParcelModels.TransitParcel tp = repo.transitParcels.get(i);
                    if (tp.safeState() == LogisticsParser.State.PICKED_UP) continue;
                    if (tp.needsPhoneTail && tp.phone4.length() != 4) continue;
                    checked++;
                    LogisticsQueryManager.Result res = LogisticsQueryManager.fastHttpProbe(
                        tp.waybill, tp.phone4, tp.comCode);
                    if (res == null || !res.success || res.nodes.isEmpty()) continue;
                    tp.updatedAt = now;
                    if (!res.courier.isEmpty()) tp.courier = res.courier;
                    tp.state = res.state;
                    tp.nodes.clear();
                    tp.nodes.addAll(res.nodes);
                    transitChanged = true;
                    if (res.state == LogisticsParser.State.ARRIVED && !res.pickupCode.isEmpty()) {
                        repo.transitParcels.remove(i);
                        ParcelModels.ManualQuery existing = repo.findManualQuery(tp.waybill);
                        if (existing != null) repo.manualQueries.remove(existing);
                        String station = res.station.isEmpty() ? "物流已到站" : res.station;
                        String detail = (tp.courier.isEmpty() ? "" : tp.courier + " · ") + "单号 " + tp.waybill;
                        ParcelModels.ManualQuery mq = new ParcelModels.ManualQuery("auto", tp.waybill,
                            res.pickupCode, station, detail, ParcelModels.ManualQuery.STATUS_FOUND, "");
                        mq.note = tp.note;
                        repo.manualQueries.add(0, mq);
                        manualChanged = true;
                    }
                }
                if (transitChanged) repo.saveTransitParcels();
                if (manualChanged) {
                    repo.saveManualQueries();
                    mergeManualIntoWidgetCache(appCtx, repo);
                } else {
                    touchWidgetTimestamp(appCtx, countActiveTransit(repo.transitParcels));
                }
            } catch (Exception ignored) {
            } finally {
                REFRESHING.set(false);
                pushWidgetViews(appCtx, false);
                if (pending != null) {
                    try { pending.finish(); } catch (Exception ignored) {}
                }
            }
        }, "widget-refresh");
        worker.setDaemon(true);
        worker.start();
    }

    private static int countActiveTransit(List<ParcelModels.TransitParcel> list) {
        if (list == null) return 0;
        int n = 0;
        for (ParcelModels.TransitParcel tp : list) {
            if (tp != null && tp.safeState() != LogisticsParser.State.PICKED_UP) n++;
        }
        return n;
    }

    static void notifyManualArrived(Context context, ParcelRepository repo) {
        if (context == null || repo == null) return;
        mergeManualIntoWidgetCache(context, repo);
        pushWidgetViews(context, false);
    }

    private static void mergeManualIntoWidgetCache(Context context, ParcelRepository repo) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE);
            String raw = prefs.getString(KEY_WIDGET_CACHE, "");
            JSONObject obj = raw.isEmpty() ? new JSONObject() : new JSONObject(raw);
            JSONArray existingItems = obj.optJSONArray("items");
            JSONArray mergedItems = new JSONArray();
            java.util.Set<String> seenCodes = new java.util.HashSet<>();

            int newlyAdded = 0;
            for (ParcelModels.ManualQuery mq : repo.manualQueries) {
                if (mq.code.isEmpty() || !ParcelModels.ManualQuery.STATUS_FOUND.equals(mq.status)) continue;
                if (!seenCodes.add(mq.code)) continue;
                if (mergedItems.length() < 3) {
                    JSONObject item = new JSONObject();
                    item.put("code", mq.code);
                    item.put("station", mq.station.isEmpty() ? "物流已到站" : mq.station);
                    mergedItems.put(item);
                }
                newlyAdded++;
            }
            if (existingItems != null) {
                for (int i = 0; i < existingItems.length() && mergedItems.length() < 3; i++) {
                    JSONObject it = existingItems.optJSONObject(i);
                    if (it == null) continue;
                    String code = it.optString("code", "");
                    if (!code.isEmpty() && !seenCodes.add(code)) continue;
                    mergedItems.put(it);
                }
            }
            int prevTotal = obj.optInt("total", 0);
            obj.put("total", Math.max(prevTotal, Math.max(mergedItems.length(), newlyAdded)));
            obj.put("items", mergedItems);
            obj.put("updatedAt", System.currentTimeMillis());
            obj.put("transitCount", countActiveTransit(repo.transitParcels));
            prefs.edit().putString(KEY_WIDGET_CACHE, obj.toString()).apply();
        } catch (Exception ignored) {}
    }

    private static void touchWidgetTimestamp(Context context, int transitCount) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE);
            String raw = prefs.getString(KEY_WIDGET_CACHE, "");
            JSONObject obj = raw.isEmpty() ? new JSONObject() : new JSONObject(raw);
            obj.put("updatedAt", System.currentTimeMillis());
            obj.put("transitCount", transitCount);
            prefs.edit().putString(KEY_WIDGET_CACHE, obj.toString()).apply();
        } catch (Exception ignored) {}
    }

    static void updateFromParcels(Context context, List<PickupEntry> parcels, int activeTransitCount) {
        if (context == null) return;
        try {
            JSONObject payload = new JSONObject();
            int total = parcels == null ? 0 : parcels.size();
            payload.put("total", total);
            payload.put("transitCount", Math.max(0, activeTransitCount));

            LinkedHashMap<String, Integer> stationCounts = new LinkedHashMap<>();
            JSONArray items = new JSONArray();
            if (parcels != null) {
                for (int i = 0; i < parcels.size(); i++) {
                    PickupEntry entry = parcels.get(i);
                    String station = entry.station.isEmpty() ? entry.sourceLabel() : entry.station;
                    String shortStation = shortenStation(station);
                    Integer prev = stationCounts.get(shortStation);
                    stationCounts.put(shortStation, prev == null ? 1 : prev + 1);
                    if (items.length() < 3) {
                        JSONObject item = new JSONObject();
                        item.put("code", entry.code.isEmpty() ? "待查看" : entry.code);
                        item.put("station", station);
                        items.put(item);
                    }
                }
            }
            StringBuilder summary = new StringBuilder();
            int shownStations = 0;
            for (Map.Entry<String, Integer> e : stationCounts.entrySet()) {
                if (shownStations >= 2) break;
                if (summary.length() > 0) summary.append(" · ");
                summary.append(e.getKey()).append(" ").append(e.getValue()).append("件");
                shownStations++;
            }
            if (stationCounts.size() > 2) summary.append(" 等");

            payload.put("stationSummary", summary.toString());
            payload.put("items", items);
            String compareKey = payload.toString();

            SharedPreferences prefs = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE);
            String previous = prefs.getString(KEY_WIDGET_CACHE, "");
            if (!previous.isEmpty()) {
                try {
                    JSONObject prevObj = new JSONObject(previous);
                    prevObj.remove("updatedAt");
                    if (compareKey.equals(prevObj.toString())) return;
                } catch (Exception ignored) {}
            }
            payload.put("updatedAt", System.currentTimeMillis());
            prefs.edit().putString(KEY_WIDGET_CACHE, payload.toString()).apply();
            pushWidgetViews(context, false);
        } catch (Exception ignored) {}
    }

    private static void pushWidgetViews(Context context, boolean refreshing) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            if (manager == null) return;
            for (int i = 0; i < ALL_PROVIDERS.length; i++) {
                ComponentName component = new ComponentName(context, ALL_PROVIDERS[i]);
                int[] ids = manager.getAppWidgetIds(component);
                if (ids == null || ids.length == 0) continue;
                int fallbackMode = ALL_DEFAULT_MODES[i];
                for (int id : ids) {
                    Bundle opts = manager.getAppWidgetOptions(id);
                    int mode = resolveSizeMode(context, opts, fallbackMode);
                    manager.updateAppWidget(id, buildRemoteViews(context, mode, refreshing));
                }
            }
        } catch (Exception ignored) {}
    }

    private static String shortenStation(String station) {
        if (station == null) return "驿站";
        String s = station.trim();
        if (s.length() <= 10) return s;
        return s.substring(0, 9) + "…";
    }

    private static String formatClock(long tsMs) {
        if (tsMs <= 0L) return "";
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(tsMs);
        return String.format(Locale.ROOT, "%02d:%02d",
            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    private static final class WidgetData {
        int total;
        int transitCount;
        long updatedAt;
        String stationSummary = "";
        JSONArray items;
    }

    private static WidgetData loadWidgetData(Context context) {
        WidgetData data = new WidgetData();
        try {
            String raw = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE)
                .getString(KEY_WIDGET_CACHE, "");
            if (!raw.isEmpty()) {
                JSONObject obj = new JSONObject(raw);
                data.total = obj.optInt("total", 0);
                data.transitCount = obj.optInt("transitCount", 0);
                data.updatedAt = obj.optLong("updatedAt", 0L);
                data.stationSummary = obj.optString("stationSummary", "");
                data.items = obj.optJSONArray("items");
            }
        } catch (Exception ignored) {}
        return data;
    }

    private static void bindCommonClicks(Context context, RemoteViews views) {
        Intent launch = new Intent(context, MainActivity.class);
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
            context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_root, openPi);

        Intent refreshIntent = new Intent(context, PickupWidgetProvider.class);
        refreshIntent.setAction(ACTION_WIDGET_REFRESH);
        PendingIntent refreshPi = PendingIntent.getBroadcast(
            context, 1, refreshIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_refresh, refreshPi);
    }

    private static RemoteViews buildRemoteViews(Context context, int mode, boolean refreshing) {
        WidgetData data = loadWidgetData(context);
        if (mode == MODE_2X1) return build2x1Views(context, data, refreshing);
        if (mode == MODE_1X2) return build1x2Views(context, data, refreshing);
        if (mode == MODE_2X2) return build2x2Views(context, data, refreshing);
        return build4x2Views(context, data, refreshing);
    }

    private static RemoteViews build2x1Views(Context context, WidgetData data, boolean refreshing) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pickup_2x1);
        bindCommonClicks(context, views);
        views.setTextViewText(R.id.widget_refresh, refreshing ? "…" : "↻");

        int shown = data.items == null ? 0 : data.items.length();
        if (shown > 0) {
            JSONObject first = data.items.optJSONObject(0);
            String code = first == null ? "待查看" : first.optString("code", "待查看");
            String station = first == null ? "" : first.optString("station", "");
            views.setTextViewText(R.id.widget_count, data.total + "件");
            views.setTextViewText(R.id.widget_station_1, station.isEmpty() ? "待取包裹" : station);
            views.setTextViewText(R.id.widget_code_1, code);
        } else {
            views.setTextViewText(R.id.widget_count, "0件");
            String clock = formatClock(data.updatedAt);
            views.setTextViewText(R.id.widget_station_1,
                data.transitCount > 0 ? ("在途 " + data.transitCount + " 件") : (clock.isEmpty() ? "点此同步" : (clock + " 更新")));
            views.setTextViewText(R.id.widget_code_1, "暂无待取");
        }
        return views;
    }

    private static RemoteViews build1x2Views(Context context, WidgetData data, boolean refreshing) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pickup_1x2);
        bindCommonClicks(context, views);
        views.setTextViewText(R.id.widget_refresh, refreshing ? "刷新中" : "↻ 刷新");

        int shown = data.items == null ? 0 : data.items.length();
        if (shown > 0) {
            JSONObject first = data.items.optJSONObject(0);
            String code = first == null ? "待查看" : first.optString("code", "待查看");
            String station = first == null ? "" : first.optString("station", "");
            views.setTextViewText(R.id.widget_count, "待取 " + data.total);
            views.setTextViewText(R.id.widget_code_1, code);
            views.setTextViewText(R.id.widget_station_1, station.isEmpty() ? "取件快码" : shortenStation(station));
        } else {
            views.setTextViewText(R.id.widget_count, "无待取");
            views.setTextViewText(R.id.widget_code_1, data.transitCount > 0 ? String.valueOf(data.transitCount) : "0");
            views.setTextViewText(R.id.widget_station_1, data.transitCount > 0 ? "在途件" : "点此同步");
        }
        return views;
    }

    private static RemoteViews build2x2Views(Context context, WidgetData data, boolean refreshing) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pickup_2x2);
        bindCommonClicks(context, views);
        views.setTextViewText(R.id.widget_refresh, refreshing ? "…" : "↻");
        views.setTextViewText(R.id.widget_count, "待取 " + data.total + " 件");

        int shown = data.items == null ? 0 : Math.min(2, data.items.length());
        views.setViewVisibility(R.id.widget_empty, shown == 0 ? View.VISIBLE : View.GONE);
        if (shown == 0) {
            views.setTextViewText(R.id.widget_empty,
                data.transitCount > 0 ? ("暂无待取包裹\n在途追踪 " + data.transitCount + " 件") : "暂无待取包裹\n点此打开同步");
        }
        for (int i = 0; i < 2; i++) {
            if (i < shown) {
                JSONObject item = data.items.optJSONObject(i);
                String code = item == null ? "" : item.optString("code", "");
                String station = item == null ? "" : item.optString("station", "");
                views.setViewVisibility(ROW_IDS[i], View.VISIBLE);
                views.setTextViewText(CODE_IDS[i], code);
                views.setTextViewText(STATION_IDS[i], station);
            } else {
                views.setViewVisibility(ROW_IDS[i], View.GONE);
            }
        }
        String clock = formatClock(data.updatedAt);
        String foot;
        if (data.total > 2) {
            foot = "+" + (data.total - 2) + " 件" + (clock.isEmpty() ? "" : (" · " + clock));
        } else if (!clock.isEmpty()) {
            foot = clock + " 更新";
        } else {
            foot = "点此查看";
        }
        views.setTextViewText(R.id.widget_stations, foot);
        return views;
    }

    private static RemoteViews build4x2Views(Context context, WidgetData data, boolean refreshing) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pickup);
        bindCommonClicks(context, views);
        views.setTextViewText(R.id.widget_refresh, refreshing ? "刷新中" : "刷新");
        views.setTextViewText(R.id.widget_count, "待取 " + data.total + " 件");

        String clock = formatClock(data.updatedAt);
        StringBuilder subLine = new StringBuilder();
        if (!data.stationSummary.isEmpty()) subLine.append(data.stationSummary);
        else if (data.transitCount > 0) subLine.append("在途追踪 ").append(data.transitCount).append(" 件");
        if (!clock.isEmpty()) {
            if (subLine.length() > 0) subLine.append(" · ");
            subLine.append(clock).append(" 更新");
        }
        if (subLine.length() > 0) {
            views.setViewVisibility(R.id.widget_stations, View.VISIBLE);
            views.setTextViewText(R.id.widget_stations, subLine.toString());
        } else {
            views.setViewVisibility(R.id.widget_stations, View.GONE);
        }

        int shown = data.items == null ? 0 : Math.min(3, data.items.length());
        views.setViewVisibility(R.id.widget_empty, shown == 0 ? View.VISIBLE : View.GONE);

        for (int i = 0; i < 3; i++) {
            if (i < shown) {
                JSONObject item = data.items.optJSONObject(i);
                String code = item == null ? "" : item.optString("code", "");
                String station = item == null ? "" : item.optString("station", "");
                views.setViewVisibility(ROW_IDS[i], View.VISIBLE);
                views.setTextViewText(CODE_IDS[i], code);
                views.setTextViewText(STATION_IDS[i], station);
            } else {
                views.setViewVisibility(ROW_IDS[i], View.GONE);
            }
        }

        if (data.total > 3) {
            views.setViewVisibility(R.id.widget_more, View.VISIBLE);
            views.setTextViewText(R.id.widget_more, "还有 " + (data.total - 3) + " 个待取包裹 · 点此查看 ›");
        } else {
            views.setViewVisibility(R.id.widget_more, View.GONE);
        }
        return views;
    }
}
