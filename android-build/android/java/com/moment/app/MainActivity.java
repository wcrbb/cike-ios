package com.moment.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;

import org.json.JSONObject;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** 单 Activity + 页面切换。发布默认定稿：盖首次时间戳、无撤销；作者可单独授权别人修改。 */
public class MainActivity extends Activity {

    public Db db;
    public Store store;
    public Prefs prefs;

    public static final int PICK_IMAGE = 101;
    public static final int PICK_VIDEO = 102;
    public static final int PICK_LIVE_STILL = 103;
    public static final int PICK_LIVE_VIDEO = 104;
    public static final int PICK_MEDIA = 105;
    public static final int PICK_CAMERA = 106;
    /** 头像专用：只出图片，直接进系统图库 / 照片选择器，不落到文件夹。 */
    public static final int PICK_AVATAR = 107;

    private java.io.File captureFile;
    private boolean captureVideo;
    public static final int EXPORT_BACKUP = 201;
    public static final int IMPORT_BACKUP = 202;
    public static final int BIND_MIRROR_DIR = 203;
    public static final int RESTORE_MIRROR_DIR = 204;
    private static final int PERM_AUDIO = 301;
    private static final int PERM_LOCATION = 302;
    private static final int PERM_STORAGE = 303;

    public interface PickSink {
        void onPicked(int code, List<Uri> uris);
    }

    private FrameLayout pageHost;
    private FrameLayout rootView;
    private String page = "";
    /** 当前页的重建器：同步回调 / 主题切换后 refresh() 能把子页原样重画。 */
    private Runnable pageRebuild;
    public PickSink pickSink;
    private Runnable permOk;
    /** 时间轴的批量选择状态放在 Activity 里：同步回调重建页面时不会把勾选丢掉。 */
    public boolean selectMode = false;
    public final java.util.HashSet<String> selectedIds = new java.util.HashSet<>();

    private boolean unlocked = false;
    private boolean transientLeave = false;
    private long transientAt = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        db = new Db(this);
        store = new Store(this);
        prefs = new Prefs(this);
        Theme.sync(this);

        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.setBackgroundColor(Ui.BG);
        pageHost = new FrameLayout(this);
        root.addView(pageHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        if (prefs.locked()) goLock();
        else goTimeline();
        startSync();
        GeoTasks.retry(this);
    }

    // ---------- 导航 ----------

    /** 进入当前页之前的那一页：二级页返回时回到它，而不是一律回时间轴。 */
    private String backTo = "timeline";
    private boolean suppressBack = false;

    public void setPage(View v, String tag) {
        pageRebuild = null;
        pageHost.removeAllViews();
        pageHost.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (!suppressBack && page != null && !tag.equals(page)) backTo = page;
        page = tag;
    }

    /** 子页专用：带重建器，同步回调 / 改主题后能原地重画。 */
    private void setSubPage(View v, String tag, Runnable rebuild) {
        setPage(v, tag);
        pageRebuild = rebuild;
    }

    public void goTimeline() { setPage(new TimelinePage(this), "timeline"); }
    public void goEditor() { setPage(new EditorPage(this), "editor"); }
    public void goSettings() { setPage(new SettingsPage(this), "settings"); }
    public void goNotebooks() { setPage(new NotebooksPage(this), "notebooks"); }
    public void goViewer(Models.Entry e, Models.Att a) { setPage(new ViewerPage(this, e, a), "viewer"); }
    public void goRecycle() { setPage(new RecyclePage(this), "recycle"); }
    /** 设备管理：主手机 / 添加设备 / 加入群 / 手动 IP / 设备明细。 */
    public void goDevices() {
        setPage(new DevicesPage(this), "devices");
    }
    /** 我的资料：每台设备自己上传头像、自己改名，谁也改不了别人的。 */
    public void goProfile() { setPage(new ProfilePage(this), "profile"); }
    public void goLock() { unlocked = false; setPage(new LockPage(this), "lock"); }
    public void goAbout() { setPage(new AboutPage(this), "about"); }

    // ---------- 设置里的六个子页 ----------

    public void goAmapSettings() {
        setSubPage(new AmapSettingsPage(this), "amap", new Runnable() {
            @Override public void run() { goAmapSettings(); }
        });
    }

    public void goSyncSettings() {
        setSubPage(new SyncSettingsPage(this), "syncsettings", new Runnable() {
            @Override public void run() { goSyncSettings(); }
        });
    }

    public void goAppearance() {
        setSubPage(new AppearancePage(this), "appearance", new Runnable() {
            @Override public void run() { goAppearance(); }
        });
    }

    public void goBackupSettings() {
        setSubPage(new BackupSettingsPage(this), "backupsettings", new Runnable() {
            @Override public void run() { goBackupSettings(); }
        });
    }

    public void goPrivacy() {
        setSubPage(new PrivacyPage(this), "privacy", new Runnable() {
            @Override public void run() { goPrivacy(); }
        });
    }

    /** 左上角 ‹ 与系统返回键统一走这里：从「菜单」进设置，就退回「菜单」。 */
    public void goBackOne() {
        String to = backTo;
        backTo = "timeline";          // 回一次就到底，不在两页之间来回弹
        suppressBack = true;
        try {
            if ("notebooks".equals(to)) goNotebooks();
            else if ("settings".equals(to)) {
                goSettings();
                // 从子页退回设置后，再退一次要回菜单，不要直接掉回时间轴
                backTo = "notebooks";
            }
            else if ("recycle".equals(to)) goRecycle();
            else if ("devices".equals(to)) goDevices();
            else if ("profile".equals(to)) goProfile();
            else goTimeline();
        } finally {
            suppressBack = false;
        }
    }

    public void refresh() {
        if (pageRebuild != null) { pageRebuild.run(); return; }
        if ("timeline".equals(page)) goTimeline();
        else if ("settings".equals(page)) goSettings();
        else if ("recycle".equals(page)) goRecycle();
        else if ("notebooks".equals(page)) goNotebooks();
        else if ("devices".equals(page)) goDevices();
        else if ("about".equals(page)) goAbout();
        else if ("profile".equals(page)) goProfile();
    }

    // ---------- 同步服务 ----------

    public void startSync() {
        if (!prefs.autoSync()) return;
        try {
            android.content.Intent i = new android.content.Intent(this, SyncService.class);
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (Exception ignored) {}
    }

    /** 设置页的手动同步：纯兜底，不点也会自动同步。 */
    public void syncNow() { Sync.get().now(); }

    /** 设置里改了自动同步开关 / 间隔：让前台服务按新值重排，不必重启 App。 */
    public void syncReconfig() {
        if (!prefs.autoSync()) {
            try { stopService(new Intent(this, SyncService.class)); } catch (Exception ignored) {}
            return;
        }
        try {
            Intent i = new Intent(this, SyncService.class).setAction("RECONFIG");
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (Exception ignored) {}
    }

    /** 把「谁是主手机 / 新的 Key / 密钥世代」作为事件广播给群里所有设备。 */
    public void broadcastAdmin(String adminId) {
        try {
            JSONObject p = new JSONObject();
            p.put("admin", adminId);
            p.put("group", prefs.groupId());
            p.put("epoch", prefs.epoch());
            // 只下发恢复码的哈希：其它设备能校验输入，但看不到明文
            p.put("transfer_hash", Crypto.sha256Hex(prefs.transferCode()));
            emit(Models.EV_CONFIG, "", p.toString());
        } catch (Exception ignored) {}
        Sync.get().state("主手机已指定");
        Sync.get().kick(true);
    }

    /** 本机手填 Key 后同步给其它设备；对方只在自己没填时才接收。 */
    public void broadcastKey(String key) {
        try {
            JSONObject p = new JSONObject();
            p.put("apikey", key);
            emit(Models.EV_CONFIG, "", p.toString());
        } catch (Exception ignored) {}
        Sync.get().kick(true);
    }

    /** 本机是否属于「本人设备」（默认是；只有被主手机设为外人设备才是 false）。 */
    public boolean isMyDeviceOwner() {
        Models.Device me = db.device(prefs.deviceId());
        return me == null || me.isOwnerDevice();
    }

    /** 移除设备：标记名册 + 轮换密钥 + 广播事件；该设备以前写的所有记录完整保留，绝不清除。 */
    public void removeDevice(String deviceId) {
        db.removeDevice(deviceId);
        long epoch = prefs.bumpEpoch();
        try {
            JSONObject p = new JSONObject();
            p.put("device", deviceId);
            p.put("epoch", epoch);
            emit(Models.EV_REMOVE_DEVICE, "", p.toString());
            JSONObject r = new JSONObject();
            r.put("epoch", epoch);
            emit(Models.EV_REKEY, "", r.toString());
        } catch (Exception ignored) {}
        Sync.get().state("已移除设备 · 历史记录完整保留");
        Sync.get().kick(true);
    }

    /** 主手机修改某台设备的「本人/外人身份、查看范围」或把已移除设备重新加回启用。 */
    public void updateDeviceRoleAndStatus(Models.Device d, String status, String role, String guestPerm) {
        if (d == null) return;
        d.status = status;
        d.role = role;
        d.guestPerm = guestPerm;
        db.putDevice(d);
        // 切换权限或重新加回时重置对该设备的水位线，下一轮同步立刻把允许它看的历史内容及它自己写的记录补齐
        db.setCfg("push_" + d.id, "0");
        prefs.bumpEpoch();
        Sync.get().state("设备身份与权限已更新");
        Sync.get().kick(true);
    }

    /** 授权 / 撤销：不改原文一字，只写一条独立的权限事件。 */
    public void shareEntry(Models.Entry e, String deviceId, boolean grant) {
        String s = e.sharedTo == null ? "" : e.sharedTo;
        java.util.ArrayList<String> keep = new java.util.ArrayList<>();
        for (String x : s.split(",")) if (!x.isEmpty() && !x.equals(deviceId)) keep.add(x);
        if (grant) keep.add(deviceId);
        String joined = android.text.TextUtils.join(",", keep);
        String vis = keep.isEmpty() ? Models.VIS_PRIVATE : Models.VIS_MEMBERS;
        db.setVisibility(e.id, vis, joined);
        if (Models.VIS_PRIVATE.equals(vis)) {
            db.setEditPermission(e.id, "", false);
        } else if (!grant && e.editableTo != null && !e.editableTo.isEmpty()) {
            java.util.ArrayList<String> editKeep = new java.util.ArrayList<>();
            for (String x : e.editableTo.split(",")) {
                if (!x.isEmpty() && !x.equals(deviceId) && keep.contains(x)) editKeep.add(x);
            }
            db.setEditPermission(e.id, android.text.TextUtils.join(",", editKeep), false);
        }
        try {
            JSONObject p = new JSONObject();
            p.put("entry", e.id);
            p.put("device", deviceId);
            emit(grant ? Models.EV_GRANT : Models.EV_REVOKE, deviceId, p.toString());
        } catch (Exception ignored) {}
        Models.Entry fresh = db.entry(e.id);
        if (fresh != null && grant) Sync.get().queueEnvelope(fresh, deviceId);
        Sync.get().kick(true);
        LiveBackup.trigger(this);
    }

    private void emit(String kind, String target, String payload) {
        Models.SyncEvent ev = new Models.SyncEvent();
        ev.id = Models.uuid();
        ev.kind = kind;
        ev.target = target;
        ev.payloadJson = payload;
        ev.createdAt = System.currentTimeMillis();
        ev.rev = db.nextRev();
        db.addEvent(ev);
    }

    public void unlocked() {
        unlocked = true;
        goTimeline();
    }

    /** 下拉刷新：走的就是完整的自动同步引擎，只是由用户手势触发一次。 */
    public void pullSync() { syncNow(); }

    // ---------- 主题切换 ----------

    /** 右上角按钮：点一下切到下一套（B 默认不参与循环）。 */
    public void cycleTheme() {
        Theme.cycle(this);
        applyThemeVisuals();
        toast("已切换到「" + Theme.name(Theme.current(this)) + "」");
    }

    /** 设置页入口：因为 B 不在循环里，留一个一键恢复默认的出口。 */
    public void resetTheme() {
        Theme.reset(this);
        applyThemeVisuals();
        toast("已恢复 B 时间轴默认外观");
    }

    private void applyThemeVisuals() {
        if (rootView != null) rootView.setBackgroundColor(Ui.BG);
        if (!"lock".equals(page)) refresh();
    }

    // ---------- 锁定：退到后台即锁，不再等 5 分钟 ----------

    private void markTransient() { transientLeave = true; }

    @Override
    protected void onStop() {
        super.onStop();
        if (prefs != null && prefs.locked()) {
            if (transientLeave) transientAt = System.currentTimeMillis();
            else unlocked = false;   // 真正退到后台：立刻上锁
        }
        transientLeave = false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs != null && prefs.locked()) {
            // 系统文件选择器 / 权限弹窗 / 地图这类跳转豁免；但离开过久仍要求重新输入。
            boolean awayTooLong = transientAt > 0
                    && System.currentTimeMillis() - transientAt > 3 * 60 * 1000L;
            if (awayTooLong) unlocked = false;
            transientAt = 0;
        }
        if (prefs != null && prefs.locked() && !unlocked && !"lock".equals(page)) goLock();
        // 打开 App / 回到前台：强制立即对齐一次（不受间隔与节流限制）；
        // 退后台期间由前台服务按设置的间隔、以及网络恢复广播负责。
        if (prefs != null && prefs.autoSync()) Sync.get().now();
        GeoTasks.retry(this);
    }

    @Override
    public void onBackPressed() {
        if ("lock".equals(page)) { finish(); return; }
        if (selectMode && "timeline".equals(page)) {
            selectMode = false;
            selectedIds.clear();
            refresh();
            return;
        }
        if (!"timeline".equals(page)) { goBackOne(); return; }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        Audio.stop();
        super.onDestroy();
    }

    // ---------- 发布 / 删除 / 暂弃箱 ----------

    /** 点「发布」就直接发布：盖时间戳、锁死、进时间轴。没有撤销条，没有待定稿。 */
    public void publish(Models.Entry e) {
        long now = System.currentTimeMillis();
        e.id = Models.uuid();
        e.notebookId = prefs.notebook();
        e.createdAt = now;
        e.tzId = TimeZone.getDefault().getID();
        e.deviceId = prefs.deviceId();
        e.state = Models.FINAL;
        e.publishedAt = now;
        e.pendingUntil = 0;
        e.rev = db.nextRev();
        e.lastOpAt = now;
        e.origin = 0;
        if (e.visibility == null || e.visibility.isEmpty()) e.visibility = Models.VIS_OWNERS;
        for (int i = 0; i < e.atts.size(); i++) e.atts.get(i).sortOrder = i;
        store.promote(e);
        db.insertEntry(e);
        prefs.draft("");
        goTimeline();
        GeoTasks.retry(this);
        Sync.get().queueForAllRecipients(e);
        if (prefs.autoSync()) Sync.get().kick(false);
        LiveBackup.trigger(this);
    }

    // ---------- 修改已发布记录（本人设备均可改；外人须被单独授权，首次时间永不改变） ----------

    public boolean canEditEntry(Models.Entry e) {
        if (e == null) return false;
        return e.canEdit(prefs.deviceId(), e.origin == 0 || isMyDeviceOwner());
    }

    public void goEditor(Models.Entry existing) {
        setPage(new EditorPage(this, existing), "editor");
    }

    /**
     * 保存一次修改（v2.3）：最初发布的原始正文、附件、地点、时间与权限 100% 锁死不动；
     * 本次修改作为新的 Revision 追加进 revisions，界面上原稿在上方保留、最新修改连同修改手机头像昵称在下方展示。
     */
    public void saveEdit(String entryId, Models.Draft d) {
        Models.Entry e = db.entry(entryId);
        if (e == null) { toast("这条记录已不存在"); return; }
        boolean author = e.origin == 0;
        boolean ownerDev = isMyDeviceOwner();
        String me = prefs.deviceId();
        if (!e.canEdit(me, author || ownerDev)) { toast("没有修改权限 · 需主手机或作者授权后才能修改"); return; }

        long now = System.currentTimeMillis();
        Models.Revision rev = new Models.Revision();
        rev.id = Models.uuid();
        rev.who = me;
        rev.at = now;
        rev.text = d.text == null ? "" : d.text;
        for (int i = 0; i < d.atts.size(); i++) {
            Models.Att c = d.atts.get(i).copy();
            c.entryId = e.id;
            c.sortOrder = i;
            rev.atts.add(c);
        }
        if (d.hasLocation) {
            rev.lat = d.lat;
            rev.lon = d.lon;
            rev.accuracy = d.accuracy;
            rev.address = d.address == null ? "" : d.address;
            rev.locationAt = d.locationAt;
        }
        store.promoteList(rev.atts);
        for (Models.Att a : rev.atts) {
            java.io.File f = new java.io.File(a.path);
            if (f.isAbsolute()) a.path = f.getName();
        }
        e.revisions.add(rev);
        e.rev = db.nextRev();
        e.lastOpAt = now;
        e.editedBy = me;
        e.editedAt = now;
        e.editLog = Db.appendEditLog(e.editLog, me, now);
        db.saveEdit(e);
        if (!author) db.markPendingEdit(e.id);   // 等作者来拉时把修改回传过去
        goTimeline();
        Sync.get().kick(true);
        LiveBackup.trigger(this);
        toast(author ? "已保存修改 · 原稿完整保留"
                : "已保存修改 · 原作者同步后其它设备会一起更新");
    }

    /** 本人设备或原作者改「允许哪些外人修改这一条」：随时可开可关，关掉后外人立刻改不动。 */
    public void setEditPermission(Models.Entry e, String editableTo, boolean editAll) {
        if (e == null || (e.origin != 0 && !isMyDeviceOwner())) {
            toast("只有本人设备能设置修改权限");
            return;
        }
        db.setEditPermission(e.id, editableTo, editAll);
        refresh();
        Sync.get().kick(true);
        LiveBackup.trigger(this);
        toast("可修改权限已更新");
    }

    /** 名字实时查名册：对方改了名或头像，这边刷新后历史记录跟着变（不快照）。 */
    public String deviceName(String id) {
        if (id == null || id.isEmpty()) return "某台设备";
        if (id.equals(prefs.deviceId())) return prefs.deviceName();
        Models.Device d = db.device(id);
        return d == null || d.name == null || d.name.isEmpty() ? "某台设备" : d.name;
    }

    public String deviceAvatar(String id) {
        if (id == null || id.isEmpty()) return "";
        if (id.equals(prefs.deviceId())) return prefs.avatar();
        Models.Device d = db.device(id);
        return d == null || d.avatar == null ? "" : d.avatar;
    }

    /** 本机改名 / 换头像后：写进本机名册，让下次同步的 roster 带上新资料。 */
    public void profileChanged() {
        Models.Device dev = db.device(prefs.deviceId());
        if (dev != null) {
            dev.name = prefs.deviceName();
            dev.avatar = prefs.avatar();
            dev.profileRev = prefs.profileRev();   // 本机的资料版本只有本机自己能抬
            db.putDevice(dev);
        }
        Sync.get().kick(true);
        LiveBackup.trigger(this);
        refresh();
    }

    /** 已送达名单：作者本机记的「推给过谁、几点」。 */
    public void deliveryDialog(Models.Entry e) {
        LinearLayout body = Dlg.box(this);
        java.util.List<Models.Delivery> list = db.deliveries(e.id);
        if (list.isEmpty()) {
            body.addView(Ui.label(this, "还没送达任何设备。对方上线并同步一次后会出现在这里。"));
        } else {
            for (Models.Delivery d : list) {
                TextView t = Ui.tv(this, "✓  " + deviceName(d.deviceId) + "   ·   "
                        + Fmt.full(d.at), 14, Ui.INK, false);
                t.setPadding(Ui.dp(this, 4), Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9));
                body.addView(t);
                body.addView(Ui.line(this));
            }
        }
        TextView tip = Ui.label(this, "「已送达」= 记录已同步到那台设备并出现在它的时间轴上；"
                + "不点开也能看到。离线时要等对方上线，人眼是否看过无法验证。");
        tip.setPadding(Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 2));
        body.addView(tip);
        Dlg.show(this, "已送达 · " + list.size() + " 台设备", body);
    }

    /** 历史修改记录：完整展示「最初原稿」与「第 1..N 次修改」的全部文字、图片视频、语音和位置。 */
    public void editLogDialog(final Models.Entry e) {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout outer = Dlg.box(this);
        LinearLayout list = Ui.column(this);

        if (!e.revisions.isEmpty()) {
            String authorId = e.origin == 0 ? prefs.deviceId() : (e.deviceId == null ? "" : e.deviceId);
            String authorName = deviceName(authorId) + (prefs.deviceId().equals(authorId) ? "（本机）" : "");
            list.addView(versionBlock(e, authorId, authorName,
                    "最初原稿 · " + authorName + " · " + Fmt.full(e.createdAt),
                    e.text, e.atts, e.hasLocation() ? Fmt.location(e) : "",
                    e.lat, e.lon, false, holder));

            for (int i = 0; i < e.revisions.size(); i++) {
                Models.Revision r = e.revisions.get(i);
                boolean latest = (i == e.revisions.size() - 1);
                String whoLabel = deviceName(r.who) + (prefs.deviceId().equals(r.who) ? "（本机）" : "");
                String head = "第 " + (i + 1) + " 次修改" + (latest ? "（当前最新）" : "")
                        + " · " + whoLabel + " · " + Fmt.full(r.at);
                list.addView(versionBlock(e, r.who, whoLabel, head, r.text, r.atts,
                        r.hasLocation() ? Fmt.revisionLocation(r) : "",
                        r.lat, r.lon, latest, holder));
            }
            android.widget.ScrollView sv = Ui.scroll(this, list);
            LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            // 限制最大高度，修订多时弹窗内部平滑滚动
            int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.62f);
            if (e.revisions.size() >= 2) slp.height = maxH;
            outer.addView(sv, slp);
        } else {
            int n = 0;
            try {
                org.json.JSONArray a = new org.json.JSONArray(
                        e.editLog == null ? "[]" : e.editLog);
                for (int i = a.length() - 1; i >= 0; i--) {
                    org.json.JSONObject o = a.optJSONObject(i);
                    if (o == null) continue;
                    n++;
                    TextView t = Ui.tv(this, "✎  " + deviceName(o.optString("who", ""))
                            + "   ·   " + Fmt.full(o.optLong("at", 0)), 14, Ui.INK, false);
                    t.setPadding(Ui.dp(this, 4), Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9));
                    outer.addView(t);
                    outer.addView(Ui.line(this));
                }
            } catch (Exception ignored) {}
            if (n == 0) outer.addView(Ui.label(this, "这条还没有修改过。"));
        }

        LinearLayout bar = Ui.row(this);
        bar.addView(Dlg.action(this, "关闭", false, 1f, new Runnable() {
            @Override public void run() { if (holder[0] != null) holder[0].dismiss(); }
        }));
        LinearLayout.LayoutParams bp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(this, 10);
        outer.addView(bar, bp);

        int count = e.editCount();
        holder[0] = Dlg.show(this, "修改历史 · 共 " + count + " 次修改", outer);
    }

    private View versionBlock(final Models.Entry ownerEntry, String whoId, String whoName,
                              String title, String richText,
                              java.util.List<Models.Att> atts, String place,
                              final double lat, final double lon, boolean highlight,
                              final AlertDialog[] holder) {
        LinearLayout box = Ui.column(this);
        box.setBackground(Ui.round(highlight ? Ui.ACCENT_SOFT : Ui.BG, 12, this));
        box.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        box.setLayoutParams(lp);

        LinearLayout hRow = Ui.row(this);
        hRow.setGravity(Gravity.CENTER_VERTICAL);
        int avSz = Ui.dp(this, 22);
        View av = Avatar.circle(this, deviceAvatar(whoId), whoId, whoName);
        LinearLayout.LayoutParams avLp = Ui.lp(avSz, avSz);
        avLp.rightMargin = Ui.dp(this, 7);
        hRow.addView(av, avLp);
        TextView hd = Ui.tv(this, title, 12, highlight ? Ui.ACCENT : Ui.MUTED, true);
        LinearLayout.LayoutParams hdLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        hdLp.weight = 1;
        hRow.addView(hd, hdLp);
        box.addView(hRow);

        String clean = richText == null ? "" : richText;
        if (!Rich.strip(clean).trim().isEmpty()) {
            TextView tv = Ui.tv(this, "", 14, Ui.INK, false);
            tv.setText(Rich.parse(clean));
            tv.setLineSpacing(Ui.dp(this, 3), 1f);
            tv.setPadding(0, Ui.dp(this, 6), 0, 0);
            box.addView(tv);
        }

        if (atts != null && !atts.isEmpty()) {
            java.util.ArrayList<Models.Att> pics = new java.util.ArrayList<>();
            for (Models.Att a : atts) {
                if (Models.IMAGE.equals(a.kind) || Models.VIDEO.equals(a.kind)
                        || Models.LIVE_STILL.equals(a.kind)) pics.add(a);
            }
            if (!pics.isEmpty()) {
                LinearLayout row = Ui.row(this);
                for (final Models.Att a : pics) {
                    int sz = Ui.dp(this, 68);
                    android.widget.ImageView iv = new android.widget.ImageView(this);
                    iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    iv.setBackgroundColor(Ui.LINE);
                    java.io.File f = store.file(a.path);
                    String p = f == null ? null : f.getAbsolutePath();
                    android.graphics.Bitmap bm = Models.VIDEO.equals(a.kind)
                            ? Thumbs.videoFrame(p) : Thumbs.image(p, sz);
                    if (bm != null) iv.setImageBitmap(bm);
                    LinearLayout.LayoutParams ip = Ui.lp(sz, sz);
                    ip.setMargins(0, Ui.dp(this, 6), Ui.dp(this, 6), 0);
                    iv.setLayoutParams(ip);
                    iv.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (holder[0] != null) holder[0].dismiss();
                            goViewer(ownerEntry, a);
                        }
                    });
                    row.addView(iv);
                }
                android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
                hs.setHorizontalScrollBarEnabled(false);
                hs.addView(row, new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                box.addView(hs);
            }
            for (final Models.Att a : atts) {
                if (Models.AUDIO.equals(a.kind)) {
                    java.io.File f = store.file(a.path);
                    VoiceBar vb = new VoiceBar(this);
                    vb.setData(f == null ? "" : f.getAbsolutePath(), a.durationMs);
                    LinearLayout.LayoutParams vp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    vp.topMargin = Ui.dp(this, 6);
                    box.addView(vb, vp);
                }
            }
        }

        if (place != null && !place.isEmpty()) {
            TextView loc = Ui.tv(this, "⌖  " + place, 11, Ui.ACCENT, true);
            loc.setPadding(0, Ui.dp(this, 6), 0, 0);
            loc.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (!Double.isNaN(lat) && !Double.isNaN(lon)) {
                        openCoords(lat, lon);
                    }
                }
            });
            box.addView(loc);
        }
        return box;
    }

    public void openCoords(double lat, double lon) {
        if (Double.isNaN(lat) || Double.isNaN(lon)) return;
        try {
            Uri u = Uri.parse("geo:" + lat + "," + lon + "?z=18&q=" + lat + "," + lon);
            markTransient();
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (Exception ex) {
            toast("这台设备没有可用的地图应用");
        }
    }

    /** 本人所有设备都可移入暂弃箱/恢复；外人设备严禁删除他人记录。 */
    public void deleteEntry(final Models.Entry e) {
        if (e.origin != 0 && !isMyDeviceOwner()) { toast("外人设备只有查看权限，不能删除记录"); return; }
        db.setState(e.id, Models.DELETED, System.currentTimeMillis());
        emitPurgeEntry(e.id);
        refresh();
        Sync.get().kick(true);
        LiveBackup.trigger(this);
        toast("已移到暂弃箱 · 可在暂弃箱恢复");
    }

    public void batchDelete(java.util.List<String> ids) {
        boolean owner = isMyDeviceOwner();
        int n = 0;
        for (String id : ids) {
            Models.Entry e = db.entry(id);
            if (e == null || (e.origin != 0 && !owner)) continue;
            db.setState(id, Models.DELETED, System.currentTimeMillis());
            emitPurgeEntry(id);
            n++;
        }
        Sync.get().kick(true);
        LiveBackup.trigger(this);
        toast("已把 " + n + " 条移到暂弃箱");
    }

    public void batchPin(java.util.List<String> ids, boolean on) {
        for (String id : ids) db.setPinned(id, on);
        LiveBackup.trigger(this);
        toast(on ? "已批量置顶 " + ids.size() + " 条" : "已取消置顶 " + ids.size() + " 条");
    }

    /** 长按菜单「置顶 / 取消置顶」：只影响本机时间轴，不推给别人、不改记录本身。
     *  别人发布的记录也允许置顶（纯视图属性），但绝不允许删除。 */
    public void togglePin(Models.Entry e, boolean currentlyPinned) {
        db.setPinned(e.id, !currentlyPinned);
        refresh();
        LiveBackup.trigger(this);
        toast(currentlyPinned ? "已取消置顶" : "已置顶到最上面");
    }

    // ---------- 暂弃箱 ----------

    public void restoreEntry(Models.Entry e) {
        if (e.origin != 0 && !isMyDeviceOwner()) { toast("外人设备只读，不能操作"); return; }
        db.setState(e.id, Models.FINAL, System.currentTimeMillis());
        refresh();
        Sync.get().kick(true);
        LiveBackup.trigger(this);
        toast("已恢复，回到原来的时间位置");
    }

    public void purgeEntry(final Models.Entry e) {
        if (e.origin != 0 && !isMyDeviceOwner()) { toast("外人设备只读，不能操作"); return; }
        new AlertDialog.Builder(this)
                .setTitle("彻底删除？")
                .setMessage("会连语音、照片、视频原文件一起删掉，无法恢复，"
                        + "实时备份目录里对应的记录与原文件也会同步彻底删掉。")
                .setNegativeButton("取消", null)
                .setPositiveButton("彻底删除", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        db.hardDelete(e.id);
                        store.deleteFiles(e);
                        refresh();
                        LiveBackup.trigger(MainActivity.this);
                        toast("已彻底删除（实时备份已同步清理）");
                    }
                }).show();
    }

    public void purgeAll() {
        final List<Models.Entry> es = db.deletedOwnEntries();
        if (es.isEmpty()) { toast("暂弃箱是空的"); return; }
        new AlertDialog.Builder(this)
                .setTitle("清空暂弃箱？")
                .setMessage("将永久删除 " + es.size() + " 条记录及其语音、照片、视频原文件，"
                        + "实时备份目录里也会同步彻底清理。此操作无法撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        for (Models.Entry e : es) {
                            db.hardDelete(e.id);
                            store.deleteFiles(e);
                        }
                        refresh();
                        LiveBackup.trigger(MainActivity.this);
                        toast("暂弃箱已清空（实时备份已同步清理）");
                    }
                }).show();
    }

    /** 权限收回 / 删除：广播一条「把这条从本地删掉」，并清掉还没投递的离线信封。 */
    private void emitPurgeEntry(String entryId) {
        try {
            JSONObject p = new JSONObject();
            p.put("entry", entryId);
            emit(Models.EV_PURGE_ENTRY, "", p.toString());
            java.util.ArrayList<String> ids = new java.util.ArrayList<>();
            for (Models.Device dev : db.devices(true)) {
                ids.add(Sync.envelopeId(entryId, dev.id));
            }
            db.dropEnvelopes(ids);
        } catch (Exception ignored) {}
    }

    // ---------- 权限与文件选择 ----------

    public void needPermission(String perm, int code, Runnable ok) {
        if (checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            ok.run();
            return;
        }
        permOk = ok;
        markTransient();
        requestPermissions(new String[]{perm}, code);
    }

    public void needAudio(Runnable ok) {
        needPermission(android.Manifest.permission.RECORD_AUDIO, PERM_AUDIO, ok);
    }

    /** 保存到相册：Android 10+ 走 MediaStore 不用权限，老系统才要写外部存储。 */
    public void needStorage(Runnable ok) {
        if (android.os.Build.VERSION.SDK_INT >= 29) { ok.run(); return; }
        needPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE, PERM_STORAGE, ok);
    }

    public void needLocation(Runnable ok) {
        // FINE + COARSE 一起申请：部分 ROM 只给 coarse，或用户只勾了「大致位置」
        boolean fine = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean coarse = checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (fine || coarse) { ok.run(); return; }
        permOk = ok;
        markTransient();
        requestPermissions(new String[]{
                android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.ACCESS_COARSE_LOCATION}, PERM_LOCATION);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        boolean ok = false;
        for (int r : results) {
            if (r == android.content.pm.PackageManager.PERMISSION_GRANTED) { ok = true; break; }
        }
        if (ok && permOk != null) {
            Runnable r = permOk;
            permOk = null;
            r.run();
        } else if (!ok) {
            permOk = null;
            toast("没有授权，这一步已跳过");
        }
    }

    /** 相册：直接进系统图库 / 照片选择器，图片和视频一个入口，可多选。
     *  备份导入等仍走原来的文档选择器，不受影响。 */
    public void pick(String mime, int code, PickSink sink) {
        pickSink = sink;
        Intent i;
        final boolean avatar = (code == PICK_AVATAR);
        final boolean media = (code == PICK_MEDIA);
        if (avatar || media) {
            String[] types = avatar ? new String[]{"image/*"}
                    : new String[]{"image/*", "video/*"};
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                i = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);
                i.putExtra(Intent.EXTRA_MIME_TYPES, types);
                if (media) i.putExtra("android.provider.extra.PICK_IMAGES_MAX", 9);
            } else {
                i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                // 主类型写 image/* 时，华为 EMUI 直接把候选过滤成「只看图片」，
                // 而且默认落到文件管理器；改成 */* 再用 MIME 白名单限定，
                // 系统图库才会同时把照片和视频列出来。头像同理，但只留图片。
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, types);
                if (media) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                i.putExtra(Intent.EXTRA_LOCAL_ONLY, true);
            }
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        try {
            markTransient();
            if ((avatar || media) && android.os.Build.VERSION.SDK_INT < 33) {
                // 老机器（华为 Mate30 这类）：把系统图库的「照片」「视频」两个入口
                // 明确塞进选择器最前面，不用再进文件夹一层层找。头像只放「照片」。
                Intent photos = new Intent(Intent.ACTION_PICK,
                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
                Intent chooser = Intent.createChooser(i,
                        avatar ? "选一张图片当头像" : "从图库选照片或视频");
                if (avatar) {
                    chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{photos});
                } else {
                    Intent videos = new Intent(Intent.ACTION_PICK,
                            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI);
                    chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS,
                            new Intent[]{videos, photos});
                }
                startActivityForResult(chooser, code);
            } else if (avatar || media) {
                startActivityForResult(i, code);
            } else {
                startActivityForResult(Intent.createChooser(i, "选择文件"), code);
            }
        } catch (Exception e) {
            toast("没有可用的相册 / 文件选择器");
        }
    }

    /** 拍摄：调系统相机，输出直接写进 App 私有目录，不需要存储权限。 */
    public void capture(boolean video, PickSink sink) {
        pickSink = sink;
        captureVideo = video;
        String name = "shot-" + System.currentTimeMillis() + (video ? ".mp4" : ".jpg");
        captureFile = new java.io.File(CaptureProvider.dir(this), name);
        Intent i = new Intent(video
                ? android.provider.MediaStore.ACTION_VIDEO_CAPTURE
                : android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
        i.putExtra(android.provider.MediaStore.EXTRA_OUTPUT,
                CaptureProvider.uriFor(name));
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            markTransient();
            startActivityForResult(i, PICK_CAMERA);
        } catch (Exception e) {
            captureFile = null;
            toast("这台设备没有可用的相机");
        }
    }

    public void exportBackup() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/zip");
        String name = "此刻-备份-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA)
                .format(new Date()) + ".zip";
        i.putExtra(Intent.EXTRA_TITLE, name);
        try {
            markTransient();
            startActivityForResult(i, EXPORT_BACKUP);
        } catch (Exception e) {
            toast("没有可用的文件保存器");
        }
    }

    public void importBackup() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            markTransient();
            startActivityForResult(Intent.createChooser(i, "选择备份包"), IMPORT_BACKUP);
        } catch (Exception e) {
            toast("没有可用的文件选择器");
        }
    }

    /** 选定一个手机外部文件夹开启 1:1 增量实时备份（只需选这一次）。 */
    public void bindLiveBackupFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            markTransient();
            startActivityForResult(i, BIND_MIRROR_DIR);
        } catch (Exception e) {
            toast("这台设备不支持文件夹授权选择器");
        }
    }

    /** 一键直接切换「开启实时自动备份」（无需先选文件夹）。 */
    public void toggleLiveBackup() {
        boolean next = !prefs.autoMirrorEnabled();
        prefs.autoMirrorEnabled(next);
        if (next) {
            prefs.lastAutoMirrorError("");
            refresh();
            LiveBackup.mirrorImmediate(this, new LiveBackup.Callback() {
                @Override public void done(final boolean ok, final String msg) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            toast(ok ? ("✓ " + msg) : msg);
                            refresh();
                        }
                    });
                }
            });
        } else {
            prefs.lastAutoMirrorError("");
            toast("已关闭实时自动备份（目录里已有备份保留不动）");
            refresh();
        }
    }

    /** 手动点击「立即同步验证」：当场落盘并刷新读盘核验结果。 */
    public void syncLiveBackupNow() {
        if (!prefs.autoMirrorEnabled()) {
            prefs.autoMirrorEnabled(true);
        }
        prefs.lastAutoMirrorError("");
        LiveBackup.mirrorImmediate(this, new LiveBackup.Callback() {
            @Override public void done(final boolean ok, final String msg) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        toast(ok ? ("✓ " + msg) : msg);
                        refresh();
                    }
                });
            }
        });
    }

    public void switchToDefaultLiveBackupFolder() {
        prefs.autoMirrorTreeUri("");
        prefs.autoMirrorFolderName("");
        prefs.autoMirrorEnabled(true);
        toast("已切回默认实时备份目录");
        refresh();
        LiveBackup.trigger(this);
    }

    /** 一键从实时备份目录 1:1 完整还原（支持当前自定义目录、默认目录或新选外部目录）。 */
    public void askRestoreLiveBackup() {
        final boolean hasCustom = prefs.hasCustomMirrorFolder();
        final boolean hasDef = new java.io.File(LiveBackup.defaultMirrorDir(this), "manifest.json").exists();
        if (hasCustom || hasDef) {
            String dirName = hasCustom ? ("「" + prefs.autoMirrorFolderName() + "」") : "默认目录";
            CharSequence[] items = new CharSequence[]{
                    "从当前备份目录还原（" + dirName + "）",
                    "选择另一个外部实时备份文件夹还原…"
            };
            Dlg.list(this, "一键从实时备份还原", items, new Dlg.OnPick() {
                @Override public void onPick(int which) {
                    if (which == 0) {
                        if (hasCustom) confirmRestoreFromUri(Uri.parse(prefs.autoMirrorTreeUri()), false);
                        else confirmRestoreFromDefaultDir();
                    } else {
                        pickFolderForRestore();
                    }
                }
            });
        } else {
            pickFolderForRestore();
        }
    }

    private void confirmRestoreFromDefaultDir() {
        new AlertDialog.Builder(this)
                .setTitle("从默认实时备份 1:1 还原？")
                .setMessage("将按默认实时备份目录里的最新状态完整还原。")
                .setNegativeButton("取消", null)
                .setPositiveButton("立即还原", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                try {
                                    final String msg = LiveBackup.restoreFromLocalDir(
                                            MainActivity.this, LiveBackup.defaultMirrorDir(MainActivity.this));
                                    runOnUiThread(new Runnable() {
                                        @Override public void run() {
                                            toast(msg);
                                            profileChanged();
                                        }
                                    });
                                } catch (final Exception ex) {
                                    runOnUiThread(new Runnable() {
                                        @Override public void run() {
                                            toast("还原失败：" + ex.getMessage());
                                        }
                                    });
                                }
                            }
                        }).start();
                    }
                }).show();
    }

    private void pickFolderForRestore() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            markTransient();
            startActivityForResult(i, RESTORE_MIRROR_DIR);
        } catch (Exception e) {
            toast("这台设备不支持文件夹选择器");
        }
    }

    private void confirmRestoreFromUri(final Uri treeUri, final boolean alsoBind) {
        new AlertDialog.Builder(this)
                .setTitle("从实时备份 1:1 还原？")
                .setMessage("将按该实时备份文件夹里的最新状态完整还原（包含全部记录、修改记录、本子、暂弃箱及删除状态）。")
                .setNegativeButton("取消", null)
                .setPositiveButton("立即还原", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        toast("正在从实时备份还原…");
                        new Thread(new Runnable() {
                            @Override public void run() {
                                try {
                                    final String msg = LiveBackup.restoreFromTree(MainActivity.this, treeUri);
                                    if (alsoBind) {
                                        prefs.autoMirrorTreeUri(treeUri.toString());
                                        prefs.autoMirrorFolderName(LiveBackup.resolveTreeDisplayName(MainActivity.this, treeUri));
                                        prefs.autoMirrorEnabled(true);
                                        prefs.lastAutoMirrorAt(System.currentTimeMillis());
                                    }
                                    runOnUiThread(new Runnable() {
                                        @Override public void run() {
                                            toast(msg);
                                            profileChanged();
                                        }
                                    });
                                } catch (final Exception ex) {
                                    runOnUiThread(new Runnable() {
                                        @Override public void run() {
                                            toast("还原失败：" + ex.getMessage());
                                        }
                                    });
                                }
                            }
                        }).start();
                    }
                }).show();
    }

    public void disableLiveBackup() {
        prefs.autoMirrorEnabled(false);
        toast("已关闭实时自动备份（文件夹里已有备份保留不动）");
        refresh();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (result != RESULT_OK) return;
        Uri u = data == null ? null : data.getData();
        if (code == PICK_CAMERA) {
            if (captureFile != null && captureFile.exists() && captureFile.length() > 0) {
                ArrayList<Uri> one = new ArrayList<>();
                one.add(CaptureProvider.uriFor(captureFile.getName()));
                if (pickSink != null) pickSink.onPicked(PICK_CAMERA, one);
            } else {
                toast("没有拍到内容");
            }
            captureFile = null;
            return;
        }
        if (code == EXPORT_BACKUP) {
            if (u == null) return;
            final Uri target = u;
            toast("正在打包备份…");
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        final String s = Backup.export(MainActivity.this, target, db, store, prefs);
                        runOnUiThread(new Runnable() {
                            @Override public void run() { toast(s); refresh(); }
                        });
                    } catch (final Exception ex) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() { toast("导出失败：" + ex.getMessage()); }
                        });
                    }
                }
            }).start();
            return;
        }
        if (code == BIND_MIRROR_DIR) {
            if (u == null) return;
            try {
                getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {}
            prefs.autoMirrorTreeUri(u.toString());
            final String folderName = LiveBackup.resolveTreeDisplayName(this, u);
            prefs.autoMirrorFolderName(folderName);
            prefs.autoMirrorEnabled(true);
            toast("已绑定「" + folderName + "」· 正在执行首次实时备份…");
            refresh();
            LiveBackup.mirrorImmediate(this, new LiveBackup.Callback() {
                @Override public void done(final boolean ok, final String msg) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            toast(msg);
                            refresh();
                        }
                    });
                }
            });
            return;
        }
        if (code == RESTORE_MIRROR_DIR) {
            if (u == null) return;
            try {
                getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {}
            confirmRestoreFromUri(u, true);
            return;
        }
        if (code == IMPORT_BACKUP) {
            if (u == null) return;
            final Uri source = u;
            new AlertDialog.Builder(this)
                    .setTitle("导入备份？")
                    .setMessage("按记录 ID 只增不覆盖，已有记录不会被改动；"
                            + "会同时把备份里自己设的头像和设备名带过来（之后可随时再改）。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("导入", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int w) {
                            toast("正在导入…");
                            new Thread(new Runnable() {
                                @Override public void run() {
                                    try {
                                        final String s = Backup.importZip(MainActivity.this,
                                                source, db, store, prefs);
                                        runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                toast(s);
                                                profileChanged();   // 头像/名字写进本机名册并同步
                                            }
                                        });
                                    } catch (final Exception ex) {
                                        runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                toast("导入失败：" + ex.getMessage());
                                            }
                                        });
                                    }
                                }
                            }).start();
                        }
                    }).show();
            return;
        }
        if (pickSink != null) {
            ArrayList<Uri> uris = new ArrayList<>();
            if (u != null) uris.add(u);
            android.content.ClipData clip = data.getClipData();
            if (clip != null) {
                uris.clear();
                for (int k = 0; k < clip.getItemCount(); k++) {
                    Uri cu = clip.getItemAt(k).getUri();
                    if (cu != null) uris.add(cu);
                }
            }
            pickSink.onPicked(code, uris);
        }
    }

    // ---------- 杂项 ----------

    /** 时间轴上的地点行：命名 / 让高德重新解析 / 在地图里看。绝不显示经纬度。 */
    public void locationActions(final Models.Entry e) {
        if (e.origin != 0 && !isMyDeviceOwner()) { openMap(e); return; }
        CharSequence[] items = {"给这个地点命名", "让高德自动解析地名", "在地图里看"};
        Dlg.list(this, Fmt.location(e), items, new Dlg.OnPick() {
            @Override public void onPick(int w) {
                if (w == 0) askPlaceName(e);
                else if (w == 1) resolvePlaceFor(e);
                else openMap(e);
            }
        });
    }

    private void askPlaceName(final Models.Entry e) {
        final EditText et = new EditText(this);
        et.setHint("给这个地点起个名字");
        if (e.address != null) et.setText(e.address);
        et.setPadding(Ui.dp(this, 20), Ui.dp(this, 14), Ui.dp(this, 20), Ui.dp(this, 14));
        new AlertDialog.Builder(this)
                .setTitle("地点名字")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String s = et.getText().toString().trim();
                        db.setAddress(e.id, s);
                        LiveBackup.trigger(MainActivity.this);
                        toast(s.isEmpty() ? "已清除地名" : "已记下地名");
                        refresh();
                    }
                }).show();
    }

    private void resolvePlaceFor(final Models.Entry e) {
        if (!prefs.hasAmapKey()) {
            toast("还没填高德 Key：设置 → 高德地点服务");
            return;
        }
        toast("正在解析地名…");
        Geo.place(e.lat, e.lon, prefs.amapKey(), new Geo.Callback() {
            @Override public void done(String place) {
                if (place == null || place.trim().isEmpty()) {
                    toast("没解析出来，可以手动命名");
                    return;
                }
                db.setAddress(e.id, place.trim());
                LiveBackup.trigger(MainActivity.this);
                toast("地名：" + place.trim());
                refresh();
            }
        });
    }

    /** 发布后的共享/收权：和发布前同一套三项，只写权限事件，不改正文。 */
    public void shareDialog(final Models.Entry e) {
        if (e.origin != 0 && !isMyDeviceOwner()) { toast("只有本人设备可设置查看与修改权限"); return; }
        final List<Models.Device> all = db.devices(true);
        final java.util.ArrayList<Models.Device> others = new java.util.ArrayList<>();
        for (Models.Device d : all) if (!d.id.equals(prefs.deviceId())) others.add(d);
        VisDialog.show(this, others, e.visibility, e.sharedTo,
                new Runnable() {
                    @Override public void run() { goDevices(); }
                },
                new VisDialog.Pick() {
                    @Override public void onPick(String vis, String sharedTo) {
                        applyVisibility(e, vis, sharedTo);
                    }
                },
                new VisDialog.Extra() {
                    @Override public String editSummary() {
                        Models.Entry now = db.entry(e.id);
                        if (now == null) return "本人设备均可改 · 点这里给外人设备授权";
                        if (now.editAll) return "所有设备均可修改 · 点一下可收回外人修改权";
                        int n = 0;
                        if (now.editableTo != null)
                            for (String s : now.editableTo.split(",")) if (!s.isEmpty()) n++;
                        return n > 0 ? "本人设备 + 已授权 " + n + " 台外人可改"
                                : "本人设备均可改 · 外人默认不可改";
                    }
                    @Override public String deliverySummary() {
                        return "已送达 " + db.deliveries(e.id).size() + " 台 · 点开看名单";
                    }
                    @Override public void onEditPermission() {
                        final Models.Entry now = db.entry(e.id);
                        if (now == null) return;
                        EditPermDialog.show(MainActivity.this, others,
                                now.editableTo == null ? "" : now.editableTo,
                                now.editAll, Models.VIS_ALL.equals(now.visibility)
                                        || Models.VIS_OWNERS.equals(now.visibility),
                                new EditPermDialog.Pick() {
                                    @Override public void onPick(String editableTo, boolean editAll) {
                                        setEditPermission(now, editableTo, editAll);
                                    }
                                });
                    }
                    @Override public void onDelivery() {
                        Models.Entry now = db.entry(e.id);
                        deliveryDialog(now == null ? e : now);
                    }
                });
    }

    private void setAllVisibility(Models.Entry e, String vis, String sharedTo) {
        if (e.origin != 0 && !isMyDeviceOwner()) { toast("只有本人设备可修改权限"); return; }
        db.setVisibility(e.id, vis, sharedTo);
        if (Models.VIS_PRIVATE.equals(vis)) {
            db.setEditPermission(e.id, "", false);
            emitPurgeEntry(e.id);
            db.clearDeliveredEntry(e.id);
        }
        if (Models.VIS_ALL.equals(vis) || Models.VIS_OWNERS.equals(vis)) {
            Models.Entry fresh = db.entry(e.id);
            if (fresh != null) Sync.get().queueForAllRecipients(fresh);
        }
        refresh();
        Sync.get().kick(true);
        LiveBackup.trigger(this);
    }

    private void applyVisibility(final Models.Entry e, String vis, String sharedTo) {
        if (e.origin != 0 && !isMyDeviceOwner()) { toast("只有本人设备可修改权限"); return; }
        if (Models.VIS_PRIVATE.equals(vis)) {
            setAllVisibility(e, vis, "");
            toast("已设为仅本人私密（外人一律不可看）");
            return;
        }
        if (Models.VIS_OWNERS.equals(vis)) {
            setAllVisibility(e, vis, "");
            toast("已设为本人设备可看");
            return;
        }
        if (Models.VIS_ALL.equals(vis)) {
            setAllVisibility(e, vis, "");
            toast("已共享给所有人全部可看");
            return;
        }
        String old = e.sharedTo == null ? "" : e.sharedTo;
        db.setVisibility(e.id, Models.VIS_MEMBERS, sharedTo);
        // 指定成员可见时，全群可改自动关闭，且移出可见名单的设备一并收回可改权限
        if (e.editAll || (e.editableTo != null && !e.editableTo.isEmpty())) {
            java.util.ArrayList<String> editKeep = new java.util.ArrayList<>();
            String allowed = "," + (sharedTo == null ? "" : sharedTo) + ",";
            if (e.editableTo != null) {
                for (String x : e.editableTo.split(",")) {
                    if (!x.isEmpty() && allowed.contains("," + x + ",")) editKeep.add(x);
                }
            }
            db.setEditPermission(e.id, android.text.TextUtils.join(",", editKeep), false);
        }
        Models.Entry fresh = db.entry(e.id);
        java.util.ArrayList<String> stale = new java.util.ArrayList<>();
        for (Models.Device d : db.devices(true)) {
            if (d.id.equals(prefs.deviceId())) continue;
            boolean had = ("," + old + ",").contains("," + d.id + ",");
            boolean now = ("," + sharedTo + ",").contains("," + d.id + ",");
            if (now && fresh != null) Sync.get().queueEnvelope(fresh, d.id);
            if (!now) {
                stale.add(Sync.envelopeId(e.id, d.id));
                db.clearDelivered(e.id, d.id);
            }
            if (now == had) continue;
            try {
                JSONObject p = new JSONObject();
                p.put("entry", e.id);
                p.put("device", d.id);
                emit(now ? Models.EV_GRANT : Models.EV_REVOKE, d.id, p.toString());
            } catch (Exception ignored) {}
        }
        if (!stale.isEmpty()) db.dropEnvelopes(stale);
        toast("权限已更新");
        refresh();
        Sync.get().kick(true);
        LiveBackup.trigger(this);
    }

    public void toast(String s) {
        Toast.makeText(this, s == null ? "" : s, Toast.LENGTH_SHORT).show();
    }

    public void openMap(Models.Entry e) {
        if (!e.hasLocation()) return;
        try {
            Uri u = Uri.parse("geo:" + e.lat + "," + e.lon + "?z=18&q=" + e.lat + "," + e.lon);
            markTransient();
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (Exception ex) {
            toast("这台设备没有可用的地图应用");
        }
    }

    public String displayName(Uri u) {
        Cursor c = null;
        try {
            c = getContentResolver().query(u, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) return c.getString(i);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return "附件";
    }
}
