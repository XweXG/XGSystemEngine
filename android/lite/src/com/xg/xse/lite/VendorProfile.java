package com.xg.xse.lite;

import android.app.ActivityManager;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;

/**
 * 设备/ROM 适配画像。
 *
 * 目的不是“屏蔽厂商优化”，而是识别厂商已经接管了哪一层：
 * - ColorOS 15+ 的潮汐/极光、ColorOS 游戏调度、一加风驰游戏内核；
 * - HyperOS、OriginOS、MagicOS、Flyme、One UI 等厂商调度；
 * - 非 OPPO 硬件刷 ColorOS 的跨品牌移植；
 * - Android Go / 低内存 TV 盒子 / 手表等弱 CPU 设备。
 *
 * 识别结果只决定 XSE 要不要写 governor、要不要 drop_caches / fstrim，
 * 不改变任何系统文件，也不关闭厂商自己的调度。
 */
public final class VendorProfile {

    public final String family;
    public final String detail;
    public final boolean vendorTuned;
    public final boolean colorOs;
    public final boolean tideEngine;
    public final boolean fanxingCompiler;
    public final boolean gameKernel;
    public final boolean crossPort;
    public final boolean customRom;
    public final boolean gsi;
    public final boolean unlockedBootloader;
    public final boolean lowEnd;
    public final boolean watch;
    public final boolean tv;
    public final long totalMemMb;
    public final String lowEndReason;

    private VendorProfile(String family, String detail, boolean vendorTuned,
                          boolean colorOs, boolean tideEngine, boolean fanxingCompiler,
                          boolean gameKernel, boolean crossPort, boolean customRom, boolean gsi,
                          boolean unlockedBootloader, boolean lowEnd, boolean watch, boolean tv,
                          long totalMemMb, String lowEndReason) {
        this.family = family;
        this.detail = detail;
        this.vendorTuned = vendorTuned;
        this.colorOs = colorOs;
        this.tideEngine = tideEngine;
        this.fanxingCompiler = fanxingCompiler;
        this.gameKernel = gameKernel;
        this.crossPort = crossPort;
        this.customRom = customRom;
        this.gsi = gsi;
        this.unlockedBootloader = unlockedBootloader;
        this.lowEnd = lowEnd;
        this.watch = watch;
        this.tv = tv;
        this.totalMemMb = totalMemMb;
        this.lowEndReason = lowEndReason;
    }

    public static VendorProfile detect(Context context) {
        Map<String, String> props = readProps();
        String brand = (Build.MANUFACTURER + " " + Build.BRAND + " " + Build.MODEL)
                .toLowerCase(Locale.US);

        String oplusVersion = first(props,
                "ro.build.version.oplusrom",
                "ro.build.version.oplusrom.display",
                "ro.build.version.opporom",
                "ro.build.version.coloros",
                "ro.build.version.realmeui",
                "ro.oplus.version",
                "ro.oplus.ota.version");
        boolean oplusBrand = brand.contains("oppo") || brand.contains("oneplus")
                || brand.contains("realme") || brand.contains("oplus");
        boolean oplusFamily = oplusBrand || oplusVersion.length() > 0;
        boolean colorOs = oplusFamily && (oplusVersion.length() > 0
                || brand.contains("oppo") || brand.contains("realme")
                || brand.contains("oplus") || brand.contains("oneplus"));
        int colorMajor = majorNumber(oplusVersion);
        boolean tide = colorOs && colorMajor >= 15;
        boolean fanxing = colorOs && colorMajor >= 16;
        boolean onePlus = brand.contains("oneplus");
        boolean gameKernel = onePlus && colorOs && colorMajor >= 15;
        String hardwareBrand = (props.get("ro.product.vendor.brand") + " "
                + props.get("ro.product.odm.brand") + " "
                + props.get("ro.product.original.brand")).toLowerCase(Locale.US);
        boolean foreignHardware = hardwareBrand.contains("xiaomi")
                || hardwareBrand.contains("redmi") || hardwareBrand.contains("poco")
                || hardwareBrand.contains("vivo") || hardwareBrand.contains("iqoo")
                || hardwareBrand.contains("honor") || hardwareBrand.contains("huawei")
                || hardwareBrand.contains("samsung") || hardwareBrand.contains("motorola")
                || hardwareBrand.contains("lenovo") || hardwareBrand.contains("nothing");
        boolean crossPort = oplusFamily && (!oplusBrand || foreignHardware);

        String romId = (props.get("ro.build.display.id") + " "
                + props.get("ro.modversion") + " "
                + props.get("ro.build.version.incremental") + " "
                + props.get("ro.build.fingerprint") + " "
                + props.get("ro.build.description")).toLowerCase(Locale.US);
        String buildTags = (props.get("ro.build.tags") + " "
                + props.get("ro.build.type")).toLowerCase(Locale.US);
        boolean romProp = hasAny(props, "ro.modversion", "ro.lineage.version",
                "ro.crdroid.version", "ro.evolution.version", "ro.havoc.version",
                "ro.aicp.version");
        boolean romNamed = containsAny(romId, "lineage", "crdroid", "evolution",
                "arrow", "dotos", "pixel experience", "pixel_experience",
                "havoc", "aicp", "phh", "gsi", "treble");
        boolean testKeys = buildTags.contains("test-keys") && buildTags.contains("userdebug");
        boolean customRom = romProp || romNamed || testKeys;
        String productId = (props.get("ro.build.product") + " "
                + props.get("ro.product.name") + " "
                + props.get("ro.build.fingerprint")).toLowerCase(Locale.US);
        boolean gsi = containsAny(productId, "gsi", "treble", "phh")
                || productId.contains("generic/");
        String verified = props.get("ro.boot.verifiedbootstate").toLowerCase(Locale.US);
        boolean unlocked = "orange".equals(verified) || "yellow".equals(verified)
                || "0".equals(props.get("ro.boot.flash.locked"))
                || "unlocked".equals(props.get("ro.boot.vbmeta.device_state").toLowerCase(Locale.US));

        String family;
        String detail;
        if (oplusFamily) {
            family = crossPort ? "ColorOS 移植 / OPPO 系"
                    : (colorOs ? "OPPO 系 / ColorOS" : "OPPO 系 / 一加");
            StringBuilder d = new StringBuilder(colorOs ? "ColorOS" : "OxygenOS");
            String v = cleanVersion(oplusVersion);
            if (v.length() > 0) d.append(' ').append(v);
            if (tide) d.append(" · 潮汐/极光");
            if (fanxing) d.append(" · 繁星编译器");
            if (gameKernel) d.append(" · 风驰游戏内核");
            if (crossPort) d.append(" · 跨品牌移植");
            detail = d.toString();
        } else if (hasAny(props, "ro.miui.ui.version.name", "ro.mi.os.version.name",
                "ro.miui.ui.version.code", "ro.mi.os.version.code")) {
            family = "小米 / Redmi / POCO";
            String v = first(props, "ro.mi.os.version.name", "ro.miui.ui.version.name");
            detail = "HyperOS / MIUI" + (v.length() > 0 ? " " + v : "");
        } else if (hasAny(props, "ro.vivo.os.version", "ro.vivo.os.name",
                "ro.vivo.product.version")) {
            family = "vivo / iQOO";
            detail = "OriginOS / Funtouch";
        } else if (hasAny(props, "ro.build.version.magic") || brand.contains("honor")) {
            family = "荣耀 / 华为";
            detail = "MagicOS / EMUI";
        } else if (hasAny(props, "ro.build.version.emui") || brand.contains("huawei")) {
            family = "荣耀 / 华为";
            detail = "EMUI / HarmonyOS(Android)";
        } else if (hasAny(props, "ro.build.version.flyme", "ro.flyme.version")
                || brand.contains("meizu")) {
            family = "魅族";
            detail = "Flyme";
        } else if (hasAny(props, "ro.build.version.oneui") || brand.contains("samsung")) {
            family = "三星";
            detail = "One UI";
        } else if (brand.contains("redmagic") || brand.contains("nubia")) {
            family = "红魔 / 努比亚";
            detail = "红魔 / 努比亚游戏调度";
        } else if (brand.contains("xiaomi") || brand.contains("redmi")
                || brand.contains("poco") || brand.contains("blackshark")) {
            family = "小米 / Redmi / POCO";
            detail = "MIUI / HyperOS 兼容";
        } else if (brand.contains("vivo") || brand.contains("iqoo")) {
            family = "vivo / iQOO";
            detail = "OriginOS / Funtouch 兼容";
        } else if (brand.contains("asus")) {
            family = "华硕 ROG";
            detail = "ROG 游戏调度";
        } else if (brand.contains("lenovo") || brand.contains("motorola")) {
            family = "联想 / Moto";
            detail = "厂商调度兼容";
        } else if (brand.contains("google")) {
            family = "Google Pixel";
            detail = "原生 Android";
        } else {
            family = "AOSP / 原生";
            detail = "原生 Android";
        }

        if (customRom || gsi) {
            detail = detail + " · 自定义 ROM/GSI";
        } else if (unlocked) {
            detail = detail + " · 已解锁 BL";
        }

        boolean vendorTuned = family.indexOf("AOSP") < 0;

        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        try { am.getMemoryInfo(mi); } catch (Throwable ignored) { }
        long totalMb = mi.totalMem / (1024L * 1024L);
        boolean apiLowRam = false;
        try { apiLowRam = am.isLowRamDevice(); } catch (Throwable ignored) { }
        boolean lowRamProp = truthy(props.get("ro.config.low_ram"))
                || truthy(props.get("ro.config.go"));
        String characteristics = (props.get("ro.build.characteristics") + " "
                + props.get("ro.product.characteristics")).toLowerCase(Locale.US);
        boolean lowRamFlag = characteristics.contains("lowram")
                || characteristics.contains("low_ram") || characteristics.contains("go");

        int uiMode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_TYPE_MASK;
        boolean watch = uiMode == Configuration.UI_MODE_TYPE_WATCH;
        boolean tv = uiMode == Configuration.UI_MODE_TYPE_TELEVISION;

        StringBuilder why = new StringBuilder();
        if (apiLowRam) why.append("系统低内存标记");
        if (lowRamProp || lowRamFlag) {
            if (why.length() > 0) why.append("、");
            why.append("low_ram 属性");
        }
        if (totalMb > 0 && totalMb <= 1536) {
            if (why.length() > 0) why.append("、");
            why.append(totalMb).append("MB 内存");
        }
        if (watch) {
            if (why.length() > 0) why.append("、");
            why.append("手表");
        }
        if (tv && totalMb > 0 && totalMb <= 2048) {
            if (why.length() > 0) why.append("、");
            why.append("TV / 盒子");
        }
        boolean lowEnd = apiLowRam || lowRamProp || lowRamFlag
                || (totalMb > 0 && totalMb <= 1536) || watch
                || (tv && totalMb > 0 && totalMb <= 2048);

        return new VendorProfile(family, detail, vendorTuned, colorOs, tide, fanxing,
                gameKernel, crossPort, customRom, gsi, unlocked, lowEnd, watch, tv,
                totalMb, why.length() == 0 ? "" : why.toString());
    }

    /** 用于结果文案的短名称。 */
    public String shortName() {
        if (customRom || gsi) return "自定义 ROM/GSI";
        if (unlockedBootloader) return "已解锁 BL";
        if (fanxingCompiler) return "ColorOS 繁星编译器";
        if (gameKernel) return "ColorOS 风驰/游戏调度";
        if (colorOs && tideEngine) return "ColorOS 潮汐/极光";
        if (colorOs) return "ColorOS";
        if (vendorTuned) return family;
        if (lowEnd) return "低内存设备";
        return "原生 Android";
    }

    /** 这次为什么没有做某一层操作。 */
    public String policyText() {
        if (lowEnd) {
            return "低内存适配：只做轻量清理，不跑深扫描、不常驻保活、不清空系统页缓存";
        }
        if (customRom || gsi) {
            return "自定义 ROM/GSI 适配：保留系统调度，不写 governor、不清页缓存、不盲写 /sys";
        }
        if (unlockedBootloader) {
            return "已解锁 BL 适配：保留系统调度，不写 governor、不盲写 /sys";
        }
        if (fanxingCompiler) {
            return "繁星编译器适配：保留厂商 Java/底层融合编译链，不跑 dexopt、不清编译缓存、不写 governor、不丢页缓存";
        }
        if (gameKernel) {
            return "风驰游戏内核适配：保留厂商 CPU/GPU/触控调度，只做框架层后台整理";
        }
        if (colorOs) {
            return tideEngine
                    ? "潮汐/极光适配：保留厂商调度，不写 governor、不丢页缓存"
                    : "ColorOS 适配：保留厂商调度，只做框架层后台整理";
        }
        if (vendorTuned) {
            return family + " 适配：保留厂商调度，不覆盖 governor";
        }
        return "原生 Android：可以使用保守调度";
    }

    /** 厂商已经接管调度时，XSE 不再写 governor。 */
    public boolean preserveScheduler() {
        return vendorTuned || gameKernel || customRom || gsi || unlockedBootloader;
    }

    /** vendor 调度/低内存设备上，drop_caches 会让缓存重新加载，反而卡顿。 */
    public boolean skipPageCacheDrop() {
        return vendorTuned || gameKernel || customRom || gsi || unlockedBootloader || lowEnd;
    }

    /** 弱 CPU / 厂商已有存储优化时，不在普通按钮里跑 fstrim。 */
    public boolean skipFstrim() {
        return vendorTuned || colorOs || customRom || gsi || unlockedBootloader || lowEnd;
    }

    /** 只有原生 Android 的非低端设备，才尝试保守 governor。 */
    public boolean allowGovernorWrite() {
        return !preserveScheduler() && !lowEnd && !crossPort;
    }

    /** 低内存设备不启动常驻保活服务，避免反而占内存。 */
    public boolean allowKeepAliveService() {
        return !lowEnd;
    }

    private static boolean containsAny(String s, String... keys) {
        for (String key : keys) {
            if (s.contains(key)) return true;
        }
        return false;
    }

    private static boolean hasAny(Map<String, String> props, String... keys) {
        for (String key : keys) {
            String v = props.get(key);
            if (v != null && v.trim().length() > 0) return true;
        }
        return false;
    }

    private static String first(Map<String, String> props, String... keys) {
        for (String key : keys) {
            String v = props.get(key);
            if (v != null && v.trim().length() > 0) return v.trim();
        }
        return "";
    }

    private static boolean truthy(String value) {
        if (value == null) return false;
        String v = value.trim().toLowerCase(Locale.US);
        return v.equals("1") || v.equals("true") || v.equals("yes") || v.equals("on");
    }

    private static int majorNumber(String version) {
        if (version == null) return 0;
        int start = -1;
        for (int i = 0; i < version.length(); i++) {
            char c = version.charAt(i);
            if (c >= '0' && c <= '9') { start = i; break; }
        }
        if (start < 0) return 0;
        int end = start;
        while (end < version.length() && version.charAt(end) >= '0'
                && version.charAt(end) <= '9') end++;
        try { return Integer.parseInt(version.substring(start, end)); }
        catch (Throwable t) { return 0; }
    }

    private static String cleanVersion(String version) {
        if (version == null) return "";
        String v = version.trim();
        while (v.length() > 0 && (v.charAt(0) == 'V' || v.charAt(0) == 'v')) {
            v = v.substring(1).trim();
        }
        return v;
    }

    private static Map<String, String> readProps() {
        Map<String, String> map = new HashMap<String, String>();
        Process p = null;
        BufferedReader r = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"/system/bin/getprop"});
            r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.startsWith("[")) continue;
                int split = line.indexOf("]: [");
                if (split <= 1) continue;
                String key = line.substring(1, split).trim();
                String value = line.substring(split + 4);
                if (value.endsWith("]")) value = value.substring(0, value.length() - 1);
                if (key.length() > 0) map.put(key, value.trim());
            }
            p.waitFor();
        } catch (Throwable ignored) {
        } finally {
            try { if (r != null) r.close(); } catch (Throwable ignored) { }
            if (p != null) p.destroy();
        }
        return map;
    }
}
