package com.moment.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 纯代码构建界面：不依赖任何 XML 布局或 AndroidX。 */
public final class Ui {

    // 运行期由 Theme.apply() 覆写；页面重建后全量生效。
    public static int BG = Color.parseColor("#F7F6F3");
    public static int CARD = Color.parseColor("#FFFFFF");
    public static int ACCENT = Color.parseColor("#6C5CE7");
    public static int ACCENT_SOFT = Color.parseColor("#EFEBFF");
    public static int INK = Color.parseColor("#22212A");
    public static int MUTED = Color.parseColor("#8A8896");
    public static int LINE = Color.parseColor("#ECEAF0");
    public static int DANGER = Color.parseColor("#E05252");
    public static int LIVE = Color.parseColor("#F0A03C");
    public static int CARD_R = 14;

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    public static GradientDrawable round(int color, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        // 卡片类背景统一跟随主题圆角；其它色块（强调色、线条、按钮）保持原值。
        float r = (color == CARD) ? CARD_R + (radiusDp >= 16 ? 2 : 0) : radiusDp;
        g.setCornerRadius(dp(c, r));
        return g;
    }

    public static GradientDrawable outline(int strokeColor, int fill, float radiusDp,
                                           int strokePx, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(strokePx, strokeColor);
        return g;
    }

    public static TextView tv(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s == null ? "" : s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    public static TextView label(Context c, String s) {
        return tv(c, s, 12, MUTED, false);
    }

    /** 可点击的胶囊按钮 */
    public static TextView button(Context c, String s, int bg, int fg, float radius) {
        TextView t = tv(c, s, 14, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, round(darken(bg), radius, c));
        sld.addState(new int[]{}, round(bg, radius, c));
        t.setBackground(sld);
        t.setClickable(true);
        return t;
    }

    public static int darken(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] = Math.max(0f, hsv[2] - 0.10f);
        return Color.HSVToColor(Color.alpha(color), hsv);
    }

    public static View space(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, dp)));
        return v;
    }

    public static View line(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f))));
        return v;
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static FrameLayout.LayoutParams flp(int w, int h, int gravity) {
        return new FrameLayout.LayoutParams(w, h, gravity);
    }

    public static ScrollView scroll(Context c, View child) {
        ScrollView s = new ScrollView(c);
        s.setFillViewport(true);
        s.setVerticalScrollBarEnabled(false);
        s.addView(child, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return s;
    }

    public static EditText input(Context c, String hint, float sp) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        e.setTextColor(INK);
        e.setHintTextColor(MUTED);
        e.setBackgroundColor(Color.TRANSPARENT);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setSingleLine(false);
        e.setPadding(0, 0, 0, 0);
        return e;
    }

    /** 顶部标题栏：左返回、中间标题、右侧若干按钮 */
    public static LinearLayout toolbar(Context c, String title, View left, View... right) {
        LinearLayout bar = row(c);
        bar.setBackgroundColor(BG);
        bar.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 12));
        bar.addView(left, lp(dp(c, 36), dp(c, 36)));
        TextView t = tv(c, title, 19, INK, true);
        LinearLayout.LayoutParams p = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.weight = 1;
        p.leftMargin = dp(c, 8);
        bar.addView(t, p);
        for (View v : right) {
            LinearLayout.LayoutParams rp = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                    dp(c, 34));
            rp.leftMargin = dp(c, 6);
            bar.addView(v, rp);
        }
        return bar;
    }

    public static TextView iconButton(Context c, String glyph) {
        TextView t = tv(c, glyph, 19, INK, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(CARD, 10, c));
        t.setClickable(true);
        return t;
    }

    /** 把 dp 值的 margin 设到已有 LayoutParams 上 */
    public static void margins(Context c, View v, int l, int t, int r, int b) {
        ViewGroup.LayoutParams raw = v.getLayoutParams();
        if (raw instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) raw;
            p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
            v.setLayoutParams(p);
        }
    }

    private Ui() {}
}
