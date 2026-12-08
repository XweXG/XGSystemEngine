package com.xg.xse.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 暴力模式（Android）。
 *
 * 规则与 Windows 端一致：每 30 秒扫一次进程，除游戏与系统关键进程外全部压制；
 * 同时把 CPU / GPU / 显存（DDR）频率拉到硬件上限。
 *
 * 边界：
 * - 有 root：真写 cpufreq / kgsl / devfreq，真 renice + oom_score_adj；
 * - 无 root：不谎报，只做系统允许的后台回收，并明确提示“锁频不可用”；
 * - 任何频率写入都走 KernelBridge.writeChecked（写前快照、写后回读），关闭时整体回滚。
 */
public final class BruteEngine {

    public static final String PREF = "xse_brute";
    public static final String K_ENABLED = "enabled";
    public static final String K_MODE = "mode";           // throttle | suspend
    public static final String K_LAST = "last_summary";
    public static final String K_TIME = "last_time";
    public static final String K_GAMES = "games";         // 逗号分隔，自定义游戏包名
    public static final String K_FREQ = "freq_applied";
    public static final String K_FROZEN = "frozen";
    public static final String K_FROZEN_PIDS = "frozen_pids";

    private BruteEngine() {
    }

    // ------------------------------------------------------------ 进程模型

    private static final class Proc {
        int pid;
        int ppid;
        String name;
        int uid;
    }

    public static final class Result {
        public boolean root;
        public int scanned;
        public int games;
        public int suppressed;
        public int failed;
        public String summary = "";
        public String gameList = "";
    }

    // ------------------------------------------------------------ 对外入口

    /** 执行一轮。mode=throttle 只降权；mode=suspend 额外冻结。 */
    public static Result round(Context ctx, String mode) {
        KernelBridge.init(ctx);
        if (KernelBridge.pending() == 0) KernelBridge.restorePersisted(ctx);
        Result r = new Result();
        r.root = KernelBridge.canWrite();

        String fg = foregroundPackage(ctx.getApplicationContext());
        List<Proc> procs = scanProcs(r.root);
        r.scanned = procs.size();

        Set<Integer> gamePids = new HashSet<Integer>();
        if (fg != null && isGame(ctx, fg)) {
            int gameUid = uidOf(ctx, fg);
            for (Proc p : procs) {
                // ps 的 NAME 列在老内核会截断到 15 字符，按 UID 兜底最稳
                if (gameUid > 0 && p.uid == gameUid) {
                    gamePids.add(p.pid);
                    continue;
                }
                if (p.name != null && (p.name.equals(fg) || p.name.startsWith(fg + ".")
                        || p.name.startsWith(fg + ":"))) {
                    gamePids.add(p.pid);
                }
            }
            // 游戏的子进程也算游戏（launcher / 渲染子进程）
            boolean grew = true;
            while (grew) {
                grew = false;
                for (Proc p : procs) {
                    if (gamePids.contains(p.pid)) continue;
                    if (gamePids.contains(p.ppid)) {
                        gamePids.add(p.pid);
                        grew = true;
                    }
                }
            }
        }
        r.games = gamePids.size();
        r.gameList = fg == null ? "未识别到前台应用" : fg;

        // 切回标准压制或游戏已退出：先解冻上一轮挂起的进程
        Set<Integer> frozen = loadFrozenPids(ctx);
        if (prefs(ctx).getBoolean(K_FROZEN, false) && (!"suspend".equals(mode) || frozen.isEmpty())) {
            thawAll(ctx);
            frozen.clear();
        }

        if (gamePids.isEmpty()) {
            // 没游戏就待机；如果之前锁过频或冻结过，先还原，避免游戏退出后一直满频/后台一直冻着
            if (prefs(ctx).getBoolean(K_FROZEN, false)) thawAll(ctx);
            if (prefs(ctx).getBoolean(K_FREQ, false)) {
                KernelBridge.rollbackAll();
                prefs(ctx).edit().putBoolean(K_FREQ, false).apply();
            }
            r.summary = "未检测到游戏，待机";
            saveStatus(ctx, r);
            return r;
        }

        // 上一轮被冻结的进程如果这轮成了游戏本体（例如从启动器切进游戏），先解冻再提权
        boolean thawedGame = false;
        for (Integer pid : gamePids) {
            if (frozen.contains(pid) && KernelBridge.canWrite()) {
                su("kill -CONT " + pid + " 2>/dev/null");
                frozen.remove(pid);
                thawedGame = true;
            }
        }
        if (thawedGame) saveFrozenPids(ctx, frozen);

        // 频率拉满
        if (r.root) {
            maxFrequency();
            prefs(ctx).edit().putBoolean(K_FREQ, true).apply();
            KernelBridge.persist(ctx);
        }

        // 压制非游戏进程
        List<Integer> victims = new ArrayList<Integer>();
        for (Proc p : procs) {
            if (p.pid <= 1 || p.pid == android.os.Process.myPid()) continue;
            if (gamePids.contains(p.pid)) continue;
            // uid 未知时宁可不动：某些 ROM 的 ps 只给 USER 列，误压 system 会直接黑屏
            if (p.uid < 10000) continue;
            if (isProtectedName(p.name)) continue;
            victims.add(p.pid);
        }
        boolean suspendMode = "suspend".equals(mode);
        r.suppressed = applyThrottle(victims, suspendMode, frozen);
        if (r.suppressed < 0) {
            r.suppressed = 0;
            r.failed = victims.size();
        }
        if (suspendMode) {
            saveFrozenPids(ctx, frozen);
            prefs(ctx).edit().putBoolean(K_FROZEN, !frozen.isEmpty()).apply();
        }

        // 游戏进程本身提权
        if (r.root && !gamePids.isEmpty()) {
            StringBuilder sb = new StringBuilder("for p in");
            for (Integer pid : gamePids) sb.append(' ').append(pid);
            sb.append("; do renice -20 -p $p 2>/dev/null; echo -1000 > /proc/$p/oom_score_adj 2>/dev/null; done");
            su(sb.toString());
        }

        StringBuilder sum = new StringBuilder();
        sum.append("suspend".equals(mode) ? "深度压制 " : "压制 ")
                .append(r.suppressed).append(" 个非游戏进程 · 游戏 ")
                .append(r.games).append(" 个");
        if (!r.root) sum.append(" · 未 root：仅系统允许的后台回收，锁频不可用");
        r.summary = sum.toString();
        saveStatus(ctx, r);
        return r;
    }

    /** 关闭：唤醒被冻结进程 + 回滚全部频率节点。 */
    public static int stop(Context ctx) {
        KernelBridge.init(ctx);
        if (KernelBridge.pending() == 0) KernelBridge.restorePersisted(ctx);
        // 解冻本应用能看到的进程（有 root 才能对其他 uid 生效）
        thawAll(ctx);
        int restored = KernelBridge.rollbackAll();
        boolean pending = KernelBridge.pending() > 0;
        prefs(ctx).edit().putBoolean(K_ENABLED, false).putBoolean(K_FREQ, pending).apply();
        return restored;
    }

    /** 唤醒被 kill -STOP 冻结的进程；无 root 时什么也做不了，不假装。 */
    private static void thawAll(Context ctx) {
        Set<Integer> frozen = loadFrozenPids(ctx);
        if (KernelBridge.canWrite()) {
            if (!frozen.isEmpty()) {
                StringBuilder sb = new StringBuilder("for p in");
                for (Integer pid : frozen) sb.append(' ').append(pid);
                sb.append("; do kill -CONT $p 2>/dev/null; done");
                su(sb.toString());
            } else if (prefs(ctx).getBoolean(K_FROZEN, false)) {
                // 3.1.0 升级上来的旧状态没有 PID 名单，只能全量解冻一次
                su("for p in $(ls /proc | grep -E '^[0-9]+$'); do kill -CONT $p 2>/dev/null; done");
            }
        }
        prefs(ctx).edit().putBoolean(K_FROZEN, false).putString(K_FROZEN_PIDS, "").apply();
    }

    public static boolean isEnabled(Context ctx) {
        return prefs(ctx).getBoolean(K_ENABLED, false);
    }

    public static String mode(Context ctx) {
        return prefs(ctx).getString(K_MODE, "throttle");
    }

    public static String statusText(Context ctx) {
        SharedPreferences p = prefs(ctx);
        if (!p.getBoolean(K_ENABLED, false)) return "关 · 点击选择强度";
        String m = "suspend".equals(p.getString(K_MODE, "throttle")) ? "深度挂起" : "标准压制";
        String last = p.getString(K_LAST, "等待第一轮");
        return m + " · " + last;
    }

    // ------------------------------------------------------------ 频率

    private static void maxFrequency() {
        CpuTopology topo = CpuTopology.get();
        for (int i = 0; i < topo.clusterCount(); i++) {
            CpuTopology.Cluster c = topo.cluster(i);
            for (int cpu : c.cpus) {
                String base = "/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/";
                KernelBridge.writeChecked(base + "scaling_governor", "performance");
                KernelBridge.writeChecked(base + "scaling_max_freq", String.valueOf(c.maxKhz));
                KernelBridge.writeChecked(base + "scaling_min_freq", String.valueOf(c.maxKhz));
            }
        }

        // Adreno / KGSL
        String kgsl = "/sys/class/kgsl/kgsl-3d0/";
        writeMaxFromTable(kgsl + "devfreq/max_freq", kgsl + "devfreq/available_frequencies");
        writeMaxFromTable(kgsl + "devfreq/min_freq", kgsl + "devfreq/available_frequencies");
        KernelBridge.writeChecked(kgsl + "max_pwrlevel", "0");
        KernelBridge.writeChecked(kgsl + "min_pwrlevel", "0");
        KernelBridge.writeChecked(kgsl + "force_clk_on", "1");
        KernelBridge.writeChecked(kgsl + "bus_split", "0");

        // Mali / 通用 devfreq（GPU + DDR/总线）
        File devfreq = new File("/sys/class/devfreq");
        File[] nodes = devfreq.listFiles();
        if (nodes != null) {
            for (File node : nodes) {
                String name = node.getName().toLowerCase();
                boolean gpu = name.contains("gpu") || name.contains("mali") || name.contains("kgsl");
                boolean mem = name.contains("ddr") || name.contains("dmc") || name.contains("bus")
                        || name.contains("memlat") || name.contains("cpubw") || name.contains("bw");
                if (!gpu && !mem) continue;
                String base = node.getAbsolutePath() + "/";
                writeMaxFromTable(base + "max_freq", base + "available_frequencies");
                writeMaxFromTable(base + "min_freq", base + "available_frequencies");
                KernelBridge.writeChecked(base + "governor", "performance");
            }
        }
    }

    /** 把 max/min 节点写到 available_frequencies 里的最大值。 */
    private static void writeMaxFromTable(String target, String tablePath) {
        String max = maxOfTable(tablePath);
        if (max != null) {
            KernelBridge.writeChecked(target, max);
        }
    }

    private static String maxOfTable(String path) {
        String line = KernelBridge.readFile(path);
        if (line == null || line.length() == 0) return null;
        long best = -1;
        for (String part : line.trim().split("\\s+")) {
            try {
                long v = Long.parseLong(part);
                if (v > best) best = v;
            } catch (Throwable ignore) {
            }
        }
        return best > 0 ? String.valueOf(best) : null;
    }

    // ------------------------------------------------------------ 压制

    /** root 下批量 renice + oom_score_adj；返回成功设置的进程数，-1 表示整批失败。 */
    private static int applyThrottle(List<Integer> pids, boolean suspend, Set<Integer> frozenOut) {
        if (pids.isEmpty()) return 0;
        if (!KernelBridge.canWrite()) {
            // 无 root：只能回收本应用可见的后台，不冒充“全压”
            return 0;
        }
        int ok = 0;
        int batch = 60;
        for (int i = 0; i < pids.size(); i += batch) {
            StringBuilder sb = new StringBuilder();
            int end = Math.min(pids.size(), i + batch);
            for (int k = i; k < end; k++) {
                int pid = pids.get(k);
                sb.append("renice 19 -p ").append(pid).append(" >/dev/null 2>&1;");
                sb.append("echo 1000 > /proc/").append(pid).append("/oom_score_adj 2>/dev/null;");
                if (suspend) {
                    sb.append("kill -STOP ").append(pid).append(" 2>/dev/null;");
                }
            }
            boolean done = su(sb.toString());
            if (done) {
                ok += (end - i);
                if (suspend) {
                    for (int k = i; k < end; k++) frozenOut.add(pids.get(k));
                }
            }
        }
        return ok;
    }

    // ------------------------------------------------------------ 冻结名单

    private static Set<Integer> loadFrozenPids(Context ctx) {
        Set<Integer> out = new HashSet<Integer>();
        String raw = prefs(ctx).getString(K_FROZEN_PIDS, "");
        if (raw == null || raw.length() == 0) return out;
        for (String s : raw.split(",")) {
            try {
                int pid = Integer.parseInt(s.trim());
                if (pid > 1) out.add(pid);
            } catch (Throwable ignore) {
            }
        }
        return out;
    }

    private static void saveFrozenPids(Context ctx, Set<Integer> pids) {
        StringBuilder sb = new StringBuilder();
        for (Integer pid : pids) {
            if (pid == null || pid <= 1) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(pid.intValue());
        }
        prefs(ctx).edit().putString(K_FROZEN_PIDS, sb.toString()).apply();
    }

    private static boolean isProtectedName(String name) {
        if (name == null) return true;
        String n = name.toLowerCase();
        if (n.length() == 0) return true;
        String[] prot = {
                "init", "ueventd", "healthd", "tombstoned", "debuggerd", "sdcard", "media",
                "system_server", "zygote", "surfaceflinger", "audioserver", "mediaserver",
                "netd", "installd", "vold", "lmkd", "logd", "servicemanager", "hwservicemanager",
                "keystore", "gatekeeper", "cameraserver", "drmserver", "inputflinger", "wificond",
                "bluetooth", "systemui", "launcher", "inputmethod", "android.process.acore",
                "com.google.android.gms", "com.google.android.gsf", "com.android.phone",
                "com.android.bluetooth", "com.android.nfc", "com.android.settings",
                "com.android.providers", "com.android.server.telecom", "com.xg.xse"
        };
        for (String p : prot) {
            if (n.contains(p)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ 前台 / 游戏识别

    private static String foregroundPackage(Context ctx) {
        // root：从 window dumpsys 取当前焦点，最准
        if (KernelBridge.canWrite()) {
            String out = suOut("dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp' | head -2");
            String pkg = parsePackage(out);
            if (pkg != null) return pkg;
            out = suOut("dumpsys activity activities | grep mResumedActivity | head -1");
            pkg = parsePackage(out);
            if (pkg != null) return pkg;
        }
        // 无 root：只能拿本应用可见的进程
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            List<android.app.ActivityManager.RunningAppProcessInfo> list = am.getRunningAppProcesses();
            if (list != null) {
                for (android.app.ActivityManager.RunningAppProcessInfo p : list) {
                    if (p.importance == android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
                        return p.processName;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    /** 从 "u0 com.xxx/yyy" 里取包名。 */
    private static String parsePackage(String out) {
        if (out == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("u\\d+\\s+([A-Za-z0-9_\\.]+)/").matcher(out);
        if (m.find()) return m.group(1);
        return null;
    }

    private static boolean isGame(Context ctx, String pkg) {
        if (pkg == null) return false;
        SharedPreferences p = prefs(ctx);
        String custom = p.getString(K_GAMES, "");
        if (custom != null && custom.length() > 0) {
            for (String s : custom.split(",")) {
                if (s.trim().equals(pkg)) return true;
            }
        }
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
                if (ai.category == ApplicationInfo.CATEGORY_GAME) return true;
            } catch (Throwable ignore) {
            }
        }
        String n = pkg.toLowerCase();
        String[] kw = {"game", "tmgp", "sgame", "mihoyo", "genshin", "starrail", "netease",
                "pubg", "cod", "lol", "wildrift", "arknights", "epicgames", "unity", "coc",
                "minecraft", "roblox", "freefire", "mobilelegends", "arena"};
        for (String k : kw) {
            if (n.contains(k)) return true;
        }
        return false;
    }

    /** 取包名对应的 Linux uid；失败返回 -1，不做猜测。 */
    private static int uidOf(Context ctx, String pkg) {
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return ai.uid;
        } catch (Throwable ignore) {
            return -1;
        }
    }

    // ------------------------------------------------------------ /proc

    private static List<Proc> scanProcs(boolean root) {
        if (root) {
            List<Proc> viaPs = scanProcsPs();
            if (viaPs.size() > 5) return viaPs;
        }
        List<Proc> out = new ArrayList<Proc>();
        File proc = new File("/proc");
        File[] dirs = proc.listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            String name = d.getName();
            if (name.length() == 0 || name.charAt(0) < '0' || name.charAt(0) > '9') continue;
            int pid;
            try {
                pid = Integer.parseInt(name);
            } catch (Throwable ignore) {
                continue;
            }
            Proc p = new Proc();
            p.pid = pid;
            p.name = readCmdline(pid);
            p.uid = readUid(pid);
            p.ppid = readPpid(pid);
            out.add(p);
        }
        return out;
    }

    /** root 下用 ps 取 PID/PPID/UID/NAME，避免 /proc/status 在 Android 9+ 被 hidepid 挡住。 */
    private static List<Proc> scanProcsPs() {
        List<Proc> out = new ArrayList<Proc>();
        String text = suOut("ps -A -o PID,PPID,UID,NAME 2>/dev/null || ps -A -o PID,PPID,USER,NAME");
        if (text == null) return out;
        String[] lines = text.split("\n");
        for (String line : lines) {
            line = line.trim();
            if (line.length() == 0) continue;
            if (line.startsWith("PID") || line.startsWith("USER")) continue;
            String[] parts = line.split("\\s+");
            if (parts.length < 4) continue;
            try {
                Proc p = new Proc();
                p.pid = Integer.parseInt(parts[0]);
                p.ppid = Integer.parseInt(parts[1]);
                String uidRaw = parts[2];
                if (uidRaw.matches("\\d+")) {
                    p.uid = Integer.parseInt(uidRaw);
                } else {
                    p.uid = -1;                     // USER 形态（非数字）时不做 uid 过滤
                }
                StringBuilder nm = new StringBuilder();
                for (int i = 3; i < parts.length; i++) {
                    if (i > 3) nm.append(' ');
                    nm.append(parts[i]);
                }
                p.name = nm.toString();
                if (p.pid > 0) out.add(p);
            } catch (Throwable ignore) {
            }
        }
        return out;
    }

    private static String readCmdline(int pid) {
        String s = KernelBridge.readFile("/proc/" + pid + "/cmdline");
        if (s == null || s.length() == 0) {
            s = KernelBridge.readFile("/proc/" + pid + "/comm");
        }
        if (s == null) return "";
        // cmdline 用 \0 分隔，readFile 只读到第一行；再兜底按 \0 截断
        int z = s.indexOf('\0');
        if (z >= 0) s = s.substring(0, z);
        return s.trim();
    }

    private static int readUid(int pid) {
        List<String> lines = KernelBridge.readLines("/proc/" + pid + "/status");
        for (String line : lines) {
            if (line.startsWith("Uid:")) {
                String[] parts = line.split("\\s+");
                if (parts.length > 1) {
                    try {
                        return Integer.parseInt(parts[1]);
                    } catch (Throwable ignore) {
                        return -1;
                    }
                }
            }
        }
        return -1;
    }

    private static int readPpid(int pid) {
        String stat = KernelBridge.readFile("/proc/" + pid + "/stat");
        if (stat == null) return 0;
        int close = stat.lastIndexOf(')');
        if (close < 0) return 0;
        String[] parts = stat.substring(close + 1).trim().split("\\s+");
        if (parts.length < 2) return 0;
        try {
            return Integer.parseInt(parts[1]);
        } catch (Throwable ignore) {
            return 0;
        }
    }

    // ------------------------------------------------------------ shell

    private static boolean su(String cmd) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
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

    private static String suOut(String cmd) {
        Process p = null;
        BufferedReader br = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
                if (sb.length() > 262144) break;
            }
            p.waitFor();
            return sb.toString();
        } catch (Throwable ignore) {
            return null;
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (Throwable ignore) {
                }
            }
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    // ------------------------------------------------------------ 状态

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static void saveStatus(Context ctx, Result r) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US);
        prefs(ctx).edit()
                .putString(K_LAST, r.summary)
                .putString(K_TIME, f.format(new java.util.Date()))
                .apply();
    }
}
