package com.xg.xse.lite;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Build;

import java.io.File;

/**
 * 保守型媒体解码：先读尺寸再按目标缩放，避免把 4K 原图整张解进内存。
 * 老设备优先 RGB_565 + 2 的幂采样；新设备仍走系统硬件解码路径。
 */
public final class MediaDecode {
    private MediaDecode() { }

    public static Bitmap decodeImage(Context context, File file, int targetW, int targetH) {
        if (file == null || !file.exists()) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetW, targetH);
        if (isLowRam(context) && Build.VERSION.SDK_INT < 26) {
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
        }
        opts.inDither = false;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
    }

    public static Bitmap decodeVideoFrame(File file, long timeUs, int targetW, int targetH) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            Bitmap frame = retriever.getFrameAtTime(timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) return null;
            if (targetW <= 0 || targetH <= 0) return frame;
            int w = frame.getWidth();
            int h = frame.getHeight();
            float scale = Math.min((float) targetW / w, (float) targetH / h);
            if (scale >= 0.98f) return frame;
            Bitmap scaled = Bitmap.createScaledBitmap(frame,
                    Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)), true);
            if (scaled != frame) frame.recycle();
            return scaled;
        } catch (Throwable ignored) {
            return null;
        } finally {
            try { retriever.release(); } catch (Throwable ignored) { }
        }
    }

    public static int sampleSize(int width, int height, int targetW, int targetH) {
        int sample = 1;
        if (targetW <= 0 || targetH <= 0) return sample;
        while ((width / (sample * 2)) >= targetW && (height / (sample * 2)) >= targetH) {
            sample *= 2;
        }
        return sample;
    }

    private static boolean isLowRam(Context context) {
        if (context == null) return false;
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            return am != null && am.isLowRamDevice();
        } catch (Throwable ignored) {
            return false;
        }
    }
}
