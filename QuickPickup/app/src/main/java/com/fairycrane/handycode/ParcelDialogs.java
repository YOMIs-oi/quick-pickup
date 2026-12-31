package com.fairycrane.handycode;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;

/** Native Material-styled dialogs for adding parcels, editing metadata, and showing pickup codes. */
final class ParcelDialogs {
    interface AddParcelHost {
        PickupEntry findOfficialByWaybill(String waybill);
        void onPrewarmPickup(String platform);
        void onClearPrewarm();
        void onRequestScanBarcode(boolean transitMode);
        void onExistingOfficialFound(PickupEntry entry);
        void onSubmitLogistics(String waybill, String note, String phone4);
        void onSubmitPickup(String platform, String waybill);
    }

    interface CopyHandler {
        void onCopy(String label, String value, String toast);
    }

    interface CourierSelected {
        void onSelected(String comCode, String displayName);
    }

    interface TextSaved {
        void onSaved(String value);
    }

    private ParcelDialogs() {}

    static void showAddWaybillDialog(Activity activity, boolean dark, boolean defaultTransitMode,
            String prefilledWaybill, AddParcelHost host) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        final int ink = AppTheme.ink(dark), muted = AppTheme.muted(dark), surface = AppTheme.surface(dark);
        // Mode 0 = track logistics (auto-transfer on arrival), Mode 1 = direct pickup code query
        final int[] mode = {defaultTransitMode ? 0 : 1};
        final String[] platform = {"auto"};
        final boolean[] submittedPickup = {false};

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(activity, 20), dp(activity, 20), dp(activity, 20), dp(activity, 18));
        GradientDrawable dialogBg = UiStyle.background(activity, surface, 24);
        dialogBg.setStroke(dp(activity, 1), AppTheme.border(dark));
        content.setBackground(dialogBg);

        content.addView(UiStyle.label(activity, "添加包裹", 19, ink, true));
        TextView description = UiStyle.label(activity, "", 12, muted, false);
        description.setLineSpacing(dp(activity, 2), 1f);
        LinearLayout.LayoutParams descriptionLp = new LinearLayout.LayoutParams(-1, -2);
        descriptionLp.topMargin = dp(activity, 6);
        content.addView(description, descriptionLp);

        LinearLayout modeRow = new LinearLayout(activity);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setPadding(dp(activity, 3), dp(activity, 3), dp(activity, 3), dp(activity, 3));
        modeRow.setBackground(UiStyle.background(activity, AppTheme.elevated(dark), 14));
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(-1, dp(activity, 40));
        modeLp.topMargin = dp(activity, 12);
        content.addView(modeRow, modeLp);

        TextView modeTransitTab = UiStyle.label(activity, "追踪物流 · 自动转待取", 12, muted, true);
        TextView modePickupTab = UiStyle.label(activity, "直接查取件码", 12, muted, true);
        modeTransitTab.setGravity(Gravity.CENTER);
        modePickupTab.setGravity(Gravity.CENTER);
        modeTransitTab.setSingleLine(true);
        modePickupTab.setSingleLine(true);
        modeRow.addView(modeTransitTab, new LinearLayout.LayoutParams(0, -1, 1.25f));
        modeRow.addView(modePickupTab, new LinearLayout.LayoutParams(0, -1, 1f));

        LinearLayout tabs = new LinearLayout(activity);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(activity, 3), dp(activity, 3), dp(activity, 3), dp(activity, 3));
        tabs.setBackground(UiStyle.background(activity, AppTheme.elevated(dark), 12));
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(-1, dp(activity, 38));
        tabsLp.topMargin = dp(activity, 10);
        content.addView(tabs, tabsLp);

        final String[] tabValues = {"auto", "taobao", "pdd"};
        final String[] tabTitles = {"自动识别", "淘宝 · 菜鸟", "拼多多"};
        final TextView[] platformTabs = new TextView[tabValues.length];
        Runnable updateTabs = () -> {
            for (int i = 0; i < platformTabs.length; i++) {
                boolean active = tabValues[i].equals(platform[0]);
                platformTabs[i].setTextColor(active ? AppTheme.accentText(dark) : muted);
                platformTabs[i].setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
                if (active) {
                    GradientDrawable activeBg = UiStyle.background(activity, surface, 9);
                    activeBg.setStroke(dp(activity, 1), AppTheme.border(dark));
                    platformTabs[i].setBackground(activeBg);
                    platformTabs[i].setElevation(dark ? 0f : dp(activity, 1));
                } else {
                    platformTabs[i].setBackgroundColor(Color.TRANSPARENT);
                    platformTabs[i].setElevation(0f);
                }
            }
        };
        for (int i = 0; i < tabValues.length; i++) {
            final String value = tabValues[i];
            TextView tab = UiStyle.label(activity, tabTitles[i], 12, muted, true);
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setClickable(true);
            tab.setOnClickListener(v -> {
                platform[0] = value;
                updateTabs.run();
                if (mode[0] == 1) host.onPrewarmPickup(platform[0]);
            });
            platformTabs[i] = tab;
            tabs.addView(tab, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        updateTabs.run();

        LinearLayout inputRow = new LinearLayout(activity);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(activity, 14), dp(activity, 4), dp(activity, 8), dp(activity, 4));
        GradientDrawable inputBoxBg = UiStyle.background(activity, AppTheme.bg(dark), 14);
        inputBoxBg.setStroke(dp(activity, 1), AppTheme.border(dark));
        inputRow.setBackground(inputBoxBg);
        LinearLayout.LayoutParams inputRowLp = new LinearLayout.LayoutParams(-1, dp(activity, 50));
        inputRowLp.topMargin = dp(activity, 12);
        content.addView(inputRow, inputRowLp);

        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setHint("输入快递单号（5–32 位字母/数字）");
        input.setHintTextColor(muted);
        input.setTextColor(ink);
        input.setTextSize(15);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setInputType(InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        inputRow.addView(input, new LinearLayout.LayoutParams(0, -1, 1f));

        TextView pasteBtn = UiStyle.label(activity, "粘贴", 12, AppTheme.accentText(dark), true);
        pasteBtn.setGravity(Gravity.CENTER);
        pasteBtn.setPadding(dp(activity, 9), 0, dp(activity, 9), 0);
        pasteBtn.setBackground(UiStyle.ripplePill(activity, AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 12, dark));
        pasteBtn.setContentDescription("从剪贴板粘贴并识别快递单号");
        LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(-2, dp(activity, 32));
        pasteLp.setMarginStart(dp(activity, 5));
        inputRow.addView(pasteBtn, pasteLp);

        int scanBlue = AppTheme.transitAccent(LogisticsParser.State.IN_TRANSIT, dark);
        TextView scanBtn = UiStyle.label(activity, "扫码", 12, scanBlue, true);
        scanBtn.setGravity(Gravity.CENTER);
        scanBtn.setPadding(dp(activity, 9), 0, dp(activity, 9), 0);
        scanBtn.setBackground(UiStyle.ripplePill(activity, AppTheme.softTint(scanBlue, dark), AppTheme.border(dark), 12, dark));
        scanBtn.setContentDescription("打开摄像头扫描快递面单条形码");
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(-2, dp(activity, 32));
        scanLp.setMarginStart(dp(activity, 5));
        inputRow.addView(scanBtn, scanLp);

        int transitBlueHint = AppTheme.transitAccent(LogisticsParser.State.IN_TRANSIT, dark);
        TextView clipSuggestPill = UiStyle.label(activity, "", 11, transitBlueHint, true);
        clipSuggestPill.setSingleLine(true);
        clipSuggestPill.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        clipSuggestPill.setGravity(Gravity.CENTER_VERTICAL);
        clipSuggestPill.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));
        clipSuggestPill.setBackground(UiStyle.ripplePill(activity, AppTheme.softTint(transitBlueHint, dark), AppTheme.border(dark), 12, dark));
        clipSuggestPill.setVisibility(View.GONE);
        LinearLayout.LayoutParams clipLp = new LinearLayout.LayoutParams(-1, -2);
        clipLp.topMargin = dp(activity, 8);
        content.addView(clipSuggestPill, clipLp);

        LinearLayout extraRow = new LinearLayout(activity);
        extraRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams extraLp = new LinearLayout.LayoutParams(-1, dp(activity, 44));
        extraLp.topMargin = dp(activity, 10);

        EditText noteInput = new EditText(activity);
        noteInput.setSingleLine(true);
        noteInput.setHint("备注（选填，如：耳机）");
        noteInput.setHintTextColor(muted);
        noteInput.setTextColor(ink);
        noteInput.setTextSize(13);
        noteInput.setPadding(dp(activity, 12), 0, dp(activity, 10), 0);
        GradientDrawable noteBg = UiStyle.background(activity, AppTheme.bg(dark), 12);
        noteBg.setStroke(dp(activity, 1), AppTheme.border(dark));
        noteInput.setBackground(noteBg);
        noteInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(20)});
        extraRow.addView(noteInput, new LinearLayout.LayoutParams(0, -1, 1.3f));

        EditText phone4Input = new EditText(activity);
        phone4Input.setSingleLine(true);
        phone4Input.setHint("手机后4位(顺丰)");
        phone4Input.setHintTextColor(muted);
        phone4Input.setTextColor(ink);
        phone4Input.setTextSize(13);
        phone4Input.setPadding(dp(activity, 10), 0, dp(activity, 10), 0);
        GradientDrawable phoneBg = UiStyle.background(activity, AppTheme.bg(dark), 12);
        phoneBg.setStroke(dp(activity, 1), AppTheme.border(dark));
        phone4Input.setBackground(phoneBg);
        phone4Input.setInputType(InputType.TYPE_CLASS_NUMBER);
        phone4Input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        LinearLayout.LayoutParams phoneLp = new LinearLayout.LayoutParams(0, -1, 1f);
        phoneLp.setMarginStart(dp(activity, 8));
        extraRow.addView(phone4Input, phoneLp);
        content.addView(extraRow, extraLp);

        TextView error = UiStyle.label(activity, "", 12, AppTheme.accentText(dark), false);
        error.setVisibility(View.GONE);
        LinearLayout.LayoutParams errorLp = new LinearLayout.LayoutParams(-1, -2);
        errorLp.topMargin = dp(activity, 7);
        content.addView(error, errorLp);

        TextView platformNote = UiStyle.label(activity, "", 11, muted, false);
        platformNote.setLineSpacing(dp(activity, 2), 1f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(activity, 8);
        content.addView(platformNote, noteLp);

        LinearLayout buttons = new LinearLayout(activity);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(-1, dp(activity, 44));
        buttonsLp.topMargin = dp(activity, 16);
        content.addView(buttons, buttonsLp);

        TextView cancel = UiStyle.label(activity, "取消", 14, muted, true);
        TextView confirm = UiStyle.label(activity, "后台查询并添加", 14, Color.WHITE, true);
        cancel.setGravity(Gravity.CENTER);
        confirm.setGravity(Gravity.CENTER);
        cancel.setBackground(UiStyle.ripplePill(activity, AppTheme.elevated(dark), AppTheme.border(dark), 22, dark));
        confirm.setBackground(UiStyle.rippleFilled(activity, AppTheme.ACCENT, 22));
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(activity, 44), 1f));
        LinearLayout.LayoutParams confirmLp = new LinearLayout.LayoutParams(0, dp(activity, 44), 1.45f);
        confirmLp.setMarginStart(dp(activity, 10));
        buttons.addView(confirm, confirmLp);

        Runnable updateModeUi = () -> {
            boolean transitMode = mode[0] == 0;
            int transitBlue = AppTheme.transitAccent(LogisticsParser.State.IN_TRANSIT, dark);
            if (transitMode) {
                GradientDrawable activeBg = UiStyle.background(activity, surface, 11);
                activeBg.setStroke(dp(activity, 1), AppTheme.border(dark));
                modeTransitTab.setBackground(activeBg);
                modeTransitTab.setTextColor(transitBlue);
                modeTransitTab.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                modePickupTab.setBackgroundColor(Color.TRANSPARENT);
                modePickupTab.setTextColor(muted);
                modePickupTab.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            } else {
                GradientDrawable activeBg = UiStyle.background(activity, surface, 11);
                activeBg.setStroke(dp(activity, 1), AppTheme.border(dark));
                modePickupTab.setBackground(activeBg);
                modePickupTab.setTextColor(AppTheme.accentText(dark));
                modePickupTab.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                modeTransitTab.setBackgroundColor(Color.TRANSPARENT);
                modeTransitTab.setTextColor(muted);
                modeTransitTab.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            }
            tabs.setVisibility(transitMode ? View.GONE : View.VISIBLE);
            extraRow.setVisibility(transitMode ? View.VISIBLE : View.GONE);
            description.setText(transitMode
                ? "后台查询实时物流轨迹并记录到「在途物流」；到达驿站或快递柜后自动转入「待取包裹」。"
                : "输入或粘贴快递单号，将在后台自动查询取件码并加入待取列表。");
            platformNote.setText(transitMode
                ? "提示：无需登录即可查在途物流；顺丰等需校验尾号的单号可填写收件人手机后4位。"
                : "提示：自动识别会优先用已登录的淘宝/菜鸟或拼多多后台查件；未到站包裹将自动转入在途追踪。");
            confirm.setText(transitMode ? "后台查物流并追踪" : "后台查询取件码");
            if (!transitMode) host.onPrewarmPickup(platform[0]);
        };
        modeTransitTab.setOnClickListener(v -> { mode[0] = 0; updateModeUi.run(); });
        modePickupTab.setOnClickListener(v -> { mode[0] = 1; updateModeUi.run(); });
        updateModeUi.run();

        AlertDialog dialog = new AlertDialog.Builder(activity).setView(content).create();
        dialog.setCanceledOnTouchOutside(true);

        if (prefilledWaybill != null && !prefilledWaybill.trim().isEmpty()) {
            String clean = prefilledWaybill.trim().toUpperCase(Locale.ROOT);
            input.setText(clean);
            input.setSelection(clean.length());
            if (clean.startsWith("SF")) phone4Input.setHint("顺丰需填后4位");
        }

        scanBtn.setOnClickListener(v -> {
            dialog.dismiss();
            host.onRequestScanBarcode(mode[0] == 0);
        });

        pasteBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) {
                error.setText("剪贴板里暂时没有内容");
                error.setVisibility(View.VISIBLE);
                return;
            }
            CharSequence clipText = cm.getPrimaryClip().getItemAt(0).coerceToText(activity);
            String rawClip = clipText == null ? "" : clipText.toString();
            String extracted = WaybillResultParser.extractWaybill(rawClip);
            if (extracted.isEmpty()) {
                error.setText("未从剪贴板识别到快递单号，请手动输入");
                error.setVisibility(View.VISIBLE);
                return;
            }
            error.setVisibility(View.GONE);
            clipSuggestPill.setVisibility(View.GONE);
            input.setText(extracted);
            input.setSelection(extracted.length());
            if (extracted.startsWith("SF") && phone4Input.getText().toString().trim().isEmpty()) {
                phone4Input.setHint("顺丰需填后4位");
            }
        });

        Runnable submitAction = () -> {
            String rawText = input.getText().toString();
            String waybill = WaybillResultParser.extractWaybill(rawText);
            if (waybill.isEmpty()) {
                waybill = rawText.replaceAll("\\s+", "").replace("-", "").toUpperCase(Locale.ROOT);
            }
            if (!waybill.matches("[A-Z0-9]{5,32}")) {
                error.setText("请输入 5–32 位字母或数字的完整快递单号");
                error.setVisibility(View.VISIBLE);
                return;
            }
            PickupEntry existingOfficial = host.findOfficialByWaybill(waybill);
            if (existingOfficial != null && !existingOfficial.code.isEmpty()) {
                dialog.dismiss();
                host.onExistingOfficialFound(existingOfficial);
                return;
            }
            String noteText = noteInput.getText().toString().trim();
            String phone4Text = phone4Input.getText().toString().replaceAll("\\D", "");
            if (mode[0] == 0 && !phone4Text.isEmpty() && phone4Text.length() != 4) {
                error.setText("手机尾号请填写 4 位数字，或留空");
                error.setVisibility(View.VISIBLE);
                return;
            }
            if (mode[0] != 0) submittedPickup[0] = true;
            dialog.dismiss();
            if (mode[0] == 0) {
                host.onSubmitLogistics(waybill, noteText, phone4Text);
            } else {
                host.onSubmitPickup(platform[0], waybill);
            }
        };

        dialog.setOnDismissListener(d -> {
            if (!submittedPickup[0]) host.onClearPrewarm();
        });

        cancel.setOnClickListener(v -> dialog.dismiss());
        confirm.setOnClickListener(v -> submitAction.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEARCH) {
                submitAction.run();
                return true;
            }
            return false;
        });

        dialog.setOnShowListener(d -> content.post(() -> {
            if (!dialog.isShowing() || !input.getText().toString().trim().isEmpty()) return;
            try {
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) return;
                CharSequence raw = cm.getPrimaryClip().getItemAt(0).coerceToText(activity);
                String detected = WaybillResultParser.extractWaybill(raw == null ? "" : raw.toString());
                if (detected.isEmpty()) return;
                clipSuggestPill.setText("检测到剪贴板单号 " + detected + " · 点此填入");
                clipSuggestPill.setVisibility(View.VISIBLE);
                clipSuggestPill.setOnClickListener(v -> {
                    error.setVisibility(View.GONE);
                    input.setText(detected);
                    input.setSelection(detected.length());
                    clipSuggestPill.setVisibility(View.GONE);
                    if (detected.startsWith("SF") && phone4Input.getText().toString().trim().isEmpty()) {
                        phone4Input.setHint("顺丰需填后4位");
                    }
                });
            } catch (RuntimeException ignored) {}
        }));

        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
    }

    static void showBigPickupCodeDialog(Activity activity, boolean dark, PickupEntry entry, CopyHandler copyHandler) {
        if (activity.isFinishing() || activity.isDestroyed() || entry == null || entry.code.isEmpty()) return;
        int ink = AppTheme.ink(dark), muted = AppTheme.muted(dark), surface = AppTheme.surface(dark);
        int accent = AppTheme.sourceAccent(entry.sourceLabel(), dark);

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(activity, 24), dp(activity, 26), dp(activity, 24), dp(activity, 22));
        GradientDrawable bg = UiStyle.background(activity, surface, 26);
        bg.setStroke(dp(activity, 1), AppTheme.border(dark));
        content.setBackground(bg);

        TextView badge = UiStyle.label(activity, entry.sourceLabel(), 11, accent, true);
        badge.setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4));
        badge.setBackground(UiStyle.background(activity, AppTheme.sourceSoftBg(entry.sourceLabel(), dark), 12));
        content.addView(badge);

        TextView stationView = UiStyle.label(activity, entry.station.isEmpty() ? "待取包裹" : entry.station, 16, ink, true);
        stationView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-1, -2);
        stLp.topMargin = dp(activity, 12);
        content.addView(stationView, stLp);

        int codeSp = entry.code.length() > 10 ? 32 : (entry.code.length() > 7 ? 38 : 46);
        TextView bigCode = UiStyle.label(activity, entry.code, codeSp, accent, true);
        bigCode.setFontFeatureSettings("tnum");
        bigCode.setLetterSpacing(0.05f);
        bigCode.setGravity(Gravity.CENTER);
        bigCode.setMaxLines(2);
        bigCode.setTextIsSelectable(true);
        bigCode.setPadding(dp(activity, 12), dp(activity, 18), dp(activity, 12), dp(activity, 18));
        GradientDrawable codeBg = UiStyle.background(activity, AppTheme.bg(dark), 18);
        codeBg.setStroke(dp(activity, 1), AppTheme.border(dark));
        bigCode.setBackground(codeBg);
        LinearLayout.LayoutParams codeLp = new LinearLayout.LayoutParams(-1, -2);
        codeLp.topMargin = dp(activity, 16);
        content.addView(bigCode, codeLp);

        if (!entry.detail.isEmpty()) {
            TextView detailView = UiStyle.label(activity, entry.detail, 12, muted, false);
            detailView.setGravity(Gravity.CENTER);
            detailView.setLineSpacing(dp(activity, 2), 1f);
            LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(-1, -2);
            dtLp.topMargin = dp(activity, 12);
            content.addView(detailView, dtLp);
        }

        TextView tip = UiStyle.label(activity, "屏幕已临时提亮并保持常亮，方便向站长出示", 11, muted, false);
        tip.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(-1, -2);
        tipLp.topMargin = dp(activity, 8);
        content.addView(tip, tipLp);

        LinearLayout btns = new LinearLayout(activity);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-1, dp(activity, 44));
        btnLp.topMargin = dp(activity, 18);
        TextView copyBtn = UiStyle.label(activity, "复制取件码", 14, AppTheme.accentText(dark), true);
        TextView closeBtn = UiStyle.label(activity, "关闭", 14, Color.WHITE, true);
        copyBtn.setGravity(Gravity.CENTER);
        closeBtn.setGravity(Gravity.CENTER);
        copyBtn.setBackground(UiStyle.ripplePill(activity, AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 22, dark));
        closeBtn.setBackground(UiStyle.rippleFilled(activity, AppTheme.ACCENT, 22));
        btns.addView(copyBtn, new LinearLayout.LayoutParams(0, -1, 1f));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(0, -1, 1f);
        closeLp.setMarginStart(dp(activity, 10));
        btns.addView(closeBtn, closeLp);
        content.addView(btns, btnLp);

        AlertDialog dialog = new AlertDialog.Builder(activity).setView(content).create();
        copyBtn.setOnClickListener(v -> copyHandler.onCopy("取件码", entry.code, "已复制取件码：" + entry.code));
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
        Window dialogWin = dialog.getWindow();
        if (dialogWin != null) {
            dialogWin.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = dialogWin.getAttributes();
            lp.screenBrightness = 1f;
            dialogWin.setAttributes(lp);
            dialogWin.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    static void showChangeCourierDialog(Activity activity, ParcelModels.TransitParcel tp, CourierSelected callback) {
        if (activity.isFinishing() || activity.isDestroyed() || tp == null) return;
        String[][] catalog = LogisticsParser.COMMON_COURIERS;
        String[] labels = new String[catalog.length];
        int checked = 0;
        for (int i = 0; i < catalog.length; i++) {
            labels[i] = catalog[i][1];
            if (!tp.comCode.isEmpty() && catalog[i][0].equalsIgnoreCase(tp.comCode)) {
                checked = i;
            }
        }
        new AlertDialog.Builder(activity)
            .setTitle("选择快递公司 · " + tp.waybill)
            .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                String code = catalog[which][0];
                String name = catalog[which][1];
                dialog.dismiss();
                callback.onSelected(code, name);
            })
            .setNegativeButton("取消", null)
            .show();
    }

    static void showEditTransitNoteDialog(Activity activity, boolean dark, ParcelModels.TransitParcel tp, TextSaved callback) {
        if (activity.isFinishing() || activity.isDestroyed() || tp == null) return;
        int ink = AppTheme.ink(dark), muted = AppTheme.muted(dark), surface = AppTheme.surface(dark);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(activity, 20), dp(activity, 18), dp(activity, 20), dp(activity, 16));
        GradientDrawable bg = UiStyle.background(activity, surface, 20);
        bg.setStroke(dp(activity, 1), AppTheme.border(dark));
        content.setBackground(bg);

        content.addView(UiStyle.label(activity, "修改包裹备注", 17, ink, true));
        EditText et = new EditText(activity);
        et.setSingleLine(true);
        et.setText(tp.note);
        et.setSelection(tp.note.length());
        et.setHint("输入备注（如：蓝牙耳机、运动鞋）");
        et.setHintTextColor(muted);
        et.setTextColor(ink);
        et.setTextSize(14);
        et.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        GradientDrawable inputBg = UiStyle.background(activity, AppTheme.bg(dark), 12);
        inputBg.setStroke(dp(activity, 1), AppTheme.border(dark));
        et.setBackground(inputBg);
        et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(20)});
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(-1, dp(activity, 44));
        etLp.topMargin = dp(activity, 12);
        content.addView(et, etLp);

        LinearLayout btns = new LinearLayout(activity);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnsLp = new LinearLayout.LayoutParams(-1, dp(activity, 40));
        btnsLp.topMargin = dp(activity, 14);
        TextView cancel = UiStyle.label(activity, "取消", 13, muted, true);
        TextView ok = UiStyle.label(activity, "保存", 13, Color.WHITE, true);
        cancel.setGravity(Gravity.CENTER);
        ok.setGravity(Gravity.CENTER);
        cancel.setBackground(UiStyle.ripplePill(activity, AppTheme.elevated(dark), AppTheme.border(dark), 20, dark));
        ok.setBackground(UiStyle.rippleFilled(activity, AppTheme.ACCENT, 20));
        btns.addView(cancel, new LinearLayout.LayoutParams(0, -1, 1f));
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(0, -1, 1f);
        okLp.setMarginStart(dp(activity, 10));
        btns.addView(ok, okLp);
        content.addView(btns, btnsLp);

        AlertDialog dialog = new AlertDialog.Builder(activity).setView(content).create();
        cancel.setOnClickListener(v -> dialog.dismiss());
        ok.setOnClickListener(v -> {
            callback.onSaved(et.getText().toString().trim());
            dialog.dismiss();
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
    }

    static void showPhoneTailDialog(Activity activity, boolean dark, ParcelModels.TransitParcel tp, TextSaved callback) {
        if (activity.isFinishing() || activity.isDestroyed() || tp == null) return;
        int ink = AppTheme.ink(dark), muted = AppTheme.muted(dark), surface = AppTheme.surface(dark);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(activity, 20), dp(activity, 18), dp(activity, 20), dp(activity, 16));
        GradientDrawable bg = UiStyle.background(activity, surface, 20);
        bg.setStroke(dp(activity, 1), AppTheme.border(dark));
        content.setBackground(bg);

        content.addView(UiStyle.label(activity, "填写收件人手机后4位", 17, ink, true));
        TextView hint = UiStyle.label(activity, "顺丰等快递需要核对收件人或寄件人手机号后4位以查询完整轨迹。", 12, muted, false);
        hint.setLineSpacing(dp(activity, 2), 1f);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, -2);
        hLp.topMargin = dp(activity, 6);
        content.addView(hint, hLp);

        EditText et = new EditText(activity);
        et.setSingleLine(true);
        et.setText(tp.phone4);
        et.setSelection(tp.phone4.length());
        et.setHint("请输入 4 位数字");
        et.setHintTextColor(muted);
        et.setTextColor(ink);
        et.setTextSize(16);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        et.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        GradientDrawable inputBg = UiStyle.background(activity, AppTheme.bg(dark), 12);
        inputBg.setStroke(dp(activity, 1), AppTheme.border(dark));
        et.setBackground(inputBg);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(-1, dp(activity, 46));
        etLp.topMargin = dp(activity, 12);
        content.addView(et, etLp);

        TextView err = UiStyle.label(activity, "", 12, AppTheme.accentText(dark), false);
        err.setVisibility(View.GONE);
        LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(-1, -2);
        errLp.topMargin = dp(activity, 6);
        content.addView(err, errLp);

        LinearLayout btns = new LinearLayout(activity);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnsLp = new LinearLayout.LayoutParams(-1, dp(activity, 40));
        btnsLp.topMargin = dp(activity, 14);
        TextView cancel = UiStyle.label(activity, "取消", 13, muted, true);
        TextView ok = UiStyle.label(activity, "保存并重新查询", 13, Color.WHITE, true);
        cancel.setGravity(Gravity.CENTER);
        ok.setGravity(Gravity.CENTER);
        cancel.setBackground(UiStyle.ripplePill(activity, AppTheme.elevated(dark), AppTheme.border(dark), 20, dark));
        ok.setBackground(UiStyle.rippleFilled(activity, AppTheme.ACCENT, 20));
        btns.addView(cancel, new LinearLayout.LayoutParams(0, -1, 1f));
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(0, -1, 1.4f);
        okLp.setMarginStart(dp(activity, 10));
        btns.addView(ok, okLp);
        content.addView(btns, btnsLp);

        AlertDialog dialog = new AlertDialog.Builder(activity).setView(content).create();
        cancel.setOnClickListener(v -> dialog.dismiss());
        ok.setOnClickListener(v -> {
            String p4 = et.getText().toString().replaceAll("\\D", "");
            if (p4.length() != 4) {
                err.setText("请输入完整的 4 位数字");
                err.setVisibility(View.VISIBLE);
                return;
            }
            dialog.dismiss();
            callback.onSaved(p4);
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
    }

    static void confirmRemoveManualWaybill(Activity activity, String waybill, Runnable onConfirm) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new AlertDialog.Builder(activity).setTitle("删除该包裹记录？")
            .setMessage("只删除本机列表中的这条记录（单号 " + waybill + "），不会影响平台账号中的快递。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (dialog, which) -> onConfirm.run())
            .show();
    }

    static void confirmRemoveTransitParcel(Activity activity, ParcelModels.TransitParcel tp, Runnable onConfirm) {
        if (activity.isFinishing() || activity.isDestroyed() || tp == null) return;
        new AlertDialog.Builder(activity).setTitle("删除该物流追踪？")
            .setMessage("只删除本机「在途物流」中的这条记录（" + tp.displayTitle() + "），不会影响真实快递。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (dialog, which) -> onConfirm.run())
            .show();
    }

    static void showBackupDialog(Activity activity, boolean dark, int manualCount, int transitCount, int archivedCount,
            boolean notifyEnabled, boolean notifyPermissionGranted,
            Runnable onToggleNotify, Runnable onExportFile, Runnable onImportFile, Runnable onClearArchived) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        int ink = AppTheme.ink(dark), muted = AppTheme.muted(dark), surface = AppTheme.surface(dark);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(activity, 20), dp(activity, 18), dp(activity, 20), dp(activity, 18));
        GradientDrawable bg = UiStyle.background(activity, surface, 22);
        bg.setStroke(dp(activity, 1), AppTheme.border(dark));
        content.setBackground(bg);

        content.addView(UiStyle.label(activity, "到站提醒与数据备份", 18, ink, true));
        TextView summary = UiStyle.label(activity,
            "当前本机保存：手动查件 " + manualCount + " 条 · 在途物流 " + transitCount + " 条"
                + (archivedCount > 0 ? (" · 已标取件 " + archivedCount + " 条") : "")
                + "\n有在途包裹时每 30 分钟后台静默检测一次，到站即发系统通知；备份不含登录 Cookie。",
            12, muted, false);
        summary.setLineSpacing(dp(activity, 3), 1f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-1, -2);
        sLp.topMargin = dp(activity, 8);
        content.addView(summary, sLp);

        AlertDialog dialog = new AlertDialog.Builder(activity).setView(content).create();

        int notifyColor = (notifyEnabled && notifyPermissionGranted)
            ? (dark ? 0xff4ade80 : 0xff16a34a) : AppTheme.accentText(dark);
        String notifyText = !notifyEnabled
            ? "后台到站通知：已关闭（点此开启）"
            : (notifyPermissionGranted ? "后台到站通知：已开启（点此关闭）" : "后台到站通知：待授予通知权限（点此授权）");
        TextView notifyBtn = UiStyle.label(activity, notifyText, 13, notifyColor, true);
        notifyBtn.setGravity(Gravity.CENTER);
        notifyBtn.setBackground(UiStyle.ripplePill(activity, AppTheme.softTint(notifyColor, dark), AppTheme.border(dark), 21, dark));
        notifyBtn.setOnClickListener(v -> { dialog.dismiss(); onToggleNotify.run(); });
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(-1, dp(activity, 42));
        nLp.topMargin = dp(activity, 14);
        content.addView(notifyBtn, nLp);

        TextView exportBtn = UiStyle.label(activity, "导出备份文件 (.json)", 14, Color.WHITE, true);
        exportBtn.setGravity(Gravity.CENTER);
        exportBtn.setBackground(UiStyle.rippleFilled(activity, AppTheme.ACCENT, 22));
        exportBtn.setOnClickListener(v -> { dialog.dismiss(); onExportFile.run(); });
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(-1, dp(activity, 44));
        eLp.topMargin = dp(activity, 10);
        content.addView(exportBtn, eLp);

        TextView importBtn = UiStyle.label(activity, "从备份文件恢复（安全合并）", 14, AppTheme.accentText(dark), true);
        importBtn.setGravity(Gravity.CENTER);
        importBtn.setBackground(UiStyle.ripplePill(activity, AppTheme.accentSoft(dark), AppTheme.accentBorder(dark), 22, dark));
        importBtn.setOnClickListener(v -> { dialog.dismiss(); onImportFile.run(); });
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(-1, dp(activity, 44));
        iLp.topMargin = dp(activity, 10);
        content.addView(importBtn, iLp);

        if (archivedCount > 0) {
            TextView restoreArchived = UiStyle.label(activity, "恢复隐藏的已标取件记录 (" + archivedCount + ")", 13, muted, true);
            restoreArchived.setGravity(Gravity.CENTER);
            restoreArchived.setBackground(UiStyle.ripplePill(activity, AppTheme.elevated(dark), AppTheme.border(dark), 20, dark));
            restoreArchived.setOnClickListener(v -> { dialog.dismiss(); onClearArchived.run(); });
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, dp(activity, 40));
            rLp.topMargin = dp(activity, 10);
            content.addView(restoreArchived, rLp);
        }

        TextView closeBtn = UiStyle.label(activity, "关闭", 13, muted, false);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setPadding(0, dp(activity, 10), 0, dp(activity, 2));
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-1, -2);
        cLp.topMargin = dp(activity, 6);
        content.addView(closeBtn, cLp);

        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
    }

    private static int dp(Context context, int value) {
        return UiStyle.dp(context, value);
    }
}
