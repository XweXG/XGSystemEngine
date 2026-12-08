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
import android.os.HandlerThread;
import android.os.IBinder;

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

    private HandlerThread workerThread;
    private Handler worker;
    private volatile boolean running;
    private String lastText = "正在准备…";

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running || worker == null) return;
            try {
                BruteEngine.Result r = BruteEngine.round(BruteService.this, BruteEngine.mode(BruteService.this));
                lastText = r.summary;
            } catch (Throwable t) {
                lastText = "本轮失败：" + t.getMessage();
            }
            updateNotification();
            if (running) worker.postDelayed(this, 30 * 1000L);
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
        workerThread = new HandlerThread("xse-brute-worker");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            running = false;
            if (worker != null) worker.removeCallbacks(tick);
            stopSelf();
            return START_NOT_STICKY;
        }
        // 先把前台通知挂上，再在后台线程做 su/dumpsys 这类慢活，避免 5 秒超时
        startForeground(NOTIFICATION_ID, buildNotification());
        running = true;
        if (worker != null) {
            worker.removeCallbacks(tick);
            worker.post(new Runnable() {
                @Override
                public void run() {
                    BruteEngine.stop(BruteService.this);       // 清掉上次可能遗留的锁频与冻结
                    getSharedPreferences(BruteEngine.PREF, MODE_PRIVATE).edit()
                            .putBoolean(BruteEngine.K_ENABLED, true).apply();
                    lastText = "正在准备…";
                    updateNotification();
                    tick.run();
                }
            });
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (worker != null) {
            worker.removeCallbacks(tick);
            // 让解冻/回滚在当前轮之后串行执行，完成后再退出线程
            worker.post(new Runnable() {
                @Override
                public void run() {
                    BruteEngine.stop(BruteService.this);
                    if (workerThread != null) workerThread.quitSafely();
                }
            });
        } else {
            BruteEngine.stop(this);
        }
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
