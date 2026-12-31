package com.fairycrane.handycode;

import android.animation.LayoutTransition;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure read-only UI renderer for dashboard pickup cards, station headers,
 * in-transit timeline cards, and empty states. Never mutates repository lists.
 */
final class ParcelCardRenderer {
    interface Actions {
        ParcelModels.ManualQuery findManualQueryByEntry(PickupEntry entry);
        boolean isTaobaoSignedIn();
        boolean isPddSignedIn();
        void onCopy(String label, String value, String toast);
        void onShowBigCode(PickupEntry entry);
        void onMarkPickedUp(PickupEntry entry, ParcelModels.ManualQuery manual);
        void onUndoPickedUp();
        void onOpenBackupDialog();
        void onOpenAddDialog();
        void onOpenFullLogin();
        void onOpenPlatformLogin(int tab);
        void onCancelManual(ParcelModels.ManualQuery query);
        void onRetryManual(ParcelModels.ManualQuery query);
        void onRemoveManual(String waybill);
        void onTrackManualLogistics(ParcelModels.ManualQuery query);
        void onToggleTransitExpand(String waybill);
        void onCancelTransit(ParcelModels.TransitParcel tp);
        void onRemoveTransit(ParcelModels.TransitParcel tp);
        void onClearSignedTransit();
        void onShowPhoneTail(ParcelModels.TransitParcel tp);
        void onQueryPickupFromTransit(ParcelModels.TransitParcel tp);
        void onRefreshSingleTransit(ParcelModels.TransitParcel tp);
        void onChangeCourier(ParcelModels.TransitParcel tp);
        void onEditTransitNote(ParcelModels.TransitParcel tp);
    }

    static final int TAB_TAOBAO = 1;
    static final int TAB_PDD = 2;
    static final int TAB_JD = 3;

    private final Context context;
    private final Actions actions;

    ParcelCardRenderer(Context context, Actions actions) {
        this.context = context;
        this.actions = actions;
    }

    String buildSignature(boolean dark, int activeTab, int pickupTabId,
            boolean snapshotsEmpty, boolean initialLoadSettled, boolean anySignedIn,
            String searchQuery, String undoBannerText,
            List<PickupEntry> merged, List<ParcelModels.ManualQuery> querying,
            List<ParcelModels.ManualQuery> pending, List<ParcelModels.TransitParcel> displayTransit,
            Set<String> expandedWaybills) {
        StringBuilder signature = new StringBuilder(dark ? "dark:" : "light:");
        signature.append("tab=").append(activeTab).append('|')
            .append(snapshotsEmpty).append('|')
            .append(initialLoadSettled).append('|')
            .append(anySignedIn).append('|')
            .append(searchQuery == null ? "" : searchQuery).append('|')
            .append(undoBannerText == null ? "" : undoBannerText).append('|');
        if (activeTab == pickupTabId) {
            for (ParcelModels.ManualQuery q : querying) {
                signature.append("Q:").append(q.waybill).append('\u0001').append(q.platform)
                    .append('\u0001').append(q.statusMessage).append('\u0002');
            }
            for (PickupEntry entry : merged) {
                signature.append("E:").append(entry.key).append('\u0001').append(entry.code).append('\u0001')
                    .append(entry.station).append('\u0001').append(entry.detail).append('\u0001')
                    .append(entry.sourceLabel()).append('\u0002');
            }
            for (ParcelModels.ManualQuery q : pending) {
                signature.append("P:").append(q.waybill).append('\u0001').append(q.platform)
                    .append('\u0001').append(q.status).append('\u0001').append(q.statusMessage).append('\u0002');
            }
        } else {
            for (ParcelModels.TransitParcel tp : displayTransit) {
                LogisticsParser.State st = tp.safeState();
                signature.append("T:").append(tp.waybill).append('\u0001').append(tp.courier)
                    .append('\u0001').append(tp.note).append('\u0001').append(st.name())
                    .append('\u0001').append(tp.querying).append('\u0001').append(tp.needsPhoneTail)
                    .append('\u0001').append(tp.statusMessage).append('\u0001').append(tp.nodes.size())
                    .append('\u0001').append(tp.nodes.isEmpty() ? "" : tp.nodes.get(0).text)
                    .append('\u0001').append(expandedWaybills.contains(tp.waybill)).append('\u0002');
            }
        }
        return signature.toString();
    }

    private static final class RowTag {
        final String key;
        final String sig;

        RowTag(String key, String sig) {
            this.key = key;
            this.sig = sig;
        }
    }

    private interface ViewFactory {
        View create();
    }

    private static final class ItemSpec {
        final String key;
        final String sig;
        final LinearLayout.LayoutParams lp;
        final ViewFactory factory;

        ItemSpec(String key, String sig, LinearLayout.LayoutParams lp, ViewFactory factory) {
            this.key = key;
            this.sig = sig;
            this.lp = lp;
            this.factory = factory;
        }
    }

    private void reconcileRows(LinearLayout container, List<ItemSpec> rawDesired) {
        // Deduplicate keys defensively so duplicate prefs entries can never cause IllegalStateException.
        List<ItemSpec> desired = new ArrayList<>(rawDesired.size());
        java.util.Set<String> desiredKeys = new java.util.HashSet<>(rawDesired.size());
        for (ItemSpec spec : rawDesired) {
            if (desiredKeys.add(spec.key)) desired.add(spec);
        }

        if (container.getLayoutTransition() == null) {
            LayoutTransition lt = new LayoutTransition();
            lt.setDuration(140L);
            lt.disableTransitionType(LayoutTransition.DISAPPEARING);
            lt.disableTransitionType(LayoutTransition.CHANGE_APPEARING);
            lt.disableTransitionType(LayoutTransition.CHANGE_DISAPPEARING);
            container.setLayoutTransition(lt);
        }
        Map<String, View> existingByKey = new LinkedHashMap<>();
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            Object tag = child.getTag();
            if (tag instanceof RowTag) {
                existingByKey.put(((RowTag) tag).key, child);
            }
        }

        // Remove stale views synchronously (DISAPPEARING is disabled so views detach immediately)
        for (int i = container.getChildCount() - 1; i >= 0; i--) {
            View child = container.getChildAt(i);
            Object tag = child.getTag();
            if (!(tag instanceof RowTag) || !desiredKeys.contains(((RowTag) tag).key)) {
                container.removeViewAt(i);
            }
        }

        // Insert or update in exact desired order, reusing unchanged views in place without flicker
        for (int idx = 0; idx < desired.size(); idx++) {
            ItemSpec spec = desired.get(idx);
            View existing = existingByKey.get(spec.key);
            boolean reusable = existing != null && existing.getTag() instanceof RowTag
                && spec.sig.equals(((RowTag) existing.getTag()).sig);
            View currentAtIdx = idx < container.getChildCount() ? container.getChildAt(idx) : null;
            if (reusable) {
                if (currentAtIdx != existing) {
                    LayoutTransition saved = container.getLayoutTransition();
                    container.setLayoutTransition(null);
                    if (existing.getParent() == container) container.removeView(existing);
                    container.addView(existing, Math.min(idx, container.getChildCount()), spec.lp);
                    container.setLayoutTransition(saved);
                }
            } else {
                if (existing != null && existing.getParent() == container) {
                    container.removeView(existing);
                }
                View fresh = spec.factory.create();
                fresh.setTag(new RowTag(spec.key, spec.sig));
                container.addView(fresh, Math.min(idx, container.getChildCount()), spec.lp);
            }
        }
    }

    private LinearLayout.LayoutParams cardMarginLp(int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(bottomDp);
        return lp;
    }

    void populatePickupTab(LinearLayout container, boolean dark, boolean anySigned, boolean stillLoading,
            String searchQuery, String undoBannerText,
            List<PickupEntry> merged, List<ParcelModels.ManualQuery> querying,
            List<ParcelModels.ManualQuery> pending) {
        List<ItemSpec> items = new ArrayList<>();
        String themeKey = dark ? "D" : "L";

        if (undoBannerText != null && !undoBannerText.isEmpty()) {
            items.add(new ItemSpec("undo", themeKey + "|" + undoBannerText, cardMarginLp(10),
                () -> buildUndoBanner(undoBannerText, dark)));
        }
        boolean hasFilter = searchQuery != null && !searchQuery.trim().isEmpty();
        int pickupVisible = merged.size() + querying.size() + pending.size();
        if (pickupVisible == 0) {
            if (hasFilter) {
                String qText = searchQuery.trim();
                items.add(new ItemSpec("empty-filter", themeKey + "|" + qText, new LinearLayout.LayoutParams(-1, -2),
                    () -> buildFilteredEmptyState(qText, dark)));
            } else {
                items.add(new ItemSpec("empty-pickup", themeKey + "|" + anySigned + "|" + stillLoading,
                    new LinearLayout.LayoutParams(-1, -2),
                    () -> buildEmptyParcelState(dark, anySigned, stillLoading)));
            }
        } else {
            for (ParcelModels.ManualQuery q : querying) {
                String sig = themeKey + "|" + q.waybill + "|" + q.statusMessage;
                items.add(new ItemSpec("q:" + q.waybill, sig, cardMarginLp(10),
                    () -> queryingParcelCard(q, dark)));
            }
            if (merged.size() >= 2) {
                LinkedHashMap<String, List<PickupEntry>> groups = new LinkedHashMap<>();
                for (PickupEntry entry : merged) {
                    String groupKey = entry.station.isEmpty() ? "其他待取包裹" : entry.station;
                    List<PickupEntry> bucket = groups.get(groupKey);
                    if (bucket == null) {
                        bucket = new ArrayList<>();
                        groups.put(groupKey, bucket);
                    }
                    bucket.add(entry);
                }
                boolean firstGroup = true;
                for (Map.Entry<String, List<PickupEntry>> g : groups.entrySet()) {
                    final String gKey = g.getKey();
                    final int gSize = g.getValue().size();
                    final boolean isFirst = firstGroup;
                    firstGroup = false;
                    items.add(new ItemSpec("hdr:" + gKey, themeKey + "|" + gSize + "|" + isFirst,
                        new LinearLayout.LayoutParams(-1, -2),
                        () -> buildStationGroupHeader(gKey, gSize, dark, isFirst)));
                    for (PickupEntry entry : g.getValue()) {
                        items.add(pickupCardSpec(entry, dark, themeKey));
                    }
                }
            } else {
                for (PickupEntry entry : merged) {
                    items.add(pickupCardSpec(entry, dark, themeKey));
                }
            }
            for (ParcelModels.ManualQuery q : pending) {
                String sig = themeKey + "|" + q.waybill + "|" + q.status + "|" + q.statusMessage;
                items.add(new ItemSpec("p:" + q.waybill, sig, cardMarginLp(10),
                    () -> wrapPendingCard(q, dark)));
            }
        }
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(-1, -2);
        footLp.topMargin = dp(2);
        items.add(new ItemSpec("foot-pickup", themeKey, footLp, () -> {
            TextView footnote = label("跨平台同单自动去重 · 左滑卡片可快速操作 · 账号管理请点「完整页面」",
                11, AppTheme.muted(dark), false);
            footnote.setGravity(Gravity.CENTER);
            footnote.setLineSpacing(dp(2), 1f);
            footnote.setPadding(dp(8), dp(6), dp(8), dp(4));
            return footnote;
        }));
        items.add(new ItemSpec("backup-pill", themeKey, new LinearLayout.LayoutParams(-1, -2),
            () -> buildBackupFooterPill(dark)));

        reconcileRows(container, items);
    }

    private ItemSpec pickupCardSpec(PickupEntry entry, boolean dark, String themeKey) {
        String sourceText = entry.sourceLabel();
        String sig = themeKey + "|" + entry.key + "|" + entry.code + "|" + entry.station + "|" + entry.detail + "|" + sourceText;
        return new ItemSpec("e:" + entry.key, sig, cardMarginLp(10), () -> {
            LinearLayout card = parcelCard(entry, dark);
            ParcelModels.ManualQuery manual = sourceText.contains("手动查询")
                ? actions.findManualQueryByEntry(entry) : null;
            if (!entry.code.isEmpty()) {
                int doneGreen = dark ? 0xff16a34a : 0xff15803d;
                int delRed = dark ? 0xffdc2626 : 0xffb91c1c;
                if (manual != null) {
                    return new SwipeActionRow(context, card, dark,
                        "已取", doneGreen, () -> actions.onMarkPickedUp(entry, manual),
                        "删除", delRed, () -> actions.onRemoveManual(manual.waybill));
                }
                return new SwipeActionRow(context, card, dark,
                    "已取", doneGreen, () -> actions.onMarkPickedUp(entry, null),
                    null, 0, null);
            }
            return card;
        });
    }

    private View wrapPendingCard(ParcelModels.ManualQuery q, boolean dark) {
        LinearLayout card = pendingParcelCard(q, dark);
        int delRed = dark ? 0xffdc2626 : 0xffb91c1c;
        return new SwipeActionRow(context, card, dark,
            "删除", delRed, () -> actions.onRemoveManual(q.waybill),
            null, 0, null);
    }

    void populateTransitTab(LinearLayout container, boolean dark, String searchQuery,
            List<ParcelModels.TransitParcel> displayTransit, Set<String> expandedWaybills) {
        List<ItemSpec> items = new ArrayList<>();
        String themeKey = dark ? "D" : "L";
        boolean hasFilter = searchQuery != null && !searchQuery.trim().isEmpty();
        if (displayTransit.isEmpty()) {
            if (hasFilter) {
                String qText = searchQuery.trim();
                items.add(new ItemSpec("empty-filter-t", themeKey + "|" + qText, new LinearLayout.LayoutParams(-1, -2),
                    () -> buildFilteredEmptyState(qText, dark)));
            } else {
                items.add(new ItemSpec("empty-transit", themeKey, new LinearLayout.LayoutParams(-1, -2),
                    () -> buildEmptyTransitState(dark)));
            }
        } else {
            int pickedUpCount = 0;
            long nowMs = System.currentTimeMillis();
            for (ParcelModels.TransitParcel tp : displayTransit) {
                if (tp.safeState() == LogisticsParser.State.PICKED_UP) pickedUpCount++;
                final boolean expanded = expandedWaybills.contains(tp.waybill);
                String topText = tp.nodes.isEmpty() ? "" : tp.nodes.get(0).text;
                String stall = (!tp.querying && !tp.nodes.isEmpty())
                    ? LogisticsParser.formatStalledLabel(tp.safeState(), tp.nodes.get(0).time, nowMs) : "";
                String sig = themeKey + "|" + tp.courier + "|" + tp.note + "|" + tp.safeState().name()
                    + "|" + tp.querying + "|" + tp.needsPhoneTail + "|" + tp.statusMessage
                    + "|" + tp.nodes.size() + "|" + topText + "|" + expanded + "|" + stall + "|" + (tp.updatedAt / 60000L);
                items.add(new ItemSpec("t:" + tp.waybill, sig, cardMarginLp(10), () -> {
                    LinearLayout card = transitParcelCard(tp, dark, expanded);
                    if (tp.querying) return card;
                    int refBlue = dark ? 0xff2563eb : 0xff1d4ed8;
                    int delRed = dark ? 0xffdc2626 : 0xffb91c1c;
                    if (tp.safeState() == LogisticsParser.State.PICKED_UP) {
                        return new SwipeActionRow(context, card, dark,
                            "删除", delRed, () -> actions.onRemoveTransit(tp),
                            null, 0, null);
                    }
                    return new SwipeActionRow(context, card, dark,
                        "刷新", refBlue, () -> actions.onRefreshSingleTransit(tp),
                        "删除", delRed, () -> actions.onRemoveTransit(tp));
                }));
            }
            if (pickedUpCount > 0) {
                final int count = pickedUpCount;
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
                clp.gravity = Gravity.CENTER_HORIZONTAL;
                clp.topMargin = dp(2);
                clp.bottomMargin = dp(4);
                items.add(new ItemSpec("clear-signed", themeKey + "|" + count, clp, () -> {
                    TextView clearSigned = label("清理已签收记录 (" + count + ")", 12, AppTheme.muted(dark), true);
                    clearSigned.setGravity(Gravity.CENTER);
                    clearSigned.setPadding(dp(14), dp(8), dp(14), dp(8));
                    clearSigned.setBackground(ripplePill(AppTheme.surface(dark), AppTheme.border(dark), 16, dark));
                    clearSigned.setOnClickListener(v -> actions.onClearSignedTransit());
                    return clearSigned;
                }));
            }
        }
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(-1, -2);
        footLp.topMargin = dp(2);
        items.add(new ItemSpec("foot-transit", themeKey, footLp, () -> {
            TextView footnote = label("左滑卡片可快速刷新/删除 · 派送中优先置顶 · 到站自动移入「待取包裹」",
                11, AppTheme.muted(dark), false);
            footnote.setGravity(Gravity.CENTER);
            footnote.setLineSpacing(dp(2), 1f);
            footnote.setPadding(dp(8), dp(6), dp(8), dp(4));
            return footnote;
        }));
        items.add(new ItemSpec("backup-pill-t", themeKey, new LinearLayout.LayoutParams(-1, -2),
            () -> buildBackupFooterPill(dark)));

        reconcileRows(container, items);
    }

    private LinearLayout buildUndoBanner(String text, boolean dark) {
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(9), dp(10), dp(9));
        GradientDrawable bg = background(AppTheme.surface(dark), 14);
        bg.setStroke(dp(1), AppTheme.accentBorder(dark));
        bar.setBackground(bg);

        TextView msg = label(text, 12, AppTheme.ink(dark), false);
        msg.setSingleLine(true);
        msg.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(msg, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView undo = label("撤销", 12, Color.WHITE, true);
        undo.setGravity(Gravity.CENTER);
        undo.setPadding(dp(12), dp(4), dp(12), dp(4));
        undo.setBackground(rippleFilled(AppTheme.ACCENT, 12));
        undo.setOnClickListener(v -> actions.onUndoPickedUp());
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(-2, -2);
        uLp.setMarginStart(dp(8));
        bar.addView(undo, uLp);
        return bar;
    }

    private LinearLayout buildFilteredEmptyState(String query, boolean dark) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(20), dp(22), dp(20), dp(20));
        GradientDrawable shape = background(AppTheme.surface(dark), 18);
        shape.setStroke(dp(1), AppTheme.border(dark));
        card.setBackground(shape);
        TextView title = label("未找到匹配「" + query + "」的包裹", 14, AppTheme.ink(dark), true);
        title.setGravity(Gravity.CENTER);
        card.addView(title);
        TextView hint = label("可尝试按驿站名、取件码、备注或快递单号后几位搜索", 12, AppTheme.muted(dark), false);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, -2);
        hLp.topMargin = dp(6);
        card.addView(hint, hLp);
        return card;
    }

    private LinearLayout buildBackupFooterPill(boolean dark) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(2), 0, dp(8));

        TextView backupBtn = label("本地数据备份 / 恢复", 11, AppTheme.muted(dark), true);
        backupBtn.setGravity(Gravity.CENTER);
        backupBtn.setPadding(dp(12), dp(5), dp(12), dp(5));
        backupBtn.setBackground(ripplePill(AppTheme.surface(dark), AppTheme.border(dark), 12, dark));
        backupBtn.setOnClickListener(v -> actions.onOpenBackupDialog());
        row.addView(backupBtn);
        return row;
    }

    private LinearLayout buildStationGroupHeader(String stationName, int count, boolean dark, boolean first) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), first ? dp(2) : dp(8), dp(4), dp(6));

        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_station);
        icon.setColorFilter(AppTheme.accentText(dark));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        iconLp.setMarginEnd(dp(6));
        row.addView(icon, iconLp);

        TextView name = label(stationName, 12, AppTheme.ink(dark), true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView countPill = label(count + " 件", 10, AppTheme.muted(dark), true);
        countPill.setPadding(dp(7), dp(2), dp(7), dp(2));
        countPill.setBackground(background(AppTheme.elevated(dark), 9));
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(-2, -2);
        countLp.setMarginStart(dp(6));
        row.addView(countPill, countLp);
        return row;
    }

    private LinearLayout buildEmptyTransitState(boolean dark) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(20), dp(24), dp(20), dp(22));
        GradientDrawable shape = background(AppTheme.surface(dark), 20);
        shape.setStroke(dp(1), AppTheme.border(dark));
        card.setBackground(shape);
        card.setElevation(dark ? 0f : dp(1));

        int transitBlue = AppTheme.transitAccent(LogisticsParser.State.IN_TRANSIT, dark);
        FrameLayout iconBadge = new FrameLayout(context);
        iconBadge.setBackground(background(AppTheme.softTint(transitBlue, dark), 24));
        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_station);
        icon.setColorFilter(transitBlue);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp(24), dp(24));
        iconLp.gravity = Gravity.CENTER;
        iconBadge.addView(icon, iconLp);
        card.addView(iconBadge, new LinearLayout.LayoutParams(dp(48), dp(48)));

        TextView title = label("暂无在途追踪快递", 15, AppTheme.ink(dark), true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1, -2);
        titleLp.topMargin = dp(12);
        card.addView(title, titleLp);

        TextView note = label("输入快递单号即可在后台查询实时物流轨迹，\n包裹到达驿站或快递柜后会自动转入「待取包裹」。",
            12, AppTheme.muted(dark), false);
        note.setGravity(Gravity.CENTER);
        note.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(6);
        card.addView(note, noteLp);

        TextView addBtn = label("＋ 添加快递追踪", 13, Color.WHITE, true);
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setPadding(dp(18), 0, dp(18), 0);
        addBtn.setBackground(rippleFilled(AppTheme.ACCENT, 18));
        addBtn.setOnClickListener(v -> actions.onOpenAddDialog());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-2, dp(36));
        btnLp.topMargin = dp(16);
        card.addView(addBtn, btnLp);
        return card;
    }

    private LinearLayout transitParcelCard(ParcelModels.TransitParcel tp, boolean dark, boolean expanded) {
        LogisticsParser.State stState = tp.safeState();
        int accent;
        String badgeText;
        if (tp.querying) {
            accent = AppTheme.sourceAccent("查询中", dark);
            badgeText = "刷新中";
        } else if (tp.needsPhoneTail) {
            accent = AppTheme.accentText(dark);
            badgeText = "需手机后4位";
        } else {
            accent = AppTheme.transitAccent(stState, dark);
            badgeText = stState.label;
        }

        LinearLayout card = cardShell(dark, accent);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        card.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label(tp.displayTitle(), 14, AppTheme.ink(dark), true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView badge = label(badgeText, 10, accent, true);
        badge.setSingleLine(true);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(background(AppTheme.softTint(accent, dark), 10));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.setMarginStart(dp(8));
        top.addView(badge, badgeLp);

        // >48h stalled logistics warning pill
        if (!tp.querying && !tp.nodes.isEmpty()) {
            String stallLabel = LogisticsParser.formatStalledLabel(
                stState, tp.nodes.get(0).time, System.currentTimeMillis());
            if (!stallLabel.isEmpty()) {
                int warnColor = dark ? 0xfffbbf24 : 0xffd97706;
                TextView stallBadge = label(stallLabel, 10, warnColor, true);
                stallBadge.setSingleLine(true);
                stallBadge.setPadding(dp(7), dp(3), dp(7), dp(3));
                stallBadge.setBackground(background(AppTheme.softTint(warnColor, dark), 10));
                LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-2, -2);
                stLp.setMarginStart(dp(5));
                top.addView(stallBadge, stLp);
            }
        }
        body.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout metaRow = new LinearLayout(context);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(-1, -2);
        metaLp.topMargin = dp(4);
        String latestTime = tp.nodes.isEmpty() ? "" : tp.nodes.get(0).time;
        String relUpdate = LogisticsParser.formatRelativeTime(tp.updatedAt, System.currentTimeMillis());
        String timeTag = !latestTime.isEmpty() ? latestTime : relUpdate;
        String metaText = "单号 " + tp.waybill
            + (timeTag.isEmpty() ? "" : (" · " + timeTag))
            + (!latestTime.isEmpty() && !relUpdate.isEmpty() ? (" (" + relUpdate + ")") : "");
        TextView meta = label(metaText, 11, AppTheme.muted(dark), false);
        meta.setFontFeatureSettings("tnum");
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        metaRow.addView(meta, new LinearLayout.LayoutParams(0, -2, 1f));

        if (!tp.querying && !tp.nodes.isEmpty()) {
            TextView chevron = label(expanded ? "收起 ▴" : ("轨迹(" + tp.nodes.size() + ") ▾"),
                11, accent, true);
            chevron.setSingleLine(true);
            LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(-2, -2);
            chevLp.setMarginStart(dp(6));
            metaRow.addView(chevron, chevLp);
        }
        body.addView(metaRow, metaLp);

        if (tp.querying) {
            LinearLayout statusRow = new LinearLayout(context);
            statusRow.setOrientation(LinearLayout.HORIZONTAL);
            statusRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(-1, -2);
            srLp.topMargin = dp(9);

            ProgressBar spinner = new ProgressBar(context, null, android.R.attr.progressBarStyleSmall);
            spinner.setIndeterminate(true);
            spinner.setIndeterminateTintList(ColorStateList.valueOf(accent));
            LinearLayout.LayoutParams spinLp = new LinearLayout.LayoutParams(dp(16), dp(16));
            spinLp.setMarginEnd(dp(8));
            statusRow.addView(spinner, spinLp);

            TextView st = label(tp.statusMessage.isEmpty() ? "正在后台查询物流…" : tp.statusMessage,
                12, AppTheme.muted(dark), false);
            st.setMaxLines(2);
            statusRow.addView(st, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView cancelBtn = label("取消", 11, AppTheme.muted(dark), true);
            cancelBtn.setGravity(Gravity.CENTER);
            cancelBtn.setPadding(dp(9), 0, dp(9), 0);
            cancelBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 13, dark));
            cancelBtn.setOnClickListener(v -> actions.onCancelTransit(tp));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, dp(26));
            cLp.setMarginStart(dp(8));
            statusRow.addView(cancelBtn, cLp);
            body.addView(statusRow, srLp);
        } else if (!expanded) {
            String summaryText = !tp.nodes.isEmpty()
                ? tp.nodes.get(0).text
                : (tp.statusMessage.isEmpty() ? "暂未获取到轨迹，点卡片或「刷新」重试" : tp.statusMessage);
            TextView latest = label(summaryText, 12,
                tp.nodes.isEmpty() ? AppTheme.muted(dark) : AppTheme.ink(dark), false);
            latest.setLineSpacing(dp(2), 1f);
            latest.setMaxLines(2);
            latest.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-1, -2);
            lLp.topMargin = dp(7);
            body.addView(latest, lLp);

            if (tp.needsPhoneTail || tp.nodes.isEmpty()) {
                body.addView(buildTransitActionsRow(tp, dark, accent), UiStyle.marginTopLp(context, 9));
            }
        } else {
            if (!tp.statusMessage.isEmpty()) {
                TextView notice = label(tp.statusMessage, 12, AppTheme.accentText(dark), false);
                notice.setLineSpacing(dp(2), 1f);
                body.addView(notice, UiStyle.marginTopLp(context, 7));
            }

            View divider = new View(context);
            divider.setBackgroundColor(AppTheme.divider(dark));
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, dp(1));
            divLp.topMargin = dp(9);
            divLp.bottomMargin = dp(9);
            body.addView(divider, divLp);

            int maxNodes = Math.min(25, tp.nodes.size());
            for (int i = 0; i < maxNodes; i++) {
                LogisticsParser.Node node = tp.nodes.get(i);
                boolean isFirst = (i == 0);
                boolean isLast = (i == maxNodes - 1);

                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setBaselineAligned(false);

                LinearLayout rail = new LinearLayout(context);
                rail.setOrientation(LinearLayout.VERTICAL);
                rail.setGravity(Gravity.CENTER_HORIZONTAL);
                int dotSize = isFirst ? dp(8) : dp(6);
                View dot = new View(context);
                dot.setBackground(background(isFirst ? accent : AppTheme.border(dark), 6));
                LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dotSize, dotSize);
                dotLp.topMargin = dp(4);
                rail.addView(dot, dotLp);
                if (!isLast) {
                    View line = new View(context);
                    line.setBackgroundColor(AppTheme.divider(dark));
                    LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(dp(1), 0, 1f);
                    lineLp.topMargin = dp(3);
                    rail.addView(line, lineLp);
                }
                row.addView(rail, new LinearLayout.LayoutParams(dp(16), -1));

                LinearLayout col = new LinearLayout(context);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(6), 0, 0, isLast ? dp(2) : dp(10));
                TextView desc = label(node.text, 12, isFirst ? AppTheme.ink(dark) : AppTheme.muted(dark), isFirst);
                desc.setLineSpacing(dp(2), 1f);
                col.addView(desc, new LinearLayout.LayoutParams(-1, -2));
                if (!node.time.isEmpty()) {
                    TextView tm = label(node.time, 10, AppTheme.muted(dark), false);
                    tm.setFontFeatureSettings("tnum");
                    LinearLayout.LayoutParams tmLp = new LinearLayout.LayoutParams(-1, -2);
                    tmLp.topMargin = dp(2);
                    col.addView(tm, tmLp);
                }
                row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                body.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            body.addView(buildTransitActionsRow(tp, dark, accent), UiStyle.marginTopLp(context, 6));
        }

        if (!tp.querying) {
            card.setClickable(true);
            card.setOnClickListener(v -> actions.onToggleTransitExpand(tp.waybill));
        }
        card.setOnLongClickListener(v -> {
            actions.onRemoveTransit(tp);
            return true;
        });
        return card;
    }

    private HorizontalScrollView buildTransitActionsRow(ParcelModels.TransitParcel tp, boolean dark, int accent) {
        HorizontalScrollView scroller = new HorizontalScrollView(context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroller.setFillViewport(true);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);

        if (tp.needsPhoneTail) {
            TextView tailBtn = label("填手机后4位", 11, Color.WHITE, true);
            tailBtn.setGravity(Gravity.CENTER);
            tailBtn.setPadding(dp(10), 0, dp(10), 0);
            tailBtn.setBackground(rippleFilled(AppTheme.ACCENT, 13));
            tailBtn.setOnClickListener(v -> actions.onShowPhoneTail(tp));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(28));
            lp.setMarginEnd(dp(6));
            row.addView(tailBtn, lp);
        }

        if (tp.safeState() != LogisticsParser.State.PICKED_UP) {
            TextView codeBtn = label("查取件码", 11, AppTheme.accentText(dark), true);
            codeBtn.setGravity(Gravity.CENTER);
            codeBtn.setPadding(dp(9), 0, dp(9), 0);
            codeBtn.setBackground(ripplePill(AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 13, dark));
            codeBtn.setOnClickListener(v -> actions.onQueryPickupFromTransit(tp));
            LinearLayout.LayoutParams cdLp = new LinearLayout.LayoutParams(-2, dp(28));
            cdLp.setMarginEnd(dp(6));
            row.addView(codeBtn, cdLp);

            TextView refBtn = label("刷新", 11, accent, true);
            refBtn.setGravity(Gravity.CENTER);
            refBtn.setPadding(dp(9), 0, dp(9), 0);
            refBtn.setBackground(ripplePill(AppTheme.softTint(accent, dark), AppTheme.border(dark), 13, dark));
            refBtn.setOnClickListener(v -> actions.onRefreshSingleTransit(tp));
            LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(-2, dp(28));
            rfLp.setMarginEnd(dp(6));
            row.addView(refBtn, rfLp);

            TextView comBtn = label("换快递", 11, AppTheme.muted(dark), true);
            comBtn.setGravity(Gravity.CENTER);
            comBtn.setPadding(dp(9), 0, dp(9), 0);
            comBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 13, dark));
            comBtn.setOnClickListener(v -> actions.onChangeCourier(tp));
            LinearLayout.LayoutParams cmLp = new LinearLayout.LayoutParams(-2, dp(28));
            cmLp.setMarginEnd(dp(6));
            row.addView(comBtn, cmLp);
        }

        TextView noteBtn = label("备注", 11, AppTheme.muted(dark), true);
        noteBtn.setGravity(Gravity.CENTER);
        noteBtn.setPadding(dp(9), 0, dp(9), 0);
        noteBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 13, dark));
        noteBtn.setOnClickListener(v -> actions.onEditTransitNote(tp));
        LinearLayout.LayoutParams ntLp = new LinearLayout.LayoutParams(-2, dp(28));
        ntLp.setMarginEnd(dp(6));
        row.addView(noteBtn, ntLp);

        TextView copyBtn = label("复制单号", 11, AppTheme.muted(dark), true);
        copyBtn.setGravity(Gravity.CENTER);
        copyBtn.setPadding(dp(9), 0, dp(9), 0);
        copyBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 13, dark));
        copyBtn.setOnClickListener(v -> actions.onCopy("快递单号", tp.waybill, "已复制单号：" + tp.waybill));
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(-2, dp(28));
        cpLp.setMarginEnd(dp(6));
        row.addView(copyBtn, cpLp);

        TextView delBtn = label("删除", 11, AppTheme.muted(dark), true);
        delBtn.setGravity(Gravity.CENTER);
        delBtn.setPadding(dp(9), 0, dp(9), 0);
        delBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 13, dark));
        delBtn.setOnClickListener(v -> actions.onRemoveTransit(tp));
        row.addView(delBtn, new LinearLayout.LayoutParams(-2, dp(28)));

        scroller.addView(row, new FrameLayout.LayoutParams(-2, -2));
        return scroller;
    }

    private LinearLayout buildEmptyParcelState(boolean dark, boolean anySigned, boolean stillLoading) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(20), dp(24), dp(20), dp(22));
        GradientDrawable shape = background(AppTheme.surface(dark), 20);
        shape.setStroke(dp(1), AppTheme.border(dark));
        card.setBackground(shape);
        card.setElevation(dark ? 0f : dp(1));

        FrameLayout iconBadge = new FrameLayout(context);
        iconBadge.setBackground(background(AppTheme.accentSoft(dark), 24));
        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_station);
        icon.setColorFilter(AppTheme.ACCENT);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp(24), dp(24));
        iconLp.gravity = Gravity.CENTER;
        iconBadge.addView(icon, iconLp);
        card.addView(iconBadge, new LinearLayout.LayoutParams(dp(48), dp(48)));

        String heading;
        String desc;
        if (stillLoading) {
            heading = "正在同步各平台待取包裹…";
            desc = "稍等片刻即可自动汇总，也可以直接按快递单号后台查件。";
        } else if (!anySigned) {
            heading = "登录平台自动同步待取包裹";
            desc = "在「完整页面」登录淘宝、拼多多或京东后，到站取件码会自动汇总到这里。";
        } else {
            heading = "暂无待取包裹";
            desc = "包裹到站后会自动显示在这里，也可点「＋ 添加」直接按单号查件。";
        }

        TextView title = label(heading, 15, AppTheme.ink(dark), true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1, -2);
        titleLp.topMargin = dp(12);
        card.addView(title, titleLp);

        TextView note = label(desc, 12, AppTheme.muted(dark), false);
        note.setGravity(Gravity.CENTER);
        note.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(6);
        card.addView(note, noteLp);

        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams actionRowLp = new LinearLayout.LayoutParams(-2, -2);
        actionRowLp.topMargin = dp(16);

        if (!anySigned) {
            TextView loginBtn = label("去登录", 13, Color.WHITE, true);
            loginBtn.setGravity(Gravity.CENTER);
            loginBtn.setPadding(dp(18), 0, dp(18), 0);
            loginBtn.setBackground(rippleFilled(AppTheme.ACCENT, 18));
            loginBtn.setOnClickListener(v -> actions.onOpenFullLogin());
            LinearLayout.LayoutParams loginLp = new LinearLayout.LayoutParams(-2, dp(36));
            loginLp.setMarginEnd(dp(10));
            actionRow.addView(loginBtn, loginLp);
        }

        TextView addBtn = label("＋ 按单号添加", 13, AppTheme.accentText(dark), true);
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setPadding(dp(16), 0, dp(16), 0);
        addBtn.setBackground(ripplePill(AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 18, dark));
        addBtn.setOnClickListener(v -> actions.onOpenAddDialog());
        actionRow.addView(addBtn, new LinearLayout.LayoutParams(-2, dp(36)));

        card.addView(actionRow, actionRowLp);
        return card;
    }

    private LinearLayout cardShell(boolean dark, int accentColor) {
        LinearLayout outer = new LinearLayout(context);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setBaselineAligned(false);
        outer.setGravity(Gravity.FILL_VERTICAL);
        GradientDrawable shape = background(AppTheme.surface(dark), 18);
        shape.setStroke(dp(1), AppTheme.border(dark));
        outer.setBackground(shape);
        outer.setElevation(dark ? 0f : dp(1));
        outer.setPadding(dp(10), dp(12), dp(14), dp(12));

        View strip = new View(context);
        strip.setMinimumHeight(dp(40));
        strip.setBackground(background(accentColor, 3));
        LinearLayout.LayoutParams stripLp = new LinearLayout.LayoutParams(dp(4), -1);
        stripLp.setMarginEnd(dp(11));
        stripLp.topMargin = dp(2);
        stripLp.bottomMargin = dp(2);
        outer.addView(strip, stripLp);
        return outer;
    }

    private LinearLayout queryingParcelCard(ParcelModels.ManualQuery query, boolean dark) {
        int accent = AppTheme.sourceAccent("查询中", dark);
        LinearLayout card = cardShell(dark, accent);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        card.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView wb = label("单号 " + query.waybill, 14, AppTheme.ink(dark), true);
        wb.setFontFeatureSettings("tnum");
        wb.setSingleLine(true);
        wb.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        top.addView(wb, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView badge = label("后台查询中", 10, accent, true);
        badge.setSingleLine(true);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(background(AppTheme.sourceSoftBg("查询中", dark), 10));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.setMarginStart(dp(8));
        top.addView(badge, badgeLp);
        body.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout statusRow = new LinearLayout(context);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams statusRowLp = new LinearLayout.LayoutParams(-1, -2);
        statusRowLp.topMargin = dp(10);

        ProgressBar spinner = new ProgressBar(context, null, android.R.attr.progressBarStyleSmall);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(accent));
        LinearLayout.LayoutParams spinLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        spinLp.setMarginEnd(dp(8));
        statusRow.addView(spinner, spinLp);

        TextView statusText = label(
            query.statusMessage.isEmpty() ? "正在后台查询取件码…" : query.statusMessage,
            12, AppTheme.muted(dark), false);
        statusText.setMaxLines(2);
        statusRow.addView(statusText, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView cancelBtn = label("取消", 12, AppTheme.muted(dark), true);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setPadding(dp(10), 0, dp(10), 0);
        cancelBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 14, dark));
        cancelBtn.setOnClickListener(v -> actions.onCancelManual(query));
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-2, dp(28));
        cancelLp.setMarginStart(dp(8));
        statusRow.addView(cancelBtn, cancelLp);

        body.addView(statusRow, statusRowLp);
        return card;
    }

    private LinearLayout pendingParcelCard(ParcelModels.ManualQuery query, boolean dark) {
        boolean needLogin = ParcelModels.ManualQuery.STATUS_LOGIN_REQUIRED.equals(query.status);
        boolean inTransit = ParcelModels.ManualQuery.STATUS_IN_TRANSIT.equals(query.status);
        boolean pickedUp = ParcelModels.ManualQuery.STATUS_PICKED_UP.equals(query.status);
        boolean needPhoneVerify = ParcelModels.ManualQuery.STATUS_PHONE_VERIFY.equals(query.status);
        int accent;
        int badgeBg;
        if (pickedUp) {
            accent = dark ? 0xff4ade80 : 0xff15803d;
            badgeBg = dark ? 0x264ade80 : 0x1615803d;
        } else if (inTransit) {
            accent = AppTheme.sourceAccent("查询中", dark);
            badgeBg = AppTheme.sourceSoftBg("查询中", dark);
        } else {
            accent = AppTheme.accentText(dark);
            badgeBg = AppTheme.accentSoft(dark);
        }
        LinearLayout card = cardShell(dark, accent);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        card.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView wb = label("单号 " + query.waybill, 14, AppTheme.ink(dark), true);
        wb.setFontFeatureSettings("tnum");
        wb.setSingleLine(true);
        wb.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        top.addView(wb, new LinearLayout.LayoutParams(0, -2, 1f));

        String badgeLabel;
        if (pickedUp) badgeLabel = "已取件";
        else if (needLogin) badgeLabel = "需登录查询";
        else if (inTransit) badgeLabel = "包裹未到站";
        else if (needPhoneVerify) badgeLabel = "需核验尾号";
        else badgeLabel = "暂未查到";
        TextView badge = label(badgeLabel, 10, accent, true);
        badge.setSingleLine(true);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(background(badgeBg, 10));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.setMarginStart(dp(8));
        top.addView(badge, badgeLp);
        body.addView(top, new LinearLayout.LayoutParams(-1, -2));

        TextView msg = label(
            query.statusMessage.isEmpty() ? "暂未查到取件码（可能未到站）" : query.statusMessage,
            12, AppTheme.muted(dark), false);
        msg.setLineSpacing(dp(2), 1f);
        msg.setMaxLines(3);
        LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(-1, -2);
        msgLp.topMargin = dp(6);
        body.addView(msg, msgLp);

        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, -2);
        actionsLp.topMargin = dp(10);

        if (needLogin || needPhoneVerify) {
            TextView actionBtn = label(needPhoneVerify ? "去核验" : "去登录", 12, Color.WHITE, true);
            actionBtn.setGravity(Gravity.CENTER);
            actionBtn.setPadding(dp(12), 0, dp(12), 0);
            actionBtn.setBackground(rippleFilled(AppTheme.ACCENT, 14));
            actionBtn.setOnClickListener(v -> {
                int targetTab = "pdd".equals(query.platform) ? TAB_PDD
                    : ("taobao".equals(query.platform) ? TAB_TAOBAO
                        : (actions.isTaobaoSignedIn() && !actions.isPddSignedIn() ? TAB_PDD : TAB_TAOBAO));
                actions.onOpenPlatformLogin(targetTab);
            });
            LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(-2, dp(30));
            actionLp.setMarginEnd(dp(8));
            actionRow.addView(actionBtn, actionLp);
        }

        if (!pickedUp) {
            if (!needLogin && !needPhoneVerify) {
                int transitBlue = AppTheme.transitAccent(LogisticsParser.State.IN_TRANSIT, dark);
                TextView trackBtn = label("查物流", 12, transitBlue, true);
                trackBtn.setGravity(Gravity.CENTER);
                trackBtn.setPadding(dp(11), 0, dp(11), 0);
                trackBtn.setBackground(ripplePill(AppTheme.softTint(transitBlue, dark), AppTheme.border(dark), 14, dark));
                trackBtn.setOnClickListener(v -> actions.onTrackManualLogistics(query));
                LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(-2, dp(30));
                trLp.setMarginEnd(dp(8));
                actionRow.addView(trackBtn, trLp);
            }

            TextView retryBtn = label("重新查询", 12, AppTheme.accentText(dark), true);
            retryBtn.setGravity(Gravity.CENTER);
            retryBtn.setPadding(dp(12), 0, dp(12), 0);
            retryBtn.setBackground(ripplePill(AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 14, dark));
            retryBtn.setOnClickListener(v -> actions.onRetryManual(query));
            LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, dp(30));
            retryLp.setMarginEnd(dp(8));
            actionRow.addView(retryBtn, retryLp);
        }

        TextView delBtn = label("删除", 12, AppTheme.muted(dark), true);
        delBtn.setGravity(Gravity.CENTER);
        delBtn.setPadding(dp(10), 0, dp(10), 0);
        delBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 14, dark));
        delBtn.setOnClickListener(v -> actions.onRemoveManual(query.waybill));
        actionRow.addView(delBtn, new LinearLayout.LayoutParams(-2, dp(30)));

        body.addView(actionRow, actionsLp);
        card.setOnLongClickListener(v -> {
            actions.onRemoveManual(query.waybill);
            return true;
        });
        return card;
    }

    private LinearLayout parcelCard(PickupEntry entry, boolean dark) {
        String sourceText = entry.sourceLabel();
        int accent = AppTheme.sourceAccent(sourceText, dark);
        LinearLayout card = cardShell(dark, accent);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        card.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView station = label(entry.station.isEmpty() ? "待取包裹" : entry.station, 13, AppTheme.ink(dark), true);
        station.setMaxLines(2);
        station.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams stationLp = new LinearLayout.LayoutParams(0, -2, 1f);
        stationLp.rightMargin = dp(8);
        top.addView(station, stationLp);

        TextView badge = label(sourceText, 10, accent, true);
        badge.setSingleLine(true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(background(AppTheme.sourceSoftBg(sourceText, dark), 10));
        badge.setContentDescription("来源平台：" + sourceText);
        top.addView(badge, new LinearLayout.LayoutParams(-2, -2));
        body.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout codeRow = new LinearLayout(context);
        codeRow.setOrientation(LinearLayout.HORIZONTAL);
        codeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams codeRowLp = new LinearLayout.LayoutParams(-1, -2);
        codeRowLp.topMargin = dp(8);

        TextView code = label(entry.code.isEmpty() ? "官方页面暂无取件码" : entry.code,
            entry.code.isEmpty() ? 15 : 26, AppTheme.ink(dark), true);
        code.setFontFeatureSettings("tnum");
        if (!entry.code.isEmpty()) code.setLetterSpacing(0.03f);
        codeRow.addView(code, new LinearLayout.LayoutParams(0, -2, 1f));

        ParcelModels.ManualQuery manual = sourceText.contains("手动查询")
            ? actions.findManualQueryByEntry(entry) : null;

        if (!entry.code.isEmpty()) {
            TextView showBtn = label("出示", 11, accent, true);
            showBtn.setGravity(Gravity.CENTER);
            showBtn.setPadding(dp(9), 0, dp(9), 0);
            showBtn.setBackground(ripplePill(AppTheme.sourceSoftBg(sourceText, dark), AppTheme.border(dark), 13, dark));
            showBtn.setOnClickListener(v -> actions.onShowBigCode(entry));
            LinearLayout.LayoutParams showLp = new LinearLayout.LayoutParams(-2, dp(26));
            showLp.setMarginStart(dp(5));
            codeRow.addView(showBtn, showLp);

            TextView copyBtn = label("复制", 11, AppTheme.muted(dark), true);
            copyBtn.setGravity(Gravity.CENTER);
            copyBtn.setPadding(dp(9), 0, dp(9), 0);
            copyBtn.setBackground(ripplePill(AppTheme.elevated(dark), AppTheme.border(dark), 13, dark));
            copyBtn.setOnClickListener(v -> actions.onCopy("取件码", entry.code, "已复制取件码：" + entry.code));
            LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(-2, dp(26));
            copyLp.setMarginStart(dp(5));
            codeRow.addView(copyBtn, copyLp);

            int doneGreen = dark ? 0xff4ade80 : 0xff16a34a;
            TextView doneBtn = label("已取", 11, doneGreen, true);
            doneBtn.setGravity(Gravity.CENTER);
            doneBtn.setPadding(dp(9), 0, dp(9), 0);
            doneBtn.setBackground(ripplePill(AppTheme.softTint(doneGreen, dark), AppTheme.border(dark), 13, dark));
            doneBtn.setContentDescription("标记该包裹已取件并移出待取列表");
            doneBtn.setOnClickListener(v -> actions.onMarkPickedUp(entry, manual));
            LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(-2, dp(26));
            doneLp.setMarginStart(dp(5));
            codeRow.addView(doneBtn, doneLp);
        } else if (sourceText.contains("京东")) {
            TextView jdViewBtn = label("查看 ›", 11, accent, true);
            jdViewBtn.setGravity(Gravity.CENTER);
            jdViewBtn.setPadding(dp(10), 0, dp(10), 0);
            jdViewBtn.setBackground(ripplePill(AppTheme.sourceSoftBg(sourceText, dark), AppTheme.border(dark), 13, dark));
            jdViewBtn.setOnClickListener(v -> actions.onOpenPlatformLogin(TAB_JD));
            LinearLayout.LayoutParams jdLp = new LinearLayout.LayoutParams(-2, dp(26));
            jdLp.setMarginStart(dp(8));
            codeRow.addView(jdViewBtn, jdLp);
        }
        body.addView(codeRow, codeRowLp);

        if (!entry.detail.isEmpty() || manual != null) {
            LinearLayout footer = new LinearLayout(context);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(-1, -2);
            footerLp.topMargin = dp(6);

            if (!entry.detail.isEmpty()) {
                TextView detail = label(entry.detail, 12, AppTheme.muted(dark), false);
                detail.setMaxLines(3);
                detail.setEllipsize(TextUtils.TruncateAt.END);
                detail.setLineSpacing(dp(2), 1f);
                footer.addView(detail, new LinearLayout.LayoutParams(0, -2, 1f));
            } else {
                footer.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1f));
            }

            if (manual != null) {
                TextView recheck = label("重查", 11, AppTheme.accentText(dark), true);
                recheck.setPadding(dp(6), dp(2), dp(6), dp(2));
                recheck.setOnClickListener(v -> actions.onRetryManual(manual));
                LinearLayout.LayoutParams recheckLp = new LinearLayout.LayoutParams(-2, -2);
                recheckLp.setMarginStart(dp(6));
                footer.addView(recheck, recheckLp);

                TextView remove = label("删除", 11, AppTheme.muted(dark), false);
                remove.setPadding(dp(6), dp(2), dp(2), dp(2));
                remove.setOnClickListener(v -> actions.onRemoveManual(manual.waybill));
                LinearLayout.LayoutParams removeLp = new LinearLayout.LayoutParams(-2, -2);
                removeLp.setMarginStart(dp(4));
                footer.addView(remove, removeLp);
            }
            body.addView(footer, footerLp);
        }

        if (!entry.code.isEmpty()) {
            card.setClickable(true);
            card.setOnClickListener(v -> actions.onCopy("取件码", entry.code, "已复制取件码：" + entry.code));
        } else if (sourceText.contains("京东")) {
            card.setClickable(true);
            card.setOnClickListener(v -> actions.onOpenPlatformLogin(TAB_JD));
        }
        card.setContentDescription((entry.station.isEmpty() ? "" : entry.station + "，")
            + (entry.code.isEmpty() ? "暂无取件码" : "取件码 " + entry.code)
            + "，来源 " + sourceText);
        if (manual != null) {
            card.setOnLongClickListener(v -> {
                actions.onRemoveManual(manual.waybill);
                return true;
            });
        }
        return card;
    }

    private int dp(int value) { return UiStyle.dp(context, value); }
    private TextView label(String text, int sizeSp, int color, boolean bold) {
        return UiStyle.label(context, text, sizeSp, color, bold);
    }
    private GradientDrawable background(int fill, int radiusDp) {
        return UiStyle.background(context, fill, radiusDp);
    }
    private android.graphics.drawable.Drawable ripplePill(int fill, int stroke, int radiusDp, boolean dark) {
        return UiStyle.ripplePill(context, fill, stroke, radiusDp, dark);
    }
    private android.graphics.drawable.Drawable rippleFilled(int fill, int radiusDp) {
        return UiStyle.rippleFilled(context, fill, radiusDp);
    }
}
