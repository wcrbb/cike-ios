package com.moment.app;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 应用锁：4 位 PIN。指纹属于设备硬件，换机不迁移，所以这里只用 PIN。 */
public class LockPage extends LinearLayout {

    private final MainActivity h;
    private final StringBuilder input = new StringBuilder();
    private TextView[] dots;

    public LockPage(MainActivity a) {
        super(a);
        h = a;
        setOrientation(VERTICAL);
        setBackgroundColor(Ui.BG);
        setGravity(Gravity.CENTER_HORIZONTAL);
        build();
    }

    private void build() {
        addView(Ui.space(getContext(), 100));

        TextView title = Ui.tv(getContext(), "此刻已锁定", 20, Ui.INK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(Ui.dp(getContext(), 24), 0,
                Ui.dp(getContext(), 24), Ui.dp(getContext(), 8));
        addView(title);
        TextView sub = Ui.label(getContext(), "请输入 PIN 查看你的时间轴");
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(Ui.dp(getContext(), 24), 0, Ui.dp(getContext(), 24), 0);
        addView(sub);

        LinearLayout dotRow = Ui.row(getContext());
        dotRow.setGravity(Gravity.CENTER);
        dotRow.setPadding(0, Ui.dp(getContext(), 34), 0, Ui.dp(getContext(), 30));
        dots = new TextView[4];
        for (int i = 0; i < 4; i++) {
            TextView d = new TextView(getContext());
            d.setBackground(Ui.round(Ui.LINE, 10, getContext()));
            LinearLayout.LayoutParams p = Ui.lp(Ui.dp(getContext(), 18), Ui.dp(getContext(), 18));
            p.setMargins(Ui.dp(getContext(), 9), 0, Ui.dp(getContext(), 9), 0);
            dotRow.addView(d, p);
            dots[i] = d;
        }
        addView(dotRow);

        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫"};
        LinearLayout pad = Ui.column(getContext());
        pad.setPadding(Ui.dp(getContext(), 30), 0, Ui.dp(getContext(), 30), 0);
        for (int r = 0; r < 4; r++) {
            LinearLayout line = Ui.row(getContext());
            line.setGravity(Gravity.CENTER);
            for (int c = 0; c < 3; c++) {
                final String k = keys[r * 3 + c];
                TextView b = Ui.tv(getContext(), k, 22, Ui.INK, false);
                b.setGravity(Gravity.CENTER);
                if (!k.isEmpty()) {
                    b.setBackground(Ui.round(Ui.CARD, 16, getContext()));
                    b.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { press(k); }
                    });
                }
                LinearLayout.LayoutParams p = Ui.lp(Ui.dp(getContext(), 72), Ui.dp(getContext(), 60));
                p.setMargins(Ui.dp(getContext(), 7), Ui.dp(getContext(), 6),
                        Ui.dp(getContext(), 7), Ui.dp(getContext(), 6));
                line.addView(b, p);
            }
            pad.addView(line);
        }
        addView(pad);
    }

    private void press(String k) {
        if ("⌫".equals(k)) {
            if (input.length() > 0) input.deleteCharAt(input.length() - 1);
        } else {
            if (input.length() >= 4) return;
            input.append(k);
        }
        updateDots();
        if (input.length() == 4) {
            if (input.toString().equals(h.prefs.pin())) {
                h.unlocked();
            } else {
                h.toast("PIN 不对，再试一次");
                input.setLength(0);
                updateDots();
            }
        }
    }

    private void updateDots() {
        for (int i = 0; i < dots.length; i++) {
            dots[i].setBackground(Ui.round(i < input.length() ? Ui.ACCENT : Ui.LINE,
                    10, getContext()));
        }
    }
}
