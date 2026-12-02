package com.xg.xse.rescue;

import android.app.Activity;
import android.app.Presentation;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 刷机 / 异形屏救援台。
 *
 * 只做普通应用权限内能做的事：读取屏幕与输入法状态、打开系统设置、复制诊断、
 * 在系统暴露的第二块显示上放一个救援面板。不会假装能补齐厂商缺失的 HAL。
 */
public class RescueActivity extends Activity {

    private static final int BG = 0xFF0F1115;
    private static final int CARD = 0xFF171B24;
    private static final int TEXT = 0xFFE6E9EF;
    private static final int MUTED = 0xFF8A93A3;
    private static final int ACCENT = 0xFF3DDC97;
    private static final int BLUE = 0xFF3A6EA8;
    private static final int PURPLE = 0xFF7A5AA8;

    private TextView reportView;
    private Presentation secondaryPanel;
    private String fullReport = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String incoming = getIntent().getStringExtra("report");
        fullReport = (incoming == null ? "" : incoming) + "\n\n" + liveReport();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(18), dp(18), dp(18), dp(16));

        TextView title = new TextView(this);
        title.setText("XSE 刷机救援台");
        title.setTextColor(TEXT);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("异形屏 / 自定义 ROM / GSI 刷机后的屏幕、副屏和输入法急救。普通应用能做的都在这。");
        sub.setTextColor(MUTED);
        sub.setTextSize(12);
        sub.setLineSpacing(dp(2), 1f);
        sub.setPadding(0, dp(6), 0, dp(14));
        root.addView(sub);

        reportView = new TextView(this);
        reportView.setText(fullReport);
        reportView.setTextColor(TEXT);
        reportView.setTextSize(11);
        reportView.setTypeface(Typeface.MONOSPACE);
        reportView.setTextIsSelectable(true);
        reportView.setLineSpacing(dp(2), 1f);
        reportView.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable card = new GradientDrawable();
        card.setColor(CARD);
        card.setCornerRadius(dp(12));
        reportView.setBackground(card);
        root.addView(reportView, fullWidth());

        root.addView(action("复制诊断报告", ACCENT, new View.OnClickListener() {
            @Override public void onClick(View v) { copyReport(); }
        }));
        root.addView(action("刷新本页屏幕参数", BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { recreate(); }
        }));
        root.addView(action("显示 / 旋转 / 字体大小设置", 0xFF9A6A2B, new View.OnClickListener() {
            @Override public void onClick(View v) { openSettings(Settings.ACTION_DISPLAY_SETTINGS); }
        }));
        root.addView(action("输入法设置（启用救援键盘）", PURPLE, new View.OnClickListener() {
            @Override public void onClick(View v) { openSettings(Settings.ACTION_INPUT_METHOD_SETTINGS); }
        }));
        root.addView(action("切换当前输入法", 0xFF4E6A8A, new View.OnClickListener() {
            @Override public void onClick(View v) { showImePicker(); }
        }));

        EditText imeField = new EditText(this);
        imeField.setHint("在这里试打字：先启用 XSE 救援键盘，再切换过来");
        imeField.setHintTextColor(MUTED);
        imeField.setTextColor(TEXT);
        imeField.setTextSize(13);
        imeField.setSingleLine(true);
        imeField.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable fieldBg = new GradientDrawable();
        fieldBg.setColor(CARD);
        fieldBg.setCornerRadius(dp(10));
        imeField.setBackground(fieldBg);
        LinearLayout.LayoutParams fieldLp = fullWidth();
        fieldLp.topMargin = dp(10);
        root.addView(imeField, fieldLp);

        root.addView(action("弹出键盘测试", 0xFF4E6A8A, new View.OnClickListener() {
            @Override public void onClick(View v) {
                imeField.requestFocus();
                try {
                    InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(imeField, InputMethodManager.SHOW_IMPLICIT);
                } catch (Throwable t) {
                    toast("输入法没有响应");
                }
            }
        }));

        if (findSecondary() != null) {
            root.addView(action("在副屏显示 XSE 救援面板", 0xFF5A6E9A, new View.OnClickListener() {
                @Override public void onClick(View v) { toggleSecondaryPanel(); }
            }));
        }

        TextView note = new TextView(this);
        note.setText("边界说明：如果刷机包缺少铰链、卷轴、副屏或原厂输入法的底层 HAL / 服务，普通应用无法凭 API 补出来。XSE 能做的是识别现状、把系统设置入口集中起来、提供应急键盘和副屏面板，不能假装修复驱动。\n\n隐私：启用 XSE 救援键盘后，输入内容会经过该输入法；它不写日志、不联网、不上传，只用 InputConnection 把字符交给当前应用。");
        note.setTextColor(MUTED);
        note.setTextSize(11);
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(dp(4), dp(14), dp(4), dp(18));
        root.addView(note);

        Button back = action("返回 XSE", 0xFF1B2130, new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        root.addView(back);

        ScrollView page = new ScrollView(this);
        page.setFillViewport(true);
        page.addView(root);
        setContentView(page);
    }

    private Button action(String text, int color, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(TEXT);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = fullWidth();
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void copyReport() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("XSE rescue report", fullReport));
            toast("诊断报告已复制");
        } catch (Throwable t) {
            toast("复制失败：" + t.getClass().getSimpleName());
        }
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action));
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignored) {
                toast("系统没有开放这个设置页");
            }
        }
    }

    private void showImePicker() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        } catch (Throwable t) {
            openSettings(Settings.ACTION_INPUT_METHOD_SETTINGS);
        }
    }

    private Display findSecondary() {
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            if (dm == null) return null;
            for (Display d : dm.getDisplays()) {
                if (d == null || d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
                if (Build.VERSION.SDK_INT >= 20 && !d.isValid()) continue;
                return d;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void toggleSecondaryPanel() {
        if (secondaryPanel != null && secondaryPanel.isShowing()) {
            secondaryPanel.dismiss();
            secondaryPanel = null;
            toast("副屏面板已关闭");
            return;
        }
        Display second = findSecondary();
        if (second == null) {
            toast("系统没有暴露第二块可用显示");
            return;
        }
        try {
            LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setBackgroundColor(BG);
            panel.setPadding(dp(18), dp(18), dp(18), dp(18));

            TextView title = new TextView(this);
            title.setText("XSE 副屏救援面板");
            title.setTextColor(TEXT);
            title.setTextSize(24);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            panel.addView(title);

            TextView info = new TextView(this);
            info.setText("副屏 display " + second.getDisplayId() + " 已被系统识别。\n"
                    + "这块面板用于确认副屏是否真的可被应用使用；第三方 App 是否适配副屏，仍取决于刷机包和 App 自己。");
            info.setTextColor(MUTED);
            info.setTextSize(14);
            info.setLineSpacing(dp(3), 1f);
            info.setPadding(0, dp(10), 0, dp(18));
            panel.addView(info);

            EditText test = new EditText(this);
            test.setHint("点这里测试副屏输入（会弹出当前输入法）");
            test.setHintTextColor(MUTED);
            test.setTextColor(TEXT);
            test.setTextSize(14);
            test.setSingleLine(true);
            test.setPadding(dp(12), dp(10), dp(12), dp(10));
            GradientDrawable testBg = new GradientDrawable();
            testBg.setColor(CARD);
            testBg.setCornerRadius(dp(10));
            test.setBackground(testBg);
            panel.addView(test, fullWidth());

            Button imeTest = action("副屏输入测试 · 弹出键盘", BLUE, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    test.requestFocus();
                    try {
                        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.showSoftInput(test, InputMethodManager.SHOW_IMPLICIT);
                    } catch (Throwable t) {
                        toast("副屏输入法没有响应");
                    }
                }
            });
            panel.addView(imeTest);

            Button close = action("关闭副屏面板", ACCENT, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (secondaryPanel != null) secondaryPanel.dismiss();
                    secondaryPanel = null;
                }
            });
            panel.addView(close);

            secondaryPanel = new Presentation(this, second);
            secondaryPanel.setContentView(panel);
            secondaryPanel.show();
            toast("已在副屏显示救援面板");
        } catch (Throwable t) {
            toast("副屏面板失败：" + t.getClass().getSimpleName());
        }
    }

    private String liveReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("— 实时屏幕 / 输入状态 —\n");
        sb.append("设备: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n");
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" / API ").append(Build.VERSION.SDK_INT).append("\n");
        try {
            android.content.res.Configuration cfg = getResources().getConfiguration();
            sb.append("配置: ").append(cfg.screenWidthDp).append("×").append(cfg.screenHeightDp)
                    .append("dp · smallest ").append(cfg.smallestScreenWidthDp).append("dp")
                    .append(" · orientation ").append(cfg.orientation).append("\n");
        } catch (Throwable ignored) { }
        try {
            DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            Display[] displays = dm == null ? new Display[0] : dm.getDisplays();
            sb.append("显示数量: ").append(displays.length).append("\n");
            for (Display d : displays) {
                if (d == null) continue;
                sb.append("  - display ").append(d.getDisplayId()).append(": ").append(d.getName());
                if (Build.VERSION.SDK_INT >= 17) sb.append(" · state ").append(d.getState());
                sb.append("\n");
            }
        } catch (Throwable t) {
            sb.append("显示读取失败: ").append(t.getClass().getSimpleName()).append("\n");
        }
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                SensorManager sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
                Sensor hinge = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE);
                sb.append("铰链角度传感器: ").append(hinge == null ? "未暴露" : "已暴露").append("\n");
            } else {
                sb.append("铰链角度传感器: 系统版本低于 API 30，无法查询\n");
            }
        } catch (Throwable ignored) { }
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
                if (insets != null && insets.getDisplayCutout() != null) {
                    sb.append("刘海安全区: top=").append(insets.getDisplayCutout().getSafeInsetTop())
                            .append(" bottom=").append(insets.getDisplayCutout().getSafeInsetBottom())
                            .append(" left=").append(insets.getDisplayCutout().getSafeInsetLeft())
                            .append(" right=").append(insets.getDisplayCutout().getSafeInsetRight()).append("\n");
                } else {
                    sb.append("刘海安全区: 无 cutout 信息\n");
                }
            } else {
                sb.append("刘海安全区: 系统版本低于 API 28\n");
            }
        } catch (Throwable ignored) { }
        try {
            String ime = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            sb.append("当前输入法: ").append(ime == null || ime.length() == 0 ? "未读取" : ime).append("\n");
        } catch (Throwable ignored) { }
        sb.append("XSE 救援键盘: 需在系统输入法设置中手动启用；仅英文/数字、无词库、无网络、不记录。\n");
        return sb.toString();
    }

    private LinearLayout.LayoutParams fullWidth() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        if (secondaryPanel != null) {
            try { secondaryPanel.dismiss(); } catch (Throwable ignored) { }
            secondaryPanel = null;
        }
        super.onDestroy();
    }
}
