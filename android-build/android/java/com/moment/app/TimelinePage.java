package com.moment.app;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.List;
import java.util.Map;

/** 主界面：按天倒序的只增时间轴。发布即定稿；下拉同步、长按管理置顶/暂弃箱。 */
public class TimelinePage extends FrameLayout {

    private final MainActivity h;
    private final Handler tick = new Handler(Looper.getMainLooper());
    private Runnable progressTick;
    private PullRefresh pull;
    private TextView syncState;
    private Sync.Listener pageListener;
    private boolean pullPending = false;
    private boolean settled = false;
    private boolean alive = true;
    private java.util.List<Models.Entry> currentEntries = new java.util.ArrayList<>();
    private LinearLayout selectBar;
    private TextView selectCount;

    public TimelinePage(MainActivity a) {
        super(a);
        h = a;
        setBackgroundColor(Ui.BG);
        build();
        attachSyncListener();
    }

    private void build() {
        LinearLayout col = Ui.column(getContext());
        col.setBackgroundColor(Ui.BG);

        TextView books = Ui.iconButton(getContext(), "☰");
        books.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.goNotebooks(); }
        });
        TextView theme = Ui.tv(getContext(), "主题", 12, Ui.ACCENT, true);
        theme.setGravity(Gravity.CENTER);
        theme.setBackground(Ui.round(Ui.CARD, 10, getContext()));
        theme.setPadding(Ui.dp(getContext(), 12), 0, Ui.dp(getContext(), 12), 0);
        theme.setClickable(true);
        theme.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.cycleTheme(); }
        });
        col.addView(Ui.toolbar(getContext(), h.db.notebookName(h.prefs.notebook()),
                books, theme));
        if (h.selectMode) col.addView(buildSelectBar());
        // 同步状态字：自动同步为主，下拉刷新就是手动再触发一次同一个引擎
        syncState = Ui.label(getContext(), "⟳  " + h.prefs.syncState()
                + "  · 下拉可立即同步 · 同步状态 ›");
        LinearLayout.LayoutParams ssp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        ssp.setMargins(Ui.dp(getContext(), 18), 0, 0, Ui.dp(getContext(), 8));
        syncState.setPadding(0, 0, 0, Ui.dp(getContext(), 2));
        syncState.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.goSyncSettings(); }
        });
        col.addView(syncState, ssp);

        LinearLayout body = Ui.column(getContext());
        body.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 6),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 100));

        long last = h.db.lastPublishedAt(h.prefs.notebook());
        int count = h.db.entryCount();
        body.addView(lastCard(Fmt.ago(last), count));
        body.addView(Ui.space(getContext(), 10));

        if (h.prefs.remindExport() && count > 0 && needsExport()) {
            body.addView(remindCard());
            body.addView(Ui.space(getContext(), 10));
        }

        Map<String, Long> pins = h.db.pinnedMap();
        List<Models.Entry> es = h.db.entries(h.prefs.notebook(), 200);
        currentEntries = es;
        if (es.isEmpty()) {
            body.addView(emptyCard());
        } else {
            boolean pinHeader = false;
            boolean inPinned = true;
            String day = "";
            for (Models.Entry e : es) {
                boolean pin = pins.containsKey(e.id);
                if (pin) {
                    if (!pinHeader) {
                        body.addView(sectionHeader("📌  置顶"));
                        pinHeader = true;
                    }
                    body.addView(wrapCard(e, true));
                } else {
                    if (inPinned) { inPinned = false; day = ""; }
                    String d = Fmt.dayKey(e.createdAt);
                    if (!d.equals(day)) {
                        body.addView(dayHeader(e.createdAt));
                        day = d;
                    }
                    body.addView(wrapCard(e, false));
                }
            }
            if (es.size() >= 200) {
                TextView more = Ui.label(getContext(), "只显示最近 200 条，更早的记录仍在备份里");
                more.setGravity(Gravity.CENTER);
                more.setPadding(0, Ui.dp(getContext(), 12), 0, 0);
                body.addView(more);
            }
        }

        ScrollView sv = Ui.scroll(getContext(), body);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        lp.weight = 1;
        col.addView(sv, lp);

        pull = new PullRefresh(getContext());
        pull.setContentView(col);
        pull.setOnRefresh(new PullRefresh.OnRefresh() {
            @Override public void onRefresh() {
                // 批量选择期间暂停下拉同步：刷新会重建页面，不该把勾选冲掉
                if (h.selectMode) { pull.finish(); return; }
                pullPending = true;
                settled = false;
                h.pullSync();
                // 状态回调万一没到，5 秒后也把页面重建一次，撤销的记录照样会消失
                postDelayed(new Runnable() {
                    @Override public void run() {
                        if (!alive || settled) return;
                        settled = true;
                        pullPending = false;
                        if (pull != null) pull.finish();
                        h.refresh();
                    }
                }, 5000);
            }
        });
        addView(pull, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView add = Ui.tv(getContext(), "+", 30, 0xFFFFFFFF, true);
        add.setGravity(Gravity.CENTER);
        add.setBackground(Ui.round(Ui.ACCENT, 30, getContext()));
        add.setElevation(Ui.dp(getContext(), 6));
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.goEditor(); }
        });
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(
                Ui.dp(getContext(), 62), Ui.dp(getContext(), 62),
                Gravity.BOTTOM | Gravity.END);
        fp.setMargins(0, 0, Ui.dp(getContext(), 22), Ui.dp(getContext(), 26));
        addView(add, fp);
    }

    // ---------- 下拉即同步 ----------

    private void attachSyncListener() {
        pageListener = new Sync.Listener() {
            @Override public void changed(String s) {
                if (!alive) return;
                if (syncState != null)
                    syncState.setText("⟳  " + s + "  · 下拉可立即同步 · 同步状态 ›");
                // 内容真变了（新记录 / 收回授权 / 删除）就立刻重建时间轴，
                // 不再非要等下拉、也不等同步轮次跑到终态
                if (s != null && s.startsWith("已收到新内容")) {
                    if (pullPending) { settled = true; pullPending = false; }
                    if (pull != null) pull.finish();
                    h.refresh();
                    return;
                }
                if (!pullPending || settled || !isTerminal(s)) return;
                settled = true;
                pullPending = false;
                if (pull != null) pull.finish();
                h.refresh();
            }
        };
        Sync.get().addPageListener(pageListener);
    }

    private static boolean isTerminal(String s) {
        if (s == null) return false;
        return s.startsWith("已同步") || s.startsWith("等对方上线")
                || s.startsWith("未连接") || s.contains("连不上")
                || s.contains("还没把你加进群");
    }

    // ---------- 卡片与长按菜单 ----------

    /** 左滑已彻底移除：手指滑动会跟时间轴的上下滚动抢事件，真机上刚滑出就弹回。
     *  改为长按整条卡片弹出大按钮菜单，不依赖任何手势方向判断。 */
    private View wrapCard(final Models.Entry e, final boolean pinned) {
        View card = card(e, pinned);
        final boolean canManage = (e.origin == 0) || h.isMyDeviceOwner();
        if (h.selectMode) {
            FrameLayout box = new FrameLayout(getContext());
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.setMargins(0, 0, 0, Ui.dp(getContext(), 10));
            box.addView(card, cp);
            View cover = new View(getContext());
            cover.setBackgroundColor(0x00000000);
            cover.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { toggleSelect(e.id); }
            });
            box.addView(cover, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return box;
        }
        return new LongPressCard(getContext(), card, new Runnable() {
            @Override public void run() { showEntryMenu(e, pinned, canManage); }
        });
    }

    // ---------- 批量选择 ----------

    private LinearLayout buildSelectBar() {
        LinearLayout bar = Ui.column(getContext());
        bar.setBackground(Ui.round(Ui.CARD, 12, getContext()));
        bar.setPadding(Ui.dp(getContext(), 12), Ui.dp(getContext(), 10),
                Ui.dp(getContext(), 12), Ui.dp(getContext(), 10));
        LinearLayout.LayoutParams blp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(Ui.dp(getContext(), 14), Ui.dp(getContext(), 4),
                Ui.dp(getContext(), 14), Ui.dp(getContext(), 8));
        bar.setLayoutParams(blp);

        LinearLayout r1 = Ui.row(getContext());
        TextView all = smallBtn("全选");
        all.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                for (Models.Entry e : currentEntries) h.selectedIds.add(e.id);
                updateSelectBar();
                h.refresh();
            }
        });
        r1.addView(all);
        selectCount = Ui.label(getContext(), "");
        LinearLayout.LayoutParams cp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.weight = 1;
        selectCount.setGravity(Gravity.CENTER);
        r1.addView(selectCount, cp);
        TextView cancel = smallBtn("取消");
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { exitSelectMode(); }
        });
        r1.addView(cancel);
        bar.addView(r1);

        LinearLayout r2 = Ui.row(getContext());
        TextView pin = smallBtn("📌  批量置顶");
        pin.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { batchPin(); }
        });
        LinearLayout.LayoutParams pp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.weight = 1;
        pp.rightMargin = Ui.dp(getContext(), 6);
        r2.addView(pin, pp);
        TextView del = smallBtn("🗑  移入暂弃箱");
        del.setTextColor(Ui.DANGER);
        del.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmBatchDelete(); }
        });
        LinearLayout.LayoutParams dp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp.weight = 1;
        dp.leftMargin = Ui.dp(getContext(), 6);
        r2.addView(del, dp);
        LinearLayout.LayoutParams r2p = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        r2p.topMargin = Ui.dp(getContext(), 8);
        bar.addView(r2, r2p);
        updateSelectBar();
        return bar;
    }

    private TextView smallBtn(String text) {
        TextView t = Ui.button(getContext(), text, Ui.ACCENT_SOFT, Ui.ACCENT, 8);
        t.setTextSize(12);
        t.setPadding(Ui.dp(getContext(), 10), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 10), Ui.dp(getContext(), 8));
        return t;
    }

    private void updateSelectBar() {
        if (selectCount != null)
            selectCount.setText("已选 " + h.selectedIds.size() + " 条");
    }

    private void toggleSelect(String id) {
        if (h.selectedIds.contains(id)) h.selectedIds.remove(id);
        else h.selectedIds.add(id);
        updateSelectBar();
        View mark = findViewWithTag("sel:" + id);
        if (mark instanceof TextView)
            ((TextView) mark).setText(h.selectedIds.contains(id) ? "☑" : "☐");
    }

    private void exitSelectMode() {
        h.selectMode = false;
        h.selectedIds.clear();
        h.refresh();
    }

    private void batchPin() {
        if (h.selectedIds.isEmpty()) { h.toast("先勾几条记录"); return; }
        h.batchPin(new java.util.ArrayList<>(h.selectedIds), true);
        h.refresh();   // 置顶后会重新分组
    }

    private void confirmBatchDelete() {
        final java.util.ArrayList<String> ids = new java.util.ArrayList<>();
        boolean ownerDev = h.isMyDeviceOwner();
        int skipped = 0;
        for (String id : h.selectedIds) {
            Models.Entry e = h.db.entry(id);
            if (e == null) continue;
            if (e.origin != 0 && !ownerDev) { skipped++; continue; }
            ids.add(id);
        }
        if (ids.isEmpty()) {
            h.toast("外人设备不能删除他人发布的记录");
            return;
        }
        final int skip = skipped;
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = Dlg.box(getContext());
        TextView tip = Ui.tv(getContext(),
                "将把 " + ids.size() + " 条自己发布的记录移到暂弃箱，随时能恢复。"
                        + (skip > 0 ? "\n另有 " + skip + " 条别人的只读记录会自动跳过。" : ""),
                14, Ui.INK, false);
        tip.setPadding(Ui.dp(getContext(), 4), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 4), Ui.dp(getContext(), 14));
        body.addView(tip);
        LinearLayout bar = Ui.row(getContext());
        bar.addView(Dlg.action(getContext(), "取消", false, 1f, new Runnable() {
            @Override public void run() { if (holder[0] != null) holder[0].dismiss(); }
        }));
        bar.addView(Dlg.action(getContext(), "移走 " + ids.size() + " 条", true, 1.4f,
                new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        h.batchDelete(ids);
                        exitSelectMode();
                    }
                }));
        body.addView(bar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        holder[0] = Dlg.show(getContext(), "批量移入暂弃箱", body);
    }

    /** 长按后的管理菜单。置顶状态二选一：置顶了只给「取消置顶」，没置顶只给「置顶」。 */
    private void showEntryMenu(final Models.Entry e, final boolean pinned, final boolean mine) {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = Dlg.box(getContext());

        body.addView(Dlg.item(getContext(), pinned ? "取消置顶" : "📌  置顶",
                pinned ? "回到按时间排序的位置" : "固定到时间轴最上面（只影响本机）",
                false, new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        h.togglePin(e, pinned);
                    }
                }));

        if (mine) {
            View del = Dlg.item(getContext(), "🗑  移到暂弃箱",
                    "先放进暂弃箱，随时能恢复；在暂弃箱里清空才会彻底删除",
                    false, new Runnable() {
                        @Override public void run() {
                            if (holder[0] != null) holder[0].dismiss();
                            h.deleteEntry(e);
                        }
                    });
            // 删除项标红、跟置顶拉开距离，避免手指连点串到危险项
            LinearLayout row = (LinearLayout) del;
            if (row.getChildCount() > 0 && row.getChildAt(0) instanceof TextView)
                ((TextView) row.getChildAt(0)).setTextColor(Ui.DANGER);
            LinearLayout.LayoutParams dp = (LinearLayout.LayoutParams) del.getLayoutParams();
            dp.topMargin = Ui.dp(getContext(), 22);
            del.setLayoutParams(dp);
            body.addView(del);
        }

        // 这条里有照片 / 视频才出现（含原稿与修改版本）：长按记录 → 存一份到系统相册
        final java.util.ArrayList<Models.Att> allMedia = e.allMediaAtts();
        int mediaCount = 0;
        for (Models.Att a : allMedia) if (Save.isMedia(a.kind)) mediaCount++;
        if (mediaCount > 0) {
            final int n = mediaCount;
            body.addView(Dlg.item(getContext(), "💾  保存到相册",
                    "把这条里的 " + n + " 个照片 / 视频存进本机图库，之后在相册里能直接看",
                    false, new Runnable() {
                        @Override public void run() {
                            if (holder[0] != null) holder[0].dismiss();
                            h.needStorage(new Runnable() {
                                @Override public void run() {
                                    int ok = Save.all(getContext(), allMedia, h.store);
                                    h.toast(ok > 0 ? "已保存 " + ok + " 个到相册"
                                            : "保存失败 · 检查存储权限或换个文件试试");
                                }
                            });
                        }
                    }));
        }

        if (h.canEditEntry(e)) {
            body.addView(Dlg.item(getContext(), "✎  修改这一条",
                    "原稿保留在上方不动，修改后的内容会展示在下方，历史修改过程可点开查看",
                    false, new Runnable() {
                        @Override public void run() {
                            if (holder[0] != null) holder[0].dismiss();
                            Models.Entry fresh = h.db.entry(e.id);
                            h.goEditor(fresh == null ? e : fresh);
                        }
                    }));
        }
        body.addView(Dlg.item(getContext(), "☐  多选",
                "进入批量：可全选、批量置顶、批量移入暂弃箱",
                false, new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        h.selectMode = true;
                        h.selectedIds.clear();
                        h.refresh();
                    }
                }));

        LinearLayout bar = Ui.row(getContext());
        bar.addView(Dlg.action(getContext(), "取消", false, 1f, new Runnable() {
            @Override public void run() { if (holder[0] != null) holder[0].dismiss(); }
        }));
        LinearLayout.LayoutParams bp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(getContext(), 12);
        body.addView(bar, bp);

        holder[0] = Dlg.show(getContext(), "这条记录 · " + Fmt.time(e.createdAt), body);
    }

    /**
     * 跟微信 / 系统长按一致：按住 500ms（ViewConfiguration.getLongPressTimeout()）
     * 菜单立刻就弹，不用等松手；同时保留两条防误触：
     * ① 轻点（不足 500ms）绝不弹，卡片里的共享 / 图片 / 语音照常能点。
     * ② 手指一动超过 slop 就永久取消本次判定 —— 上下翻记录、下拉刷新都不会弹。
     * 到点弹菜单的同时给卡片内部补一个 ACTION_CANCEL 并吃掉本次手势的 UP：
     * 菜单是另一个窗口，必须重新点一下才会执行，这根手指的松手不可能误点到
     * 「置顶」或「移到暂弃箱」；删除本身还有二次确认。
     * DOWN 自己收下整条事件链（返回 true），保证一定能收到 UP，不受父容器是否消费影响。
     */
    static final class LongPressCard extends FrameLayout {
        private final Runnable onLong;
        private final int slop;
        private final int longMs;
        private float downX, downY;
        private boolean pending = false;     // 计时中
        private boolean held = false;        // 已触发长按，本次手势后续事件全吃掉

        private final Runnable trigger = new Runnable() {
            @Override public void run() {
                if (!pending) return;
                pending = false;
                held = true;
                cancelChildren();           // 清掉子 View 按下态，松手不会误触发 click
                if (onLong != null) onLong.run();   // 到点即弹，不等松手
            }
        };

        LongPressCard(android.content.Context c, View content, Runnable onLong) {
            super(c);
            this.onLong = onLong;
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            longMs = ViewConfiguration.getLongPressTimeout();
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (content.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams m =
                        (ViewGroup.MarginLayoutParams) content.getLayoutParams();
                cp.setMargins(m.leftMargin, m.topMargin, m.rightMargin, m.bottomMargin);
            }
            addView(content, cp);
        }

        private void reset() {
            pending = false;
            held = false;
            removeCallbacks(trigger);
        }

        private void cancelChildren() {
            MotionEvent cancel = MotionEvent.obtain(SystemClock.uptimeMillis(),
                    SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, 0f, 0f, 0);
            try {
                super.dispatchTouchEvent(cancel);
            } catch (Throwable ignored) {
            } finally {
                cancel.recycle();
            }
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                reset();
                downX = ev.getX();
                downY = ev.getY();
                pending = true;
                postDelayed(trigger, longMs);
                super.dispatchTouchEvent(ev);   // 照常分发给卡片内部
                return true;                    // 自己成为触摸目标，保证收到 UP
            }
            if (a == MotionEvent.ACTION_MOVE) {
                float dx = Math.abs(ev.getX() - downX);
                float dy = Math.abs(ev.getY() - downY);
                if (pending && (dx > slop || dy > slop)) {
                    pending = false;            // 一开始滑就取消，滚动 / 下拉刷新都不弹
                    removeCallbacks(trigger);
                }
                if (held) return true;          // 菜单已弹：后续动作全吃掉，不滚列表
                return super.dispatchTouchEvent(ev);
            }
            if (a == MotionEvent.ACTION_UP) {
                boolean wasHeld = held;
                reset();
                if (wasHeld) return true;       // 长按松手：吃掉 UP，绝不触发点击
                return super.dispatchTouchEvent(ev);  // 普通轻点照常点击
            }
            if (a == MotionEvent.ACTION_CANCEL) {
                reset();
                return super.dispatchTouchEvent(ev);
            }
            return super.dispatchTouchEvent(ev);
        }

        @Override
        protected void onDetachedFromWindow() {
            reset();
            super.onDetachedFromWindow();
        }
    }

    private boolean needsExport() {
        if (h.prefs.autoMirrorEnabled()) return false;
        long t = h.prefs.lastExport();
        return t == 0 || System.currentTimeMillis() - t > 7L * 24 * 3600 * 1000;
    }

    private View lastCard(String ago, int count) {
        LinearLayout l = Ui.row(getContext());
        l.setBackground(Ui.round(Ui.ACCENT_SOFT, 14, getContext()));
        l.setPadding(Ui.dp(getContext(), 14), Ui.dp(getContext(), 12),
                Ui.dp(getContext(), 14), Ui.dp(getContext(), 12));
        LinearLayout texts = Ui.column(getContext());
        texts.addView(Ui.tv(getContext(), ago, 14, Ui.ACCENT, true));
        texts.addView(Ui.label(getContext(), "共 " + count + " 条记录 · 私密记录只留本机"));
        LinearLayout.LayoutParams p = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.weight = 1;
        l.addView(texts, p);
        return l;
    }

    private View remindCard() {
        LinearLayout l = Ui.row(getContext());
        l.setBackground(Ui.round(0xFFFFF3DF, 14, getContext()));
        l.setPadding(Ui.dp(getContext(), 14), Ui.dp(getContext(), 10),
                Ui.dp(getContext(), 10), Ui.dp(getContext(), 10));
        TextView t = Ui.tv(getContext(), "有一阵子没导出备份了，换手机前建议存一份", 12,
                0xFF95661C, false);
        LinearLayout.LayoutParams p = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.weight = 1;
        l.addView(t, p);
        TextView go = Ui.button(getContext(), "去导出", 0xFFFFFFFF, 0xFF95661C, 9);
        go.setTextSize(12);
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.exportBackup(); }
        });
        l.addView(go);
        return l;
    }

    private View emptyCard() {
        LinearLayout l = Ui.column(getContext());
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setBackground(Ui.round(Ui.CARD, 18, getContext()));
        l.setPadding(Ui.dp(getContext(), 24), Ui.dp(getContext(), 38),
                Ui.dp(getContext(), 24), Ui.dp(getContext(), 38));
        l.addView(Ui.tv(getContext(), "还没有第一条", 17, Ui.INK, true));
        TextView d = Ui.tv(getContext(), "想到什么，抬手就发一条。\n文字、语音、照片、视频都行，时间会自动记下。",
                13, Ui.MUTED, false);
        d.setGravity(Gravity.CENTER);
        d.setLineSpacing(Ui.dp(getContext(), 4), 1f);
        d.setPadding(0, Ui.dp(getContext(), 10), 0, Ui.dp(getContext(), 18));
        l.addView(d);
        TextView b = Ui.button(getContext(), "写第一条", Ui.ACCENT, 0xFFFFFFFF, 12);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.goEditor(); }
        });
        l.addView(b);
        return l;
    }

    private View sectionHeader(String s) {
        LinearLayout l = Ui.row(getContext());
        l.setPadding(Ui.dp(getContext(), 2), Ui.dp(getContext(), 12), 0, Ui.dp(getContext(), 6));
        l.addView(Ui.tv(getContext(), s, 12, Ui.MUTED, true));
        return l;
    }

    private View dayHeader(long ms) {
        LinearLayout l = Ui.row(getContext());
        l.setPadding(Ui.dp(getContext(), 2), Ui.dp(getContext(), 14), 0, Ui.dp(getContext(), 8));
        l.addView(Ui.tv(getContext(), Fmt.dayTitle(ms), 13, Ui.INK, true));
        return l;
    }

    private View card(final Models.Entry e, boolean pinned) {
        LinearLayout c = Ui.column(getContext());
        c.setBackground(Ui.round(Ui.CARD, 16, getContext()));
        c.setPadding(Ui.dp(getContext(), 14), Ui.dp(getContext(), 13),
                Ui.dp(getContext(), 14), Ui.dp(getContext(), 13));
        LinearLayout.LayoutParams clp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, 0, Ui.dp(getContext(), 10));
        c.setLayoutParams(clp);

        final boolean mine = e.origin == 0 || h.prefs.deviceId().equals(e.deviceId);
        final boolean canManage = mine || h.isMyDeviceOwner();
        final String authorId = mine ? h.prefs.deviceId()
                : (e.deviceId == null ? "" : e.deviceId);
        final String who = mine ? h.prefs.deviceName() + "（本机）" : h.deviceName(authorId);

        LinearLayout head = Ui.row(getContext());
        head.setGravity(Gravity.CENTER_VERTICAL);
        if (h.selectMode) {
            TextView mark = Ui.tv(getContext(),
                    h.selectedIds.contains(e.id) ? "☑" : "☐", 20, Ui.ACCENT, true);
            mark.setTag("sel:" + e.id);
            mark.setPadding(0, 0, Ui.dp(getContext(), 8), 0);
            head.addView(mark);
        }
        head.addView(avatarView(authorId, h.deviceName(authorId), mine),
                Ui.lp(Ui.dp(getContext(), 28), Ui.dp(getContext(), 28)));
        TextView by = Ui.tv(getContext(),
                "  " + who + " · 发布于 " + Fmt.time(e.createdAt), 13, Ui.INK, true);
        by.setSingleLine(true);
        by.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams byLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        byLp.weight = 1;
        head.addView(by, byLp);
        if (canManage) {
            final boolean priv = Models.VIS_PRIVATE.equals(e.visibility);
            TextView tag = Ui.tv(getContext(), visibilityTag(e), 10,
                    priv ? Ui.MUTED : Ui.ACCENT, true);
            tag.setBackground(Ui.round(priv ? Ui.BG : Ui.ACCENT_SOFT, 8, getContext()));
            tag.setPadding(Ui.dp(getContext(), 7), Ui.dp(getContext(), 3),
                    Ui.dp(getContext(), 7), Ui.dp(getContext(), 3));
            tag.setSingleLine(true);
            tag.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tag.setMaxWidth(Ui.dp(getContext(), 132));
            LinearLayout.LayoutParams tlp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.setMargins(Ui.dp(getContext(), 5), 0, 0, 0);
            tag.setLayoutParams(tlp);
            tag.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { h.shareDialog(e); }
            });
            head.addView(tag);
        }
        if (pinned) head.addView(Ui.tv(getContext(), "  📌", 11, Ui.MUTED, true));
        c.addView(head);
        c.addView(Ui.space(getContext(), 6));

        String rich = e.text == null ? "" : e.text;
        if (!Rich.strip(rich).trim().isEmpty()) {
            TextView t = Ui.tv(getContext(), "", 15, Ui.INK, false);
            t.setText(Rich.parse(rich));       // 便签格式在时间轴上照样显示
            t.setLineSpacing(Ui.dp(getContext(), 4), 1f);
            c.addView(t);
            c.addView(Ui.space(getContext(), 8));
        }

        View media = mediaBlock(e);
        if (media != null) c.addView(media);
        for (Models.Att a : e.atts) {
            if (Models.AUDIO.equals(a.kind)) {
                c.addView(audioBar(a));
                c.addView(Ui.space(getContext(), 6));
            }
        }

        if (e.hasLocation()) {
            TextView loc = Ui.tv(getContext(), "⌖  " + Fmt.location(e), 12, Ui.ACCENT, true);
            loc.setPadding(0, Ui.dp(getContext(), 4), 0, 0);
            loc.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { h.locationActions(e); }
            });
            c.addView(loc);
        }

        // 方案 B：原稿完整保留在上方，下方只直接展开「最新那一次修改」的内容，
        // 中间的历史修改过程点「查看历史修改记录」弹窗查看。
        final Models.Revision latest = e.latestRevision();
        if (latest != null) {
            LinearLayout revBox = Ui.column(getContext());
            revBox.setBackground(Ui.round(Ui.BG, 12, getContext()));
            revBox.setPadding(Ui.dp(getContext(), 12), Ui.dp(getContext(), 10),
                    Ui.dp(getContext(), 12), Ui.dp(getContext(), 10));
            LinearLayout.LayoutParams rlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = Ui.dp(getContext(), 10);
            revBox.setLayoutParams(rlp);

            final String revWhoId = latest.who == null ? "" : latest.who;
            final boolean revMine = h.prefs.deviceId().equals(revWhoId);
            final String revBaseName = h.deviceName(revWhoId);
            final String revWho = revMine ? revBaseName + "（本机）" : revBaseName;

            LinearLayout revHead = Ui.row(getContext());
            revHead.setGravity(Gravity.CENTER_VERTICAL);
            revHead.addView(avatarView(revWhoId, revBaseName, revMine),
                    Ui.lp(Ui.dp(getContext(), 24), Ui.dp(getContext(), 24)));
            TextView rHead = Ui.tv(getContext(),
                    "  ✎ " + revWho + " · 修改于 " + Fmt.full(latest.at),
                    12, Ui.ACCENT, true);
            rHead.setSingleLine(true);
            rHead.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams rhLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
            rhLp.weight = 1;
            revHead.addView(rHead, rhLp);
            revBox.addView(revHead);

            String revRich = latest.text == null ? "" : latest.text;
            if (!Rich.strip(revRich).trim().isEmpty()) {
                TextView rt = Ui.tv(getContext(), "", 15, Ui.INK, false);
                rt.setText(Rich.parse(revRich));
                rt.setLineSpacing(Ui.dp(getContext(), 4), 1f);
                rt.setPadding(0, Ui.dp(getContext(), 6), 0, 0);
                revBox.addView(rt);
            }
            View revMedia = mediaBlockForAtts(e, latest.atts);
            if (revMedia != null) {
                LinearLayout.LayoutParams mp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                mp.topMargin = Ui.dp(getContext(), 6);
                revBox.addView(revMedia, mp);
            }
            for (Models.Att a : latest.atts) {
                if (Models.AUDIO.equals(a.kind)) {
                    View ab = audioBar(a);
                    LinearLayout.LayoutParams ap = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    ap.topMargin = Ui.dp(getContext(), 6);
                    revBox.addView(ab, ap);
                }
            }
            if (latest.hasLocation()) {
                final double rLat = latest.lat, rLon = latest.lon;
                TextView rLoc = Ui.tv(getContext(),
                        "⌖  " + Fmt.revisionLocation(latest), 12, Ui.ACCENT, true);
                rLoc.setPadding(0, Ui.dp(getContext(), 6), 0, 0);
                rLoc.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { h.openCoords(rLat, rLon); }
                });
                revBox.addView(rLoc);
            }
            c.addView(revBox);
        }

        // 权限：整条都是点击区；可见范围已经写在上面头部，这里只留一个改权限的入口
        if (canManage) {
            LinearLayout shareBox = Ui.row(getContext());
            shareBox.setBackground(Ui.round(Ui.ACCENT_SOFT, 12, getContext()));
            shareBox.setPadding(Ui.dp(getContext(), 14), Ui.dp(getContext(), 12),
                    Ui.dp(getContext(), 14), Ui.dp(getContext(), 12));
            shareBox.setClickable(true);
            TextView share = Ui.tv(getContext(), "👥  权限  ›", 15, Ui.ACCENT, true);
            LinearLayout.LayoutParams tp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.weight = 1;
            shareBox.addView(share, tp);
            shareBox.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { h.shareDialog(e); }
            });
            LinearLayout.LayoutParams sboxLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            sboxLp.topMargin = Ui.dp(getContext(), 10);
            c.addView(shareBox, sboxLp);
        }

        // 历史修改记录入口：点开查看从最初原稿到历次修改的完整过程
        final int edits = e.editCount();
        if (edits > 0) {
            String label = latest != null
                    ? ("✎  查看历史修改记录（共 " + edits + " 次） ›")
                    : ("✎  已修改 " + edits + " 次 · 最后 " + Fmt.time(e.editedAt)
                            + " 由 " + h.deviceName(e.editedBy));
            TextView t = Ui.tv(getContext(), label, 11, Ui.ACCENT, true);
            t.setPadding(0, Ui.dp(getContext(), 8), 0, 0);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { h.editLogDialog(e); }
            });
            c.addView(t);
        }
        // 已送达：只有作者本机看得到，别人同步过来的副本不显示
        if (mine) {
            final int n = h.db.deliveries(e.id).size();
            TextView t = Ui.tv(getContext(),
                    "👁  已送达 " + n + " 台设备 · 点开看名单", 11, Ui.MUTED, false);
            t.setPadding(0, Ui.dp(getContext(), edits > 0 ? 4 : 8), 0, 0);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { h.deliveryDialog(e); }
            });
            c.addView(t);
        }
        // 管理入口统一在外部 LongPressCard 上：长按整张卡片弹菜单
        return c;
    }

    /** 卡片头部的可见范围标签：本人设备可看 / 仅本人私密 / 指定给谁看 / 所有人可看。 */
    private String visibilityTag(Models.Entry e) {
        if (Models.VIS_ALL.equals(e.visibility)) return "所有人可看";
        if (Models.VIS_OWNERS.equals(e.visibility)) return "本人设备可看";
        if (Models.VIS_MEMBERS.equals(e.visibility)) {
            String[] ids = e.sharedTo == null || e.sharedTo.isEmpty()
                    ? new String[0] : e.sharedTo.split(",");
            int n = 0;
            String only = "";
            for (String s : ids) {
                if (s == null || s.trim().isEmpty()) continue;
                n++;
                only = s.trim();
            }
            if (n == 1) return "指定：" + h.deviceName(only);
            return "指定 " + n + " 台可看";
        }
        return "仅本人私密";
    }

    /**
     * 圆形头像：没设就画彩色底 + 名字首字，那只是占位不是定死的图。
     * 点自己的头像直接进「我的资料」换图 / 改名；点别人的只看资料，不能替别人改。
     */
    private View avatarView(final String deviceId, final String label, final boolean mine) {
        View v = Avatar.circle(getContext(), h.deviceAvatar(deviceId), deviceId, label);
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (h.selectMode) return;
                if (mine) h.goProfile();
                else otherProfile(deviceId);
            }
        });
        return v;
    }

    /** 别人的资料卡：头像、名字、机型，明确「只有本人能改自己那台」。 */
    private void otherProfile(String deviceId) {
        String name = h.deviceName(deviceId);
        LinearLayout box = Dlg.box(getContext());
        int sz = Ui.dp(getContext(), 76);
        View av = Avatar.circle(getContext(), h.deviceAvatar(deviceId), deviceId, name);
        LinearLayout.LayoutParams ap = Ui.lp(sz, sz);
        ap.gravity = Gravity.CENTER_HORIZONTAL;
        ap.topMargin = Ui.dp(getContext(), 8);
        ap.bottomMargin = Ui.dp(getContext(), 12);
        box.addView(av, ap);
        TextView t = Ui.tv(getContext(), name, 17, Ui.INK, true);
        t.setGravity(Gravity.CENTER);
        box.addView(t);
        Models.Device d = h.db.device(deviceId);
        TextView m = Ui.label(getContext(), (d == null || d.model == null ? "" : d.model + "  ·  ")
                + (d == null || d.joinedAt <= 0 ? "另一台设备" : "加入 " + Fmt.full(d.joinedAt)));
        m.setGravity(Gravity.CENTER);
        m.setPadding(0, Ui.dp(getContext(), 5), 0, 0);
        box.addView(m);
        TextView tip = Ui.label(getContext(),
                "头像和设备名由本人自己在那台设备上设置；这台设备只能看，不能替对方改。");
        tip.setPadding(0, Ui.dp(getContext(), 14), 0, Ui.dp(getContext(), 4));
        box.addView(tip);
        new AlertDialog.Builder(getContext())
                .setTitle("设备资料")
                .setView(box)
                .setPositiveButton("关闭", null)
                .show();
    }

    /** 图片 / 视频 / 实况缩略图横排；LIVE_VIDEO 不单独出现，由配套静图触发播放。 */
    private View mediaBlock(final Models.Entry e) {
        return mediaBlockForAtts(e, e.atts);
    }

    private View mediaBlockForAtts(final Models.Entry e, java.util.List<Models.Att> sourceAtts) {
        final java.util.ArrayList<Models.Att> vis = new java.util.ArrayList<>();
        if (sourceAtts != null) {
            for (Models.Att a : sourceAtts) {
                if (Models.IMAGE.equals(a.kind) || Models.VIDEO.equals(a.kind)
                        || Models.LIVE_STILL.equals(a.kind)) vis.add(a);
            }
        }
        if (vis.isEmpty()) return null;
        LinearLayout row = Ui.row(getContext());
        for (final Models.Att a : vis) {
            final int sz = Ui.dp(getContext(), 92);
            FrameLayout box = new FrameLayout(getContext());
            LinearLayout.LayoutParams bp = Ui.lp(sz, sz);
            bp.setMargins(0, 0, Ui.dp(getContext(), 6), Ui.dp(getContext(), 6));
            box.setLayoutParams(bp);

            ImageView iv = new ImageView(getContext());
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(Ui.LINE);
            File f = h.store.file(a.path);
            String path = f == null ? null : f.getAbsolutePath();
            Bitmap bm = Models.VIDEO.equals(a.kind)
                    ? Thumbs.videoFrame(path) : Thumbs.image(path, sz);
            if (bm != null) iv.setImageBitmap(bm);
            else iv.setImageDrawable(null);
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dp(getContext(), 10));
                }
            });
            iv.setClipToOutline(true);
            box.addView(iv, new FrameLayout.LayoutParams(sz, sz));

            boolean video = Models.VIDEO.equals(a.kind);
            boolean live = Models.LIVE_STILL.equals(a.kind) && findLiveVideo(e, a) != null;
            if (video || live) {
                TextView tag = Ui.tv(getContext(), live ? "实况" : "▶ 视频", 10,
                        0xFFFFFFFF, true);
                tag.setBackground(Ui.round(live ? Ui.LIVE : 0x99000000, 6, getContext()));
                tag.setPadding(Ui.dp(getContext(), 6), Ui.dp(getContext(), 3),
                        Ui.dp(getContext(), 6), Ui.dp(getContext(), 3));
                FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
                tp.setMargins(Ui.dp(getContext(), 5), 0, 0, Ui.dp(getContext(), 5));
                box.addView(tag, tp);
            }
            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { h.goViewer(e, a); }
            });
            row.addView(box);
        }
        HorizontalScrollView hs = new HorizontalScrollView(getContext());
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return hs;
    }

    public static Models.Att findLiveVideo(Models.Entry e, Models.Att still) {
        if (still.pairId == null || still.pairId.isEmpty()) return null;
        for (Models.Att a : e.atts) {
            if (Models.LIVE_VIDEO.equals(a.kind) && still.pairId.equals(a.pairId)) return a;
        }
        return null;
    }

    private View audioBar(final Models.Att a) {
        // 跟草稿里同一条语音条组件：整条可点、波形进度、秒数倒数
        File f = h.store.file(a.path);
        String path = f == null ? "" : f.getAbsolutePath();
        VoiceBar vb = new VoiceBar(getContext());
        vb.setData(path, a.durationMs);
        return vb;
    }

    @Override
    protected void onDetachedFromWindow() {
        alive = false;
        Sync.get().removePageListener(pageListener);
        Audio.stop();
        super.onDetachedFromWindow();
    }
}
