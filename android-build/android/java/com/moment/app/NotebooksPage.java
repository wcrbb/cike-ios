package com.moment.app;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** 「本子」只用来分类，里面是只往后追加的时间轴。 */
public class NotebooksPage extends LinearLayout {

    private final MainActivity h;

    public NotebooksPage(MainActivity a) {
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
        TextView add = Ui.button(getContext(), "+ 新建", Ui.ACCENT, 0xFFFFFFFF, 9);
        add.setTextSize(13);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askNew(); }
        });
        addView(Ui.toolbar(getContext(), "菜单", back, add));

        LinearLayout body = Ui.column(getContext());
        body.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 10),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 24));

        body.addView(section("功能"));
        LinearLayout tools = group();
        // 固定顺序：我的资料 → 设置 → 暂弃箱。设备与同步不再单独占一行，
        // 设备管理收进「设置」的子页里。
        tools.addView(profileRow());
        tools.addView(Ui.line(getContext()));
        tools.addView(menuRow("设置", "设备管理、地点、同步、外观、备份、隐私",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.goSettings(); }
                }));
        tools.addView(Ui.line(getContext()));
        tools.addView(menuRow("暂弃箱", "已删除的记录，可恢复，也可彻底清空",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.goRecycle(); }
                }));
        body.addView(tools);

        body.addView(section("本子"));
        TextView hint = Ui.label(getContext(), "本子只是分类，里面的记录按时间往后追加，不能改写。");
        body.addView(hint);
        body.addView(Ui.space(getContext(), 12));

        List<Models.Notebook> nbs = h.db.notebooks();
        for (final Models.Notebook n : nbs) body.addView(item(n));

        TextView tip = Ui.label(getContext(), "长按本子可以重命名或删除（默认本子不能删）。");
        tip.setPadding(0, Ui.dp(getContext(), 16), 0, 0);
        body.addView(tip);
        LinearLayout.LayoutParams sp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        sp.weight = 1;
        addView(Ui.scroll(getContext(), body), sp);
    }

    private View section(String s) {
        TextView t = Ui.tv(getContext(), s, 12, Ui.ACCENT, true);
        t.setPadding(Ui.dp(getContext(), 4), Ui.dp(getContext(), 16),
                0, Ui.dp(getContext(), 8));
        return t;
    }

    private LinearLayout group() {
        LinearLayout l = Ui.column(getContext());
        l.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        return l;
    }

    /** 菜单第一行：自己上传的头像 + 名字，点进「我的资料」。 */
    private View profileRow() {
        LinearLayout r = Ui.row(getContext());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 14));
        String id = h.prefs.deviceId();
        String name = h.prefs.deviceName();
        int sz = Ui.dp(getContext(), 48);
        View av = Avatar.circle(getContext(), h.prefs.avatar(), id, name);
        LinearLayout.LayoutParams ap = Ui.lp(sz, sz);
        ap.setMargins(0, 0, Ui.dp(getContext(), 14), 0);
        r.addView(av, ap);

        LinearLayout col = Ui.column(getContext());
        col.addView(Ui.tv(getContext(), name, 16, Ui.INK, true));
        TextView sub = Ui.label(getContext(), "我的资料 · " + (h.prefs.avatar().isEmpty()
                ? "还没上传头像，点这里自己传" : "点这里换头像 / 改名"));
        sub.setPadding(0, Ui.dp(getContext(), 4), 0, 0);
        col.addView(sub);
        LinearLayout.LayoutParams cp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.weight = 1;
        r.addView(col, cp);
        r.addView(Ui.tv(getContext(), "›", 20, Ui.ACCENT, true));

        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.goProfile(); }
        });
        r.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        return r;
    }

    private View menuRow(String title, String sub, View.OnClickListener click) {
        LinearLayout r = Ui.column(getContext());
        r.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 13),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 13));
        r.addView(Ui.tv(getContext(), title, 15, Ui.INK, true));
        TextView s = Ui.label(getContext(), sub);
        s.setPadding(0, Ui.dp(getContext(), 3), 0, 0);
        r.addView(s);
        r.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        r.setOnClickListener(click);
        return r;
    }

    private View item(final Models.Notebook n) {
        final boolean current = n.id.equals(h.prefs.notebook());
        LinearLayout l = Ui.row(getContext());
        l.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        l.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 12), Ui.dp(getContext(), 14));
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, Ui.dp(getContext(), 9));
        l.setLayoutParams(lp);

        LinearLayout texts = Ui.column(getContext());
        texts.addView(Ui.tv(getContext(), n.name, 16, Ui.INK, true));
        int cnt = h.db.entries(n.id, 10000).size();
        texts.addView(Ui.label(getContext(), cnt + " 条记录"));
        LinearLayout.LayoutParams p = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.weight = 1;
        l.addView(texts, p);
        if (current) {
            TextView mark = Ui.button(getContext(), "当前", Ui.ACCENT_SOFT, Ui.ACCENT, 9);
            mark.setTextSize(12);
            l.addView(mark);
        }
        l.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                h.prefs.notebook(n.id);
                h.goTimeline();
            }
        });
        l.setOnLongClickListener(new OnLongClickListener() {
            @Override public boolean onLongClick(View v) { askEdit(n); return true; }
        });
        return l;
    }

    private void askNew() {
        final EditText et = new EditText(getContext());
        et.setHint("给这个本子起个名字");
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("新建本子")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("创建", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String name = et.getText().toString().trim();
                        if (name.isEmpty()) { h.toast("名字不能为空"); return; }
                        Models.Notebook n = new Models.Notebook();
                        n.id = Models.uuid();
                        n.name = name;
                        n.createdAt = System.currentTimeMillis();
                        n.deleted = 0;
                        h.db.addNotebook(n);
                        h.prefs.notebook(n.id);
                        Sync.get().kick(true);
                        LiveBackup.trigger(getContext());
                        h.goTimeline();
                    }
                }).show();
    }

    private void askEdit(final Models.Notebook n) {
        boolean isDefault = Db.DEFAULT_NOTEBOOK.equals(n.id);
        CharSequence[] items = isDefault
                ? new CharSequence[]{"重命名"}
                : new CharSequence[]{"重命名", "删除本子"};
        Dlg.list(getContext(), n.name, items, new Dlg.OnPick() {
            @Override public void onPick(int which) {
                if (which == 0) askRename(n);
                else askDelete(n);
            }
        });
    }

    private void askRename(final Models.Notebook n) {
        final EditText et = new EditText(getContext());
        et.setText(n.name);
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("重命名")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String s = et.getText().toString().trim();
                        if (!s.isEmpty()) {
                            h.db.renameNotebook(n.id, s);
                            Sync.get().kick(true);
                            LiveBackup.trigger(getContext());
                        }
                        h.goNotebooks();
                    }
                }).show();
    }

    private void askDelete(final Models.Notebook n) {
        new AlertDialog.Builder(getContext())
                .setTitle("删除本子「" + n.name + "」？")
                .setMessage("本子会被隐藏，里面的记录仍保留在数据库和备份里，不会被抹掉。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        h.db.deleteNotebook(n.id);
                        if (n.id.equals(h.prefs.notebook()))
                            h.prefs.notebook(Db.DEFAULT_NOTEBOOK);
                        Sync.get().kick(true);
                        LiveBackup.trigger(getContext());
                        h.goNotebooks();
                    }
                }).show();
    }
}
