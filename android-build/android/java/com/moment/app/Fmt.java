package com.moment.app;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** 显示格式化。时间底层永远存 UTC 毫秒，这里只负责按本地时区显示。 */
public final class Fmt {
    private static final Locale CN = Locale.CHINA;

    public static String time(long ms) {
        return new SimpleDateFormat("HH:mm", CN).format(new Date(ms));
    }

    public static String full(long ms) {
        return new SimpleDateFormat("yyyy年M月d日 HH:mm", CN).format(new Date(ms));
    }

    public static String dayTitle(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        String week;
        switch (c.get(Calendar.DAY_OF_WEEK)) {
            case Calendar.MONDAY: week = "星期一"; break;
            case Calendar.TUESDAY: week = "星期二"; break;
            case Calendar.WEDNESDAY: week = "星期三"; break;
            case Calendar.THURSDAY: week = "星期四"; break;
            case Calendar.FRIDAY: week = "星期五"; break;
            case Calendar.SATURDAY: week = "星期六"; break;
            default: week = "星期日";
        }
        String md = new SimpleDateFormat("M月d日", CN).format(new Date(ms));
        String today = new SimpleDateFormat("yyyyMMdd", CN).format(new Date());
        String that = new SimpleDateFormat("yyyyMMdd", CN).format(new Date(ms));
        if (today.equals(that)) return "今天 · " + md + " " + week;
        Calendar y = Calendar.getInstance();
        y.add(Calendar.DAY_OF_YEAR, -1);
        if (new SimpleDateFormat("yyyyMMdd", CN).format(y.getTime()).equals(that))
            return "昨天 · " + md + " " + week;
        return md + " " + week;
    }

    public static String dayKey(long ms) {
        return new SimpleDateFormat("yyyyMMdd", CN).format(new Date(ms));
    }

    public static String ago(long ms) {
        if (ms <= 0) return "还没有发布过记录";
        long diff = System.currentTimeMillis() - ms;
        if (diff < 60_000) return "刚刚发布过";
        if (diff < 3_600_000) return (diff / 60_000) + " 分钟前发布过";
        if (diff < 86_400_000) return (diff / 3_600_000) + " 小时前发布过";
        if (diff < 7L * 86_400_000) return (diff / 86_400_000) + " 天前发布过";
        return "上次发布于 " + full(ms);
    }

    public static String duration(long ms) {
        long s = Math.max(0, ms) / 1000;
        return String.format(Locale.CHINA, "%d:%02d", s / 60, s % 60);
    }

    public static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.CHINA, "%.1f KB", bytes / 1024f);
        return String.format(Locale.CHINA, "%.1f MB", bytes / 1048576f);
    }

    /** 界面上只出现地点名字：绝不显示经纬度、精度或 ±米。 */
    public static String location(Models.Entry e) {
        if (!e.hasLocation()) return "";
        if (e.address != null && !e.address.trim().isEmpty()) return e.address.trim();
        return "已记录位置 · 点一下命名";
    }

    public static String revisionLocation(Models.Revision r) {
        if (r == null || !r.hasLocation()) return "";
        if (r.address != null && !r.address.trim().isEmpty()) return r.address.trim();
        return "已记录位置";
    }

    private Fmt() {}
}
