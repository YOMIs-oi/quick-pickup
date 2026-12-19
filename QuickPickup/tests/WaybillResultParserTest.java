import com.fairycrane.handycode.WaybillResultParser;

public class WaybillResultParserTest {
    public static void main(String[] args) {
        String tb = "圆通快递\n运单号 YT1234567890123\n已到站\n取件码：\n9-4-19041\n示例大学东区驿站";
        WaybillResultParser.Parsed a = WaybillResultParser.parse(tb, "YT1234567890123", true);
        require(a != null && "9-4-19041".equals(a.code), "labelled code across lines");
        require("示例大学东区驿站".equals(a.station), "station text");
        require(a.detail.contains("YT1234567890123"), "waybill kept in detail");

        String pdd = "包裹信息\n运单号：中通 ZT987654321012\n取件码 8-2-3021\n大学城东区快递柜\n本人 测试收件人 138****0000";
        WaybillResultParser.Parsed b = WaybillResultParser.parse(pdd, "ZT987654321012", true);
        require(b != null && "8-2-3021".equals(b.code), "space-separated labelled code");
        require("大学城东区快递柜".equals(b.station), "cabinet station");

        String number = "取件码：123456\n示例驿站";
        WaybillResultParser.Parsed c = WaybillResultParser.parse(number, "YT0000000000001", true);
        require(c != null && "123456".equals(c.code), "numeric labelled code");

        String multiple = "取件码：6-6-6006\n运单 YT1234567890123\n取件码：9-4-19041";
        WaybillResultParser.Parsed d = WaybillResultParser.parse(multiple, "YT1234567890123", true);
        require(d != null && "9-4-19041".equals(d.code), "closest code to waybill wins");

        require(WaybillResultParser.parse("取件码 9-4-19041", "YT1234567890123", false) == null, "wait until page settles");
        require(WaybillResultParser.parse("查询中，请稍候", "YT1234567890123", true) == null, "no code yet");
        require(WaybillResultParser.parse("取件码：YT1234567890123", "YT1234567890123", true) == null, "never return the tracking number as a pickup code");
        System.out.println("PASS: waybill result parser labels, station, nearest-code and no-result cases");
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
