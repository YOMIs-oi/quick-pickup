package com.fairycrane.handycode;

import android.content.Context;
import android.content.res.Configuration;

/** Centralized palette and initial appearance. */
public final class AppTheme {
    public static final int MODE_LIGHT = 1;
    public static final int MODE_DARK = 2;
    public static final int ACCENT = 0xffeb6238;

    private AppTheme() {}

    public static int systemDefault(Context context) {
        int uiMode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode == Configuration.UI_MODE_NIGHT_YES ? MODE_DARK : MODE_LIGHT;
    }

    public static int bg(boolean dark) { return dark ? 0xff0f1218 : 0xfff4f6fa; }
    public static int surface(boolean dark) { return dark ? 0xff181c24 : 0xffffffff; }
    public static int elevated(boolean dark) { return dark ? 0xff232936 : 0xffedf0f5; }
    public static int ink(boolean dark) { return dark ? 0xffeceff4 : 0xff1e2430; }
    public static int muted(boolean dark) { return dark ? 0xff949eb0 : 0xff687385; }
    public static int border(boolean dark) { return dark ? 0xff282f3c : 0xffe4e8f0; }
    public static int divider(boolean dark) { return dark ? 0xff232833 : 0xffeaeef4; }
    public static int accentText(boolean dark) { return dark ? 0xffff8e6b : 0xffd1491f; }
    public static int accentSoft(boolean dark) { return dark ? 0x2cff8e6b : 0x18eb6238; }
    public static int accentBorder(boolean dark) { return dark ? 0x55ff8e6b : 0x45eb6238; }

    /** Brand-harmonized foreground accent for parcel platform badges and card accent bars. */
    public static int sourceAccent(String sourceLabel, boolean dark) {
        if (sourceLabel == null) return accentText(dark);
        if (sourceLabel.contains("拼多多")) return dark ? 0xffff7875 : 0xffd92d20;
        if (sourceLabel.contains("京东")) return dark ? 0xffff6b6b : 0xffcf2129;
        if (sourceLabel.contains("菜鸟") && !sourceLabel.contains("淘宝")) return dark ? 0xff60a5fa : 0xff1677ff;
        if (sourceLabel.contains("淘宝") || sourceLabel.contains("菜鸟")) return dark ? 0xffff8e6b : 0xffe0531f;
        if (sourceLabel.contains("查询中") || sourceLabel.contains("自动")) return dark ? 0xff38bdf8 : 0xff0284c7;
        return accentText(dark);
    }

    /** Soft tinted background pill matching the platform accent. */
    public static int sourceSoftBg(String sourceLabel, boolean dark) {
        return softTint(sourceAccent(sourceLabel, dark), dark);
    }

    /** Soft tinted background pill for any foreground accent color. */
    public static int softTint(int accentColor, boolean dark) {
        int alpha = dark ? 0x26 : 0x16;
        return (alpha << 24) | (accentColor & 0x00ffffff);
    }

    /** State-harmonized accent color for in-transit logistics cards and badges. */
    public static int transitAccent(LogisticsParser.State state, boolean dark) {
        if (state == null) return muted(dark);
        switch (state) {
            case DELIVERING: return dark ? 0xffff8e6b : 0xffea580c;
            case IN_TRANSIT: return dark ? 0xff60a5fa : 0xff2563eb;
            case COLLECTED: return dark ? 0xff2dd4bf : 0xff0d9488;
            case ARRIVED:
            case PICKED_UP: return dark ? 0xff4ade80 : 0xff16a34a;
            default: return muted(dark);
        }
    }
}
