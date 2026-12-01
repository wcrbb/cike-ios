package com.moment.app;

import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** 暂弃箱：删除先入站、可恢复；只有「彻底删除 / 清空」才物理删除记录与媒体原文件。 */
public class RecyclePage extends LinearLayout {

    private final MainActivity h;

    public RecyclePage(MainActivity a) {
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
        TextView clear = Ui.tv(getContext(), "清空", 13, Ui.DANGER, true);
        clear.setGravity(Gravity.CENTER);
        clear.setBackground(Ui.round(Ui.CARD, 10, getContext()));
        clear.setPadding(Ui.dp(getContext(), 12), 0, Ui.dp(getContext(), 12), 0);
        clear.setClickable(true);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.purgeAll(); }
        });
        addView(Ui.toolbar(getContext(), "暂弃箱", back, clear));

        LinearLayout body = Ui.column(getContext());
        body.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 40));

        final List<Models.Entry> es = h.db.deletedOwnEntries();
        body.addView(info(es.size()));
        body.addView(Ui.space(getContext(), 12));

        if (es.isEmpty()) {
            body.addView(empty());
        } else {
            for (Models.Entry e : es) body.addView(card(e));
            TextView tip = Ui.label(getContext(),
                    "彻底删除后，之后导出的备份也不会再有这些记录。");
            tip.setPadding(0, Ui.dp(getContext(), 12), 0, 0);
            body.addView(tip);
        }

        LinearLayout.LayoutParams sp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        sp.weight = 1;
        addView(Ui.scroll(getContext(), body), sp);
    }

    private View info(int n) {
        LinearLayout l = Ui.column(getContext());
        l.setBackground(Ui.round(Ui.ACCENT_SOFT, 14, getContext()));
        l.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 14));
        l.addView(Ui.tv(getContext(), "暂弃箱里有 " + n + " 条记录", 15, Ui.ACCENT, true));
        TextView t = Ui.tv(getContext(),
                "删除的记录先放这里，随时能恢复。点「清空」才会连语音、照片、视频原文件一起彻底删除。",
                12, Ui.INK, false);
        t.setLineSpacing(Ui.dp(getContext(), 4), 1f);
        t.setPadding(0, Ui.dp(getContext(), 6), 0, 0);
        l.addView(t);
        return l;
    }

    private View empty() {
        LinearLayout l = Ui.column(getContext());
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setBackground(Ui.round(Ui.CARD, 18, getContext()));
        l.setPadding(Ui.dp(getContext(), 24), Ui.dp(getContext(), 38),
                Ui.dp(getContext(), 24), Ui.dp(getContext(), 38));
        l.addView(Ui.tv(getContext(), "暂弃箱是空的", 17, Ui.INK, true));
        TextView d = Ui.tv(getContext(),
                "在时间轴上把一条记录向左滑，点「移到暂弃箱」就会放到这里。", 13, Ui.MUTED, false);
        d.setGravity(Gravity.CENTER);
        d.setPadding(0, Ui.dp(getContext(), 10), 0, 0);
        l.addView(d);
        return l;
    }

    private View card(final Models.Entry e) {
        LinearLayout c = Ui.column(getContext());
        c.setBackground(Ui.round(Ui.CARD, 16, getContext()));
        c.setPadding(Ui.dp(getContext(), 14), Ui.dp(getContext(), 13),
                Ui.dp(getContext(), 14), Ui.dp(getContext(), 13));
        LinearLayout.LayoutParams clp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, 0, Ui.dp(getContext(), 10));
        c.setLayoutParams(clp);

        c.addView(Ui.tv(getContext(), Fmt.full(e.createdAt), 13, Ui.ACCENT, true));

        String text = e.text == null ? "" : e.text.trim();
        if (text.isEmpty() && !e.atts.isEmpty()) text = "［" + e.atts.size() + " 个附件］";
        if (text.isEmpty()) text = "（无文字）";
        TextView t = Ui.tv(getContext(), text, 15, Ui.INK, false);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setLineSpacing(Ui.dp(getContext(), 4), 1f);
        t.setPadding(0, Ui.dp(getContext(), 8), 0, 0);
        c.addView(t);

        String when = e.publishedAt > 0 ? Fmt.full(e.publishedAt) : "—";
        TextView meta = Ui.label(getContext(),
                "删除于 " + when + " · " + e.atts.size() + " 个附件");
        meta.setPadding(0, Ui.dp(getContext(), 8), 0, 0);
        c.addView(meta);

        LinearLayout row = Ui.row(getContext());
        row.setPadding(0, Ui.dp(getContext(), 12), 0, 0);
        TextView restore = Ui.button(getContext(), "恢复", Ui.ACCENT, 0xFFFFFFFF, 9);
        restore.setTextSize(13);
        restore.setPadding(Ui.dp(getContext(), 18), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 18), Ui.dp(getContext(), 8));
        restore.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.restoreEntry(e); }
        });
        row.addView(restore);
        TextView purge = Ui.button(getContext(), "彻底删除", Ui.CARD, Ui.DANGER, 9);
        purge.setTextSize(13);
        purge.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 8));
        purge.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.purgeEntry(e); }
        });
        LinearLayout.LayoutParams pp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.leftMargin = Ui.dp(getContext(), 8);
        row.addView(purge, pp);
        c.addView(row);
        return c;
    }
}
