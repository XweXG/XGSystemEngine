package com.xg.xse.one;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;

import com.xg.xse.core.CpuTopology;
import com.xg.xse.core.IsaProbe;
import com.xg.xse.core.KernelBridge;
import com.xg.xse.core.NpuProbe;
import com.xg.xse.core.BruteEngine;
import com.xg.xse.core.BruteService;

/**
 * XSE 3.0 极简首页。
 *
 * 目标只有一个：一个完全不懂手机的人，装上之后知道该点哪个按钮。
 * 一屏、三键、一行状态。长按 logo 进高级模式（原 MainActivity）。
 *
 * 动画约束：
 * - 只做 alpha / translationY / scale，全程走 RenderNode，不触发 requestLayout；
 * - 动画期间零 new（GradientDrawable 与 Paint 全部提前建好并复用）；
 * - 所有 /sys 读取在后台线程，onDraw 里绝不碰 IO。
 */
public class OneHomeActivity extends Activity {

    private static final int BG = 0xFF0F1115;
    private static final int CARD = 0xFF1A1D22;
    private static final int ACCENT = 0xFF1FB98B;
    private static final int TEXT = 0xFFF2F5F4;
    private static final int TEXT_DIM = 0xFF8B939A;
    private static final int STROKE = 0xFF2A2F36;

    private final Handler main = new Handler(Looper.getMainLooper());

    private TextView logo;
    private TextView primary;
    private TextView rescue;
    private TextView diagnose;
    private TextView brute;
    private TextView status;
    private TextView banner;
    private ProgressBarView bar;

    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                getWindow().addFlags(WindowManager.LayoutParams.class
                        .getField("FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS").getInt(null));
                getWindow().setStatusBarColor(BG);
                getWindow().setNavigationBarColor(BG);
            } catch (Throwable ignore) {
            }
        }

        buildUi();
        startIntro();
        loadFacts();
    }

    // ---------------------------------------------------------------- UI

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout.LayoutParams colLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        col.setPadding(dp(28), dp(56), dp(28), dp(36));

        // logo
        logo = new TextView(this);
        logo.setText("XSE");
        logo.setTextColor(TEXT);
        logo.setTextSize(15f);
        logo.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        logo.setGravity(Gravity.CENTER);
        if (Build.VERSION.SDK_INT >= 21) {
            logo.setLetterSpacing(0.45f);
        }
        logo.setPadding(dp(12), dp(12), dp(12), dp(12));

        // 主按钮
        primary = makeCard("一键提速", "自动识别场景，不改任何设置", ACCENT, TEXT, 22f, 12.5f);

        // 两个次级按钮
        rescue = makeCard("救援", "刷完机屏幕乱了进这里", CARD, TEXT, 16f, 11f);
        diagnose = makeCard("诊断", "生成手机体检报告", CARD, TEXT, 16f, 11f);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpRescue = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpRescue.rightMargin = dp(10);
        LinearLayout.LayoutParams lpDiag = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpDiag.leftMargin = dp(10);
        row.addView(rescue, lpRescue);
        row.addView(diagnose, lpDiag);

        // 暴力模式（3.1.0）
        brute = makeCard("暴力模式", "关 · 点击选择强度", CARD, TEXT, 15f, 10.5f);

        // 进度条
        bar = new ProgressBarView(this);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        barLp.topMargin = dp(24);
        bar.setVisibility(View.INVISIBLE);

        // 结果横幅
        banner = new TextView(this);
        banner.setTextColor(TEXT);
        banner.setTextSize(13f);
        banner.setGravity(Gravity.CENTER);
        banner.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerLp.topMargin = dp(18);

        // 状态行
        status = new TextView(this);
        status.setTextColor(TEXT_DIM);
        status.setTextSize(11f);
        status.setGravity(Gravity.CENTER);
        status.setText("正在读取设备…");

        col.addView(logo);
        col.addView(spacer(dp(28)));
        col.addView(primary, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(132)));
        col.addView(spacer(dp(14)));
        col.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams bruteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(72));
        bruteLp.topMargin = dp(12);
        col.addView(brute, bruteLp);
        col.addView(bar, barLp);
        col.addView(banner, bannerLp);

        FrameLayout.LayoutParams statusLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.gravity = Gravity.BOTTOM;
        statusLp.bottomMargin = dp(22);
        statusLp.leftMargin = dp(24);
        statusLp.rightMargin = dp(24);

        root.addView(col, colLp);
        root.addView(status, statusLp);
        setContentView(root);

        primary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doBoost();
            }
        });
        rescue.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openRescue();
            }
        });
        diagnose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doDiagnose();
            }
        });
        logo.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                openAdvanced();
                return true;
            }
        });
        brute.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showBruteDialog();
            }
        });
        attachPress(primary);
        attachPress(rescue);
        attachPress(diagnose);
        attachPress(brute);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateBruteCard();
    }

    private void updateBruteCard() {
        if (brute == null) return;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int t0 = sb.length();
        sb.append("暴力模式");
        sb.setSpan(new RelativeSizeSpan(15f / 10.5f), t0, sb.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new StyleSpan(Typeface.BOLD), t0, sb.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append("\n");
        int s0 = sb.length();
        sb.append(BruteEngine.statusText(this));
        sb.setSpan(new ForegroundColorSpan(TEXT_DIM), s0, sb.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        brute.setText(sb);
    }

    private void showBruteDialog() {
        KernelBridge.init(this);
        final String[] items = {"标准压制（只降权，不冻结）", "深度挂起（冻结后台，慎用）", "关闭并还原频率"};
        new AlertDialog.Builder(this)
                .setTitle("暴力模式")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 2) {
                            BruteService.stop(OneHomeActivity.this);
                            int n = BruteEngine.stop(OneHomeActivity.this);
                            Toast.makeText(OneHomeActivity.this,
                                    "已关闭，还原 " + n + " 个频率节点", Toast.LENGTH_SHORT).show();
                            updateBruteCard();
                            return;
                        }
                        String mode = (which == 1) ? "suspend" : "throttle";
                        if (Build.VERSION.SDK_INT >= 33
                                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 7);
                        }
                        getSharedPreferences(BruteEngine.PREF, MODE_PRIVATE).edit()
                                .putString(BruteEngine.K_MODE, mode).apply();
                        BruteService.start(OneHomeActivity.this);
                        if (!KernelBridge.canWrite()) {
                            Toast.makeText(OneHomeActivity.this,
                                    "未 root：只能降权后台，锁频不可用", Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(OneHomeActivity.this,
                                    which == 1 ? "深度挂起已开启" : "标准压制已开启", Toast.LENGTH_SHORT).show();
                        }
                        updateBruteCard();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, h));
        return v;
    }

    /** 一次建好背景与点击态，动画期间不再 new 任何东西。 */
    private TextView makeCard(String title, String sub, int fill, int color,
                              float titleSp, float subSp) {
        TextView tv = new TextView(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(18));
        if (fill == CARD) {
            bg.setStroke(dp(1), STROKE);
        }
        tv.setBackground(bg);
        tv.setTextColor(color);
        tv.setTextSize(subSp);
        tv.setGravity(Gravity.CENTER);
        tv.setLineSpacing(dp(7), 1f);
        tv.setPadding(dp(16), dp(22), dp(16), dp(22));
        tv.setClickable(true);
        tv.setFocusable(true);

        SpannableStringBuilder sb = new SpannableStringBuilder();
        int t0 = sb.length();
        sb.append(title);
        sb.setSpan(new RelativeSizeSpan(titleSp / subSp), t0, sb.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new StyleSpan(Typeface.BOLD), t0, sb.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append("\n");
        int s0 = sb.length();
        sb.append(sub);
        sb.setSpan(new RelativeSizeSpan(1f), s0, sb.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new ForegroundColorSpan(fill == ACCENT ? 0xE6FFFFFF : TEXT_DIM),
                s0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        tv.setText(sb);
        return tv;
    }

    /** 按下缩到 0.97，抬起回弹。只改 scale，不碰布局。 */
    private void attachPress(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.97f).scaleY(0.97f)
                                .setDuration(90).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f)
                                .setDuration(140)
                                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
                        break;
                    default:
                        break;
                }
                return false;
            }
        });
    }

    // ---------------------------------------------------------------- 动画

    private void startIntro() {
        View[] seq = new View[]{logo, primary, rescue, diagnose};
        for (int i = 0; i < seq.length; i++) {
            View v = seq[i];
            v.setAlpha(0f);
            if (Build.VERSION.SDK_INT >= 21) {
                v.setTranslationY(dp(18));
                v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            }
            v.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(i * 55L)
                    .setDuration(420)
                    .setInterpolator(new DecelerateInterpolator(1.4f))
                    .start();
        }
        logo.postDelayed(new Runnable() {
            @Override
            public void run() {
                for (View v : seq) {
                    // 动画结束后释放硬件层，避免长期占用显存
                    if (Build.VERSION.SDK_INT >= 21) {
                        v.setLayerType(View.LAYER_TYPE_NONE, null);
                    }
                }
            }
        }, 900);
    }

    // ---------------------------------------------------------------- 数据

    private void loadFacts() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                KernelBridge.init(OneHomeActivity.this);
                CpuTopology topo = CpuTopology.get();
                IsaProbe isa = IsaProbe.get();
                NpuProbe npu = NpuProbe.get();
                final String facts = topo.summary() + " · " + npu.summary()
                        + " · 内核 " + shortKernel()
                        + " · " + isa.tierName()
                        + (KernelBridge.canWrite() ? " · 可写入" : " · 只读");
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        status.setText(facts);
                    }
                });
            }
        }, "xse-facts").start();
    }

    private String shortKernel() {
        String v = KernelBridge.kernelVersion();
        if (v == null) {
            return "未知";
        }
        // "Linux version 5.10.101-..." → "5.10.101"
        int a = v.indexOf("version ");
        if (a < 0) {
            return "未知";
        }
        int start = a + 8;
        int end = v.indexOf(' ', start);
        if (end < 0) {
            end = Math.min(v.length(), start + 12);
        }
        return v.substring(start, Math.min(end, v.length()));
    }

    // ---------------------------------------------------------------- 动作

    private void doBoost() {
        if (busy) {
            return;
        }
        busy = true;
        bar.setVisibility(View.VISIBLE);
        bar.play();
        banner.setVisibility(View.INVISIBLE);
        primary.setEnabled(false);

        new Thread(new Runnable() {
            @Override
            public void run() {
                KernelBridge.init(OneHomeActivity.this);
                final int[] r = KernelBridge.canWrite()
                        ? KernelBridge.applyScene(KernelBridge.SCENE_GAME)
                        : new int[]{0, 0};
                KernelBridge.persist(OneHomeActivity.this);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        bar.stop();
                        bar.setVisibility(View.INVISIBLE);
                        primary.setEnabled(true);
                        if (!KernelBridge.canWrite()) {
                            showBanner("只读模式：已生成调优建议。需要 root 才能写入内核参数", false);
                        } else if (r[1] == 0) {
                            showBanner("当前内核未暴露可调节点，已跳过", false);
                        } else {
                            showBanner("已生效 " + r[0] + " 项 / 尝试 " + r[1]
                                    + " 项，可长按 logo 一键还原", r[0] > 0);
                        }
                    }
                });
            }
        }, "xse-boost").start();
    }

    private void doDiagnose() {
        final String report = buildReport();
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("XSE 诊断报告", report));
        } catch (Throwable ignore) {
        }
        showBanner("报告已复制到剪贴板，可直接发给别人", true);
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, report);
            startActivity(Intent.createChooser(send, "分享 XSE 诊断报告"));
        } catch (Throwable ignore) {
        }
    }

    private void openRescue() {
        try {
            Intent i = new Intent();
            i.setClassName(getPackageName(), "com.xg.xse.rescue.RescueActivity");
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "救援台不可用", Toast.LENGTH_SHORT).show();
        }
    }

    private void openAdvanced() {
        try {
            Intent i = new Intent();
            i.setClassName(getPackageName(), getPackageName() + ".MainActivity");
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "高级模式不可用", Toast.LENGTH_SHORT).show();
        }
    }

    private void showBanner(String text, boolean good) {
        banner.setText(text);
        banner.setTextColor(good ? ACCENT : TEXT_DIM);
        banner.setAlpha(0f);
        banner.setVisibility(View.VISIBLE);
        banner.animate().alpha(1f).setDuration(220).start();
    }

    private String buildReport() {
        CpuTopology topo = CpuTopology.get();
        IsaProbe isa = IsaProbe.get();
        NpuProbe npu = NpuProbe.get();
        StringBuilder sb = new StringBuilder();
        sb.append("XSE 诊断报告\n");
        sb.append("机型：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("系统：Android ").append(Build.VERSION.RELEASE)
                .append(" / SDK ").append(Build.VERSION.SDK_INT).append('\n');
        sb.append("平台：").append(KernelBridge.platform())
                .append(" / ").append(KernelBridge.soc()).append('\n');
        sb.append("内核：").append(KernelBridge.kernelVersion()).append('\n');
        sb.append("权限：").append(KernelBridge.canWrite() ? "可写（root）" : "只读").append('\n');
        sb.append("CPU：").append(topo.totalCpus()).append(" 核 · ")
                .append(topo.summary()).append('\n');
        for (int i = 0; i < topo.clusterCount(); i++) {
            CpuTopology.Cluster c = topo.cluster(i);
            sb.append("  ").append(c.label).append(' ')
                    .append(c.cpus.size()).append(" 核 · ")
                    .append(c.minKhz / 1000).append('-').append(c.maxKhz / 1000)
                    .append(" MHz · 算力 ").append(c.capacity).append('\n');
        }
        sb.append("指令集：").append(isa.summary()).append(" · ").append(isa.tierHighlights()).append('\n');
        sb.append("NPU：").append(npu.summary());
        if (!npu.nodes().isEmpty()) {
            sb.append(" · 节点 ");
            for (int i = 0; i < npu.nodes().size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(npu.nodes().get(i));
            }
        }
        sb.append('\n');
        sb.append("GPU：").append(npu.gpu()).append('\n');
        sb.append("生成时间：").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm")
                .format(new java.util.Date())).append('\n');
        return sb.toString();
    }

    // ---------------------------------------------------------------- 自绘进度条

    /**
     * 只有一条线，onDraw 里只做 drawRect，零分配、零 IO。
     */
    static final class ProgressBarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float progress;
        private boolean running;

        ProgressBarView(Context c) {
            super(c);
            paint.setColor(ACCENT);
        }

        void play() {
            running = true;
            progress = 0f;
            animate().setDuration(0);
            postInvalidate();
            // 用 Choreographer 驱动，避免 ValueAnimator 每帧分配
            android.view.Choreographer.getInstance().postFrameCallback(new android.view.Choreographer.FrameCallback() {
                long start = -1;

                @Override
                public void doFrame(long ns) {
                    if (!running) {
                        return;
                    }
                    if (start < 0) {
                        start = ns;
                    }
                    long dt = ns - start;
                    progress = Math.min(1f, dt / 1400f);
                    invalidate();
                    if (progress < 1f) {
                        android.view.Choreographer.getInstance().postFrameCallback(this);
                    } else {
                        running = false;
                        setAlpha(0.35f);
                    }
                }
            });
        }

        void stop() {
            running = false;
            setAlpha(1f);
            progress = 0f;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            rect.set(0, 0, w * progress, h);
            canvas.drawRect(rect, paint);
        }
    }
}
