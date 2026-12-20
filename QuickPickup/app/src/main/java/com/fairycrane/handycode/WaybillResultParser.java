package com.fairycrane.handycode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative pure-Java parser for the visible text of official query pages. */
public final class WaybillResultParser {
    public enum Problem {
        NONE,
        LOGIN_REQUIRED,
        CAPTCHA_REQUIRED,
        PHONE_VERIFY_REQUIRED,
        IN_TRANSIT,
        ALREADY_PICKED_UP,
        NOT_FOUND
    }

    public static final class Parsed {
        public final String code, station, courier, detail;

        Parsed(String code, String station, String courier, String detail) {
            this.code = code;
            this.station = station;
            this.courier = courier;
            this.detail = detail;
        }
    }

    private static final Pattern LABELLED_CODE = Pattern.compile(
        "(?:取件码|提货码|取货码|自提码|开箱码|凭码|货架号)(?:为|是)?[^A-Za-z0-9]{0,16}([A-Za-z0-9]{1,16}(?:[-–—][A-Za-z0-9]{1,12}){0,3})(?![A-Za-z0-9])");
    private static final Pattern HYPHEN_CODE = Pattern.compile(
        "(?<![A-Za-z0-9])([A-Za-z0-9]{1,4}(?:[-–—][A-Za-z0-9]{1,6}){1,3})(?![A-Za-z0-9])");
    private static final Pattern NUMERIC_LABELLED = Pattern.compile(
        "(?:取件码|提货码|取货码|自提码|开箱码|凭码)(?:为|是)?[^0-9]{0,16}([0-9]{4,8})(?![0-9])");
    private static final Pattern DATE_PATTERN = Pattern.compile(
        "^(?:19|20)\\d{2}-\\d{1,2}(?:-\\d{1,2})?$|^\\d{2}-\\d{2}-\\d{2}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile(
        "^(?:400|800)-\\d{3,4}-\\d{3,4}$|^0\\d{2,3}-\\d{7,8}$|^1[3-9]\\d-\\d{4}-\\d{4}$");
    private static final Pattern STATION_HINT = Pattern.compile(
        "驿站|快递柜|自提柜|自提点|服务站|服务点|代收点|丰巢|妈妈驿站|兔喜|菜鸟|多多买菜|京东帮");
    private static final Pattern COURIER_HINT = Pattern.compile(
        "(顺丰速运|顺丰快递|顺丰|圆通速递|圆通快递|圆通|中通快递|中通|申通快递|申通|韵达快递|韵达速递|韵达|极兔速递|极兔快递|极兔|京东物流|京东快递|中国邮政|邮政快递|邮政包裹|EMS|德邦快递|德邦物流|德邦|百世快递|百世|菜鸟裹裹|菜鸟速递|跨越速运|丹鸟)");
    private static final Pattern CHINESE_FRAGMENT = Pattern.compile("[\\u4e00-\\u9fff]");
    private static final Pattern LOGIN_URL_PATTERN = Pattern.compile(
        "(?:^|[./])(login|passport|signin|punish|verify|baxia)(?:[./_?-]|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOGIN_TEXT_PATTERN = Pattern.compile(
        "您需要登录才能继续访问|请先登录|登录后查看|立即登录|账号密码登录|短信验证码登录|手机号登录|一键登录|扫码登录");
    private static final Pattern CAPTCHA_TEXT_PATTERN = Pattern.compile(
        "请完成安全验证|滑动验证|滑块验证|拖动滑块|人机验证|行为验证|安全验证|点击完成验证");
    private static final Pattern PHONE_VERIFY_PATTERN = Pattern.compile(
        "确认信息后展示取件码|收件与绑定号码不同|核验手机号|验证收件人手机号");
    private static final Pattern IN_TRANSIT_PATTERN = Pattern.compile(
        "包裹未到站|到站后自动添加至首页|包裹追踪中|运输中|派送中|揽收成功");
    private static final Pattern PICKED_UP_PATTERN = Pattern.compile(
        "已签收|已出库|已取件|已取走|已退回|请确认包裹信息或查询其他包裹");
    private static final Pattern NOT_FOUND_TEXT_PATTERN = Pattern.compile(
        "未查询到(?:该|相关|任何)?(?:包裹|快递|运单|记录|信息)|未查到(?:该|相关|任何)?(?:包裹|快递|运单|记录|信息)|暂未查到|暂无(?:该|相关)?(?:包裹|记录|物流|取件)|没有找到(?:相关|该)?(?:包裹|快递|运单)|包裹不存在|单号不存在|运单号不存在|单号有误|请输入正确的(?:快递|运单)?单号|未找到.*包裹");
    private static final Pattern WAYBILL_TOKEN = Pattern.compile(
        "(?<![A-Za-z0-9])([A-Za-z]{1,6}[0-9]{6,26}|[0-9]{10,28})(?![A-Za-z0-9])");

    private WaybillResultParser() {}

    /** Extracts a plausible courier tracking number from raw input or pasted SMS/chat text. */
    public static String extractWaybill(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        String compact = trimmed.replaceAll("\\s+", "").replace("-", "").toUpperCase(Locale.ROOT);
        if (compact.matches("[A-Z0-9]{5,32}") && !isLikelyMobilePhone(compact)) {
            return compact;
        }
        String scrubbed = trimmed.replaceAll("https?://\\S+", " ");
        Matcher labelled = Pattern.compile(
            "(?:快递单号|运单号|单号|快递号|物流单号|运单编号|快递编号)[:：\\s#]*([A-Za-z0-9-]{6,32})")
            .matcher(scrubbed);
        while (labelled.find()) {
            String candidate = labelled.group(1).replace("-", "").toUpperCase(Locale.ROOT);
            if (candidate.matches("[A-Z0-9]{5,32}") && !isLikelyMobilePhone(candidate)) {
                return candidate;
            }
        }
        Matcher matcher = WAYBILL_TOKEN.matcher(scrubbed);
        String best = "";
        while (matcher.find()) {
            String candidate = matcher.group(1).toUpperCase(Locale.ROOT);
            if (candidate.length() < 8 || candidate.length() > 32) continue;
            if (isLikelyMobilePhone(candidate)) continue;
            if (candidate.matches("^(?:19|20)\\d{6,12}$") && candidate.length() <= 14) continue;
            if (best.isEmpty() || scoreWaybill(candidate) > scoreWaybill(best)) {
                best = candidate;
            }
        }
        return best;
    }

    private static boolean isLikelyMobilePhone(String value) {
        return value != null && value.matches("^1[3-9]\\d{9}$");
    }

    private static int scoreWaybill(String candidate) {
        int score = candidate.length();
        if (candidate.matches("^[A-Z]{2,4}\\d{9,20}$")) score += 20;
        else if (candidate.matches("^\\d{12,20}$")) score += 10;
        return score;
    }

    /** Classifies non-result page states so background query fails fast instead of waiting 22s. */
    public static Problem detectProblem(String text, String url, boolean submitted, long elapsedAfterSubmitMs) {
        String safeUrl = url == null ? "" : url.toLowerCase(Locale.ROOT);
        if (LOGIN_URL_PATTERN.matcher(safeUrl).find()) return Problem.LOGIN_REQUIRED;
        String safeText = text == null ? "" : text.replace('\r', '\n').replace('\u00a0', ' ');
        if (CAPTCHA_TEXT_PATTERN.matcher(safeText).find()) return Problem.CAPTCHA_REQUIRED;
        if (LOGIN_TEXT_PATTERN.matcher(safeText).find()) return Problem.LOGIN_REQUIRED;
        if (submitted && elapsedAfterSubmitMs >= 1200L) {
            if (PHONE_VERIFY_PATTERN.matcher(safeText).find()) return Problem.PHONE_VERIFY_REQUIRED;
            if (PICKED_UP_PATTERN.matcher(safeText).find()) return Problem.ALREADY_PICKED_UP;
            if (IN_TRANSIT_PATTERN.matcher(safeText).find()) return Problem.IN_TRANSIT;
        }
        if (submitted && elapsedAfterSubmitMs >= 2200L && NOT_FOUND_TEXT_PATTERN.matcher(safeText).find()) {
            return Problem.NOT_FOUND;
        }
        return Problem.NONE;
    }

    public static Parsed parse(String text, String waybill, boolean ready) {
        if (!ready || text == null || text.trim().isEmpty()) return null;
        String normalized = text.replace('\r', '\n').replace('\u00a0', ' ');
        String plain = normalized.replaceAll("[ \\t]+", " ");
        String upperWaybill = waybill == null ? "" : waybill.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        int waybillAt = upperWaybill.isEmpty() ? -1 : plain.toUpperCase(Locale.ROOT).indexOf(upperWaybill);

        List<String> candidates = new ArrayList<>();
        Matcher labelled = LABELLED_CODE.matcher(plain);
        while (labelled.find()) candidates.add(labelled.group(1));
        if (candidates.isEmpty()) {
            Matcher numeric = NUMERIC_LABELLED.matcher(plain);
            while (numeric.find()) candidates.add(numeric.group(1));
        }
        if (candidates.isEmpty()) {
            Matcher hyphen = HYPHEN_CODE.matcher(plain);
            while (hyphen.find()) {
                String token = hyphen.group(1).replace('–', '-').replace('—', '-').trim();
                if (!isPlausibleUnlabelledCode(token)) continue;
                candidates.add(token);
            }
        }
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String raw : candidates) {
            String candidate = raw.replace('–', '-').replace('—', '-').trim();
            if (candidate.isEmpty() || candidate.length() > 22 || !candidate.matches(".*\\d.*")) continue;
            if (CHINESE_FRAGMENT.matcher(candidate).find()) continue;
            if (DATE_PATTERN.matcher(candidate).matches() || PHONE_PATTERN.matcher(candidate).matches()) continue;
            if (!upperWaybill.isEmpty() && candidate.equalsIgnoreCase(upperWaybill)) continue;
            if (!upperWaybill.isEmpty() && candidate.length() < upperWaybill.length()
                    && upperWaybill.endsWith(candidate.toUpperCase(Locale.ROOT))) continue;
            int at = plain.indexOf(candidate);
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
            if (line.startsWith("驿站：")) {
                station = line.substring(3).trim();
                if (!station.isEmpty()) break;
            }
            if (!STATION_HINT.matcher(line).find()) continue;
            if (line.contains("取件码") && !line.contains("驿站")) continue;
            if (line.contains("选择") || line.contains("切换") || line.contains("输入")) continue;
            if (line.contains("请确认包裹是否已到驿站")) continue;
            station = line;
            break;
        }
        String courier = "";
        Matcher courierMatcher = COURIER_HINT.matcher(plain);
        if (courierMatcher.find()) {
            courier = courierMatcher.group(1);
        }
        String detail;
        if (!courier.isEmpty() && !upperWaybill.isEmpty()) {
            detail = courier + " · 单号 " + upperWaybill;
        } else if (!upperWaybill.isEmpty()) {
            detail = "快递单号 " + upperWaybill;
        } else {
            detail = courier;
        }
        return new Parsed(best, station, courier, detail);
    }

    private static boolean isPlausibleUnlabelledCode(String token) {
        if (token.isEmpty()) return false;
        if (DATE_PATTERN.matcher(token).matches() || PHONE_PATTERN.matcher(token).matches()) return false;
        if (token.matches("^(?:0?[1-9]|1[0-2])-(?:0?[1-9]|[12]\\d|3[01])$")) return false;
        return token.matches("^[A-Za-z0-9]{1,3}-[A-Za-z0-9]{1,4}-[A-Za-z0-9]{1,6}$")
            || token.matches("^[A-Za-z]{1,2}[0-9]?-[0-9]{2,6}$")
            || token.matches("^[0-9]{1,3}-[0-9]{3,6}$");
    }
}
