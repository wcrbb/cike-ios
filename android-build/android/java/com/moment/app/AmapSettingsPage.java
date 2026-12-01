package com.moment.app;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 设置 → 高德地点服务：填写/查看 API Key、测试连接、位置说明。 */
public class AmapSettingsPage extends SubPage {

    private TextView keySub;

    public AmapSettingsPage(MainActivity a) {
        super(a, "高德地点服务");
        build();
    }

    private void build() {
        body().addView(section("API Key"));
        LinearLayout g = group();
        g.addView(keyRow());
        g.addView(Ui.line(getContext()));
        g.addView(row("测试连接", "探一次高德逆地理编码，看 Key 能不能用（不消耗你的记录）",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { testKey(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(note("位置只显示具体地点名字，界面上不会出现经纬度或误差。"
                + "坐标仍存在底层，用来在地图里打开。没填 Key 也能照常发布，"
                + "地点显示「点一下命名」。\n"
                + "Key 不进备份包、不写日志；每台设备可以自己填，"
                + "配对时本机没填就自动用主手机那个。"));
        body().addView(g);
    }

    private View keyRow() {
        LinearLayout r = Ui.column(getContext());
        r.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 12),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 12));
        r.addView(Ui.tv(getContext(), "高德 Web 服务 Key", 15, Ui.INK, false));
        keySub = Ui.label(getContext(), "");
        r.addView(keySub);
        refreshKeySub();
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askKey(); }
        });
        r.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        return r;
    }

    private void refreshKeySub() {
        if (keySub == null) return;
        String k = h.prefs.amapKey();
        keySub.setText(k.isEmpty()
                ? "未填 · 点这里填写，或配对时自动用主手机那个"
                : "已填 · " + mask(k) + " · 点这里查看 / 修改");
    }

    private String mask(String k) {
        if (k.length() <= 8) return "••••••••";
        return k.substring(0, 4) + "••••••••" + k.substring(k.length() - 4);
    }

    private void askKey() {
        final EditText et = new EditText(getContext());
        et.setText(h.prefs.amapKey());
        et.setHint("粘贴高德控制台「Web服务」类型的 Key");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 16),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 16));
        final boolean[] shown = {false};

        LinearLayout wrap = Ui.column(getContext());
        wrap.addView(et);
        TextView eye = Ui.tv(getContext(), "👁  点一下显示 Key", 13, Ui.ACCENT, true);
        eye.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 6),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 10));
        eye.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                shown[0] = !shown[0];
                if (shown[0]) {
                    et.setInputType(InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                    eye.setText("👁  点一下隐藏 Key");
                } else {
                    et.setInputType(InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_VARIATION_PASSWORD
                            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                    eye.setText("👁  点一下显示 Key");
                }
                et.setSelection(et.getText().length());
            }
        });
        wrap.addView(eye);

        new AlertDialog.Builder(getContext())
                .setTitle("高德 Web 服务 Key")
                .setMessage("默认隐藏，点小眼睛直接看明文。每台设备都能自己填；"
                        + "配对时本机没填就自动用主手机那个。")
                .setView(wrap)
                .setNegativeButton("取消", null)
                .setNeutralButton("清空", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        h.prefs.amapKey("");
                        refreshKeySub();
                        h.toast("已清空 Key");
                    }
                })
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String k = et.getText().toString().trim();
                        h.prefs.amapKey(k);
                        refreshKeySub();
                        h.toast(k.isEmpty() ? "已清空 Key" : "已保存 Key");
                        GeoTasks.forceRetry(getContext());
                        h.broadcastKey(k);
                    }
                }).show();
    }

    private void testKey() {
        String key = h.prefs.amapKey();
        if (key.isEmpty()) { h.toast("先在这里填 Key，再测试"); askKey(); return; }
        h.toast("正在测试连接…");
        Geo.testKey(key, new Geo.Callback() {
            @Override public void done(String r) {
                if (r == null) h.toast("连不上高德，检查网络或 WiFi 是否允许联网");
                else if ("OK".equals(r)) {
                    h.toast("Key 可用，地点名字能自动解析了");
                    GeoTasks.forceRetry(getContext());
                } else h.toast("测试失败：" + r.substring(4));
            }
        });
    }
}
