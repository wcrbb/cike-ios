package com.moment.app;

import android.view.View;
import android.widget.LinearLayout;

/**
 * 设置 → 数据备份：
 * 1. 实时自动备份（选一次外部目录，之后发布/修改/删除/清空暂弃箱/本子/同步均自动 1:1 增量备份，免手动）；
 * 2. 手动打包导出 / 导入单个 .zip 备份包。
 */
public class BackupSettingsPage extends SubPage {

    public BackupSettingsPage(MainActivity a) {
        super(a, "数据备份");

        body().addView(section("⚡ 实时自动备份（推荐 · 免手动）"));
        LinearLayout gLive = group();
        final boolean liveOn = h.prefs.autoMirrorEnabled();
        String folder = h.prefs.autoMirrorFolderName();
        long lastMirror = h.prefs.lastAutoMirrorAt();

        String statusSub = liveOn
                ? ("已绑定目录：「" + (folder.isEmpty() ? "已选文件夹" : folder) + "」\n"
                        + "最近自动对齐：" + (lastMirror == 0 ? "刚刚绑定" : Fmt.full(lastMirror)))
                : "未开启 · 只需选一次外部文件夹，之后发布、修改、删除都会自动实时同步进备份，完全不用手动点导出";
        gLive.addView(row(liveOn ? "✓ 实时自动备份已开启" : "实时自动备份未开启", statusSub, null));
        gLive.addView(Ui.line(getContext()));
        gLive.addView(row(liveOn ? "更换实时备份文件夹" : "选择文件夹并开启实时自动备份",
                "建议新建或选择一个专门存放「此刻」备份的外部文件夹（卸载 App 也不会被删）",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.bindLiveBackupFolder(); }
                }));
        gLive.addView(Ui.line(getContext()));
        gLive.addView(row("一键从实时备份 1:1 还原",
                "重装 App 或换机后，按实时备份目录里的最新状态（含修改与删除）1:1 完整还原",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.askRestoreLiveBackup(); }
                }));
        if (liveOn) {
            gLive.addView(Ui.line(getContext()));
            gLive.addView(row("关闭实时自动备份",
                    "停止后续自动写入（文件夹里已有的备份文件会原样保留）",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { h.disableLiveBackup(); }
                    }));
        }
        gLive.addView(Ui.line(getContext()));
        gLive.addView(note("严格 1:1 增量机制：发新记录只拷新增照片/视频，不重复打包旧视频；"
                + "修改记录实时更新；在暂弃箱里彻底删除记录时，备份文件夹里对应的记录和媒体原文件也会一并清理干净。"));
        body().addView(gLive);

        body().addView(section("手动备份包（跨机发单个 .zip 文件用）"));
        LinearLayout g = group();
        g.addView(row("导出完整备份 (.zip)", "手动打包全部记录与原图原视频为一个 zip 文件",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.exportBackup(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(row("导入备份 (.zip)", "按记录 ID 只增不覆盖地合并另一个 zip 备份包",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.importBackup(); }
                }));
        g.addView(Ui.line(getContext()));
        long le = h.prefs.lastExport();
        g.addView(row("上次手动导出", le == 0 ? "还没有手动导出过" : Fmt.full(le), null));
        g.addView(Ui.line(getContext()));
        g.addView(row("本机数据", h.db.entryCount() + " 条有效记录 · 媒体 "
                + Fmt.size(h.store.mediaSize()), null));
        body().addView(g);
    }
}
