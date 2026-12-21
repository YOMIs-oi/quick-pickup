import com.fairycrane.handycode.LogisticsParser;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class LogisticsParserTest {
    public static void main(String[] args) {
        testTransitHubIsNotArrived();
        testDeliveringState();
        testCollectedState();
        testStationArrivalWithCode();
        testStationDropoffMarkedSigned();
        testExplicitRecipientPickedUpWins();
        testNormalSignedWithoutStation();
        testPromoRowsFiltered();
        testPhoneTailDetection();
        testCourierPrefixFallback();
        System.out.println("LogisticsParserTest: all passed");
    }

    private static void testTransitHubIsNotArrived() {
        List<LogisticsParser.Node> nodes = Arrays.asList(
            new LogisticsParser.Node("2026-12-21 10:20", "快件已到达【广州转运中心】"),
            new LogisticsParser.Node("2026-12-20 22:10", "【杭州分拨中心】已发出，下一站【广州转运中心】")
        );
        LogisticsParser.Parsed parsed = LogisticsParser.parse("YT7482910482311", "圆通速递", nodes, false);
        assertEquals(LogisticsParser.State.IN_TRANSIT, parsed.state, "hub arrival must stay IN_TRANSIT");
        assertEquals(false, parsed.isArrivedAtStation(), "hub must not trigger arrived");
        assertEquals("圆通速递", parsed.courier, "courier name");
    }

    private static void testDeliveringState() {
        List<LogisticsParser.Node> nodes = Arrays.asList(
            new LogisticsParser.Node("2026-12-21 09:30", "【深圳市南山科技园网点】派件员张师傅正在为您派送"),
            new LogisticsParser.Node("2026-12-21 06:12", "快件已到达【深圳市南山科技园网点】")
        );
        LogisticsParser.Parsed parsed = LogisticsParser.parse("SF1684920381920", "", nodes, false);
        assertEquals(LogisticsParser.State.DELIVERING, parsed.state, "out for delivery");
        assertEquals("顺丰速运", parsed.courier, "prefix fallback courier");
    }

    private static void testCollectedState() {
        List<LogisticsParser.Node> nodes = Collections.singletonList(
            new LogisticsParser.Node("2026-12-20 18:05", "【杭州市余杭区】中通快递已揽收")
        );
        LogisticsParser.Parsed parsed = LogisticsParser.parse("78123456789012", "", nodes, false);
        assertEquals(LogisticsParser.State.COLLECTED, parsed.state, "collected");
        assertEquals("中通快递", parsed.courier, "courier from trace");
    }

    private static void testStationArrivalWithCode() {
        List<LogisticsParser.Node> nodes = Arrays.asList(
            new LogisticsParser.Node("2026-12-21 14:15", "您的快件已存入【阳光花园南门丰巢快递柜】，请凭取件码 829146 尽快取件"),
            new LogisticsParser.Node("2026-12-21 11:02", "派件员正在派送")
        );
        LogisticsParser.Parsed parsed = LogisticsParser.parse("YT7482910482311", "圆通速递", nodes, false);
        assertEquals(LogisticsParser.State.ARRIVED, parsed.state, "locker arrival");
        assertEquals(true, parsed.isArrivedAtStation(), "arrived flag");
        assertEquals("829146", parsed.pickupCode, "inline pickup code");
        assertEquals("阳光花园南门丰巢快递柜", parsed.station, "extracted station");
    }

    private static void testStationDropoffMarkedSigned() {
        List<LogisticsParser.Node> nodes = Arrays.asList(
            new LogisticsParser.Node("2026-12-21 13:40", "已签收，快件已由【华工北门菜鸟驿站】代收，请凭取件码 3-2-1084 及时领取"),
            new LogisticsParser.Node("2026-12-21 09:00", "派送中")
        );
        LogisticsParser.Parsed parsed = LogisticsParser.parse("JT5291048271639", "极兔速递", nodes, true);
        assertEquals(LogisticsParser.State.ARRIVED, parsed.state, "station dropoff with waiting cue must be ARRIVED");
        assertEquals("3-2-1084", parsed.pickupCode, "hyphen pickup code");
        assertEquals("华工北门菜鸟驿站", parsed.station, "station name");
    }

    private static void testExplicitRecipientPickedUpWins() {
        List<LogisticsParser.Node> nodes = Arrays.asList(
            new LogisticsParser.Node("2026-12-21 17:10", "您已在【华工北门菜鸟驿站】完成取件，快件已出库"),
            new LogisticsParser.Node("2026-12-21 13:40", "快件已由【华工北门菜鸟驿站】代收，取件码 3-2-1084")
        );
        LogisticsParser.Parsed parsed = LogisticsParser.parse("JT5291048271639", "极兔速递", nodes, true);
        assertEquals(LogisticsParser.State.PICKED_UP, parsed.state, "explicit picked up overrides older arrival");
        assertEquals(true, parsed.isPickedUp(), "picked up flag");
        assertEquals("", parsed.pickupCode, "no pickup code when already picked up");
    }

    private static void testNormalSignedWithoutStation() {
        List<LogisticsParser.Node> nodes = Arrays.asList(
            new LogisticsParser.Node("2026-12-21 15:00", "快件已签收，感谢使用顺丰速运"),
            new LogisticsParser.Node("2026-12-21 11:00", "正在派送中")
        );
        LogisticsParser.Parsed parsed = LogisticsParser.parse("SF1684920381920", "顺丰速运", nodes, true);
        assertEquals(LogisticsParser.State.PICKED_UP, parsed.state, "normal signed");
    }

    private static void testPromoRowsFiltered() {
        List<LogisticsParser.Node> nodes = Arrays.asList(
            new LogisticsParser.Node("", "点击领取新人礼包寄快递立减10元优惠券"),
            new LogisticsParser.Node("2026-12-21 08:20", "快件已离开【武汉分拨中心】，发往【深圳】")
        );
        LogisticsParser.Parsed parsed = LogisticsParser.parse("YT1234567890123", "", nodes, false);
        assertEquals(1, parsed.nodes.size(), "promo row filtered");
        assertEquals(LogisticsParser.State.IN_TRANSIT, parsed.state, "state from real node");
    }

    private static void testPhoneTailDetection() {
        assertEquals(true, LogisticsParser.needsPhoneTail("顺丰查件需验证收件人手机号后4位"), "phone tail prompt");
        assertEquals(false, LogisticsParser.needsPhoneTail("快件已到达深圳转运中心"), "normal text");
    }

    private static void testCourierPrefixFallback() {
        assertEquals("顺丰速运", LogisticsParser.guessCourierByPrefix("SF1234567890123"), "SF");
        assertEquals("圆通速递", LogisticsParser.guessCourierByPrefix("YT1234567890123"), "YT");
        assertEquals("极兔速递", LogisticsParser.guessCourierByPrefix("JT1234567890123"), "JT");
        assertEquals("京东物流", LogisticsParser.guessCourierByPrefix("JD0123456789012"), "JD");
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " expected=" + expected + " actual=" + actual);
        }
    }
}
