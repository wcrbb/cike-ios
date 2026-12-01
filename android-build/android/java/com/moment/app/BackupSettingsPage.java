package com.moment.app;

import android.view.View;
import android.widget.LinearLayout;

/**
 * 设置 → 数据备份：导出、导入、上次导出、本机数据。
 * 暂弃箱在菜单第三项，这里刻意不再重复放一个入口。
 */
public class BackupSettingsPage extends SubPage {

    public BackupSettingsPage(MainActivity a) {
        super(a, "数据备份");
        body().addView(section("备份与还原"));
        LinearLayout g = group();
        g.addView(row("导出完整备份", "打包全部记录（含暂弃箱）、原图原视频和时间戳，存成一个 zip",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.exportBackup(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(row("导入备份", "按记录 ID 只增不覆盖，已有记录不会被改动",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.importBackup(); }
                }));
        g.addView(Ui.line(getContext()));
        long le = h.prefs.lastExport();
        g.addView(row("上次导出", le == 0 ? "还没有导出过" : Fmt.full(le), null));
        g.addView(Ui.line(getContext()));
        g.addView(row("本机数据", h.db.entryCount() + " 条记录 · 媒体 "
                + Fmt.size(h.store.mediaSize()), null));
        g.addView(Ui.line(getContext()));
        g.addView(note("导出包里也带自己上传的头像和设备名，换机导回来还是原来那张图；"
                + "PIN、高德 Key、设备密钥不进备份。\n"
                + "暂弃箱在菜单第三项，不放在这里。"));
        body().addView(g);
    }
}
