package com.xg.xse.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * CPU 拓扑识别。
 *
 * 不猜机型，只读内核暴露的事实：
 *   /sys/devices/system/cpu/cpu{n}/cpu_capacity       EAS 算力值（最可靠）
 *   /sys/devices/system/cpu/cpu{n}/cpufreq/cpuinfo_max_freq
 *   /sys/devices/system/cpu/cpu{n}/topology/core_id
 *
 * 判据：容量档 >= 2 且最高/最低 >= 1.35 → 真大小核；否则按频率台阶退化。
 */
public final class CpuTopology {

    public static final class Cluster {
        public final List<Integer> cpus = new ArrayList<Integer>();
        public int maxKhz;
        public int minKhz;
        public int capacity;
        public boolean prime;
        public String label = "";
    }

    private static volatile CpuTopology sInstance;

    private final List<Cluster> clusters = new ArrayList<Cluster>();
    private int totalCpus;
    private boolean heterogeneous;

    private CpuTopology() {
    }

    public static CpuTopology get() {
        CpuTopology t = sInstance;
        if (t == null) {
            synchronized (CpuTopology.class) {
                t = sInstance;
                if (t == null) {
                    t = new CpuTopology();
                    t.scan();
                    sInstance = t;
                }
            }
        }
        return t;
    }

    public int clusterCount() {
        return clusters.size();
    }

    public Cluster cluster(int i) {
        return clusters.get(i);
    }

    public int totalCpus() {
        return totalCpus;
    }

    public boolean heterogeneous() {
        return heterogeneous;
    }

    /** 一句话摘要，给首页状态行用。 */
    public String summary() {
        if (clusters.isEmpty()) {
            return "拓扑未知";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(clusters.size()).append(" 簇");
        if (heterogeneous) {
            sb.append(" · ").append(labels());
        } else {
            sb.append(" · 同构");
        }
        return sb.toString();
    }

    private String labels() {
        int big = 0;
        for (Cluster c : clusters) {
            if (c.prime) {
                big++;
            }
        }
        return big > 0 ? "大小核" : "多档";
    }

    // ---------------------------------------------------------------- 扫描

    private void scan() {
        List<Integer> online = new ArrayList<Integer>();
        for (int cpu = 0; cpu < 32; cpu++) {
            String base = "/sys/devices/system/cpu/cpu" + cpu;
            if (!new java.io.File(base).exists()) {
                continue;
            }
            String present = KernelBridge.readFile(base + "/present");
            if (present != null && present.equals("0")) {
                continue;
            }
            online.add(Integer.valueOf(cpu));
        }
        totalCpus = online.size();
        if (online.isEmpty()) {
            Cluster c = new Cluster();
            c.cpus.add(Integer.valueOf(0));
            c.maxKhz = cpuMaxKhz(0);
            c.minKhz = c.maxKhz;
            c.capacity = 1024;
            c.label = "CPU0";
            clusters.add(c);
            return;
        }

        // 每核采一份
        List<int[]> rows = new ArrayList<int[]>(); // {cpu, capacity, maxKhz, minKhz}
        for (Integer id : online) {
            int cpu = id.intValue();
            int cap = parseInt(KernelBridge.readFile(
                    "/sys/devices/system/cpu/cpu" + cpu + "/cpu_capacity"), 0);
            int max = cpuMaxKhz(cpu);
            int min = cpuMinKhz(cpu);
            rows.add(new int[]{cpu, cap, max, min});
        }

        // 按容量（缺省则按最高频）降序
        Collections.sort(rows, new Comparator<int[]>() {
            @Override
            public int compare(int[] a, int[] b) {
                int ka = a[1] > 0 ? a[1] : a[2];
                int kb = b[1] > 0 ? b[1] : b[2];
                return kb - ka;
            }
        });

        // 聚类：容量差 < 8% 归为一簇
        for (int[] row : rows) {
            int key = row[1] > 0 ? row[1] : row[2];
            Cluster target = null;
            for (Cluster c : clusters) {
                int ckey = c.capacity > 0 ? c.capacity : c.maxKhz;
                if (c.capacity <= 0) {
                    c.capacity = key;
                }
                int diff = Math.abs(ckey - key);
                int basev = Math.max(ckey, key);
                if (basev > 0 && diff * 100 / basev < 8) {
                    target = c;
                    break;
                }
            }
            if (target == null) {
                target = new Cluster();
                target.capacity = key;
                clusters.add(target);
            }
            target.cpus.add(Integer.valueOf(row[0]));
            if (row[2] > target.maxKhz) {
                target.maxKhz = row[2];
            }
            if (target.minKhz == 0 || (row[3] > 0 && row[3] < target.minKhz)) {
                target.minKhz = row[3];
            }
            if (target.minKhz == 0) {
                target.minKhz = row[2];
            }
        }

        // 定 prime：容量最高那一簇
        if (!clusters.isEmpty()) {
            clusters.get(0).prime = true;
        }

        // 是否真大小核
        if (clusters.size() >= 2) {
            int hi = clusters.get(0).capacity;
            int lo = clusters.get(clusters.size() - 1).capacity;
            if (lo > 0) {
                heterogeneous = (hi * 100 / lo) >= 135;
            }
            if (!heterogeneous) {
                int hiF = clusters.get(0).maxKhz;
                int loF = clusters.get(clusters.size() - 1).maxKhz;
                if (loF > 0) {
                    heterogeneous = (hiF * 100 / loF) >= 135;
                }
            }
        }

        // 打标签
        for (int i = 0; i < clusters.size(); i++) {
            Cluster c = clusters.get(i);
            if (clusters.size() == 1) {
                c.label = "统一";
            } else if (i == 0) {
                c.label = heterogeneous && clusters.size() > 2 ? "超大核" : "大核";
            } else if (i == clusters.size() - 1) {
                c.label = "小核";
            } else {
                c.label = "中核";
            }
        }
    }

    private int cpuMaxKhz(int cpu) {
        String v = KernelBridge.readFile(
                "/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/cpuinfo_max_freq");
        if (v == null) {
            v = KernelBridge.readFile(
                    "/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/scaling_max_freq");
        }
        return parseInt(v, 0);
    }

    private int cpuMinKhz(int cpu) {
        String v = KernelBridge.readFile(
                "/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/cpuinfo_min_freq");
        if (v == null) {
            v = KernelBridge.readFile(
                    "/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/scaling_min_freq");
        }
        return parseInt(v, 0);
    }

    private static int parseInt(String s, int def) {
        if (s == null) {
            return def;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable ignore) {
            return def;
        }
    }
}
