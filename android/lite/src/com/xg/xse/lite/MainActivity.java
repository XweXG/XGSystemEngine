package com.xg.xse.lite;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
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
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * XG SE Lite · 轻量版（minSdk 19，Android 4.4+，手表/老设备）
 *
 * 目标：单 Activity、无资源动画、无任何第三方库、硬件加速关闭，
 * 只做「读状态 + 一键释放 + 可选调频」，把常驻内存和安装包压到最低。
 */
public class MainActivity extends Activity {

    private TextView statusView;
    private TextView logView;
    private TextView tempView;
    private Button bigBtn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HashMap<String, String> originalGovernors = new HashMap<String, String>();
    private SharedPreferences prefs;
    private int tempLimit = 45;
    private boolean rootChecked = false;
    private boolean hasRoot = false;
    private boolean govWritten = false;
    private volatile boolean busy = false;
    private boolean watch = false;
    private boolean tv = false;
    private boolean noTouch = false;
    private boolean lowRam = false;
    private boolean round = false;
    private String formFactor = "手机";

    private static final int TEMP_MIN = 35;
    private static final int TEMP_MAX = 55;
    private static final int TEMP_DEFAULT = 45;

    private static final int BG = 0xFF0F1115;
    private static final int TEXT = 0xFFE6E9EF;
    private static final int MUTED = 0xFF8A93A3;
    private static final int ACCENT = 0xFFF5A524;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("xse_lite", MODE_PRIVATE);
        tempLimit = clampTemp(prefs.getInt("temp_limit", TEMP_DEFAULT));

        Configuration cfg = getResources().getConfiguration();
        int smallest = cfg.smallestScreenWidthDp;
        int uiMode = cfg.uiMode & Configuration.UI_MODE_TYPE_MASK;
        PackageManager pm = getPackageManager();
        noTouch = !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        watch = uiMode == Configuration.UI_MODE_TYPE_WATCH || smallest < 300;
        tv = uiMode == Configuration.UI_MODE_TYPE_TELEVISION || (noTouch && smallest >= 600);
        if (uiMode == Configuration.UI_MODE_TYPE_CAR) formFactor = "车机";
        else if (watch) formFactor = "手表";
        else if (tv) formFactor = "TV / 盒子";
        else if (noTouch) formFactor = "无触控设备";
        else if (smallest >= 600) formFactor = "平板";
        else formFactor = "手机";
        if (Build.VERSION.SDK_INT >= 23) {
            round = cfg.isScreenRound();
        }
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        try { lowRam = am.isLowRamDevice(); } catch (Throwable ignored) { }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(watch ? 10 : tv ? 24 : 16);
        root.setPadding(pad, dp(watch ? 10 : tv ? 20 : 16), pad, dp(10));

        TextView title = new TextView(this);
        title.setText("XG SE LITE");
        title.setTextColor(TEXT);
        title.setTextSize(watch ? 15 : tv ? 25 : 19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(watch || tv ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("轻量版 · Android 4.4+ · " + formFactor + " · 遥控 / 触控自适应");
        sub.setTextColor(MUTED);
        sub.setTextSize(watch ? 9 : tv ? 14 : 11);
        sub.setGravity(watch || tv ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT);
        sub.setPadding(0, dp(2), 0, dp(watch ? 6 : tv ? 12 : 10));
        root.addView(sub);

        statusView = new TextView(this);
        statusView.setTextColor(TEXT);
        statusView.setTextSize(watch ? 10 : tv ? 17 : 13);
        statusView.setLineSpacing(dp(2), 1f);
        statusView.setGravity(watch || tv ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT);
        statusView.setPadding(dp(10), dp(8), dp(10), dp(8));
        root.addView(statusView);

        bigBtn = new Button(this);
        bigBtn.setText("一键释放");
        bigBtn.setAllCaps(false);
        bigBtn.setTextSize(watch ? 14 : tv ? 20 : 17);
        bigBtn.setTextColor(0xFF101318);
        bigBtn.setTypeface(Typeface.DEFAULT_BOLD);
        bigBtn.setFocusable(true);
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
                LinearLayout.LayoutParams.MATCH_PARENT, dp(watch ? 48 : tv ? 64 : 60));
        blp.topMargin = dp(8);
        root.addView(bigBtn, blp);

        root.addView(tempRow());

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, 0);
        row.addView(smallButton("刷新", new Runnable() {
            @Override
            public void run() { runAsync(statusAction); }
        }));
        row.addView(smallButton("兼容", new Runnable() {
            @Override
            public void run() { runAsync(compatAction); }
        }));
        row.addView(smallButton("说明", new Runnable() {
            @Override
            public void run() { runAsync(helpAction); }
        }));
        root.addView(row);

        logView = new TextView(this);
        logView.setTextColor(0xFFAEBBCB);
        logView.setTextSize(watch ? 8 : tv ? 15 : 11);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(false);
        logView.setPadding(dp(2), dp(6), dp(2), dp(4));

        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(logView, llp);

        setContentView(root);
        if (tv || noTouch) bigBtn.requestFocus();
        append("轻量版就绪 · " + formFactor + " · 手势/遥控均可操作。");
        runAsync(statusAction);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private View tempRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(watch ? 6 : 10), 0, 0);

        TextView label = new TextView(this);
        label.setText("温度上限");
        label.setTextColor(MUTED);
        label.setTextSize(watch ? 9 : tv ? 14 : 12);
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
        tempView.setTextSize(watch ? 10 : tv ? 16 : 13);
        tempView.setTypeface(Typeface.DEFAULT_BOLD);
        tempView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(watch ? 48 : 58),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(dp(4), 0, dp(4), 0);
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
        b.setTextSize(watch ? 11 : tv ? 18 : 15);
        b.setTextColor(TEXT);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0, 0, 0, 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1B2130);
        bg.setCornerRadius(dp(8));
        b.setBackground(bg);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(watch ? 34 : 42), dp(watch ? 30 : 34)));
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
        append("温度上限 → " + tempLimit + "°C。系统热保护优先，超温自动撤掉 XSE 调频。");
    }

    private Button smallButton(String label, final Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(watch ? 9 : tv ? 14 : 12);
        b.setTextColor(TEXT);
        b.setFocusable(true);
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
        return "温度 " + (temp < 0 ? "不可读（无电池/无传感器）" : String.format(Locale.US, "%.1f°C", temp))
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
        String[] r = sh("ls -d /sys/devices/system/cpu/cpu[0-9]* 2>/dev/null");
        String[] cpus = r[1].split("\n");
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
        if (available.contains("interactive")) return "interactive";
        if (available.contains("ondemand")) return "ondemand";
        if (available.contains("schedutil")) return "schedutil";
        return "";
    }

    private int setGovernor(String target) {
        if (!hasRoot || target.length() == 0) return 0;
        String[] r = sh("ls -d /sys/devices/system/cpu/cpu[0-9]* 2>/dev/null");
        String[] cpus = r[1].split("\n");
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
            String family = detectVendorFamily();
            String evidence = vendorEvidence();

            append("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
            append(Build.MANUFACTURER + " " + Build.MODEL);
            append("形态 " + formFactor + (lowRam ? " · 低内存" : "") + (round ? " · 圆屏" : "")
                    + (noTouch ? " · 无触控" : ""));
            append("可用 " + mbText(avail) + " / " + mbText(mi.totalMem / 1024) + " · root " + (root ? "有" : "无"));
            append("调频 " + (gov.isEmpty() ? "不可读/厂商锁定" : gov));
            append("厂商族 " + family + " · 调度迹象 " + (evidence.length() == 0 ? "未探测到" : evidence));
            append("温控 " + thermalSummary());
            append("策略 " + (evidence.length() > 0 || isVendorDevice()
                    ? "保持原调度，不叠加厂商模式" : "保守 interactive / ondemand"));

            final String head = String.format(Locale.US, "%s %s · %s · 可用 %s · root %s",
                    Build.MANUFACTURER, Build.MODEL, formFactor, mbText(avail), root ? "有" : "无");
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
                append("== 一键释放（轻量 / 兼容）==");
                append("形态 " + formFactor + " · " + thermalSummary());
                if (!detectRoot()) {
                    append("无 root，只读模式，未执行写操作。");
                    append("老设备建议：开发者选项 → 后台进程限制，或 PC 无线 ADB。");
                    return;
                }
                if (thermalCritical()) {
                    append("系统热保护已进入严重档：XSE 不执行任何写操作。");
                    restoreGovernors();
                    return;
                }

                String family = detectVendorFamily();
                String evidence = vendorEvidence();
                boolean hot = thermalBlocked();
                append("厂商族 " + family + " · 调度迹象 " + (evidence.length() == 0 ? "未探测到" : evidence));
                if (hot) {
                    append("温度接近/超过上限：先撤掉 XSE 调频，只做后台回收。");
                    restoreGovernors();
                }

                long before = memAvailableKB();
                String[] kill = runRoot("am kill-all 2>&1");
                append("后台回收：" + (kill[1].isEmpty() ? "完成" : kill[1]));

                if (hot) {
                    append("页缓存 / fstrim：温度偏高，跳过。");
                } else {
                    String[] drop = runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                    append("页缓存：" + ("0".equals(drop[0]) ? "完成" : drop[1]));
                    String[] trim = runRoot("sm fstrim 2>&1 || fstrim /data 2>&1");
                    append("fstrim：" + (trim[1].isEmpty() ? "完成" : trim[1]));
                }

                if (evidence.length() > 0 || isVendorDevice() || hot) {
                    append("调度：保持厂商/系统原策略，不写 governor，避免与 X 模式/破坏神叠加。");
                } else {
                    String target = chooseGovernor();
                    if (target.length() == 0) {
                        append("调频：厂商未开放可写策略，跳过。");
                    } else {
                        int ok = setGovernor(target);
                        append("调频 → " + target + "（老设备保守档）：成功 " + ok + " 个核心；未写 performance。");
                    }
                }

                long after = memAvailableKB();
                append(String.format(Locale.US, "量化：%s → %s（%+dMB）",
                        mbText(before), mbText(after), (after - before) / 1024));
                append("完成。重启恢复原状；超温时 XSE 自动撤掉调频。");
            } finally {
                setBusy(false);
            }
        }
    };

    private final Runnable compatAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== 形态 / 厂商兼容检测（只读）==");
            append("形态 " + formFactor + (watch && round ? " · 圆屏" : "")
                    + (noTouch ? " · 无触控 / 遥控优先" : " · 触控可用")
                    + (lowRam ? " · 低内存" : ""));
            String family = detectVendorFamily();
            String evidence = vendorEvidence();
            append("品牌族 " + family);
            append("系统 " + Build.VERSION.RELEASE + " / API " + Build.VERSION.SDK_INT
                    + " · " + Build.HARDWARE);
            append("governor " + (currentGovernors().length() == 0 ? "不可读" : currentGovernors()));
            append("高性能迹象 " + (evidence.length() == 0 ? "未探测到（不代表厂商模式关闭）" : evidence));
            append("温控 " + thermalSummary());
            append("");
            append("适配结论：");
            if (watch) append("· 手表：小屏/圆屏排版，触控优先，无电池温度时降级为时间/热状态判断。");
            else if (tv) append("· TV / 盒子：D-pad 焦点、无触控可用；不依赖 Google 服务。");
            else if (noTouch) append("· 无触控设备：按钮可聚焦，遥控 OK 键执行。");
            else if (lowRam) append("· 低内存设备：单 Activity、无动画、关闭硬件加速。");
            else append("· 手机/平板：轻量版通用布局。");
            append("· 厂商高性能模式没有统一公开 API；XSE 只读探测，不硬编码、不强行覆盖。");
            append("· HarmonyOS 3/4 按 Android 兼容；HarmonyOS 5 / NEXT 不兼容 APK。");
            append("· 温度上限 " + tempLimit + "°C；系统热保护始终优先。");
        }
    };

    private final Runnable helpAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== XG SE Lite ==");
            append("v1.1.0-lite · minSdk 19 · Android 4.4+");
            append("形态：手机 / 平板 / 手表 / TV / 电视盒子 / 车机 / 无触控设备");
            append("适配：小屏与圆屏排版、D-pad 焦点、无触控、低内存、无 Google 服务降级");
            append("温控：用户可调 " + TEMP_MIN + "–" + TEMP_MAX + "°C，系统热保护优先");
            append("调度：识别厂商高性能迹象时保持原策略；AOSP/老设备走 interactive / ondemand");
            append("优化：am kill-all / drop_caches / fstrim；无 root 只读，不声明权限。");
            append("");
            append("PC 无线 ADB：adb pair IP:端口 → adb connect IP:端口");
        }
    };
}
