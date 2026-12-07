package com.xg.xse.core;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 指令集能力探测。
 *
 * 只读 /proc/cpuinfo 的 Features 行，不做任何"猜机型"。
 * 分四档，缺档降级，绝不因为不支持某一档就拒绝运行。
 */
public final class IsaProbe {

    public static final int TIER_L0 = 0; // ARMv8 基线：NEON
    public static final int TIER_L1 = 1; // CRC32 / AES / SHA / PMULL
    public static final int TIER_L2 = 2; // dotprod / fp16 / i8mm / bf16
    public static final int TIER_L3 = 3; // SVE / SVE2

    private static volatile IsaProbe sInstance;

    private final Set<String> features = new LinkedHashSet<String>();
    private int tier = TIER_L0;
    private String arch = "unknown";

    private IsaProbe() {
    }

    public static IsaProbe get() {
        IsaProbe p = sInstance;
        if (p == null) {
            synchronized (IsaProbe.class) {
                p = sInstance;
                if (p == null) {
                    p = new IsaProbe();
                    p.scan();
                    sInstance = p;
                }
            }
        }
        return p;
    }

    public int tier() {
        return tier;
    }

    public String arch() {
        return arch;
    }

    public boolean has(String feature) {
        return features.contains(feature);
    }

    public Set<String> all() {
        return features;
    }

    /** 一句话摘要：给状态行和诊断报告用。 */
    public String summary() {
        return "指令集 L" + tier + "（" + tierName() + "）";
    }

    public String tierName() {
        switch (tier) {
            case TIER_L3:
                return "SVE2";
            case TIER_L2:
                return "DOT/I8MM";
            case TIER_L1:
                return "CRC/AES";
            default:
                return "NEON";
        }
    }

    /** 本档新增的关键特性，报告里列出来。 */
    public String tierHighlights() {
        StringBuilder sb = new StringBuilder();
        String[] keys;
        switch (tier) {
            case TIER_L3:
                keys = new String[]{"sve2", "sve", "svei8mm", "svebf16", "i8mm", "bf16", "asimddp", "asimdfhm"};
                break;
            case TIER_L2:
                keys = new String[]{"i8mm", "bf16", "asimddp", "asimdfhm", "fp16"};
                break;
            case TIER_L1:
                keys = new String[]{"crc32", "aes", "sha1", "sha2", "pmull"};
                break;
            default:
                keys = new String[]{"asimd", "fp"};
                break;
        }
        for (String k : keys) {
            if (features.contains(k)) {
                if (sb.length() > 0) {
                    sb.append(" / ");
                }
                sb.append(k);
            }
        }
        return sb.length() == 0 ? "无扩展" : sb.toString();
    }

    // ---------------------------------------------------------------- 扫描

    private void scan() {
        List<String> lines = KernelBridge.readLines("/proc/cpuinfo");
        String featuresLine = null;
        String archLine = null;
        String modelLine = null;
        for (String line : lines) {
            int colon = line.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            String val = line.substring(colon + 1).trim();
            if (key.equalsIgnoreCase("Features")) {
                featuresLine = val;
                break;
            }
            if (key.equalsIgnoreCase("CPU architecture")) {
                archLine = val;
            }
            if (key.equalsIgnoreCase("model name")) {
                modelLine = val;
            }
        }
        if (archLine != null) {
            arch = "ARMv" + archLine;
        } else if (modelLine != null) {
            arch = modelLine;
        }

        if (featuresLine != null) {
            String[] parts = featuresLine.split(" ");
            for (String p : parts) {
                if (p.length() > 0) {
                    features.add(p.trim().toLowerCase());
                }
            }
        }

        // 分档
        if (features.contains("sve2") || features.contains("sve")) {
            tier = TIER_L3;
        } else if (features.contains("i8mm") || features.contains("asimddp")
                || features.contains("asimdfhm") || features.contains("bf16")) {
            tier = TIER_L2;
        } else if (features.contains("crc32") || features.contains("aes")
                || features.contains("sha2") || features.contains("pmull")) {
            tier = TIER_L1;
        } else {
            tier = TIER_L0;
        }
    }
}
