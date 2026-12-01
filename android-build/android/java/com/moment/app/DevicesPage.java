package com.moment.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.List;

/**
 * 设备管理（设置里的子页）：主手机、添加设备、加入群、手动填 IP、设备明细。
 * 资料改到菜单第一项「我的资料」，同步开关/间隔改到「设备同步」子页，这里不再重复。
 * 主手机由用户在这台设备上手动指定，不按安装先后自动定，也不按当前连着哪台自动定。
 * 管理员只管「谁能进群」，看不到别人没授权的记录。
 */
public class DevicesPage extends LinearLayout {

    private final MainActivity h;
    private final Handler tick = new Handler(Looper.getMainLooper());
    private Runnable poll;
    private LinearLayout rosterBox;

    public DevicesPage(MainActivity a) {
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
        addView(Ui.toolbar(getContext(), "设备管理", back));

        LinearLayout body = Ui.column(getContext());
        body.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 8),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 40));

        body.addView(section("主手机"));
        LinearLayout g1 = group();
        g1.addView(row(adminTitle(), adminSub(), new View.OnClickListener() {
            @Override public void onClick(View v) { adminDialog(); }
        }));
        body.addView(g1);

        body.addView(section("添加设备 · 同一 WiFi"));
        LinearLayout g2 = group();
        g2.addView(row("添加设备进来", h.prefs.isAdmin()
                        ? "由这台主手机给 6 位配对码授权，新设备才能入群"
                        : "只有主手机能添加设备；这台还没被指定为主手机",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { addDeviceDialog(); }
                }));
        g2.addView(Ui.line(getContext()));
        g2.addView(row("加入这个群", "如果这台是新设备，输入主手机给的配对码加入",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { joinDialog(); }
                }));
        g2.addView(Ui.line(getContext()));
        g2.addView(row("手动填对方 IP", (h.prefs.manualIp().isEmpty() ? "未填" : h.prefs.manualIp())
                        + " · 广播找不到时用",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { ipDialog(); }
                }));
        body.addView(g2);

        body.addView(section("设备明细"));

        rosterBox = Ui.column(getContext());
        body.addView(rosterBox);
        fillRoster();

        body.addView(Ui.space(getContext(), 14));
        TextView safe = Ui.label(getContext(),
                "每台设备的头像和名字由本人在自己那台设备上设置，主手机也不能替别人改；"
                        + "改完同一 WiFi 下其它设备刷新即可看到。\n"
                        + "私密记录只留在本机，不会传给任何设备；被移出的设备看不到别人写的记录，"
                        + "只保留它自己原创的内容。每个人的 PIN 都是各设备独立设置的。");
        safe.setLineSpacing(Ui.dp(getContext(), 4), 1f);
        body.addView(safe);

        LinearLayout.LayoutParams sp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        sp.weight = 1;
        addView(Ui.scroll(getContext(), body), sp);

        startPolling();
    }

    private String adminTitle() {
        if (!h.prefs.hasAdmin()) return "还未指定主手机";
        if (h.prefs.isAdmin()) return "这台是主手机";
        Models.Device d = h.db.device(h.prefs.adminId());
        return "主手机：" + (d == null ? "另一台设备" : d.name);
    }

    private String adminSub() {
        if (!h.prefs.hasAdmin()) return "点这里把这台设为主手机；设完只显示一次恢复码";
        if (h.prefs.isAdmin()) return "点一下看转移恢复码 · 可添加 / 移除设备";
        return "点一下输入转移恢复码，可把主手机接管到这台";
    }

    private void fillRoster() {
        rosterBox.removeAllViews();
        List<Models.Device> ds = h.db.devices(false);
        if (ds.isEmpty()) {
            TextView t = Ui.label(getContext(), "名册里只有本机。等指定主手机后添加设备。");
            t.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 12),
                    Ui.dp(getContext(), 15), Ui.dp(getContext(), 12));
            rosterBox.addView(t);
            return;
        }
        for (final Models.Device d : ds) rosterBox.addView(deviceRow(d));
    }

    private View deviceRow(final Models.Device d) {
        LinearLayout c = Ui.column(getContext());
        c.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        c.setPadding(Ui.dp(getContext(), 15), Ui.dp(getContext(), 12),
                Ui.dp(getContext(), 15), Ui.dp(getContext(), 12));
        LinearLayout.LayoutParams clp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, 0, Ui.dp(getContext(), 9));
        c.setLayoutParams(clp);

        boolean self = d.id.equals(h.prefs.deviceId());
        boolean removed = Models.DEV_REMOVED.equals(d.status);
        String tag = d.isAdmin == 1 ? "  · 主手机" : (self ? "  · 本机" : "");
        LinearLayout top = Ui.row(getContext());
        top.setGravity(Gravity.CENTER_VERTICAL);
        int asz = Ui.dp(getContext(), 40);
        View av = Avatar.circle(getContext(), d.avatar, d.id, d.name);
        LinearLayout.LayoutParams alp = Ui.lp(asz, asz);
        alp.setMargins(0, 0, Ui.dp(getContext(), 10), 0);
        top.addView(av, alp);
        TextView nm = Ui.tv(getContext(), d.name + tag, 15,
                removed ? Ui.MUTED : Ui.INK, true);
        LinearLayout.LayoutParams nlp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.weight = 1;
        top.addView(nm, nlp);
        c.addView(top);
        c.addView(Ui.label(getContext(),
                (d.model == null ? "" : d.model + "  ·  ")
                        + "加入 " + Fmt.full(d.joinedAt)));
        c.addView(Ui.label(getContext(),
                "指纹 " + (d.fingerprint == null ? "—" : d.fingerprint)
                        + "  ·  " + (removed ? "已移除"
                        : "最后在线 " + (d.lastSeen <= 0 ? "—" : Fmt.full(d.lastSeen)))));

        if (h.prefs.isAdmin() && !self && !removed) {
            TextView rm = Ui.button(getContext(), "移除这台设备", Ui.DANGER, 0xFFFFFFFF, 9);
            rm.setTextSize(12);
            LinearLayout.LayoutParams rp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.topMargin = Ui.dp(getContext(), 9);
            rm.setLayoutParams(rp);
            rm.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { askRemove(d); }
            });
            c.addView(rm);
        }
        return c;
    }

    // ---------- 主手机指定 / 转移 ----------

    private void adminDialog() {
        if (h.prefs.isAdmin()) {
            // 明文恢复码只在主手机这里出现，且是同一个「主手机」入口
            new AlertDialog.Builder(getContext())
                    .setTitle("这台是主手机")
                    .setMessage("只有主手机能添加 / 移除设备；看不到别人没授权的记录。\n\n"
                            + "转移恢复码（换主手机、或主手机丢了时在另一台输入）：\n\n"
                            + h.prefs.transferCode())
                    .setPositiveButton("复制恢复码", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int w) {
                            copy(h.prefs.transferCode());
                        }
                    })
                    .setNegativeButton("关闭", null)
                    .show();
            return;
        }
        if (h.prefs.hasAdmin()) {
            takeOverDialog();   // 普通成员：只有输入框，不再各自显示一份恢复码
            return;
        }
        new AlertDialog.Builder(getContext())
                .setTitle("把这台设为主手机？")
                .setMessage("主手机只负责管理设备名册（谁能进群），看不到别人没授权的记录。\n\n"
                        + "设好之后，其它设备在这页只保留「输入转移恢复码」，"
                        + "不会再各自显示一份恢复码。")
                .setNegativeButton("先不设", null)
                .setPositiveButton("设为主手机", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Prefs p = h.prefs;
                        p.adminId(p.deviceId());
                        p.groupId(p.groupId());
                        p.paired(true);
                        Models.Device dev = h.db.device(p.deviceId());
                        if (dev != null) { dev.isAdmin = 1; h.db.putDevice(dev); }
                        h.broadcastAdmin(p.deviceId());
                        h.toast("这台已设为主手机");
                        h.goDevices();
                        showCodeOnce();
                    }
                }).show();
    }

    /** 设为主手机后弹一次：这是唯一能看到明文恢复码的时机。 */
    private void showCodeOnce() {
        new AlertDialog.Builder(getContext())
                .setTitle("抄下转移恢复码")
                .setMessage("只在主手机上显示这一次。换主手机、或主手机丢了时，"
                        + "在另一台设备的「主手机」那一行输入它即可接管。\n\n"
                        + h.prefs.transferCode())
                .setPositiveButton("复制", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        copy(h.prefs.transferCode());
                    }
                })
                .setNegativeButton("关掉", null)
                .show();
    }

    /** 普通成员点「主手机」：只输码，不显示本机码、不给复制。 */
    private void takeOverDialog() {
        final EditText et = codeInput("输入转移恢复码");
        new AlertDialog.Builder(getContext())
                .setTitle("接管主手机")
                .setMessage("在主手机的「主手机」那一行点一下能看到转移恢复码。\n"
                        + "输入后，这台就成为主手机。")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("接管", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String s = et.getText().toString().trim().toUpperCase();
                        String hash = Crypto.sha256Hex(s);
                        String expected = h.prefs.adminTransferHash();
                        // 老版本没下发过哈希时，退回本机码比对
                        boolean ok = !expected.isEmpty() ? expected.equals(hash)
                                : s.equals(h.prefs.transferCode());
                        if (!ok) { h.toast("恢复码不对"); return; }
                        Prefs p = h.prefs;
                        p.transferCode(s);       // 接管后全群沿用同一串码
                        p.adminTransferHash(hash);
                        p.adminId(p.deviceId());
                        Models.Device dev = h.db.device(p.deviceId());
                        if (dev != null) { dev.isAdmin = 1; h.db.putDevice(dev); }
                        h.broadcastAdmin(p.deviceId());
                        h.toast("已接管主手机");
                        h.goDevices();
                    }
                }).show();
    }

    private void copy(String s) {
        ClipboardManager cm = (ClipboardManager) getContext()
                .getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("恢复码", s));
        h.toast("已复制恢复码");
    }

    private EditText codeInput(String hint) {
        EditText et = new EditText(getContext());
        et.setHint(hint);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        return et;
    }

    // ---------- 添加设备 ----------

    private void addDeviceDialog() {
        if (!h.prefs.isAdmin()) {
            h.toast("只有主手机能添加设备；先在这台或平板上指定主手机");
            return;
        }
        String code = Sync.get().beginPair();
        new AlertDialog.Builder(getContext())
                .setTitle("配对码 " + code)
                .setMessage("在另一台设备打开「设置」→「设备管理」→「加入这个群」，"
                        + "选中这台主手机，输入配对码。\n\n"
                        + "两边会各自显示 6 位核对码，确认一致后再点「确认添加」，"
                        + "这样中间人插不进来。\n\n三分钟内有效。")
                .setPositiveButton("等待对方", null)
                .setNegativeButton("取消配对", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Sync.get().cancelPair();
                    }
                }).show();
    }

    private void joinDialog() {
        List<Sync.Peer> ps = Sync.get().discovered();
        CharSequence[] items = new CharSequence[ps.size() + 1];
        final String[] ips = new String[ps.size() + 1];
        for (int i = 0; i < ps.size(); i++) {
            Sync.Peer p = ps.get(i);
            items[i] = p.name + "  ·  " + p.ip + (p.pairing ? "  · 正在等待添加" : "");
            ips[i] = p.ip;
        }
        items[ps.size()] = "手动输入 IP…";
        ips[ps.size()] = "";
        Dlg.list(getContext(), "选择主手机", items, new Dlg.OnPick() {
            @Override public void onPick(int which) {
                if (which == ips.length - 1) askIpAndCode();
                else askCode(ips[which]);
            }
        });
    }

    private void askIpAndCode() {
        final EditText et = new EditText(getContext());
        et.setHint("主手机 IP，例如 192.168.1.8");
        et.setText(h.prefs.manualIp());
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("主手机 IP")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("下一步", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String ip = et.getText().toString().trim();
                        if (ip.isEmpty()) return;
                        h.prefs.manualIp(ip);
                        askCode(ip);
                    }
                }).show();
    }

    private void askCode(final String ip) {
        final EditText et = new EditText(getContext());
        et.setHint("主手机上显示的 6 位配对码");
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("输入配对码")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("加入", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        final String code = et.getText().toString().trim();
                        if (code.length() != 6) { h.toast("请输入 6 位配对码"); return; }
                        h.toast("正在配对…");
                        Sync.get().join(ip, code, new Sync.Listener() {
                            @Override public void changed(String s) {
                                if (s.startsWith("OK|")) {
                                    h.toast("已加入 · 本机核对码 " + s.substring(3)
                                            + "，请和主手机显示的一致");
                                    h.goDevices();
                                } else h.toast(s);
                            }
                        });
                    }
                }).show();
    }

    private void ipDialog() {
        final EditText et = new EditText(getContext());
        et.setHint("192.168.1.8");
        et.setText(h.prefs.manualIp());
        et.setPadding(Ui.dp(getContext(), 20), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 20), Ui.dp(getContext(), 14));
        new AlertDialog.Builder(getContext())
                .setTitle("手动填对方 IP")
                .setMessage("同一个 WiFi 下广播找不到对方时用；留空则只用自动发现。")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        h.prefs.manualIp(et.getText().toString());
                        h.toast("已保存");
                        h.goDevices();
                    }
                }).show();
    }

    // ---------- 移除设备 ----------

    private void askRemove(final Models.Device d) {
        new AlertDialog.Builder(getContext())
                .setTitle("移除「" + d.name + "」？")
                .setMessage("移除后这台设备不再收到任何新内容，别人写的记录也会从它本机清掉，"
                        + "只保留它自己原创的。群里所有设备会立刻轮换密钥，旧密钥解不开之后的流量。\n\n"
                        + "它以前授权出去的内容仍留在别人设备上；勾选「一并收回」可全部清掉。")
                .setNegativeButton("取消", null)
                .setPositiveButton("移除", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface x, int w) {
                        h.removeDevice(d.id);
                        h.toast("已移除「" + d.name + "」并轮换密钥");
                        h.goDevices();
                    }
                }).show();
    }

    /** 配对请求到达时弹确认，两边核对码一致才放行。 */
    private void startPolling() {
        stopPolling();
        poll = new Runnable() {
            @Override public void run() {
                if (Sync.get().hasPending()) {
                    stopPolling();
                    showPendingConfirm();
                    return;
                }
                tick.postDelayed(this, 1200);
            }
        };
        tick.postDelayed(poll, 1200);
    }

    private void showPendingConfirm() {
        new AlertDialog.Builder(getContext())
                .setTitle("有设备请求加入")
                .setMessage("设备：" + Sync.get().pendingName() + "\n\n"
                        + "本机核对码：" + Sync.get().lastSas()
                        + "\n\n请确认对方设备上显示的是同一串 6 位数字。"
                        + "不一致就点拒绝，可能有人在中间冒充。")
                .setNegativeButton("拒绝", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Sync.get().confirmPair(false);
                        h.toast("已拒绝这次添加");
                        startPolling();
                    }
                })
                .setPositiveButton("确认添加", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Sync.get().confirmPair(true);
                        h.toast("已添加，正在下发同一个高德 Key 与设备名册");
                        startPolling();
                    }
                })
                .setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
                    @Override public void onCancel(android.content.DialogInterface d) {
                        Sync.get().confirmPair(false);
                        startPolling();
                    }
                }).show();
    }

    private void stopPolling() {
        if (poll != null) tick.removeCallbacks(poll);
        poll = null;
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPolling();
        super.onDetachedFromWindow();
    }

    // ---------- 小工具 ----------

    private View section(String s) {
        TextView t = Ui.tv(getContext(), s, 12, Ui.ACCENT, true);
        t.setPadding(Ui.dp(getContext(), 4), Ui.dp(getContext(), 18), 0, Ui.dp(getContext(), 8));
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
        r.setOnClickListener(click);
        r.setBackground(Ui.round(Ui.CARD, 14, getContext()));
        return r;
    }

}
