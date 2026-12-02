package com.xg.xse.lite;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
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
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.xg.xse.rescue.RescueActivity;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * XG SE Lite · 轻量版（minSdk 19，Android 4.4+，手表/老设备）
 *
 * 目标：单 Activity、无资源动画、无任何第三方库、硬件加速关闭，
 * 只做「读状态 + 一键释放 + 可选调频」，把常驻内存和安装包压到最低。
 */
public class MainActivity extends Activity {

    private TextView statusView;
    private TextView logView;
    private TextView simpleResult;
    private TextView tempView;
    private Button bigBtn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HashMap<String, String> originalGovernors = new HashMap<String, String>();
    private final Set<String> bgFrozen = new HashSet<String>();
    private SharedPreferences prefs;
    private int tempLimit = 45;
    private boolean rootChecked = false;
    private boolean hasRoot = false;
    private boolean govWritten = false;
    private volatile boolean busy = false;
    private volatile boolean bgBusy = false;
    private boolean bgAuto = false;
    private TextView bgDialogView;
    private TextView storageDialogView;
    private Button bgDialogAutoBtn;
    private final Set<String> commonPackages = new HashSet<String>();
    private boolean watch = false;
    private boolean tv = false;
    private boolean noTouch = false;
    private boolean lowRam = false;
    private boolean round = false;
    private String formFactor = "手机";
    private VendorProfile vendorProfile;
    private String vendorEvidenceCache;
    private FormFactorProfile formFactorProfile;
    private final Runnable rescueAction = new Runnable() {
        @Override public void run() { openRescue(); }
    };
    private final Runnable imeSettingsAction = new Runnable() {
        @Override public void run() {
            try { startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)); }
            catch (Throwable t) { setSimpleResult("系统没有开放输入法设置页"); }
        }
    };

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
        bgAuto = prefs.getBoolean("bg_auto", false);
        Set<String> savedFrozen = prefs.getStringSet("bg_frozen", null);
        if (savedFrozen != null) bgFrozen.addAll(savedFrozen);

        FormFactorProfile ff = formFactor();
        VendorProfile vv = vendor();
        watch = ff.watch;
        tv = ff.tv;
        round = ff.round;
        formFactor = ff.label;
        PackageManager pm = getPackageManager();
        noTouch = !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        try { lowRam = am.isLowRamDevice(); } catch (Throwable ignored) { }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(ff.contentPaddingDp());
        root.setPadding(pad, dp(watch ? 10 : tv ? 20 : ff.large ? 24 : 16), pad, dp(10));

        TextView title = new TextView(this);
        title.setText("XG 轻量助手");
        title.setTextColor(TEXT);
        title.setTextSize(watch ? 16 : tv ? 25 : ff.large ? 27 : ff.wide ? 24 : 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(watch || tv ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("让老手机轻一点 · 不用懂参数 · " + formFactor);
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

        if (!watch && !tv) {
            Button cleanBtn = new Button(this);
            cleanBtn.setText("清理空间");
            cleanBtn.setAllCaps(false);
            cleanBtn.setTextSize(17);
            cleanBtn.setTextColor(Color.WHITE);
            cleanBtn.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable cbg = new GradientDrawable();
            cbg.setColor(0xFF3A6EA8);
            cbg.setCornerRadius(dp(12));
            cleanBtn.setBackground(cbg);
            cleanBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { runAsync(simpleCleanAction); }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(60));
            clp.topMargin = dp(8);
            root.addView(cleanBtn, clp);
        }

        simpleResult = new TextView(this);
        simpleResult.setText("点上面任意一个按钮开始。");
        simpleResult.setTextColor(MUTED);
        simpleResult.setTextSize(watch ? 9 : 11);
        simpleResult.setPadding(dp(4), dp(10), dp(4), dp(4));
        root.addView(simpleResult);

        if (!watch && !tv && (ff.unusual || vv.customRom || vv.gsi || vv.unlockedBootloader)) {
            Button rescueBtn = new Button(this);
            rescueBtn.setText("刷机救援台 · 异形屏 / 副屏 / 应急键盘");
            rescueBtn.setAllCaps(false);
            rescueBtn.setTextSize(13);
            rescueBtn.setTextColor(Color.WHITE);
            GradientDrawable rbg = new GradientDrawable();
            rbg.setColor(0xFF7A5AA8);
            rbg.setCornerRadius(dp(10));
            rescueBtn.setBackground(rbg);
            rescueBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, RescueActivity.class).putExtra("report", rescueReport())); }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
            rlp.topMargin = dp(8);
            root.addView(rescueBtn, rlp);
        }

        Button advBtn = new Button(this);
        advBtn.setText("高级工具（后台、存储、温控）");
        advBtn.setAllCaps(false);
        advBtn.setTextSize(watch ? 9 : 12);
        advBtn.setTextColor(0xFFAEB9CA);
        GradientDrawable advBg = new GradientDrawable();
        advBg.setColor(0xFF1B2130);
        advBg.setCornerRadius(dp(9));
        advBtn.setBackground(advBg);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(watch ? 38 : 46));
        alp.topMargin = dp(8);
        root.addView(advBtn, alp);

        LinearLayout advancedPanel = new LinearLayout(this);
        advancedPanel.setOrientation(LinearLayout.VERTICAL);
        advancedPanel.setVisibility(View.GONE);
        root.addView(advancedPanel);

        advancedPanel.addView(tempRow());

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
        row.addView(smallButton("后台", new Runnable() {
            @Override
            public void run() { showBackgroundDialog(); }
        }));
        row.addView(smallButton("存储", new Runnable() {
            @Override
            public void run() { showStorageDialog(); }
        }));
        advancedPanel.addView(row);

        LinearLayout rescueRow = new LinearLayout(this);
        rescueRow.setOrientation(LinearLayout.HORIZONTAL);
        rescueRow.setPadding(0, dp(8), 0, 0);
        rescueRow.addView(smallButton("刷机救援", rescueAction));
        rescueRow.addView(smallButton("输入法", imeSettingsAction));
        advancedPanel.addView(rescueRow);

        logView = new TextView(this);
        logView.setTextColor(0xFFAEBBCB);
        logView.setTextSize(watch ? 8 : tv ? 15 : 11);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(false);
        logView.setPadding(dp(2), dp(6), dp(2), dp(4));
        advancedPanel.addView(logView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(watch ? 100 : 180)));

        final LinearLayout panel = advancedPanel;
        advBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                panel.setVisibility(panel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });

        ScrollView page = new ScrollView(this);
        page.setFillViewport(true);
        page.addView(root);
        setContentView(page);
        if (tv || noTouch) bigBtn.requestFocus();
        append("轻量版就绪 · " + formFactor + " · 手势/遥控均可操作。");
        runAsync(statusAction);
        if (bgAuto) {
            runAsync(new Runnable() {
                @Override public void run() {
                    if (!vendor().lowEnd) ui.postDelayed(bgAutoTick, 120000);
                }
            });
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void setSimpleResult(final String text) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (simpleResult != null) simpleResult.setText(text);
            }
        });
    }

    private String simpleHeadline() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            StatFs stat = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            return "手机状态正常\n可用内存 " + formatBytes(mi.availMem)
                    + " · 剩余存储 " + formatBytes(stat.getAvailableBytes())
                    + "\n点按钮就行，不用懂参数";
        } catch (Throwable t) {
            return "手机状态正常\n点按钮就行，不用懂参数";
        }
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

    // ---------- 后台生态治理 ----------

    private void showBackgroundDialog() {
        ui.post(new Runnable() {
            @Override
            public void run() { buildBackgroundDialog(); }
        });
    }

    private void buildBackgroundDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(8));

        bgDialogView = new TextView(this);
        bgDialogView.setText("第三方后台 — · 可冻结 — · 已冻结 " + bgFrozen.size()
                + "\n自动冻结：" + (bgAuto ? "开" : "关") + " · 规则：前台/音频/系统应用永不处理"
                + "\n冻结为系统 inactive，用户再次启动应用时由系统恢复");
        bgDialogView.setTextColor(TEXT);
        bgDialogView.setTextSize(watch ? 10 : tv ? 15 : 12);
        bgDialogView.setLineSpacing(dp(2), 1f);
        box.addView(bgDialogView);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, 0);
        row.addView(dialogButton("扫描", new Runnable() {
            @Override public void run() { doBackgroundScan(false, false); }
        }));
        row.addView(dialogButton("整理", new Runnable() {
            @Override public void run() { doBackgroundScan(false, true); }
        }));
        bgDialogAutoBtn = dialogButton(bgAuto ? "自动开" : "自动关", new Runnable() {
            @Override public void run() { toggleBackgroundAuto(); }
        });
        row.addView(bgDialogAutoBtn);
        row.addView(dialogButton("解冻", new Runnable() {
            @Override public void run() { thawAllBackground(); }
        }));
        box.addView(row);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("后台生态治理")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();
    }

    private Button dialogButton(String label, final Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(watch ? 9 : tv ? 14 : 11);
        b.setTextColor(TEXT);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(2), dp(5), dp(2), dp(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1B2130);
        bg.setCornerRadius(dp(7));
        b.setBackground(bg);
        b.setFocusable(true);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runAsync(action); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(0, 0, dp(5), 0);
        b.setLayoutParams(lp);
        return b;
    }

    // ---------- 存储与保活 ----------

    private void showStorageDialog() {
        ui.post(new Runnable() {
            @Override public void run() { buildStorageDialog(); }
        });
    }

    private void buildStorageDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(8));

        storageDialogView = new TextView(this);
        storageDialogView.setText("内部存储 — · 本应用缓存 —\n常用保活 — · 保活服务 —");
        storageDialogView.setTextColor(TEXT);
        storageDialogView.setTextSize(watch ? 10 : tv ? 15 : 12);
        storageDialogView.setLineSpacing(dp(2), 1f);
        box.addView(storageDialogView);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, 0);
        row.addView(dialogButton("扫描", new Runnable() {
            @Override public void run() { scanStorage(); }
        }));
        row.addView(dialogButton("清缓存", new Runnable() {
            @Override public void run() { cleanCache(); }
        }));
        row.addView(dialogButton("保活", new Runnable() {
            @Override public void run() { toggleKeepAlive(); }
        }));
        row.addView(dialogButton("授权", new Runnable() {
            @Override public void run() { openUsageAccess(); }
        }));
        box.addView(row);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("存储与保活")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();
        scanStorage();
    }

    private void scanStorage() {
        loadCommonPackages();
        String text;
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            long total = stat.getTotalBytes();
            long free = stat.getAvailableBytes();
            long cache = dirSize(getCacheDir()) + dirSize(getExternalCacheDir());
            text = "内部存储 可用 " + formatBytes(free) + " / " + formatBytes(total)
                    + "\n本应用缓存 " + formatBytes(cache)
                    + " · 常用保活 " + commonPackages.size() + " 个"
                    + "\n保活服务 " + (prefs.getBoolean("keep_alive", false) ? "开" : "关")
                    + " · " + (hasRoot ? "ROOT 就绪" : "标准模式只读");
        } catch (Throwable t) {
            text = "存储读取失败：" + t;
        }
        final String line = text;
        ui.post(new Runnable() { @Override public void run() {
            if (storageDialogView != null) storageDialogView.setText(line);
        }});
        append("存储：" + line.replace('\n', ' '));
    }

    private void cleanCache() {
        long[] bytes = new long[1];
        int failed = 0;
        failed += deleteChildren(getCacheDir(), bytes);
        failed += deleteChildren(getExternalCacheDir(), bytes);
        append("已清理本应用缓存 " + formatBytes(bytes[0]) + " · 跳过 " + failed + " 个");
        scanStorage();
    }

    private int deleteChildren(File dir, long[] bytes) {
        if (dir == null || !dir.exists()) return 0;
        int failed = 0;
        File[] files = dir.listFiles();
        if (files == null) return 1;
        for (File f : files) {
            if (f.isDirectory()) {
                long[] sub = new long[1];
                failed += deleteChildren(f, sub);
                bytes[0] += sub[0];
                if (!f.delete()) failed++;
            } else {
                long len = f.length();
                if (f.delete()) bytes[0] += len; else failed++;
            }
        }
        return failed;
    }

    private long dirSize(File dir) {
        if (dir == null || !dir.exists()) return 0;
        if (dir.isFile()) return dir.length();
        long total = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File f : files) total += dirSize(f);
        return total;
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024);
        return String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024 / 1024);
    }

    private void toggleKeepAlive() {
        if (vendor().lowEnd) {
            append("这台设备内存很小，常驻保活反而更占内存；XSE 没有启动保活服务，只用一键释放/清缓存即可。");
            scanStorage();
            return;
        }
        boolean on = prefs.getBoolean("keep_alive", false);
        Intent svc = new Intent(this, XseKeepAliveService.class);
        if (on) {
            stopService(svc);
            prefs.edit().putBoolean("keep_alive", false).apply();
            append("保活服务已停止。");
        } else {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc); else startService(svc);
            prefs.edit().putBoolean("keep_alive", true).apply();
            append("保活服务已启动：前台通知 + START_STICKY；系统内存极紧时仍可能被回收。");
        }
        scanStorage();
    }

    private void loadCommonPackages() {
        commonPackages.clear();
        if (Build.VERSION.SDK_INT < 21) return;
        if (vendor().lowEnd) return;
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            long end = System.currentTimeMillis();
            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY,
                    end - 7L * 24 * 60 * 60 * 1000, end);
            if (stats == null || stats.isEmpty()) return;
            java.util.Collections.sort(stats, new java.util.Comparator<UsageStats>() {
                @Override public int compare(UsageStats a, UsageStats b) {
                    long av = a.getTotalTimeInForeground();
                    long bv = b.getTotalTimeInForeground();
                    return av < bv ? 1 : (av > bv ? -1 : 0);
                }
            });
            for (UsageStats s : stats) {
                if (commonPackages.size() >= 12) break;
                if (s.getPackageName().equals(getPackageName())) continue;
                if (s.getTotalTimeInForeground() < 5 * 60 * 1000) continue;
                commonPackages.add(s.getPackageName());
            }
        } catch (Throwable ignored) { }
    }

    private void openUsageAccess() {
        try {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            append("请在使用情况访问页允许 XSE Lite，然后返回重新扫描。");
        } catch (Throwable t) {
            append("无法打开使用情况设置：" + t);
        }
    }

    private void doBackgroundScan(boolean autoFreeze, boolean tidy) {
        if (bgBusy) {
            append("后台任务正在执行，稍后再试。");
            return;
        }
        bgBusy = true;
        try {
            VendorProfile v = vendor();
            if (autoFreeze && v.lowEnd) {
                append("低内存设备：自动冻结扫描会持续占 CPU，已跳过；需要时请手动整理。");
                return;
            }
            boolean root = detectRoot();
            loadCommonPackages();
            updateBgDialog(root ? "正在扫描第三方后台…\n保护前台、音频、输入法、系统与厂商组件"
                    : "标准模式：只读扫描\n可查看后台与占用；root 后才执行 inactive 冻结");
            Set<String> thirdParty = thirdPartyPackages();
            Set<String> foreground = foregroundPackages();
            foreground.addAll(visiblePackages());
            foreground.addAll(audioPackages());
            List<String[]> procs = backgroundProcesses(thirdParty, foreground);
            int freezeable = 0;
            int frozenNow = 0;
            for (String[] p : procs) {
                if (!isProtectedBackgroundPackage(p[1]) && !bgFrozen.contains(p[1])) freezeable++;
            }
            if (root && autoFreeze && Build.VERSION.SDK_INT >= 23) {
                for (String[] p : procs) {
                    String pkg = p[1];
                    if (bgFrozen.contains(pkg)) continue;
                    if (isProtectedBackgroundPackage(pkg)) continue;
                    String[] r = runRoot("am set-inactive " + pkg + " true 2>&1");
                    String out = r[1].toLowerCase(Locale.US);
                    if ("0".equals(r[0]) && !out.contains("error") && !out.contains("unknown")) {
                        runRoot("am set-standby-bucket " + pkg + " restricted 2>&1");
                        bgFrozen.add(pkg);
                        frozenNow++;
                    }
                }
                saveFrozen();
            }
            if (tidy) {
                if (root) {
                    String[] kill = runRoot("am kill-all 2>&1");
                    append("后台回收：" + (kill[1].isEmpty() ? "完成" : kill[1]));
                    if (v.skipPageCacheDrop()) {
                        append("页缓存：厂商调度/低内存设备跳过 drop_caches。");
                    } else {
                        String[] drop = runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                        append("页缓存：" + ("0".equals(drop[0]) ? "完成" : drop[1]));
                    }
                } else {
                    append("标准模式不执行 am kill-all；仅做只读扫描与本应用缓存清理。");
                }
            }
            String line1 = "第三方后台 " + procs.size() + " · 可冻结 " + freezeable
                    + " · 已冻结 " + bgFrozen.size() + " · 常用保活 " + commonPackages.size();
            String line2;
            if (autoFreeze && root) {
                line2 = "自动托管新冻结 " + frozenNow + " 个 · 可用 " + mbText(memAvailableKB());
            } else if (tidy) {
                line2 = "整理完成 · 可用 " + mbText(memAvailableKB());
            } else {
                line2 = "内存压力 " + usedMemPercent() + "% · 可用 " + mbText(memAvailableKB())
                        + (root ? "" : " · 标准模式只读");
            }
            updateBgDialog(line1 + "\n" + line2
                    + "\n" + (root ? "冻结为系统 inactive，再次启动应用时由系统恢复"
                            : "未 root：仅扫描，不冻结其他应用"));
            append("后台生态：" + line1 + "；" + line2);
        } catch (Throwable t) {
            append("后台治理失败：" + t);
        } finally {
            bgBusy = false;
        }
    }

    private List<String[]> backgroundProcesses(Set<String> thirdParty, Set<String> foreground) {
        List<String[]> list = new ArrayList<String[]>();
        String out = hasRoot ? runRoot("ps -A -o PID,NAME,RSS 2>/dev/null")[1]
                : sh("ps -A -o PID,NAME,RSS 2>/dev/null")[1];
        if (!out.contains("PID")) out = hasRoot ? runRoot("ps -A 2>/dev/null")[1]
                : sh("ps -A 2>/dev/null")[1];
        for (String line : out.split("\n")) {
            line = line.trim();
            if (line.length() == 0 || line.startsWith("PID") || line.startsWith("[err]")) continue;
            String[] cols = line.split("\\s+");
            int pid;
            String name;
            long rssKb;
            try {
                if (cols.length >= 4 && cols[0].matches("\\d+")) {
                    pid = Integer.parseInt(cols[0]);
                    name = cols[1];
                    rssKb = Long.parseLong(cols[2]);
                } else if (cols.length >= 9 && cols[0].matches("\\d+")) {
                    pid = Integer.parseInt(cols[0]);
                    rssKb = Long.parseLong(cols[4]);
                    name = cols[cols.length - 1];
                } else continue;
            } catch (Throwable ignored) { continue; }
            if (pid <= 1 || pid == android.os.Process.myPid()) continue;
            if (!name.contains(".")) continue;
            String pkg = name.contains(":") ? name.substring(0, name.indexOf(':')) : name;
            if (!thirdParty.contains(pkg)) continue;
            if (foreground.contains(pkg)) continue;
            if (rssKb < 18 * 1024) continue;
            list.add(new String[]{String.valueOf(pid), pkg, String.valueOf(rssKb)});
        }
        return list;
    }

    private Set<String> thirdPartyPackages() {
        Set<String> set = new HashSet<String>();
        String[] r = sh("pm list packages -3 2>/dev/null");
        if (r[1].length() == 0) r = runRoot("pm list packages -3 2>/dev/null");
        for (String line : r[1].split("\n")) {
            line = line.trim();
            if (line.startsWith("package:")) set.add(line.substring(8));
        }
        return set;
    }

    private Set<String> foregroundPackages() {
        Set<String> set = new HashSet<String>();
        String out = hasRoot ? runRoot("dumpsys activity activities 2>/dev/null")[1]
                : sh("dumpsys activity activities 2>/dev/null")[1];
        if (out.length() == 0) out = hasRoot ? runRoot("dumpsys window windows 2>/dev/null")[1]
                : sh("dumpsys window windows 2>/dev/null")[1];
        for (String line : out.split("\n")) {
            if (!(line.contains("mResumedActivity") || line.contains("topResumedActivity")
                    || line.contains("mFocusedApp") || line.contains("mCurrentFocus"))) continue;
            int slash = line.indexOf('/');
            if (slash <= 0) continue;
            int start = slash;
            while (start > 0) {
                char c = line.charAt(start - 1);
                if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == '_' || c == '.') start--;
                else break;
            }
            String pkg = line.substring(start, slash);
            if (pkg.length() > 3) set.add(pkg);
        }
        return set;
    }

    private Set<String> visiblePackages() {
        Set<String> set = new HashSet<String>();
        String out = hasRoot ? runRoot("dumpsys window windows 2>/dev/null")[1]
                : sh("dumpsys window windows 2>/dev/null")[1];
        String current = null;
        boolean viewVisible = false;
        boolean policyVisible = false;
        for (String line : out.split("\n")) {
            if (line.contains("Window #") && line.contains("/")) {
                if (current != null && viewVisible && policyVisible) set.add(current);
                current = packageFromLine(line);
                viewVisible = false;
                policyVisible = false;
            } else if (current != null) {
                if (line.contains("mViewVisibility=0x0")) viewVisible = true;
                if (line.contains("mPolicyVisibility=true")) policyVisible = true;
            }
        }
        if (current != null && viewVisible && policyVisible) set.add(current);

        String acts = hasRoot ? runRoot("dumpsys activity activities 2>/dev/null")[1] : sh("dumpsys activity activities 2>/dev/null")[1];
        for (String line : acts.split("\n")) {
            if (line.contains("visible=true") && line.contains("/")) {
                String pkg = packageFromLine(line);
                if (pkg.length() > 3) set.add(pkg);
            }
        }
        return set;
    }

    private Set<String> audioPackages() {
        Set<String> set = new HashSet<String>();
        String out = hasRoot ? runRoot("dumpsys media_session 2>/dev/null")[1]
                : sh("dumpsys media_session 2>/dev/null")[1];
        out += "\n" + (hasRoot ? runRoot("dumpsys audio 2>/dev/null")[1]
                : sh("dumpsys audio 2>/dev/null")[1]);
        for (String line : out.split("\n")) {
            int pos = line.indexOf("package=");
            if (pos < 0) continue;
            String rest = line.substring(pos + 8).trim();
            int end = 0;
            while (end < rest.length()) {
                char c = rest.charAt(end);
                if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == '_' || c == '.') end++;
                else break;
            }
            String pkg = rest.substring(0, end);
            if (pkg.length() > 3) set.add(pkg);
        }
        return set;
    }

    private String packageFromLine(String line) {
        int slash = line.indexOf('/');
        if (slash <= 0) return "";
        int start = slash;
        while (start > 0) {
            char c = line.charAt(start - 1);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '.') start--;
            else break;
        }
        return line.substring(start, slash);
    }

    private boolean isProtectedBackgroundPackage(String pkg) {
        if (pkg.equals(getPackageName())) return true;
        if (commonPackages.contains(pkg)) return true;
        if (pkg.startsWith("com.android.") || pkg.startsWith("com.google.android.")
                || pkg.startsWith("com.qualcomm.") || pkg.startsWith("com.mediatek.")
                || pkg.startsWith("com.oplus.") || pkg.startsWith("com.coloros.")
                || pkg.startsWith("com.miui.") || pkg.startsWith("com.xiaomi.")
                || pkg.startsWith("com.huawei.") || pkg.startsWith("com.hihonor.")
                || pkg.startsWith("com.vivo.") || pkg.startsWith("com.iqoo.")
                || pkg.startsWith("com.samsung.") || pkg.startsWith("com.oneplus.")
                || pkg.startsWith("vendor.") || pkg.startsWith("android")) return true;
        String[] protectedApps = {
                "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.wework",
                "com.alibaba.android.rimet", "com.ss.android.lark", "com.dingtalk",
                "com.eg.android.AlipayGphone", "com.unionpay", "com.tencent.mtt",
                "com.tencent.qqmusic", "com.netease.cloudmusic", "com.kugou",
                "tv.danmaku.bili", "com.tencent.qqlive", "com.qiyi.video",
                "com.youku.phone", "com.netflix.mediaclient", "org.videolan.vlc",
                "com.sohu.inputmethod.sogou", "com.iflytek.inputmethod",
                "com.baidu.input", "com.teslacoilsw.launcher", "org.telegram.messenger",
                "org.thoughtcrime.securesms", "com.whatsapp", "com.facebook.orca",
                "com.discord", "com.dropbox.android", "com.microsoft.skydrive"
        };
        for (String p : protectedApps) if (pkg.equals(p)) return true;
        String lower = pkg.toLowerCase(Locale.US);
        return lower.contains("launcher") || lower.contains("keyboard")
                || lower.contains("inputmethod") || lower.contains("alarm")
                || lower.contains("clock") || lower.contains("dialer")
                || lower.contains("contacts") || lower.contains("security")
                || lower.contains("wallet") || lower.contains("music")
                || lower.contains("player") || lower.contains("radio");
    }

    private void toggleBackgroundAuto() {
        bgAuto = !bgAuto;
        prefs.edit().putBoolean("bg_auto", bgAuto).apply();
        if (bgDialogAutoBtn != null) bgDialogAutoBtn.setText(bgAuto ? "自动开" : "自动关");
        append("自动冻结 → " + (bgAuto ? "开（每 2 分钟；XSE 进程存活期间）" : "关"));
        if (bgAuto) {
            ui.removeCallbacks(bgAutoTick);
            if (vendor().lowEnd) {
                append("低内存设备不适合每 2 分钟自动扫描，已只保留手动整理。");
            } else {
                ui.postDelayed(bgAutoTick, 120000);
            }
            runAsync(new Runnable() {
                @Override public void run() { doBackgroundScan(true, false); }
            });
        } else {
            ui.removeCallbacks(bgAutoTick);
            updateBgDialog("自动冻结已关闭 · 已冻结 " + bgFrozen.size()
                    + "\n点“解冻”恢复全部 inactive 状态");
        }
    }

    private final Runnable bgAutoTick = new Runnable() {
        @Override
        public void run() {
            if (!bgAuto) return;
            runAsync(new Runnable() {
                @Override public void run() { doBackgroundScan(true, false); }
            });
            ui.postDelayed(this, 120000);
        }
    };

    private void thawAllBackground() {
        if (!detectRoot()) {
            append("无 root，无法解冻。");
            return;
        }
        int count = bgFrozen.size();
        for (String pkg : new HashSet<String>(bgFrozen)) {
            runRoot("am set-inactive " + pkg + " false 2>&1");
            runRoot("am set-standby-bucket " + pkg + " active 2>&1");
        }
        bgFrozen.clear();
        saveFrozen();
        updateBgDialog("已解除全部 inactive 冻结 · 已冻结 0\n相关应用可正常启动");
        append("已解冻 " + count + " 个应用。");
    }

    private void saveFrozen() {
        if (prefs != null) {
            prefs.edit().putStringSet("bg_frozen", new HashSet<String>(bgFrozen)).apply();
        }
    }

    private void updateBgDialog(final String text) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (bgDialogView != null) bgDialogView.setText(text);
            }
        });
    }

    private int usedMemPercent() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return (int) (100 - mi.availMem * 100 / mi.totalMem);
        } catch (Throwable t) {
            return 0;
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        FormFactorProfile now = FormFactorProfile.detect(getApplicationContext());
        if (formFactorProfile == null || formFactorProfile.layoutChanged(now)) {
            formFactorProfile = now;
            recreate();
        }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(bgAutoTick);
        super.onDestroy();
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

    private VendorProfile vendor() {
        if (vendorProfile == null) {
            vendorProfile = VendorProfile.detect(getApplicationContext());
        }
        return vendorProfile;
    }

    private FormFactorProfile formFactor() {
        if (formFactorProfile == null) {
            formFactorProfile = FormFactorProfile.detect(getApplicationContext());
        }
        return formFactorProfile;
    }

    private String detectVendorFamily() {
        return vendor().family;
    }

    private boolean isVendorDevice() {
        return vendor().vendorTuned;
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
        if (vendorEvidenceCache != null) return vendorEvidenceCache;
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
        vendorEvidenceCache = sb.toString();
        return vendorEvidenceCache;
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

    private final Runnable simpleCleanAction = new Runnable() {
        @Override
        public void run() {
            long before = dirSize(getCacheDir()) + dirSize(getExternalCacheDir());
            cleanCache();
            setSimpleResult("已清理 " + formatBytes(before)
                    + " 本应用缓存。照片、聊天记录和你的文件都没有动。");
            ui.post(new Runnable() {
                @Override public void run() {
                    if (statusView != null) statusView.setText(simpleHeadline());
                }
            });
        }
    };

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
            VendorProfile v = vendor();

            append("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
            append(Build.MANUFACTURER + " " + Build.MODEL);
            append("形态 " + formFactor + " · " + formFactor().detail
                    + (lowRam ? " · 低内存" : "") + (noTouch ? " · 无触控" : ""));
            append("可用 " + mbText(avail) + " / " + mbText(mi.totalMem / 1024) + " · root " + (root ? "有" : "无"));
            append("调频 " + (gov.isEmpty() ? "不可读/厂商锁定" : gov));
            append("厂商族 " + family + " · " + v.detail);
            append("调度迹象 " + (evidence.length() == 0 ? "未探测到当前高性能模式" : evidence));
            append("适配 " + v.policyText());
            append("温控 " + thermalSummary());
            append("策略 " + (v.preserveScheduler()
                    ? "保留厂商调度，只做后台/缓存层" : "保守 interactive / ondemand"));

            final String head = simpleHeadline();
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
            VendorProfile v = vendor();
            try {
                clearLog();
                append("== 一键释放（轻量 / 兼容）==");
                append("形态 " + formFactor + " · " + thermalSummary());
                if (!detectRoot()) {
                    long beforeCache = dirSize(getCacheDir()) + dirSize(getExternalCacheDir());
                    append("无 root，只读模式，不硬关其他 App。");
                    append("老设备建议：开发者选项 → 后台进程限制，或 PC 无线 ADB。");
                    cleanCache();
                    long cleared = Math.max(0, beforeCache - dirSize(getCacheDir()) - dirSize(getExternalCacheDir()));
                    setSimpleResult("已清理 " + formatBytes(cleared)
                            + " 本应用缓存。没有 root，其他 App 由系统管理，不会被硬关。");
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (statusView != null) statusView.setText(simpleHeadline());
                        }
                    });
                    return;
                }
                if (thermalCritical()) {
                    append("系统热保护已进入严重档：XSE 不执行任何写操作。");
                    restoreGovernors();
                    setSimpleResult("温度太高，系统已经进入热保护。XSE 这次没有动手，先让设备降降温。");
                    return;
                }

                String family = detectVendorFamily();
                String evidence = vendorEvidence();
                boolean hot = thermalBlocked();
                append("厂商族 " + family + " · " + v.detail);
                append("适配 " + v.policyText());
                append("调度迹象 " + (evidence.length() == 0 ? "未探测到" : evidence));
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
                    if (v.skipPageCacheDrop()) {
                        append("页缓存：厂商调度/低内存设备跳过 drop_caches，避免缓存重载卡顿。");
                    } else {
                        String[] drop = runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                        append("页缓存：" + ("0".equals(drop[0]) ? "完成" : drop[1]));
                    }
                    if (v.skipFstrim()) {
                        append("fstrim：厂商已有存储优化 / 低内存设备跳过，避免拖慢 eMMC。");
                    } else {
                        String[] trim = runRoot("sm fstrim 2>&1 || fstrim /data 2>&1");
                        append("fstrim：" + (trim[1].isEmpty() ? "完成" : trim[1]));
                    }
                }

                if (v.preserveScheduler() || evidence.length() > 0 || hot) {
                    append("调度：保持厂商/系统原策略，不写 governor；避免与厂商游戏/性能模式叠加。");
                } else if (!v.allowGovernorWrite()) {
                    append("调度：低内存/移植 ROM 上调频写入不可靠，跳过。");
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
                setSimpleResult("已整理后台：可用内存 " + mbText(before) + " → " + mbText(after)
                        + "。" + (v.lowEnd ? " 低内存设备只做轻量整理。" : (v.skipPageCacheDrop()
                        ? " 已按 " + v.shortName() + " 保留厂商调度。" : "")));
            } finally {
                setBusy(false);
            }
        }
    };

    private void openRescue() {
        ui.post(new Runnable() {
            @Override public void run() {
                try {
                    Intent i = new Intent(MainActivity.this, RescueActivity.class);
                    i.putExtra("report", rescueReport());
                    startActivity(i);
                } catch (Throwable t) {
                    setSimpleResult("救援台启动失败：" + t.getClass().getSimpleName());
                }
            }
        });
    }

    private String rescueReport() {
        FormFactorProfile ff = formFactor();
        VendorProfile v = vendor();
        StringBuilder sb = new StringBuilder();
        sb.append("— XSE 刷机 / 异形屏画像 —\n");
        sb.append("机型: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n");
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" / API ").append(Build.VERSION.SDK_INT).append("\n");
        sb.append("形态: ").append(ff.label).append("\n");
        if (ff.detail != null && ff.detail.length() > 0) sb.append("形态细节: ").append(ff.detail).append("\n");
        sb.append("屏幕: ").append(ff.widthDp).append("×").append(ff.heightDp)
                .append("dp · smallest ").append(ff.smallestDp)
                .append("dp · 显示 ").append(ff.displayCount).append(" 块\n");
        sb.append("厂商画像: ").append(v.shortName()).append("\n");
        if (v.detail != null && v.detail.length() > 0) sb.append("细节: ").append(v.detail).append("\n");
        sb.append("策略: ").append(v.policyText()).append("\n");
        sb.append("自定义 ROM: ").append(v.customRom ? "是" : "否")
                .append(" · GSI: ").append(v.gsi ? "是" : "否")
                .append(" · 已解锁 BL: ").append(v.unlockedBootloader ? "是" : "否").append("\n");
        sb.append("提示: 缺失的铰链/副屏/卷轴 HAL 无法由普通应用补齐，救援台只做识别、设置入口、应急键盘和副屏面板。\n");
        return sb.toString();
    }

    private final Runnable compatAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== 形态 / 厂商兼容检测（只读）==");
            append("形态 " + formFactor + " · " + formFactor().detail
                    + (noTouch ? " · 无触控 / 遥控优先" : " · 触控可用")
                    + (lowRam ? " · 低内存" : ""));
            String family = detectVendorFamily();
            String evidence = vendorEvidence();
            VendorProfile v = vendor();
            append("品牌族 " + family);
            append("适配画像 " + v.detail + (v.lowEnd ? " · 低内存设备" : ""));
            append("系统 " + Build.VERSION.RELEASE + " / API " + Build.VERSION.SDK_INT
                    + " · " + Build.HARDWARE);
            append("governor " + (currentGovernors().length() == 0 ? "不可读" : currentGovernors()));
            append("高性能迹象 " + (evidence.length() == 0 ? "未探测到（不代表厂商模式关闭）" : evidence));
            append("温控 " + thermalSummary());
            append("");
            append("适配结论：");
            append("· " + v.policyText() + "。");
            if (v.colorOs) {
                append("· ColorOS 15+ 的潮汐/极光负责缓存和调度，XSE 不写 governor、不丢页缓存。");
            }
            if (v.fanxingCompiler) {
                append("· ColorOS 16 繁星编译器：保留 Java/底层融合编译链，不跑 dexopt、不清编译缓存、不读改编译产物。");
            }
            if (v.gameKernel) {
                append("· 已识别一加/ColorOS 游戏内核族，风驰调度继续负责 CPU/GPU，XSE 只做框架层回收。");
            }
            if (v.crossPort) {
                append("· 跨品牌 ColorOS 移植：先探测调频节点，不盲写 /sys。");
            }
            if (v.customRom || v.gsi) {
                append("· 自定义 ROM/GSI：保留系统调度，不写 governor、不清页缓存；刷机后的 HAL/节点不标准时不盲写 /sys。");
            }
            if (v.unlockedBootloader) {
                append("· 已解锁 BL：按自定义系统对待，不做未验证的底层写入。");
            }
            if (v.lowEnd) {
                append("· 低内存原因 " + (v.lowEndReason.length() == 0 ? "设备能力较低" : v.lowEndReason)
                        + "：跳过深扫描、fstrim、drop_caches。");
            }
            FormFactorProfile ff = formFactor();
            if (ff.unusual) {
                append("· " + ff.label + "：折叠/卷轴/滑盖/双屏切换时重建布局，不假设固定横竖；双屏/铰链设备保留系统窗口策略。");
            } else if (ff.large) {
                append("· 大屏 / 平板：增加左右留白，按钮保持可点，不把卡片拉成一条。");
            }
            if (watch) append("· 手表：小屏/圆屏排版，触控优先，无电池温度时降级为时间/热状态判断。");
            else if (tv) append("· TV / 盒子：D-pad 焦点、无触控可用；不依赖 Google 服务。");
            else if (noTouch) append("· 无触控设备：按钮可聚焦，遥控 OK 键执行。");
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
            append("v2.5.0-lite · minSdk 19 · Android 4.4+");
            append("后台治理：Android 6.0+ 且 root 时用 am set-inactive 冻结；无 root / 低版本只读或仅整理。");
            append("形态：手机 / 平板 / 手表 / TV / 电视盒子 / 车机 / 无触控设备");
            append("适配：小屏与圆屏排版、D-pad 焦点、无触控、低内存、无 Google 服务降级");
            append("厂商适配：ColorOS 潮汐/极光、ColorOS 16 繁星编译器、一加风驰游戏内核、HyperOS/OriginOS/MagicOS 等保留厂商调度；跨品牌 ColorOS 先探测节点。");
            append("异形屏：折叠/卷轴/滑盖/双屏按 Configuration 重建布局，大屏加留白，不假设固定横竖。");
            append("刷机兼容：自定义 ROM/GSI/已解锁 BL 保留系统调度，不写 governor、不清页缓存、不盲写 /sys。");
            append("刷机救援：屏幕/铰链/副屏/输入法画像 + 系统设置入口 + 可选应急键盘；缺失 HAL 不假装能补。");
            append("刷机救援：救援台汇总屏幕/铰链/副屏/输入法状态，提供系统设置入口、副屏面板和可选应急键盘；缺失 HAL 不能由普通应用补齐。");
            append("低内存：Android Go / TV 盒子 / 手表跳过深扫描、fstrim、drop_caches，不常驻保活。");
            append("温控：用户可调 " + TEMP_MIN + "–" + TEMP_MAX + "°C，系统热保护优先");
            append("调度：识别厂商高性能迹象时保持原策略；AOSP/老设备走 interactive / ondemand");
            append("优化：am kill-all + 自身缓存；drop_caches / fstrim 只在非厂商、非低端设备执行。");
            append("");
            append("PC 无线 ADB：adb pair IP:端口 → adb connect IP:端口");
        }
    };
}



