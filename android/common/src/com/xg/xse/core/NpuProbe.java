package com.xg.xse.core;

import android.os.Build;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * NPU / 加速器探测。
 *
 * 只做"有没有、走哪条后端"的判断，不承诺性能数字 —— 没测过的数字不发。
 */
public final class NpuProbe {

    public static final int BACKEND_NONE = 0;
    public static final int BACKEND_NNAPI = 1;
    public static final int BACKEND_QNN = 2;
    public static final int BACKEND_NEUROPILOT = 3;
    public static final int BACKEND_EXYNOS = 4;

    private static volatile NpuProbe sInstance;

    private final List<String> nodes = new ArrayList<String>();
    private String vendor = "unknown";
    private String gpu = "unknown";
    private int backend = BACKEND_NONE;
    private boolean nnapiPresent;

    private NpuProbe() {
    }

    public static NpuProbe get() {
        NpuProbe p = sInstance;
        if (p == null) {
            synchronized (NpuProbe.class) {
                p = sInstance;
                if (p == null) {
                    p = new NpuProbe();
                    p.scan();
                    sInstance = p;
                }
            }
        }
        return p;
    }

    public boolean available() {
        return backend != BACKEND_NONE;
    }

    public int backend() {
        return backend;
    }

    public String vendor() {
        return vendor;
    }

    public String gpu() {
        return gpu;
    }

    public String backendName() {
        switch (backend) {
            case BACKEND_QNN:
                return "QNN HTP";
            case BACKEND_NEUROPILOT:
                return "NeuroPilot";
            case BACKEND_EXYNOS:
                return "Exynos AI";
            case BACKEND_NNAPI:
                return "NNAPI";
            default:
                return "无";
        }
    }

    /** 状态行用：NPU 可用 / 无 NPU。 */
    public String summary() {
        return available() ? ("NPU 可用 · " + backendName()) : "无 NPU";
    }

    public List<String> nodes() {
        return nodes;
    }

    // ---------------------------------------------------------------- 扫描

    private void scan() {
        String hardware = safe(Build.HARDWARE).toLowerCase();
        String board = safe(Build.BOARD).toLowerCase();
        String platform = safe(KernelBridge.platform()).toLowerCase();
        String manu = safe(Build.MANUFACTURER).toLowerCase();

        if (platform.contains("sm") || hardware.contains("qcom") || board.contains("qcom")
                || manu.contains("qualcomm")) {
            vendor = "Qualcomm";
        } else if (platform.contains("mt") || hardware.contains("mt") || board.contains("mt")
                || manu.contains("mediatek")) {
            vendor = "MediaTek";
        } else if (hardware.contains("exynos") || board.contains("exynos")
                || platform.contains("exynos")) {
            vendor = "Samsung";
        } else if (hardware.contains("kirin") || platform.contains("kirin")
                || manu.contains("huawei")) {
            vendor = "HiSilicon";
        } else if (hardware.contains("tensor") || manu.contains("google")) {
            vendor = "Google";
        } else {
            vendor = manu.length() > 0 ? manu : "unknown";
        }

        gpu = firstNonNull(
                KernelBridge.readFile("/sys/class/kgsl/kgsl-3d0/gpu_model"),
                KernelBridge.readFile("/sys/class/misc/mali0/device/gpuinfo"),
                "unknown");

        // 设备节点
        checkNode("/dev/kgsl-3d0");
        checkNode("/dev/mali0");
        checkNode("/dev/dri/renderD128");
        checkNode("/dev/uhd");
        checkNode("/dev/vpu");

        // NNAPI 运行时
        nnapiPresent = new File("/system/lib64/libneuralnetworks.so").exists()
                || new File("/system/lib/libneuralnetworks.so").exists();
        if (Build.VERSION.SDK_INT >= 27) {
            nnapiPresent = true; // API 27+ 系统必然带 NNAPI
        }

        // 厂商后端
        if (vendor.equals("Qualcomm") && (new File("/vendor/lib64/libQnnHtp.so").exists()
                || new File("/vendor/lib64/libQnnHtpV68Stub.so").exists()
                || new File("/vendor/lib64/libQnnHtpV69Stub.so").exists()
                || new File("/vendor/lib64/libQnnHtpV73Stub.so").exists())) {
            backend = BACKEND_QNN;
        } else if (vendor.equals("MediaTek")
                && new File("/vendor/lib64/libneuropilot.so").exists()) {
            backend = BACKEND_NEUROPILOT;
        } else if (vendor.equals("Samsung")
                && new File("/vendor/lib64/libsenn.so").exists()) {
            backend = BACKEND_EXYNOS;
        } else if (nnapiPresent) {
            backend = BACKEND_NNAPI;
        }
    }

    private void checkNode(String path) {
        if (new File(path).exists()) {
            nodes.add(path);
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String firstNonNull(String... vals) {
        for (String v : vals) {
            if (v != null && v.length() > 0 && !v.equals("unknown")) {
                return v;
            }
        }
        return "unknown";
    }
}
