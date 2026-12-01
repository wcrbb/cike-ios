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

        body().addView(section("NAS / 云端服务器（可选）"));
        LinearLayout gNas = group();
        gNas.addView(switchRow("启用 NAS / 服务器同步", h.prefs.relayEnabled(),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        boolean next = !h.prefs.relayEnabled();
                        if (next && h.prefs.relayUrl().isEmpty()) {
                            h.toast("请先填写 NAS 或服务器地址");
                            relayUrlDialog(true);
                            return;
                        }
                        h.prefs.relayEnabled(next);
                        if (next) h.syncNow();
                        h.toast(next ? "NAS / 服务器同步已开启" : "NAS / 服务器同步已关闭");
                        h.goSyncSettings();
                    }
                }));
        gNas.addView(Ui.line(getContext()));
        String curUrl = h.prefs.relayUrl();
        gNas.addView(row("NAS / 服务器地址",
                curUrl.isEmpty() ? "未填写 · 例如 192.168.1.88:47833 或 https://域名" : curUrl,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { relayUrlDialog(false); }
                }));
        gNas.addView(Ui.line(getContext()));
        String curTok = h.prefs.relayToken();
        gNas.addView(row("访问口令（可选）",
                curTok.isEmpty() ? "未设置 · 若服务端配置了口令则在此填入" : "已设置（" + curTok.length() + " 位）",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { relayTokenDialog(); }
                }));
        gNas.addView(Ui.line(getContext()));
        gNas.addView(row("测试服务器连接",
                "检查地址和口令是否接通，并立即触发一次同步",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { testRelayNow(); }
                }));
        gNas.addView(Ui.line(getContext()));
        gNas.addView(note("家里有 NAS 或云服务器时可填入此接口：即便几台手机不同时亮屏或不在同一局域网，"
                + "也能通过 NAS 自动中转对齐全部设备名册、本子与记录。未开启时默认走纯局域网同步。"));
        body().addView(gNas);
    }

    private void relayUrlDialog(final boolean autoEnable) {
        final EditText et = new EditText(getContext());
        et.setHint("例如 192.168.1.88:47833 或 https://nas.example.com");
        et.setText(h.prefs.relayUrl());
        et.setSingleLine(true);
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("NAS / 服务器地址")
                .setMessage("填入运行 moment_server.py 或 Docker 镜像的 NAS / 服务器地址与端口。")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String u = et.getText().toString().trim();
                        h.prefs.relayUrl(u);
                        if (u.isEmpty()) h.prefs.relayEnabled(false);
                        else if (autoEnable) h.prefs.relayEnabled(true);
                        if (h.prefs.relayEnabled()) h.syncNow();
                        h.toast(u.isEmpty() ? "已清空服务器地址" : "服务器地址已保存");
                        h.goSyncSettings();
                    }
                }).show();
    }

    private void relayTokenDialog() {
        final EditText et = new EditText(getContext());
        et.setHint("留空表示无口令");
        et.setText(h.prefs.relayToken());
        et.setSingleLine(true);
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("服务器访问口令")
                .setMessage("如果启动服务端时加了 --token 口令，请填同一串字符；没设口令则留空。")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        h.prefs.relayToken(et.getText().toString().trim());
                        h.toast("访问口令已保存");
                        h.goSyncSettings();
                    }
                }).show();
    }

    private void testRelayNow() {
        final String u = h.prefs.relayUrl();
        if (u.isEmpty()) {
            h.toast("请先填写 NAS / 服务器地址");
            relayUrlDialog(true);
            return;
        }
        h.toast("正在测试连接…");
        RelaySync.testConnection(u, h.prefs.relayToken(), new RelaySync.Callback() {
            @Override public void done(final boolean ok, final String msg) {
                tick.post(new Runnable() {
                    @Override public void run() {
                        h.toast(msg);
                        if (ok && h.prefs.relayEnabled()) h.syncNow();
                        updateState();
                    }
                });
            }
        });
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
