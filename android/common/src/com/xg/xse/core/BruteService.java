package com.xg.xse.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 暴力模式前台服务：每 30 秒执行一轮 BruteEngine.round。
 *
 * 前台通知常驻，任何 ROM 都能看到它在跑；停止时回滚频率并解冻进程。
 */
public class BruteService extends Service {

    public static final String ACTION_START = "com.xg.xse.brute.START";
    public static final String ACTION_STOP = "com.xg.xse.brute.STOP";

    private static final String CHANNEL = "xse_brute";
    private static final int NOTIFICATION_ID = 0x4257;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private String lastText = "正在准备…";

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                BruteEngine.Result r = BruteEngine.round(BruteService.this, BruteEngine.mode(BruteService.this));
                lastText = r.summary;
            } catch (Throwable t) {
                lastText = "本轮失败：" + t.getMessage();
            }
            updateNotification();
            handler.postDelayed(this, 30 * 1000L);
        }
    };

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, BruteService.class);
        i.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void stop(Context ctx) {
        Intent i = new Intent(ctx, BruteService.class);
        i.setAction(ACTION_STOP);
        ctx.startService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        BruteEngine.stop(this);                       // 先回滚上次可能遗留的写入
        startForeground(NOTIFICATION_ID, buildNotification()); // 重活之前先满足 5s 前台窗口
        getSharedPreferences(BruteEngine.PREF, MODE_PRIVATE).edit()
                .putBoolean(BruteEngine.K_ENABLED, true).apply();
        if (!running) {
            running = true;
            handler.removeCallbacks(tick);
            handler.post(tick);
        }
        startForeground(NOTIFICATION_ID, buildNotification());
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(tick);
        BruteEngine.stop(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "XSE 暴力模式",
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("游戏期间压制后台并锁定频率；随时可关");
        nm.createNotificationChannel(ch);
        ch.setShowBadge(false);
    }

    private Notification buildNotification() {
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (open == null) {
            open = new Intent(this, com.xg.xse.one.OneHomeActivity.class);
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);

        Intent stop = new Intent(this, BruteService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setContentTitle("XSE 暴力模式运行中")
                .setContentText(lastText)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentIntent(pi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭并还原", stopPi)
                .setOngoing(true);
        if (Build.VERSION.SDK_INT >= 17) b.setShowWhen(false);
        return b.build();
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(NOTIFICATION_ID, buildNotification());
        } catch (Throwable ignore) {
        }
    }
}
