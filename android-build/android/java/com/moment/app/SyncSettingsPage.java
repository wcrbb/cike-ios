package com.moment.app;

import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 设置 → 设备同步：同步状态、立即同步、自动同步开关与间隔。 */
public class SyncSettingsPage extends SubPage {

    private final Handler tick = new Handler(Looper.getMainLooper());
    private Runnable poll;
    private TextView stateText;

    public SyncSettingsPage(MainActivity a) {
        super(a, "设备同步");
        build();
        startPolling();
    }

    private void build() {
        body().addView(section("同步状态"));
        LinearLayout g0 = group();
        stateText = Ui.tv(getContext(), "", 13, Ui.INK, false);
        stateText.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 14));
        g0.addView(stateText);
        updateState();
        body().addView(g0);

        body().addView(section("自动同步"));
        LinearLayout g = group();
        g.addView(switchRow("自动同步", h.prefs.autoSync(), new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !h.prefs.autoSync();
                h.prefs.autoSync(on);
                h.syncReconfig();
                if (on) h.startSync();
                h.toast(on ? "自动同步已开启" : "自动同步已关闭");
                h.goSyncSettings();
            }
        }));
        g.addView(Ui.line(getContext()));
        g.addView(row("自动同步间隔",
                "每 " + Prefs.intervalLabel(h.prefs.syncIntervalMs())
                        + " 一次 · 点一下可设 5 秒 ~ 24 小时",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { intervalDialog(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(row("立即同步", "自动同步是主路；这只是手动再确认一次，不点也会自动对齐",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        h.syncNow();
                        h.toast("已发起一次同步");
                        updateState();
                    }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(note("打开软件会立即同步一次；在时间轴下拉刷新也会立刻同步。"
                + "间隔越短越费电，也会更频繁占用同一 WiFi。"
                + "设备管理里的主手机、添加设备、设备明细不在这里。"));
        body().addView(g);
    }

    private void updateState() {
        if (stateText == null) return;
        Prefs p = h.prefs;
        long last = p.lastSyncAt();
        String wifi = Sync.get().onWifi(getContext()) ? "已连 WiFi" : "未连 WiFi";
        stateText.setText(p.syncState() + "\n" + wifi + " · 上次对齐 "
                + (last == 0 ? "还没有过" : Fmt.full(last))
                + " · 已发现 " + Sync.get().discovered().size() + " 台设备");
    }

    private void startPolling() {
        stopPolling();
        poll = new Runnable() {
            @Override public void run() {
                updateState();
                tick.postDelayed(this, 1200);
            }
        };
        tick.postDelayed(poll, 1200);
    }

    private void stopPolling() {
        if (poll != null) tick.removeCallbacks(poll);
        poll = null;
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPolling();
        super.onDetachedFromWindow();
    }

    // ---------- 间隔：5 秒 ~ 24 小时，可手填 ----------

    private void intervalDialog() {
        final long[] preset = {5_000L, 15_000L, 30_000L, 60_000L, 300_000L,
                1_800_000L, 3_600_000L, 21_600_000L, 86_400_000L};
        CharSequence[] items = new CharSequence[preset.length + 1];
        for (int i = 0; i < preset.length; i++)
            items[i] = "每 " + Prefs.intervalLabel(preset[i]) + " 自动同步一次";
        items[preset.length] = "自定义（填秒数）…";
        Dlg.list(getContext(), "自动同步间隔", items, new Dlg.OnPick() {
            @Override public void onPick(int w) {
                if (w < preset.length) applyInterval(preset[w]);
                else customInterval();
            }
        });
    }

    private void applyInterval(long ms) {
        h.prefs.syncIntervalMs(ms);
        h.syncReconfig();
        h.toast("自动同步：每 " + Prefs.intervalLabel(h.prefs.syncIntervalMs()));
        h.goSyncSettings();
    }

    private void customInterval() {
        final EditText et = new EditText(getContext());
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setHint("秒数 5 ~ 86400");
        et.setText(String.valueOf(h.prefs.syncIntervalMs() / 1000L));
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("自定义间隔")
                .setMessage("填秒数：1 分钟填 60，1 小时填 3600，24 小时填 86400。\n"
                        + "间隔越短越费电，也会更频繁地占用同一 WiFi。")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        try {
                            long sec = Long.parseLong(et.getText().toString().trim());
                            applyInterval(sec * 1000L);
                        } catch (Exception e) {
                            h.toast("请填 5 ~ 86400 之间的数字");
                        }
                    }
                }).show();
    }
}
