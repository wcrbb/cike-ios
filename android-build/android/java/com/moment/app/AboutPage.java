package com.moment.app;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 版本与更新记录：当前版本 + 功能介绍 + 按时间倒序的历史更新。
 * 记录内置在安装包里（App 没有服务器、不联网），每次交付由构建者补一条。
 */
public class AboutPage extends LinearLayout {

    /** { 时间, 标题, 更新/修复内容（每行一条） } */
    private static final String[][] HISTORY = {
            {"2026-12-03 15:45", "实时备份现场读盘核验 · 中文状态说明文件",
                    "数据备份页新增实时读盘核验展示：直接读取备份目录内的 manifest.json，明确显示实存几条记录、几个媒体文件与最新落盘时间\n"
                            + "新增「立即同步验证」按钮，点一下即可当场强制同步并核验落盘状态，如有权限异常直接展示原因\n"
                            + "备份文件夹内自动生成中文可读的「此刻-实时备份状态.txt」，打开系统文件管理一眼可查"},

            {"2026-12-03 15:12", "实时自动备份一键直开开关 · 随时更换文件夹",
                    "数据备份页新增「开启实时自动备份」直接开关：无需先选文件夹，点一下开关立即在默认目录自动开启 1:1 实时备份\n"
                            + "支持随时点击「当前存放位置」更换到手机外部独立文件夹（防卸载），选完自动保持开启状态"},

            {"2026-12-03 09:45", "1:1 增量实时自动备份 · 改删同步变 · 免手动导出",
                    "设置 → 数据备份新增「实时自动备份」：只需首次选定一个外部文件夹，此后全程免手动操作\n"
                            + "发布记录、修改内容、移入暂弃箱、新建/重命名本子、换头像昵称、多设备同步后，后台自动增量更新备份目录\n"
                            + "照片、视频、语音采用增量镜像：新增只拷新文件，零重复打包旧视频，流畅不卡顿\n"
                            + "严格 1:1 同步清理：在暂弃箱点「彻底删除」或「清空暂弃箱」时，备份目录里对应的记录与媒体原文件同步彻底删除\n"
                            + "新增「一键从实时备份 1:1 还原」：重装或换机后按备份最新状态（含修改与删除结果）完整对齐还原\n"
                            + "开启实时备份后，时间轴顶部不再弹出定期手动导出提醒"},

            {"2026-12-01 13:45", "本人多机全量同步 · 外人分级权限 · 修改头像留痕 · NAS 接口",
                    "新增设备身份分类：「本人设备」自动同步并查看全部历史与新发记录，三四台手机/平板拿起任意一台随时记、全员实时对齐\n"
                            + "保留「外人设备」分级权限：添加或管理设备时可设为「外人 · 全部可看」或「外人 · 选择内容可看」，默认不可删不可改，单独授权才可改\n"
                            + "移除与重加规则升级：移除设备绝不清除该设备写过的任何历史记录；再次加回后自动恢复查看允许的内容与它自己写过的记录\n"
                            + "修改记录展示升级：上方永久保留原版，下方修改块完整展示修改那台手机的「圆形头像 + 昵称 + 修改时间」及修改内容\n"
                            + "根治局域网设备明细不同步与时灵时不灵：升级单连接双向互推互拉 + 多跳全量接力同步（含设备名册、本子、记录）+ 历史 IP 自动记忆\n"
                            + "设置 → 设备同步新增「NAS / 云端服务器」接口：支持手动填写 NAS 或云服务器地址与口令、一键测速及跨网段后台中转同步"},

            {"2026-12-01 11:00", "原稿永久保留 · 下方展示最新修改 · 跨平台对齐 iOS",
                    "修改已发布记录不再覆盖原内容：最初发布的文字、照片、视频、语音条、地点永远锁死保留在卡片上半部分\n"
                            + "卡片下半部分直接展开「最新一次修改」的内容（修改人、修改时间、正文格式、媒体附件、地点）\n"
                            + "点「查看历史修改记录」可展开从最初原稿到历次修改的完整过程（作者本人与被授权设备均适用）\n"
                            + "点「修改这一条」自动带入当前内容方便修改，多次修改后也可一键填入最初原稿内容\n"
                            + "可见范围收回成「仅自己可看」时，自动一并收回授给别人的「可修改」权限；移出指定可见名单的设备同样收回修改权\n"
                            + "数据库升级至 v6，同步载荷与备份 zip 完整携带全部修改版本与媒体原文件，并与 iOS 原生版协议 100% 互通"},

            {"2026-11-20 00:28", "菜单与设置重排 · 分组改成点开子页",
                    "菜单固定四段：我的资料（带头像，置顶） → 设置 → 暂弃箱 → 本子（本子不动）；删掉菜单里多余的「设备与同步」入口\n"
                            + "设置首页只留一行一个入口，点进去才是具体内容，不再一大堆东西平铺在一屏\n"
                            + "新增六个子页：设备管理（原设备与同步，去掉同步开关和我的资料）、高德地点服务、设备同步、外观、数据备份、隐私\n"
                            + "设备管理里放主手机、添加设备、加入这个群、手动填对方 IP、设备明细；同步开关 / 间隔 / 立即同步 / 同步状态统一搬到「设备同步」子页\n"
                            + "数据备份子页只留导出、导入、上次导出、本机数据；暂弃箱既然在菜单第三项，这里不再重复放\n"
                            + "换手机怎么搬 / 关于 / 版本三块保持原来的直显样式，不做成子页\n"
                            + "子页左上角 ‹ 返回设置页，再退一次回菜单；时间轴顶部小字改成「同步状态 ›」并进设备同步子页"},

            {"2026-11-20 00:04", "头像每人自己传 · 权限状态一眼可见",
                    "头像不再是固定彩色字母：每台设备的使用者都能从系统图库选或拍一张，随时更换、恢复默认；主手机也改不了别人的\n"
                            + "新增「我的资料」页：大头像预览 + 换图 / 拍照 / 改名；设置首屏、设备与同步、点时间轴上自己的头像都能直接进\n"
                            + "点别人的头像可看对方资料，但只能看不能替对方改；设备明细里每台都显示各自的头像\n"
                            + "设备资料加版本号：第三台设备转发的旧名册不会把刚上传的头像顶回去；换机导备份也会把本机头像和名字带过去\n"
                            + "卡片头部「发布于 时间」后新增可见状态：仅自己可看 / 指定：某台设备 / 指定 N 台可看 / 全部可看，改完权限立刻跟着变，不用逐条点开确认\n"
                            + "卡片底部「共享」改叫「权限」：谁可看、谁可改、已送达都在这个入口里设置和查看"},

            {"2026-11-19 23:48", "可修改权限 · 作者头像 · 已送达 · 批量 · 同步间隔",
                    "共享弹窗新增「谁可以修改这一条」：默认锁死，可指定设备或全群开放，发布前也能先设；随时可收回，收回后对方立刻改不动\n"
                            + "修改范围含正文、格式、附件增删、位置；不限次数，但首次发布时间与作者永远不变，每次都留「谁、几点改过」\n"
                            + "别人的修改先回传作者合并，再由作者广播给其它设备；没授权的设备发来的修改直接丢弃\n"
                            + "记录头部改成「头像 + 名字 + 发布于几点」，自己显示「自己」；删掉底下那行「来自其它设备 · 只读」\n"
                            + "设备可设头像、可改名，名字和头像实时查名册：对方改了这边刷新后历史记录跟着变，不做快照\n"
                            + "新增「已送达」名单：作者本机记下哪台设备几点收到了这条，共享里和卡片上都能看\n"
                            + "长按菜单新增「多选」：全选、批量置顶、批量移入暂弃箱（只读自动跳过，带数量确认）\n"
                            + "设置里自动同步可开关，间隔可设 5 秒 ~ 24 小时（预设 + 手填秒数）；打开软件立即强制同步一次\n"
                            + "注意：本版起「发布即定稿」改为「默认定稿、作者可授权他人修改」，留痕是唯一追溯凭据"},

            {"2026-11-19 23:01", "同步自愈 · 相册修复 · 保存到相册",
                    "修好「华为退后台后必须杀掉重进才同步」：UDP 接收 / 服务监听线程异常退出后不再重建、多播锁被系统回收；现在自动重建，每次刷新先自检\n"
                            + "设备在线窗口 20 秒→60 秒；刷新时发现列表为空会先广播再等最多 2 秒，不再直接放弃\n"
                            + "同步失败写出具体原因（超时 / 连不上 / 中断），不再静默吞掉\n"
                            + "附件不再每轮全量重传：客户端上报已有文件，服务端跳过；大视频改流式分块读，读写超时 30 秒→120 秒\n"
                            + "收到新记录 / 收回授权立刻重建时间轴，不用等下拉转好几圈才消失；收到数据即更新「上次对齐」时间\n"
                            + "＋ → 相册 在老机器上改成主类型 */* + 图片视频白名单，并把系统图库「照片」「视频」放进选择器，不再只显示图片或落到文件夹\n"
                            + "长按记录新增「保存到相册」：把这条里的照片 / 视频存进本机图库；点开大图 / 视频右上角也有「存相册」"},

            {"2026-11-19 22:32", "格式修复 · 12 色 · 微信式语音条与录音浮层",
                    "修复「选中文字改颜色没反应」：弹菜单会清掉选区，改成先记住选区范围再套样式\n"
                            + "颜色从 4 色扩到 12 色，做成色块点一下就生效、可反复换；新增「默认色」还原\n"
                            + "格式条浮在输入栏上方，不再塞进系统菜单（定制系统会吞掉溢出项，画线按钮因此看不见）\n"
                            + "＋ → 文字格式、长按选中文字，两条入口都能用；复制、全选照旧\n"
                            + "语音条改微信式：整行可点、波形进度、秒数从总长倒数；草稿里一条一行，不再被横向滚动抢点击\n"
                            + "录音时屏幕中间出现浮层：计时、实时音量柱、松手结束、上滑取消，最长 60 秒\n"
                            + "去掉「重录」小角标，不要了直接点 ×；录好还没发送的语音也能点开听"},

            {"2026-11-19 22:12", "版本与更新记录",
                    "设置页最下面新增「版本与更新记录」\n"
                            + "显示当前版本号、构建时间、功能介绍\n"
                            + "按时间倒序列出每次更新做了什么 / 修了什么\n"
                            + "记录内置在安装包里，不联网、不上传"},

            {"2026-11-19 22:10", "微信式输入栏 · 便签格式 · 相册与拍摄",
                    "写记录页改成微信式底栏：语音 / 输入框 / ＋ / 发送；发送只进草稿，发布才盖时间戳锁死\n"
                            + "＋ 里放相册、拍摄、位置、文字格式\n"
                            + "相册直接进手机自带图库，照片和视频一个入口、可多选；新增系统相机拍照 / 录像\n"
                            + "正文支持加粗、下划线、荧光笔、字色；长按选中文字可直接改，复制照旧\n"
                            + "语音改成按住说、松手停，录好可先试听、可重录，点「发送」才加入\n"
                            + "去掉实况入口、底部旧提示；表情按钮按你要求不做"},

            {"2026-11-19 21:33", "界面精简 · 返回层级",
                    "删掉时间轴顶部说明行和长按菜单里的提示文字\n"
                            + "移到暂弃箱不再二次确认，点一下直接移入（仍可在暂弃箱恢复）\n"
                            + "从「菜单」进设置 / 暂弃箱 / 设备与同步，返回退回「菜单」，不再直接掉回主页面"},

            {"2026-11-19 21:23", "长按改回按住即弹",
                    "长按时长改回安卓标准 500 毫秒，按住到点菜单立刻出现，不用等松手\n"
                            + "到点弹菜单时吃掉本次手势的松手，不会误点置顶或暂弃箱"},

            {"2026-11-19 21:20", "长按防误触",
                    "轻点不弹菜单；手指一动就取消判定，上下翻记录、下拉刷新都不弹\n"
                            + "菜单里危险项与置顶项拉开距离，避免连点串到删除"},

            {"2026-11-19 21:10", "左滑换成长按",
                    "真机上左滑一滑就弹回，彻底移除左滑手势\n"
                            + "改为长按整条卡片：置顶 / 取消置顶 / 移到暂弃箱\n"
                            + "别人同步过来的记录只读，只能在本机置顶，不能删除"},

            {"2026-11-19 20:40", "v2.0 初版",
                    "私人时间轴、本子、文字 / 语音 / 照片 / 视频 / 位置，发布即定稿\n"
                            + "暂弃箱可恢复可清空；完整备份导出 / 导入换机还原\n"
                            + "五套主题与图标、三横菜单、PIN 锁屏且退后台即锁\n"
                            + "同一 WiFi 自动加密同步、手动指定主手机、设备名册、下拉即同步、置顶分组\n"
                            + "高德地名（只显示地名，不显示经纬度和误差）、单条可见性授权、收回即消失"}
    };

    private final MainActivity h;

    public AboutPage(MainActivity a) {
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
        addView(Ui.toolbar(getContext(), "版本与更新记录", back));

        LinearLayout body = Ui.column(getContext());
        body.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 10),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 40));

        // 当前版本
        LinearLayout cur = Ui.column(getContext());
        cur.setBackground(Ui.round(Ui.ACCENT_SOFT, 16, getContext()));
        cur.setPadding(Ui.dp(getContext(), 18), Ui.dp(getContext(), 18),
                Ui.dp(getContext(), 18), Ui.dp(getContext(),18));
        cur.addView(Ui.tv(getContext(), "此刻  v" + versionName(), 22, Ui.ACCENT, true));
        cur.addView(Ui.label(getContext(),
                "内部版本 " + versionCode() + " · 2026-12-01 构建"));
        TextView csub = Ui.label(getContext(),
                "无需账号 · 无需服务器 · 数据只在这台设备和你授权的群里");
        csub.setPadding(0, Ui.dp(getContext(), 8), 0, 0);
        cur.addView(csub);
        body.addView(cur);
        body.addView(Ui.space(getContext(), 14));

        // 功能介绍
        body.addView(section("这个 App 是做什么的"));
        LinearLayout intro = Ui.column(getContext());
        intro.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        intro.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 14));
        TextView it = Ui.tv(getContext(),
                "一条只往后追加的私人时间轴：想到什么，抬手就发一条。\n\n"
                        + "· 本子分类，文字、语音、照片、视频、位置都能发\n"
                        + "· 发布前的草稿随便改；发布后盖上首次时间，默认定稿，作者可单独授权别人修改\n"
                        + "· 修改不限次数，但首次发布时间不变，每次留「谁、几点改过」\n"
                        + "· 删除先进暂弃箱，随时能恢复；清空才会彻底删掉\n"
                        + "· 本机优先，不联网也能用；同一 WiFi 下配对后多设备自动加密同步，间隔可设\n"
                        + "· 每条记录自己决定「仅自己 / 指定设备 / 全部可看」与「谁可以修改」；已送达名单可查\n"
                        + "· 设备可改名、设头像；名字和头像实时更新，历史记录跟着变\n"
                        + "· 换手机用完整备份 zip 导出导入，时间、顺序、原图原视频全部还原",
                13, Ui.INK, false);
        it.setLineSpacing(Ui.dp(getContext(), 4), 1f);
        intro.addView(it);
        body.addView(intro);
        body.addView(Ui.space(getContext(), 16));

        // 历史更新
        body.addView(section("更新记录 · 共 " + HISTORY.length + " 次"));
        for (String[] r : HISTORY) {
            LinearLayout card = Ui.column(getContext());
            card.setBackground(Ui.round(Ui.CARD, 14, getContext()));
            card.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 13),
                    Ui.dp(getContext(), 16), Ui.dp(getContext(),14));
            card.addView(Ui.label(getContext(), r[0]));
            TextView title = Ui.tv(getContext(), r[1], 15, Ui.INK, true);
            title.setPadding(0, Ui.dp(getContext(), 4), 0, Ui.dp(getContext(), 6));
            card.addView(title);
            String[] lines = r[2].split("\n");
            for (String line : lines) {
                TextView one = Ui.tv(getContext(), "·  " + line, 12, Ui.MUTED, false);
                one.setLineSpacing(Ui.dp(getContext(), 3), 1f);
                one.setPadding(0, 0, 0, Ui.dp(getContext(), 4));
                card.addView(one);
            }
            LinearLayout.LayoutParams cp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.bottomMargin = Ui.dp(getContext(), 10);
            body.addView(card, cp);
        }

        TextView foot = Ui.label(getContext(),
                "更新记录随安装包一起保存，不联网、不上传；每次交付新版本都会补一条。");
        foot.setPadding(0, Ui.dp(getContext(), 6), 0, 0);
        body.addView(foot);

        LinearLayout.LayoutParams sp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        sp.weight = 1;
        addView(Ui.scroll(getContext(), body), sp);
    }

    private String versionName() {
        try {
            return getContext().getPackageManager()
                    .getPackageInfo(getContext().getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "2.1";
        }
    }

    private int versionCode() {
        try {
            return getContext().getPackageManager()
                    .getPackageInfo(getContext().getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 5;
        }
    }

    private View section(String s) {
        LinearLayout l = Ui.row(getContext());
        l.setPadding(Ui.dp(getContext(), 2), Ui.dp(getContext(), 6), 0,
                Ui.dp(getContext(),8));
        l.addView(Ui.tv(getContext(), s, 12, Ui.MUTED, true));
        return l;
    }
}
