package com.fairycrane.handycode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java domain models and read-only helpers for manual pickup queries
 * and in-transit logistics parcels (unit-tested directly on JVM).
 */
public final class ParcelModels {
    private ParcelModels() {}

    public static final class ManualQuery {
        public static final String STATUS_QUERYING = "querying";
        public static final String STATUS_FOUND = "found";
        public static final String STATUS_PENDING = "pending";
        public static final String STATUS_IN_TRANSIT = "in_transit";
        public static final String STATUS_PICKED_UP = "picked_up";
        public static final String STATUS_PHONE_VERIFY = "phone_verify";
        public static final String STATUS_LOGIN_REQUIRED = "login_required";
        public static final String STATUS_CAPTCHA_REQUIRED = "captcha_required";

        public String platform, waybill, code, station, detail, status, statusMessage;
        public String note = "";

        public ManualQuery(String platform, String waybill, String code, String station, String detail,
                String status, String statusMessage) {
            this.platform = platform == null ? "auto" : platform;
            this.waybill = waybill == null ? "" : waybill;
            this.code = code == null ? "" : code;
            this.station = station == null ? "" : station;
            this.detail = detail == null ? "" : detail;
            this.status = status == null ? STATUS_PENDING : status;
            this.statusMessage = statusMessage == null ? "" : statusMessage;
        }
    }

    public static final class TransitParcel {
        public String waybill, courier, note, phone4, comCode, statusMessage;
        public LogisticsParser.State state = LogisticsParser.State.UNKNOWN;
        public boolean querying, needsPhoneTail;
        public long updatedAt;
        public final List<LogisticsParser.Node> nodes = new ArrayList<>();

        public TransitParcel(String waybill, String courier, String note, String phone4) {
            this.waybill = waybill == null ? "" : waybill;
            this.courier = courier == null ? "" : courier;
            this.note = note == null ? "" : note;
            this.phone4 = phone4 == null ? "" : phone4;
            this.comCode = "";
            this.statusMessage = "";
        }

        public LogisticsParser.State safeState() {
            return state == null ? LogisticsParser.State.UNKNOWN : state;
        }

        public String displayTitle() {
            String base = courier.isEmpty() ? "快递包裹" : courier;
            return note.isEmpty() ? base : (base + " · " + note);
        }
    }

    public static String platformDisplayName(String platform) {
        if ("pdd".equals(platform)) return "拼多多";
        if ("auto".equals(platform)) return "自动";
        return "淘宝";
    }

    public static LogisticsParser.State parseTransitState(String raw) {
        if (raw == null || raw.isEmpty()) return LogisticsParser.State.UNKNOWN;
        try {
            return LogisticsParser.State.valueOf(raw);
        } catch (IllegalArgumentException ignored) {
            return LogisticsParser.State.UNKNOWN;
        }
    }

    public static ManualQuery findManualQuery(List<ManualQuery> list, String waybill) {
        if (list == null || waybill == null || waybill.isEmpty()) return null;
        for (ManualQuery q : list) {
            if (q != null && q.waybill.equalsIgnoreCase(waybill)) return q;
        }
        return null;
    }

    public static TransitParcel findTransitParcel(List<TransitParcel> list, String waybill) {
        if (list == null || waybill == null || waybill.isEmpty()) return null;
        for (TransitParcel tp : list) {
            if (tp != null && tp.waybill.equalsIgnoreCase(waybill)) return tp;
        }
        return null;
    }

    /**
     * Returns a sorted display snapshot without mutating the source list,
     * preventing ConcurrentModificationException during batch iteration.
     */
    public static List<TransitParcel> sortedTransitParcels(List<TransitParcel> source) {
        if (source == null || source.isEmpty()) return Collections.emptyList();
        List<TransitParcel> copy = new ArrayList<>(source);
        if (copy.size() <= 1) return copy;
        Collections.sort(copy, (a, b) -> {
            int pa = LogisticsParser.stateSortOrder(a.safeState(), a.querying);
            int pb = LogisticsParser.stateSortOrder(b.safeState(), b.querying);
            if (pa != pb) return Integer.compare(pa, pb);
            return Long.compare(b.updatedAt, a.updatedAt);
        });
        return copy;
    }

    public static boolean matchesQuery(String needle, String... haystacks) {
        if (needle == null) return true;
        String q = needle.trim().toLowerCase(java.util.Locale.ROOT);
        if (q.isEmpty()) return true;
        if (haystacks == null) return false;
        for (String h : haystacks) {
            if (h != null && h.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        }
        return false;
    }

    public static boolean matchesTransitFilter(TransitParcel tp, String query) {
        if (tp == null) return false;
        String latest = tp.nodes.isEmpty() ? "" : tp.nodes.get(0).text;
        return matchesQuery(query, tp.waybill, tp.courier, tp.note, latest, tp.safeState().label);
    }

    public static boolean matchesManualFilter(ManualQuery q, String query) {
        if (q == null) return false;
        return matchesQuery(query, q.waybill, q.code, q.station, q.detail, q.note);
    }

    /** Merges imported manual queries into existing list without duplicates. Returns count added/updated. */
    public static int mergeManualQueries(List<ManualQuery> target, List<ManualQuery> incoming) {
        if (target == null || incoming == null || incoming.isEmpty()) return 0;
        int changed = 0;
        for (ManualQuery item : incoming) {
            if (item == null || item.waybill.isEmpty()) continue;
            ManualQuery existing = findManualQuery(target, item.waybill);
            if (existing == null) {
                target.add(item);
                changed++;
            } else {
                boolean updated = false;
                if (existing.code.isEmpty() && !item.code.isEmpty()) {
                    existing.code = item.code;
                    existing.station = item.station;
                    existing.status = ManualQuery.STATUS_FOUND;
                    updated = true;
                }
                if (existing.note.isEmpty() && !item.note.isEmpty()) {
                    existing.note = item.note;
                    updated = true;
                }
                if (updated) changed++;
            }
        }
        return changed;
    }

    /** Merges imported transit parcels into existing list, keeping fresher updates and preserving notes. */
    public static int mergeTransitParcels(List<TransitParcel> target, List<TransitParcel> incoming) {
        if (target == null || incoming == null || incoming.isEmpty()) return 0;
        int changed = 0;
        for (TransitParcel item : incoming) {
            if (item == null || item.waybill.isEmpty()) continue;
            TransitParcel existing = findTransitParcel(target, item.waybill);
            if (existing == null) {
                target.add(item);
                changed++;
            } else {
                boolean updated = false;
                if (existing.note.isEmpty() && !item.note.isEmpty()) {
                    existing.note = item.note;
                    updated = true;
                }
                if (existing.phone4.isEmpty() && !item.phone4.isEmpty()) {
                    existing.phone4 = item.phone4;
                    updated = true;
                }
                if (existing.comCode.isEmpty() && !item.comCode.isEmpty()) {
                    existing.comCode = item.comCode;
                    updated = true;
                }
                if (item.updatedAt > existing.updatedAt && !item.nodes.isEmpty()) {
                    existing.state = item.safeState();
                    existing.updatedAt = item.updatedAt;
                    if (!item.courier.isEmpty()) existing.courier = item.courier;
                    existing.nodes.clear();
                    existing.nodes.addAll(item.nodes);
                    updated = true;
                }
                if (updated) changed++;
            }
        }
        return changed;
    }
}
