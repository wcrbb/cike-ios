package com.moment.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * 把记录里的照片 / 视频另存一份到系统相册（媒体库）。
 * 文件本来就在 App 私有目录里，这里只是复制出去并登记进图库，
 * 不改动原记录、不联网、不影响同步；发布即定稿的规则不变。
 */
public final class Save {

    public static boolean isMedia(String kind) {
        return Models.IMAGE.equals(kind) || Models.LIVE_STILL.equals(kind)
                || Models.VIDEO.equals(kind) || Models.LIVE_VIDEO.equals(kind);
    }

    public static boolean isVideo(String kind) {
        return Models.VIDEO.equals(kind) || Models.LIVE_VIDEO.equals(kind);
    }

    /** 一条记录里的所有照片 / 视频，返回成功保存的个数。 */
    public static int all(Context c, List<Models.Att> atts, Store store) {
        int ok = 0;
        for (Models.Att a : atts) {
            if (!isMedia(a.kind)) continue;
            File f = store.file(a.path);
            if (f != null && f.exists() && one(c, f, a.kind)) ok++;
        }
        return ok;
    }

    public static boolean one(Context c, File f, String kind) {
        if (f == null || !f.exists()) return false;
        boolean video = isVideo(kind);
        String name = "moment_" + System.currentTimeMillis() + "_" + safe(f.getName());
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                // Android 10+ 分区存储：通过 MediaStore 插到公共相册，不需要存储权限
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, video ? "video/mp4"
                        : (f.getName().toLowerCase().endsWith(".png")
                                ? "image/png" : "image/jpeg"));
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, video
                        ? Environment.DIRECTORY_MOVIES + "/此刻"
                        : Environment.DIRECTORY_PICTURES + "/此刻");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                ContentResolver cr = c.getContentResolver();
                Uri uri = cr.insert(video
                                ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (uri == null) return false;
                OutputStream out = cr.openOutputStream(uri);
                if (out == null) return false;
                copy(f, out);
                out.flush();
                out.close();
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                cr.update(uri, done, null, null);
                return true;
            }
            // Android 9 及以下：写到公共目录再通知媒体扫描（需要 WRITE_EXTERNAL_STORAGE）
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES),
                    "此刻");
            if (!dir.exists() && !dir.mkdirs()) return false;
            File dest = new File(dir, name);
            FileOutputStream out = new FileOutputStream(dest);
            copy(f, out);
            out.flush();
            out.close();
            MediaScannerConnection.scanFile(c,
                    new String[]{dest.getAbsolutePath()}, null, null);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void copy(File src, OutputStream out) throws Exception {
        FileInputStream in = new FileInputStream(src);
        try {
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        } finally {
            in.close();
        }
    }

    private static String safe(String n) {
        return new File(n).getName().replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private Save() {}
}
