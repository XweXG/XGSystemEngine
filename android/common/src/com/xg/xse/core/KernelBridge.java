package com.xg.xse.core;

import android.content.Context;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内核接口层。
 *
 * 设计原则：
 * 1. 只读探测永远可用；
 * 2. 写入必须走白名单，且写前存快照、写后回读校验；
 * 3. 无 root 时一律降级为 READONLY，绝不假装成功。
 */
public final class KernelBridge {

    public static final int MODE_UNKNOWN = 0;
    public static final int MODE_READONLY = 1;
    public static final int MODE_ROOT = 2;

    public static final int SCENE_DAILY = 0;
    public static final int SCENE_GAME = 1;
    public static final int SCENE_POWER = 2;

    private static final Object LOCK = new Object();
    private static final Map<String, String> SNAPSHOT = new LinkedHashMap<String, String>();
    private static File sSnapshotFile;

    private static volatile int sMode = MODE_UNKNOWN;
    private static volatile boolean sInited = false;
    private static String sKernelVersion = "unknown";
    private static String sSoc = "unknown";
    private static String sPlatform = "unknown";
    private static boolean sCgroupV2 = false;

    private KernelBridge() {
    }

    // ---------------------------------------------------------------- 探测

    public static void init(Context ctx) {
        if (sInited) {
            return;
        }
        synchronized (LOCK) {
            if (sInited) {
                return;
            }
            sKernelVersion = readFile("/proc/version");
            if (sKernelVersion == null) {
                sKernelVersion = "unknown";
            }
            if (ctx != null) {
                sSnapshotFile = new File(ctx.getFilesDir(), "kernel-snapshot.tsv");
            }
            sPlatform = firstNonNull(
                    readFile("/sys/devices/soc0/machine"),
                    readFile("/sys/devices/soc0/platform"),
                    Build.HARDWARE);
            sSoc = firstNonNull(
                    readFile("/sys/devices/soc0/soc_id"),
                    readFile("/sys/devices/soc0/family"),
                    Build.BOARD);
            sCgroupV2 = new File("/sys/fs/cgroup/cgroup.controllers").exists();
            sMode = detectRoot() ? MODE_ROOT : MODE_READONLY;
            sInited = true;
        }
    }

    public static int mode() {
        return sMode;
    }

    public static boolean canWrite() {
        return sMode == MODE_ROOT;
    }

    public static String kernelVersion() {
        return sKernelVersion;
    }

    public static String soc() {
        return sSoc;
    }

    public static String platform() {
        return sPlatform;
    }

    public static boolean cgroupV2() {
        return sCgroupV2;
    }

    /** 用 su 执行一条只读命令，800ms 内没回就判定无 root，避免卡首屏。 */
    private static boolean detectRoot() {
        final boolean[] ok = new boolean[]{false};
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                Process p = null;
                try {
                    p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
                    BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                    String line = r.readLine();
                    r.close();
                    ok[0] = line != null && line.contains("uid=0");
                } catch (Throwable ignore) {
                    ok[0] = false;
                } finally {
                    if (p != null) {
                        try {
                            p.destroy();
                        } catch (Throwable ignore) {
                        }
                    }
                }
            }
        }, "xse-root-probe");
        t.setDaemon(true);
        t.start();
        try {
            t.join(800);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ok[0];
    }

    // ---------------------------------------------------------------- 读

    public static String readFile(String path) {
        if (path == null) {
            return null;
        }
        FileInputStream in = null;
        BufferedReader br = null;
        try {
            in = new FileInputStream(path);
            br = new BufferedReader(new InputStreamReader(in));
            String s = br.readLine();
            return s == null ? null : s.trim();
        } catch (Throwable ignore) {
            return null;
        } finally {
            closeQuietly(br);
            closeQuietly(in);
        }
    }

    public static List<String> readLines(String path) {
        List<String> out = new ArrayList<String>();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(path)));
            String s;
            while ((s = br.readLine()) != null) {
                out.add(s);
            }
        } catch (Throwable ignore) {
            // 返回已读到的部分
        } finally {
            closeQuietly(br);
        }
        return out;
    }

    // ---------------------------------------------------------------- 写

    /**
     * 白名单。只有这些前缀允许写，其余一律拒绝 —— 防止手滑写坏设备树节点。
     */
    private static boolean allowed(String path) {
        if (path == null || path.length() < 8) {
            return false;
        }
        if (path.indexOf("..") >= 0 || path.indexOf('\n') >= 0 || path.indexOf('\r') >= 0) {
            return false;
        }
        return path.startsWith("/sys/devices/system/cpu/")
                || path.startsWith("/sys/class/kgsl/")
                || path.startsWith("/sys/class/devfreq/")
                || path.startsWith("/sys/block/")
                || path.startsWith("/proc/sys/vm/")
                || path.startsWith("/proc/sys/kernel/")
                || path.startsWith("/sys/module/lowmemorykiller/")
                || path.startsWith("/sys/fs/cgroup/");
    }

    /**
     * 写入并回读校验。返回 true 表示确实生效。
     */
    public static boolean writeChecked(String path, String value) {
        if (!allowed(path) || value == null) {
            return false;
        }
        String before = readFile(path);
        if (before == null) {
            return false; // 节点不存在
        }
        synchronized (LOCK) {
            if (!SNAPSHOT.containsKey(path)) {
                SNAPSHOT.put(path, before);
            }
        }
        if (!rawWrite(path, value)) {
            return false;
        }
        String after = readFile(path);
        if (after == null || !after.equals(value)) {
            rawWrite(path, before);
            return false;
        }
        return true;
    }

    private static boolean rawWrite(String path, String value) {
        // 第一优先：直接写（部分机型 /sys 节点对 shell 组可写）
        if (directWrite(path, value)) {
            return true;
        }
        // 第二优先：su 写
        if (sMode != MODE_ROOT) {
            return false;
        }
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", "echo '" + value + "' > " + path});
            p.waitFor();
            return p.exitValue() == 0;
        } catch (Throwable ignore) {
            return false;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private static boolean directWrite(String path, String value) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(path);
            out.write((value + "\n").getBytes("UTF-8"));
            out.flush();
            return true;
        } catch (Throwable ignore) {
            return false;
        } finally {
            closeQuietly(out);
        }
    }

    /** 把本次会话写过的节点全部还原；失败的条目保留，下次还能重试。 */
    public static int rollbackAll() {
        int n = 0;
        synchronized (LOCK) {
            Iterator<Map.Entry<String, String>> it = SNAPSHOT.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, String> e = it.next();
                if (rawWrite(e.getKey(), e.getValue())) {
                    it.remove();
                    n++;
                }
            }
            if (SNAPSHOT.isEmpty() && sSnapshotFile != null) {
                //noinspection ResultOfMethodCallIgnored
                sSnapshotFile.delete();
            }
        }
        return n;
    }

    public static int pending() {
        synchronized (LOCK) {
            return SNAPSHOT.size();
        }
    }

    /** 把快照落盘，供进程被杀后下次启动还原。已有落盘快照时不覆盖，保留更早的原始值。 */
    public static void persist(Context ctx) {
        if (ctx != null) {
            synchronized (LOCK) {
                if (sSnapshotFile == null) {
                    sSnapshotFile = new File(ctx.getFilesDir(), "kernel-snapshot.tsv");
                }
            }
        }
        synchronized (LOCK) {
            if (SNAPSHOT.isEmpty() || sSnapshotFile == null || sSnapshotFile.exists()) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : SNAPSHOT.entrySet()) {
                sb.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
            }
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(sSnapshotFile);
                out.write(sb.toString().getBytes("UTF-8"));
                out.flush();
            } catch (Throwable ignore) {
            } finally {
                closeQuietly(out);
            }
        }
    }

    /**
     * 上次进程被杀/被系统回收时留下的锁频快照，启动后先还原一遍。
     * 全部写回成功才删文件；失败保留，下一次有 root 时继续重试。
     */
    public static int restorePersisted(Context ctx) {
        init(ctx);
        File f;
        synchronized (LOCK) {
            f = sSnapshotFile;
        }
        if (f == null || !f.exists()) return 0;
        List<String> lines = readLines(f.getAbsolutePath());
        int total = 0, ok = 0;
        for (String line : lines) {
            if (line == null || line.length() == 0 || line.charAt(0) == '#') continue;
            int tab = line.indexOf('\t');
            if (tab <= 0 || tab + 1 >= line.length()) continue;
            total++;
            if (rawWrite(line.substring(0, tab), line.substring(tab + 1))) ok++;
        }
        if (total == 0 || ok == total) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        return ok;
    }

    // ---------------------------------------------------------------- 场景

    /**
     * 按场景把参数写下去。返回实际生效条数 / 尝试条数。
     */
    public static int[] applyScene(int scene) {
        CpuTopology topo = CpuTopology.get();
        int attempted = 0;
        int applied = 0;

        for (int i = 0; i < topo.clusterCount(); i++) {
            CpuTopology.Cluster c = topo.cluster(i);
            String gov = scene == SCENE_POWER ? "powersave" : "schedutil";
            for (int cpu : c.cpus) {
                String base = "/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/";
                attempted++;
                if (writeChecked(base + "scaling_governor", gov)) {
                    applied++;
                }
                // 频率：游戏放开上限，省电中档封顶
                attempted++;
                if (writeChecked(base + "scaling_max_freq", String.valueOf(c.maxKhz))) {
                    applied++;
                }
                if (scene == SCENE_POWER) {
                    attempted++;
                    if (writeChecked(base + "scaling_max_freq",
                            String.valueOf((c.minKhz + c.maxKhz) / 2))) {
                        applied++;
                    }
                }
            }
        }

        if (scene == SCENE_GAME) {
            attempted++;
            if (writeChecked("/proc/sys/vm/swappiness", "60")) {
                applied++;
            }
        } else if (scene == SCENE_POWER) {
            attempted++;
            if (writeChecked("/proc/sys/vm/swappiness", "160")) {
                applied++;
            }
        } else {
            attempted++;
            if (writeChecked("/proc/sys/vm/swappiness", "100")) {
                applied++;
            }
        }
        return new int[]{applied, attempted};
    }

    // ---------------------------------------------------------------- 杂项

    private static String firstNonNull(String... vals) {
        for (String v : vals) {
            if (v != null && v.length() > 0) {
                return v;
            }
        }
        return "unknown";
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (Throwable ignore) {
            }
        }
    }
}
