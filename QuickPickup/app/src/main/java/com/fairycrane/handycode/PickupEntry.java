package com.fairycrane.handycode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** One pickup code shown in the merged, read-only dashboard list. */
final class PickupEntry {
    final String key, code, station, detail;
    final LinkedHashSet<String> sources = new LinkedHashSet<>();

    private PickupEntry(String key, String code, String station, String detail) {
        this.key = key;
        this.code = code;
        this.station = station;
        this.detail = detail;
    }

    static List<PickupEntry> fromJson(String source, JSONArray rows) {
        List<PickupEntry> result = new ArrayList<>();
        if (rows == null) return result;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String code = clean(row.optString("code"));
            String station = clean(row.optString("station"));
            String detail = clean(row.optString("detail"));
            String key = clean(row.optString("key"));
            if (code.isEmpty() && detail.isEmpty()) continue;
            if (key.isEmpty()) key = source + ":" + code + "|" + station;
            key = key.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
            PickupEntry entry = new PickupEntry(key, code, station, limit(detail, 700));
            entry.sources.add(source);
            result.add(entry);
        }
        return result;
    }

    static List<PickupEntry> merge(List<List<PickupEntry>> groups) {
        java.util.LinkedHashMap<String, PickupEntry> merged = new java.util.LinkedHashMap<>();
        for (List<PickupEntry> group : groups) {
            if (group == null) continue;
            for (PickupEntry entry : group) {
                PickupEntry existing = merged.get(entry.key);
                if (existing == null) {
                    PickupEntry copy = new PickupEntry(entry.key, entry.code, entry.station, entry.detail);
                    copy.sources.addAll(entry.sources);
                    merged.put(copy.key, copy);
                } else {
                    existing.sources.addAll(entry.sources);
                }
            }
        }
        return new ArrayList<>(merged.values());
    }

    String sourceLabel() {
        return android.text.TextUtils.join(" · ", sources);
    }

    private static String clean(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").trim();
    }

    private static String limit(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
