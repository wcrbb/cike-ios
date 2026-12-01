package com.moment.app;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

/** 设置 → 隐私：应用锁 PIN、定期提醒导出备份。 */
public class PrivacyPage extends SubPage {

    public PrivacyPage(MainActivity a) {
        super(a, "隐私");
        body().addView(section("本机隐私"));
        LinearLayout g = group();
        g.addView(row("应用锁（PIN）", h.prefs.locked()
                        ? "已开启 · 退到后台后再打开就需输入 PIN"
                        : "未开启 · 每台设备各设各的，不参与同步",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { togglePin(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(switchRow("定期提醒导出备份", h.prefs.remindExport(),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        h.prefs.remindExport(!h.prefs.remindExport());
                        h.goPrivacy();
                    }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(note("PIN 只存在这台设备上，不参与备份、不参与同步。"
                + "换设备后需要各自重新设置，互不影响。"));
        body().addView(g);
    }

    private void togglePin() {
        if (h.prefs.locked()) askVerify();
        else askNewPin();
    }

    private EditText pinInput(String hint) {
        EditText et = new EditText(getContext());
        et.setHint(hint);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 16),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 16));
        return et;
    }

    private void askNewPin() {
        final EditText et = pinInput("输入 4 位数字");
        new AlertDialog.Builder(getContext())
                .setTitle("设置应用锁")
                .setMessage("PIN 只存在这台设备上，不参与备份、不参与同步。"
                        + "换设备后需要各自重新设置，互不影响。")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("开启", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String s = et.getText().toString().trim();
                        if (s.length() != 4) { h.toast("请输入 4 位数字"); return; }
                        h.prefs.pin(s);
                        h.toast("应用锁已开启");
                        h.goPrivacy();
                    }
                }).show();
    }

    private void askVerify() {
        final EditText et = pinInput("输入当前 PIN 以关闭");
        new AlertDialog.Builder(getContext())
                .setTitle("关闭应用锁")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("关闭", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        if (!et.getText().toString().trim().equals(h.prefs.pin())) {
                            h.toast("PIN 不对");
                            return;
                        }
                        h.prefs.pin("");
                        h.toast("应用锁已关闭");
                        h.goPrivacy();
                    }
                }).show();
    }
}
