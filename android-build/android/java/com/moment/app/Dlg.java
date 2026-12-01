package com.moment.app;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 自绘选项对话框。
 *
 * 联想拯救者平板（以及部分定制系统）上，AlertDialog 同时带 setMessage 和
 * setItems / setMultiChoiceItems 时，系统会把选项列表整个吞掉，只剩标题和说明，
 * 看起来就像「点了没反应」。这里全部改成 setView 自己画大按钮：
 * 每一项都是独立 View，高度足够、点击热区明确，不再依赖系统列表实现。
 */
public final class Dlg {

    public interface OnPick { void onPick(int which); }
    public interface OnMulti { void onDone(boolean[] checked); }

    public static LinearLayout box(Context c) {
        LinearLayout l = Ui.column(c);
        l.setBackgroundColor(Ui.CARD);
        l.setPadding(Ui.dp(c, 18), Ui.dp(c, 8), Ui.dp(c, 18), Ui.dp(c, 16));
        return l;
    }

    /** 一整条可点的大按钮，至少 60dp 高；selected 时打勾并高亮。 */
    public static View item(Context c, String title, String sub, boolean selected,
                            final Runnable action) {
        LinearLayout l = Ui.column(c);
        l.setBackground(Ui.outline(Ui.LINE, selected ? Ui.ACCENT_SOFT : Ui.CARD,
                12, Math.max(1, Ui.dp(c, 0.8f)), c));
        l.setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12));
        l.setMinimumHeight(Ui.dp(c, 60));
        l.setClickable(true);
        l.addView(Ui.tv(c, (selected ? "✓  " : "      ") + title, 16,
                selected ? Ui.ACCENT : Ui.INK, true));
        if (sub != null && !sub.isEmpty()) {
            TextView s = Ui.tv(c, sub, 12, Ui.MUTED, false);
            s.setPadding(Ui.dp(c, 33), Ui.dp(c, 2), 0, 0);
            l.addView(s);
        }
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(c, 9);
        l.setLayoutParams(lp);
        l.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { action.run(); }
        });
        return l;
    }

    /** 底部动作按钮（确定 / 取消 / 去添加设备）。weight 用于横向平分。 */
    public static TextView action(Context c, String text, boolean primary, float weight,
                                  final Runnable click) {
        TextView t = Ui.button(c, text, primary ? Ui.ACCENT : Ui.CARD,
                primary ? 0xFFFFFFFF : Ui.MUTED, 10);
        t.setTextSize(15);
        t.setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12));
        LinearLayout.LayoutParams lp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.weight = weight;
        lp.leftMargin = Ui.dp(c, 5);
        lp.rightMargin = Ui.dp(c, 5);
        t.setLayoutParams(lp);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { click.run(); }
        });
        return t;
    }

    public static AlertDialog show(Context c, String title, View body) {
        return new AlertDialog.Builder(c)
                .setTitle(title)
                .setView(body)
                .setCancelable(true)
                .show();
    }

    /** 单选列表：替代 setItems。 */
    public static void list(Context c, String title, final CharSequence[] items,
                            final OnPick cb) {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = box(c);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            body.addView(item(c, items[i].toString(), null, false, new Runnable() {
                @Override public void run() {
                    if (holder[0] != null) holder[0].dismiss();
                    cb.onPick(idx);
                }
            }));
        }
        holder[0] = show(c, title, body);
    }

    /** 多选列表：替代 setMultiChoiceItems，勾画在行里，不依赖系统 CheckBox。 */
    public static void multi(Context c, String title, final CharSequence[] items,
                             final boolean[] checked, final OnMulti cb) {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = box(c);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            final TextView row = Ui.tv(c, "", 15, Ui.INK, true);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinHeight(Ui.dp(c, 54));
            row.setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12));
            row.setClickable(true);
            LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(c, 9);
            row.setLayoutParams(lp);
            paintRow(c, row, items[i].toString(), checked[i]);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    checked[idx] = !checked[idx];
                    paintRow(c, row, items[idx].toString(), checked[idx]);
                }
            });
            body.addView(row);
        }
        LinearLayout bar = Ui.row(c);
        bar.addView(action(c, "取消", false, 1f, new Runnable() {
            @Override public void run() { if (holder[0] != null) holder[0].dismiss(); }
        }));
        bar.addView(action(c, "确定", true, 1f, new Runnable() {
            @Override public void run() {
                if (holder[0] != null) holder[0].dismiss();
                cb.onDone(checked);
            }
        }));
        LinearLayout.LayoutParams bp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(c, 12);
        body.addView(bar, bp);
        holder[0] = show(c, title, body);
    }

    private static void paintRow(Context c, TextView row, String text, boolean on) {
        row.setText((on ? "✓  " : "○  ") + text);
        row.setTextColor(on ? Ui.ACCENT : Ui.INK);
        row.setBackground(Ui.outline(Ui.LINE, on ? Ui.ACCENT_SOFT : Ui.CARD, 12,
                Math.max(1, Ui.dp(c, 0.8f)), c));
    }

    private Dlg() {}
}
