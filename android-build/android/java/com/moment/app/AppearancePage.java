package com.moment.app;

import android.view.View;
import android.widget.LinearLayout;

/** 设置 → 外观：当前主题、恢复默认外观（两项）。 */
public class AppearancePage extends SubPage {

    public AppearancePage(MainActivity a) {
        super(a, "外观");
        body().addView(section("主题"));
        LinearLayout g = group();
        g.addView(row("当前主题", Theme.name(Theme.current(getContext()))
                + " · 点时间轴右上角「主题」切换下一套", null));
        g.addView(Ui.line(getContext()));
        g.addView(row("恢复默认外观", "回到 B 时间轴；B 不参与右上角循环切换",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.resetTheme(); }
                }));
        body().addView(g);
    }
}
