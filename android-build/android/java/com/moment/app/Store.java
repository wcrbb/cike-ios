package com.moment.app;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;

/** 媒体原文件管理：一律复制进 App 私有目录，绝不只存相册 URI。 */
public final class Store {
    private final Context c;
    public final File mediaDir;
    public final File draftDir;

    public Store(Context context) {
        c = context.getApplicationContext();
        mediaDir = new File(c.getFilesDir(), "media");
        draftDir = new File(c.getFilesDir(), "draft");
        if (!mediaDir.exists()) mediaDir.mkdirs();
        if (!draftDir.exists()) draftDir.mkdirs();
    }

    public File file(String path) {
        if (path == null) return null;
        if (path.startsWith("/")) return new File(path);
        return new File(mediaDir, path);
    }

    /** 从系统文件选择器返回的 URI 复制一份原文件到草稿目录。 */
    public Models.Att importUri(Uri uri, String kind) {
        String mime = c.getContentResolver().getType(uri);
        if (mime == null) mime = guessMime(kind);
        String ext = extFor(mime, kind);
        String name = Models.uuid() + "." + ext;
        File dest = new File(draftDir, name);
        try {
            InputStream in = c.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            FileOutputStream out = new FileOutputStream(dest);
            copy(in, out);
            out.close();
            in.close();
        } catch (Exception e) {
            return null;
        }
        Models.Att a = new Models.Att();
        a.id = Models.uuid();
        a.kind = kind;
        a.path = dest.getAbsolutePath();   // 草稿期用绝对路径，发布时提升为相对名
        a.mime = mime;
        a.sizeBytes = dest.length();
        a.sha256 = sha256(dest);
        a.sortOrder = 0;
        probe(a, dest);
        return a;
    }

    /** 录音直接落在草稿目录。 */
    public Models.Att fromRecorded(File f, long durationMs) {
        Models.Att a = new Models.Att();
        a.id = Models.uuid();
        a.kind = Models.AUDIO;
        a.path = f.getAbsolutePath();
        a.mime = "audio/mp4";
        a.sizeBytes = f.length();
        a.durationMs = durationMs;
        a.sha256 = sha256(f);
        return a;
    }

    /** 发布或保存修改：把草稿附件搬到正式 media 目录，path 改为相对文件名。 */
    public void promote(Models.Entry e) {
        promoteList(e.atts);
    }

    public void promoteList(java.util.List<Models.Att> list) {
        if (list == null) return;
        for (Models.Att a : list) {
            if (a.path == null || a.path.isEmpty()) continue;
            File src = new File(a.path);
            if (!src.exists()) {
                File already = file(a.path);
                if (already != null && already.exists()) a.path = already.getName();
                continue;
            }
            if (!mediaDir.equals(src.getParentFile())) {
                String ext = extFor(a.mime, a.kind);
                File dest = new File(mediaDir, a.id + "." + ext);
                try {
                    copy(new FileInputStream(src), new FileOutputStream(dest));
                    src.delete();
                } catch (Exception ignored) {
                    continue;
                }
                a.path = dest.getName();
            } else {
                a.path = src.getName();
            }
        }
    }

    public void deleteFiles(Models.Entry e) {
        for (Models.Att a : e.allMediaAtts()) {
            File f = file(a.path);
            if (f != null && f.exists()) f.delete();
        }
    }

    public long mediaSize() {
        long total = 0;
        File[] fs = mediaDir.listFiles();
        if (fs != null) for (File f : fs) if (f.isFile()) total += f.length();
        return total;
    }

    private void probe(Models.Att a, File f) {
        try {
            if (a.kind.equals(Models.IMAGE) || a.kind.equals(Models.LIVE_STILL)) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                a.width = o.outWidth;
                a.height = o.outHeight;
            } else if (a.kind.equals(Models.VIDEO) || a.kind.equals(Models.LIVE_VIDEO)
                    || a.kind.equals(Models.AUDIO)) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(f.getAbsolutePath());
                    String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (d != null) a.durationMs = Long.parseLong(d);
                    if (!a.kind.equals(Models.AUDIO)) {
                        String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                        String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                        if (w != null) a.width = Integer.parseInt(w);
                        if (h != null) a.height = Integer.parseInt(h);
                    }
                } finally {
                    r.release();
                }
            }
        } catch (Exception ignored) {
            // 探测失败不影响记录本身
        }
    }

    private static String guessMime(String kind) {
        if (kind.equals(Models.AUDIO)) return "audio/mp4";
        if (kind.equals(Models.VIDEO) || kind.equals(Models.LIVE_VIDEO)) return "video/mp4";
        return "image/jpeg";
    }

    public static String extFor(String mime, String kind) {
        if (mime == null) return guessMime(kind).contains("video") ? "mp4" : "jpg";
        if (mime.contains("png")) return "png";
        if (mime.contains("webp")) return "webp";
        if (mime.contains("gif")) return "gif";
        if (mime.contains("heic") || mime.contains("heif")) return "heic";
        if (mime.contains("mp4") || mime.contains("video")) return "mp4";
        if (mime.contains("quicktime") || mime.contains("mov")) return "mov";
        if (mime.contains("mpeg") || mime.contains("mp3") || mime.contains("audio")) return "m4a";
        if (mime.contains("jpeg") || mime.contains("jpg") || mime.contains("image")) return "jpg";
        return "bin";
    }

    public static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.flush();
    }

    public static String sha256(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            in.close();
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
