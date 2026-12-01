package com.moment.app;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 设置里的子页统一骨架：标题栏 ‹ 返回、滚动内容区、分组 / 行 / 开关的画法。
 * 每个子页只负责往 body() 里放自己那几项，样式不会各写各的。
 */
public class SubPage extends LinearLayout {

    protected final MainActivity h;
    private final LinearLayout body;

    public SubPage(MainActivity a, String title) {
        super(a);
        h = a;
        setOrientation(VERTICAL);
        setBackgroundColor(Ui.BG);

        TextView back = Ui.iconButton(getContext(), "‹");
        back.setTextSize(24);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.goBackOne(); }
        });
        addView(Ui.toolbar(getContext(), title, back));

        body = Ui.column(getContext());
        body.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 40));
        LinearLayout.LayoutParams sp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        sp.weight = 1;
        addView(Ui.scroll(getContext(), body), sp);
    }

    protected LinearLayout body() { return body; }

    protected View section(String s) {
        TextView t = Ui.tv(getContext(), s, 12, Ui.ACCENT, true);
        t.setPadding(Ui.dp(getContext(), 4), Ui.dp(getContext(), 18),
                0, Ui.dp(getContext(), 8));
        return t;
    }

    protected LinearLayout group() {
        LinearLayout l = Ui.column(getContext());
        l.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        return l;
    }

    protected View row(String title, String sub, View.OnClickListener click) {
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

    protected View switchRow(String title, boolean on, View.OnClickListener click) {
        LinearLayout r = Ui.row(getContext());
        r.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 14));
        TextView t = Ui.tv(getContext(), title, 15, Ui.INK, false);
        LinearLayout.LayoutParams p = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.weight = 1;
        r.addView(t, p);
        TextView sw = Ui.tv(getContext(), on ? "已开启" : "已关闭", 12,
                on ? Ui.ACCENT : Ui.MUTED, true);
        sw.setBackground(Ui.round(on ? Ui.ACCENT_SOFT : Ui.BG, 8, getContext()));
        sw.setPadding(Ui.dp(getContext(), 10), Ui.dp(getContext(), 5),
                Ui.dp(getContext(), 10), Ui.dp(getContext(), 5));
        r.addView(sw);
        if (click != null) r.setOnClickListener(click);
        return r;
    }

    /** 一整块说明文字，用在分组底部。 */
    protected TextView note(String s) {
        TextView t = Ui.label(getContext(), s);
        t.setLineSpacing(Ui.dp(getContext(), 4), 1f);
        t.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 12),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 14));
        return t;
    }
}
