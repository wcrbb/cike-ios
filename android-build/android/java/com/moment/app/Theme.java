package com.moment.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

/**
 * 运行时主题表。0 = 已定稿的 B 时间轴（默认），1..5 = 五套概念备选。
 * 只改绘制层：颜色、卡片圆角。数据库、记录、时间戳、备份一律不碰。
 */
public final class Theme {

    public static final int COUNT = 6;
    private static final String PKG = "com.moment.app";

    public static final String[] NAMES = {
            "B 时间轴（默认）", "折角便签", "此刻邮戳", "声纹纸", "叠日", "此刻光圈"
    };

    // bg, card, accent, soft, ink, muted, line, danger, live, cardRadiusDp
    private static final int[][] P = {
            {0xFFF7F6F3, 0xFFFFFFFF, 0xFF6C5CE7, 0xFFEFEBFF, 0xFF22212A,
                    0xFF8A8896, 0xFFECEAF0, 0xFFE05252, 0xFFF0A03C, 14},
            {0xFFF7F5EE, 0xFFFFFDF6, 0xFF2E4A7D, 0xFFE6ECF8, 0xFF222C3C,
                    0xFF7C8494, 0xFFE5DFCF, 0xFFC0392B, 0xFFD98A4B, 4},
            {0xFFFBF3E4, 0xFFFFFCF5, 0xFFD6453D, 0xFFF8E4DC, 0xFF2B2622,
                    0xFF8C8172, 0xFFEADCC6, 0xFFB5342C, 0xFFC98A3C, 2},
            {0xFFF2F7EC, 0xFFFFFFFF, 0xFF124C46, 0xFFDCEFE2, 0xFF16302B,
                    0xFF7E9A8E, 0xFFE0EDE3, 0xFFC0453D, 0xFFD98A4B, 14},
            {0xFFF4F0FF, 0xFFFFFFFF, 0xFF6C4CF1, 0xFFE8E0FF, 0xFF1B1630,
                    0xFF8A82A8, 0xFFE7E0FA, 0xFFD0445B, 0xFFE0A020, 5},
            {0xFFF7F4EE, 0xFFFFFFFF, 0xFFFF6B2C, 0xFFFFE9DC, 0xFF17171B,
                    0xFF8C8880, 0xFFE7E2D8, 0xFFD0443C, 0xFFE0933C, 3},
    };

    private Theme() {}

    public static int current(Context c) {
        int i = new Prefs(c).theme();
        return (i < 0 || i >= COUNT) ? 0 : i;
    }

    public static String name(int i) { return NAMES[(i < 0 || i >= COUNT) ? 0 : i]; }

    /** 把主题色写进 Ui 的静态字段；切换后重建页面即可全量生效。 */
    public static void apply(int i) {
        i = (i < 0 || i >= COUNT) ? 0 : i;
        int[] p = P[i];
        Ui.BG = p[0];
        Ui.CARD = p[1];
        Ui.ACCENT = p[2];
        Ui.ACCENT_SOFT = p[3];
        Ui.INK = p[4];
        Ui.MUTED = p[5];
        Ui.LINE = p[6];
        Ui.DANGER = p[7];
        Ui.LIVE = p[8];
        Ui.CARD_R = p[9];
    }

    /** B 不参与循环：点一下从默认进入 1，之后 1→2→3→4→5→1。 */
    public static int nextIndex(int cur) {
        return (cur <= 0 || cur >= 5) ? 1 : cur + 1;
    }

    public static void switchTo(Context c, int i) {
        i = (i < 0 || i >= COUNT) ? 0 : i;
        new Prefs(c).theme(i);
        apply(i);
        applyAlias(c, i);
    }

    public static void cycle(Context c) { switchTo(c, nextIndex(current(c))); }
    public static void reset(Context c) { switchTo(c, 0); }

    /** 先启用目标、再禁用其余，避免中间出现「所有入口都关闭」导致桌面图标消失。 */
    private static void applyAlias(Context c, int idx) {
        PackageManager pm = c.getPackageManager();
        try {
            pm.setComponentEnabledSetting(new ComponentName(c, PKG + ".L" + idx),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
            for (int i = 0; i < COUNT; i++) {
                if (i == idx) continue;
                pm.setComponentEnabledSetting(new ComponentName(c, PKG + ".L" + i),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
            }
        } catch (Exception ignored) {
            // 个别桌面不支持动态换图标；主题本身仍已生效，不影响使用。
        }
    }

    /** 启动时对账：仅当别名状态与已存主题不一致才切换，避免每次启动都刷新桌面图标。 */
    public static void sync(Context c) {
        int cur = current(c);
        apply(cur);
        PackageManager pm = c.getPackageManager();
        boolean need = false;
        try {
            for (int i = 0; i < COUNT; i++) {
                int st = pm.getComponentEnabledSetting(new ComponentName(c, PKG + ".L" + i));
                boolean effective = st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        || (st == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && i == 0);
                if (effective != (i == cur)) { need = true; break; }
            }
        } catch (Exception e) {
            need = false;
        }
        if (need) applyAlias(c, cur);
    }
}
