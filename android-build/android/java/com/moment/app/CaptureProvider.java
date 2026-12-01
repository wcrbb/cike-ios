package com.moment.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 让系统相机把照片 / 视频直接写进 App 私有目录。
 * 纯 framework 实现（没有 AndroidX 的 FileProvider），不需要任何存储权限。
 */
public class CaptureProvider extends ContentProvider {

    public static final String AUTH = "com.moment.app.capture";

    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "capture");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static Uri uriFor(String name) {
        return new Uri.Builder().scheme("content").authority(AUTH)
                .appendPath(name).build();
    }

    @Override
    public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || name.contains("/") || name.contains(".."))
            throw new FileNotFoundException("bad path");
        File f = new File(dir(getContext()), name);
        try {
            // 相机写入时才允许截断；读回（导入到私有媒体目录）绝不能清空文件
            int bits = ParcelFileDescriptor.MODE_READ_WRITE
                    | ParcelFileDescriptor.MODE_CREATE;
            if (mode != null && mode.contains("w"))
                bits |= ParcelFileDescriptor.MODE_TRUNCATE;
            return ParcelFileDescriptor.open(f, bits);
        } catch (Exception e) {
            throw new FileNotFoundException(e.getMessage());
        }
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
