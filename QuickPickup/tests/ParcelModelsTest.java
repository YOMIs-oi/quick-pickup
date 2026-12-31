import com.fairycrane.handycode.LogisticsParser;
import com.fairycrane.handycode.ParcelModels;
import java.util.ArrayList;
import java.util.List;

public class ParcelModelsTest {
    public static void main(String[] args) {
        // 1. Non-mutating sort under active iteration (regression guard for ConcurrentModificationException)
        List<ParcelModels.TransitParcel> live = new ArrayList<>();
        ParcelModels.TransitParcel signed = new ParcelModels.TransitParcel("SF1", "顺丰速运", "", "");
        signed.state = LogisticsParser.State.PICKED_UP;
        signed.updatedAt = 3000L;

        ParcelModels.TransitParcel inTransit = new ParcelModels.TransitParcel("YT2", "圆通速递", "耳机", "");
        inTransit.state = LogisticsParser.State.IN_TRANSIT;
        inTransit.updatedAt = 2000L;

        ParcelModels.TransitParcel delivering = new ParcelModels.TransitParcel("JT3", "极兔速递", "", "");
        delivering.state = LogisticsParser.State.DELIVERING;
        delivering.updatedAt = 1000L;

        live.add(signed);
        live.add(inTransit);
        live.add(delivering);

        int visited = 0;
        for (ParcelModels.TransitParcel tp : live) {
            List<ParcelModels.TransitParcel> sorted = ParcelModels.sortedTransitParcels(live);
            require("JT3".equals(sorted.get(0).waybill), "delivering sorted first");
            require("YT2".equals(sorted.get(1).waybill), "in-transit sorted middle");
            require("SF1".equals(sorted.get(2).waybill), "picked-up sorted last");
            visited++;
        }
        require(visited == 3, "iterating live list must not throw ConcurrentModificationException");
        require("SF1".equals(live.get(0).waybill), "source list order preserved without mutation");

        // 2. Null-safety on state & displayTitle
        ParcelModels.TransitParcel empty = new ParcelModels.TransitParcel("JD4", "", "", null);
        empty.state = null;
        require(empty.safeState() == LogisticsParser.State.UNKNOWN, "null state falls back to UNKNOWN");
        require("快递包裹".equals(empty.displayTitle()), "default displayTitle");
        require("圆通速递 · 耳机".equals(inTransit.displayTitle()), "courier + note displayTitle");

        // 3. State parsing & platform names & case-insensitive lookups
        require(ParcelModels.parseTransitState("DELIVERING") == LogisticsParser.State.DELIVERING, "parse valid state");
        require(ParcelModels.parseTransitState("INVALID_XYZ") == LogisticsParser.State.UNKNOWN, "parse invalid state");
        require(ParcelModels.parseTransitState(null) == LogisticsParser.State.UNKNOWN, "parse null state");
        require("拼多多".equals(ParcelModels.platformDisplayName("pdd")), "pdd label");
        require("自动".equals(ParcelModels.platformDisplayName("auto")), "auto label");
        require("淘宝".equals(ParcelModels.platformDisplayName("taobao")), "taobao label");

        require(ParcelModels.findTransitParcel(live, "yt2") == inTransit, "case-insensitive transit lookup");
        require(ParcelModels.findTransitParcel(live, "MISSING") == null, "missing transit lookup");

        List<ParcelModels.ManualQuery> manuals = new ArrayList<>();
        ParcelModels.ManualQuery mq = new ParcelModels.ManualQuery("auto", "YT999", "", "", "", null, null);
        manuals.add(mq);
        require(ParcelModels.ManualQuery.STATUS_PENDING.equals(mq.status), "default manual status");
        require(ParcelModels.findManualQuery(manuals, "yt999") == mq, "case-insensitive manual lookup");

        // 4. Search filtering
        require(ParcelModels.matchesTransitFilter(inTransit, "耳机"), "filter by note");
        require(ParcelModels.matchesTransitFilter(inTransit, "yt2"), "filter by waybill");
        require(!ParcelModels.matchesTransitFilter(inTransit, "顺丰"), "non-matching filter");
        require(ParcelModels.matchesManualFilter(mq, "YT999"), "manual filter by waybill");

        // 5. Merge-safe backup import
        List<ParcelModels.ManualQuery> incomingManual = new ArrayList<>();
        ParcelModels.ManualQuery mqImport = new ParcelModels.ManualQuery("taobao", "YT999", "8-2-101", "东区驿站", "圆通", ParcelModels.ManualQuery.STATUS_FOUND, "");
        mqImport.note = "鼠标";
        incomingManual.add(mqImport);
        incomingManual.add(new ParcelModels.ManualQuery("pdd", "SF888", "123456", "南门柜", "顺丰", ParcelModels.ManualQuery.STATUS_FOUND, ""));
        int manualMerged = ParcelModels.mergeManualQueries(manuals, incomingManual);
        require(manualMerged == 2, "merged 1 update + 1 new manual query");
        require("8-2-101".equals(mq.code) && "鼠标".equals(mq.note), "existing manual upgraded with code and note");
        require(manuals.size() == 2, "manual count after merge");

        List<ParcelModels.TransitParcel> incomingTransit = new ArrayList<>();
        ParcelModels.TransitParcel ytNewer = new ParcelModels.TransitParcel("YT2", "圆通速递", "新备注不覆盖", "1234");
        ytNewer.state = LogisticsParser.State.DELIVERING;
        ytNewer.updatedAt = 5000L;
        ytNewer.nodes.add(new LogisticsParser.Node("2026-12-31 09:00", "派送中"));
        incomingTransit.add(ytNewer);
        incomingTransit.add(new ParcelModels.TransitParcel("JD777", "京东物流", "书本", ""));
        int transitMerged = ParcelModels.mergeTransitParcels(live, incomingTransit);
        require(transitMerged == 2, "merged 1 fresher update + 1 new transit parcel");
        require("耳机".equals(inTransit.note), "existing non-empty note preserved");
        require("1234".equals(inTransit.phone4), "empty phone4 filled from import");
        require(inTransit.state == LogisticsParser.State.DELIVERING, "fresher state imported");
        require(live.size() == 4, "transit count after merge");

        System.out.println("PASS: ParcelModels non-mutating sort, null-safety, filter, backup merge and lookups");
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
