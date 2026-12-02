package com.xg.xse.rescue;

import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * XSE 救援键盘：刷机后原厂输入法丢失 / 异形屏键盘错位时的应急英文数字键盘。
 *
 * 设计边界：
 * - 仅本地输入，不联网、不记录、不上传、不带词库和联想；
 * - 需要用户在系统输入法设置中手动启用，默认不启用；
 * - 宽屏（折叠展开 / 平板）自动切成左右分栏，窄屏保持普通 QWERTY。
 */
public class RescueKeyboardService extends InputMethodService {

    private static final int ACT_TEXT = 0;
    private static final int ACT_SHIFT = 1;
    private static final int ACT_DEL = 2;
    private static final int ACT_SYMBOL = 3;
    private static final int ACT_SPACE = 4;
    private static final int ACT_ENTER = 5;
    private static final int ACT_HIDE = 6;

    private static final int COL_BG = 0xFF0F1115;
    private static final int COL_KEY = 0xFF232A38;
    private static final int COL_FN = 0xFF1B2130;
    private static final int COL_TEXT = 0xFFE6E9EF;
    private static final int COL_MUTED = 0xFF8A93A3;
    private static final int COL_ACCENT = 0xFF2E8B72;

    private boolean shifted = false;
    private boolean symbols = false;

    @Override
    public View onCreateInputView() {
        return buildKeyboard();
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        setInputView(buildKeyboard());
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        setInputView(buildKeyboard());
    }

    private View buildKeyboard() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int widthDp = dm.widthPixels > 0 ? (int) (dm.widthPixels / dm.density) : 360;
        boolean split = widthDp >= 600;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COL_BG);
        root.setPadding(dp(4), dp(4), dp(4), dp(8));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView hint = new TextView(this);
        hint.setText("XSE 救援键盘 · 仅本地 · 无网络 · " + (split ? "分栏" : "QWERTY"));
        hint.setTextColor(COL_MUTED);
        hint.setTextSize(10);
        hint.setSingleLine(true);
        bar.addView(hint, new LinearLayout.LayoutParams(0, dp(28), 1f));
        Button hide = key("收起", 1f, ACT_HIDE, true);
        bar.addView(hide, new LinearLayout.LayoutParams(dp(54), dp(28)));
        root.addView(bar);

        if (symbols) {
            addRow(root, new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"}, false);
            addRow(root, new String[]{"@", "#", "$", "%", "&", "*", "(", ")", "+", "-"}, false);
            addRow(root, new String[]{"ABC", "_", "/", ":", ";", "!", "?", "\"", "'", "⌫"}, true);
        } else if (split) {
            addSplitRow(root, new String[]{"q", "w", "e", "r", "t"}, new String[]{"y", "u", "i", "o", "p"});
            addSplitRow(root, new String[]{"a", "s", "d", "f", "g"}, new String[]{"h", "j", "k", "l"});
            addSplitRow(root, new String[]{"⇧", "z", "x", "c", "v"}, new String[]{"b", "n", "m", "⌫"});
        } else {
            addRow(root, new String[]{"q", "w", "e", "r", "t", "y", "u", "i", "o", "p"}, false);
            addRow(root, new String[]{"a", "s", "d", "f", "g", "h", "j", "k", "l"}, false);
            addRow(root, new String[]{"⇧", "z", "x", "c", "v", "b", "n", "m", "⌫"}, false);
        }

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        if (symbols) {
            bottom.addView(key("ABC", 1.3f, ACT_SYMBOL, true), keyLp(1.3f));
        } else {
            bottom.addView(key("?123", 1.3f, ACT_SYMBOL, true), keyLp(1.3f));
        }
        bottom.addView(key(",", 1f, ACT_TEXT, false), keyLp(1f));
        bottom.addView(key("空格", 3.4f, ACT_SPACE, false), keyLp(3.4f));
        bottom.addView(key(".", 1f, ACT_TEXT, false), keyLp(1f));
        bottom.addView(key("换行", 1.6f, ACT_ENTER, true), keyLp(1.6f));
        root.addView(bottom);

        return root;
    }

    private void addRow(LinearLayout root, String[] labels, boolean fn) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (String label : labels) {
            int act = actionFor(label);
            boolean isFn = fn || act != ACT_TEXT;
            Button b = key(displayLabel(label), 1f, act, isFn);
            row.addView(b, keyLp(1f));
        }
        root.addView(row);
    }

    private void addSplitRow(LinearLayout root, String[] left, String[] right) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (String label : left) {
            row.addView(key(displayLabel(label), 1f, actionFor(label), actionFor(label) != ACT_TEXT), keyLp(1f));
        }
        View gap = new View(this);
        row.addView(gap, new LinearLayout.LayoutParams(dp(14), dp(1)));
        for (String label : right) {
            row.addView(key(displayLabel(label), 1f, actionFor(label), actionFor(label) != ACT_TEXT), keyLp(1f));
        }
        root.addView(row);
    }

    private String displayLabel(String label) {
        if (label.length() == 1 && Character.isLetter(label.charAt(0))) {
            return shifted ? label.toUpperCase() : label.toLowerCase();
        }
        return label;
    }

    private int actionFor(String label) {
        if ("⇧".equals(label)) return ACT_SHIFT;
        if ("⌫".equals(label)) return ACT_DEL;
        if ("?123".equals(label) || "ABC".equals(label)) return ACT_SYMBOL;
        return ACT_TEXT;
    }

    private Button key(String label, float weight, int action, boolean fn) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(label.length() > 2 ? 11 : 16);
        b.setTextColor(COL_TEXT);
        b.setTypeface(Typeface.DEFAULT, action == ACT_SHIFT && shifted ? Typeface.BOLD : Typeface.NORMAL);
        b.setPadding(0, 0, 0, 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(action == ACT_ENTER ? COL_ACCENT : (fn ? COL_FN : COL_KEY));
        bg.setCornerRadius(dp(6));
        b.setBackground(bg);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                handle(action, label);
            }
        });
        return b;
    }

    private LinearLayout.LayoutParams keyLp(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), weight);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        return lp;
    }

    private void handle(int action, String label) {
        InputConnection ic = getCurrentInputConnection();
        if (action == ACT_SHIFT) {
            shifted = !shifted;
            setInputView(buildKeyboard());
            return;
        }
        if (action == ACT_SYMBOL) {
            symbols = !symbols;
            shifted = false;
            setInputView(buildKeyboard());
            return;
        }
        if (action == ACT_HIDE) {
            requestHideSelf(0);
            return;
        }
        if (ic == null) return;
        if (action == ACT_DEL) {
            ic.deleteSurroundingText(1, 0);
            return;
        }
        if (action == ACT_SPACE) {
            ic.commitText(" ", 1);
            return;
        }
        if (action == ACT_ENTER) {
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
            return;
        }
        String text = label;
        if (!symbols && text.length() == 1 && Character.isLetter(text.charAt(0))) {
            text = shifted ? text.toUpperCase() : text.toLowerCase();
        }
        ic.commitText(text, 1);
        if (shifted) {
            shifted = false;
            setInputView(buildKeyboard());
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
