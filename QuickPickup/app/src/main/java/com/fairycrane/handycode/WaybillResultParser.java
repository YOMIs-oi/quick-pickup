package com.fairycrane.handycode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative pure-Java parser for the visible text of official query pages. */
public final class WaybillResultParser {
    public static final class Parsed {
        public final String code, station, detail;

        Parsed(String code, String station, String detail) {
            this.code = code;
            this.station = station;
            this.detail = detail;
        }
    }

    private static final Pattern LABELLED_CODE = Pattern.compile(
        "取件码[^A-Za-z0-9]{0,16}([A-Za-z0-9]{1,16}(?:[-–—][A-Za-z0-9]{1,12}){0,3})(?![A-Za-z0-9])");
    private static final Pattern HYPHEN_CODE = Pattern.compile(
        "(?<![A-Za-z0-9])([A-Za-z0-9]{1,6}(?:[-–—][A-Za-z0-9]{1,10}){1,3})(?![A-Za-z0-9])");
    private static final Pattern STATION_HINT = Pattern.compile(
        "驿站|快递柜|自提柜|自提点|服务站|服务点|代收点");
    private static final Pattern CHINESE_FRAGMENT = Pattern.compile("[\\u4e00-\\u9fff]");

    private WaybillResultParser() {}

    public static Parsed parse(String text, String waybill, boolean ready) {
        if (!ready || text == null || text.trim().isEmpty()) return null;
        String normalized = text.replace('\r', '\n').replace('\u00a0', ' ');
        String plain = normalized.replaceAll("[ \\t]+", " ");
        String upperWaybill = waybill == null ? "" : waybill.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        int waybillAt = plain.toUpperCase(Locale.ROOT).indexOf(upperWaybill);

        List<String> candidates = new ArrayList<>();
        Matcher labelled = LABELLED_CODE.matcher(plain);
        while (labelled.find()) candidates.add(labelled.group(1));
        if (candidates.isEmpty()) {
            Matcher hyphen = HYPHEN_CODE.matcher(plain);
            while (hyphen.find()) candidates.add(hyphen.group(1));
        }
        if (candidates.isEmpty()) {
            // A bare numeric pickup code is only trusted when it follows the
            // explicit label "取件码" on the same line.
            Matcher numeric = Pattern.compile("取件码[^0-9]{0,16}([0-9]{4,8})").matcher(plain);
            while (numeric.find()) candidates.add(numeric.group(1));
        }
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String raw : candidates) {
            String candidate = raw.replace('–', '-').replace('—', '-').trim();
            if (candidate.isEmpty() || candidate.length() > 22 || !candidate.matches(".*\\d.*")) continue;
            if (CHINESE_FRAGMENT.matcher(candidate).find()) continue;
            if (candidate.equalsIgnoreCase(upperWaybill)) continue;
            if (!upperWaybill.isEmpty() && candidate.length() < upperWaybill.length()
                    && upperWaybill.endsWith(candidate.toUpperCase(Locale.ROOT))) continue;
            int at = plain.indexOf(candidate);
            // The official result card normally prints the waybill above its
            // pickup code. Prefer the first labelled code after the waybill;
            // otherwise fall back to candidates in display order.
            int distance;
            if (waybillAt >= 0 && at >= waybillAt) distance = at - waybillAt;
            else if (waybillAt >= 0) distance = 100000 + (waybillAt - at);
            else distance = best == null ? 0 : bestDistance + 1;
            if (best == null || distance < bestDistance) {
                best = candidate;
                bestDistance = distance;
            }
        }
        if (best == null) return null;

        String station = "";
        for (String rawLine : normalized.split("\\n")) {
            String line = rawLine.trim().replaceAll("\\s+", " ");
            if (line.length() < 2 || line.length() > 70) continue;
            if (!STATION_HINT.matcher(line).find()) continue;
            if (line.contains("取件码") && !line.contains("驿站")) continue;
            if (line.contains("选择") || line.contains("切换")) continue;
            station = line;
            break;
        }
        String detail = "快递单号 " + upperWaybill
            + " · 来自官方查询页，仅保存在本机手动查询记录";
        return new Parsed(best, station, detail);
    }
}
