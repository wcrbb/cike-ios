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
                "· 本人设备：代表你自己的多台手机/平板，自动同步并查看全部历史与新发记录，均可修改和整理。\n"
                        + "· 外人设备：主手机可设其查看权限为「全部可看」或「选择内容可看」，默认不可修改、不可删除。\n"
                        + "· 移除与重加：移除某台设备绝不会清除它以前写过的任何记录；日后再次加回时，仍能看到允许它看的内容及它自己写的记录。");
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

        String roleBadge = removed ? "已移除"
                : d.isOwnerDevice() ? "本人设备"
                : (Models.GUEST_ALL.equals(d.guestPerm) ? "外人 · 全部可看" : "外人 · 选择可看");
        TextView badge = Ui.tv(getContext(), roleBadge, 11,
                removed ? Ui.MUTED : Ui.ACCENT, true);
        badge.setBackground(Ui.round(removed ? Ui.BG : Ui.ACCENT_SOFT, 8, getContext()));
        badge.setPadding(Ui.dp(getContext(), 8), Ui.dp(getContext(), 3),
                Ui.dp(getContext(), 8), Ui.dp(getContext(), 3));
        top.addView(badge);
        c.addView(top);

        String roleDesc = d.isOwnerDevice()
                ? "本人设备（自动同步全部历史与新内容 · 可修改记录）"
                : (Models.GUEST_ALL.equals(d.guestPerm)
                        ? "外人设备 · 全部可看（不可删 · 单独授权才可改）"
                        : "外人设备 · 选择内容可看（不可删 · 单独授权才可改）");
        TextView rd = Ui.tv(getContext(), roleDesc, 12, Ui.ACCENT, false);
        rd.setPadding(0, Ui.dp(getContext(), 5), 0, Ui.dp(getContext(), 2));
        c.addView(rd);

        c.addView(Ui.label(getContext(),
                (d.model == null ? "" : d.model + "  ·  ")
                        + "加入 " + Fmt.full(d.joinedAt)));
        c.addView(Ui.label(getContext(),
                "指纹 " + (d.fingerprint == null ? "—" : d.fingerprint)
                        + "  ·  " + (removed ? "已停止后续同步（历史记录保留）"
                        : "最后在线 " + (d.lastSeen <= 0 ? "—" : Fmt.full(d.lastSeen)))));

        if (h.prefs.isAdmin() && !self) {
            LinearLayout btns = Ui.row(getContext());
            LinearLayout.LayoutParams blp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = Ui.dp(getContext(), 10);
            btns.setLayoutParams(blp);

            TextView editRole = Ui.button(getContext(),
                    removed ? "重新加回 / 设权限" : "设置身份与权限",
                    Ui.ACCENT_SOFT, Ui.ACCENT, 9);
            editRole.setTextSize(12);
            editRole.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { roleDialog(d); }
            });
            btns.addView(editRole);

            if (!removed) {
                TextView rm = Ui.button(getContext(), "移除设备", Ui.DANGER, 0xFFFFFFFF, 9);
                rm.setTextSize(12);
                LinearLayout.LayoutParams rp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.leftMargin = Ui.dp(getContext(), 10);
                rm.setLayoutParams(rp);
                rm.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { askRemove(d); }
                });
                btns.addView(rm);
            }
            c.addView(btns);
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

    private void roleDialog(final Models.Device d) {
        final boolean wasRemoved = Models.DEV_REMOVED.equals(d.status);
        CharSequence[] items = new CharSequence[]{
                (wasRemoved ? "恢复并设为：" : "设为：") + "本人设备（看全部历史与新内容 · 可改）",
                (wasRemoved ? "恢复并设为：" : "设为：") + "外人设备 · 选择内容可看（默认不可改）",
                (wasRemoved ? "恢复并设为：" : "设为：") + "外人设备 · 全部可看（默认不可改）"
        };
        Dlg.list(getContext(), "设备身份与权限 · " + d.name, items, new Dlg.OnPick() {
            @Override public void onPick(int which) {
                if (which == 0) {
                    h.updateDeviceRoleAndStatus(d, Models.DEV_ACTIVE, Models.ROLE_SELF, Models.GUEST_ALL);
                    h.toast("已将「" + d.name + "」设为本人设备");
                } else if (which == 1) {
                    h.updateDeviceRoleAndStatus(d, Models.DEV_ACTIVE, Models.ROLE_GUEST, Models.GUEST_SELECTED);
                    h.toast("已将「" + d.name + "」设为外人（选择内容可看）");
                } else if (which == 2) {
                    h.updateDeviceRoleAndStatus(d, Models.DEV_ACTIVE, Models.ROLE_GUEST, Models.GUEST_ALL);
                    h.toast("已将「" + d.name + "」设为外人（全部可看）");
                }
                h.goDevices();
            }
        });
    }

    private void askRemove(final Models.Device d) {
        new AlertDialog.Builder(getContext())
                .setTitle("移除「" + d.name + "」？")
                .setMessage("移除后这台设备将停止接收任何后续新内容，但「" + d.name + "」之前写过的所有记录都会完整保留在群内和本机，绝不会随移除而消失。\n\n"
                        + "如果以后再次把这台设备加回来，它仍然可以看到之前允许它看的内容以及它自己写过的记录。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认移除", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface x, int w) {
                        h.removeDevice(d.id);
                        h.toast("已移除「" + d.name + "」· 历史记录完整保留");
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
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = Dlg.box(getContext());
        TextView info = Ui.tv(getContext(),
                "请求设备：" + Sync.get().pendingName()
                        + "\n本机核对码：" + Sync.get().lastSas()
                        + "\n\n核对两边 6 位数字一致后，请选择这台设备的身份：",
                14, Ui.INK, false);
        info.setLineSpacing(Ui.dp(getContext(), 3), 1f);
        info.setPadding(Ui.dp(getContext(), 4), Ui.dp(getContext(), 4),
                Ui.dp(getContext(), 4), Ui.dp(getContext(), 10));
        body.addView(info);

        body.addView(Dlg.item(getContext(), "✓  添加为「本人设备」（推荐）",
                "你自己的手机或平板：自动同步全部历史与新发记录，可直接修改记录",
                true, new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        Sync.get().confirmPair(true, Models.ROLE_SELF, Models.GUEST_ALL);
                        h.toast("已添加为本人设备 · 正在同步全部记录与名册");
                        startPolling();
                        tick.postDelayed(new Runnable() {
                            @Override public void run() { fillRoster(); }
                        }, 1500);
                    }
                }));

        body.addView(Dlg.item(getContext(), "✓  添加为「外人设备 · 选择内容可看」",
                "只看你单条勾选允许它看的记录；禁删，默认不可改（单独授权才可改）",
                false, new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        Sync.get().confirmPair(true, Models.ROLE_GUEST, Models.GUEST_SELECTED);
                        h.toast("已添加为外人设备（选择内容可看）");
                        startPolling();
                        tick.postDelayed(new Runnable() {
                            @Override public void run() { fillRoster(); }
                        }, 1500);
                    }
                }));

        body.addView(Dlg.item(getContext(), "✓  添加为「外人设备 · 全部可看」",
                "可看除私密外的全部记录；禁删，默认不可改（单独授权才可改）",
                false, new Runnable() {
                    @Override public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        Sync.get().confirmPair(true, Models.ROLE_GUEST, Models.GUEST_ALL);
                        h.toast("已添加为外人设备（全部可看）");
                        startPolling();
                        tick.postDelayed(new Runnable() {
                            @Override public void run() { fillRoster(); }
                        }, 1500);
                    }
                }));

        LinearLayout bar = Ui.row(getContext());
        bar.addView(Dlg.action(getContext(), "拒绝这次添加", false, 1f, new Runnable() {
            @Override public void run() {
                if (holder[0] != null) holder[0].dismiss();
                Sync.get().confirmPair(false);
                h.toast("已拒绝这次添加");
                startPolling();
            }
        }));
        LinearLayout.LayoutParams bp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(getContext(), 8);
        body.addView(bar, bp);

        holder[0] = Dlg.show(getContext(), "有设备请求加入", body);
        holder[0].setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
            @Override public void onCancel(android.content.DialogInterface d) {
                Sync.get().confirmPair(false);
                startPolling();
            }
        });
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
