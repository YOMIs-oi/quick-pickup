package com.fairycrane.handycode;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Manages system arrival notifications (Android 8+ NotificationChannel, Android 13+ runtime permission)
 * with per-waybill deduplication so each parcel notifies at most once upon station arrival.
 */
final class ArrivalNotifier {
    static final String CHANNEL_ID = "parcel_arrival";
    private static final String PREF_UI = "ui_state";
    private static final String KEY_NOTIFY_ENABLED = "arrival_notify_enabled";
    private static final String KEY_NOTIFIED_WAYBILLS = "notified_arrival_waybills";

    private ArrivalNotifier() {}

    static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE)
            .getBoolean(KEY_NOTIFY_ENABLED, true);
    }

    static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_NOTIFY_ENABLED, enabled).apply();
        TransitMonitorJobService.syncSchedule(context);
    }

    static boolean hasPermission(Context context) {
        if (Build.VERSION.SDK_INT < 33) return true;
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED;
    }

    static void ensureChannel(Context context) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
            CHANNEL_ID, "快递到站提醒", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("在途快递到达驿站或快递柜时弹出取件提醒");
        nm.createNotificationChannel(channel);
    }

    static void notifyArrival(Context context, String waybill, String parcelTitle, String station, String pickupCode) {
        if (context == null || waybill == null || waybill.isEmpty()) return;
        if (!isEnabled(context) || !hasPermission(context)) return;

        String normKey = waybill.trim().toUpperCase(Locale.ROOT);
        SharedPreferences prefs = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE);
        Set<String> prev = prefs.getStringSet(KEY_NOTIFIED_WAYBILLS, null);
        Set<String> notified = prev == null ? new HashSet<>() : new HashSet<>(prev);
        if (notified.contains(normKey)) return;

        ensureChannel(context);
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Intent openIntent = new Intent(context, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
            context, normKey.hashCode(), openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title = (parcelTitle == null || parcelTitle.isEmpty())
            ? "包裹已到站" : ("已到站 · " + parcelTitle);
        StringBuilder body = new StringBuilder();
        if (station != null && !station.isEmpty()) {
            body.append("已到达【").append(station).append("】");
        } else {
            body.append("单号 ").append(normKey).append(" 已到达驿站或快递柜");
        }
        if (pickupCode != null && !pickupCode.isEmpty()) {
            body.append("，取件码：").append(pickupCode);
        } else {
            body.append("，点此打开查看取件码");
        }

        Notification notification = new Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_station)
            .setContentTitle(title)
            .setContentText(body.toString())
            .setStyle(new Notification.BigTextStyle().bigText(body.toString()))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build();

        try {
            nm.notify(Math.abs(normKey.hashCode()) % 100000 + 2000, notification);
            if (notified.size() > 80) notified.clear();
            notified.add(normKey);
            prefs.edit().putStringSet(KEY_NOTIFIED_WAYBILLS, notified).apply();
        } catch (SecurityException ignored) {}
    }
}
