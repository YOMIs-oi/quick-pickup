package com.fairycrane.handycode;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ScrollView;

/**
 * Lightweight zero-dependency pull-to-refresh ScrollView.
 * Engages only when already scrolled to the very top (scrollY == 0) and
 * dragging predominantly downward, damping the child vertically and firing
 * onRefresh once released past the trigger threshold.
 */
final class PullRefreshScrollView extends ScrollView {
    interface Listener {
        void onPull(float progress, boolean ready);
        void onRelease(boolean triggered);
    }

    private final int touchSlop;
    private final float triggerPx;
    private final float maxPullPx;
    private Listener listener;
    private boolean pulling, ready, refreshEnabled = true;
    private float downX, downY, pullOffset;

    PullRefreshScrollView(Context context) {
        super(context);
        float density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        triggerPx = 56f * density;
        maxPullPx = 88f * density;
    }

    void setPullListener(Listener listener) {
        this.listener = listener;
    }

    void setRefreshEnabled(boolean enabled) {
        this.refreshEnabled = enabled;
        if (!enabled && pulling) resetPull(false);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!refreshEnabled || getChildCount() == 0) return super.onInterceptTouchEvent(ev);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                pulling = false;
                ready = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (getScrollY() == 0) {
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (dy > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.25f) {
                        SwipeActionRow.closeAnyOpen();
                        pulling = true;
                        downY = ev.getY();
                        getChildAt(0).animate().cancel();
                        return true;
                    }
                }
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                pulling = false;
                break;
            default:
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        if (!refreshEnabled || getChildCount() == 0) return super.onTouchEvent(ev);
        if (!pulling && ev.getActionMasked() == MotionEvent.ACTION_MOVE && getScrollY() == 0) {
            float dx = ev.getX() - downX;
            float dy = ev.getY() - downY;
            if (dy > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.25f) {
                pulling = true;
                downY = ev.getY();
            }
        }
        if (!pulling) return super.onTouchEvent(ev);

        View child = getChildAt(0);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                float rawDy = Math.max(0f, ev.getY() - downY);
                if (rawDy <= 0f) {
                    pullOffset = 0f;
                    ready = false;
                    child.setTranslationY(0f);
                    if (listener != null) listener.onPull(0f, false);
                    return true;
                }
                // Rubber-band curve asymptotically approaching maxPullPx
                pullOffset = (float) (maxPullPx * (1.0 - Math.exp(-rawDy / (maxPullPx * 1.65))));
                ready = pullOffset >= triggerPx;
                child.setTranslationY(pullOffset);
                if (listener != null) {
                    listener.onPull(Math.min(1f, pullOffset / triggerPx), ready);
                }
                return true;
            case MotionEvent.ACTION_UP:
                resetPull(ready);
                return true;
            case MotionEvent.ACTION_CANCEL:
                resetPull(false);
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }

    private void resetPull(boolean trigger) {
        pulling = false;
        ready = false;
        pullOffset = 0f;
        if (getChildCount() > 0) {
            getChildAt(0).animate().translationY(0f).setDuration(180L).start();
        }
        if (listener != null) listener.onRelease(trigger);
    }
}
