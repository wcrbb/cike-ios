package com.moment.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.LruCache;

/** 缩略图解码与小缓存，避免时间轴滚动时反复全尺寸解码。 */
public final class Thumbs {
    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<>(12 * 1024 * 1024);

    public static Bitmap image(String path, int reqW) {
        if (path == null) return null;
        String key = path + "@" + reqW;
        Bitmap cached = CACHE.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            int w = o.outWidth;
            int sample = 1;
            while (w / (sample * 2) >= reqW && sample < 16) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            o2.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap b = BitmapFactory.decodeFile(path, o2);
            if (b != null) CACHE.put(key, b);
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    /** 视频首帧；拿不到就返回 null，由调用方显示占位。 */
    public static Bitmap videoFrame(String path) {
        if (path == null) return null;
        String key = "v:" + path;
        Bitmap cached = CACHE.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            Bitmap b = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b != null) CACHE.put(key, b);
            return b;
        } catch (Exception e) {
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    private Thumbs() {}
}
