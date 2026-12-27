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
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Lightweight zero-permission home screen widget displaying pending pickup count
 * and top pickup codes from locally cached dashboard parcels.
 */
public final class PickupWidgetProvider extends AppWidgetProvider {
    private static final String PREF_UI = "ui_state";
    private static final String KEY_WIDGET_CACHE = "widget_parcels_cache";
    private static final int[] ROW_IDS = {R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3};
    private static final int[] CODE_IDS = {R.id.widget_code_1, R.id.widget_code_2, R.id.widget_code_3};
    private static final int[] STATION_IDS = {R.id.widget_station_1, R.id.widget_station_2, R.id.widget_station_3};

    @Override public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (appWidgetIds == null || appWidgetIds.length == 0) return;
        RemoteViews views = buildRemoteViews(context);
        for (int appWidgetId : appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, views);
        }
    }

    static void updateFromParcels(Context context, List<PickupEntry> parcels) {
        if (context == null) return;
        try {
            JSONObject payload = new JSONObject();
            int total = parcels == null ? 0 : parcels.size();
            payload.put("total", total);
            JSONArray items = new JSONArray();
            if (parcels != null) {
                for (int i = 0; i < parcels.size() && items.length() < 3; i++) {
                    PickupEntry entry = parcels.get(i);
                    JSONObject item = new JSONObject();
                    item.put("code", entry.code.isEmpty() ? "待查看" : entry.code);
                    String station = entry.station.isEmpty() ? entry.sourceLabel() : entry.station;
                    item.put("station", station);
                    items.put(item);
                }
            }
            payload.put("items", items);
            String serialized = payload.toString();

            SharedPreferences prefs = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE);
            String previous = prefs.getString(KEY_WIDGET_CACHE, "");
            if (serialized.equals(previous)) return;
            prefs.edit().putString(KEY_WIDGET_CACHE, serialized).apply();

            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            if (manager == null) return;
            ComponentName component = new ComponentName(context, PickupWidgetProvider.class);
            int[] ids = manager.getAppWidgetIds(component);
            if (ids != null && ids.length > 0) {
                RemoteViews views = buildRemoteViews(context);
                manager.updateAppWidget(ids, views);
            }
        } catch (Exception ignored) {}
    }

    private static RemoteViews buildRemoteViews(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pickup);
        Intent launch = new Intent(context, MainActivity.class);
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
            context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_root, pi);

        int total = 0;
        JSONArray items = null;
        try {
            String raw = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE)
                .getString(KEY_WIDGET_CACHE, "");
            if (!raw.isEmpty()) {
                JSONObject obj = new JSONObject(raw);
                total = obj.optInt("total", 0);
                items = obj.optJSONArray("items");
            }
        } catch (Exception ignored) {}

        views.setTextViewText(R.id.widget_count, "待取 " + total + " 件");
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
