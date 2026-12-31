package com.fairycrane.handycode;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Local state & persistence repository for dashboard official parcel snapshots,
 * manual pickup-code queries, and in-transit logistics parcels.
 */
final class ParcelRepository {
    static final String PREF_UI = "ui_state";
    private static final String KEY_MANUAL_QUERIES = "manual_queries";
    private static final String KEY_TRANSIT_PARCELS = "transit_parcels";
    private static final String KEY_ARCHIVED_PICKUPS = "archived_pickup_keys";
    private static final String KEY_LAST_TRANSIT_AUTO_REFRESH = "last_transit_auto_refresh";
    private static final long ARCHIVE_TTL_MS = 7L * 86_400_000L;

    static final class ImportResult {
        final boolean valid;
        final int manualCount;
        final int transitCount;

        ImportResult(boolean valid, int manualCount, int transitCount) {
            this.valid = valid;
            this.manualCount = manualCount;
            this.transitCount = transitCount;
        }
    }

    private final SharedPreferences prefs;
    final Map<String, List<PickupEntry>> snapshots = new LinkedHashMap<>();
    final List<ParcelModels.ManualQuery> manualQueries = new ArrayList<>();
    final List<ParcelModels.TransitParcel> transitParcels = new ArrayList<>();
    final Set<String> expandedTransitWaybills = new HashSet<>();
    final Map<String, Long> archivedPickupKeys = new LinkedHashMap<>();
    long lastTransitAutoRefreshAt;

    ParcelRepository(Context context) {
        this.prefs = context.getSharedPreferences(PREF_UI, Context.MODE_PRIVATE);
    }

    void loadAll() {
        loadManualQueries();
        loadTransitParcels();
        loadArchivedPickupKeys();
        lastTransitAutoRefreshAt = prefs.getLong(KEY_LAST_TRANSIT_AUTO_REFRESH, 0L);
    }

    void archivePickupKey(String key, long nowMs) {
        if (key == null || key.isEmpty()) return;
        archivedPickupKeys.put(key, nowMs);
        saveArchivedPickupKeys();
    }

    void unarchivePickupKey(String key) {
        if (key == null || key.isEmpty()) return;
        if (archivedPickupKeys.remove(key) != null) {
            saveArchivedPickupKeys();
        }
    }

    boolean isArchived(String key) {
        return key != null && archivedPickupKeys.containsKey(key);
    }

    void clearArchivedPickupKeys() {
        if (archivedPickupKeys.isEmpty()) return;
        archivedPickupKeys.clear();
        saveArchivedPickupKeys();
    }

    private void loadArchivedPickupKeys() {
        archivedPickupKeys.clear();
        String raw = prefs.getString(KEY_ARCHIVED_PICKUPS, "");
        if (raw.isEmpty()) return;
        long now = System.currentTimeMillis();
        boolean pruned = false;
        try {
            JSONObject obj = new JSONObject(raw);
            java.util.Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String k = it.next();
                long ts = obj.optLong(k, 0L);
                if (now - ts <= ARCHIVE_TTL_MS) {
                    archivedPickupKeys.put(k, ts);
                } else {
                    pruned = true;
                }
            }
        } catch (JSONException ignored) {}
        if (pruned) saveArchivedPickupKeys();
    }

    private void saveArchivedPickupKeys() {
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, Long> e : archivedPickupKeys.entrySet()) {
            try {
                obj.put(e.getKey(), e.getValue());
            } catch (JSONException ignored) {}
        }
        prefs.edit().putString(KEY_ARCHIVED_PICKUPS, obj.toString()).apply();
    }

    void markTransitAutoRefreshed(long nowMs) {
        lastTransitAutoRefreshAt = nowMs;
        prefs.edit().putLong(KEY_LAST_TRANSIT_AUTO_REFRESH, lastTransitAutoRefreshAt).apply();
    }

    void removePlatformSnapshot(String sourceKey) {
        snapshots.remove(sourceKey);
    }

    List<PickupEntry> officialParcels() {
        List<List<PickupEntry>> groups = new ArrayList<>();
        groups.add(snapshots.get("菜鸟 · 淘宝"));
        groups.add(snapshots.get("拼多多"));
        groups.add(snapshots.get("京东"));
        return PickupEntry.merge(groups);
    }

    List<PickupEntry> mergedParcels() {
        List<PickupEntry> merged = officialParcels();
        List<PickupEntry> manual = PickupEntry.merge(Collections.singletonList(manualQueryEntries()));
        Set<String> keys = new HashSet<>();
        for (PickupEntry entry : merged) keys.add(entry.key);
        for (PickupEntry entry : manual) {
            if (keys.add(entry.key)) merged.add(entry);
        }
        if (archivedPickupKeys.isEmpty()) return merged;
        List<PickupEntry> visible = new ArrayList<>(merged.size());
        for (PickupEntry entry : merged) {
            if (!archivedPickupKeys.containsKey(entry.key)) visible.add(entry);
        }
        return visible;
    }

    PickupEntry findOfficialByWaybill(String waybill) {
        if (waybill == null || waybill.isEmpty()) return null;
        String key = "waybill:" + waybill.toLowerCase(Locale.ROOT);
        for (PickupEntry entry : officialParcels()) {
            if (key.equals(entry.key)) return entry;
        }
        return null;
    }

    ParcelModels.ManualQuery findManualQuery(String waybill) {
        return ParcelModels.findManualQuery(manualQueries, waybill);
    }

    ParcelModels.ManualQuery findManualQueryByEntry(PickupEntry entry) {
        if (entry == null || entry.key == null || !entry.key.startsWith("waybill:")) return null;
        String waybill = entry.key.substring("waybill:".length());
        return findManualQuery(waybill);
    }

    ParcelModels.TransitParcel findTransitParcel(String waybill) {
        return ParcelModels.findTransitParcel(transitParcels, waybill);
    }

    List<ParcelModels.TransitParcel> sortedTransitParcels() {
        return ParcelModels.sortedTransitParcels(transitParcels);
    }

    private List<PickupEntry> manualQueryEntries() {
        List<PickupEntry> result = new ArrayList<>();
        for (ParcelModels.ManualQuery query : manualQueries) {
            if (query.code.isEmpty()) continue;
            try {
                JSONArray rows = new JSONArray();
                JSONObject row = new JSONObject();
                row.put("key", "waybill:" + query.waybill.toUpperCase(Locale.ROOT));
                row.put("code", query.code);
                row.put("station", query.station.isEmpty()
                    ? "手动添加 · " + ParcelModels.platformDisplayName(query.platform) : query.station);
                row.put("detail", query.detail);
                rows.put(row);
                result.addAll(PickupEntry.fromJson("手动查询 · " + ParcelModels.platformDisplayName(query.platform), rows));
            } catch (JSONException ignored) {}
        }
        return result;
    }

    void loadManualQueries() {
        manualQueries.clear();
        String raw = prefs.getString(KEY_MANUAL_QUERIES, "");
        if (raw.isEmpty()) return;
        try {
            JSONArray rows = new JSONArray(raw);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                String platform = row.optString("platform", "auto");
                String waybill = row.optString("waybill", "");
                String code = row.optString("code", "");
                String station = row.optString("station", "");
                String detail = row.optString("detail", "");
                String status = row.optString("status", code.isEmpty()
                    ? ParcelModels.ManualQuery.STATUS_PENDING : ParcelModels.ManualQuery.STATUS_FOUND);
                String statusMessage = row.optString("statusMessage", "");
                String note = row.optString("note", "");
                if (ParcelModels.ManualQuery.STATUS_QUERYING.equals(status)) {
                    status = code.isEmpty()
                        ? ParcelModels.ManualQuery.STATUS_PENDING : ParcelModels.ManualQuery.STATUS_FOUND;
                    if (code.isEmpty()) statusMessage = "上次查询未完成，点重试继续查询";
                }
                if (!waybill.isEmpty()) {
                    ParcelModels.ManualQuery mq = new ParcelModels.ManualQuery(
                        platform, waybill, code, station, detail, status, statusMessage);
                    mq.note = note;
                    manualQueries.add(mq);
                }
            }
        } catch (JSONException ignored) {}
    }

    void saveManualQueries() {
        prefs.edit().putString(KEY_MANUAL_QUERIES, serializeManualQueries(manualQueries).toString()).apply();
    }

    private static JSONArray serializeManualQueries(List<ParcelModels.ManualQuery> list) {
        JSONArray rows = new JSONArray();
        for (ParcelModels.ManualQuery query : list) {
            try {
                JSONObject row = new JSONObject();
                row.put("platform", query.platform);
                row.put("waybill", query.waybill);
                row.put("code", query.code);
                row.put("station", query.station);
                row.put("detail", query.detail);
                row.put("status", query.status);
                row.put("statusMessage", query.statusMessage);
                row.put("note", query.note);
                rows.put(row);
            } catch (JSONException ignored) {}
        }
        return rows;
    }

    private static List<ParcelModels.ManualQuery> parseManualQueriesArray(JSONArray rows) {
        List<ParcelModels.ManualQuery> out = new ArrayList<>();
        if (rows == null) return out;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String platform = row.optString("platform", "auto");
            String waybill = row.optString("waybill", "");
            String code = row.optString("code", "");
            String station = row.optString("station", "");
            String detail = row.optString("detail", "");
            String status = row.optString("status", code.isEmpty()
                ? ParcelModels.ManualQuery.STATUS_PENDING : ParcelModels.ManualQuery.STATUS_FOUND);
            String statusMessage = row.optString("statusMessage", "");
            String note = row.optString("note", "");
            if (ParcelModels.ManualQuery.STATUS_QUERYING.equals(status)) {
                status = code.isEmpty()
                    ? ParcelModels.ManualQuery.STATUS_PENDING : ParcelModels.ManualQuery.STATUS_FOUND;
                if (code.isEmpty()) statusMessage = "上次查询未完成，点重试继续查询";
            }
            if (!waybill.isEmpty()) {
                ParcelModels.ManualQuery mq = new ParcelModels.ManualQuery(
                    platform, waybill, code, station, detail, status, statusMessage);
                mq.note = note;
                out.add(mq);
            }
        }
        return out;
    }

    void loadTransitParcels() {
        transitParcels.clear();
        String raw = prefs.getString(KEY_TRANSIT_PARCELS, "");
        if (raw.isEmpty()) return;
        try {
            transitParcels.addAll(parseTransitParcelsArray(new JSONArray(raw)));
        } catch (JSONException ignored) {}
    }

    private static List<ParcelModels.TransitParcel> parseTransitParcelsArray(JSONArray rows) {
        List<ParcelModels.TransitParcel> out = new ArrayList<>();
        if (rows == null) return out;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String waybill = row.optString("waybill", "");
            if (waybill.isEmpty()) continue;
            ParcelModels.TransitParcel tp = new ParcelModels.TransitParcel(
                waybill,
                row.optString("courier", ""),
                row.optString("note", ""),
                row.optString("phone4", ""));
            tp.comCode = row.optString("comCode", "");
            tp.state = ParcelModels.parseTransitState(row.optString("state", "UNKNOWN"));
            tp.needsPhoneTail = row.optBoolean("needsPhoneTail", false);
            tp.statusMessage = row.optString("statusMessage", "");
            tp.updatedAt = row.optLong("updatedAt", 0L);
            JSONArray nodeRows = row.optJSONArray("nodes");
            if (nodeRows != null) {
                for (int j = 0; j < nodeRows.length(); j++) {
                    JSONObject nr = nodeRows.optJSONObject(j);
                    if (nr == null) continue;
                    String tx = nr.optString("text", "");
                    if (!tx.isEmpty()) {
                        tp.nodes.add(new LogisticsParser.Node(nr.optString("time", ""), tx));
                    }
                }
            }
            out.add(tp);
        }
        return out;
    }

    void saveTransitParcels() {
        prefs.edit().putString(KEY_TRANSIT_PARCELS, serializeTransitParcels(transitParcels).toString()).apply();
    }

    private static JSONArray serializeTransitParcels(List<ParcelModels.TransitParcel> list) {
        JSONArray rows = new JSONArray();
        for (ParcelModels.TransitParcel tp : list) {
            try {
                JSONObject row = new JSONObject();
                row.put("waybill", tp.waybill);
                row.put("courier", tp.courier);
                row.put("note", tp.note);
                row.put("phone4", tp.phone4);
                row.put("comCode", tp.comCode);
                row.put("state", tp.safeState().name());
                row.put("needsPhoneTail", tp.needsPhoneTail);
                row.put("statusMessage", tp.statusMessage);
                row.put("updatedAt", tp.updatedAt);
                JSONArray nodeRows = new JSONArray();
                int limit = Math.min(30, tp.nodes.size());
                for (int i = 0; i < limit; i++) {
                    LogisticsParser.Node n = tp.nodes.get(i);
                    JSONObject nr = new JSONObject();
                    nr.put("time", n.time);
                    nr.put("text", n.text);
                    nodeRows.put(nr);
                }
                row.put("nodes", nodeRows);
                rows.put(row);
            } catch (JSONException ignored) {}
        }
        return rows;
    }

    /** Exports local manual queries & in-transit parcels as a portable JSON backup string. */
    String exportBackupJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("format", "quickpickup-backup");
            root.put("version", 1);
            root.put("exportedAt", System.currentTimeMillis());
            root.put("manualQueries", serializeManualQueries(manualQueries));
            root.put("transitParcels", serializeTransitParcels(transitParcels));
            return root.toString(2);
        } catch (JSONException e) {
            return "{}";
        }
    }

    /** Imports and merges a portable JSON backup without deleting existing local records. */
    ImportResult importBackupJson(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new ImportResult(false, 0, 0);
        try {
            JSONObject root = new JSONObject(raw);
            if (!"quickpickup-backup".equals(root.optString("format", ""))
                    && !root.has("manualQueries") && !root.has("transitParcels")) {
                return new ImportResult(false, 0, 0);
            }
            List<ParcelModels.ManualQuery> inManual = parseManualQueriesArray(root.optJSONArray("manualQueries"));
            List<ParcelModels.TransitParcel> inTransit = parseTransitParcelsArray(root.optJSONArray("transitParcels"));
            int mAdded = ParcelModels.mergeManualQueries(manualQueries, inManual);
            int tAdded = ParcelModels.mergeTransitParcels(transitParcels, inTransit);
            if (mAdded > 0) saveManualQueries();
            if (tAdded > 0) saveTransitParcels();
            return new ImportResult(true, mAdded, tAdded);
        } catch (JSONException e) {
            return new ImportResult(false, 0, 0);
        }
    }
}
