package com.moment.app;

import android.view.View;
import android.widget.LinearLayout;

/**
 * 设置 → 数据备份：
 * 1. 实时自动备份（顶部一键开关直开，无需先选文件夹；也可随时更换外部文件夹防卸载）；
 * 2. 手动打包导出 / 导入单个 .zip 备份包。
 */
public class BackupSettingsPage extends SubPage {

    public BackupSettingsPage(MainActivity a) {
        super(a, "数据备份");

        body().addView(section("⚡ 实时自动备份（推荐 · 免手动）"));
        LinearLayout gLive = group();
        final boolean liveOn = h.prefs.autoMirrorEnabled();
        final boolean customFolder = h.prefs.hasCustomMirrorFolder();
        String folder = h.prefs.autoMirrorFolderName();
        long lastMirror = h.prefs.lastAutoMirrorAt();

        gLive.addView(switchRow("开启实时自动备份", liveOn, new View.OnClickListener() {
            @Override public void onClick(View v) { h.toggleLiveBackup(); }
        }));
        gLive.addView(Ui.line(getContext()));

        String locTitle = customFolder
                ? ("当前存放位置：自定义文件夹「" + folder + "」")
                : "当前存放位置：默认目录（点此可更换外部文件夹）";
        String verifySummary = LiveBackup.inspectDiskSummary(getContext());
        String locSub = verifySummary + "\n"
                + "提示：若希望卸载 App 后备份仍留在手机存储里，点此选一个外部文件夹（选完自动保持开启）";
        gLive.addView(row(locTitle, locSub, new View.OnClickListener() {
            @Override public void onClick(View v) { h.bindLiveBackupFolder(); }
        }));
        gLive.addView(Ui.line(getContext()));
        gLive.addView(row("立即同步验证",
                "当场执行一次 1:1 实时同步并读取文件夹核实记录条数",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.syncLiveBackupNow(); }
                }));
        if (customFolder) {
            gLive.addView(Ui.line(getContext()));
            gLive.addView(row("切回默认备份目录", "取消自定义外部文件夹，回到默认目录",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { h.switchToDefaultLiveBackupFolder(); }
                    }));
        }
        gLive.addView(Ui.line(getContext()));
        gLive.addView(row("一键从实时备份 1:1 还原",
                "重装 App 或换机后，按实时备份目录里的最新状态（含修改与删除）1:1 完整还原",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.askRestoreLiveBackup(); }
                }));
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
