package com.xg.xse.lite;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.Locale;

/**
 * XG SE Lite · 轻量版（minSdk 19，Android 4.4+，手表/老设备）
 *
 * 目标：单 Activity、无资源动画、无任何第三方库、硬件加速关闭，
 * 只做「读状态 + 一键释放 + 可选调频」，把常驻内存和安装包压到最低。
 */
public class MainActivity extends Activity {

    private TextView statusView;
    private TextView logView;
    private Button bigBtn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean rootChecked = false;
    private boolean hasRoot = false;
    private volatile boolean busy = false;
    private boolean watch = false;

    private static final int BG = 0xFF0F1115;
    private static final int TEXT = 0xFFE6E9EF;
    private static final int MUTED = 0xFF8A93A3;
    private static final int ACCENT = 0xFFF5A524;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        watch = getResources().getConfiguration().smallestScreenWidthDp < 300;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(watch ? 10 : 16);
        root.setPadding(pad, dp(watch ? 10 : 16), pad, dp(10));

        TextView title = new TextView(this);
        title.setText("XG SE LITE");
        title.setTextColor(TEXT);
        title.setTextSize(watch ? 15 : 19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(watch ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("轻量版 · Android 4.4+ · 手表可用");
        sub.setTextColor(MUTED);
        sub.setTextSize(watch ? 9 : 11);
        sub.setGravity(watch ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT);
        sub.setPadding(0, dp(2), 0, dp(watch ? 6 : 10));
        root.addView(sub);

        statusView = new TextView(this);
        statusView.setTextColor(TEXT);
        statusView.setTextSize(watch ? 10 : 13);
        statusView.setLineSpacing(dp(2), 1f);
        statusView.setGravity(watch ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT);
        statusView.setPadding(dp(10), dp(8), dp(10), dp(8));
        root.addView(statusView);

        bigBtn = new Button(this);
        bigBtn.setText("一键释放");
        bigBtn.setAllCaps(false);
        bigBtn.setTextSize(watch ? 14 : 17);
        bigBtn.setTextColor(0xFF101318);
        bigBtn.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ACCENT);
        bg.setCornerRadius(dp(12));
        bigBtn.setBackground(bg);
        bigBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runAsync(releaseAction);
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(watch ? 48 : 60));
        blp.topMargin = dp(8);
        root.addView(bigBtn, blp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, 0);
        row.addView(smallButton("刷新", new Runnable() {
            @Override
            public void run() { runAsync(statusAction); }
        }));
        row.addView(smallButton("说明", new Runnable() {
            @Override
            public void run() { runAsync(helpAction); }
        }));
        root.addView(row);

        logView = new TextView(this);
        logView.setTextColor(0xFFAEBBCB);
        logView.setTextSize(watch ? 8 : 11);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(false);
        logView.setPadding(dp(2), dp(6), dp(2), dp(4));

        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(logView, llp);

        setContentView(root);
        append("轻量版就绪。");
        runAsync(statusAction);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private Button smallButton(String label, final Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(watch ? 10 : 12);
        b.setTextColor(TEXT);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1B2130);
        bg.setCornerRadius(dp(8));
        b.setBackground(bg);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { runAsync(action); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(0, 0, dp(6), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void runAsync(final Runnable action) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try { action.run(); } catch (Throwable t) { append("失败：" + t); }
            }
        }).start();
    }

    private void append(final String line) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                String cur = logView.getText().toString();
                if (cur.length() > 4000) {
                    logView.setText(cur.substring(cur.length() - 2200));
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
            public void run() { if (bigBtn != null) bigBtn.setEnabled(!value); }
        });
    }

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
        boolean su = "0".equals(which[0]) && which[1].length() > 0;
        if (su) {
            String[] id = runRoot("id");
            su = "0".equals(id[0]) && id[1].contains("uid=0");
        }
        hasRoot = su;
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
                String[] p = line.split("\\s+");
                if (p.length < 2) continue;
                long kb = 0;
                try { kb = Long.parseLong(p[1]); } catch (Exception ignored) { }
                if (p[0].startsWith("MemAvailable:")) avail = kb;
                else if (p[0].startsWith("MemFree:")) free = kb;
                else if (p[0].startsWith("Buffers:")) buffers = kb;
                else if (p[0].startsWith("Cached:")) cached = kb;
            }
        }
        if (avail > 0) return avail;
        return free + buffers + cached;
    }

    private String mbText(long kb) {
        return String.format(Locale.US, "%.0fMB", kb / 1024.0);
    }

    private final Runnable statusAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            long avail = memAvailableKB();
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            String gov = readFile("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor");
            boolean root = detectRoot();

            append("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
            append(Build.MANUFACTURER + " " + Build.MODEL);
            append("可用 " + mbText(avail) + " / " + mbText(mi.totalMem / 1024) + " · root " + (root ? "有" : "无"));
            append("调频 " + (gov.isEmpty() ? "不可读" : gov));

            final String head = String.format(Locale.US, "%s %s · 可用 %s · root %s",
                    Build.MANUFACTURER, Build.MODEL, mbText(avail), root ? "有" : "无");
            ui.post(new Runnable() {
                @Override
                public void run() {
                    statusView.setText(head);
                }
            });
        }
    };

    private final Runnable releaseAction = new Runnable() {
        @Override
        public void run() {
            if (busy) return;
            setBusy(true);
            try {
                clearLog();
                append("== 一键释放 ==");
                if (!detectRoot()) {
                    append("无 root，只读模式，未执行写操作。");
                    append("老设备建议：开发者选项 → 后台进程限制，或 PC 无线 ADB。");
                    return;
                }
                long before = memAvailableKB();

                String[] kill = runRoot("am kill-all 2>&1");
                append("后台回收：" + (kill[1].isEmpty() ? "完成" : kill[1]));

                String[] drop = runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                append("页缓存：" + ("0".equals(drop[0]) ? "完成" : drop[1]));

                String[] trim = runRoot("sm fstrim 2>&1 || fstrim /data 2>&1");
                append("fstrim：" + (trim[1].isEmpty() ? "完成" : trim[1]));

                // 老设备用 interactive/ondemand，避免 performance 长期高温降频
                String availGov = readFile("/sys/devices/system/cpu/cpu0/cpufreq/scaling_available_governors");
                String target = "";
                if (availGov.contains("interactive")) target = "interactive";
                else if (availGov.contains("ondemand")) target = "ondemand";
                int ok = 0, tried = 0;
                if (target.length() > 0) {
                    String[] r = sh("ls -d /sys/devices/system/cpu/cpu[0-9]* 2>/dev/null");
                    String[] cpus = r[1].split("\n");
                    for (String cpu : cpus) {
                        String path = cpu.trim() + "/cpufreq/scaling_governor";
                        if (!new File(path).exists()) continue;
                        tried++;
                        runRoot("echo " + target + " > " + path);
                        if (readFile(path).contains(target)) ok++;
                    }
                    append("调频 → " + target + "：成功 " + ok + "/" + tried + " 个核心");
                } else {
                    append("调频：厂商未开放可写策略，跳过");
                }

                long after = memAvailableKB();
                append(String.format(Locale.US, "量化：%s → %s（%+dMB）",
                        mbText(before), mbText(after), (after - before) / 1024));
                append("完成。重启恢复原状。");
            } finally {
                setBusy(false);
            }
        }
    };

    private final Runnable helpAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== XG SE Lite ==");
            append("v1.0.0-lite · minSdk 19 · Android 4.4+");
            append("手表：已声明 watch 可选特性，圆形/方形表盘自适应内边距");
            append("优化：am kill-all / drop_caches / fstrim / interactive");
            append("无 root 时不会尝试提权；root 写入均为运行时状态。");
            append("");
            append("PC 无线 ADB：adb pair IP:端口 → adb connect IP:端口");
        }
    };
}
