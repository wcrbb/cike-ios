package com.moment.app;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 设置首页：一行一个入口，点进去才是具体功能的子页，不再全堆在一屏里。
 * 底部「换手机怎么搬 / 关于 / 版本」保持直接显示。
 * 「我的资料」在菜单第一项；「暂弃箱」在菜单第三项，这里都不重复。
 */
public class SettingsPage extends LinearLayout {

    private final MainActivity h;

    public SettingsPage(MainActivity a) {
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
        addView(Ui.toolbar(getContext(), "设置", back));

        LinearLayout body = Ui.column(getContext());
        body.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 40));

        body.addView(section("功能设置"));
        LinearLayout g = group();
        g.addView(entry("设备管理", "主手机、添加设备、加入群、手动填 IP、设备明细",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.goDevices(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(entry("高德地点服务", "填写 API Key、测试连接、位置说明",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.goAmapSettings(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(entry("设备同步", "同步状态、自动同步开关与间隔、立即同步",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.goSyncSettings(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(entry("外观", "当前主题、恢复默认外观",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.goAppearance(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(entry("数据备份",
                h.prefs.autoMirrorEnabled()
                        ? ("实时自动备份已开启（" + (h.prefs.hasCustomMirrorFolder() ? h.prefs.autoMirrorFolderName() : "默认目录") + "）")
                        : "一键开启免手动实时备份、导出或导入备份",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.goBackupSettings(); }
                }));
        g.addView(Ui.line(getContext()));
        g.addView(entry("隐私", "应用锁 PIN、定期提醒导出备份",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.goPrivacy(); }
                }));
        body.addView(g);

        // ---- 下面三块保持原来的直显样式，不做成子页 ----

        body.addView(section("换手机怎么搬"));
        LinearLayout g3 = group();
        TextView how = Ui.tv(getContext(),
                "旧手机：设置 → 数据备份 → 导出完整备份 → 用数据线、网盘或微信把 zip 传到新手机。\n"
                        + "新手机：装好这个 App → 设置 → 数据备份 → 导入备份 → 选那个 zip。\n\n"
                        + "文字、精确到分的原始时间、先后顺序、本子、语音、照片、视频原文件都会回来，"
                        + "自己上传的头像和设备名也会一起带过去（换好还能随时再改）。\n"
                        + "备份里**不含** PIN、高德 Key 和设备密钥，这些每台设备自己设/自己填。\n"
                        + "同一个 WiFi 下配对后，之后的新记录会自动同步，不用反复导备份。",
                13, Ui.INK, false);
        how.setLineSpacing(Ui.dp(getContext(), 4), 1f);
        how.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 14));
        g3.addView(how);
        body.addView(g3);

        body.addView(section("关于"));
        LinearLayout g4 = group();
        TextView about = Ui.tv(getContext(),
                "此刻 v2.5 · 私人时间轴\n\n"
                        + "发布默认定稿：不能撤销，作者可单独授权别人修改；没有授权的设备不能改。\n"
                        + "删除先进暂弃箱（菜单第三项），恢复可回到原时间位置，清空才彻底消失。\n"
                        + "位置默认关闭，只有你主动点「位置」时才取一次。\n"
                        + "私密记录只留本机；共享给谁由写那条的人单独授权。\n"
                        + "同一 WiFi 下自动加密同步（ECDH + AES-256-GCM），"
                        + "主手机只管设备名册，看不到别人未授权的记录。\n"
                        + "PIN 每台设备独立，不跨设备同步、不进备份、不写日志。",
                12, Ui.MUTED, false);
        about.setLineSpacing(Ui.dp(getContext(), 4), 1f);
        about.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 14));
        g4.addView(about);
        body.addView(g4);

        body.addView(section("版本"));
        LinearLayout g5 = group();
        g5.addView(row("版本与更新记录", "当前 v2.5 · 查看每次更新的时间和内容",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { h.goAbout(); }
                }));
        body.addView(g5);

        LinearLayout.LayoutParams sp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        sp.weight = 1;
        addView(Ui.scroll(getContext(), body), sp);
    }

    /** 入口行：左边标题 + 说明，右边一个 ›，整行可点。 */
    private View entry(String title, String sub, View.OnClickListener click) {
        LinearLayout r = Ui.row(getContext());
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 13),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 13));
        LinearLayout col = Ui.column(getContext());
        col.addView(Ui.tv(getContext(), title, 15, Ui.INK, true));
        TextView s = Ui.label(getContext(), sub);
        s.setPadding(0, Ui.dp(getContext(), 3), 0, 0);
        col.addView(s);
        LinearLayout.LayoutParams cp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.weight = 1;
        r.addView(col, cp);
        r.addView(Ui.tv(getContext(), "›", 20, Ui.ACCENT, true));
        r.setOnClickListener(click);
        r.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        return r;
    }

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
