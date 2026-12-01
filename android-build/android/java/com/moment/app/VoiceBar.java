package com.moment.app;

import android.content.Context;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 微信式语音条：整条都是点击热区，一点就播、再点就停。
 * 波形按播放进度着色，右侧秒数从总时长往下倒数（6″ → 5″ → …）。
 * 不依赖 Audio 的结束回调，靠 100ms 轮询读播放状态，点停也能立刻复位。
 */
public class VoiceBar extends LinearLayout {

    private final Handler tick = new Handler(Looper.getMainLooper());
    private final TextView play;
    private final WaveView wave;
    private final TextView secs;

    private String path = "";
    private long totalMs = 0;
    private Runnable poller;
    private boolean attached = true;

    public VoiceBar(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(c, 10);
        setPadding(p, Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        setMinimumHeight(Ui.dp(c, 46));
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed},
                Ui.round(Ui.darken(Ui.ACCENT_SOFT), 12, c));
        sld.addState(new int[]{}, Ui.round(Ui.ACCENT_SOFT, 12, c));
        setBackground(sld);
        setClickable(true);
        setFocusable(false);

        play = Ui.tv(c, "▶", 16, Ui.ACCENT, true);
        play.setGravity(Gravity.CENTER);
        addView(play, Ui.lp(Ui.dp(c, 26), Ui.dp(c, 30)));

        wave = new WaveView(c);
        wave.setPath(path);
        LinearLayout.LayoutParams wp = Ui.lp(0, Ui.dp(c, 26));
        wp.weight = 1;
        wp.setMargins(Ui.dp(c, 6), 0, Ui.dp(c, 8), 0);
        addView(wave, wp);

        secs = Ui.tv(c, "0″", 12, Ui.MUTED, true);
        secs.setGravity(Gravity.CENTER);
        secs.setMinWidth(Ui.dp(c, 30));
        addView(secs);

        setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { togglePlay(); }
        });
    }

    /** 绑定一条语音；path 是可直接给 MediaPlayer 用的绝对路径。 */
    public void setData(String p, long durationMs) {
        path = p == null ? "" : p;
        totalMs = Math.max(0, durationMs);
        wave.setPath(path);
        wave.setProgress(0);
        play.setText("▶");
        secs.setText(seconds(totalMs));
    }

    /** 语音条长度随时长增长，跟微信一样。 */
    public static int widthFor(Context c, long ms) {
        int base = Ui.dp(c, 148);
        int extra = (int) Math.min(Ui.dp(c, 96), (ms / 1000f) * Ui.dp(c, 6));
        return base + extra;
    }

    private static String seconds(long ms) {
        return (long) Math.ceil(Math.max(0, ms) / 1000.0) + "″";
    }

    private void togglePlay() {
        if (path.isEmpty()) return;
        // 立刻给反馈：不等播放器异步 prepare，先按「即将播放」把图标切过去。
        boolean wasPlaying = Audio.isPlaying(path);
        play.setText(wasPlaying ? "▶" : "■");
        if (wasPlaying) wave.setProgress(0);
        Audio.toggle(path, null);
        startPolling();
    }

    private void startPolling() {
        stopPolling();
        poller = new Runnable() {
            @Override public void run() {
                if (!attached) return;
                if (Audio.isPlaying(path)) {
                    int d = Audio.duration();
                    int pos = Audio.position();
                    long total = d > 0 ? d : totalMs;
                    wave.setProgress(d > 0 ? (float) pos / d : 0);
                    play.setText("■");
                    secs.setText(seconds(total - pos));
                    tick.postDelayed(this, 100);
                } else {
                    play.setText("▶");
                    wave.setProgress(0);
                    secs.setText(seconds(totalMs));
                    poller = null;
                }
            }
        };
        tick.post(poller);
    }

    private void stopPolling() {
        if (poller != null) tick.removeCallbacks(poller);
        poller = null;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        stopPolling();
        super.onDetachedFromWindow();
    }
}
