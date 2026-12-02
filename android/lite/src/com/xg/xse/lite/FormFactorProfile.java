package com.xg.xse.lite;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.Display;

import java.util.List;
import java.util.Locale;

/**
 * 异形屏/多形态设备画像。
 *
 * 覆盖折叠屏、卷轴屏、LG Wing 这类旋转/滑盖双屏、Surface Duo / LG V60 双屏，
 * 以及平板、手表、TV 盒子。它只读取 Configuration、显示数量和传感器，
 * 不修改系统，也不假设设备一定处于某个固定横竖方向。
 */
public final class FormFactorProfile {

    public final String label;
    public final String detail;
    public final boolean watch;
    public final boolean tv;
    public final boolean foldable;
    public final boolean folded;
    public final boolean rollable;
    public final boolean slide;
    public final boolean dualScreen;
    public final boolean wide;
    public final boolean large;
    public final boolean unusual;
    public final boolean round;
    public final int widthDp;
    public final int heightDp;
    public final int smallestDp;
    public final int displayCount;

    private FormFactorProfile(String label, String detail,
                              boolean watch, boolean tv,
                              boolean foldable, boolean folded,
                              boolean rollable, boolean slide, boolean dualScreen,
                              boolean wide, boolean large, boolean unusual, boolean round,
                              int widthDp, int heightDp, int smallestDp, int displayCount) {
        this.label = label;
        this.detail = detail;
        this.watch = watch;
        this.tv = tv;
        this.foldable = foldable;
        this.folded = folded;
        this.rollable = rollable;
        this.slide = slide;
        this.dualScreen = dualScreen;
        this.wide = wide;
        this.large = large;
        this.unusual = unusual;
        this.round = round;
        this.widthDp = widthDp;
        this.heightDp = heightDp;
        this.smallestDp = smallestDp;
        this.displayCount = displayCount;
    }

    public static FormFactorProfile detect(Context context) {
        Configuration cfg = context.getResources().getConfiguration();
        int uiMode = cfg.uiMode & Configuration.UI_MODE_TYPE_MASK;
        int width = cfg.screenWidthDp;
        int height = cfg.screenHeightDp;
        int smallest = cfg.smallestScreenWidthDp;

        PackageManager pm = context.getPackageManager();
        boolean noTouch = !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        boolean watch = uiMode == Configuration.UI_MODE_TYPE_WATCH || (smallest > 0 && smallest < 300);
        boolean tv = uiMode == Configuration.UI_MODE_TYPE_TELEVISION || (noTouch && smallest >= 600);

        String name = (Build.MANUFACTURER + " " + Build.BRAND + " " + Build.MODEL
                + " " + Build.DEVICE + " " + Build.PRODUCT).toLowerCase(Locale.US);
        boolean nameFold = containsAny(name, "fold", "flip", "foldable", "folding",
                "trifold", "tri-fold", "mate x", "magic v", "mix fold", "find n",
                "x fold", "razr", "surface duo", "oneplus open", "pixel fold",
                "v fold", "z fold", "z flip");
        boolean nameRoll = containsAny(name, "rollable", "roll", "x 2021", "fold n roll");
        boolean nameSlide = containsAny(name, "wing", "lm-f100", "swivel", "slide");

        int displayCount = 1;
        try {
            DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            Display[] displays = dm == null ? null : dm.getDisplays();
            if (displays != null && displays.length > 0) displayCount = displays.length;
        } catch (Throwable ignored) { }

        boolean hinge = false;
        try {
            SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
            List<Sensor> sensors = sm == null ? null : sm.getSensorList(Sensor.TYPE_ALL);
            if (sensors != null) {
                for (Sensor s : sensors) {
                    if (s.getType() == Sensor.TYPE_HINGE_ANGLE) { hinge = true; break; }
                }
            }
        } catch (Throwable ignored) { }

        boolean nearSquare = width > 0 && height > 0
                && Math.min(width, height) * 100 / Math.max(width, height) >= 70
                && Math.min(width, height) * 100 / Math.max(width, height) <= 115;
        boolean foldable = nameFold || hinge || (smallest >= 600 && nearSquare);
        boolean large = smallest >= 600;
        boolean folded = foldable && !large;
        boolean rollable = nameRoll && !watch && !tv;
        boolean slide = nameSlide && !watch && !tv;
        boolean dualScreen = displayCount >= 2;
        boolean wide = width >= 720;
        boolean unusual = foldable || rollable || slide || dualScreen;
        boolean round = false;
        if (Build.VERSION.SDK_INT >= 23) {
            try { round = cfg.isScreenRound(); } catch (Throwable ignored) { }
        }

        String label;
        if (watch) label = "手表";
        else if (tv) label = "TV / 盒子";
        else if (rollable) label = "卷轴屏";
        else if (slide) label = "滑盖 / 旋转屏";
        else if (foldable) label = large ? "折叠屏 · 展开"
                : (containsAny(name, "flip", "razr") ? "折叠屏 · 小折叠" : "折叠屏 · 合起/外屏");
        else if (dualScreen) label = "双屏 / 多屏";
        else if (large) label = "大屏 / 平板";
        else if (wide) label = "宽屏";
        else label = "直板手机";

        StringBuilder d = new StringBuilder();
        d.append(width).append('×').append(height).append("dp");
        if (smallest > 0) d.append(" · 最小 ").append(smallest).append("dp");
        d.append(" · 显示 ").append(displayCount);
        if (hinge) d.append(" · 铰链传感器");
        if (round) d.append(" · 圆屏");
        if (unusual) d.append(" · 异形屏");
        String detail = d.toString();

        return new FormFactorProfile(label, detail, watch, tv,
                foldable, folded, rollable, slide, dualScreen,
                wide, large, unusual, round,
                width, height, smallest, displayCount);
    }

    /** 大屏/铰链设备用更宽的留白，避免卡片横跨整个展开屏。 */
    public int contentPaddingDp() {
        if (watch) return 10;
        if (tv) return 24;
        if (large) return 40;
        if (wide) return 28;
        return 16;
    }

    public int titleSizeSp() {
        if (watch) return 16;
        if (tv) return 25;
        if (large) return 28;
        if (wide) return 25;
        return 24;
    }

    public boolean layoutChanged(FormFactorProfile other) {
        if (other == null || label.equals(other.label) == false
                || wide != other.wide || large != other.large
                || displayCount != other.displayCount) return true;
        int dw = Math.abs(widthDp - other.widthDp);
        int dh = Math.abs(heightDp - other.heightDp);
        return (unusual || other.unusual) && (dw >= 80 || dh >= 80);
    }

    private static boolean containsAny(String s, String... keys) {
        for (String key : keys) {
            if (s.contains(key)) return true;
        }
        return false;
    }
}
