package com.fairycrane.handycode;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Battery-friendly periodic background monitor using native Android JobScheduler.
 * Runs only when there is at least one active in-transit parcel and arrival notifications
 * are enabled; checks over fast HTTPS (zero WebView RAM) and fires a system notification on arrival.
 */
public final class TransitMonitorJobService extends JobService {
    private static final int JOB_ID = 7101;
    private static final long PERIOD_MS = 30L * 60_000L; // 30 minutes
    private static final long FLEX_MS = 10L * 60_000L;

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private Thread worker;

    static void syncSchedule(Context context) {
        if (context == null) return;
        Context appCtx = context.getApplicationContext();
        JobScheduler scheduler = (JobScheduler) appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) return;

        ParcelRepository repo = new ParcelRepository(appCtx);
        repo.loadAll();
        boolean hasActiveTransit = false;
        for (ParcelModels.TransitParcel tp : repo.transitParcels) {
            if (tp.safeState() != LogisticsParser.State.PICKED_UP) {
                hasActiveTransit = true;
                break;
            }
        }

        if (!hasActiveTransit || !ArrivalNotifier.isEnabled(appCtx)) {
            scheduler.cancel(JOB_ID);
            return;
        }
        if (scheduler.getPendingJob(JOB_ID) != null) return;

        ComponentName service = new ComponentName(appCtx, TransitMonitorJobService.class);
        JobInfo job = new JobInfo.Builder(JOB_ID, service)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(PERIOD_MS, FLEX_MS)
            .setRequiresBatteryNotLow(true)
            .build();
        try {
            scheduler.schedule(job);
        } catch (Exception ignored) {}
    }

    @Override public boolean onStartJob(final JobParameters params) {
        cancelled.set(false);
        final Context appCtx = getApplicationContext();
        worker = new Thread(() -> {
            try {
                ParcelRepository repo = new ParcelRepository(appCtx);
                repo.loadAll();
                int checked = 0;
                boolean transitChanged = false;
                boolean manualChanged = false;
                long now = System.currentTimeMillis();

                for (int i = repo.transitParcels.size() - 1; i >= 0 && checked < 6; i--) {
                    if (cancelled.get()) break;
                    ParcelModels.TransitParcel tp = repo.transitParcels.get(i);
                    if (tp.safeState() == LogisticsParser.State.PICKED_UP) continue;
                    if (tp.needsPhoneTail && tp.phone4.length() != 4) continue;
                    checked++;

                    LogisticsQueryManager.Result res = LogisticsQueryManager.fastHttpProbe(
                        tp.waybill, tp.phone4, tp.comCode);
                    if (cancelled.get() || res == null || !res.success || res.nodes.isEmpty()) continue;

                    tp.updatedAt = now;
                    if (!res.courier.isEmpty()) tp.courier = res.courier;
                    tp.state = res.state;
                    tp.nodes.clear();
                    tp.nodes.addAll(res.nodes);
                    transitChanged = true;

                    if (res.state == LogisticsParser.State.ARRIVED) {
                        repo.transitParcels.remove(i);
                        ParcelModels.ManualQuery existing = repo.findManualQuery(tp.waybill);
                        if (existing != null) repo.manualQueries.remove(existing);
                        String station = res.station.isEmpty() ? "物流已到站" : res.station;
                        StringBuilder detail = new StringBuilder();
                        if (!tp.courier.isEmpty()) detail.append(tp.courier);
                        if (!tp.note.isEmpty()) {
                            if (detail.length() > 0) detail.append(" · ");
                            detail.append(tp.note);
                        }
                        if (detail.length() > 0) detail.append(" · ");
                        detail.append("单号 ").append(tp.waybill);

                        boolean hasCode = res.pickupCode != null && !res.pickupCode.isEmpty();
                        ParcelModels.ManualQuery mq = new ParcelModels.ManualQuery(
                            "auto", tp.waybill,
                            hasCode ? res.pickupCode : "",
                            station, detail.toString(),
                            hasCode ? ParcelModels.ManualQuery.STATUS_FOUND : ParcelModels.ManualQuery.STATUS_PENDING,
                            hasCode ? "" : "包裹已到站，打开应用获取取件码");
                        mq.note = tp.note;
                        repo.manualQueries.add(0, mq);
                        manualChanged = true;

                        ArrivalNotifier.notifyArrival(appCtx, tp.waybill, tp.displayTitle(),
                            res.station, res.pickupCode);
                    }
                }
                if (transitChanged) repo.saveTransitParcels();
                if (manualChanged) {
                    repo.saveManualQueries();
                    PickupWidgetProvider.notifyManualArrived(appCtx, repo);
                }
                syncSchedule(appCtx);
            } catch (Exception ignored) {
            } finally {
                jobFinished(params, false);
            }
        }, "transit-monitor-job");
        worker.setDaemon(true);
        worker.start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        cancelled.set(true);
        if (worker != null) worker.interrupt();
        return false;
    }
}
