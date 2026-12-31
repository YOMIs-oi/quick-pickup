package com.fairycrane.handycode;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.RemoteViews;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Lightweight zero-permission home screen widget displaying pending pickup count,
 * station-group summary, top pickup codes, and a one-tap fast refresh trigger.
 */
public final class PickupWidgetProvider extends AppWidgetProvider {
    static final String ACTION_WIDGET_REFRESH = "com.fairycrane.handycode.ACTION_WIDGET_REFRESH";
    private static final String PREF_UI = "ui_state";
    private static final String KEY_WIDGET_CACHE = "widget_parcels_cache";
    private static final int[] ROW_IDS = {R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3};
    private static final int[] CODE_IDS = {R.id.widget_code_1, R.id.widget_code_2, R.id.widget_code_3};
    private static final int[] STATION_IDS = {R.id.widget_station_1, R.id.widget_station_2, R.id.widget_station_3};

    @Override public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (appWidgetIds == null || appWidgetIds.length == 0) return;
        RemoteViews views = buildRemoteViews(context, false);
        for (int appWidgetId : appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, views);
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (context == null || intent == null) return;
        if (ACTION_WIDGET_REFRESH.equals(intent.getAction())) {
            handleOneTapRefresh(context);
        }
    }

    private void handleOneTapRefresh(Context context) {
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
                    touchWidgetTimestamp(appCtx, repo.transitParcels.size());
                }
            } catch (Exception ignored) {
            } finally {
                pushWidgetViews(appCtx, false);
                if (pending != null) {
                    try { pending.finish(); } catch (Exception ignored) {}
                }
            }
        }, "widget-refresh");
        worker.setDaemon(true);
        worker.start();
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
            obj.put("transitCount", repo.transitParcels.size());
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

    static void updateFromParcels(Context context, List<PickupEntry> parcels) {
        if (context == null) return;
        try {
            JSONObject payload = new JSONObject();
            int total = parcels == null ? 0 : parcels.size();
            payload.put("total", total);

            // Build concise station grouping summary (e.g. "菜鸟驿站 2件 · 丰巢 1件")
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
                    prevObj.remove("transitCount");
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
            ComponentName component = new ComponentName(context, PickupWidgetProvider.class);
            int[] ids = manager.getAppWidgetIds(component);
            if (ids != null && ids.length > 0) {
                RemoteViews views = buildRemoteViews(context, refreshing);
                manager.updateAppWidget(ids, views);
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

    private static RemoteViews buildRemoteViews(Context context, boolean refreshing) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pickup);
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
        views.setTextViewText(R.id.widget_refresh, refreshing ? "刷新中" : "刷新");

        int total = 0;
        int transitCount = 0;
        long updatedAt = 0L;
        String stationSummary = "";
        JSONArray items = null;
        try {
            String raw = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE)
                .getString(KEY_WIDGET_CACHE, "");
            if (!raw.isEmpty()) {
                JSONObject obj = new JSONObject(raw);
                total = obj.optInt("total", 0);
                transitCount = obj.optInt("transitCount", 0);
                updatedAt = obj.optLong("updatedAt", 0L);
                stationSummary = obj.optString("stationSummary", "");
                items = obj.optJSONArray("items");
            }
        } catch (Exception ignored) {}

        views.setTextViewText(R.id.widget_count, "待取 " + total + " 件");
        String clock = formatClock(updatedAt);
        StringBuilder subLine = new StringBuilder();
        if (!stationSummary.isEmpty()) subLine.append(stationSummary);
        else if (transitCount > 0) subLine.append("在途追踪 ").append(transitCount).append(" 件");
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

        int shown = items == null ? 0 : Math.min(3, items.length());
        views.setViewVisibility(R.id.widget_empty, shown == 0 ? View.VISIBLE : View.GONE);

        for (int i = 0; i < 3; i++) {
            if (i < shown) {
                JSONObject item = items.optJSONObject(i);
                String code = item == null ? "" : item.optString("code", "");
                String station = item == null ? "" : item.optString("station", "");
                views.setViewVisibility(ROW_IDS[i], View.VISIBLE);
                views.setTextViewText(CODE_IDS[i], code);
                views.setTextViewText(STATION_IDS[i], station);
            } else {
                views.setViewVisibility(ROW_IDS[i], View.GONE);
            }
        }

        if (total > 3) {
            views.setViewVisibility(R.id.widget_more, View.VISIBLE);
            views.setTextViewText(R.id.widget_more, "还有 " + (total - 3) + " 个待取包裹 · 点此查看 ›");
        } else {
            views.setViewVisibility(R.id.widget_more, View.GONE);
        }
        return views;
    }
}
