package com.xg.xse;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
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

/**
 * XG SYSTEM ENGINE · Android 端（A0 纯 APK / A2 root 自动深度优化）
 *
 * 设计约束：
 *  - 不申请 root 之外的特殊权限，不改系统分区，不注入任何进程；
 *  - 没有 root 时只做只读探测，并提示 PC 侧无线 ADB 路径（A1）；
 *  - 所有写操作都要求 root，且逐条打印命令与结果，便于审计。
 */
public class MainActivity extends Activity {

    private TextView logView;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean rootChecked = false;
    private boolean hasRoot = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F1115"));
        root.setPadding(dp(16), dp(18), dp(16), dp(12));

        TextView title = new TextView(this);
        title.setText("XG SYSTEM ENGINE");
        title.setTextColor(Color.parseColor("#E6E9EF"));
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Android 端 · root 自动识别 · 无 root 走只读");
        sub.setTextColor(Color.parseColor("#7C8595"));
        sub.setTextSize(12);
        sub.setPadding(0, dp(4), 0, dp(12));
        root.addView(sub);

        root.addView(buttonRow(new String[]{"检测状态", "一键优化"},
                new Runnable[]{statusAction, optimizeAction}));
        root.addView(buttonRow(new String[]{"预热常用应用", "无线 ADB 说明"},
                new Runnable[]{preloadAction, adbHelpAction}));

        logView = new TextView(this);
        logView.setTextColor(Color.parseColor("#9FB3C8"));
        logView.setTextSize(12);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setPadding(dp(2), dp(12), dp(2), dp(12));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(logView);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(scroll, lp);

        setContentView(root);
        append("就绪。点“检测状态”开始。");
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private View buttonRow(String[] labels, Runnable[] actions) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, 0, 0, dp(8));

        for (int i = 0; i < labels.length; i++) {
            Button b = new Button(this);
            b.setText(labels[i]);
            b.setAllCaps(false);
            b.setTextSize(13);
            b.setTextColor(Color.parseColor("#E6E9EF"));
            b.setBackgroundColor(Color.parseColor("#1B2130"));
            final Runnable action = actions[i];
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    new Thread(action).start();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(0, 0, dp(8), 0);
            row.addView(b, lp);
        }
        return row;
    }

    private void append(final String line) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                logView.append(line + "\n");
            }
        });
    }

    private void clearLog() {
        ui.post(new Runnable() {
            @Override
            public void run() {
                logView.setText("");
            }
        });
    }

    // ---------- 执行辅助 ----------

    private String[] sh(String cmd) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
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
        }
    }

    private String[] runRoot(String cmd) {
        String quoted = cmd.replace("'", "'\\''");
        return sh("su -c '" + quoted + "'");
    }

    private boolean detectRoot() {
        if (rootChecked) return hasRoot;
        rootChecked = true;

        String[] which = sh("which su");
        boolean suExists = "0".equals(which[0]) && which[1].length() > 0;
        if (!suExists) {
            String[] id = runRoot("id");
            suExists = "0".equals(id[0]) && id[1].contains("uid=0");
        }
        hasRoot = suExists;
        return hasRoot;
    }

    // ---------- 动作 ----------

    private final Runnable statusAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            append("== 设备状态 ==");
            append("Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")");
            append("机型 " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
            append("SoC " + android.os.Build.HARDWARE + " · " + android.os.Build.BOARD);

            String[] cores = sh("ls -d /sys/devices/system/cpu/cpu[0-9]* 2>/dev/null | wc -l");
            append("逻辑核心 " + cores[1].trim());

            String[] gov = sh("cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor 2>/dev/null");
            append("调频策略 " + (gov[1].trim().isEmpty() ? "不可读（厂商锁定）" : gov[1].trim()));

            String[] mem = sh("grep MemTotal /proc/meminfo");
            append(mem[1].trim());

            append("root " + (detectRoot() ? "已检测到（su 可用）" : "未检测到，进入只读模式"));
            append("提示：即便没有 root，也可以从 PC 用无线 ADB 下发同样的优化（见说明）。");
        }
    };

    private final Runnable optimizeAction = new Runnable() {
        @Override
        public void run() {
            clearLog();
            if (!detectRoot()) {
                append("未检测到 root，未执行任何写操作。");
                append("可选：开启开发者选项 → 无线调试 → 配对后由 XSE PC 端通过 ADB 执行。");
                return;
            }

            append("== 一键优化（root）==");

            String[] cpus = sh("ls -d /sys/devices/system/cpu/cpu[0-9]*")[1].split("\n");
            int changed = 0;
            for (String cpu : cpus) {
                String path = cpu.trim() + "/cpufreq/scaling_governor";
                String[] r = runRoot("echo performance > " + path);
                if ("0".equals(r[0])) changed++;
            }
            append("调频策略 → performance：写入 " + changed + " 个核心（部分厂商会拒绝，属正常）");

            String[] trim = runRoot("sm fstrim 2>&1 || fstrim /data 2>&1");
            append("fstrim：" + (trim[1].isEmpty() ? "已执行" : trim[1]));

            String[] kill = runRoot("am kill-all 2>&1");
            append("清理可回收后台：" + (kill[1].isEmpty() ? "已下发 am kill-all" : kill[1]));

            append("完成。所有写入均为运行时状态，重启即恢复，无需回滚。");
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
            append("== 无线 ADB（A1 档）==");
            append("1. 手机：设置 → 关于手机 → 连点版本号 7 次，开启开发者选项");
            append("2. 开发者选项 → 无线调试 → 打开，选择“使用配对码配对设备”");
            append("3. PC 端执行：adb pair 手机IP:配对端口，输入配对码");
            append("4. 再执行：adb connect 手机IP:调试端口");
            append("5. XSE PC 端即可通过 adb shell 下发 governor / fstrim / am kill-all");
            append("");
            append("注意：无线 ADB 每次重启后端口会变，需重新配对；不 root 也能用，权限等同 shell 用户。");
        }
    };
}
