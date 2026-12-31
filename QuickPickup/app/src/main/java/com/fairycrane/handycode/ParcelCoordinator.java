package com.fairycrane.handycode;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;

/**
 * Orchestrates dashboard parcel state, background pickup/logistics query queues,
 * arrival auto-transfer, mark-picked-up + undo, live search filtering, and backup/restore.
 */
final class ParcelCoordinator {
    static final int TAB_PICKUP = 0;
    static final int TAB_TRANSIT = 1;
    private static final long TRANSIT_AUTO_REFRESH_COOLDOWN_MS = 15L * 60L * 1000L;
    private static final long UNDO_BANNER_TIMEOUT_MS = 6500L;

    interface Host {
        boolean isDark();
        int activeDashboardTab();
        void selectDashboardTab(int tab);
        boolean isTaobaoSignedIn();
        boolean isPddSignedIn();
        boolean anyPlatformSignedIn();
        boolean canUseTaobaoFallback();
        void setFullPageMode(boolean full);
        void openPlatformLogin(int tab);
        void scheduleParcelPoll(long delayMs);
        void scrollListToTop(boolean smooth);
        void launchExportBackup();
        void launchImportBackup();
        void launchBarcodeScanner(boolean defaultTransitMode);
        void requestNotificationPermissionIfNeeded();
        void updateTabBadgesAndSummary(int pickupCount, int transitCount, String summary);
        LinearLayout parcelListContainer();
    }

    private static final class UndoRecord {
        final String label;
        final String archivedKey;
        final ParcelModels.ManualQuery manual;
        final String prevManualStatus;
        final String prevManualCode;

        UndoRecord(String label, String archivedKey, ParcelModels.ManualQuery manual,
                String prevManualStatus, String prevManualCode) {
            this.label = label;
            this.archivedKey = archivedKey;
            this.manual = manual;
            this.prevManualStatus = prevManualStatus;
            this.prevManualCode = prevManualCode;
        }
    }

    private final Activity activity;
    private final Host host;
    private final ParcelRepository repo;
    private final ParcelCardRenderer renderer;
    private final WaybillQueryManager waybillQueryManager;
    private final LogisticsQueryManager logisticsQueryManager;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable clearUndoRunnable = this::clearUndoBanner;

    private LinearLayout searchRow;
    private EditText searchInput;
    private TextView searchClearBtn;
    private String searchQuery = "";
    private String parcelListSignature = "";
    private boolean initialLoadSettled;
    private boolean batchEnqueuing;
    private UndoRecord activeUndo;

    ParcelCoordinator(Activity activity, FrameLayout hiddenWebHost, Host host) {
        this.activity = activity;
        this.host = host;
        this.repo = new ParcelRepository(activity);
        this.repo.loadAll();
        this.renderer = new ParcelCardRenderer(activity, buildCardActions());
        this.waybillQueryManager = new WaybillQueryManager(activity, hiddenWebHost, new WaybillQueryManager.Listener() {
            @Override public void onProgress(String waybill, String platform, String statusText) {
                onWaybillQueryProgress(waybill, platform, statusText);
            }
            @Override public void onFinished(WaybillQueryManager.Result result) {
                onWaybillQueryResult(result);
            }
        });
        this.logisticsQueryManager = new LogisticsQueryManager(activity, hiddenWebHost, new LogisticsQueryManager.Listener() {
            @Override public void onProgress(String waybill, String statusText) {
                onLogisticsQueryProgress(waybill, statusText);
            }
            @Override public void onFinished(LogisticsQueryManager.Result result) {
                onLogisticsQueryResult(result);
            }
        });
    }

    void bindSearchViews(LinearLayout row, EditText input, TextView clearBtn) {
        this.searchRow = row;
        this.searchInput = input;
        this.searchClearBtn = clearBtn;
    }

    void setSearchQuery(String query) {
        String clean = query == null ? "" : query.trim();
        if (clean.equals(searchQuery)) return;
        searchQuery = clean;
        if (searchClearBtn != null) {
            searchClearBtn.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        }
        renderList();
    }

    void clearSearch() {
        searchQuery = "";
        if (searchInput != null && !searchInput.getText().toString().isEmpty()) {
            searchInput.setText("");
        }
        if (searchClearBtn != null) searchClearBtn.setVisibility(View.GONE);
    }

    void invalidateSignature() {
        parcelListSignature = "";
    }

    void markInitialLoadSettled() {
        if (initialLoadSettled) return;
        initialLoadSettled = true;
        renderList();
    }

    void clearPrewarm() {
        if (waybillQueryManager != null) waybillQueryManager.clearPrewarm();
    }

    void removePlatformSnapshot(String sourceKey) {
        repo.removePlatformSnapshot(sourceKey);
        parcelListSignature = "";
        renderList();
    }

    void submitParcelValue(String source, String value) {
        if (value == null) return;
        String text = value.trim();
        if (text.isEmpty() || "null".equals(text) || "undefined".equals(text)) return;
        try {
            submitParcelArray(source, new JSONArray(text));
        } catch (JSONException ignored) {}
    }

    void submitParcelArray(String source, JSONArray rows) {
        List<PickupEntry> entries = PickupEntry.fromJson(source, rows);
        repo.snapshots.put(source, entries);
        initialLoadSettled = true;
        reconcileTransitWithOfficial(entries);
        renderList();
    }

    private void reconcileTransitWithOfficial(List<PickupEntry> entries) {
        if (entries == null || entries.isEmpty() || repo.transitParcels.isEmpty()) return;
        boolean changed = false;
        String arrivedName = "";
        for (PickupEntry entry : entries) {
            if (entry.code.isEmpty() || entry.key == null || !entry.key.startsWith("waybill:")) continue;
            String wb = entry.key.substring("waybill:".length());
            ParcelModels.TransitParcel tp = repo.findTransitParcel(wb);
            if (tp != null) {
                logisticsQueryManager.cancel(tp.waybill);
                repo.transitParcels.remove(tp);
                repo.expandedTransitWaybills.remove(tp.waybill);
                arrivedName = tp.displayTitle();
                changed = true;
            }
        }
        if (changed) {
            repo.saveTransitParcels();
            parcelListSignature = "";
            if (!arrivedName.isEmpty()) {
                Toast.makeText(activity, arrivedName + " 已到站，已自动转入「待取包裹」", Toast.LENGTH_LONG).show();
            }
        }
    }

    void enqueueBatchRefresh() {
        boolean queuedAny = false;
        batchEnqueuing = true;
        try {
            List<ParcelModels.ManualQuery> manualBatch = new ArrayList<>();
            for (ParcelModels.ManualQuery q : new ArrayList<>(repo.manualQueries)) {
                if (q.code.isEmpty()
                        && !ParcelModels.ManualQuery.STATUS_QUERYING.equals(q.status)
                        && !ParcelModels.ManualQuery.STATUS_PICKED_UP.equals(q.status)
                        && !ParcelModels.ManualQuery.STATUS_PHONE_VERIFY.equals(q.status)) {
                    q.status = ParcelModels.ManualQuery.STATUS_QUERYING;
                    q.statusMessage = "正在重新后台查询取件码…";
                    manualBatch.add(q);
                }
            }
            for (ParcelModels.ManualQuery q : manualBatch) {
                waybillQueryManager.enqueue(q.platform, q.waybill, preferPddFirst());
                queuedAny = true;
            }

            List<ParcelModels.TransitParcel> transitBatch = new ArrayList<>();
            for (ParcelModels.TransitParcel tp : new ArrayList<>(repo.transitParcels)) {
                if (tp.querying || tp.safeState() == LogisticsParser.State.PICKED_UP) continue;
                if (tp.needsPhoneTail && tp.phone4.length() != 4) continue;
                tp.querying = true;
                tp.statusMessage = transitBatch.size() < 5 ? "正在高速刷新物流轨迹…" : "排队等待刷新物流…";
                transitBatch.add(tp);
            }
            for (ParcelModels.TransitParcel tp : transitBatch) {
                logisticsQueryManager.enqueue(tp.waybill, tp.phone4, tp.comCode, host.canUseTaobaoFallback());
                queuedAny = true;
            }
            if (!transitBatch.isEmpty()) {
                repo.markTransitAutoRefreshed(System.currentTimeMillis());
                if (host.activeDashboardTab() == TAB_TRANSIT) {
                    Toast.makeText(activity, "正在后台刷新 " + transitBatch.size() + " 个在途包裹…", Toast.LENGTH_SHORT).show();
                }
            }
        } finally {
            batchEnqueuing = false;
        }
        if (queuedAny) {
            parcelListSignature = "";
            renderList();
        }
    }

    void maybeAutoRefreshTransit() {
        if (repo.transitParcels.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - repo.lastTransitAutoRefreshAt < TRANSIT_AUTO_REFRESH_COOLDOWN_MS) return;
        List<ParcelModels.TransitParcel> batch = new ArrayList<>();
        for (ParcelModels.TransitParcel tp : new ArrayList<>(repo.transitParcels)) {
            if (tp.querying || tp.safeState() == LogisticsParser.State.PICKED_UP) continue;
            if (tp.needsPhoneTail && tp.phone4.length() != 4) continue;
            tp.querying = true;
            tp.statusMessage = batch.size() < 5 ? "正在静默刷新最新物流…" : "排队等待刷新物流…";
            batch.add(tp);
        }
        if (batch.isEmpty()) return;
        repo.markTransitAutoRefreshed(now);
        batchEnqueuing = true;
        try {
            for (ParcelModels.TransitParcel tp : batch) {
                logisticsQueryManager.enqueue(tp.waybill, tp.phone4, tp.comCode, host.canUseTaobaoFallback());
            }
        } finally {
            batchEnqueuing = false;
        }
        parcelListSignature = "";
        renderList();
    }

    void showAddWaybillDialog() {
        showAddWaybillDialog(host.activeDashboardTab() == TAB_TRANSIT, "");
    }

    void showAddWaybillDialog(boolean defaultTransitMode, String prefilledWaybill) {
        ParcelDialogs.showAddWaybillDialog(activity, host.isDark(), defaultTransitMode, prefilledWaybill,
            new ParcelDialogs.AddParcelHost() {
                @Override public PickupEntry findOfficialByWaybill(String waybill) {
                    return repo.findOfficialByWaybill(waybill);
                }
                @Override public void onPrewarmPickup(String platform) {
                    waybillQueryManager.prewarm(platform, preferPddFirst());
                }
                @Override public void onClearPrewarm() {
                    waybillQueryManager.clearPrewarm();
                }
                @Override public void onRequestScanBarcode(boolean transitMode) {
                    host.launchBarcodeScanner(transitMode);
                }
                @Override public void onExistingOfficialFound(PickupEntry entry) {
                    repo.unarchivePickupKey(entry.key);
                    host.selectDashboardTab(TAB_PICKUP);
                    parcelListSignature = "";
                    renderList();
                    Toast.makeText(activity, "该包裹已在待取列表中，取件码：" + entry.code, Toast.LENGTH_LONG).show();
                }
                @Override public void onSubmitLogistics(String waybill, String note, String phone4) {
                    startBackgroundLogisticsQuery(waybill, note, phone4);
                }
                @Override public void onSubmitPickup(String platform, String waybill) {
                    host.selectDashboardTab(TAB_PICKUP);
                    startBackgroundWaybillQuery(platform, waybill);
                }
            });
    }

    void showBackupDialog() {
        boolean enabled = ArrivalNotifier.isEnabled(activity);
        boolean granted = ArrivalNotifier.hasPermission(activity);
        ParcelDialogs.showBackupDialog(activity, host.isDark(),
            repo.manualQueries.size(), repo.transitParcels.size(), repo.archivedPickupKeys.size(),
            enabled, granted,
            () -> {
                if (enabled && !granted) {
                    host.requestNotificationPermissionIfNeeded();
                } else {
                    boolean next = !enabled;
                    ArrivalNotifier.setEnabled(activity, next);
                    if (next) host.requestNotificationPermissionIfNeeded();
                    Toast.makeText(activity, next ? "已开启后台到站通知（每30分钟静默检查）" : "已关闭后台到站通知", Toast.LENGTH_SHORT).show();
                }
            },
            host::launchExportBackup,
            host::launchImportBackup,
            () -> {
                repo.clearArchivedPickupKeys();
                parcelListSignature = "";
                renderList();
                Toast.makeText(activity, "已恢复全部隐藏的待取记录", Toast.LENGTH_SHORT).show();
            });
    }

    String exportBackupJson() {
        return repo.exportBackupJson();
    }

    void importBackupJson(String raw) {
        ParcelRepository.ImportResult res = repo.importBackupJson(raw);
        if (!res.valid) {
            Toast.makeText(activity, "备份文件格式无效，未做修改", Toast.LENGTH_LONG).show();
            return;
        }
        parcelListSignature = "";
        renderList();
        TransitMonitorJobService.syncSchedule(activity);
        Toast.makeText(activity,
            "恢复完成：合入查件记录 " + res.manualCount + " 条、在途物流 " + res.transitCount + " 条",
            Toast.LENGTH_LONG).show();
    }

    private boolean preferPddFirst() {
        return host.isPddSignedIn() && !host.isTaobaoSignedIn();
    }

    private void startBackgroundWaybillQuery(String platform, String waybill) {
        ParcelModels.ManualQuery existing = repo.findManualQuery(waybill);
        if (existing != null) repo.manualQueries.remove(existing);
        String initialStatus = "auto".equals(platform)
            ? "正在后台自动查询取件码…"
            : "正在后台通过" + ParcelModels.platformDisplayName(platform) + "查询取件码…";
        ParcelModels.ManualQuery item = new ParcelModels.ManualQuery(
            platform, waybill,
            existing != null ? existing.code : "",
            existing != null ? existing.station : "",
            existing != null ? existing.detail : "快递单号 " + waybill,
            ParcelModels.ManualQuery.STATUS_QUERYING, initialStatus);
        if (existing != null) item.note = existing.note;
        repo.unarchivePickupKey("waybill:" + waybill.toLowerCase(Locale.ROOT));
        repo.manualQueries.add(0, item);
        repo.saveManualQueries();
        parcelListSignature = "";
        renderList();
        host.scrollListToTop(true);
        waybillQueryManager.enqueue(platform, waybill, preferPddFirst());
    }

    private void onWaybillQueryProgress(String waybill, String platform, String statusText) {
        ParcelModels.ManualQuery item = repo.findManualQuery(waybill);
        if (item == null) return;
        item.status = ParcelModels.ManualQuery.STATUS_QUERYING;
        item.statusMessage = statusText;
        if (batchEnqueuing) return;
        parcelListSignature = "";
        renderList();
    }

    private void onWaybillQueryResult(WaybillQueryManager.Result result) {
        ParcelModels.ManualQuery item = repo.findManualQuery(result.waybill);
        if (item == null) return;
        if (result.success && !result.code.isEmpty()) {
            item.platform = result.platform.isEmpty() ? item.platform : result.platform;
            item.code = result.code;
            item.station = result.station;
            String baseDetail = result.detail.isEmpty() ? ("快递单号 " + result.waybill) : result.detail;
            item.detail = (!item.note.isEmpty() && !baseDetail.contains(item.note))
                ? (item.note + " · " + baseDetail) : baseDetail;
            item.status = ParcelModels.ManualQuery.STATUS_FOUND;
            item.statusMessage = "";
            ParcelModels.TransitParcel tracked = repo.findTransitParcel(result.waybill);
            if (tracked != null) {
                logisticsQueryManager.cancel(tracked.waybill);
                repo.transitParcels.remove(tracked);
                repo.expandedTransitWaybills.remove(tracked.waybill);
                repo.saveTransitParcels();
            }
            repo.saveManualQueries();
            parcelListSignature = "";
            renderList();
            Toast.makeText(activity, "已添加到列表 · 取件码：" + result.code, Toast.LENGTH_LONG).show();
            host.scheduleParcelPoll(900L);
            return;
        }
        if (result.problem == WaybillResultParser.Problem.LOGIN_REQUIRED) {
            item.status = ParcelModels.ManualQuery.STATUS_LOGIN_REQUIRED;
        } else if (result.problem == WaybillResultParser.Problem.CAPTCHA_REQUIRED) {
            item.status = ParcelModels.ManualQuery.STATUS_CAPTCHA_REQUIRED;
        } else if (result.problem == WaybillResultParser.Problem.PHONE_VERIFY_REQUIRED) {
            item.status = ParcelModels.ManualQuery.STATUS_PHONE_VERIFY;
        } else if (result.problem == WaybillResultParser.Problem.ALREADY_PICKED_UP) {
            item.code = "";
            item.status = ParcelModels.ManualQuery.STATUS_PICKED_UP;
            ParcelModels.TransitParcel tracked = repo.findTransitParcel(result.waybill);
            if (tracked != null) {
                logisticsQueryManager.cancel(tracked.waybill);
                tracked.querying = false;
                tracked.state = LogisticsParser.State.PICKED_UP;
                tracked.statusMessage = "";
                repo.saveTransitParcels();
            }
        } else if (result.problem == WaybillResultParser.Problem.IN_TRANSIT) {
            repo.manualQueries.remove(item);
            repo.saveManualQueries();
            parcelListSignature = "";
            startBackgroundLogisticsQuery(result.waybill, item.note, "");
            Toast.makeText(activity, "包裹暂未到站，已自动加入「在途物流」追踪轨迹", Toast.LENGTH_LONG).show();
            return;
        } else {
            item.status = ParcelModels.ManualQuery.STATUS_PENDING;
        }
        item.statusMessage = result.message.isEmpty() ? "暂未查到取件码，请稍后重试" : result.message;
        repo.saveManualQueries();
        parcelListSignature = "";
        renderList();
    }

    private void startBackgroundLogisticsQuery(String waybill, String note, String phone4) {
        String cleanWaybill = waybill.replaceAll("\\s+", "").replace("-", "").toUpperCase(Locale.ROOT);
        ParcelModels.TransitParcel existing = repo.findTransitParcel(cleanWaybill);
        ParcelModels.TransitParcel tp;
        if (existing != null) {
            repo.transitParcels.remove(existing);
            tp = existing;
            if (note != null && !note.isEmpty()) tp.note = note;
            if (phone4 != null && phone4.length() == 4) tp.phone4 = phone4;
        } else {
            String guessCourier = LogisticsParser.guessCourierByPrefix(cleanWaybill);
            tp = new ParcelModels.TransitParcel(cleanWaybill, guessCourier,
                note == null ? "" : note, phone4 == null ? "" : phone4);
        }
        tp.querying = true;
        tp.needsPhoneTail = false;
        tp.statusMessage = "正在后台查询物流轨迹…";
        repo.transitParcels.add(0, tp);
        repo.saveTransitParcels();
        TransitMonitorJobService.syncSchedule(activity);
        if (ArrivalNotifier.isEnabled(activity) && !ArrivalNotifier.hasPermission(activity)) {
            host.requestNotificationPermissionIfNeeded();
        }
        host.selectDashboardTab(TAB_TRANSIT);
        parcelListSignature = "";
        renderList();
        host.scrollListToTop(true);
        logisticsQueryManager.enqueue(cleanWaybill, tp.phone4, tp.comCode, host.canUseTaobaoFallback());
    }

    private void refreshSingleTransitParcel(ParcelModels.TransitParcel tp) {
        if (tp == null) return;
        tp.querying = true;
        tp.needsPhoneTail = false;
        tp.statusMessage = "正在高速刷新物流轨迹…";
        parcelListSignature = "";
        renderList();
        logisticsQueryManager.enqueue(tp.waybill, tp.phone4, tp.comCode, host.canUseTaobaoFallback());
    }

    private void onLogisticsQueryProgress(String waybill, String statusText) {
        ParcelModels.TransitParcel tp = repo.findTransitParcel(waybill);
        if (tp == null) return;
        tp.querying = true;
        tp.statusMessage = statusText;
        if (batchEnqueuing) return;
        parcelListSignature = "";
        renderList();
    }

    private void onLogisticsQueryResult(LogisticsQueryManager.Result result) {
        ParcelModels.TransitParcel tp = repo.findTransitParcel(result.waybill);
        if (tp == null) return;
        tp.querying = false;
        tp.updatedAt = System.currentTimeMillis();

        if (result.needsPhoneTail) {
            if (!result.courier.isEmpty()) tp.courier = result.courier;
            tp.needsPhoneTail = true;
            tp.statusMessage = result.message;
            repo.saveTransitParcels();
            parcelListSignature = "";
            renderList();
            return;
        }
        if (!result.success) {
            tp.needsPhoneTail = false;
            tp.statusMessage = result.message.isEmpty() ? "暂未查到物流轨迹，可稍后点刷新重试。" : result.message;
            repo.saveTransitParcels();
            parcelListSignature = "";
            renderList();
            return;
        }

        if (!result.courier.isEmpty()) tp.courier = result.courier;
        tp.state = result.state;
        tp.needsPhoneTail = false;
        tp.statusMessage = "";
        tp.nodes.clear();
        tp.nodes.addAll(result.nodes);

        if (result.state == LogisticsParser.State.ARRIVED) {
            transferArrivedParcelToPickup(tp, result.pickupCode, result.station);
            return;
        }
        repo.saveTransitParcels();
        if (result.state == LogisticsParser.State.PICKED_UP) {
            TransitMonitorJobService.syncSchedule(activity);
        }
        parcelListSignature = "";
        renderList();
    }

    private void transferArrivedParcelToPickup(ParcelModels.TransitParcel tp, String inlineCode, String inlineStation) {
        repo.transitParcels.remove(tp);
        repo.expandedTransitWaybills.remove(tp.waybill);
        repo.saveTransitParcels();
        TransitMonitorJobService.syncSchedule(activity);

        String titleLabel = tp.displayTitle();
        PickupEntry official = repo.findOfficialByWaybill(tp.waybill);
        if (official != null && !official.code.isEmpty()) {
            repo.unarchivePickupKey(official.key);
            parcelListSignature = "";
            renderList();
            Toast.makeText(activity, titleLabel + " 已到站！取件码：" + official.code, Toast.LENGTH_LONG).show();
            return;
        }

        ParcelModels.ManualQuery existing = repo.findManualQuery(tp.waybill);
        if (existing != null) repo.manualQueries.remove(existing);

        StringBuilder detail = new StringBuilder();
        if (!tp.courier.isEmpty()) detail.append(tp.courier);
        if (!tp.note.isEmpty()) {
            if (detail.length() > 0) detail.append(" · ");
            detail.append(tp.note);
        }
        if (detail.length() > 0) detail.append(" · ");
        detail.append("单号 ").append(tp.waybill);

        String station = inlineStation == null ? "" : inlineStation;
        String code = inlineCode == null ? "" : inlineCode;

        if (!code.isEmpty()) {
            ParcelModels.ManualQuery ready = new ParcelModels.ManualQuery("auto", tp.waybill, code,
                station.isEmpty() ? "物流已到站" : station,
                detail.toString(), ParcelModels.ManualQuery.STATUS_FOUND, "");
            ready.note = tp.note;
            repo.manualQueries.add(0, ready);
            repo.saveManualQueries();
            parcelListSignature = "";
            renderList();
            Toast.makeText(activity, titleLabel + " 已到站并转入待取包裹 · 取件码：" + code, Toast.LENGTH_LONG).show();
        } else {
            String msg = "包裹已到达" + (station.isEmpty() ? "站点" : ("【" + station + "】")) + "，正在后台获取取件码…";
            ParcelModels.ManualQuery pending = new ParcelModels.ManualQuery("auto", tp.waybill, "",
                station, detail.toString(), ParcelModels.ManualQuery.STATUS_QUERYING, msg);
            pending.note = tp.note;
            repo.manualQueries.add(0, pending);
            repo.saveManualQueries();
            parcelListSignature = "";
            renderList();
            waybillQueryManager.enqueue("auto", tp.waybill, preferPddFirst());
            Toast.makeText(activity, titleLabel + " 已到达站点，已自动转入「待取包裹」并查询取件码", Toast.LENGTH_LONG).show();
        }
        host.scheduleParcelPoll(800L);
    }

    private void markEntryPickedUp(PickupEntry entry, ParcelModels.ManualQuery manual) {
        if (entry == null) return;
        String prevStatus = manual != null ? manual.status : "";
        String prevCode = manual != null ? manual.code : "";
        if (manual != null) {
            manual.status = ParcelModels.ManualQuery.STATUS_PICKED_UP;
            manual.code = "";
            manual.statusMessage = "已手动标记取件";
            repo.saveManualQueries();
        }
        repo.archivePickupKey(entry.key, System.currentTimeMillis());
        String summary = "已标取件：" + (entry.code.isEmpty() ? entry.station : entry.code);
        activeUndo = new UndoRecord(summary, entry.key, manual, prevStatus, prevCode);
        uiHandler.removeCallbacks(clearUndoRunnable);
        uiHandler.postDelayed(clearUndoRunnable, UNDO_BANNER_TIMEOUT_MS);
        parcelListSignature = "";
        renderList();
    }

    private void undoPickedUp() {
        UndoRecord rec = activeUndo;
        if (rec == null) return;
        uiHandler.removeCallbacks(clearUndoRunnable);
        activeUndo = null;
        repo.unarchivePickupKey(rec.archivedKey);
        if (rec.manual != null) {
            rec.manual.status = rec.prevManualStatus.isEmpty() ? ParcelModels.ManualQuery.STATUS_FOUND : rec.prevManualStatus;
            rec.manual.code = rec.prevManualCode;
            rec.manual.statusMessage = "";
            repo.saveManualQueries();
        }
        parcelListSignature = "";
        renderList();
    }

    private void clearUndoBanner() {
        if (activeUndo == null) return;
        activeUndo = null;
        parcelListSignature = "";
        renderList();
    }

    private void copyToClipboard(String labelText, String value, String toastText) {
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && value != null && !value.isEmpty()) {
            cm.setPrimaryClip(ClipData.newPlainText(labelText, value));
            Toast.makeText(activity, toastText, Toast.LENGTH_SHORT).show();
        }
    }

    private ParcelCardRenderer.Actions buildCardActions() {
        return new ParcelCardRenderer.Actions() {
            @Override public ParcelModels.ManualQuery findManualQueryByEntry(PickupEntry entry) {
                return repo.findManualQueryByEntry(entry);
            }
            @Override public boolean isTaobaoSignedIn() { return host.isTaobaoSignedIn(); }
            @Override public boolean isPddSignedIn() { return host.isPddSignedIn(); }
            @Override public void onCopy(String l, String v, String t) { copyToClipboard(l, v, t); }
            @Override public void onShowBigCode(PickupEntry entry) {
                ParcelDialogs.showBigPickupCodeDialog(activity, host.isDark(), entry, ParcelCoordinator.this::copyToClipboard);
            }
            @Override public void onMarkPickedUp(PickupEntry entry, ParcelModels.ManualQuery manual) {
                markEntryPickedUp(entry, manual);
            }
            @Override public void onUndoPickedUp() { undoPickedUp(); }
            @Override public void onOpenBackupDialog() { showBackupDialog(); }
            @Override public void onOpenAddDialog() { showAddWaybillDialog(); }
            @Override public void onOpenFullLogin() { host.setFullPageMode(true); }
            @Override public void onOpenPlatformLogin(int tab) { host.openPlatformLogin(tab); }
            @Override public void onCancelManual(ParcelModels.ManualQuery query) {
                waybillQueryManager.cancel(query.waybill);
                if (query.code.isEmpty()) repo.manualQueries.remove(query);
                else { query.status = ParcelModels.ManualQuery.STATUS_FOUND; query.statusMessage = ""; }
                repo.saveManualQueries();
                parcelListSignature = "";
                renderList();
            }
            @Override public void onRetryManual(ParcelModels.ManualQuery query) {
                startBackgroundWaybillQuery(query.platform.isEmpty() ? "auto" : query.platform, query.waybill);
            }
            @Override public void onRemoveManual(String waybill) {
                ParcelDialogs.confirmRemoveManualWaybill(activity, waybill, () -> {
                    waybillQueryManager.cancel(waybill);
                    for (int i = repo.manualQueries.size() - 1; i >= 0; i--) {
                        if (repo.manualQueries.get(i).waybill.equalsIgnoreCase(waybill)) {
                            repo.manualQueries.remove(i);
                        }
                    }
                    repo.saveManualQueries();
                    parcelListSignature = "";
                    renderList();
                });
            }
            @Override public void onTrackManualLogistics(ParcelModels.ManualQuery query) {
                waybillQueryManager.cancel(query.waybill);
                repo.manualQueries.remove(query);
                repo.saveManualQueries();
                parcelListSignature = "";
                startBackgroundLogisticsQuery(query.waybill, query.note, "");
            }
            @Override public void onToggleTransitExpand(String waybill) {
                if (repo.expandedTransitWaybills.contains(waybill)) repo.expandedTransitWaybills.remove(waybill);
                else repo.expandedTransitWaybills.add(waybill);
                parcelListSignature = "";
                renderList();
            }
            @Override public void onCancelTransit(ParcelModels.TransitParcel tp) {
                logisticsQueryManager.cancel(tp.waybill);
                tp.querying = false;
                if (tp.nodes.isEmpty()) {
                    repo.transitParcels.remove(tp);
                    repo.expandedTransitWaybills.remove(tp.waybill);
                } else {
                    tp.statusMessage = "";
                }
                repo.saveTransitParcels();
                parcelListSignature = "";
                renderList();
            }
            @Override public void onRemoveTransit(ParcelModels.TransitParcel tp) {
                ParcelDialogs.confirmRemoveTransitParcel(activity, tp, () -> {
                    logisticsQueryManager.cancel(tp.waybill);
                    repo.transitParcels.remove(tp);
                    repo.expandedTransitWaybills.remove(tp.waybill);
                    repo.saveTransitParcels();
                    TransitMonitorJobService.syncSchedule(activity);
                    parcelListSignature = "";
                    renderList();
                });
            }
            @Override public void onClearSignedTransit() {
                boolean removed = false;
                for (int i = repo.transitParcels.size() - 1; i >= 0; i--) {
                    ParcelModels.TransitParcel tp = repo.transitParcels.get(i);
                    if (tp.safeState() == LogisticsParser.State.PICKED_UP) {
                        logisticsQueryManager.cancel(tp.waybill);
                        repo.expandedTransitWaybills.remove(tp.waybill);
                        repo.transitParcels.remove(i);
                        removed = true;
                    }
                }
                if (removed) {
                    repo.saveTransitParcels();
                    TransitMonitorJobService.syncSchedule(activity);
                    parcelListSignature = "";
                    renderList();
                    Toast.makeText(activity, "已清理全部已签收记录", Toast.LENGTH_SHORT).show();
                }
            }
            @Override public void onShowPhoneTail(ParcelModels.TransitParcel tp) {
                ParcelDialogs.showPhoneTailDialog(activity, host.isDark(), tp, p4 -> {
                    tp.phone4 = p4;
                    repo.saveTransitParcels();
                    refreshSingleTransitParcel(tp);
                });
            }
            @Override public void onQueryPickupFromTransit(ParcelModels.TransitParcel tp) {
                ParcelModels.ManualQuery existing = repo.findManualQuery(tp.waybill);
                if (existing != null) existing.note = tp.note;
                host.selectDashboardTab(TAB_PICKUP);
                startBackgroundWaybillQuery("auto", tp.waybill);
                ParcelModels.ManualQuery created = repo.findManualQuery(tp.waybill);
                if (created != null && !tp.note.isEmpty()) {
                    created.note = tp.note;
                    repo.saveManualQueries();
                }
            }
            @Override public void onRefreshSingleTransit(ParcelModels.TransitParcel tp) {
                refreshSingleTransitParcel(tp);
            }
            @Override public void onChangeCourier(ParcelModels.TransitParcel tp) {
                ParcelDialogs.showChangeCourierDialog(activity, tp, (code, name) -> {
                    tp.comCode = code;
                    tp.courier = code.isEmpty() ? LogisticsParser.guessCourierByPrefix(tp.waybill) : name;
                    repo.saveTransitParcels();
                    refreshSingleTransitParcel(tp);
                });
            }
            @Override public void onEditTransitNote(ParcelModels.TransitParcel tp) {
                ParcelDialogs.showEditTransitNoteDialog(activity, host.isDark(), tp, note -> {
                    tp.note = note;
                    repo.saveTransitParcels();
                    parcelListSignature = "";
                    renderList();
                });
            }
        };
    }

    void renderList() {
        LinearLayout container = host.parcelListContainer();
        if (container == null) return;
        int activeTab = host.activeDashboardTab();
        List<PickupEntry> allMerged = repo.mergedParcels();
        Set<String> activeKeys = new HashSet<>();
        for (PickupEntry e : allMerged) activeKeys.add(e.key);

        List<ParcelModels.ManualQuery> allQuerying = new ArrayList<>();
        List<ParcelModels.ManualQuery> allPending = new ArrayList<>();
        for (ParcelModels.ManualQuery q : repo.manualQueries) {
            if (ParcelModels.ManualQuery.STATUS_QUERYING.equals(q.status)) {
                allQuerying.add(q);
            } else if (q.code.isEmpty()
                    && !ParcelModels.ManualQuery.STATUS_PICKED_UP.equals(q.status)
                    && !activeKeys.contains("waybill:" + q.waybill.toLowerCase(Locale.ROOT))) {
                allPending.add(q);
            }
        }

        int pickupVisible = allMerged.size() + allQuerying.size() + allPending.size();
        int transitVisible = repo.transitParcels.size();
        int transitQueryingCount = 0;
        for (ParcelModels.TransitParcel tp : repo.transitParcels) {
            if (tp.querying) transitQueryingCount++;
        }

        String summary;
        if (activeTab == TAB_PICKUP) {
            if (!allQuerying.isEmpty()) summary = "正在后台查询 " + allQuerying.size() + " 个包裹取件码…";
            else if (!allMerged.isEmpty()) summary = "四平台自动聚合 · 点按卡片复制取件码";
            else summary = "四平台自动聚合 · 同单去重";
        } else {
            if (transitQueryingCount > 0) summary = "正在后台刷新 " + transitQueryingCount + " 条物流轨迹…";
            else if (transitVisible > 0) summary = "点击卡片展开完整轨迹 · 到站自动转入待取包裹";
            else summary = "记录在途快递 · 到站自动转入待取包裹";
        }
        host.updateTabBadgesAndSummary(pickupVisible, transitVisible, summary);

        // Auto-reveal search filter bar when active tab has >= 4 items or a filter is active
        int activeTotal = activeTab == TAB_PICKUP ? pickupVisible : transitVisible;
        if (searchRow != null) {
            boolean showSearch = activeTotal >= 4 || !searchQuery.isEmpty();
            searchRow.setVisibility(showSearch ? View.VISIBLE : View.GONE);
        }

        // Apply live search filter on display snapshots only (never mutating repository)
        List<PickupEntry> filteredMerged = allMerged;
        List<ParcelModels.ManualQuery> filteredQuerying = allQuerying;
        List<ParcelModels.ManualQuery> filteredPending = allPending;
        List<ParcelModels.TransitParcel> displayTransit = activeTab == TAB_TRANSIT
            ? repo.sortedTransitParcels()
            : Collections.emptyList();

        if (!searchQuery.isEmpty()) {
            if (activeTab == TAB_PICKUP) {
                filteredMerged = new ArrayList<>();
                for (PickupEntry e : allMerged) {
                    if (ParcelModels.matchesQuery(searchQuery, e.station, e.code, e.detail, e.sourceLabel(), e.key)) {
                        filteredMerged.add(e);
                    }
                }
                filteredQuerying = new ArrayList<>();
                for (ParcelModels.ManualQuery q : allQuerying) {
                    if (ParcelModels.matchesManualFilter(q, searchQuery)) filteredQuerying.add(q);
                }
                filteredPending = new ArrayList<>();
                for (ParcelModels.ManualQuery q : allPending) {
                    if (ParcelModels.matchesManualFilter(q, searchQuery)) filteredPending.add(q);
                }
            } else {
                List<ParcelModels.TransitParcel> ft = new ArrayList<>();
                for (ParcelModels.TransitParcel tp : displayTransit) {
                    if (ParcelModels.matchesTransitFilter(tp, searchQuery)) ft.add(tp);
                }
                displayTransit = ft;
            }
        }

        boolean dark = host.isDark();
        String undoText = activeUndo == null ? "" : activeUndo.label;
        String signature = renderer.buildSignature(dark, activeTab, TAB_PICKUP,
            repo.snapshots.isEmpty(), initialLoadSettled, host.anyPlatformSignedIn(),
            searchQuery, undoText,
            filteredMerged, filteredQuerying, filteredPending, displayTransit, repo.expandedTransitWaybills);
        int activeTransitCount = 0;
        for (ParcelModels.TransitParcel tp : repo.transitParcels) {
            if (tp != null && tp.safeState() != LogisticsParser.State.PICKED_UP) activeTransitCount++;
        }
        PickupWidgetProvider.updateFromParcels(activity, allMerged, activeTransitCount);
        if (signature.equals(parcelListSignature)) return;
        parcelListSignature = signature;

        if (activeTab == TAB_PICKUP) {
            renderer.populatePickupTab(container, dark, host.anyPlatformSignedIn(),
                repo.snapshots.isEmpty() && !initialLoadSettled, searchQuery, undoText,
                filteredMerged, filteredQuerying, filteredPending);
        } else {
            renderer.populateTransitTab(container, dark, searchQuery, displayTransit, repo.expandedTransitWaybills);
        }
    }

    void pause() {
        waybillQueryManager.pause();
        logisticsQueryManager.pause();
    }

    void resume() {
        // Reload local records only when idle so in-flight querying state is never clobbered.
        if (!waybillQueryManager.isBusy() && !logisticsQueryManager.isBusy()) {
            repo.loadAll();
            parcelListSignature = "";
            renderList();
        }
        waybillQueryManager.resume();
        logisticsQueryManager.resume();
        TransitMonitorJobService.syncSchedule(activity);
    }

    void destroy() {
        uiHandler.removeCallbacks(clearUndoRunnable);
        waybillQueryManager.destroy();
        logisticsQueryManager.destroy();
    }
}
