package com.fairycrane.handycode;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/** Full-screen, high-brightness presentation of one imported identity-code image. */
public final class CustomCodeViewerActivity extends Activity {
    static final String EXTRA_CODE_ID = "custom_code_id";

    private RotatingFitImageView imageView;
    private Bitmap displayBitmap;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        // PhoneWindow initializes its decor (and insets controller) lazily on some
        // API 35 builds; touch it before asking for the controller.
        window.getDecorView();
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        window.setStatusBarColor(Color.BLACK);
        window.setNavigationBarColor(Color.BLACK);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            if (window.getInsetsController() != null) window.getInsetsController().setSystemBarsAppearance(0, 0);
        } else {
            window.getDecorView().setSystemUiVisibility(0);
        }
        WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.screenBrightness = 1f;
        window.setAttributes(attributes);

        String id = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_CODE_ID);
        CustomCodeStore store = new CustomCodeStore(new File(getFilesDir(), "custom_codes"));
        CustomCodeStore.Code code = store.find(id);
        if (code == null) {
            Toast.makeText(this, "这张身份码已不存在", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        buildUi(code);
    }

    private void buildUi(final CustomCodeStore.Code code) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        setContentView(root);

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(8), dp(12), dp(8));

        Button close = darkButton("关闭");
        close.setContentDescription("关闭并返回我的身份码");
        close.setOnClickListener(view -> finish());
        topBar.addView(close, new LinearLayout.LayoutParams(-2, dp(40)));

        TextView title = new TextView(this);
        title.setText(code.name);
        title.setTextColor(Color.WHITE);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setIncludeFontPadding(false);
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, -2, 1f);
        titleLp.setMargins(dp(8), 0, dp(8), 0);
        topBar.addView(title, titleLp);

        final Button rotate = darkButton("旋转");
        rotate.setContentDescription("旋转图片 90 度");
        topBar.addView(rotate, new LinearLayout.LayoutParams(-2, dp(40)));
        root.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout frame = new FrameLayout(this);
        frame.setPadding(dp(12), dp(4), dp(12), dp(4));
        frame.setClipChildren(false);
        frame.setClipToPadding(false);
        imageView = new RotatingFitImageView(this);
        imageView.setBackgroundColor(Color.WHITE);
        imageView.setPadding(dp(8), dp(8), dp(8), dp(8));
        imageView.setContentDescription(code.name + "，点按旋转 90 度");
        imageView.setClickable(true);
        imageView.setFocusable(true);
        frame.addView(imageView, new FrameLayout.LayoutParams(-1, -1));
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView hint = new TextView(this);
        hint.setText("点按图片也可旋转 · 屏幕已提亮并保持常亮");
        hint.setTextColor(0xffaeb4be);
        hint.setTextSize(12);
        hint.setIncludeFontPadding(false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(12), dp(6), dp(12), dp(14));
        root.addView(hint, new LinearLayout.LayoutParams(-1, -2));

        final int[] turns = {0};
        Runnable update = () -> imageView.setQuarterTurns(turns[0]);
        rotate.setOnClickListener(view -> rotate(turns, update));
        imageView.setOnClickListener(view -> rotate(turns, update));
        update.run();

        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        displayBitmap = CustomCodeImages.decode(code.imageFile, screenWidth, screenHeight);
        if (displayBitmap == null) {
            Toast.makeText(this, "无法显示这张图片，请返回后重新导入", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        imageView.setImageBitmap(displayBitmap);
    }

    private void rotate(int[] turns, Runnable update) {
        turns[0] = (turns[0] + 1) % 4;
        update.run();
    }

    private Button darkButton(String text) {
        Button view = new Button(this);
        view.setText(text);
        view.setAllCaps(false);
        view.setTextColor(Color.WHITE);
        view.setTextSize(14);
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setMinHeight(0);
        view.setMinimumHeight(0);
        view.setPadding(dp(12), 0, dp(12), 0);
        view.setSingleLine(true);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0x22ffffff);
        shape.setCornerRadius(dp(20));
        view.setBackground(shape);
        view.setStateListAnimator(null);
        view.setElevation(0);
        return view;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override protected void onDestroy() {
        if (imageView != null) imageView.setImageDrawable(null);
        if (displayBitmap != null && !displayBitmap.isRecycled()) displayBitmap.recycle();
        displayBitmap = null;
        super.onDestroy();
    }
}
