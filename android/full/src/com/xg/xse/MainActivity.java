package com.xg.xse;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.res.Configuration;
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
import android.view.Window;
import android.view.WindowManager;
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
 * XG SYSTEM ENGINE · Android 标准版（API 24+，Android 7.0 及以上）
 *
 * 量化输出：优化前后可用内存、进程数、调频策略写入数量都会打印成数字。
 * 设计约束：无 root 只读；所有写操作逐条打印命令结果；不修改系统分区。
 */
public class MainActivity extends Activity {

    private TextView statusView;
    private TextView logView;
    private TextView simpleResult;
    private TextView tempView;
    private TextView backgroundView;
    private TextView bgBadge;
    private TextView storageView;
    private Button keepAliveBtn;
    private Button optimizeBtn;
    private Button releaseBtn;
    private Button bgAutoBtn;
    private final Set<String> commonPackages = new HashSet<String>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HashMap<String, String> originalGovernors = new HashMap<String, String>();
    private final Set<String> bgFrozen = new HashSet<String>();
    private SharedPreferences prefs;
    private int tempLimit = 45;
    private boolean rootChecked = false;
    private boolean hasRoot = false;
    private boolean govWritten = false;
    private boolean bgAuto = false;
    private boolean bgBusy = false;
    private volatile boolean busy = false;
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

        FormFactorProfile ff = formFactor();
        VendorProfile vv = vendor();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(ff.contentPaddingDp());
        root.setPadding(pad, dp(ff.large ? 24 : 18), pad, dp(12));

        TextView title = new TextView(this);
        title.setText("XG 手机助手");
        title.setTextColor(TEXT);
        title.setTextSize(ff.titleSizeSp());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("让手机更轻快 · 不用懂参数 · " + ff.label);
        sub.setTextColor(MUTED);
        sub.setTextSize(12);
        sub.setPadding(0, dp(4), 0, dp(12));
        root.addView(sub);

        statusView = new TextView(this);
        statusView.setTextColor(TEXT);
        statusView.setTextSize(14);
        statusView.setLineSpacing(dp(3), 1f);
        statusView.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable card = new GradientDrawable();
        card.setColor(CARD);
        card.setCornerRadius(dp(12));
        statusView.setBackground(card);
        statusView.setText("正在读取手机状态…");
        root.addView(statusView, fullWidth());

        root.addView(simpleActionCard("01 · 让手机快一点", "一键加速",
                "清掉临时缓存，能回收的内存顺手回收；不会假装清内存就是提速。",
                "立即加速", 0xFF2E8B72, simpleBoostAction), fullWidth());
        root.addView(simpleActionCard("02 · 腾出空间", "清理空间",
                "只清本应用缓存，不碰照片、聊天记录和你的文件。",
                "清理一下", 0xFF3A6EA8, simpleCleanAction), fullWidth());
        root.addView(simpleActionCard("03 · 常用应用不被乱关", "保持常用软件",
                "常用 App 优先保留，只让无关后台休息；系统仍可能回收，尽量温柔。",
                "开启保护", 0xFF9A6A2B, simpleKeepAction), fullWidth());

        if (ff.unusual || vv.customRom || vv.gsi || vv.unlockedBootloader) {
            root.addView(simpleActionCard("04 · 刷机后屏幕不听话", "异形屏救援台",
                    "折叠 / 滑盖 / 卷轴 / 双屏校准，副屏面板与应急键盘；只做应用层能做的急救。",
                    "打开救援台", 0xFF7A5AA8, rescueAction), fullWidth());
        }

        simpleResult = new TextView(this);
        simpleResult.setText("点上面任意一个按钮开始。");
        simpleResult.setTextColor(MUTED);
        simpleResult.setTextSize(11);
        simpleResult.setPadding(dp(4), dp(10), dp(4), dp(6));
        root.addView(simpleResult);

        Button advancedBtn = new Button(this);
        advancedBtn.setText("高级工具（后台、存储、温控）");
        advancedBtn.setAllCaps(false);
        advancedBtn.setTextSize(12);
        advancedBtn.setTextColor(0xFFAEB9CA);
        GradientDrawable advBg = new GradientDrawable();
        advBg.setColor(0xFF1B2130);
        advBg.setCornerRadius(dp(9));
        advancedBtn.setBackground(advBg);
        root.addView(advancedBtn, fullWidth());

        LinearLayout advancedPanel = new LinearLayout(this);
        advancedPanel.setOrientation(LinearLayout.VERTICAL);
        advancedPanel.setVisibility(View.GONE);
        root.addView(advancedPanel, fullWidth());

        bgAuto = prefs.getBoolean("bg_auto", false);
        Set<String> savedFrozen = prefs.getStringSet("bg_frozen", null);
        if (savedFrozen != null) bgFrozen.addAll(savedFrozen);

        advancedPanel.addView(buttonRow(new String[]{"刷新状态", "一键优化"},
                new Runnable[]{statusAction, optimizeAction}));
        advancedPanel.addView(tempRow());
        advancedPanel.addView(backgroundCard(), fullWidth());
        advancedPanel.addView(storageCard(), fullWidth());
        if (prefs.getBoolean("keep_alive", false)) {
            keepAliveBtn.setText("保活服务：开");
            try {
                Intent keep = new Intent(this, XseKeepAliveService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(keep); else startService(keep);
            } catch (Throwable ignored) { }
        }
        advancedPanel.addView(buttonRow(new String[]{"释放内存", "预热常用应用"},
                new Runnable[]{releaseAction, preloadAction}));
        advancedPanel.addView(buttonRow(new String[]{"刷机救援", "输入法设置"},
                new Runnable[]{rescueAction, imeSettingsAction}));
        advancedPanel.addView(buttonRow(new String[]{"兼容检测", "无线 ADB", "关于"},
                new Runnable[]{compatAction, adbHelpAction, aboutAction}));

        logView = new TextView(this);
        logView.setTextColor(0xFFAEBBCB);
        logView.setTextSize(11);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setPadding(dp(4), dp(10), dp(4), dp(10));
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(180));
        logLp.topMargin = dp(8);
        advancedPanel.addView(logView, logLp);

        final LinearLayout panel = advancedPanel;
        advancedBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                panel.setVisibility(panel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });

        ScrollView page = new ScrollView(this);
        page.setFillViewport(true);
        page.addView(root);
        setContentView(page);
        append("就绪。标准版支持 Android 7.0+；轻量版请安装 XG SE Lite。");
        runAsync(new Runnable() {
            @Override public void run() {
                loadCommonPackages();
                scanStorage();
            }
        });
        runAsync(statusAction);
        if (bgAuto) {
            runAsync(new Runnable() {
                @Override public void run() {
                    if (!vendor().lowEnd) ui.postDelayed(bgAutoTick, 120000);
                }
            });
        }
    }

    private LinearLayout.LayoutParams fullWidth() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        return lp;
    }

    private View simpleActionCard(String kicker, String title, String desc,
                                  String buttonText, int color, final Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(12));
        card.setBackground(bg);

        TextView k = new TextView(this);
        k.setText(kicker);
        k.setTextColor(color == 0xFF3A6EA8 ? 0xFF8FB6FF : (color == 0xFF9A6A2B ? 0xFFF0B45A : ACCENT));
        k.setTextSize(11);
        k.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(k);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(TEXT);
        t.setTextSize(21);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(4), 0, dp(4));
        card.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextColor(MUTED);
        d.setTextSize(12);
        d.setLineSpacing(dp(2), 1f);
        card.addView(d);

        Button b = new Button(this);
        b.setText(buttonText);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        GradientDrawable bb = new GradientDrawable();
        bb.setColor(color);
        bb.setCornerRadius(dp(10));
        b.setBackground(bb);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runAsync(action); }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(54));
        blp.topMargin = dp(10);
        card.addView(b, blp);
        return card;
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
                    + "\n点下面按钮就行";
        } catch (Throwable t) {
            return "手机状态正常\n点下面按钮就行";
        }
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

    private View backgroundCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(12));
        card.setBackground(bg);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("后台生态");
        title.setTextColor(TEXT);
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        bgBadge = new TextView(this);
        bgBadge.setText("ROOT 检测中");
        bgBadge.setTextSize(10);
        bgBadge.setTextColor(ACCENT);
        bgBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable badge = new GradientDrawable();
        badge.setColor(0xFF1B2A24);
        badge.setCornerRadius(dp(5));
        bgBadge.setBackground(badge);
        head.addView(bgBadge);
        card.addView(head);

        backgroundView = new TextView(this);
        backgroundView.setText("第三方后台 — · 可冻结 — · 已冻结 " + bgFrozen.size()
                + "\n自动冻结：" + (bgAuto ? "开" : "关") + " · 规则：前台/音频/系统应用永不处理");
        backgroundView.setTextColor(0xFFB8C6D8);
        backgroundView.setTextSize(11);
        backgroundView.setLineSpacing(dp(2), 1f);
        backgroundView.setPadding(0, dp(5), 0, dp(7));
        card.addView(backgroundView);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(bgButton("扫描", new Runnable() {
            @Override public void run() { doBackgroundScan(false, false); }
        }), bgWeight());
        actions.addView(bgButton("整理", new Runnable() {
            @Override public void run() { doBackgroundScan(false, true); }
        }), bgWeight());
        bgAutoBtn = bgButton(bgAuto ? "自动：开" : "自动：关", new Runnable() {
            @Override public void run() { toggleBackgroundAuto(); }
        });
        actions.addView(bgAutoBtn, bgWeight());
        actions.addView(bgButton("解冻", new Runnable() {
            @Override public void run() { thawAllBackground(true); }
        }), bgWeight());
        card.addView(actions);
        return card;
    }

    private LinearLayout.LayoutParams bgWeight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(0, 0, dp(5), 0);
        return lp;
    }

    private View storageCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(12));
        card.setBackground(bg);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("存储与保活");
        title.setTextColor(TEXT);
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView badge = new TextView(this);
        badge.setText("本机");
        badge.setTextSize(10);
        badge.setTextColor(ACCENT);
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable bbg = new GradientDrawable();
        bbg.setColor(0xFF1B2A24);
        bbg.setCornerRadius(dp(5));
        badge.setBackground(bbg);
        head.addView(badge);
        card.addView(head);

        storageView = new TextView(this);
        storageView.setText("内部存储 — · 本应用缓存 —\n常用保活 — · 保活服务 —");
        storageView.setTextColor(0xFFB8C6D8);
        storageView.setTextSize(11);
        storageView.setLineSpacing(dp(2), 1f);
        storageView.setPadding(0, dp(5), 0, dp(7));
        card.addView(storageView);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(bgButton("扫描存储", new Runnable() {
            @Override public void run() { scanStorage(); }
        }), bgWeight());
        actions.addView(bgButton("清自身缓存", new Runnable() {
            @Override public void run() { cleanOwnCache(); }
        }), bgWeight());
        keepAliveBtn = bgButton("保活服务：关", new Runnable() {
            @Override public void run() { toggleKeepAlive(); }
        });
        actions.addView(keepAliveBtn, bgWeight());
        actions.addView(bgButton("授权常用", new Runnable() {
            @Override public void run() { openUsageAccess(); }
        }), bgWeight());
        card.addView(actions);
        return card;
    }

    private void scanStorage() {
        loadCommonPackages();
        String stats;
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            long total = stat.getTotalBytes();
            long free = stat.getAvailableBytes();
            long cache = dirSize(getCacheDir());
            long ext = dirSize(getExternalCacheDir());
            stats = "内部存储 可用 " + formatBytes(free) + " / " + formatBytes(total)
                    + " · 本应用缓存 " + formatBytes(cache + ext)
                    + "\n常用保活 " + commonPackages.size() + " 个 · 保活服务 "
                    + (prefs.getBoolean("keep_alive", false) ? "开" : "关")
                    + " · 无 root 只读扫描";
        } catch (Throwable t) {
            stats = "存储读取失败：" + t;
        }
        final String text = stats;
        ui.post(new Runnable() { @Override public void run() {
            if (storageView != null) storageView.setText(text);
        }});
        append("存储：" + text.replace('\n', ' '));
    }

    private void cleanOwnCache() {
        long freed = 0;
        int failed = 0;
        int[] result = new int[1];
        long[] bytes = new long[1];
        result[0] = deleteChildren(getCacheDir(), bytes);
        failed += result[0];
        freed += bytes[0];
        result[0] = deleteChildren(getExternalCacheDir(), bytes);
        failed += result[0];
        freed += bytes[0];
        final String text = "已清理本应用缓存 " + formatBytes(freed) + " · 跳过 " + failed + " 个";
        append(text);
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
        boolean on = prefs.getBoolean("keep_alive", false);
        Intent svc = new Intent(this, XseKeepAliveService.class);
        if (on) {
            stopService(svc);
            prefs.edit().putBoolean("keep_alive", false).apply();
            append("保活服务已停止；自动扫描随 XSE 进程结束。");
        } else {
            if (Build.VERSION.SDK_INT >= 33) {
                ui.post(new Runnable() {
                    @Override public void run() {
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 88);
                    }
                });
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc); else startService(svc);
            prefs.edit().putBoolean("keep_alive", true).apply();
            append("保活服务已启动：前台通知 + START_STICKY；系统内存极紧时仍可能被回收。");
        }
        final boolean nowOn = !on;
        ui.post(new Runnable() {
            @Override public void run() {
                if (keepAliveBtn != null) keepAliveBtn.setText(nowOn ? "保活服务：开" : "保活服务：关");
            }
        });
        scanStorage();
    }

    private void loadCommonPackages() {
        commonPackages.clear();
        if (vendor().lowEnd) return;
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            long end = System.currentTimeMillis();
            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY,
                    end - 7L * 24 * 60 * 60 * 1000, end);
            if (stats == null || stats.isEmpty()) return;
            java.util.Collections.sort(stats, new java.util.Comparator<UsageStats>() {
                @Override public int compare(UsageStats a, UsageStats b) {
                    return Long.compare(b.getTotalTimeInForeground(), a.getTotalTimeInForeground());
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
        ui.post(new Runnable() {
            @Override public void run() {
                try {
                    startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                    append("请在使用情况访问页允许 XSE，然后返回重新扫描；不授权不影响基础存储清理。");
                } catch (Throwable t) {
                    append("无法打开使用情况设置：" + t);
                }
            }
        });
    }

    private Button bgButton(String label, final Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(11);
        b.setTextColor(TEXT);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(4), dp(5), dp(4), dp(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1B2130);
        bg.setCornerRadius(dp(7));
        b.setBackground(bg);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runAsync(action); }
        });
        return b;
    }    private View tempRow() {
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

    // ---------- 后台生态治理 ----------

    private void doBackgroundScan(boolean autoFreeze, boolean tidy) {
        if (bgBusy) {
            append("后台任务正在执行，稍后再试。");
            return;
        }
        bgBusy = true;
        try {
            VendorProfile v = vendor();
            if (autoFreeze && v.lowEnd) {
                append("低内存设备：自动冻结扫描会持续占 CPU，已跳过；需要时可在高级工具手动扫描。");
                return;
            }
            boolean root = detectRoot();
            loadCommonPackages();
            if (!root) {
                updateBackground("标准模式：只读扫描，不冻结其他应用",
                        "可查看后台与占用；root 后才执行 inactive 冻结。", "标准模式", MUTED);
            } else {
                updateBackground("正在扫描第三方后台…", "保护前台、音频、输入法、系统与厂商组件", "ROOT 就绪", ACCENT);
            }
            long memBefore = memAvailableKB();
            int procBefore = processCount();
            Set<String> thirdParty = thirdPartyPackages();
            Set<String> foreground = foregroundPackages();
            foreground.addAll(visiblePackages());
            foreground.addAll(audioPackages());
            List<String[]> procs = backgroundProcesses(thirdParty, foreground);
            int freezeable = 0;
            int frozenNow = 0;
            int thawedNow = 0;

            for (String[] p : procs) {
                String pkg = p[1];
                if (!isProtectedBackgroundPackage(pkg) && !bgFrozen.contains(pkg)) freezeable++;
            }

            if (root && autoFreeze) {
                for (String[] p : procs) {
                    String pkg = p[1];
                    if (bgFrozen.contains(pkg)) {
                        if (foreground.contains(pkg)) {
                            thawPackage(pkg);
                            bgFrozen.remove(pkg);
                            thawedNow++;
                        }
                        continue;
                    }
                    if (isProtectedBackgroundPackage(pkg)) continue;
                    if (freezePackage(pkg)) {
                        bgFrozen.add(pkg);
                        frozenNow++;
                    }
                }
                saveFrozen();
            }

            if (tidy) {
                if (root) {
                    String[] kill = runRoot("am kill-all 2>&1");
                    append("后台回收：" + (kill[1].isEmpty() ? "已下发 am kill-all" : kill[1]));
                    if (v.skipPageCacheDrop()) {
                        append("页缓存：厂商调度/低内存设备跳过 drop_caches，避免缓存重载卡顿。");
                    } else {
                        String[] drop = runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                        append("页缓存释放：" + ("0".equals(drop[0]) ? "完成" : drop[1]));
                    }
                } else {
                    append("标准模式不执行 am kill-all；可用“释放内存”做本进程安全回收。");
                }
            }

            long memAfter = memAvailableKB();
            int procAfter = processCount();
            String line1 = "第三方后台 " + procs.size() + " · 可冻结 " + freezeable
                    + " · 已冻结 " + bgFrozen.size() + " · 常用保活 " + commonPackages.size();
            String line2;
            if (autoFreeze && root) {
                line2 = "自动托管：新冻结 " + frozenNow + " · 前台回温 " + thawedNow
                        + " · 可用内存 " + mbText(memBefore) + " → " + mbText(memAfter);
            } else if (tidy) {
                line2 = "整理完成：进程 " + procBefore + " → " + procAfter
                        + " · 可用内存 " + mbText(memBefore) + " → " + mbText(memAfter);
            } else {
                line2 = "内存压力 " + memPressure() + "% · 可用 " + mbText(memAfter)
                        + (root ? " · 冻结为系统 inactive，不挂起进程"
                                : " · 标准模式只读；授权常用后可识别保活名单");
            }
            updateBackground(line1, line2, root ? "ROOT 就绪" : "标准模式", root ? ACCENT : MUTED);
            append("后台生态：" + line1 + "；" + line2);

            int shown = 0;
            for (String[] p : procs) {
                if (shown >= 8) break;
                if (isProtectedBackgroundPackage(p[1])) continue;
                append("  · " + p[1] + "  PID " + p[0] + "  RSS " + (Integer.parseInt(p[2]) / 1024) + "MB");
                shown++;
            }
            if (shown == 0) append("  · 当前没有可治理的第三方深度后台。");
        } catch (Throwable t) {
            append("后台治理失败：" + t);
        } finally {
            bgBusy = false;
        }
    }

    private List<String[]> backgroundProcesses(Set<String> thirdParty, Set<String> foreground) {
        List<String[]> list = new ArrayList<String[]>();
        String[] ps = hasRoot ? runRoot("ps -A -o PID,NAME,RSS 2>/dev/null")
                : sh("ps -A -o PID,NAME,RSS 2>/dev/null");
        String out = ps[1];
        if (out.contains("PID") == false) {
            out = hasRoot ? runRoot("ps -A 2>/dev/null")[1] : sh("ps -A 2>/dev/null")[1];
        }
        String[] lines = out.split("\n");
        for (String line : lines) {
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
                } else {
                    continue;
                }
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

        // 分屏/画中画场景下，dumpsys activity 的 visible=true 行也可能带包名。
        String acts = runRoot("dumpsys activity activities 2>/dev/null")[1];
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
                || pkg.startsWith("com.qualcomm.") || pkg.startsWith("org.codeaurora.")
                || pkg.startsWith("com.mediatek.") || pkg.startsWith("com.oplus.")
                || pkg.startsWith("com.coloros.") || pkg.startsWith("com.miui.")
                || pkg.startsWith("com.xiaomi.") || pkg.startsWith("com.huawei.")
                || pkg.startsWith("com.hihonor.") || pkg.startsWith("com.vivo.")
                || pkg.startsWith("com.iqoo.") || pkg.startsWith("com.samsung.")
                || pkg.startsWith("com.sec.") || pkg.startsWith("com.oneplus.")
                || pkg.startsWith("com.realme.") || pkg.startsWith("com.nubia.")
                || pkg.startsWith("com.asus.") || pkg.startsWith("com.lenovo.")
                || pkg.startsWith("com.motorola.") || pkg.startsWith("com.meizu.")
                || pkg.startsWith("vendor.") || pkg.startsWith("android")) return true;

        String[] protectedApps = {
                "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.wework",
                "com.alibaba.android.rimet", "com.ss.android.lark", "com.dingtalk",
                "com.eg.android.AlipayGphone", "com.unionpay", "com.tencent.mtt",
                "com.UCMobile", "com.tencent.qqmusic", "com.netease.cloudmusic",
                "com.kugou", "com.kuwo", "com.ximalaya", "com.spotify.music",
                "tv.danmaku.bili", "com.bilibili", "com.tencent.qqlive", "com.qiyi.video",
                "com.youku.phone", "com.hunantv.imgo", "com.netflix.mediaclient",
                "org.videolan.vlc", "com.mxtech.videoplayer", "com.google.android.youtube",
                "com.microsoft.emmx", "org.mozilla.firefox", "com.brave.browser",
                "com.opera.browser", "com.sohu.inputmethod.sogou", "com.iflytek.inputmethod",
                "com.baidu.input", "com.teslacoilsw.launcher", "com.microsoft.launcher",
                "org.telegram.messenger", "org.thoughtcrime.securesms", "com.whatsapp",
                "com.facebook.orca", "com.discord", "com.slack", "com.notion.id",
                "com.dropbox.android", "com.microsoft.skydrive", "com.google.android.apps.docs",
                "com.evernote", "com.tencent.wemeet", "com.zoom.videomeetings"
        };
        if (pkg.startsWith("com.google.android.gms") || pkg.startsWith("com.google.android.gsf")) return true;
        for (String p : protectedApps) {
            if (pkg.equals(p) || pkg.startsWith(p + ":")) return true;
        }
        String lower = pkg.toLowerCase(Locale.US);
        return lower.contains("launcher") || lower.contains("keyboard")
                || lower.contains("inputmethod") || lower.contains("ime.")
                || lower.contains("alarm") || lower.contains("clock")
                || lower.contains("calendar") || lower.contains("dialer")
                || lower.contains("contacts") || lower.contains("camera")
                || lower.contains("gallery") || lower.contains("files")
                || lower.contains("security") || lower.contains("antivirus")
                || lower.contains("vpn") || lower.contains("authenticator")
                || lower.contains("wallet") || lower.contains("pay")
                || lower.contains("music") || lower.contains("player")
                || lower.contains("podcast") || lower.contains("radio");
    }

    private boolean freezePackage(String pkg) {
        String[] r = runRoot("am set-inactive " + pkg + " true 2>&1");
        String out = r[1].toLowerCase(Locale.US);
        if ("0".equals(r[0]) && !out.contains("unknown") && !out.contains("exception")
                && !out.contains("error")) {
            runRoot("am set-standby-bucket " + pkg + " restricted 2>&1");
            return true;
        }
        append("冻结失败：" + pkg + " · " + r[1]);
        return false;
    }

    private void thawPackage(String pkg) {
        runRoot("am set-inactive " + pkg + " false 2>&1");
        runRoot("am set-standby-bucket " + pkg + " active 2>&1");
    }

    private void thawAllBackground(boolean log) {
        if (!detectRoot()) {
            append("无 root，无法解冻。");
            return;
        }
        int count = bgFrozen.size();
        for (String pkg : new HashSet<String>(bgFrozen)) thawPackage(pkg);
        bgFrozen.clear();
        saveFrozen();
        updateBackground("第三方后台 — · 可冻结 — · 已冻结 0",
                "已解除全部 inactive 冻结 · 相关应用可正常启动",
                "ROOT 就绪", ACCENT);
        if (log) append("已解冻 " + count + " 个应用；未恢复任何被系统清理的进程状态。");
    }

    private void saveFrozen() {
        if (prefs != null) {
            prefs.edit().putStringSet("bg_frozen", new HashSet<String>(bgFrozen)).apply();
        }
    }

    private void toggleBackgroundAuto() {
        bgAuto = !bgAuto;
        prefs.edit().putBoolean("bg_auto", bgAuto).apply();
        if (bgAutoBtn != null) bgAutoBtn.setText(bgAuto ? "自动：开" : "自动：关");
        append("自动冻结 → " + (bgAuto ? "开（每 2 分钟扫描；仅 XSE 进程存活期间）" : "关。已冻结状态保留，可手动解冻。"));
        if (bgAuto) {
            ui.removeCallbacks(bgAutoTick);
            if (vendor().lowEnd) {
                append("低内存设备不适合每 2 分钟自动扫描，已只保留手动整理。");
            } else {
                ui.postDelayed(bgAutoTick, 120000);
                runAsync(new Runnable() {
                    @Override public void run() { doBackgroundScan(true, false); }
                });
            }
        } else {
            ui.removeCallbacks(bgAutoTick);
            updateBackground("自动冻结已关闭 · 已冻结 " + bgFrozen.size(),
                    "已冻结状态保留；点“解冻”恢复全部 inactive 状态",
                    bgBadge == null ? "ROOT 就绪" : bgBadge.getText().toString(), ACCENT);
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

    private void updateBackground(final String line1, final String line2,
                                  final String badge, final int badgeColor) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (backgroundView != null) backgroundView.setText(line1 + "\n" + line2);
                if (bgBadge != null) {
                    bgBadge.setText(badge);
                    bgBadge.setTextColor(badgeColor);
                }
            }
        });
    }

    private int memPressure() {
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

    // ---------- 动作 ----------

    private final Runnable simpleBoostAction = new Runnable() {
        @Override
        public void run() {
            long cacheBefore = dirSize(getCacheDir()) + dirSize(getExternalCacheDir());
            long memBefore = memAvailableKB();
            VendorProfile v = vendor();
            cleanOwnCache();
            boolean root = detectRoot();
            if (root) {
                runRoot("am kill-all 2>&1");
                if (!v.skipPageCacheDrop()) {
                    runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                }
            }
            long memAfter = memAvailableKB();
            String adapted = v.lowEnd
                    ? " 低内存设备只做轻量整理，没有跑深清理。"
                    : (v.skipPageCacheDrop()
                    ? " 已按 " + v.shortName() + " 保留厂商调度，没有清空系统页缓存。"
                    : "");
            final String msg;
            if (root) {
                msg = "已经加速：清掉缓存 " + formatBytes(cacheBefore)
                        + "，可用内存 " + mbText(memBefore) + " → " + mbText(memAfter)
                        + "。不会删你的照片和聊天。" + adapted;
            } else {
                msg = "缓存清了 " + formatBytes(cacheBefore)
                        + "。这台手机没有开放高级权限，其他 App 由系统管理，不会硬关；"
                        + "日常用“清理空间”和“常用保护”就够。" + adapted;
            }
            setSimpleResult(msg);
            ui.post(new Runnable() {
                @Override public void run() { statusView.setText(simpleHeadline()); }
            });
        }
    };

    private final Runnable simpleCleanAction = new Runnable() {
        @Override
        public void run() {
            long cacheBefore = dirSize(getCacheDir()) + dirSize(getExternalCacheDir());
            cleanOwnCache();
            setSimpleResult("已清理 " + formatBytes(cacheBefore)
                    + " 本应用缓存。照片、聊天记录和你的文件都没有动。");
            ui.post(new Runnable() {
                @Override public void run() { statusView.setText(simpleHeadline()); }
            });
        }
    };

    private final Runnable simpleKeepAction = new Runnable() {
        @Override
        public void run() {
            VendorProfile v = vendor();
            if (!v.allowKeepAliveService()) {
                setSimpleResult("这台设备内存很小，常驻保活反而会更占内存，XSE 没有启动保活服务。"
                        + "日常用“一键加速”和“清理空间”就够。");
                return;
            }
            loadCommonPackages();
            boolean granted = false;
            try {
                android.app.AppOpsManager ops = (android.app.AppOpsManager)
                        getSystemService(Context.APP_OPS_SERVICE);
                int mode = ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(), getPackageName());
                granted = mode == android.app.AppOpsManager.MODE_ALLOWED;
            } catch (Throwable t) {
                granted = false;
            }

            ui.post(new Runnable() {
                @Override public void run() {
                    if (!prefs.getBoolean("keep_alive", false)) {
                        Intent svc = new Intent(MainActivity.this, XseKeepAliveService.class);
                        try {
                            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc); else startService(svc);
                            prefs.edit().putBoolean("keep_alive", true).apply();
                            if (keepAliveBtn != null) keepAliveBtn.setText("保活服务：开");
                        } catch (Throwable ignored) { }
                    }
                    if (Build.VERSION.SDK_INT >= 33) {
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 88);
                    }
                }
            });

            if (!granted) {
                openUsageAccess();
                setSimpleResult("先允许“使用情况访问”：在打开的设置页里找到 XG 手机助手并允许，再回来点一次“开启保护”。");
            } else {
                setSimpleResult("已开启常用保护，正在优先保留你常用的 "
                        + commonPackages.size() + " 个应用。系统内存极紧时仍可能回收。");
            }
        }
    };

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
            VendorProfile v = vendor();
            append("形态 " + formFactor().label + " · " + formFactor().detail);
            append("厂商族 " + family + " · " + v.detail);
            append("调度迹象 " + (evidence.length() == 0 ? "未探测到当前高性能模式" : evidence));
            append("适配 " + v.policyText());
            append("温度 " + thermalSummary());
            append("XSE 策略 " + (v.preserveScheduler()
                    ? "保留厂商调度，只做后台/缓存层" : "可用保守调度"));

            boolean root = detectRoot();
            append("root " + (root ? "已检测到（su 可用）" : "未检测到，进入只读模式"));
            if (!root) append("提示：可在 PC 端用无线 ADB 下发同样的优化（见说明）。");

            final String headline = simpleHeadline();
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
                VendorProfile v = vendor();
                append("形态 " + formFactor().label + " · " + formFactor().detail);
                append("厂商族 " + family + " · " + v.detail);
                append("当前调度迹象 " + (evidence.length() == 0 ? "未探测到" : evidence));
                append("适配 " + v.policyText());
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

                if (v.preserveScheduler() || evidence.length() > 0 || hot) {
                    append("策略：保留厂商/系统调度，不写 governor；"
                            + (v.gameKernel ? "风驰/游戏内核正在工作，只做框架层回收。" : "避免与厂商性能模式叠加。"));
                } else if (!v.allowGovernorWrite()) {
                    append("策略：低内存/移植 ROM 上调频写入不可靠，跳过 governor。");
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
                } else if (v.skipFstrim()) {
                    append("fstrim：厂商已有存储优化 / 低内存设备跳过，避免长时间占用 eMMC。");
                } else {
                    String[] trim = runRoot("sm fstrim 2>&1 || fstrim /data 2>&1");
                    append("fstrim：" + (trim[1].isEmpty() ? "已执行" : trim[1]));
                }

                String[] kill = runRoot("am kill-all 2>&1");
                append("后台回收：" + (kill[1].isEmpty() ? "已下发 am kill-all" : kill[1]));

                if (hot) {
                    append("页缓存释放：温度偏高，跳过。");
                } else if (v.skipPageCacheDrop()) {
                    append("页缓存释放：厂商调度/低内存设备跳过 drop_caches，避免缓存被清空后重新加载造成卡顿。");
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
                append("完成。厂商调度保持原样；XSE 写入均为运行时状态，重启即恢复；温度升高时会自动撤掉 XSE 调频。");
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
                VendorProfile v = vendor();
                String[] kill = runRoot("am kill-all 2>&1");
                append("后台回收：" + (kill[1].isEmpty() ? "完成" : kill[1]));
                if (v.skipPageCacheDrop()) {
                    append("页缓存：厂商调度/低内存设备跳过 drop_caches，避免缓存重载卡顿。");
                } else {
                    String[] drop = runRoot("sync; echo 3 > /proc/sys/vm/drop_caches");
                    append("页缓存释放：" + ("0".equals(drop[0]) ? "完成" : drop[1]));
                }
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
            append("== 厂商调度兼容检测（只读）==");
            VendorProfile v = vendor();
            String family = v.family;
            String evidence = vendorEvidence();
            append("品牌族：" + family);
            append("适配画像：" + v.detail + (v.lowEnd ? " · 低内存设备" : ""));
            append("系统：" + Build.VERSION.RELEASE + " / API " + Build.VERSION.SDK_INT);
            append("SoC：" + Build.HARDWARE + " · " + Build.BOARD);
            append("当前 governor：" + (currentGovernors().length() == 0 ? "不可读" : currentGovernors()));
            append("高性能迹象：" + (evidence.length() == 0 ? "未探测到（不代表厂商模式一定关闭）" : evidence));
            append("温度：" + thermalSummary());
            append("");
            append("结论：");
            append("· " + v.policyText() + "。");
            if (v.colorOs) {
                append("· ColorOS 15+ 的潮汐/极光在缓存与调度层工作；XSE 不写 governor、不丢页缓存，只做框架层后台整理。");
            }
            if (v.fanxingCompiler) {
                append("· ColorOS 16 繁星编译器：保留 Java/底层融合编译链，不跑 dexopt、不清编译缓存、不读改编译产物。");
            }
            if (v.gameKernel) {
                append("· 已识别一加/ColorOS 游戏内核族：风驰调度继续负责 CPU/GPU，XSE 不覆盖它的频率和渲染策略。");
            }
            if (v.crossPort) {
                append("· 识别为跨品牌 ColorOS 移植：调频节点可能不标准，XSE 先探测再决定，不盲写 /sys。");
            }
            if (v.customRom || v.gsi) {
                append("· 自定义 ROM/GSI：保留系统自带调度，不写 governor、不清页缓存；刷机后 HAL/节点不标准时不盲写 /sys。");
            }
            if (v.unlockedBootloader) {
                append("· 已解锁 Bootloader：按自定义系统对待，保留系统调度，不做未验证的底层写入。");
            }
            if (v.lowEnd) {
                append("· 低内存原因：" + (v.lowEndReason.length() == 0 ? "设备能力较低" : v.lowEndReason)
                        + "；跳过深扫描、fstrim、drop_caches，避免弱 CPU 被拖慢。");
            }
            FormFactorProfile ff = formFactor();
            if (ff.unusual) {
                append("· " + ff.label + "：折叠/卷轴/滑盖/双屏切换时按新 Configuration 重建布局，不写死横竖方向；大屏自动加留白。");
            } else if (ff.large) {
                append("· 大屏 / 平板：卡片不再横跨整块屏幕，自动增加左右留白。");
            }
            if (evidence.length() > 0) {
                append("· 当前探测到厂商高性能调度，XSE 保持原策略，只做内存补充。");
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
            append("标准版 v2.5.0 · minSdk 24（Android 7.0+）· targetSdk 33");
            append("轻量版 XG SE Lite：v2.5.0-lite · minSdk 19（Android 4.4+）· 手表 / TV / 盒子 / 车机");
            append("后台治理：root 下用 am set-inactive / standby-bucket 冻结，前台/音频/系统应用永不处理；无 root 只读。");
            append("冻结语义：系统 inactive，不是 SIGSTOP；用户再次启动应用时由系统恢复，不造成进程挂起。");
            append("内存口径：/proc/meminfo 的 MemAvailable（不可读时用 MemFree+Buffers+Cached）");
            append("进程口径：ps -A 行数（含表头）");
            append("调度策略：厂商高性能迹象存在时保持原调度；AOSP 只走 schedutil 保守档。");
            append("厂商适配：ColorOS 潮汐/极光、ColorOS 16 繁星编译器、一加风驰游戏内核、HyperOS/OriginOS/MagicOS 等保留厂商调度；跨品牌 ColorOS 先探测节点；低内存设备跳过深清理。");
            append("异形屏：折叠/卷轴/滑盖/双屏按 Configuration 重建布局，大屏加留白，不写死横竖方向。");
            append("刷机兼容：自定义 ROM/GSI/已解锁 BL 保留系统调度，不写 governor、不清页缓存、不盲写 /sys。");
            append("刷机救援：屏幕/铰链/副屏/输入法画像 + 系统设置入口 + 可选应急键盘；缺失 HAL 不假装能补。");
            append("刷机救援：救援台汇总屏幕/铰链/副屏/输入法状态，提供系统设置入口、副屏面板和可选应急键盘；缺失 HAL 不能由普通应用补齐。");
            append("温控：用户可调上限 " + TEMP_MIN + "–" + TEMP_MAX + "°C，系统热保护优先。");
            append("优化项：纯 AOSP 非低端设备才尝试保守 governor；厂商/低端设备只做 am kill-all 与自身缓存，不跑 fstrim/drop_caches。");
            append("没有 root 时本应用不会尝试提权或注入；只申请通知、前台服务和“使用情况访问”三项可见权限，均可在系统设置里关闭。");
        }
    };
}

