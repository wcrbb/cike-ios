package com.moment.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 草稿编辑态：微信式输入栏（语音 / 输入框 / ＋ / 发送）。
 * 「发送」只是把内容加进本页草稿区，不盖时间戳、不进时间轴，随时能改能删；
 * 顶部「发布」才是定稿。正文带便签格式，仍以字符串存盘。
 */
public class EditorPage extends LinearLayout implements MainActivity.PickSink {

    private final MainActivity h;
    private final Models.Draft d = new Models.Draft();
    private final Handler tick = new Handler(Looper.getMainLooper());

    private EditText edit;              // 上方草稿区：已发送的内容，可直接改
    private EditText input;             // 底部输入框：还没发送的内容
    private LinearLayout attachBox;     // 图片 / 视频，横排可滚
    private LinearLayout voiceBox;      // 语音条，一条一行，整行可点（不跟横向滚动抢触摸）
    private LinearLayout locRow;
    private LinearLayout visRow;
    private LinearLayout pendingBar;
    private VoiceBar pendingVoiceBar;
    private LinearLayout fmtBar;        // 选中文字时浮在输入栏上方的格式条
    private TextView voiceBtn;
    private TextView holdBtn;
    private TextView sendBtn;
    private TextView locBtn;            // 位置入口已挪进 ＋，这里只留空引用

    private Audio.Rec recorder;
    private Runnable recTimer;
    private File lastVoiceFile;
    private File pendingVoiceFile;
    private long pendingVoiceMs;

    // 选中文字的范围要提前记下来：弹菜单 / 弹窗会让输入框失焦、选区被系统清掉。
    private EditText fmtTarget;
    private int fmtA = -1, fmtB = -1;

    // 按住说话时的居中录音浮层
    private PopupWindow recPopup;
    private TextView recClock;
    private TextView recHint;
    private RecBars recBars;
    private boolean holdPressed = false;
    private boolean holdCancel = false;
    private float holdDownY = 0f;

    private boolean voiceMode = false;
    private boolean published = false;
    private boolean loaded = false;
    private String pendingText = "";
    /** 非 null = 正在修改一条已发布记录（作者本人或被授权的设备）。 */
    private final Models.Entry editing;

    public EditorPage(MainActivity a) { this(a, null); }

    public EditorPage(MainActivity a, Models.Entry existing) {
        super(a);
        h = a;
        editing = existing;
        setOrientation(VERTICAL);
        setBackgroundColor(Ui.BG);
        if (existing != null) loadFromEntry(existing);
        else load();
        build();
        loaded = true;
    }

    /** 把已发布记录灌进草稿区：原稿永远锁死不动；若改过则默认带入最新一版，也可一键切回原稿。 */
    private void loadFromEntry(Models.Entry e) {
        Models.Revision latest = e.latestRevision();
        if (latest != null) {
            fillDraftFrom(latest.text, latest.atts, latest.hasLocation(),
                    latest.lat, latest.lon, latest.accuracy, latest.address, latest.locationAt);
        } else {
            fillDraftFrom(e.text, e.atts, e.hasLocation(),
                    e.lat, e.lon, e.accuracy, e.address, e.locationAt);
        }
        d.visibility = e.visibility == null ? Models.VIS_OWNERS : e.visibility;
        d.sharedTo = e.sharedTo == null ? "" : e.sharedTo;
        d.editableTo = e.editableTo == null ? "" : e.editableTo;
        d.editAll = e.editAll;
    }

    private void fillDraftFrom(String text, List<Models.Att> srcAtts, boolean hasLoc,
                               double lat, double lon, float acc, String addr, long locAt) {
        d.text = text == null ? "" : text;
        d.atts.clear();
        if (srcAtts != null) {
            for (Models.Att src : srcAtts) {
                Models.Att a = src.copy();
                java.io.File f = h.store.file(a.path);
                if (f != null && f.exists() && !a.path.startsWith("/"))
                    a.path = f.getAbsolutePath();
                d.atts.add(a);
            }
        }
        d.hasLocation = hasLoc;
        if (hasLoc) {
            d.lat = lat;
            d.lon = lon;
            d.accuracy = acc;
            d.address = addr;
            d.locationAt = locAt;
        } else {
            d.lat = Double.NaN;
            d.lon = Double.NaN;
            d.accuracy = 0;
            d.address = null;
            d.locationAt = 0;
        }
    }

    private void build() {
        TextView back = Ui.iconButton(getContext(), "‹");
        back.setTextSize(24);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { h.goBackOne(); }
        });
        TextView publish = Ui.button(getContext(),
                editing == null ? "发布" : "保存修改", Ui.ACCENT, 0xFFFFFFFF, 10);
        publish.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 8));
        publish.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doPublish(); }
        });
        addView(Ui.toolbar(getContext(),
                editing == null ? "新的一条" : "修改这一条", back, publish));

        LinearLayout inner = Ui.column(getContext());
        inner.setPadding(Ui.dp(getContext(), 18), Ui.dp(getContext(), 10),
                Ui.dp(getContext(), 18), Ui.dp(getContext(), 24));

        inner.addView(Ui.label(getContext(),
                "发到「" + h.db.notebookName(h.prefs.notebook()) + "」"));
        inner.addView(Ui.space(getContext(), 10));

        visRow = Ui.column(getContext());
        inner.addView(visRow);
        inner.addView(Ui.space(getContext(), 12));

        if (editing == null) {
            // 发布前也能先指定「谁可以修改」，发布后在共享弹窗里随时改。
            final TextView perm = Ui.button(getContext(), "✎  谁可以修改  ›",
                    Ui.CARD, Ui.ACCENT, 10);
            perm.setTextSize(14);
            perm.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            perm.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 12),
                    Ui.dp(getContext(), 15), Ui.dp(getContext(), 12));
            perm.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { chooseEditPermission(perm); }
            });
            inner.addView(perm, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            inner.addView(Ui.space(getContext(), 12));
            refreshPermButton(perm);
        } else {
            visRow.setVisibility(GONE);
            TextView keep = Ui.label(getContext(),
                    "最初发布的原稿与附件会完整保留在上方 · 本次修改作为最新版本展示在下方");
            inner.addView(keep);
            if (!editing.revisions.isEmpty()) {
                TextView loadOrig = Ui.button(getContext(), "↺  填入最初原稿内容来改",
                        Ui.ACCENT_SOFT, Ui.ACCENT, 8);
                loadOrig.setTextSize(12);
                loadOrig.setPadding(Ui.dp(getContext(), 12), Ui.dp(getContext(), 7),
                        Ui.dp(getContext(), 12), Ui.dp(getContext(), 7));
                LinearLayout.LayoutParams olp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                olp.topMargin = Ui.dp(getContext(), 8);
                loadOrig.setLayoutParams(olp);
                loadOrig.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        fillDraftFrom(editing.text, editing.atts, editing.hasLocation(),
                                editing.lat, editing.lon, editing.accuracy,
                                editing.address, editing.locationAt);
                        edit.setText(Rich.parse(d.text));
                        edit.setSelection(edit.length());
                        refreshAttachments();
                        refreshLocation();
                        h.toast("已填入最初原稿内容");
                    }
                });
                inner.addView(loadOrig);
            }
            inner.addView(Ui.space(getContext(), 12));
        }

        LinearLayout sheet = Ui.column(getContext());
        sheet.setBackground(Ui.round(Ui.CARD, 16, getContext()));
        sheet.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 14));

        edit = Ui.input(getContext(), "发送的内容会出现在这里，随时能改…", 16);
        edit.setMinLines(5);
        edit.setText(Rich.parse(d.text));
        edit.setSelection(edit.length());
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                d.text = Rich.serialize(s);
                if (loaded) save();
            }
        });
        bindSelectionMenu(edit);
        sheet.addView(edit, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        attachBox = Ui.row(getContext());
        HorizontalScrollView hs = new HorizontalScrollView(getContext());
        hs.setHorizontalScrollBarEnabled(false);
        // HorizontalScrollView 继承 FrameLayout，子 View 必须是 FrameLayout.LayoutParams
        hs.addView(attachBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sheet.addView(hs);
        // 语音条单独竖排：整行都是热区，不会被横向滚动抢走点击
        voiceBox = Ui.column(getContext());
        sheet.addView(voiceBox, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        inner.addView(sheet);
        inner.addView(Ui.space(getContext(), 12));

        locRow = Ui.column(getContext());
        inner.addView(locRow);
        inner.addView(Ui.space(getContext(), 10));

        ScrollView sv = Ui.scroll(getContext(), inner);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        lp.weight = 1;
        addView(sv, lp);

        fmtBar = buildFmtBar();
        fmtBar.setVisibility(GONE);
        addView(fmtBar);
        addView(Ui.line(getContext()));
        addView(inputBar());

        if (pendingText != null && !pendingText.isEmpty())
            input.setText(Rich.parse(pendingText));
        updateSend();
        refreshAttachments();
        refreshLocation();
        refreshVisibility();
    }

    // ---------- 底部微信式输入栏 ----------

    private View inputBar() {
        LinearLayout bar = Ui.row(getContext());
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(Ui.dp(getContext(), 10), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 10), Ui.dp(getContext(), 9));

        voiceBtn = Ui.tv(getContext(), "🎤", 19, Ui.ACCENT, false);
        voiceBtn.setGravity(Gravity.CENTER);
        voiceBtn.setBackground(Ui.round(Ui.ACCENT_SOFT, 19, getContext()));
        voiceBtn.setClickable(true);
        voiceBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleVoiceMode(); }
        });
        bar.addView(voiceBtn, Ui.lp(Ui.dp(getContext(), 38), Ui.dp(getContext(), 38)));

        LinearLayout center = Ui.column(getContext());
        LinearLayout.LayoutParams cp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.weight = 1;
        cp.setMargins(Ui.dp(getContext(), 8), 0, Ui.dp(getContext(), 8), 0);

        input = Ui.input(getContext(), "说点什么…", 15);
        input.setMinLines(1);
        input.setMaxLines(4);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                pendingText = Rich.serialize(s);
                updateSend();
                if (loaded) save();
            }
        });
        bindSelectionMenu(input);
        center.addView(input, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        holdBtn = Ui.tv(getContext(), "按住 说话", 15, Ui.ACCENT, true);
        holdBtn.setGravity(Gravity.CENTER);
        holdBtn.setBackground(Ui.round(Ui.ACCENT_SOFT, 12, getContext()));
        holdBtn.setPadding(Ui.dp(getContext(), 10), Ui.dp(getContext(), 10),
                Ui.dp(getContext(), 10), Ui.dp(getContext(), 10));
        holdBtn.setVisibility(GONE);
        holdBtn.setOnTouchListener(new OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent ev) {
                int a = ev.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    holdPressed = true;
                    holdCancel = false;
                    holdDownY = ev.getY();
                    holdBtn.setPressed(true);
                    startHoldRecord();
                } else if (a == MotionEvent.ACTION_MOVE) {
                    // 手指上滑超过 70dp 进入「松开取消」，跟微信一致
                    boolean up = ev.getY() - holdDownY < -Ui.dp(getContext(), 70);
                    if (up != holdCancel) { holdCancel = up; paintRecState(); }
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    holdPressed = false;
                    holdBtn.setPressed(false);
                    stopHoldRecord(a == MotionEvent.ACTION_UP && !holdCancel);
                }
                return true;
            }
        });
        center.addView(holdBtn, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // 录好但还没「发送」的语音：一条能点开听的语音条；不要了就点 ×，不单设「重录」
        pendingBar = Ui.row(getContext());
        pendingBar.setVisibility(GONE);
        pendingVoiceBar = new VoiceBar(getContext());
        LinearLayout.LayoutParams vp = Ui.lp(0, Ui.dp(getContext(), 46));
        vp.weight = 1;
        pendingBar.addView(pendingVoiceBar, vp);
        TextView drop = Ui.tv(getContext(), "×", 17, Ui.MUTED, true);
        drop.setGravity(Gravity.CENTER);
        drop.setBackground(Ui.round(Ui.ACCENT_SOFT, 10, getContext()));
        drop.setClickable(true);
        LinearLayout.LayoutParams rp = Ui.lp(Ui.dp(getContext(), 34),
                Ui.dp(getContext(), 34));
        rp.leftMargin = Ui.dp(getContext(), 6);
        drop.setLayoutParams(rp);
        drop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (pendingVoiceFile != null && pendingVoiceFile.exists())
                    pendingVoiceFile.delete();
                pendingVoiceFile = null;
                pendingVoiceMs = 0;
                holdBtn.setText("按住 说话");
                refreshPendingBar();
                updateSend();
            }
        });
        pendingBar.addView(drop);
        LinearLayout.LayoutParams pp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.topMargin = Ui.dp(getContext(), 4);
        center.addView(pendingBar, pp);
        bar.addView(center, cp);

        sendBtn = Ui.button(getContext(), "＋", Ui.ACCENT_SOFT, Ui.ACCENT, 12);
        sendBtn.setTextSize(15);
        sendBtn.setMinWidth(Ui.dp(getContext(), 62));
        sendBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (hasPending()) doSend();
                else plusPanel();
            }
        });
        bar.addView(sendBtn, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    private boolean hasPending() {
        boolean text = pendingText != null
                && !Rich.strip(pendingText).trim().isEmpty();
        boolean typed = input != null
                && !Rich.strip(Rich.serialize(input.getText())).trim().isEmpty();
        return text || typed || pendingVoiceFile != null;
    }

    private void updateSend() {
        if (sendBtn == null) return;
        boolean has = hasPending();
        sendBtn.setText(has ? "发送" : "＋");
        sendBtn.setTextColor(has ? 0xFFFFFFFF : Ui.ACCENT);
        sendBtn.setBackground(Ui.round(has ? Ui.ACCENT : Ui.ACCENT_SOFT,
                12, getContext()));
    }

    /** 点「发送」：文字追加到上方草稿区、录好的语音加入附件，都不发布。 */
    private void doSend() {
        String t = Rich.serialize(input.getText());
        if (!Rich.strip(t).trim().isEmpty()) {
            String old = d.text == null ? "" : d.text;
            String merged = old.isEmpty() ? t : old + "\n" + t;
            d.text = merged;
            edit.setText(Rich.parse(merged));
            edit.setSelection(edit.length());
        }
        input.setText("");
        pendingText = "";
        if (pendingVoiceFile != null) {
            Models.Att a = h.store.fromRecorded(pendingVoiceFile, pendingVoiceMs);
            d.atts.add(a);
            pendingVoiceFile = null;
            pendingVoiceMs = 0;
            holdBtn.setText("按住 说话");
            refreshPendingBar();
        }
        refreshAttachments();
        updateSend();
        save();
    }

    private void toggleVoiceMode() {
        voiceMode = !voiceMode;
        input.setVisibility(voiceMode ? GONE : VISIBLE);
        holdBtn.setVisibility(voiceMode ? VISIBLE : GONE);
        voiceBtn.setText(voiceMode ? "⌨" : "🎤");
        refreshPendingBar();
        updateSend();
    }

    private void refreshPendingBar() {
        if (pendingBar == null) return;
        boolean show = voiceMode && pendingVoiceFile != null
                && pendingVoiceFile.exists();
        pendingBar.setVisibility(show ? VISIBLE : GONE);
        if (show && pendingVoiceBar != null)
            pendingVoiceBar.setData(pendingVoiceFile.getAbsolutePath(), pendingVoiceMs);
    }

    // ---------- ＋ 面板：相册 / 拍摄 / 位置 / 格式 ----------

    private void plusPanel() {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = Dlg.box(getContext());
        body.addView(Dlg.item(getContext(), "▣  相册", "进手机自带的图库，照片和视频一起选、可多选",
                false, new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        h.pick("*/*", MainActivity.PICK_MEDIA, EditorPage.this);
                    }
                }));
        body.addView(Dlg.item(getContext(), "◉  拍摄", "调系统相机，拍照或录像",
                false, new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        capturePanel();
                    }
                }));
        body.addView(Dlg.item(getContext(), "⌖  位置", "只取一次，界面上只显示地名",
                false, new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        addLocation();
                    }
                }));
        body.addView(Dlg.item(getContext(), "Aa  文字格式",
                "选中一段文字后，格式条会浮在输入栏上方；这里也能随时调出",
                false, new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        showFmtBar(edit);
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
        holder[0] = Dlg.show(getContext(), "添加", body);
    }

    private void capturePanel() {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = Dlg.box(getContext());
        body.addView(Dlg.item(getContext(), "📷  拍照", "调系统相机拍一张", false,
                new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        h.capture(false, EditorPage.this);
                    }
                }));
        body.addView(Dlg.item(getContext(), "🎬  录像", "调系统相机录一段视频", false,
                new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        h.capture(true, EditorPage.this);
                    }
                }));
        holder[0] = Dlg.show(getContext(), "拍摄", body);
    }

    // ---------- 格式条：浮在输入栏上方，不遮挡正文，点一下立刻生效 ----------

    private LinearLayout buildFmtBar() {
        LinearLayout bar = Ui.column(getContext());
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(Ui.dp(getContext(), 12), Ui.dp(getContext(), 6),
                Ui.dp(getContext(), 12), Ui.dp(getContext(), 8));

        LinearLayout head = Ui.row(getContext());
        TextView tip = Ui.label(getContext(), "选中文字后在这里改 · 可连续叠加");
        LinearLayout.LayoutParams tp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.weight = 1;
        head.addView(tip, tp);
        TextView close = Ui.tv(getContext(), "收起 ×", 12, Ui.ACCENT, true);
        close.setPadding(Ui.dp(getContext(), 10), Ui.dp(getContext(), 4),
                Ui.dp(getContext(), 2), Ui.dp(getContext(), 4));
        close.setClickable(true);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hideFmtBar(); }
        });
        head.addView(close);
        bar.addView(head);

        LinearLayout r1 = Ui.row(getContext());
        r1.addView(chip("B 加粗", Rich.BOLD, 0));
        r1.addView(chip("U 画线", Rich.UNDERLINE, 0));
        r1.addView(chip("▮ 荧光", Rich.HIGHLIGHT, 0));
        r1.addView(chip("复制", 0, 0));
        r1.addView(chip("默认色", Rich.COLOR, Rich.COLOR_DEFAULT));
        bar.addView(r1);

        TextView cap = Ui.label(getContext(), "字体颜色 · 12 色（点一下就生效，可反复换）");
        cap.setPadding(0, Ui.dp(getContext(), 8), 0, Ui.dp(getContext(), 2));
        bar.addView(cap);
        for (int row = 0; row < 2; row++) {
            LinearLayout lr = Ui.row(getContext());
            for (int k = 0; k < 6; k++) {
                final int idx = row * 6 + k;
                TextView sw = swatch(Rich.COLORS[idx], Rich.COLOR_NAMES[idx]);
                sw.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        applyFmt(Rich.COLOR, Rich.COLORS[idx]);
                        h.toast("已改成「" + Rich.COLOR_NAMES[idx] + "」");
                    }
                });
                lr.addView(sw);
            }
            bar.addView(lr);
        }
        return bar;
    }

    private TextView chip(String label, final int kind, final int color) {
        TextView t = Ui.button(getContext(), label, Ui.ACCENT_SOFT, Ui.ACCENT, 8);
        t.setTextSize(12);
        LinearLayout.LayoutParams lp = Ui.lp(0, Ui.dp(getContext(), 34));
        lp.weight = 1;
        lp.leftMargin = Ui.dp(getContext(), 3);
        lp.rightMargin = Ui.dp(getContext(), 3);
        lp.topMargin = Ui.dp(getContext(), 6);
        t.setLayoutParams(lp);
        t.setPadding(Ui.dp(getContext(), 2), 0, Ui.dp(getContext(), 2), 0);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (kind == 0) copySelection();
                else applyFmt(kind, color);
            }
        });
        return t;
    }

    private TextView swatch(int color, String name) {
        TextView t = Ui.tv(getContext(), "", 11, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.round(color, 9, getContext()));
        LinearLayout.LayoutParams lp = Ui.lp(0, Ui.dp(getContext(), 30));
        lp.weight = 1;
        lp.leftMargin = Ui.dp(getContext(), 3);
        lp.rightMargin = Ui.dp(getContext(), 3);
        lp.topMargin = Ui.dp(getContext(), 4);
        t.setLayoutParams(lp);
        t.setClickable(true);
        t.setContentDescription(name);
        return t;
    }

    private void showFmtBar(EditText target) {
        int a = target.getSelectionStart(), b = target.getSelectionEnd();
        if (a < 0 || b <= a) {
            h.toast("先长按选中一段文字，再点格式");
            return;
        }
        fmtTarget = target;
        fmtA = a;
        fmtB = b;
        if (fmtBar != null) fmtBar.setVisibility(VISIBLE);
    }

    private void hideFmtBar() {
        if (fmtBar != null) fmtBar.setVisibility(GONE);
        fmtTarget = null;
        fmtA = -1;
        fmtB = -1;
    }

    /** 优先用最新选区（用户可能拖过选择柄），否则用弹菜单时记下来的那份。 */
    private int[] currentSelection() {
        if (fmtTarget == null) return null;
        int a = fmtTarget.getSelectionStart(), b = fmtTarget.getSelectionEnd();
        if (a >= 0 && b > a && b <= fmtTarget.length()) { fmtA = a; fmtB = b; }
        if (fmtA < 0 || fmtB <= fmtA || fmtB > fmtTarget.length()) return null;
        return new int[]{fmtA, fmtB};
    }

    private void applyFmt(int kind, int color) {
        int[] sel = currentSelection();
        if (sel == null || !Rich.apply(fmtTarget, sel[0], sel[1], kind, color)) {
            h.toast("先长按选中一段文字");
            return;
        }
        try { fmtTarget.setSelection(sel[0], sel[1]); } catch (Exception ignored) {}
        if (fmtTarget == edit) d.text = Rich.serialize(edit.getText());
        else pendingText = Rich.serialize(input.getText());
        save();
    }

    private void copySelection() {
        int[] sel = currentSelection();
        if (sel == null) return;
        String s = fmtTarget.getText().subSequence(sel[0], sel[1]).toString();
        ClipboardManager cm = (ClipboardManager) getContext()
                .getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("moment", s));
        h.toast("已复制");
    }

    /**
     * 长按选中文字：把选区先记下来，再浮出我们的格式条。
     * 系统菜单里不再塞 5 个自定义项 —— 定制系统会把放不下的项吞进溢出菜单，
     * 之前「没有画线」「点颜色提示先选中」都是这么来的。
     */
    private void bindSelectionMenu(final EditText et) {
        et.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode m, Menu menu) {
                int a = et.getSelectionStart(), b = et.getSelectionEnd();
                if (b > a) {
                    fmtTarget = et;
                    fmtA = a;
                    fmtB = b;
                    if (fmtBar != null) fmtBar.setVisibility(VISIBLE);
                }
                menu.add(0, 1, 0, "复制");
                menu.add(0, 2, 0, "全选");
                menu.findItem(1).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                menu.findItem(2).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode m, Menu menu) { return false; }
            @Override public boolean onActionItemClicked(ActionMode m, MenuItem item) {
                if (item.getItemId() == 1) {
                    fmtTarget = et;
                    fmtA = et.getSelectionStart();
                    fmtB = et.getSelectionEnd();
                    copySelection();
                    m.finish();
                    return true;
                }
                if (item.getItemId() == 2) {
                    et.selectAll();
                    fmtTarget = et;
                    fmtA = 0;
                    fmtB = et.length();
                    if (fmtBar != null) fmtBar.setVisibility(VISIBLE);
                    return true;
                }
                return false;
            }
            @Override public void onDestroyActionMode(ActionMode m) {}
        });
    }

    // ---------- 发布前也能指定「谁可以修改」 ----------

    private void refreshPermButton(TextView perm) {
        if (d.editAll) {
            perm.setText("✎  谁可以修改：群内所有设备  ›");
            return;
        }
        int n = 0;
        for (String x : (d.editableTo == null ? "" : d.editableTo).split(","))
            if (!x.isEmpty()) n++;
        perm.setText(n > 0 ? "✎  谁可以修改：已指定 " + n + " 台  ›"
                : "✎  谁可以修改  ›   （默认锁死）");
    }

    private void chooseEditPermission(final TextView perm) {
        final ArrayList<Models.Device> others = new ArrayList<>();
        for (Models.Device x : h.db.devices(true))
            if (!x.id.equals(h.prefs.deviceId())) others.add(x);
        EditPermDialog.show(getContext(), others,
                d.editableTo == null ? "" : d.editableTo, d.editAll,
                Models.VIS_ALL.equals(d.visibility), new EditPermDialog.Pick() {
                    @Override public void onPick(String editableTo, boolean editAll) {
                        d.editableTo = editableTo;
                        d.editAll = editAll;
                        save();
                        refreshPermButton(perm);
                        h.toast("发布后也能在「权限」里改这项权限");
                    }
                });
    }

    // ---------- 发布时选「谁可以看」 ----------

    private String visSummary() {
        if (Models.VIS_ALL.equals(d.visibility)) return "所有人全部可看";
        if (Models.VIS_PRIVATE.equals(d.visibility)) return "仅本人私密";
        if (Models.VIS_MEMBERS.equals(d.visibility)) {
            int n = 0;
            if (d.sharedTo != null)
                for (String s : d.sharedTo.split(",")) if (!s.isEmpty()) n++;
            return "指定 " + n + " 台可看";
        }
        return "本人设备可看（默认）";
    }

    private void refreshVisibility() {
        visRow.removeAllViews();
        LinearLayout l = Ui.row(getContext());
        l.setBackground(Ui.round(Ui.ACCENT_SOFT, 14, getContext()));
        l.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 14), Ui.dp(getContext(), 14));
        l.setClickable(true);
        TextView t = Ui.tv(getContext(), "👥  谁可以看：" + visSummary() + "  ›", 15, Ui.ACCENT, true);
        LinearLayout.LayoutParams p = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.weight = 1;
        l.addView(t, p);
        TextView ch = Ui.button(getContext(), "修改", 0xFFFFFFFF, Ui.ACCENT, 10);
        ch.setTextSize(14);
        ch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askVisibility(); }
        });
        l.addView(ch);
        l.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askVisibility(); }
        });
        visRow.addView(l, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void askVisibility() {
        final List<Models.Device> ds = h.db.devices(true);
        final ArrayList<Models.Device> others = new ArrayList<>();
        for (Models.Device x : ds) {
            if (!x.id.equals(h.prefs.deviceId())) others.add(x);
        }
        VisDialog.show(getContext(), others, d.visibility, d.sharedTo,
                new Runnable() {
                    @Override public void run() { h.goDevices(); }
                },
                new VisDialog.Pick() {
                    @Override public void onPick(String vis, String sharedTo) {
                        d.visibility = vis;
                        d.sharedTo = sharedTo;
                        refreshVisibility();
                        save();
                        h.toast(Models.VIS_PRIVATE.equals(vis) ? "已设为仅本人私密"
                                : Models.VIS_ALL.equals(vis) ? "已设为所有人全部可看"
                                : Models.VIS_OWNERS.equals(vis) ? "已设为本人设备可看"
                                : "已设为指定设备可见");
                    }
                });
    }

    // ---------- 附件 ----------

    private void refreshAttachments() {
        attachBox.removeAllViews();
        voiceBox.removeAllViews();
        int media = 0, voices = 0;
        for (Models.Att a : d.atts) {
            if (Models.AUDIO.equals(a.kind)) voices++; else media++;
        }
        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                media == 0 ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT);
        if (media > 0) boxLp.setMargins(0, Ui.dp(getContext(), 10), 0, 0);
        attachBox.setLayoutParams(boxLp);
        LinearLayout.LayoutParams vl = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                voices == 0 ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT);
        if (voices > 0) vl.setMargins(0, Ui.dp(getContext(), 10), 0, 0);
        voiceBox.setLayoutParams(vl);

        for (final Models.Att a : new ArrayList<>(d.atts)) {
            if (Models.AUDIO.equals(a.kind)) {
                // 一条语音占一整行：整行可点，不跟横向滚动抢触摸；不再有「重录」小角标
                LinearLayout row = Ui.row(getContext());
                VoiceBar vb = new VoiceBar(getContext());
                vb.setData(a.path, a.durationMs);
                LinearLayout.LayoutParams vp = Ui.lp(0, Ui.dp(getContext(), 46));
                vp.weight = 1;
                row.addView(vb, vp);
                TextView del = smallDel();
                del.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        File f = new File(a.path);
                        if (f.exists()) f.delete();
                        d.atts.remove(a);
                        refreshAttachments();
                        save();
                    }
                });
                LinearLayout.LayoutParams dp = Ui.lp(Ui.dp(getContext(), 32),
                        Ui.dp(getContext(), 32));
                dp.leftMargin = Ui.dp(getContext(), 6);
                row.addView(del, dp);
                LinearLayout.LayoutParams rp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.bottomMargin = Ui.dp(getContext(), 6);
                voiceBox.addView(row, rp);
                continue;
            }

            final int sz = Ui.dp(getContext(), 76);
            FrameLayout box = new FrameLayout(getContext());
            LinearLayout.LayoutParams bp = Ui.lp(sz, sz);
            bp.setMargins(0, 0, Ui.dp(getContext(), 8), 0);
            box.setLayoutParams(bp);
            ImageView iv = new ImageView(getContext());
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(Ui.LINE);
            File f = new File(a.path);
            Bitmap bm = (Models.VIDEO.equals(a.kind) || Models.LIVE_VIDEO.equals(a.kind))
                    ? Thumbs.videoFrame(f.getAbsolutePath())
                    : Thumbs.image(f.getAbsolutePath(), sz);
            iv.setImageBitmap(bm);
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(),
                            Ui.dp(getContext(), 10));
                }
            });
            iv.setClipToOutline(true);
            box.addView(iv, new FrameLayout.LayoutParams(sz, sz));
            if (Models.LIVE_STILL.equals(a.kind) || Models.LIVE_VIDEO.equals(a.kind)) {
                TextView tag = Ui.tv(getContext(), "实况", 10, 0xFFFFFFFF, true);
                tag.setBackground(Ui.round(Ui.LIVE, 5, getContext()));
                tag.setPadding(Ui.dp(getContext(), 5), Ui.dp(getContext(), 2),
                        Ui.dp(getContext(), 5), Ui.dp(getContext(), 2));
                FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
                tp.setMargins(Ui.dp(getContext(), 4), 0, 0, Ui.dp(getContext(), 4));
                box.addView(tag, tp);
            }
            TextView del = Ui.tv(getContext(), "×", 16, 0xFFFFFFFF, true);
            del.setGravity(Gravity.CENTER);
            del.setBackground(Ui.round(0xCC222222, 12, getContext()));
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    File g = new File(a.path);
                    if (g.exists()) g.delete();
                    d.atts.remove(a);
                    refreshAttachments();
                    save();
                }
            });
            FrameLayout.LayoutParams dp = new FrameLayout.LayoutParams(
                    Ui.dp(getContext(), 24), Ui.dp(getContext(), 24),
                    Gravity.TOP | Gravity.END);
            box.addView(del, dp);
            attachBox.addView(box);
        }
    }

    private TextView smallDel() {
        TextView t = Ui.tv(getContext(), "×", 17, Ui.MUTED, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.round(Ui.ACCENT_SOFT, 10, getContext()));
        t.setClickable(true);
        return t;
    }

    @Override
    public void onPicked(int code, List<Uri> uris) {
        int ok = 0;
        for (Uri u : uris) {
            String kind = guessKind(u);
            Models.Att a = h.store.importUri(u, kind);
            if (a != null) { d.atts.add(a); ok++; }
        }
        if (ok > 0) { refreshAttachments(); save(); }
        else h.toast("读取文件失败，换一个试试");
    }

    private String guessKind(Uri u) {
        if (u == null) return Models.IMAGE;
        String mime = null;
        try { mime = h.getContentResolver().getType(u); } catch (Exception ignored) {}
        String name = u.getLastPathSegment();
        boolean video = (mime != null && mime.startsWith("video"))
                || (name != null && (name.endsWith(".mp4") || name.endsWith(".3gp")
                        || name.endsWith(".mov") || name.endsWith(".webm")));
        return video ? Models.VIDEO : Models.IMAGE;
    }

    // ---------- 录音：按住说、松手停、上滑取消；屏幕中间有微信式录音浮层 ----------

    private void startHoldRecord() {
        if (recorder != null && recorder.isRecording()) return;
        showRecPopup();
        h.needAudio(new Runnable() {
            @Override public void run() {
                // 权限弹窗期间用户已经松手，就不要再开始录了
                if (!holdPressed) { hideRecPopup(); return; }
                lastVoiceFile = new File(h.store.draftDir,
                        "voice-" + System.currentTimeMillis() + ".m4a");
                recorder = new Audio.Rec();
                if (!recorder.start(lastVoiceFile)) {
                    recorder = null;
                    hideRecPopup();
                    holdBtn.setText("按住 说话");
                    h.toast("无法开始录音，检查麦克风权限");
                    return;
                }
                startTimer();
            }
        });
    }

    private void stopHoldRecord(boolean keep) {
        hideRecPopup();
        if (recorder == null || !recorder.isRecording()) {
            holdBtn.setText("按住 说话");
            return;
        }
        long ms = recorder.stop();
        File f = lastVoiceFile;
        recorder = null;
        stopTimer();
        if (!keep || ms < 800 || f == null || !f.exists() || f.length() == 0) {
            if (f != null && f.exists()) f.delete();
            holdBtn.setText("按住 说话");
            if (!keep) h.toast("已取消录音");
            else h.toast("太短了，没有录上");
            refreshPendingBar();
            return;
        }
        if (pendingVoiceFile != null && pendingVoiceFile.exists())
            pendingVoiceFile.delete();
        pendingVoiceFile = f;
        pendingVoiceMs = ms;
        holdBtn.setText("已录好 " + Fmt.duration(ms) + " · 点发送加入");
        refreshPendingBar();   // 语音条立刻能点开听
        updateSend();
    }

    private void startTimer() {
        stopTimer();
        recTimer = new Runnable() {
            @Override public void run() {
                if (recorder == null || !recorder.isRecording()) return;
                long ms = recorder.elapsed();
                if (recClock != null) recClock.setText(Fmt.duration(ms));
                if (recBars != null) recBars.push(recorder.amplitude());
                holdBtn.setText(holdCancel ? "松开取消"
                        : "● 录音中 " + Fmt.duration(ms) + " · 松手停");
                if (ms >= 60_000) {   // 最长 60 秒，避免忘了松手一直录
                    holdPressed = false;
                    stopHoldRecord(true);
                    return;
                }
                tick.postDelayed(this, 100);
            }
        };
        tick.post(recTimer);
    }

    private void stopTimer() {
        if (recTimer != null) tick.removeCallbacks(recTimer);
        recTimer = null;
    }

    /** 屏幕中间的录音面板：话筒、计时、实时音量柱、松手 / 上滑取消提示。 */
    private void showRecPopup() {
        hideRecPopup();
        LinearLayout card = Ui.column(getContext());
        card.setBackground(Ui.round(0xE62B2B33, 18, getContext()));
        card.setPadding(Ui.dp(getContext(), 28), Ui.dp(getContext(), 20),
                Ui.dp(getContext(), 28), Ui.dp(getContext(), 20));
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView mic = Ui.tv(getContext(), "🎤", 34, 0xFFFFFFFF, false);
        mic.setGravity(Gravity.CENTER);
        card.addView(mic);
        recClock = Ui.tv(getContext(), "0:00", 22, 0xFFFFFFFF, true);
        recClock.setGravity(Gravity.CENTER);
        recClock.setPadding(0, Ui.dp(getContext(), 8), 0, Ui.dp(getContext(), 4));
        card.addView(recClock);
        recBars = new RecBars(getContext());
        LinearLayout.LayoutParams bp = Ui.lp(Ui.dp(getContext(), 180),
                Ui.dp(getContext(), 34));
        bp.topMargin = Ui.dp(getContext(), 4);
        card.addView(recBars, bp);
        recHint = Ui.tv(getContext(), "松手结束 · 上滑取消", 13, 0xFFD8D5E4, false);
        recHint.setGravity(Gravity.CENTER);
        recHint.setPadding(0, Ui.dp(getContext(), 12), 0, 0);
        card.addView(recHint);

        FrameLayout wrap = new FrameLayout(getContext());
        wrap.setBackgroundColor(0x66000000);
        wrap.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        recPopup = new PopupWindow(wrap, ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT, false);
        recPopup.setFocusable(false);
        recPopup.setTouchable(false);       // 不抢「按住说话」的 MOVE / UP
        recPopup.setOutsideTouchable(false);
        recPopup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        try {
            recPopup.showAtLocation(this, Gravity.CENTER, 0, 0);
        } catch (Exception e) {
            hideRecPopup();
        }
    }

    private void paintRecState() {
        if (recHint == null) return;
        if (holdCancel) {
            recHint.setText("松开手指，取消这段录音");
            recHint.setTextColor(0xFFFF8A80);
            if (recPopup != null && recPopup.getContentView() != null)
                recPopup.getContentView().setBackgroundColor(0x99401717);
        } else {
            recHint.setText("松手结束 · 上滑取消");
            recHint.setTextColor(0xFFD8D5E4);
            if (recPopup != null && recPopup.getContentView() != null)
                recPopup.getContentView().setBackgroundColor(0x66000000);
        }
    }

    private void hideRecPopup() {
        try { if (recPopup != null) recPopup.dismiss(); } catch (Exception ignored) {}
        recPopup = null;
        recClock = null;
        recHint = null;
        recBars = null;
    }

    /** 录音浮层里的实时音量柱。 */
    static final class RecBars extends View {
        private final float[] vals = new float[22];
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        RecBars(Context c) {
            super(c);
            p.setColor(0xFF9C8CFF);
            p.setStyle(Paint.Style.FILL);
            for (int i = 0; i < vals.length; i++) vals[i] = 0.14f;
        }

        void push(int amp) {
            float v = Math.min(1f, amp / 9000f);
            if (v < 0.14f) v = 0.14f + (float) Math.random() * 0.12f;
            System.arraycopy(vals, 1, vals, 0, vals.length - 1);
            vals[vals.length - 1] = v;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int n = vals.length, w = getWidth(), h = getHeight();
            float gap = Ui.dp(getContext(), 2.2f);
            float bw = (w - gap * (n - 1)) / n;
            if (bw < 1) bw = 1;
            for (int i = 0; i < n; i++) {
                float bh = Math.max(Ui.dp(getContext(), 3), vals[i] * h);
                float left = i * (bw + gap), top = (h - bh) / 2f;
                canvas.drawRoundRect(left, top, left + bw, top + bh, bw / 2, bw / 2, p);
            }
        }
    }

    // ---------- 位置 ----------

    private void addLocation() {
        if (d.hasLocation) {
            d.hasLocation = false;
            d.lat = Double.NaN;
            d.lon = Double.NaN;
            d.accuracy = 0;
            d.address = null;
            d.locationAt = 0;
            refreshLocation();
            save();
            return;
        }
        if (!Loc.systemLocationOn(getContext())) {
            h.toast(Loc.failText(Loc.FAIL_SYSTEM_OFF));
            return;
        }
        h.needLocation(new Runnable() {
            @Override public void run() {
                Loc.once(getContext(), new Loc.Callback() {
                    @Override public void done(double lat, double lon, float acc) {
                        d.hasLocation = true;
                        d.lat = lat;
                        d.lon = lon;
                        d.accuracy = acc;
                        d.address = null;
                        d.locationAt = System.currentTimeMillis();
                        refreshLocation();
                        save();
                        resolvePlace();
                    }
                    @Override public void fail(int reason) {
                        refreshLocation();
                        h.toast(Loc.failText(reason));
                    }
                });
            }
        });
    }

    private void resolvePlace() {
        if (!d.hasLocation) return;
        final double lat = d.lat, lon = d.lon;
        Geo.place(lat, lon, h.prefs.amapKey(), new Geo.Callback() {
            @Override public void done(String place) {
                if (!d.hasLocation || d.lat != lat || d.lon != lon) return;
                if (place == null || place.trim().isEmpty()) return;
                d.address = place.trim();
                refreshLocation();
                save();
            }
        });
    }

    private void askPlaceName() {
        final EditText et = new EditText(getContext());
        et.setHint("给这个地点起个名字");
        if (d.address != null) et.setText(d.address);
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("地点名字")
                .setMessage("只显示名字；经纬度会留在底层，用来在地图里打开，界面上不显示。")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface x, int w) {
                        d.address = et.getText().toString().trim();
                        if (d.address.isEmpty()) d.address = null;
                        refreshLocation();
                        save();
                    }
                }).show();
    }

    private void refreshLocation() {
        locRow.removeAllViews();
        if (locBtn != null) locBtn.setText(d.hasLocation ? "⌖ 已带位置" : "⌖ 位置");
        if (!d.hasLocation) {
            locRow.addView(Ui.label(getContext(), "这条不带位置"));
            return;
        }
        LinearLayout l = Ui.row(getContext());
        l.setBackground(Ui.round(Ui.ACCENT_SOFT, 12, getContext()));
        l.setPadding(Ui.dp(getContext(), 12), Ui.dp(getContext(), 10),
                Ui.dp(getContext(), 8), Ui.dp(getContext(), 10));
        String shown = (d.address == null || d.address.trim().isEmpty())
                ? "已记录位置 · 点一下命名" : d.address.trim();
        TextView t = Ui.tv(getContext(), "⌖  " + shown, 13, Ui.ACCENT, true);
        LinearLayout.LayoutParams p = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.weight = 1;
        l.addView(t, p);
        TextView rename = Ui.button(getContext(), "命名", 0xFFFFFFFF, Ui.ACCENT, 8);
        rename.setTextSize(12);
        rename.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askPlaceName(); }
        });
        l.addView(rename);
        TextView rm = Ui.button(getContext(), "移除", Ui.ACCENT_SOFT, Ui.ACCENT, 8);
        rm.setTextSize(12);
        LinearLayout.LayoutParams rp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.leftMargin = Ui.dp(getContext(), 6);
        rm.setLayoutParams(rp);
        rm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { addLocation(); }
        });
        l.addView(rm);
        l.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askPlaceName(); }
        });
        locRow.addView(l);
    }

    // ---------- 发布 ----------

    private void doPublish() {
        // 打了字 / 录了音却没点发送，发布时自动并进去，不丢内容
        if (hasPending()) doSend();
        d.text = Rich.serialize(edit.getText());
        if (Rich.strip(d.text).trim().isEmpty() && d.atts.isEmpty()) {
            h.toast("写点什么，或加一张照片 / 一段语音再发布");
            return;
        }
        if (recorder != null && recorder.isRecording()) {
            h.toast("先松开录音再发布");
            return;
        }
        if (editing != null) {
            // 修改已发布记录：只交正文/附件/位置，首次时间与权限由 MainActivity 原样保留
            published = true;
            h.saveEdit(editing.id, d);
            return;
        }
        Models.Entry e = new Models.Entry();
        e.text = d.text;
        e.atts.addAll(d.atts);
        e.visibility = d.visibility;
        e.sharedTo = d.sharedTo;
        e.editableTo = d.editableTo == null ? "" : d.editableTo;
        e.editAll = d.editAll;
        if (d.hasLocation) {
            e.lat = d.lat;
            e.lon = d.lon;
            e.accuracy = d.accuracy;
            e.address = d.address;
            e.locationAt = d.locationAt;
        }
        published = true;
        h.publish(e);
    }

    // ---------- 草稿持久化 ----------

    private void save() {
        // 修改已发布记录时不碰「新的一条」草稿，避免把旧内容带进下一条
        if (published || editing != null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("text", d.text);
            o.put("pending", pendingText == null ? "" : pendingText);
            o.put("has_location", d.hasLocation);
            if (d.hasLocation) {
                o.put("lat", d.lat);
                o.put("lon", d.lon);
                o.put("accuracy", (double) d.accuracy);
                o.put("location_at", d.locationAt);
            }
            JSONArray arr = new JSONArray();
            for (Models.Att a : d.atts) {
                JSONObject j = new JSONObject();
                j.put("id", a.id);
                j.put("kind", a.kind);
                j.put("path", a.path);
                j.put("mime", a.mime == null ? "" : a.mime);
                j.put("sha256", a.sha256 == null ? "" : a.sha256);
                j.put("pair_id", a.pairId == null ? "" : a.pairId);
                j.put("duration_ms", a.durationMs);
                j.put("size_bytes", a.sizeBytes);
                j.put("width", a.width);
                j.put("height", a.height);
                arr.put(j);
            }
            o.put("atts", arr);
            o.put("visibility", d.visibility);
            o.put("shared_to", d.sharedTo);
            o.put("editable_to", d.editableTo == null ? "" : d.editableTo);
            o.put("edit_all", d.editAll);
            if (d.address != null) o.put("address", d.address);
            h.prefs.draft(o.toString());
        } catch (Exception ignored) {
        }
    }

    private void load() {
        String s = h.prefs.draft();
        if (s == null || s.isEmpty()) return;
        try {
            JSONObject o = new JSONObject(s);
            d.text = o.optString("text", "");
            pendingText = o.optString("pending", "");
            d.hasLocation = o.optBoolean("has_location", false);
            if (d.hasLocation) {
                d.lat = o.optDouble("lat", Double.NaN);
                d.lon = o.optDouble("lon", Double.NaN);
                d.accuracy = (float) o.optDouble("accuracy", 0);
                d.locationAt = o.optLong("location_at", 0);
                d.address = o.optString("address", "");
                if (d.address.isEmpty()) d.address = null;
            }
            d.visibility = o.optString("visibility", Models.VIS_OWNERS);
            d.sharedTo = o.optString("shared_to", "");
            d.editableTo = o.optString("editable_to", "");
            d.editAll = o.optBoolean("edit_all", false);
            JSONArray arr = o.optJSONArray("atts");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject j = arr.getJSONObject(i);
                    String path = j.optString("path", "");
                    if (path.isEmpty() || !new File(path).exists()) continue;
                    Models.Att a = new Models.Att();
                    a.id = j.optString("id", Models.uuid());
                    a.kind = j.optString("kind", Models.IMAGE);
                    a.path = path;
                    a.mime = j.optString("mime", "");
                    a.sha256 = j.optString("sha256", "");
                    a.pairId = j.optString("pair_id", "");
                    a.durationMs = j.optLong("duration_ms", 0);
                    a.sizeBytes = j.optLong("size_bytes", 0);
                    a.width = j.optInt("width", 0);
                    a.height = j.optInt("height", 0);
                    a.sortOrder = i;
                    d.atts.add(a);
                }
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopTimer();
        if (recorder != null && recorder.isRecording()) recorder.cancel();
        hideRecPopup();
        Audio.stop();
        if (!published && editing == null) save();
        super.onDetachedFromWindow();
    }
}
