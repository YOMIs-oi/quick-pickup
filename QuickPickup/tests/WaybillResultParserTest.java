import com.fairycrane.handycode.WaybillResultParser;

public class WaybillResultParserTest {
    public static void main(String[] args) {
        String tb = "圆通快递\n运单号 YT1234567890123\n已到站\n取件码：\n9-4-19041\n示例大学东区驿站";
        WaybillResultParser.Parsed a = WaybillResultParser.parse(tb, "YT1234567890123", true);
        require(a != null && "9-4-19041".equals(a.code), "labelled code across lines");
        require("示例大学东区驿站".equals(a.station), "station text");
        require("圆通快递".equals(a.courier), "courier extracted");
        require(a.detail.contains("YT1234567890123"), "waybill kept in detail");

        String pdd = "包裹信息\n运单号：中通 ZT987654321012\n取件码 8-2-3021\n大学城东区快递柜\n本人 测试收件人 138****0000";
        WaybillResultParser.Parsed b = WaybillResultParser.parse(pdd, "ZT987654321012", true);
        require(b != null && "8-2-3021".equals(b.code), "space-separated labelled code");
        require("大学城东区快递柜".equals(b.station), "cabinet station");

        String number = "取件码：123456\n示例驿站";
        WaybillResultParser.Parsed c = WaybillResultParser.parse(number, "YT0000000000001", true);
        require(c != null && "123456".equals(c.code), "numeric labelled code");

        String altLabel = "丰巢快递柜\n开箱码：778899\n顺丰速运 SF1029384756123";
        WaybillResultParser.Parsed alt = WaybillResultParser.parse(altLabel, "SF1029384756123", true);
        require(alt != null && "778899".equals(alt.code), "alternative label 开箱码");
        require("顺丰速运".equals(alt.courier), "sf courier");
        require("丰巢快递柜".equals(alt.station), "fengchao station");

        String multiple = "取件码：6-6-6006\n运单 YT1234567890123\n取件码：9-4-19041";
        WaybillResultParser.Parsed d = WaybillResultParser.parse(multiple, "YT1234567890123", true);
        require(d != null && "9-4-19041".equals(d.code), "closest code to waybill wins");

        // Guard against false positives: dates, month-day pairs, hotlines, tracking numbers.
        require(WaybillResultParser.parse("2026-12-20 12:30 客服热线 400-888-8888 暂未查询到包裹", "YT1234567890123", true) == null,
            "reject dates and hotlines as pickup codes");
        require(WaybillResultParser.parse("更新时间 12-20 联系 010-88886666", "YT1234567890123", true) == null,
            "reject month-day and landline");
        require(WaybillResultParser.parse("取件码 9-4-19041", "YT1234567890123", false) == null, "wait until page settles");
        require(WaybillResultParser.parse("查询中，请稍候", "YT1234567890123", true) == null, "no code yet");
        require(WaybillResultParser.parse("取件码：YT1234567890123", "YT1234567890123", true) == null,
            "never return the tracking number as a pickup code");

        // Problem detection
        require(WaybillResultParser.detectProblem("", "https://login.m.taobao.com/login.htm", false, 0)
            == WaybillResultParser.Problem.LOGIN_REQUIRED, "login url detection");
        require(WaybillResultParser.detectProblem("您需要登录才能继续访问", "https://pages-fast.m.taobao.com/x", false, 0)
            == WaybillResultParser.Problem.LOGIN_REQUIRED, "login text detection");
        require(WaybillResultParser.detectProblem("请完成安全验证，拖动滑块", "https://pages-fast.m.taobao.com/x", true, 1500)
            == WaybillResultParser.Problem.CAPTCHA_REQUIRED, "captcha text detection");
        require(WaybillResultParser.detectProblem("暂未查询到该包裹信息", "https://pages-fast.m.taobao.com/x", true, 500)
            == WaybillResultParser.Problem.NONE, "do not fail not-found before settle window");
        require(WaybillResultParser.detectProblem("暂未查询到该包裹信息", "https://pages-fast.m.taobao.com/x", true, 2500)
            == WaybillResultParser.Problem.NOT_FOUND, "fast not-found after settle window");
        require(WaybillResultParser.detectProblem("包裹未到站\n已开启 YT07****7141 包裹追踪，到站后自动添加至首页",
            "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/school-search-ssr", true, 1500)
            == WaybillResultParser.Problem.IN_TRANSIT, "taobao in-transit detection");
        require(WaybillResultParser.detectProblem("确认信息后展示取件码\n收件与绑定号码不同 未添加包裹\n立即确认",
            "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/school-search-ssr", true, 1500)
            == WaybillResultParser.Problem.PHONE_VERIFY_REQUIRED, "taobao phone verify detection");
        require(WaybillResultParser.detectProblem("圆通速递 YT0739730567141\n已签收 2026-12-19 18:20",
            "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/school-search-ssr", true, 1500)
            == WaybillResultParser.Problem.ALREADY_PICKED_UP, "picked-up parcel detection");
        WaybillResultParser.Parsed ssrExtracted = WaybillResultParser.parse(
            "取件码 882104\n驿站：示范菜鸟驿站\n圆通速递 YT0739730567141", "YT0739730567141", true);
        require(ssrExtracted != null && "882104".equals(ssrExtracted.code) && "示范菜鸟驿站".equals(ssrExtracted.station),
            "structured school-search-ssr extraction");

        // Clipboard / SMS waybill extraction
        require("YT1234567890123".equals(WaybillResultParser.extractWaybill("yt1234567890123")), "bare waybill");
        require("SF1029384756123".equals(WaybillResultParser.extractWaybill(
            "【菜鸟】您的顺丰速运单号：SF1029384756123 已发出，联系13812345678 查看 https://example.com/123456789012")),
            "extract waybill from SMS ignoring phone and URL");
        require("78123456789012".equals(WaybillResultParser.extractWaybill(
            "中通快递 78123456789012 预计明日送达，收件人手机 13900139000")),
            "extract numeric waybill ignoring mobile phone");
        require("".equals(WaybillResultParser.extractWaybill("13812345678")), "reject bare 11-digit phone number");

        System.out.println("PASS: waybill result parser labels, station, false-positive guards, problem detection and waybill extraction");
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
