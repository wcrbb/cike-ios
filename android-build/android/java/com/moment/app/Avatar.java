package com.moment.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.net.Uri;
import android.view.View;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** 设备头像：96×96 居中裁切的 JPEG，Base64 存本机设置 + 设备名册，随同步实时更新。 */
public final class Avatar {

    public static final int SIZE = 96;

    /** 从相册 URI 生成可随名册同步的 Base64；失败返回空串。 */
    public static String fromUri(Context c, Uri u) {
        if (u == null) return "";
        InputStream in = null;
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            in = c.getContentResolver().openInputStream(u);
            if (in == null) return "";
            BitmapFactory.decodeStream(in, null, probe);
            in.close();
            in = null;
            int w = probe.outWidth, hh = probe.outHeight;
            if (w <= 0 || hh <= 0) return "";
            int sample = 1;
            while (w / sample > SIZE * 4 && hh / sample > SIZE * 4) sample *= 2;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            in = c.getContentResolver().openInputStream(u);
            Bitmap src = BitmapFactory.decodeStream(in, null, opt);
            if (in != null) in.close();
            in = null;
            if (src == null) return "";

            Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(out);
            float scale = Math.max((float) SIZE / src.getWidth(), (float) SIZE / src.getHeight());
            int dw = Math.max(1, Math.round(src.getWidth() * scale));
            int dh = Math.max(1, Math.round(src.getHeight() * scale));
            Bitmap scaled = Bitmap.createScaledBitmap(src, dw, dh, true);
            cv.drawBitmap(scaled, (SIZE - dw) / 2f, (SIZE - dh) / 2f,
                    new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
            if (scaled != src) scaled.recycle();
            src.recycle();

            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            out.compress(Bitmap.CompressFormat.JPEG, 82, bo);
            out.recycle();
            return android.util.Base64.encodeToString(bo.toByteArray(),
                    android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }

    public static Bitmap decode(String b64) {
        if (b64 == null || b64.isEmpty()) return null;
        try {
            byte[] d = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(d, 0, d.length);
        } catch (Exception e) { return null; }
    }

    /**
     * 圆形头像 View：设了就画用户自己上传的图，没设就画彩色底 + 名字首字。
     * 时间轴、我的资料、设备名册三处共用同一个绘制逻辑，样式不会各画各的。
     */
    public static View circle(Context c, String b64, String id, String label) {
        final Bitmap bm = decode(b64);
        final int color = placeholderColor(id);
        final String ch = label == null || label.isEmpty() ? "?" : label.substring(0, 1);
        return new View(c) {
            private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onDraw(Canvas cv) {
                int w = getWidth(), hh = getHeight();
                float r = Math.min(w, hh) / 2f;
                fill.setShader(null);
                fill.setColor(color);
                cv.drawCircle(w / 2f, hh / 2f, r, fill);
                if (bm != null) {
                    BitmapShader sh = new BitmapShader(bm,
                            Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    float scale = Math.max((float) w / bm.getWidth(),
                            (float) hh / bm.getHeight());
                    Matrix m = new Matrix();
                    m.setScale(scale, scale);
                    m.postTranslate((w - bm.getWidth() * scale) / 2f,
                            (hh - bm.getHeight() * scale) / 2f);
                    sh.setLocalMatrix(m);
                    fill.setShader(sh);
                    cv.drawCircle(w / 2f, hh / 2f, r, fill);
                    fill.setShader(null);
                } else {
                    text.setColor(0xFFFFFFFF);
                    text.setTextSize(r * 1.05f);
                    text.setTextAlign(Paint.Align.CENTER);
                    Paint.FontMetrics fm = text.getFontMetrics();
                    cv.drawText(ch, w / 2f,
                            hh / 2f - (fm.ascent + fm.descent) / 2f, text);
                }
            }
        };
    }

    /** 没设头像时的占位色：按设备 ID 稳定取一种，不会每次刷新乱跳。 */
    public static int placeholderColor(String id) {
        int[] colors = {0xFFE57373, 0xFF81C784, 0xFF64B5F6, 0xFFFFD54F,
                0xFFBA68C8, 0xFF4DB6AC, 0xFFF06292, 0xFFA1887F};
        int n = id == null ? 0 : Math.abs(id.hashCode());
        return colors[n % colors.length];
    }

    private Avatar() {}
}
