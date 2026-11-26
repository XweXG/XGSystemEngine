package com.xg.xse;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * XG SYSTEM ENGINE · Android 标准版（API 24+，Android 7.0 及以上）
 *
 * 量化输出：优化前后可用内存、进程数、调频策略写入数量都会打印成数字。
 * 设计约束：无 root 只读；所有写操作逐条打印命令结果；不修改系统分区。
 */
public class MainActivity extends Activity {

    private TextView statusView;
    private TextView logView;
    private Button optimizeBtn;
    private Button releaseBtn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean rootChecked = false;
    private boolean hasRoot = false;
    private volatile boolean busy = false;

    private static final int BG = 0xFF0F1115;
    private static final int CARD = 0xFF171B24;
    private static final int TEXT = 0xFFE6E9EF;
    private static final int MUTED = 0xFF8A93A3;
    private static final int ACCENT = 0xFF3DDC97;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 21) {
            Window w = getWindow();
            w.setStatusBarColor(BG);
            w.setNavigationBarColor(BG);
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(16);
        root.setPadding(pad, dp(18), pad, dp(12));

        TextView title = new TextView(this);
        title.setText("XG SYSTEM ENGINE");
        title.setTextColor(TEXT);
        title.setTextSize(21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Android 标准版 · root 自动识别 · 无 root 只读");
        sub.setTextColor(MUTED);
        sub.setTextSize(12);
        sub.setPadding(0, dp(4), 0, dp(12));
        root.addView(sub);

        statusView = new TextView(this);
        statusView.setTextColor(TEXT);
        statusView.setTextSize(13);
        statusView.setLineSpacing(dp(2), 1f);
        statusView.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable card = new GradientDrawable();
        card.setColor(CARD);
        card.setCornerRadius(dp(12));
        statusView.setBackground(card);
        root.addView(statusView, fullWidth());

        root.addView(buttonRow(new String[]{"刷新状态", "一键优化"},
                new Runnable[]{statusAction, optimizeAction}));
        root.addView(buttonRow(new String[]{"释放内存", "预热常用应用"},
                new Runnable[]{releaseAction, preloadAction}));
        root.addView(buttonRow(new String[]{"无线 ADB 说明", "关于 / 量化口径"},
                new Runnable[]{adbHelpAction, aboutAction}));

        logView = new TextView(this);
        logView.setTextColor(0xFFAEBBCB);
        logView.setTextSize(12);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setPadding(dp(4), dp(10), dp(4), dp(10));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(logView);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = dp(8);
        root.addView(scroll, lp);

        setContentView(root);
        append("就绪。标准版支持 Android 7.0+，轻量版请安装 XG SE Lite。");
        runAsync(statusAction);
    }

    private LinearLayout.LayoutParams fullWidth() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        return lp;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private View buttonRow(String[] labels, Runnable[] actions) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, 0);

        for (int i = 0; i < labels.length; i++) {
            Button b = new Button(this);
            b.setText(labels[i]);
            b.setAllCaps(false);
            b.setTextSize(13);
            b.setTextColor(TEXT);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFF1B2130);
            bg.setCornerRadius(dp(10));
            b.setBackground(bg);
            final Runnable action = actions[i];
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    runAsync(action);
                }
            });
            if (i == 0 && labels[i].equals("刷新状态")) {
                // 保存第一个按钮的引用不必要，优化按钮在第二组里单独找
            }
            if (labels[i].equals("一键优化")) optimizeBtn = b;
            if (labels[i].equals("释放内存")) releaseBtn = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(0, 0, dp(8), 0);
            row.addView(b, lp);
        }
        return row;
    }

    private void runAsync(final Runnable action) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try { action.run(); } catch (Throwable t) { append("执行失败：" + t); }
            }
        }).start();
    }

    private void append(final String line) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                String cur = logView.getText().toString();
                if (cur.length() > 20000) {
                    logView.setText(cur.substring(cur.length() - 12000));
                }
                logView.append(line + "\n");
            }
        });
    }

    private void clearLog() {
        ui.post(new Runnable() {
            @Override
            public void run() { logView.setText(""); }
        });
    }

    private void setBusy(final boolean value) {
        busy = value;
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (optimizeBtn != null) optimizeBtn.setEnabled(!value);
                if (releaseBtn != null) releaseBtn.setEnabled(!value);
            }
        });
    }

    // ---------- 执行辅助 ----------

    private String[] sh(String cmd) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
            StringBuilder out = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) out.append(line).append('\n');
            r.close();
            BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            while ((line = er.readLine()) != null) out.append("[err] ").append(line).append('\n');
            er.close();
            p.waitFor();
            return new String[]{String.valueOf(p.exitValue()), out.toString().trim()};
        } catch (Exception e) {
            return new String[]{"-1", e.toString()};
        } finally {
            if (p != null) p.destroy();
        }
    }

    private String[] runRoot(String cmd) {
        return sh("su -c '" + cmd.replace("'", "'\\''") + "'");
    }

    private boolean detectRoot() {
        if (rootChecked) return hasRoot;
        rootChecked = true;
        String[] which = sh("which su");
        boolean suExists = "0".equals(which[0]) && which[1].length() > 0;
        if (suExists) {
            String[] id = runRoot("id");
            suExists = "0".equals(id[0]) && id[1].contains("uid=0");
        }
        hasRoot = suExists;
        return hasRoot;
    }

    private String readFile(String path) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(path);
            BufferedReader r = new BufferedReader(new InputStreamReader(in));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
        }
    }

    private long memAvailableKB() {
        String mem = readFile("/proc/meminfo");
        long avail = 0, free = 0, buffers = 0, cached = 0;
        if (mem.length() > 0) {
            String[] lines = mem.split("\n");
            for (String line : lines) {
                String[] parts = line.split("\\s+");
                if (parts.length < 2) continue;
                long kb = 0;
                try { kb = Long.parseLong(parts[1]); } catch (Exception ignored) { }
                if (parts[0].startsWith("MemAvailable:")) avail = kb;
                else if (parts[0].startsWith("MemFree:")) free = kb;
                else if (parts[0].startsWith("Buffers:")) buffers = kb;
                else if (parts[0].startsWith("Cached:")) cached = kb;
            }
        }
        if (avail > 0) return avail;
        return free + buffers + cached;
    }

    private int processCount() {
        String[] r = sh("ps -A 2>/dev/null | wc -l");
        try {
            int n = Integer.parseInt(r[1].trim());
            if (n > 0) return n;
        } catch (Exception ignored) { }
        String[] r2 = sh("ps 2>/dev/null | wc -l");
        try { return Integer.parseInt(r2[1].trim()); } catch (Exception e) { return 0; }
    }

    private String mbText(long kb) {
        return String.format(Locale.US, "%.0fMB", kb / 1024.0);
    }

    // ---------- 动作 ----------

    private final Runnable statusAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== 设备状态 ==");
            append("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
            append("机型 " + Build.MANUFACTURER + " " + Build.MODEL);
            append("SoC " + Build.HARDWARE + " · " + Build.BOARD);

            String[] cores = sh("ls -d /sys/devices/system/cpu/cpu[0-9]* 2>/dev/null | wc -l");
            int nCores = 0;
            try { nCores = Integer.parseInt(cores[1].trim()); } catch (Exception ignored) { }
            if (nCores <= 0) nCores = Runtime.getRuntime().availableProcessors();
            append("逻辑核心 " + nCores);

            String gov = readFile("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor");
            append("调频策略 " + (gov.isEmpty() ? "不可读（厂商锁定）" : gov));

            long avail = memAvailableKB();
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            append("内存 可用 " + mbText(avail) + " / 总计 " + mbText(mi.totalMem / 1024));
            append("进程数 " + processCount());

            Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                append("电池 " + level + "% · " + (temp / 10.0) + "°C");
            }

            boolean root = detectRoot();
            append("root " + (root ? "已检测到（su 可用）" : "未检测到，进入只读模式"));
            if (!root) append("提示：可在 PC 端用无线 ADB 下发同样的优化（见说明）。");

            final String headline = String.format(Locale.US,
                    "Android %s · %d 核 · 可用 %s / %s · root %s",
                    Build.VERSION.RELEASE, nCores, mbText(avail), mbText(mi.totalMem / 1024),
                    root ? "有" : "无");
            ui.post(new Runnable() {
                @Override
                public void run() { statusView.setText(headline); }
            });
        }
    };

    private String cpuDirs() {
        String[] r = sh("ls -d /sys/devices/system/cpu/cpu[0-9]* 2>/dev/null");
        return r[1];
    }

    private final Runnable optimizeAction = new Runnable() {
        @Override
        public void run() {
            if (busy) return;
            setBusy(true);
            try {
                clearLog();
                append("== 一键优化（root）==");
                if (!detectRoot()) {
                    append("未检测到 root，未执行任何写操作。");
                    append("可选：开发者选项 → 无线调试 → 配对后由 XSE PC 端通过 ADB 执行。");
                    return;
                }

                long memBefore = memAvailableKB();
                int procBefore = processCount();

                int changed = 0;
                int tried = 0;
                String dirs = cpuDirs();
                if (dirs.length() > 0) {
                    String[] cpus = dirs.split("\n");
                    for (String cpu : cpus) {
                        String path = cpu.trim() + "/cpufreq/scaling_governor";
                        if (!new File(path).exists()) continue;
                        tried++;
                        String[] r = runRoot("echo performance > " + path);
                        String back = readFile(path);
                        if ("0".equals(r[0]) && back.contains("performance")) changed++;
                    }
                }
                append("调频策略 → performance：成功 " + changed + "/" + tried + " 个核心（厂商可能拒绝）");

                String[] trim = runRoot("sm fstrim 2>&1 || fstrim /data 2>&1");
                append("fstrim：" + (trim[1].isEmpty() ? "已执行" : trim[1]));

                String[] kill = runRoot("am kill-all 2>&1");
                append("后台回收：" + (kill[1].isEmpty() ? "已下发 am kill-all" : kill[1]));

                String[] drop = runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                append("页缓存释放：" + ("0".equals(drop[0]) ? "完成" : drop[1]));

                long memAfter = memAvailableKB();
                int procAfter = processCount();
                append(String.format(Locale.US,
                        "量化：可用内存 %s → %s（%+dMB）· 进程 %d → %d（%+d）",
                        mbText(memBefore), mbText(memAfter), (memAfter - memBefore) / 1024,
                        procBefore, procAfter, procAfter - procBefore));
                append("完成。所有写入均为运行时状态，重启即恢复，无需回滚。");
            } finally {
                setBusy(false);
            }
        }
    };

    private final Runnable releaseAction = new Runnable() {
        @Override
        public void run() {
            if (busy) return;
            setBusy(true);
            try {
                clearLog();
                append("== 释放内存 ==");
                if (!detectRoot()) {
                    append("无 root：只能查看，不能回收其他应用。");
                    return;
                }
                long before = memAvailableKB();
                String[] kill = runRoot("am kill-all 2>&1");
                append("后台回收：" + (kill[1].isEmpty() ? "完成" : kill[1]));
                String[] drop = runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                append("页缓存释放：" + ("0".equals(drop[0]) ? "完成" : drop[1]));
                long after = memAvailableKB();
                append(String.format(Locale.US, "量化：%s → %s（%+dMB）",
                        mbText(before), mbText(after), (after - before) / 1024));
            } finally {
                setBusy(false);
            }
        }
    };

    private final Runnable preloadAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== 预热常用应用（读 APK 进页缓存）==");
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            List<ApplicationInfo> user = new ArrayList<ApplicationInfo>();
            for (ApplicationInfo ai : apps) {
                if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                if (ai.sourceDir == null) continue;
                user.add(ai);
                if (user.size() >= 8) break;
            }

            long total = 0;
            for (ApplicationInfo ai : user) {
                long bytes = warm(ai.sourceDir, 24L * 1024 * 1024);
                if (bytes > 0) {
                    total += bytes;
                    append("· " + pm.getApplicationLabel(ai) + "  " + (bytes / 1024) + " KB");
                }
            }
            append("合计 " + (total / 1024 / 1024) + " MB / " + user.size() + " 个应用");
            append("说明：安卓无法像 Windows 那样精确控制 standby list，这里只做页缓存预热，收益有限。");
        }
    };

    private long warm(String path, long cap) {
        File f = new File(path);
        if (!f.isFile()) return 0;
        long read = 0;
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] buf = new byte[1024 * 1024];
            int n;
            while (read < cap && (n = in.read(buf)) > 0) read += n;
        } catch (Exception e) {
            return read;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
        }
        return read;
    }

    private final Runnable adbHelpAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== 无线 ADB ==");
            append("1. 手机：设置 → 关于手机 → 连点版本号 7 次，开启开发者选项");
            append("2. 开发者选项 → 无线调试 → 打开，选择“使用配对码配对设备”");
            append("3. PC 端执行：adb pair 手机IP:配对端口，输入配对码");
            append("4. 再执行：adb connect 手机IP:调试端口");
            append("5. XSE PC 端即可通过 adb shell 下发 governor / fstrim / am kill-all");
            append("");
            append("注意：无线 ADB 每次重启后端口会变，需重新配对；不 root 也能用，权限等同 shell 用户。");
        }
    };

    private final Runnable aboutAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== 关于 / 量化口径 ==");
            append("标准版 v1.0.0 · minSdk 24（Android 7.0+）· targetSdk 33");
            append("轻量版 XG SE Lite：minSdk 19（Android 4.4+）· 手表/老设备专用");
            append("内存口径：/proc/meminfo 的 MemAvailable（不可读时用 MemFree+Buffers+Cached）");
            append("进程口径：ps -A 行数（含表头）");
            append("优化项：performance governor、fstrim、am kill-all、drop_caches");
            append("所有写操作要求 root；没有 root 时本应用不会尝试提权或注入。");
        }
    };
}
