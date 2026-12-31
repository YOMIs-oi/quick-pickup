package com.fairycrane.handycode;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared lightweight View / Drawable helpers used across MainActivity, cards, and dialogs. */
final class UiStyle {
    private UiStyle() {}

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static TextView label(Context context, String text, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    static GradientDrawable background(Context context, int fill, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(context, radiusDp));
        return shape;
    }

    static GradientDrawable borderedPill(Context context, int fill, int stroke, int radiusDp) {
        GradientDrawable shape = background(context, fill, radiusDp);
        shape.setStroke(dp(context, 1), stroke);
        return shape;
    }

    static Drawable ripplePill(Context context, int fill, int stroke, int radiusDp, boolean dark) {
        GradientDrawable content = borderedPill(context, fill, stroke, radiusDp);
        GradientDrawable mask = background(context, Color.WHITE, radiusDp);
        int ripple = dark ? 0x24ffffff : 0x16000000;
        return new RippleDrawable(ColorStateList.valueOf(ripple), content, mask);
    }

    static Drawable rippleFilled(Context context, int fill, int radiusDp) {
        GradientDrawable content = background(context, fill, radiusDp);
        GradientDrawable mask = background(context, Color.WHITE, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(0x30ffffff), content, mask);
    }

    static void clipRounded(Context context, View view, int radiusDp) {
        final int radiusPx = dp(context, radiusDp);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radiusPx);
                outline.setAlpha(1f);
            }
        });
        view.setClipToOutline(true);
    }

    static LinearLayout.LayoutParams size(Context context, int widthDp, int heightDp) {
        return new LinearLayout.LayoutParams(
            widthDp < 0 ? widthDp : dp(context, widthDp),
            heightDp < 0 ? heightDp : dp(context, heightDp));
    }

    static LinearLayout.LayoutParams marginTopLp(Context context, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(context, topDp);
        return lp;
    }
}
