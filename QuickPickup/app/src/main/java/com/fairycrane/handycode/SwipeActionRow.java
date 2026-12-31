package com.fairycrane.handycode;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;

/**
 * Lightweight left-swipe quick-action row for pickup & transit cards.
 * Disambiguates horizontal swipe from vertical ScrollView scrolling cleanly and
 * auto-closes any previously opened sibling row.
 */
final class SwipeActionRow extends FrameLayout {
    private static WeakReference<SwipeActionRow> activeOpenRow = new WeakReference<>(null);
    private static final DecelerateInterpolator SNAP_INTERP = new DecelerateInterpolator(1.6f);

    private final View foreground;
    private final LinearLayout actionTray;
    private final int touchSlop;
    private final float maxRevealPx;

    private float downX, downY, startTranslation;
    private boolean dragging, verticalLocked, open;

    SwipeActionRow(Context context, View foreground, boolean dark,
            String primaryLabel, int primaryColor, Runnable primaryAction,
            String secondaryLabel, int secondaryColor, Runnable secondaryAction) {
        super(context);
        this.foreground = foreground;
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        actionTray = new LinearLayout(context);
        actionTray.setOrientation(LinearLayout.HORIZONTAL);
        actionTray.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        actionTray.setPadding(UiStyle.dp(context, 8), UiStyle.dp(context, 4), UiStyle.dp(context, 4), UiStyle.dp(context, 4));

        int totalWidthDp = 12;
        if (primaryLabel != null && !primaryLabel.isEmpty() && primaryAction != null) {
            TextView btn = buildActionButton(context, primaryLabel, primaryColor, () -> {
                close(true);
                primaryAction.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(UiStyle.dp(context, 66), -1);
            if (secondaryLabel != null && !secondaryLabel.isEmpty()) lp.setMarginEnd(UiStyle.dp(context, 6));
            actionTray.addView(btn, lp);
            totalWidthDp += 72;
        }
        if (secondaryLabel != null && !secondaryLabel.isEmpty() && secondaryAction != null) {
            TextView btn = buildActionButton(context, secondaryLabel, secondaryColor, () -> {
                close(true);
                secondaryAction.run();
            });
            actionTray.addView(btn, new LinearLayout.LayoutParams(UiStyle.dp(context, 66), -1));
            totalWidthDp += 70;
        }
        this.maxRevealPx = UiStyle.dp(context, totalWidthDp);

        FrameLayout.LayoutParams trayLp = new FrameLayout.LayoutParams(-2, -1);
        trayLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        addView(actionTray, trayLp);
        addView(foreground, new FrameLayout.LayoutParams(-1, -2));
    }

    private static TextView buildActionButton(Context context, String text, int fillColor, Runnable onClick) {
        TextView tv = UiStyle.label(context, text, 13, Color.WHITE, true);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setBackground(UiStyle.rippleFilled(context, fillColor, 16));
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    static void closeAnyOpen() {
        SwipeActionRow prev = activeOpenRow.get();
        if (prev != null && prev.open) prev.close(true);
    }

    void close(boolean animate) {
        open = false;
        if (activeOpenRow.get() == this) activeOpenRow = new WeakReference<>(null);
        foreground.animate().cancel();
        if (animate) {
            foreground.animate().translationX(0f).setDuration(180L).setInterpolator(SNAP_INTERP).start();
        } else {
            foreground.setTranslationX(0f);
        }
    }

    private void openAnimated() {
        SwipeActionRow prev = activeOpenRow.get();
        if (prev != null && prev != this && prev.open) prev.close(true);
        open = true;
        activeOpenRow = new WeakReference<>(this);
        foreground.animate().cancel();
        foreground.animate().translationX(-maxRevealPx).setDuration(180L).setInterpolator(SNAP_INTERP).start();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (maxRevealPx <= 0f) return super.onInterceptTouchEvent(ev);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                startTranslation = foreground.getTranslationX();
                dragging = false;
                verticalLocked = false;
                // If open and tapping foreground area (left of action tray), intercept to close cleanly
                if (open && downX < getWidth() - maxRevealPx) {
                    return true;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (verticalLocked) return false;
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dy) > touchSlop && Math.abs(dy) >= Math.abs(dx)) {
                    verticalLocked = true;
                    return false;
                }
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                    if (dx < 0f || open) {
                        dragging = true;
                        foreground.animate().cancel();
                        ViewParent p = getParent();
                        if (p != null) p.requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                }
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                dragging = false;
                verticalLocked = false;
                break;
            default:
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        if (maxRevealPx <= 0f) return super.onTouchEvent(ev);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                float dx = ev.getX() - downX;
                if (!dragging && Math.abs(dx) > touchSlop) {
                    dragging = true;
                    ViewParent p = getParent();
                    if (p != null) p.requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) {
                    float target = Math.max(-maxRevealPx, Math.min(0f, startTranslation + dx));
                    foreground.setTranslationX(target);
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
                if (!dragging && open) {
                    close(true);
                    return true;
                }
                dragging = false;
                if (foreground.getTranslationX() < -maxRevealPx * 0.42f) {
                    openAnimated();
                } else {
                    close(true);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                if (open) openAnimated();
                else close(true);
                return true;
            default:
                break;
        }
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        if (activeOpenRow.get() == this) activeOpenRow = new WeakReference<>(null);
        super.onDetachedFromWindow();
    }
}
