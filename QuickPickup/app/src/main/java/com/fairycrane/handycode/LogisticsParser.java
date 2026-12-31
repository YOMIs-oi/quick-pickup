package com.fairycrane.handycode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java parser and state classifier for courier logistics timelines.
 * Detects pickup-station arrival (triggering auto-transfer to "待取包裹"),
 * recipient sign-off, courier delivery stages, and optional inline pickup codes.
 */
public final class LogisticsParser {
    public enum State {
        COLLECTED("已揽收"),
        IN_TRANSIT("运输中"),
        DELIVERING("派送中"),
        ARRIVED("已到站"),
        PICKED_UP("已签收"),
        UNKNOWN("暂无轨迹");

        public final String label;

        State(String label) {
            this.label = label;
        }
    }

    public static final class Node {
        public final String time;
        public final String text;

        public Node(String time, String text) {
            this.time = time == null ? "" : time.trim();
            this.text = text == null ? "" : text.trim();
        }
    }

    public static final class Parsed {
        public final String waybill;
        public final String courier;
        public final State state;
        public final List<Node> nodes;
        public final String latestTime;
        public final String latestText;
        public final String pickupCode;
        public final String station;

        Parsed(String waybill, String courier, State state, List<Node> nodes,
                String pickupCode, String station) {
            this.waybill = waybill == null ? "" : waybill;
            this.courier = courier == null ? "" : courier;
            this.state = state == null ? State.UNKNOWN : state;
            this.nodes = Collections.unmodifiableList(nodes);
            this.latestTime = nodes.isEmpty() ? "" : nodes.get(0).time;
            this.latestText = nodes.isEmpty() ? "" : nodes.get(0).text;
            this.pickupCode = pickupCode == null ? "" : pickupCode;
            this.station = station == null ? "" : station;
        }

        public boolean isArrivedAtStation() {
            return state == State.ARRIVED;
        }

        public boolean isPickedUp() {
            return state == State.PICKED_UP;
        }
    }

    private static final Pattern PROMO_TRIGGER = Pattern.compile(
        "领券|优惠券|新人礼包|点击领取|扫码领|领红包|寄件立减|寄快递|下载APP|广告");
    private static final Pattern NO_RESULT_PLACEHOLDER = Pattern.compile(
        "^(?:查无结果|暂无结果|暂无物流信息|暂无轨迹|暂无相关物流|无物流信息|无结果|单号不存在|运单号不存在|单号异常|参数异常|快递公司参数异常.*|参数错误|请检查单号是否正确)[。.！!\\s]*$");
    private static final Pattern REAL_LOGISTICS_HINT = Pattern.compile(
        "揽收|转运|分拨|发往|离开|到达|派送|派件|驿站|快递柜|丰巢|签收|出库|取件|自提|网点|营业部|已发出|已打包|装车|卸车|扫描");

    private static final Pattern EXPLICIT_PICKED_UP = Pattern.compile(
        "已取件|已取走|已出库|已从.{0,12}取出|取出快[件递]|本人签收|他人代签|家人代签|同事代签|前台签收|门卫签收|物业签收|签收人[:：]?\\s*(?:本人|他人|家人|同事|前台)|已退回|退回签收|退件签收|您已签收|客户已签收");
    private static final Pattern GENERIC_SIGNED = Pattern.compile(
        "已签收|签收成功|签收完成|完成签收");

    private static final Pattern STATION_NOUN = Pattern.compile(
        "驿站|快递柜|自提柜|智能柜|丰巢|蜂巢|兔喜|妈妈驿站|菜鸟驿站|菜鸟|近邻宝|速递易|熊猫快收|蓝店|小兵驿站|代收点|代收点|服务站|服务点|自提点|快递超市|快递点|收发室|驿柜|多多买菜|京东帮");
    private static final Pattern ARRIVAL_ACTION = Pattern.compile(
        "已放入|已存入|已投递|已投柜|已暂存|暂存|已代收|代收|已入库|入库|待取件|待自提|等待取件|请尽快取|请及时取|请凭.{0,10}(?:取件|取货|提货|开箱)|凭.{0,8}(?:取件码|取货码|提货码|开箱码)|取件码|取货码|提货码|开箱码|驿站代收|快递柜代收|到达.{0,18}(?:驿站|快递柜|自提柜|智能柜|丰巢|兔喜|妈妈驿站|菜鸟|代收点|服务站|自提点|快递超市)|送达.{0,18}(?:驿站|快递柜|自提柜|智能柜|丰巢|兔喜|妈妈驿站|菜鸟|代收点|服务站|自提点)");
    private static final Pattern WAITING_FOR_PICKUP_CUE = Pattern.compile(
        "待取|暂存|已放入|已存入|已投柜|取件码|取货码|提货码|开箱码|凭码|请尽快|请及时|请前往|驿站代收|快递柜代收|自提柜代收|代收点代收|丰巢.{0,8}代收|菜鸟驿站.{0,8}代收");
    private static final Pattern HUB_ONLY = Pattern.compile(
        "(?:转运中心|分拨中心|集散中心|处理中心|枢纽|中转站|分拣中心|航空部|网点|营业部|集配站)");

    private static final Pattern DELIVERING_PATTERN = Pattern.compile(
        "派送中|正在派送|正在为您派送|正在派件|派件中|派件员|快递员.{0,16}(?:正在|为您)派|即将为您派送|安排派送|准备派送");
    private static final Pattern IN_TRANSIT_PATTERN = Pattern.compile(
        "运输中|转运中心|分拨中心|集散中心|处理中心|发往|离开|已发出|已到达|到达|抵达|装车|卸车|扫描|网点|营业部|中转|航空|干线|分拣|发车");
    private static final Pattern COLLECTED_PATTERN = Pattern.compile(
        "已揽收|揽收成功|已收件|快件已揽|已打包|已发货|等待揽收|已下单|通知快递员");

    private static final Pattern COURIER_PATTERN = Pattern.compile(
        "(顺丰速运|顺丰快递|顺丰|圆通速递|圆通快递|圆通|中通快递|中通|申通快递|申通|韵达快递|韵达速递|韵达|极兔速递|极兔快递|极兔|京东物流|京东快递|邮政快递包裹|中国邮政|邮政快递|邮政包裹|EMS|德邦快递|德邦物流|德邦|百世快递|百世|菜鸟速递|菜鸟裹裹|跨越速运|丹鸟|丰网速运)");
    private static final Pattern BRACKET_STATION = Pattern.compile(
        "[【\\[]([^】\\]]{2,36}(?:驿站|快递柜|自提柜|智能柜|丰巢|兔喜|代收点|服务站|服务点|自提点|快递超市|快递点|收发室|近邻宝|速递易|熊猫快收)[^】\\]]{0,16})[】\\]]");
    private static final Pattern INLINE_STATION = Pattern.compile(
        "(?:放入|存入|投递至|投递到|到达|送达|暂存于|暂存在|已由|前往)\\s*([\\u4e00-\\u9fffA-Za-z0-9()（）·-]{2,36}(?:驿站|快递柜|自提柜|智能柜|丰巢|兔喜|代收点|服务站|服务点|自提点|快递超市|近邻宝|速递易))");

    private static final Pattern PHONE_TAIL_PROMPT = Pattern.compile(
        "手机(?:号|号码)?后(?:4|四)位|尾号(?:4|四)位|收件人(?:手机)?后(?:4|四)位|查件验证|校验手机号");

    private LogisticsParser() {}

    public static boolean needsPhoneTail(String text) {
        return text != null && PHONE_TAIL_PROMPT.matcher(text).find();
    }

    public static Parsed parse(String waybill, String rawCourier, List<Node> rawNodes, boolean providerMarkedSigned) {
        String cleanWaybill = waybill == null ? "" : waybill.replaceAll("\\s+", "").replace("-", "").toUpperCase(Locale.ROOT);
        List<Node> filtered = filterNodes(rawNodes);
        State state = classifyState(filtered, providerMarkedSigned);
        String courier = resolveCourier(cleanWaybill, rawCourier, filtered);
        String pickupCode = "";
        String station = "";

        if (state == State.ARRIVED && !filtered.isEmpty()) {
            StringBuilder topBlock = new StringBuilder();
            int limit = Math.min(3, filtered.size());
            for (int i = 0; i < limit; i++) {
                if (i > 0) topBlock.append('\n');
                topBlock.append(filtered.get(i).text);
            }
            String block = topBlock.toString();
            WaybillResultParser.Parsed wp = WaybillResultParser.parse(block, cleanWaybill, true);
            if (wp != null) {
                pickupCode = wp.code == null ? "" : wp.code;
                station = wp.station == null ? "" : wp.station;
            }
            String extractedStation = extractStation(filtered.get(0).text);
            if (extractedStation.isEmpty() && filtered.size() > 1) {
                extractedStation = extractStation(filtered.get(1).text);
            }
            if (!extractedStation.isEmpty() && (station.isEmpty() || station.length() > extractedStation.length() + 10)) {
                station = extractedStation;
            }
        }
        return new Parsed(cleanWaybill, courier, state, filtered, pickupCode, station);
    }

    static List<Node> filterNodes(List<Node> rawNodes) {
        List<Node> out = new ArrayList<>();
        if (rawNodes == null) return out;
        for (Node node : rawNodes) {
            if (node == null) continue;
            String text = normalizeSpaces(node.text);
            String time = normalizeSpaces(node.time);
            if (text.isEmpty()) continue;
            if (NO_RESULT_PLACEHOLDER.matcher(text).matches()) continue;
            if (PROMO_TRIGGER.matcher(text).find() && !REAL_LOGISTICS_HINT.matcher(text).find()) {
                continue;
            }
            out.add(new Node(time, text));
        }
        return out;
    }

    public static State classifyState(List<Node> nodes, boolean providerMarkedSigned) {
        if (nodes == null || nodes.isEmpty()) {
            return providerMarkedSigned ? State.PICKED_UP : State.UNKNOWN;
        }
        String newest = nodes.get(0).text;
        State newestState = classifySingleText(newest);
        if (newestState != State.UNKNOWN) {
            return newestState;
        }
        // Check second node if newest is an auxiliary notice
        if (nodes.size() > 1) {
            State secondState = classifySingleText(nodes.get(1).text);
            if (secondState != State.UNKNOWN) return secondState;
        }
        return providerMarkedSigned ? State.PICKED_UP : State.IN_TRANSIT;
    }

    static State classifySingleText(String raw) {
        if (raw == null || raw.trim().isEmpty()) return State.UNKNOWN;
        String text = normalizeSpaces(raw);

        // 1. Explicit recipient pickup / sign-off always wins
        if (EXPLICIT_PICKED_UP.matcher(text).find()) {
            return State.PICKED_UP;
        }

        // 2. Station / locker arrival (including courier "代收/已签收待取" notices)
        boolean mentionsStation = STATION_NOUN.matcher(text).find();
        boolean hasWaitingCue = WAITING_FOR_PICKUP_CUE.matcher(text).find();
        boolean hasArrivalAction = ARRIVAL_ACTION.matcher(text).find();
        boolean hasGenericSigned = GENERIC_SIGNED.matcher(text).find();

        if (hasWaitingCue) {
            return State.ARRIVED;
        }
        if (hasArrivalAction && (mentionsStation || !HUB_ONLY.matcher(text).find())) {
            // Avoid classifying "到达XX转运中心" or "离开菜鸟仓" as arrived
            if (mentionsStation || text.contains("待取") || text.contains("自提") || text.contains("代收")
                    || text.contains("放入") || text.contains("存入") || text.contains("投柜")) {
                return State.ARRIVED;
            }
        }
        if (hasGenericSigned) {
            // Generic "已签收" mentioning a pickup station/locker without explicit recipient sign
            // is very often station drop-off waiting for pickup (e.g. "已签收，签收人：菜鸟驿站").
            if (mentionsStation && !text.contains("本人")) {
                return State.ARRIVED;
            }
            return State.PICKED_UP;
        }

        // 3. Out for delivery
        if (DELIVERING_PATTERN.matcher(text).find()) {
            return State.DELIVERING;
        }

        // 4. In transit
        if (IN_TRANSIT_PATTERN.matcher(text).find()) {
            return State.IN_TRANSIT;
        }

        // 5. Collected
        if (COLLECTED_PATTERN.matcher(text).find()) {
            return State.COLLECTED;
        }

        return State.UNKNOWN;
    }

    static String extractStation(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher bracket = BRACKET_STATION.matcher(text);
        if (bracket.find()) {
            return cleanStation(bracket.group(1));
        }
        Matcher inline = INLINE_STATION.matcher(text);
        if (inline.find()) {
            return cleanStation(inline.group(1));
        }
        return "";
    }

    private static String cleanStation(String raw) {
        if (raw == null) return "";
        String s = normalizeSpaces(raw).replaceAll("^[的在至到由]+", "").trim();
        if (s.length() > 40) s = s.substring(0, 40);
        return s;
    }

    static String resolveCourier(String waybill, String rawCourier, List<Node> nodes) {
        if (rawCourier != null) {
            String cleaned = normalizeSpaces(rawCourier)
                .replaceAll("(?:官方|官网|查询|客服电话.*|电话.*)$", "")
                .trim();
            if (!cleaned.isEmpty() && !"未知".equals(cleaned) && !"其他".equals(cleaned)) {
                return cleaned;
            }
        }
        if (nodes != null) {
            for (int i = 0; i < Math.min(5, nodes.size()); i++) {
                Matcher m = COURIER_PATTERN.matcher(nodes.get(i).text);
                if (m.find()) return m.group(1);
            }
        }
        return guessCourierByPrefix(waybill);
    }

    public static String guessCourierByPrefix(String waybill) {
        if (waybill == null || waybill.isEmpty()) return "";
        String w = waybill.toUpperCase(Locale.ROOT);
        if (w.startsWith("SF")) return "顺丰速运";
        if (w.startsWith("YT")) return "圆通速递";
        if (w.startsWith("JT")) return "极兔速递";
        if (w.startsWith("JD")) return "京东物流";
        if (w.startsWith("ZTO") || ((w.startsWith("78") || w.startsWith("75") || w.startsWith("73")) && w.length() == 14)) return "中通快递";
        if (w.startsWith("STO") || (w.startsWith("77") && w.length() == 15)) return "申通快递";
        if (w.startsWith("YD") || ((w.startsWith("43") || w.startsWith("46") || w.startsWith("31")) && w.length() == 15)) return "韵达快递";
        if (w.startsWith("DPK")) return "德邦快递";
        if (w.startsWith("EMS") || (w.matches("^E[A-Z]\\d{9}[A-Z]{2}$"))) return "EMS";
        if ((w.startsWith("98") || w.startsWith("97")) && w.length() == 13) return "中国邮政";
        return "";
    }

    /** Maps a waybill prefix to its kuaidi100 comCode for fast-path lookup fallback. */
    public static String guessComCodeByPrefix(String waybill) {
        if (waybill == null || waybill.isEmpty()) return "";
        String w = waybill.toUpperCase(Locale.ROOT);
        if (w.startsWith("SF")) return "shunfeng";
        if (w.startsWith("YT")) return "yuantong";
        if (w.startsWith("JT")) return "jtexpress";
        if (w.startsWith("JD")) return "jd";
        if (w.startsWith("ZTO") || ((w.startsWith("78") || w.startsWith("75") || w.startsWith("73")) && w.length() == 14)) return "zhongtong";
        if (w.startsWith("STO") || (w.startsWith("77") && w.length() == 15)) return "shentong";
        if (w.startsWith("YD") || ((w.startsWith("43") || w.startsWith("46") || w.startsWith("31")) && w.length() == 15)) return "yunda";
        if (w.startsWith("DPK")) return "debangwuliu";
        if (w.startsWith("EMS") || (w.matches("^E[A-Z]\\d{9}[A-Z]{2}$"))) return "ems";
        if ((w.startsWith("98") || w.startsWith("97")) && w.length() == 13) return "youzhengguonei";
        return "";
    }

    /** Common Chinese courier options for manual courier override: {comCode, displayName}. */
    public static final String[][] COMMON_COURIERS = {
        {"", "自动识别"},
        {"shunfeng", "顺丰速运"},
        {"yuantong", "圆通速递"},
        {"zhongtong", "中通快递"},
        {"shentong", "申通快递"},
        {"yunda", "韵达快递"},
        {"jtexpress", "极兔速递"},
        {"jd", "京东物流"},
        {"youzhengguonei", "中国邮政"},
        {"ems", "EMS"},
        {"debangwuliu", "德邦快递"},
        {"cainiaosudi", "菜鸟速递"},
        {"kuayue", "跨越速运"}
    };

    public static String courierNameForCode(String comCode) {
        if (comCode == null || comCode.isEmpty()) return "";
        for (String[] row : COMMON_COURIERS) {
            if (row[0].equalsIgnoreCase(comCode)) return row[1];
        }
        return "";
    }

    /** Display sort priority for in-transit list: delivering first, picked-up sunk to bottom. */
    public static int stateSortOrder(State state, boolean querying) {
        if (querying) return 0;
        if (state == null) return 3;
        switch (state) {
            case ARRIVED:
            case DELIVERING: return 0;
            case IN_TRANSIT: return 1;
            case COLLECTED: return 2;
            case PICKED_UP: return 4;
            default: return 3;
        }
    }

    /** Threshold for flagging an in-transit parcel as stalled (48 hours without updates). */
    public static final long STALLED_THRESHOLD_MS = 48L * 3_600_000L;

    private static final Pattern FULL_TS = Pattern.compile(
        "(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?");
    private static final Pattern SHORT_TS = Pattern.compile(
        "(?<!\\d)(\\d{1,2})[-/.](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?");

    /** Formats a compact relative update timestamp for transit cards. */
    public static String formatRelativeTime(long updatedAtMs, long nowMs) {
        if (updatedAtMs <= 0L) return "";
        long diff = Math.max(0L, nowMs - updatedAtMs);
        if (diff < 60_000L) return "刚刚更新";
        if (diff < 3_600_000L) return (diff / 60_000L) + "分钟前更新";
        if (diff < 86_400_000L) return (diff / 3_600_000L) + "小时前更新";
        return (diff / 86_400_000L) + "天前更新";
    }

    /** Parses a courier trace timestamp string into epoch milliseconds, or -1 if unparseable. */
    public static long parseNodeTimestampMs(String timeStr, long nowMs) {
        if (timeStr == null || timeStr.trim().isEmpty()) return -1L;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(nowMs > 0L ? nowMs : System.currentTimeMillis());
        Matcher full = FULL_TS.matcher(timeStr);
        if (full.find()) {
            try {
                int y = Integer.parseInt(full.group(1));
                int mo = Integer.parseInt(full.group(2));
                int d = Integer.parseInt(full.group(3));
                int h = Integer.parseInt(full.group(4));
                int mi = Integer.parseInt(full.group(5));
                int s = full.group(6) != null ? Integer.parseInt(full.group(6)) : 0;
                if (mo < 1 || mo > 12 || d < 1 || d > 31 || h > 23 || mi > 59 || s > 59) return -1L;
                cal.set(y, mo - 1, d, h, mi, s);
                cal.set(java.util.Calendar.MILLISECOND, 0);
                return cal.getTimeInMillis();
            } catch (NumberFormatException ignored) {
                return -1L;
            }
        }
        Matcher shortM = SHORT_TS.matcher(timeStr);
        if (shortM.find()) {
            try {
                int y = cal.get(java.util.Calendar.YEAR);
                int mo = Integer.parseInt(shortM.group(1));
                int d = Integer.parseInt(shortM.group(2));
                int h = Integer.parseInt(shortM.group(3));
                int mi = Integer.parseInt(shortM.group(4));
                int s = shortM.group(5) != null ? Integer.parseInt(shortM.group(5)) : 0;
                if (mo < 1 || mo > 12 || d < 1 || d > 31 || h > 23 || mi > 59 || s > 59) return -1L;
                cal.set(y, mo - 1, d, h, mi, s);
                cal.set(java.util.Calendar.MILLISECOND, 0);
                long ts = cal.getTimeInMillis();
                if (nowMs > 0L && ts - nowMs > 7L * 86_400_000L) {
                    cal.set(java.util.Calendar.YEAR, y - 1);
                    ts = cal.getTimeInMillis();
                }
                return ts;
            } catch (NumberFormatException ignored) {
                return -1L;
            }
        }
        return -1L;
    }

    /** Returns hours since the latest trace update when >=48h stalled, or 0 if not stalled. */
    public static int stalledHours(State state, String latestNodeTime, long nowMs) {
        if (state != State.COLLECTED && state != State.IN_TRANSIT && state != State.DELIVERING) {
            return 0;
        }
        long ts = parseNodeTimestampMs(latestNodeTime, nowMs);
        if (ts <= 0L || nowMs <= ts) return 0;
        long elapsed = nowMs - ts;
        if (elapsed < STALLED_THRESHOLD_MS) return 0;
        return (int) Math.min(9999L, elapsed / 3_600_000L);
    }

    /** Formats a short warning badge when an active parcel has no new movement for >=48h. */
    public static String formatStalledLabel(State state, String latestNodeTime, long nowMs) {
        int hours = stalledHours(state, latestNodeTime, nowMs);
        if (hours <= 0) return "";
        if (hours >= 72) return "停滞 " + (hours / 24) + "天";
        return "停滞 " + hours + "h";
    }

    private static String normalizeSpaces(String s) {
        if (s == null) return "";
        return s.replace('\r', ' ').replace('\n', ' ').replace('\u00a0', ' ')
            .replaceAll("\\s+", " ").trim();
    }
}
