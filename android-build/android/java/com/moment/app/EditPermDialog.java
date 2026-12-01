package com.moment.app;

import android.app.AlertDialog;
import android.content.Context;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/** 单条记录的「可修改」授权：默认全关；可指定设备，也可在「全部可看」时开放给全群。 */
public final class EditPermDialog {

    public interface Pick { void onPick(String editableTo, boolean editAll); }

    public static void show(final Context c, final List<Models.Device> others,
                            final String curEditable, final boolean curAll,
                            final boolean allowAll, final Pick cb) {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = Dlg.box(c);

        body.addView(Dlg.item(c, "谁都不可以修改", "回到默认：发布即定稿，只有作者自己能改",
                curEditable.isEmpty() && !curAll, new Runnable() {
                    @Override public void run() {
                        dismiss(holder);
                        cb.onPick("", false);
                    }
                }));

        body.addView(Dlg.item(c, "指定设备可修改", "多选设备，只有选中的能改",
                !curEditable.isEmpty(), new Runnable() {
                    @Override public void run() {
                        dismiss(holder);
                        choose(c, others, curEditable, cb);
                    }
                }));

        if (allowAll) {
            body.addView(Dlg.item(c,
                    curAll ? "✓  群内所有设备都可修改" : "○  群内所有设备都可修改",
                    curAll ? "点一下收回：别人立刻改不动" : "仅在这条是「全部可看」时生效",
                    curAll, new Runnable() {
                        @Override public void run() {
                            dismiss(holder);
                            cb.onPick("", !curAll);
                        }
                    }));
        }

        LinearLayout bar = Ui.row(c);
        bar.addView(Dlg.action(c, "取消", false, 1f, new Runnable() {
            @Override public void run() { dismiss(holder); }
        }));
        LinearLayout.LayoutParams bp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(c, 10);
        body.addView(bar, bp);
        holder[0] = Dlg.show(c, "谁可以修改这一条", body);
    }

    private static void choose(final Context c, final List<Models.Device> others,
                               final String curEditable, final Pick cb) {
        if (others == null || others.isEmpty()) {
            final AlertDialog[] holder = new AlertDialog[1];
            LinearLayout body = Dlg.box(c);
            body.addView(Ui.label(c, "名册里还没有其它设备，先去「设置 → 设备管理」添加。"));
            LinearLayout bar = Ui.row(c);
            bar.addView(Dlg.action(c, "知道了", true, 1f, new Runnable() {
                @Override public void run() { dismiss(holder); }
            }));
            body.addView(bar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            holder[0] = Dlg.show(c, "指定设备可修改", body);
            return;
        }
        final ArrayList<Models.Device> list = new ArrayList<>(others);
        CharSequence[] names = new CharSequence[list.size()];
        final boolean[] checked = new boolean[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Models.Device d = list.get(i);
            names[i] = d.name + (d.fingerprint == null || d.fingerprint.isEmpty()
                    ? "" : "   " + d.fingerprint);
            checked[i] = ("," + curEditable + ",").contains("," + d.id + ",");
        }
        Dlg.multi(c, "选中的设备可以修改", names, checked, new Dlg.OnMulti() {
            @Override public void onDone(boolean[] on) {
                ArrayList<String> ids = new ArrayList<>();
                for (int i = 0; i < list.size(); i++) if (on[i]) ids.add(list.get(i).id);
                cb.onPick(android.text.TextUtils.join(",", ids), false);
            }
        });
    }

    private static void dismiss(AlertDialog[] holder) {
        if (holder[0] != null) holder[0].dismiss();
    }

    private EditPermDialog() {}
}
