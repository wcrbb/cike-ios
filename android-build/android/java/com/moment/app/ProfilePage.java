package com.moment.app;

import android.app.AlertDialog;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 我的资料：每一台设备都由使用它的人自己上传头像、自己改名。
 * 主手机也只能改自己这台，没有「替别人设头像」的入口；资料随名册同步给其它设备。
 */
public class ProfilePage extends LinearLayout {

    private final MainActivity h;
    private LinearLayout hero;

    public ProfilePage(MainActivity a) {
        super(a);
        h = a;
        setOrientation(VERTICAL);
        setBackgroundColor(Ui.BG);
        build();
    }

    private void build() {
        TextView back = Ui.iconButton(getContext(), "‹");
        back.setTextSize(24);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.goBackOne(); }
        });
        addView(Ui.toolbar(getContext(), "我的资料", back));

        LinearLayout body = Ui.column(getContext());
        body.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 40));

        body.addView(section("这台设备的头像和名字"));
        LinearLayout g = group();
        hero = Ui.row(getContext());
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 18),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 18));
        fillHero();
        hero.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { avatarDialog(); }
        });
        g.addView(hero);
        g.addView(Ui.line(getContext()));
        g.addView(row("更换头像", "从系统图库选一张，或直接用相机拍一张",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { avatarDialog(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(row("本机设备名", h.prefs.deviceName() + " · 点一下改名",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { renameDialog(); }
                }));
        if (!h.prefs.avatar().isEmpty()) {
            g.addView(Ui.line(getContext()));
            g.addView(row("恢复默认头像", "清掉自己上传的图，回到名字首字的彩色圆",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            h.prefs.avatar("");
                            h.profileChanged();
                            h.toast("已恢复默认头像");
                            rebuild();
                        }
                    }));
        }
        body.addView(g);

        body.addView(section("每个人改自己的"));
        LinearLayout g2 = group();
        TextView tip = Ui.label(getContext(),
                "头像和名字都是「谁用这台设备，谁自己设」：主手机管不了、别人也改不了你的。\n\n"
                        + "在这一页换好，同一 WiFi 下其它设备下拉刷新（或等自动同步）就能看到；"
                        + "你以前写过的记录，头上的头像和名字也会一起跟着变，不用重新发布。\n\n"
                        + "没设头像时显示的是名字首字配一个固定颜色，那只是临时占位，不是给你定死的图。\n\n"
                        + "换手机时导出完整备份，会把自己设的头像和名字一起带过去；"
                        + "PIN、高德 Key、设备密钥仍然各自独立，不进备份。");
        tip.setLineSpacing(Ui.dp(getContext(), 4), 1f);
        tip.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 16));
        g2.addView(tip);
        body.addView(g2);

        body.addView(section("这台设备"));
        LinearLayout g3 = group();
        Models.Device d = h.db.device(h.prefs.deviceId());
        g3.addView(row("机型", android.os.Build.MODEL, null));
        g3.addView(Ui.line(getContext()));
        g3.addView(row("身份", h.prefs.isAdmin() ? "主手机" : "普通设备", null));
        g3.addView(Ui.line(getContext()));
        g3.addView(row("加入时间", d == null || d.joinedAt <= 0
                ? "本机" : Fmt.full(d.joinedAt), null));
        body.addView(g3);

        LinearLayout.LayoutParams sp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        sp.weight = 1;
        addView(Ui.scroll(getContext(), body), sp);
    }

    /** 大头像 + 当前名字，点整块都能换图。 */
    private void fillHero() {
        hero.removeAllViews();
        String id = h.prefs.deviceId();
        View av = Avatar.circle(getContext(), h.prefs.avatar(), id, h.prefs.deviceName());
        int sz = Ui.dp(getContext(), 72);
        LinearLayout.LayoutParams ap = Ui.lp(sz, sz);
        ap.setMargins(0, 0, Ui.dp(getContext(), 16), 0);
        hero.addView(av, ap);

        LinearLayout col = Ui.column(getContext());
        col.addView(Ui.tv(getContext(), h.prefs.deviceName(), 18, Ui.INK, true));
        TextView sub = Ui.label(getContext(), h.prefs.avatar().isEmpty()
                ? "还没上传头像 · 点一下从相册选" : "头像已设 · 点一下更换");
        sub.setPadding(0, Ui.dp(getContext(), 5), 0, 0);
        col.addView(sub);
        TextView edit = Ui.tv(getContext(), "只有这台设备能改", 12, Ui.ACCENT, true);
        edit.setPadding(0, Ui.dp(getContext(), 6), 0, 0);
        col.addView(edit);
        LinearLayout.LayoutParams cp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.weight = 1;
        hero.addView(col, cp);
        hero.setBackground(Ui.round(Ui.CARD, 14, getContext()));
    }

    private void rebuild() { h.goProfile(); }

    // ---------- 头像：相册 / 拍照 / 恢复默认 ----------

    private void avatarDialog() {
        final boolean set = !h.prefs.avatar().isEmpty();
        CharSequence[] items = set
                ? new CharSequence[]{"从系统图库选一张", "拍一张当头像", "恢复默认头像", "取消"}
                : new CharSequence[]{"从系统图库选一张", "拍一张当头像", "取消"};
        Dlg.list(getContext(), "更换我的头像", items, new Dlg.OnPick() {
            @Override public void onPick(int w) {
                if (w == 0) pickAvatar();
                else if (w == 1) shootAvatar();
                else if (w == 2 && set) clearAvatar();
            }
        });
    }

    private final MainActivity.PickSink sink = new MainActivity.PickSink() {
        @Override public void onPicked(int code, List<Uri> uris) {
            if (uris == null || uris.isEmpty()) return;
            Uri u = uris.get(0);
            String mime = getContext().getContentResolver().getType(u);
            if (mime != null && mime.startsWith("video")) {
                h.toast("头像请选一张图片");
                return;
            }
            String b64 = Avatar.fromUri(getContext(), u);
            if (b64.isEmpty()) {
                h.toast("这张图读不出来，换一张试试");
                return;
            }
            h.prefs.avatar(b64);
            h.profileChanged();
            h.toast("头像已换好 · 其它设备刷新即可看到");
            rebuild();
        }
    };

    private void pickAvatar() {
        h.pick("image/*", MainActivity.PICK_AVATAR, sink);
    }

    private void shootAvatar() {
        h.capture(false, sink);
    }

    private void clearAvatar() {
        h.prefs.avatar("");
        h.profileChanged();
        h.toast("已恢复默认头像");
        rebuild();
    }

    // ---------- 改名 ----------

    private void renameDialog() {
        final EditText et = new EditText(getContext());
        et.setText(h.prefs.deviceName());
        et.setHint("这台设备显示的名字");
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("本机设备名")
                .setMessage("只改这台设备自己的名字，别人记录里显示的名字也会跟着变。")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        h.prefs.deviceName(et.getText().toString());
                        h.profileChanged();
                        h.toast("名字已改 · 其它设备刷新即可看到");
                        rebuild();
                    }
                }).show();
    }

    // ---------- 小工具 ----------

    private View section(String s) {
        TextView t = Ui.tv(getContext(), s, 12, Ui.ACCENT, true);
        t.setPadding(Ui.dp(getContext(), 4), Ui.dp(getContext(), 18),
                0, Ui.dp(getContext(), 8));
        return t;
    }

    private LinearLayout group() {
        LinearLayout l = Ui.column(getContext());
        l.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        return l;
    }

    private View row(String title, String sub, View.OnClickListener click) {
        LinearLayout r = Ui.column(getContext());
        r.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 12),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 12));
        r.addView(Ui.tv(getContext(), title, 15, Ui.INK, false));
        if (sub != null && !sub.isEmpty()) {
            TextView s = Ui.label(getContext(), sub);
            s.setPadding(0, Ui.dp(getContext(), 3), 0, 0);
            r.addView(s);
        }
        if (click != null) {
            r.setOnClickListener(click);
            r.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        }
        return r;
    }
}
