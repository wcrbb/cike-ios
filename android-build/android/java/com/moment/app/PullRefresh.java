package com.moment.app;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 顶部下拉 = 触发一次完整同步。
 *
 * 原生 View 没有现成的下拉刷新控件，也不引 AndroidX / 第三方库，所以这里自己写手势：
 * 只有当列表已经滚到最顶、且手指明显向下时，才接管这一次触摸；松开超过阈值就同步。
 * 同步本身由 Sync.now() 完成（自动同步仍是主路，这里只是手动兜底入口之一）。
 */
public class PullRefresh extends FrameLayout {

    public interface OnRefresh { void onRefresh(); }

    private final TextView header;
    private final int threshold;
    private final int slop;
    private View content;
    private OnRefresh cb;
    private float downX, downY, lastY;
    private float offset = 0;
    private boolean dragging = false;
    private boolean abandoned = false;
    private boolean busy = false;
    private Runnable timeout;

    public PullRefresh(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        threshold = Ui.dp(c, 72);
        setBackgroundColor(Ui.BG);

        header = Ui.tv(c, "↓  下拉同步", 14, Ui.ACCENT, true);
        header.setGravity(Gravity.CENTER);
        header.setBackgroundColor(Ui.BG);
        header.setVisibility(INVISIBLE);
        addView(header, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 72), Gravity.TOP));
    }

    public void setContentView(View v) {
        content = v;
        addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public void setOnRefresh(OnRefresh r) { cb = r; }

    /** 同步结束（或超时）后由页面调用，回弹并解锁。 */
    public void finish() {
        if (timeout != null) { removeCallbacks(timeout); timeout = null; }
        busy = false;
        offset = 0;
        if (content != null) {
            content.animate().translationY(0).setDuration(180).start();
        }
        header.setText("↓  下拉同步");
        header.setVisibility(INVISIBLE);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (cb == null || busy || content == null) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = ev.getX();
            downY = ev.getY();
            lastY = downY;
            dragging = false;
            abandoned = false;
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE && !dragging && !abandoned) {
            float dy = ev.getY() - downY;
            float dx = ev.getX() - downX;
            if (dy > slop && dy > Math.abs(dx) * 1.2f && !canScrollUp(content)) {
                dragging = true;
                lastY = ev.getY();
                return true;
            }
            // 明显是横向滑动（左滑卡片）或向上滚动：本次手势彻底放弃，不再抢事件
            if (Math.abs(dx) > slop || dy < -slop) abandoned = true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragging = false;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (cb == null || busy || content == null) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            if (!dragging) return true;
            float delta = ev.getY() - lastY;
            lastY = ev.getY();
            offset = Math.max(0, Math.min(offset + delta * 0.55f, threshold * 1.7f));
            content.setTranslationY(offset);
            header.setVisibility(VISIBLE);
            header.setText(offset >= threshold ? "↑  松开立即同步" : "↓  下拉同步");
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragging = false;
            if (action == MotionEvent.ACTION_CANCEL) { settle(0); return true; }
            if (offset >= threshold) {
                busy = true;
                content.animate().translationY(Ui.dp(getContext(), 46)).setDuration(140).start();
                header.setText("⟳  正在同步…");
                cb.onRefresh();
                // 兜底：状态监听万一没回来，6 秒后也恢复正常，不卡住界面
                timeout = new Runnable() {
                    @Override public void run() { finish(); }
                };
                postDelayed(timeout, 6000);
            } else {
                settle(0);
            }
            return true;
        }
        return true;
    }

    private void settle(float target) {
        offset = target;
        content.animate().translationY(target).setDuration(180).start();
        postDelayed(new Runnable() {
            @Override public void run() {
                if (!busy) header.setVisibility(INVISIBLE);
            }
        }, 200);
    }

    /** 列表只要还能往上滚，就不该触发下拉。 */
    private static boolean canScrollUp(View v) {
        if (v instanceof ScrollView) return v.getScrollY() > 0;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (canScrollUp(g.getChildAt(i))) return true;
            }
        }
        return false;
    }
}
