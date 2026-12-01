package com.moment.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

import java.io.File;

/** 全屏查看：图片、视频、语音、实况（静图 + 配套短视频）。 */
public class ViewerPage extends FrameLayout {

    private static final int DARK = 0xFF111116;
    private final MainActivity h;
    private final Models.Entry e;
    private final Models.Att att;
    private Models.Att current;
    private FrameLayout stage;
    private VideoView video;
    private WaveView wave;
    private final Handler tick = new Handler(Looper.getMainLooper());
    private Runnable progress;

    public ViewerPage(MainActivity a, Models.Entry entry, Models.Att target) {
        super(a);
        h = a;
        e = entry;
        att = target;
        setBackgroundColor(DARK);
        build();
    }

    private void build() {
        LinearLayout root = Ui.column(getContext());
        root.setBackgroundColor(DARK);

        TextView back = Ui.tv(getContext(), "‹  返回", 15, 0xFFFFFFFF, false);
        back.setPadding(Ui.dp(getContext(), 14), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 14), Ui.dp(getContext(), 14));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.goBackOne(); }
        });
        LinearLayout bar = Ui.row(getContext());
        bar.addView(back);
        TextView title = Ui.tv(getContext(), Fmt.full(e.createdAt), 14, 0xFFB9B7C6, false);
        LinearLayout.LayoutParams tp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.weight = 1;
        bar.addView(title, tp);
        if (e.hasLocation()) {
            TextView map = Ui.button(getContext(), "在地图里看", 0xFF2A2A34,
                    0xFFFFFFFF, 9);
            map.setTextSize(12);
            map.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { h.openMap(e); }
            });
            bar.addView(map);
        }
        if (att != null && Save.isMedia(att.kind)) {
            // 单个附件也能直接存：点开大图 / 视频后，右上角「存相册」
            TextView save = Ui.button(getContext(), "存相册", 0xFF2A2A34,
                    0xFFFFFFFF, 9);
            save.setTextSize(12);
            save.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    h.needStorage(new Runnable() {
                        @Override public void run() {
                            Models.Att a = current == null ? att : current;
                            if (!Save.isMedia(a.kind)) { h.toast("这个不是照片或视频"); return; }
                            File f = h.store.file(a.path);
                            boolean ok = f != null && Save.one(getContext(), f, a.kind);
                            h.toast(ok ? "已存到相册" : "保存失败 · 检查存储权限");
                        }
                    });
                }
            });
            bar.addView(save);
        }
        root.addView(bar);

        stage = new FrameLayout(getContext());
        stage.setBackgroundColor(DARK);
        LinearLayout.LayoutParams sp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        sp.weight = 1;
        root.addView(stage, sp);

        LinearLayout bottom = Ui.column(getContext());
        bottom.setPadding(Ui.dp(getContext(), 18), Ui.dp(getContext(), 12),
                Ui.dp(getContext(), 18), Ui.dp(getContext(), 22));
        if (e.text != null && !Rich.strip(e.text).trim().isEmpty()) {
            TextView t = Ui.tv(getContext(), "", 14, 0xFFE8E6F0, false);
            t.setText(Rich.parse(e.text));
            bottom.addView(t);
        }
        if (e.hasLocation()) {
            TextView l = Ui.tv(getContext(), "⌖ " + Fmt.location(e), 12, 0xFF8E8C9C, false);
            l.setPadding(0, Ui.dp(getContext(), 6), 0, 0);
            bottom.addView(l);
        }
        TextView tip = Ui.label(getContext(), "默认定稿 · 作者可授权修改，长按记录可管理");
        tip.setPadding(0, Ui.dp(getContext(), 8), 0, 0);
        bottom.addView(tip);
        root.addView(bottom);

        addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        show(att);
    }

    private void show(final Models.Att a) {
        stage.removeAllViews();
        releaseVideo();
        current = a;
        if (a == null) return;
        File f = h.store.file(a.path);
        final String path = f == null ? "" : f.getAbsolutePath();

        if (Models.VIDEO.equals(a.kind) || Models.LIVE_VIDEO.equals(a.kind)) {
            showVideo(path);
            return;
        }
        if (Models.AUDIO.equals(a.kind)) {
            showAudio(a, path);
            return;
        }
        // 图片 / 实况静图
        ImageView iv = new ImageView(getContext());
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap b = bigImage(path);
        iv.setImageBitmap(b);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        stage.addView(iv, p);

        final Models.Att live = Models.LIVE_STILL.equals(a.kind)
                ? TimelinePage.findLiveVideo(e, a) : null;
        if (live != null) {
            TextView play = Ui.button(getContext(), "▶  播放实况", Ui.LIVE,
                    0xFFFFFFFF, 22);
            play.setTextSize(14);
            play.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 11),
                    Ui.dp(getContext(), 20), Ui.dp(getContext(), 11));
            play.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { show(live); }
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = Ui.dp(getContext(), 24);
            stage.addView(play, lp);
        }
    }

    private void showVideo(String path) {
        video = new VideoView(getContext());
        MediaController mc = new MediaController(getContext());
        video.setMediaController(mc);
        mc.setAnchorView(video);
        video.setVideoPath(path);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        stage.addView(video, p);
        video.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(android.media.MediaPlayer mp) { video.start(); }
        });
        TextView hint = Ui.tv(getContext(), "轻点画面可显示播放控制", 12, 0xFF8E8C9C, false);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hp.bottomMargin = Ui.dp(getContext(), 20);
        stage.addView(hint, hp);
    }

    private void showAudio(final Models.Att a, final String path) {
        LinearLayout box = Ui.column(getContext());
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        final TextView play = Ui.tv(getContext(), "▶", 42, Ui.ACCENT, true);
        play.setGravity(Gravity.CENTER);
        play.setBackground(Ui.round(0xFF242430, 44, getContext()));
        LinearLayout.LayoutParams pp = Ui.lp(Ui.dp(getContext(), 88), Ui.dp(getContext(), 88));
        pp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(play, pp);
        wave = new WaveView(getContext());
        wave.setPath(path);
        wave.setColor(Ui.ACCENT);
        LinearLayout.LayoutParams wp = Ui.lp(Ui.dp(getContext(), 260),
                Ui.dp(getContext(), 54));
        wp.setMargins(0, Ui.dp(getContext(), 26), 0, 0);
        box.addView(wave, wp);
        TextView dur = Ui.tv(getContext(), Fmt.duration(a.durationMs), 13, 0xFF8E8C9C, false);
        dur.setPadding(0, Ui.dp(getContext(), 10), 0, 0);
        box.addView(dur);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        stage.addView(box, bp);

        View.OnClickListener toggle = new View.OnClickListener() {
            @Override public void onClick(View v) {
                Audio.toggle(path, new Runnable() {
                    @Override public void run() {
                        play.setText("▶");
                        if (wave != null) wave.setProgress(0);
                    }
                });
                startProgress(play, path);
            }
        };
        play.setOnClickListener(toggle);
        stage.setOnClickListener(toggle);
    }

    private void startProgress(final TextView play, final String path) {
        if (progress != null) tick.removeCallbacks(progress);
        progress = new Runnable() {
            @Override public void run() {
                if (Audio.isPlaying(path)) {
                    int d = Audio.duration();
                    if (wave != null) wave.setProgress(d > 0 ? (float) Audio.position() / d : 0);
                    play.setText("■");
                    tick.postDelayed(this, 100);
                } else play.setText("▶");
            }
        };
        tick.post(progress);
    }

    private Bitmap bigImage(String path) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) > 1400 && sample < 16)
                sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            o2.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(path, o2);
        } catch (Exception ex) {
            return null;
        }
    }

    private void releaseVideo() {
        if (video != null) {
            try { video.stopPlayback(); } catch (Exception ignored) {}
            video = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (progress != null) tick.removeCallbacks(progress);
        releaseVideo();
        Audio.stop();
        super.onDetachedFromWindow();
    }
}
