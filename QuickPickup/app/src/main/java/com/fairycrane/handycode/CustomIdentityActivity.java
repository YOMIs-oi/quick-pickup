package com.fairycrane.handycode;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Locally managed identity-code images. Imported images never leave this
 * process: they are copied into app-private storage and can only be opened by
 * the non-exported viewer activity.
 */
public final class CustomIdentityActivity extends Activity {
    private static final int REQUEST_IMPORT = 1701;
    private static final String PREF_UI = "ui_state";
    private static final String KEY_THEME_MODE = "theme_mode";

    private CustomCodeStore store;
    private boolean dark;
    private LinearLayout content;
    private TextView subtitle;
    private final List<CustomCodeStore.Code> codes = new ArrayList<>();
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA);
    private final java.util.concurrent.ExecutorService thumbExecutor = java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile boolean activityDestroyed;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int mode = getSharedPreferences(PREF_UI, MODE_PRIVATE)
            .getInt(KEY_THEME_MODE, AppTheme.systemDefault(this));
        dark = mode == AppTheme.MODE_DARK;
        store = new CustomCodeStore(new File(getFilesDir(), "custom_codes"));
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false);
        buildUi();
        styleSystemBars();
        reloadCodes();
    }

    private void styleSystemBars() {
        Window window = getWindow();
        window.setStatusBarColor(AppTheme.surface(dark));
        window.setNavigationBarColor(AppTheme.bg(dark));
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(dark ? 0 : mask, mask);
            }
        } else {
            int flags = dark ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            window.getDecorView().setSystemUiVisibility(flags);
        }
    }

    private void buildUi() {
        final boolean isDark = dark;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(AppTheme.bg(isDark));
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        setContentView(root);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(64));
        header.setPadding(dp(6), dp(8), dp(12), dp(8));
        header.setBackgroundColor(AppTheme.surface(isDark));

        TextView back = glyph("‹", "返回", 34, AppTheme.ink(isDark));
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("我的身份码", 19, AppTheme.ink(isDark), true);
        title.setSingleLine(true);
        titles.addView(title);
        subtitle = label("仅本机保存", 11, AppTheme.muted(isDark), false);
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(-1, -2);
        subtitleLp.topMargin = dp(3);
        titles.addView(subtitle, subtitleLp);
        LinearLayout.LayoutParams titlesLp = new LinearLayout.LayoutParams(0, -2, 1f);
        titlesLp.setMarginStart(dp(2));
        header.addView(titles, titlesLp);

        Button importButton = button("＋ 导入", true);
        importButton.setContentDescription("从相册导入身份码图片");
        importButton.setOnClickListener(view -> pickImages());
        LinearLayout.LayoutParams importLp = new LinearLayout.LayoutParams(-2, dp(40));
        importLp.setMarginStart(dp(8));
        header.addView(importButton, importLp);
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        View divider = new View(this);
        divider.setBackgroundColor(AppTheme.divider(isDark));
        root.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setBackgroundColor(AppTheme.bg(isDark));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    private void reloadCodes() {
        codes.clear();
        codes.addAll(store.list());
        subtitle.setText("仅本机保存 · " + codes.size() + " / " + CustomCodeStore.MAX_CODES);
        content.removeAllViews();
        if (codes.isEmpty()) {
            content.addView(buildEmptyState(), new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        for (CustomCodeStore.Code code : codes) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(10);
            content.addView(buildCodeCard(code), lp);
        }
        TextView note = label(
            "上传的是静态图片，不会自动刷新。图片只复制到应用私有目录，不会上传或参与系统备份；卸载应用时会一并清除。",
            12, AppTheme.muted(dark), false);
        note.setGravity(Gravity.CENTER);
        note.setLineSpacing(dp(3), 1f);
        note.setPadding(dp(8), dp(10), dp(8), dp(12));
        content.addView(note, new LinearLayout.LayoutParams(-1, -2));
    }

    private View buildEmptyState() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(24), dp(28), dp(24), dp(26));
        GradientDrawable shape = background(AppTheme.surface(dark), 22);
        shape.setStroke(dp(1), AppTheme.border(dark));
        card.setBackground(shape);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_my_codes);
        icon.setColorFilter(AppTheme.ACCENT);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(icon, new LinearLayout.LayoutParams(dp(56), dp(56)));

        TextView title = label("把常用身份码放进口袋", 18, AppTheme.ink(dark), true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1, -2);
        titleLp.topMargin = dp(14);
        card.addView(title, titleLp);

        TextView description = label(
            "从相册导入会员码、取件码或身份码截图，点一下即可放大出示。\n静态图片不会自动刷新，请及时更新。",
            14, AppTheme.muted(dark), false);
        description.setGravity(Gravity.CENTER);
        description.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(-1, -2);
        descLp.topMargin = dp(10);
        card.addView(description, descLp);

        Button pick = button("从相册选择图片", true);
        pick.setOnClickListener(view -> pickImages());
        LinearLayout.LayoutParams pickLp = new LinearLayout.LayoutParams(-2, dp(44));
        pickLp.topMargin = dp(20);
        card.addView(pick, pickLp);

        TextView privacy = label("最多 12 个 · 只保存在本机 · 不申请相册权限", 12,
            AppTheme.muted(dark), false);
        privacy.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams privacyLp = new LinearLayout.LayoutParams(-1, -2);
        privacyLp.topMargin = dp(16);
        card.addView(privacy, privacyLp);
        return card;
    }

    private View buildCodeCard(final CustomCodeStore.Code code) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(10), dp(6), dp(10));
        GradientDrawable shape = background(AppTheme.surface(dark), 18);
        shape.setStroke(dp(1), AppTheme.border(dark));
        card.setBackground(shape);
        card.setClickable(true);
        card.setFocusable(true);
        card.setContentDescription("出示" + code.name);
        card.setOnClickListener(view -> openViewer(code));

        ImageView thumbnail = new ImageView(this);
        thumbnail.setScaleType(ImageView.ScaleType.FIT_CENTER);
        thumbnail.setPadding(dp(6), dp(6), dp(6), dp(6));
        GradientDrawable white = new GradientDrawable();
        white.setColor(Color.WHITE);
        white.setCornerRadius(dp(12));
        white.setStroke(dp(1), AppTheme.border(dark));
        thumbnail.setBackground(white);
        thumbnail.setClipToOutline(true);
        thumbnail.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        thumbnail.setImageResource(R.drawable.ic_my_codes);
        thumbnail.setColorFilter(AppTheme.muted(dark));
        thumbnail.setTag(code.id);
        final int targetPx = dp(70);
        thumbExecutor.execute(() -> {
            if (activityDestroyed) return;
            final Bitmap preview = CustomCodeImages.decode(code.imageFile, targetPx, targetPx);
            if (preview == null) return;
            runOnUiThread(() -> {
                if (activityDestroyed || isFinishing() || isDestroyed() || !code.id.equals(thumbnail.getTag())) {
                    preview.recycle();
                    return;
                }
                thumbnail.clearColorFilter();
                thumbnail.setImageBitmap(preview);
            });
        });
        card.addView(thumbnail, new LinearLayout.LayoutParams(dp(72), dp(72)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, -2, 1f);
        textsLp.setMarginStart(dp(11));
        textsLp.setMarginEnd(dp(4));

        TextView name = label(code.name, 16, AppTheme.ink(dark), true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name, new LinearLayout.LayoutParams(-1, -2));
        TextView date = label(dateFormat.format(new Date(code.addedAt)), 12,
            AppTheme.muted(dark), false);
        LinearLayout.LayoutParams dateLp = new LinearLayout.LayoutParams(-1, -2);
        dateLp.topMargin = dp(4);
        texts.addView(date, dateLp);
        TextView hint = label("点按出示", 11, AppTheme.accentText(dark), false);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-1, -2);
        hintLp.topMargin = dp(4);
        texts.addView(hint, hintLp);
        card.addView(texts, textsLp);

        Button show = button("出示", true);
        show.setPadding(dp(9), 0, dp(9), 0);
        show.setContentDescription("出示" + code.name);
        show.setOnClickListener(view -> openViewer(code));
        card.addView(show, new LinearLayout.LayoutParams(-2, dp(38)));

        TextView manage = glyph("⋮", "管理" + code.name, 25, AppTheme.muted(dark));
        manage.setOnClickListener(view -> manageCode(code));
        LinearLayout.LayoutParams manageLp = new LinearLayout.LayoutParams(dp(36), dp(44));
        manageLp.setMarginStart(dp(1));
        card.addView(manage, manageLp);
        return card;
    }

    private void openViewer(CustomCodeStore.Code code) {
        Intent intent = new Intent(this, CustomCodeViewerActivity.class);
        intent.putExtra(CustomCodeViewerActivity.EXTRA_CODE_ID, code.id);
        startActivity(intent);
    }

    private void pickImages() {
        if (store.list().size() >= CustomCodeStore.MAX_CODES) {
            toast("最多保存 " + CustomCodeStore.MAX_CODES + " 个自定义身份码");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, REQUEST_IMPORT);
        } catch (ActivityNotFoundException unavailable) {
            toast("没有可用的图片选择器，请安装文件管理或相册应用");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_IMPORT || resultCode != RESULT_OK || data == null) return;
        ArrayList<Uri> picked = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) picked.add(uri);
            }
        } else if (data.getData() != null) {
            picked.add(data.getData());
        }
        if (!picked.isEmpty()) importPicked(picked);
    }

    private void importPicked(List<Uri> picked) {
        int imported = 0;
        int rejected = 0;
        int full = 0;
        for (Uri uri : picked) {
            if (store.list().size() >= CustomCodeStore.MAX_CODES) {
                full++;
                continue;
            }
            CustomCodeStore.Code code = null;
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) {
                    rejected++;
                    continue;
                }
                String name = "我的码 " + (store.list().size() + 1);
                code = store.importImage(input, name, System.currentTimeMillis());
                if (!CustomCodeImages.isDecodable(code.imageFile)) {
                    store.delete(code.id);
                    rejected++;
                    continue;
                }
                imported++;
            } catch (IOException | RuntimeException error) {
                if (code != null) store.delete(code.id);
                rejected++;
            }
        }
        reloadCodes();
        if (imported > 0) {
            String message = "已导入 " + imported + " 张，仅保存在本机";
            if (rejected > 0) message += "；跳过 " + rejected + " 张无效或过大的图片";
            if (full > 0) message += "；已达 " + CustomCodeStore.MAX_CODES + " 个上限";
            toast(message);
        } else if (full > 0) {
            toast("最多保存 " + CustomCodeStore.MAX_CODES + " 个自定义身份码");
        } else {
            toast("未导入：请选择不超过 16 MB 且能正常打开的图片");
        }
    }

    private void manageCode(final CustomCodeStore.Code code) {
        String[] actions = {"改名", "删除"};
        new AlertDialog.Builder(this)
            .setTitle(code.name)
            .setItems(actions, (dialog, which) -> {
                if (which == 0) showRenameDialog(code);
                else confirmDelete(code);
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void showRenameDialog(final CustomCodeStore.Code code) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("最多 " + CustomCodeStore.MAX_NAME_CODE_POINTS + " 个字");
        input.setText(code.name);
        input.setSelection(0, input.length());
        input.setFilters(new InputFilter[] {
            new InputFilter.LengthFilter(CustomCodeStore.MAX_NAME_CODE_POINTS * 2)
        });
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        box.addView(input, new FrameLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this)
            .setTitle("给身份码改名")
            .setView(box)
            .setPositiveButton("保存", (dialog, which) -> {
                if (!store.rename(code.id, input.getText().toString())) {
                    toast("改名失败，请重试");
                }
                reloadCodes();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void confirmDelete(final CustomCodeStore.Code code) {
        new AlertDialog.Builder(this)
            .setTitle("删除「" + code.name + "」？")
            .setMessage("只会删除本机保存的图片，删除后无法恢复。")
            .setPositiveButton("删除", (dialog, which) -> {
                if (!store.delete(code.id)) toast("删除失败，请重试");
                reloadCodes();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView label(String text, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private TextView glyph(String text, String description, int sizeSp, int color) {
        TextView view = label(text, sizeSp, color, false);
        view.setGravity(Gravity.CENTER);
        view.setContentDescription(description);
        view.setClickable(true);
        view.setFocusable(true);
        view.setBackgroundColor(Color.TRANSPARENT);
        return view;
    }

    private GradientDrawable background(int fill, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radiusDp));
        return shape;
    }

    private Button button(String text, boolean primary) {
        Button view = new Button(this);
        view.setText(text);
        view.setAllCaps(false);
        view.setTextSize(14);
        view.setTextColor(primary ? Color.WHITE : AppTheme.ink(dark));
        view.setBackground(background(primary ? AppTheme.ACCENT : AppTheme.elevated(dark), 20));
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setMinHeight(0);
        view.setMinimumHeight(0);
        view.setPadding(dp(12), 0, dp(12), 0);
        view.setSingleLine(true);
        view.setStateListAnimator(null);
        view.setElevation(0);
        return view;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override protected void onDestroy() {
        activityDestroyed = true;
        thumbExecutor.shutdownNow();
        super.onDestroy();
    }
}
