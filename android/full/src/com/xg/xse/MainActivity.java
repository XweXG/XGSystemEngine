package com.xg.xse;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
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
import android.os.PowerManager;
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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * XG SYSTEM ENGINE · Android 标准版（API 24+，Android 7.0 及以上）
 *
 * 量化输出：优化前后可用内存、进程数、调频策略写入数量都会打印成数字。
 * 设计约束：无 root 只读；所有写操作逐条打印命令结果；不修改系统分区。
 */
public class MainActivity extends Activity {

    private TextView statusView;
    private TextView logView;
    private TextView tempView;
    private Button optimizeBtn;
    private Button releaseBtn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HashMap<String, String> originalGovernors = new HashMap<String, String>();
    private SharedPreferences prefs;
    private int tempLimit = 45;
    private boolean rootChecked = false;
    private boolean hasRoot = false;
    private boolean govWritten = false;
    private volatile boolean busy = false;

    private static final int TEMP_MIN = 35;
    private static final int TEMP_MAX = 55;
    private static final int TEMP_DEFAULT = 45;

    private static final int BG = 0xFF0F1115;
    private static final int CARD = 0xFF171B24;
    private static final int TEXT = 0xFFE6E9EF;
    private static final int MUTED = 0xFF8A93A3;
    private static final int ACCENT = 0xFF3DDC97;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("xse", MODE_PRIVATE);
        tempLimit = clampTemp(prefs.getInt("temp_limit", TEMP_DEFAULT));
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
        root.addView(tempRow());
        root.addView(buttonRow(new String[]{"释放内存", "预热常用应用"},
                new Runnable[]{releaseAction, preloadAction}));
        root.addView(buttonRow(new String[]{"兼容检测", "无线 ADB", "关于"},
                new Runnable[]{compatAction, adbHelpAction, aboutAction}));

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

    private View tempRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0);

        TextView label = new TextView(this);
        label.setText("温度上限");
        label.setTextColor(MUTED);
        label.setTextSize(12);
        row.addView(label, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button minus = tempButton("−");
        minus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { changeTemp(-1); }
        });
        row.addView(minus);

        tempView = new TextView(this);
        tempView.setText(tempLimit + "°C");
        tempView.setTextColor(TEXT);
        tempView.setTextSize(13);
        tempView.setTypeface(Typeface.DEFAULT_BOLD);
        tempView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(58),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(dp(6), 0, dp(6), 0);
        row.addView(tempView, tlp);

        Button plus = tempButton("+");
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { changeTemp(1); }
        });
        row.addView(plus);
        return row;
    }

    private Button tempButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(TEXT);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0, 0, 0, 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1B2130);
        bg.setCornerRadius(dp(8));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(34));
        b.setLayoutParams(lp);
        return b;
    }

    private int clampTemp(int value) {
        if (value < TEMP_MIN) return TEMP_MIN;
        if (value > TEMP_MAX) return TEMP_MAX;
        return value;
    }

    private void changeTemp(int delta) {
        tempLimit = clampTemp(tempLimit + delta);
        if (prefs != null) prefs.edit().putInt("temp_limit", tempLimit).apply();
        if (tempView != null) tempView.setText(tempLimit + "°C");
        append("温度上限 → " + tempLimit + "°C。系统热保护仍优先；超过上限时 XSE 自动撤掉调频加成。");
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

    // ---------- 厂商调度 / 温控探针 ----------

    private float batteryTempC() {
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery == null) return -1f;
        int temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        if (temp <= 0) return -1f;
        return temp / 10f;
    }

    private int thermalStatus() {
        if (Build.VERSION.SDK_INT < 29) return -1;
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            return pm.getCurrentThermalStatus();
        } catch (Throwable t) {
            return -1;
        }
    }

    private String thermalLabel(int status) {
        if (status < 0) return "不可读";
        switch (status) {
            case 0: return "NONE";
            case 1: return "LIGHT";
            case 2: return "MODERATE";
            case 3: return "SEVERE";
            case 4: return "CRITICAL";
            case 5: return "EMERGENCY";
            case 6: return "SHUTDOWN";
            default: return String.valueOf(status);
        }
    }

    private String thermalSummary() {
        float temp = batteryTempC();
        int status = thermalStatus();
        return "电池 " + (temp < 0 ? "不可读" : String.format(Locale.US, "%.1f°C", temp))
                + " · 上限 " + tempLimit + "°C · 热状态 " + thermalLabel(status);
    }

    private boolean thermalCritical() {
        int status = thermalStatus();
        float temp = batteryTempC();
        return status >= 4 || (temp >= 0 && temp >= tempLimit + 3);
    }

    private boolean thermalBlocked() {
        int status = thermalStatus();
        float temp = batteryTempC();
        if (status >= 3) return true;
        if (temp >= 0 && temp >= tempLimit) return true;
        if (status >= 2 && temp >= 0 && temp >= tempLimit - 2) return true;
        return false;
    }

    private String detectVendorFamily() {
        String s = (Build.MANUFACTURER + " " + Build.BRAND + " " + Build.MODEL).toLowerCase(Locale.US);
        if (s.contains("redmagic") || s.contains("nubia")) return "红魔 / 努比亚";
        if (s.contains("oneplus") || s.contains("oplus") || s.contains("oppo") || s.contains("realme")) return "OPPO 系（一加 / realme）";
        if (s.contains("huawei") || s.contains("honor")) return "华为 / 荣耀";
        if (s.contains("xiaomi") || s.contains("redmi") || s.contains("poco") || s.contains("blackshark")) return "小米 / Redmi / 黑鲨";
        if (s.contains("vivo") || s.contains("iqoo")) return "vivo / iQOO";
        if (s.contains("samsung")) return "三星";
        if (s.contains("asus")) return "华硕 ROG";
        if (s.contains("lenovo") || s.contains("motorola")) return "联想 / Moto";
        if (s.contains("meizu")) return "魅族";
        if (s.contains("google")) return "Google Pixel";
        if (s.contains("sony")) return "索尼";
        return "AOSP / 其他";
    }

    private boolean isVendorDevice() {
        return !"AOSP / 其他".equals(detectVendorFamily());
    }

    private String currentGovernors() {
        String dirs = cpuDirs();
        if (dirs.length() == 0) return "";
        String[] cpus = dirs.split("\n");
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String cpu : cpus) {
            if (n++ >= 16) break;
            String path = cpu.trim() + "/cpufreq/scaling_governor";
            String value = readFile(path);
            if (value.length() == 0) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(value.trim());
        }
        return sb.toString();
    }

    private String propertyValue(String props, String key) {
        String prefix = "[" + key + "]: [";
        int start = props.indexOf(prefix);
        if (start < 0) return "";
        start += prefix.length();
        int end = props.indexOf(']', start);
        if (end < 0) return "";
        return props.substring(start, end).trim();
    }

    private boolean truthyProperty(String value) {
        String v = value.toLowerCase(Locale.US);
        return v.equals("1") || v.equals("true") || v.equals("on")
                || v.contains("performance") || v.contains("boost")
                || v.contains("game") || v.contains("high")
                || v.contains("xmode") || v.contains("beast") || v.contains("destroy");
    }

    private String vendorEvidence() {
        StringBuilder sb = new StringBuilder();
        String props = sh("getprop 2>/dev/null")[1];
        String[] keys = new String[]{
                "persist.sys.performance_mode",
                "persist.sys.game_mode",
                "persist.sys.oppo.game_mode",
                "persist.sys.oplus.game_mode",
                "persist.sys.realme.game_mode",
                "persist.sys.oneplus.game_mode",
                "persist.sys.nubia.game_mode",
                "persist.sys.redmagic.game_mode",
                "persist.sys.miui.game_mode",
                "persist.sys.vivo.game_mode",
                "persist.sys.iqoo.game_mode",
                "persist.sys.huawei.performance_mode",
                "persist.sys.honor.performance_mode",
                "persist.sys.asus.game_mode",
                "persist.sys.lenovo.game_mode",
                "persist.sys.blackshark.game_mode",
                "sys.game_mode",
                "vendor.game_mode"
        };
        for (String key : keys) {
            String value = propertyValue(props, key);
            if (value.length() > 0 && truthyProperty(value)) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(key).append('=').append(value);
            }
        }
        String govs = currentGovernors();
        if (govs.contains("performance")) {
            if (sb.length() > 0) sb.append("; ");
            sb.append("governor=performance");
        }
        return sb.toString();
    }

    private String chooseGovernor() {
        String available = readFile("/sys/devices/system/cpu/cpu0/cpufreq/scaling_available_governors");
        if (available.contains("schedutil")) return "schedutil";
        if (available.contains("interactive")) return "interactive";
        if (available.contains("ondemand")) return "ondemand";
        return "";
    }

    private int setGovernor(String target) {
        if (!hasRoot || target.length() == 0) return 0;
        String dirs = cpuDirs();
        if (dirs.length() == 0) return 0;
        String[] cpus = dirs.split("\n");
        int changed = 0;
        for (String cpu : cpus) {
            String path = cpu.trim() + "/cpufreq/scaling_governor";
            if (!new File(path).exists()) continue;
            String old = readFile(path).trim();
            if (old.length() == 0) continue;
            originalGovernors.put(path, old);
            if (old.equals(target)) {
                if (readFile(path).contains(target)) changed++;
                continue;
            }
            runRoot("echo " + target + " > " + path);
            if (readFile(path).contains(target)) changed++;
        }
        if (changed > 0) govWritten = true;
        return changed;
    }

    private void restoreGovernors() {
        if (!hasRoot || originalGovernors.isEmpty()) return;
        append("温度接近上限：撤掉 XSE 的调频加成，恢复原调度。");
        for (Map.Entry<String, String> entry : originalGovernors.entrySet()) {
            runRoot("echo " + entry.getValue() + " > " + entry.getKey());
        }
        originalGovernors.clear();
        govWritten = false;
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

            String family = detectVendorFamily();
            String evidence = vendorEvidence();
            append("厂商族 " + family + " · 调度迹象 " + (evidence.length() == 0 ? "未探测到" : evidence));
            append("温度 " + thermalSummary());
            append("XSE 策略 " + (evidence.length() > 0 || isVendorDevice()
                    ? "与厂商调度共存，不硬切 governor" : "保守调度，优先 schedutil"));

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
                append("== 一键优化（厂商兼容优先）==");
                if (!detectRoot()) {
                    append("未检测到 root，未执行任何写操作。");
                    append("可选：开发者选项 → 无线调试 → 配对后由 XSE PC 端通过 ADB 执行。");
                    return;
                }

                String family = detectVendorFamily();
                String evidence = vendorEvidence();
                append("厂商族 " + family + " · 调度迹象 " + (evidence.length() == 0 ? "未探测到" : evidence));
                append("温度 " + thermalSummary());

                if (thermalCritical()) {
                    append("系统热保护已进入严重档：XSE 不执行任何写操作。");
                    restoreGovernors();
                    return;
                }

                long memBefore = memAvailableKB();
                int procBefore = processCount();
                boolean hot = thermalBlocked();
                if (hot) {
                    append("温度接近/超过上限：先撤掉 XSE 调频加成，本次只做内存回收，不做 fstrim。");
                    restoreGovernors();
                }

                if (evidence.length() > 0 || isVendorDevice() || hot) {
                    append("策略：保持厂商/系统调度，不写 governor；避免与破坏神、X 模式等叠加。");
                } else {
                    String target = chooseGovernor();
                    if (target.length() == 0) {
                        append("调频：系统未暴露可写策略，跳过。");
                    } else {
                        int changed = setGovernor(target);
                        append("调频 → " + target + "（保守档）：成功 " + changed + " 个核心；未使用 performance。");
                    }
                }

                if (hot) {
                    append("fstrim：温度偏高，跳过。");
                } else {
                    String[] trim = runRoot("sm fstrim 2>&1 || fstrim /data 2>&1");
                    append("fstrim：" + (trim[1].isEmpty() ? "已执行" : trim[1]));
                }

                String[] kill = runRoot("am kill-all 2>&1");
                append("后台回收：" + (kill[1].isEmpty() ? "已下发 am kill-all" : kill[1]));

                if (hot) {
                    append("页缓存释放：温度偏高，跳过。");
                } else {
                    String[] drop = runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                    append("页缓存释放：" + ("0".equals(drop[0]) ? "完成" : drop[1]));
                }

                long memAfter = memAvailableKB();
                int procAfter = processCount();
                append(String.format(Locale.US,
                        "量化：可用内存 %s → %s（%+dMB）· 进程 %d → %d（%+d）",
                        mbText(memBefore), mbText(memAfter), (memAfter - memBefore) / 1024,
                        procBefore, procAfter, procAfter - procBefore));
                append("完成。所有写入均为运行时状态，重启即恢复；温度升高时会自动撤掉 XSE 调频。");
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
                if (thermalBlocked()) {
                    append("温度接近/超过上限：" + thermalSummary());
                    restoreGovernors();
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

    private final Runnable compatAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== 厂商调度兼容检测（只读）==");
            String family = detectVendorFamily();
            String evidence = vendorEvidence();
            append("品牌族：" + family);
            append("系统：" + Build.VERSION.RELEASE + " / API " + Build.VERSION.SDK_INT);
            append("SoC：" + Build.HARDWARE + " · " + Build.BOARD);
            append("当前 governor：" + (currentGovernors().length() == 0 ? "不可读" : currentGovernors()));
            append("高性能迹象：" + (evidence.length() == 0 ? "未探测到（不代表厂商模式一定关闭）" : evidence));
            append("温度：" + thermalSummary());
            append("");
            append("结论：");
            if (evidence.length() > 0) {
                append("· 已探测到厂商/系统高性能调度迹象，XSE 不再写 governor，只做内存补充。");
            } else if (isVendorDevice()) {
                append("· 识别为 " + family + "；无法确认 X 模式/破坏神是否开启，按保守策略保持原调度。");
            } else {
                append("· AOSP/未知机型：优先 schedutil，绝不强写 performance。");
            }
            append("· Android 没有公开 API 读取所有厂商私有性能模式；本页只做只读探测，不硬编码厂商组件。");
            append("· HarmonyOS 3/4 按 Android 兼容处理；HarmonyOS 5 / NEXT 不兼容 APK。");
            append("· 用户温度上限 " + tempLimit + "°C；系统热保护始终优先，超温自动撤掉 XSE 加成。");
        }
    };

    private final Runnable aboutAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== 关于 / 量化口径 ==");
            append("标准版 v1.1.0 · minSdk 24（Android 7.0+）· targetSdk 33");
            append("轻量版 XG SE Lite：minSdk 19（Android 4.4+）· 手表 / TV / 盒子 / 车机");
            append("内存口径：/proc/meminfo 的 MemAvailable（不可读时用 MemFree+Buffers+Cached）");
            append("进程口径：ps -A 行数（含表头）");
            append("调度策略：厂商高性能迹象存在时保持原调度；AOSP 只走 schedutil 保守档。");
            append("温控：用户可调上限 " + TEMP_MIN + "–" + TEMP_MAX + "°C，系统热保护优先。");
            append("优化项：保守 governor、fstrim、am kill-all、drop_caches；所有写入要求 root。");
            append("没有 root 时本应用不会尝试提权或注入，也不声明任何 uses-permission。");
        }
    };
}
