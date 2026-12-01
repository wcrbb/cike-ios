package com.moment.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/** 语音条波形：由文件路径确定性生成，播放时按进度着色。 */
public final class WaveView extends View {
    private float[] bars = new float[0];
    private float progress = 0f;
    private final Paint on = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint off = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int color = Ui.ACCENT;

    public WaveView(Context c) {
        super(c);
        on.setColor(color);
        off.setColor(Color.parseColor("#DCD8EC"));
        on.setStyle(Paint.Style.FILL);
        off.setStyle(Paint.Style.FILL);
    }

    public void setPath(String path) {
        bars = Audio.waveform(path, 38);
        invalidate();
    }

    public void setColor(int c) {
        color = c;
        on.setColor(c);
        invalidate();
    }

    public void setProgress(float p) {
        progress = Math.max(0f, Math.min(1f, p));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bars.length == 0) return;
        int w = getWidth(), h = getHeight();
        float gap = Ui.dp(getContext(), 1.6f);
        float bw = (w - gap * (bars.length - 1)) / bars.length;
        if (bw < 1) bw = 1;
        for (int i = 0; i < bars.length; i++) {
            float bh = Math.max(Ui.dp(getContext(), 3), bars[i] * h * 0.86f);
            float left = i * (bw + gap);
            float top = (h - bh) / 2f;
            Paint p = ((float) i / bars.length <= progress) ? on : off;
            canvas.drawRoundRect(left, top, left + bw, top + bh, bw / 2, bw / 2, p);
        }
    }
}
