package com.moment.app;

import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 便签式正文（加粗 / 下划线 / 荧光笔 / 12 色字色）。
 *
 * 存盘仍然是**一个普通字符串**，只是里面带轻量标记 [s:b:u:h:RRGGBB]文字[/s]：
 * 数据库、备份 zip、多设备同步都不用改结构；旧版本设备不认识标记也只是把标记当文字显示，不会崩。
 * 编辑时 EditText 直接显示 Spannable（所见即所得），保存时再序列化回标记串。
 */
public final class Rich {

    public static final int BOLD = 1;
    public static final int UNDERLINE = 2;
    public static final int HIGHLIGHT = 3;
    public static final int COLOR = 4;

    /** 12 色；明暗主题下都能看清，且互相区分度足够。 */
    public static final int[] COLORS = {
            0xFFE5484D, 0xFFF0703F, 0xFFF0A62A, 0xFFD9B828,
            0xFF63A83C, 0xFF189A78, 0xFF1595BE, 0xFF3A6FD8,
            0xFF6B51CF, 0xFFAC4BC6, 0xFFDD4C8F, 0xFF7B624E
    };
    public static final String[] COLOR_NAMES = {
            "红", "橘红", "橙", "金黄", "草绿", "青绿",
            "湖蓝", "蓝", "紫", "品红", "粉", "棕"
    };
    /** 恢复默认色：把选区内的字色 span 全部清掉。 */
    public static final int COLOR_DEFAULT = -1;

    private Rich() {}

    /** 标记串 → 可直接 setText 的 Spannable。 */
    public static Spannable parse(String marked) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (marked == null || marked.isEmpty()) return sb;
        int i = 0;
        while (i < marked.length()) {
            int open = marked.indexOf("[s:", i);
            if (open < 0) { sb.append(unescape(marked.substring(i))); break; }
            if (open > i) sb.append(unescape(marked.substring(i, open)));
            int tagEnd = marked.indexOf(']', open);
            int close = marked.indexOf("[/s]", tagEnd < 0 ? open : tagEnd);
            if (tagEnd < 0 || close < 0) { sb.append(unescape(marked.substring(open))); break; }
            String[] f = marked.substring(open + 3, tagEnd).split(":");
            int start = sb.length();
            sb.append(unescape(marked.substring(tagEnd + 1, close)));
            int end = sb.length();
            if (f.length >= 4 && end > start) {
                int flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
                if ("1".equals(f[0]))
                    sb.setSpan(new StyleSpan(Typeface.BOLD), start, end, flags);
                if ("1".equals(f[1]))
                    sb.setSpan(new UnderlineSpan(), start, end, flags);
                if ("1".equals(f[2]))
                    sb.setSpan(new BackgroundColorSpan(Ui.ACCENT_SOFT), start, end, flags);
                if (!"-".equals(f[3])) {
                    try {
                        int c = (int) (Long.parseLong(f[3], 16) | 0xFF000000L);
                        sb.setSpan(new ForegroundColorSpan(c), start, end, flags);
                    } catch (Exception ignored) {}
                }
            }
            i = close + 4;
        }
        return sb;
    }

    /** Spannable → 标记串。按样式边界切片，每段一个标记，不做嵌套，解析最稳。 */
    public static String serialize(CharSequence cs) {
        if (cs == null) return "";
        String plain = cs.toString();
        int n = plain.length();
        if (n == 0) return "";
        if (!(cs instanceof Spanned)) return escape(plain);
        Spanned sp = (Spanned) cs;

        List<Integer> pts = new ArrayList<>();
        pts.add(0);
        pts.add(n);
        for (StyleSpan s : sp.getSpans(0, n, StyleSpan.class)) {
            if ((s.getStyle() & Typeface.BOLD) != 0) addPoints(sp, s, pts, n);
        }
        for (UnderlineSpan s : sp.getSpans(0, n, UnderlineSpan.class)) addPoints(sp, s, pts, n);
        for (BackgroundColorSpan s : sp.getSpans(0, n, BackgroundColorSpan.class))
            addPoints(sp, s, pts, n);
        for (ForegroundColorSpan s : sp.getSpans(0, n, ForegroundColorSpan.class))
            addPoints(sp, s, pts, n);
        Collections.sort(pts);

        StringBuilder out = new StringBuilder();
        int last = 0;
        for (int p : pts) {
            if (p <= last || p > n) continue;
            appendSegment(out, sp, plain.substring(last, p), last, p);
            last = p;
        }
        if (last < n) appendSegment(out, sp, plain.substring(last, n), last, n);
        return out.toString();
    }

    private static void addPoints(Spanned sp, Object s, List<Integer> pts, int n) {
        int a = Math.max(0, sp.getSpanStart(s));
        int b = Math.min(n, sp.getSpanEnd(s));
        if (a < b) { pts.add(a); pts.add(b); }
    }

    private static void appendSegment(StringBuilder out, Spanned sp, String text,
                                      int a, int b) {
        if (text.isEmpty()) return;
        boolean bold = false, under = false, hl = false;
        int color = 0;
        for (StyleSpan s : sp.getSpans(a, b, StyleSpan.class)) {
            if ((s.getStyle() & Typeface.BOLD) != 0
                    && sp.getSpanStart(s) <= a && sp.getSpanEnd(s) >= b) bold = true;
        }
        for (UnderlineSpan s : sp.getSpans(a, b, UnderlineSpan.class)) {
            if (sp.getSpanStart(s) <= a && sp.getSpanEnd(s) >= b) under = true;
        }
        for (BackgroundColorSpan s : sp.getSpans(a, b, BackgroundColorSpan.class)) {
            if (sp.getSpanStart(s) <= a && sp.getSpanEnd(s) >= b) hl = true;
        }
        for (ForegroundColorSpan s : sp.getSpans(a, b, ForegroundColorSpan.class)) {
            if (sp.getSpanStart(s) <= a && sp.getSpanEnd(s) >= b) {
                color = s.getForegroundColor();
            }
        }
        if (!bold && !under && !hl && color == 0) {
            out.append(escape(text));
            return;
        }
        out.append("[s:").append(bold ? 1 : 0).append(':').append(under ? 1 : 0)
                .append(':').append(hl ? 1 : 0).append(':')
                .append(color == 0 ? "-" : String.format("%06X", color & 0xFFFFFF))
                .append(']').append(escape(text)).append("[/s]");
    }

    /** 去掉标记，用于判空、搜索、预览、给旧版本设备兜底。 */
    public static String strip(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            if (s.startsWith("[s:", i)) {
                int t = s.indexOf(']', i);
                int c = s.indexOf("[/s]", t < 0 ? i : t);
                if (t >= 0 && c >= 0) {
                    b.append(unescape(s.substring(t + 1, c)));
                    i = c + 4;
                    continue;
                }
            }
            b.append(s.charAt(i));
            i++;
        }
        return b.toString().replace("\uE000", "[");
    }

    /** 用「当前选区」套样式。弹菜单会让输入框失焦、选区被清，业务侧应改用显式选区版本。 */
    public static boolean apply(EditText et, int kind, int color) {
        if (et == null) return false;
        return apply(et, et.getSelectionStart(), et.getSelectionEnd(), kind, color);
    }

    /**
     * 用「记下来的选区」套样式：即使 ActionMode 已经结束、弹窗已经打开也能生效。
     * 返回 false 表示范围无效（没选中文字）。
     */
    public static boolean apply(EditText et, int a, int b, int kind, int color) {
        if (et == null) return false;
        int n = et.length();
        if (a < 0 || b <= a || a >= n || b > n) return false;
        Spannable s = et.getText();
        int flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
        if (kind == BOLD) {
            StyleSpan same = null;
            for (StyleSpan x : s.getSpans(a, b, StyleSpan.class)) {
                if (x.getStyle() == Typeface.BOLD && s.getSpanStart(x) == a
                        && s.getSpanEnd(x) == b) { same = x; break; }
            }
            if (same != null) { s.removeSpan(same); return true; }
            s.setSpan(new StyleSpan(Typeface.BOLD), a, b, flags);
        } else if (kind == UNDERLINE) {
            UnderlineSpan same = null;
            for (UnderlineSpan x : s.getSpans(a, b, UnderlineSpan.class)) {
                if (s.getSpanStart(x) == a && s.getSpanEnd(x) == b) { same = x; break; }
            }
            if (same != null) { s.removeSpan(same); return true; }
            s.setSpan(new UnderlineSpan(), a, b, flags);
        } else if (kind == HIGHLIGHT) {
            BackgroundColorSpan same = null;
            for (BackgroundColorSpan x : s.getSpans(a, b, BackgroundColorSpan.class)) {
                if (s.getSpanStart(x) == a && s.getSpanEnd(x) == b) { same = x; break; }
            }
            if (same != null) { s.removeSpan(same); return true; }
            s.setSpan(new BackgroundColorSpan(Ui.ACCENT_SOFT), a, b, flags);
        } else {
            // 先把选区里旧的字色清干净，再上新颜色；否则两个 span 叠在一起，
            // 序列化时取到哪个取决于系统返回顺序，就会出现「点颜色没反应」。
            ForegroundColorSpan[] olds = s.getSpans(a, b, ForegroundColorSpan.class);
            boolean same = false;
            for (ForegroundColorSpan x : olds) {
                if (s.getSpanStart(x) == a && s.getSpanEnd(x) == b
                        && x.getForegroundColor() == color) same = true;
                if (s.getSpanStart(x) >= a && s.getSpanEnd(x) <= b) s.removeSpan(x);
            }
            if (color == COLOR_DEFAULT) return true;      // 恢复默认色 = 只清不设
            if (same) return true;                        // 再点同色 = 取消这个颜色
            s.setSpan(new ForegroundColorSpan(color), a, b, flags);
        }
        return true;
    }

    /** 在光标处插入文字。 */
    public static void insert(EditText et, String text) {
        if (et == null) return;
        int a = et.getSelectionStart();
        if (a < 0) a = et.length();
        et.getText().insert(a, text);
    }

    private static String escape(String s) { return s.replace("[", "\uE000"); }
    private static String unescape(String s) { return s.replace("\uE000", "["); }
}
