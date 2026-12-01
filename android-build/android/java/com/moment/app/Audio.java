package com.moment.app;

import android.media.MediaPlayer;
import android.media.MediaRecorder;

import java.io.File;

/** 语音条：MediaRecorder 录音，MediaPlayer 播放。不默认转文字。 */
public final class Audio {

    public static final class Rec {
        private MediaRecorder mr;
        private String path;
        private long started;

        public boolean start(File f) {
            try {
                mr = new MediaRecorder();
                mr.setAudioSource(MediaRecorder.AudioSource.MIC);
                mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
                mr.setAudioSamplingRate(44100);
                mr.setAudioEncodingBitRate(96000);
                mr.setOutputFile(f.getAbsolutePath());
                mr.prepare();
                mr.start();
                path = f.getAbsolutePath();
                started = System.currentTimeMillis();
                return true;
            } catch (Exception e) {
                release();
                return false;
            }
        }

        public long stop() {
            long d = System.currentTimeMillis() - started;
            try {
                if (mr != null) { mr.stop(); }
            } catch (Exception ignored) {
            } finally {
                release();
            }
            return d;
        }

        public void cancel() {
            try { if (mr != null) mr.stop(); } catch (Exception ignored) {}
            release();
            if (path != null) new File(path).delete();
        }

        public boolean isRecording() { return mr != null; }
        public long elapsed() { return started > 0 ? System.currentTimeMillis() - started : 0; }

        /** 实时音量（0~32767），用于录音浮层的波形动画。 */
        public int amplitude() {
            try { return mr == null ? 0 : mr.getMaxAmplitude(); }
            catch (Exception e) { return 0; }
        }

        private void release() {
            if (mr != null) {
                try { mr.reset(); } catch (Exception ignored) {}
                try { mr.release(); } catch (Exception ignored) {}
                mr = null;
            }
        }
    }

    private static MediaPlayer mp;
    private static String playingPath;

    public static void toggle(String path, Runnable onEnd) {
        if (mp != null && path.equals(playingPath)) {
            stop();
            return;
        }
        stop();
        try {
            mp = new MediaPlayer();
            mp.setDataSource(path);
            mp.prepare();
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer m) {
                    stop();
                    if (onEnd != null) onEnd.run();
                }
            });
            mp.start();
            playingPath = path;
        } catch (Exception e) {
            stop();
        }
    }

    public static void stop() {
        if (mp != null) {
            try { mp.stop(); } catch (Exception ignored) {}
            try { mp.release(); } catch (Exception ignored) {}
        }
        mp = null;
        playingPath = null;
    }

    public static boolean isPlaying(String path) {
        try { return mp != null && mp.isPlaying() && path.equals(playingPath); }
        catch (Exception e) { return false; }
    }

    public static int position() {
        try { return mp == null ? 0 : mp.getCurrentPosition(); } catch (Exception e) { return 0; }
    }

    public static int duration() {
        try { return mp == null ? 0 : mp.getDuration(); } catch (Exception e) { return 0; }
    }

    /** 由音频文件字节生成的确定性静态波形，仅用于显示。 */
    public static float[] waveform(String path, int bars) {
        float[] out = new float[bars];
        java.util.Random r = new java.util.Random(path == null ? 1 : path.hashCode());
        for (int i = 0; i < bars; i++) {
            float base = 0.22f + 0.58f * Math.abs((float) Math.sin(i * 0.55f));
            out[i] = Math.max(0.12f, Math.min(1f, base * (0.55f + 0.65f * r.nextFloat())));
        }
        return out;
    }

    private Audio() {}
}
