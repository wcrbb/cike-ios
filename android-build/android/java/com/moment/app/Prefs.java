package com.moment.app;

import android.content.Context;
import android.content.SharedPreferences;

/** 轻量的界面状态与本机设置。记录本身一律在 SQLite，不放在这里。
 *  PIN 与高德 Key 都只存本机：不进备份 zip、不进日志、PIN 绝不参与同步。 */
public final class Prefs {
    private static final String NAME = "moment_prefs";
    private final SharedPreferences p;

    public Prefs(Context c) {
        p = c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public String notebook() { return p.getString("notebook", Db.DEFAULT_NOTEBOOK); }
    public void notebook(String id) { p.edit().putString("notebook", id).apply(); }

    /** 本机 PIN：各设备独立设置，不跨设备同步。 */
    public String pin() { return p.getString("pin", ""); }
    public void pin(String v) { p.edit().putString("pin", v == null ? "" : v).apply(); }
    public boolean locked() { return !pin().isEmpty(); }

    public long lastExport() { return p.getLong("last_export", 0); }
    public void lastExport(long t) { p.edit().putLong("last_export", t).apply(); }

    public boolean remindExport() { return p.getBoolean("remind_export", true); }
    public void remindExport(boolean b) { p.edit().putBoolean("remind_export", b).apply(); }

    // ---------- 外部目录 1:1 增量实时自动备份（支持一键直开默认目录 + 可选 SAF 文件夹） ----------
    public boolean autoMirrorEnabled() {
        return p.getBoolean("auto_mirror_enabled", false);
    }
    public boolean hasCustomMirrorFolder() {
        return !autoMirrorTreeUri().isEmpty();
    }
    public void autoMirrorEnabled(boolean b) {
        p.edit().putBoolean("auto_mirror_enabled", b).apply();
    }
    public String autoMirrorTreeUri() { return p.getString("auto_mirror_tree_uri", ""); }
    public void autoMirrorTreeUri(String u) {
        p.edit().putString("auto_mirror_tree_uri", u == null ? "" : u).apply();
    }
    public String autoMirrorFolderName() { return p.getString("auto_mirror_folder_name", ""); }
    public void autoMirrorFolderName(String n) {
        p.edit().putString("auto_mirror_folder_name", n == null ? "" : n).apply();
    }
    public long lastAutoMirrorAt() { return p.getLong("last_auto_mirror_at", 0L); }
    public void lastAutoMirrorAt(long t) { p.edit().putLong("last_auto_mirror_at", t).apply(); }
    public int lastAutoMirrorCount() { return p.getInt("last_auto_mirror_count", 0); }
    public void lastAutoMirrorCount(int c) { p.edit().putInt("last_auto_mirror_count", c).apply(); }
    public int lastAutoMirrorMediaCount() { return p.getInt("last_auto_mirror_media_count", 0); }
    public void lastAutoMirrorMediaCount(int c) { p.edit().putInt("last_auto_mirror_media_count", c).apply(); }
    public String lastAutoMirrorError() { return p.getString("last_auto_mirror_error", ""); }
    public void lastAutoMirrorError(String s) {
        p.edit().putString("last_auto_mirror_error", s == null ? "" : s).apply();
    }

    /** 0 = B 默认；1..5 = 五套概念主题。只影响绘制层。 */
    public int theme() { return p.getInt("theme", 0); }
    public void theme(int i) { p.edit().putInt("theme", i).apply(); }

    public String deviceId() {
        String s = p.getString("device_id", "");
        if (s.isEmpty()) {
            s = Models.uuid();
            p.edit().putString("device_id", s).apply();
        }
        return s;
    }

    /** 显示给别人的设备名，可改；默认取机型。 */
    public String deviceName() {
        String s = p.getString("device_name", "");
        if (s.isEmpty()) {
            s = defaultName();
            p.edit().putString("device_name", s).apply();
        }
        return s;
    }

    public void deviceName(String s) {
        String v = s == null || s.trim().isEmpty() ? defaultName() : s.trim();
        if (!v.equals(deviceName())) bumpProfileRev();
        p.edit().putString("device_name", v).apply();
    }

    private String defaultName() {
        String model = android.os.Build.MODEL;
        if (model == null || model.isEmpty()) model = "我的设备";
        return model.length() > 18 ? model.substring(0, 18) : model;
    }

    public String draft() { return p.getString("draft", ""); }
    public void draft(String json) { p.edit().putString("draft", json).apply(); }

    // ---------- 高德 Web 服务 Key ----------
    // 用户明确：不做单独加密、不设 PIN 门槛。设置页默认隐藏，点小眼睛直接看明文。
    // 每台可手动填；配对时本机为空则接收首次下发。不进备份、不进日志。

    public String amapKey() { return p.getString("amap_key", ""); }
    public void amapKey(String k) {
        p.edit().putString("amap_key", k == null ? "" : k.trim()).apply();
    }
    public boolean hasAmapKey() { return !amapKey().isEmpty(); }

    // ---------- 群 / 主手机 ----------
    // 主手机由用户手动指定，默认谁都不是；不按安装先后自动定。

    public String groupId() {
        String s = p.getString("group_id", "");
        if (s.isEmpty()) {
            s = Models.uuid();
            p.edit().putString("group_id", s).apply();
        }
        return s;
    }
    public void groupId(String s) { p.edit().putString("group_id", s).apply(); }

    /** 本群管理员设备 ID，空 = 还未指定主手机。 */
    public String adminId() { return p.getString("admin_id", ""); }
    public void adminId(String s) { p.edit().putString("admin_id", s == null ? "" : s).apply(); }
    public boolean hasAdmin() { return !adminId().isEmpty(); }
    public boolean isAdmin() { return hasAdmin() && adminId().equals(deviceId()); }

    /** 管理员转移恢复码：主手机丢了用它在新设备接管。只在本机显示，不进备份。 */
    public String transferCode() {
        String s = p.getString("transfer_code", "");
        if (s.isEmpty()) {
            s = randomCode(12);
            p.edit().putString("transfer_code", s).apply();
        }
        return s;
    }
    public void transferCode(String s) {
        p.edit().putString("transfer_code", s == null ? "" : s).apply();
    }

    /** 主手机恢复码的哈希：只给其它设备校验输入用，界面不显示明文、不进备份。 */
    public String adminTransferHash() { return p.getString("admin_transfer_hash", ""); }
    public void adminTransferHash(String s) {
        p.edit().putString("admin_transfer_hash", s == null ? "" : s).apply();
    }

    /** 密钥世代：踢人后 +1，逼所有设备作废旧会话密钥。 */
    public long epoch() { return p.getLong("epoch", 1); }
    public void epoch(long v) { p.edit().putLong("epoch", v).apply(); }
    public long bumpEpoch() {
        long v = epoch() + 1;
        epoch(v);
        return v;
    }

    // ---------- 同步状态 ----------

    public long lastSyncAt() { return p.getLong("last_sync", 0); }
    public void lastSyncAt(long t) { p.edit().putLong("last_sync", t).apply(); }

    /** 状态字：已同步 / 同步中 / 等对方上线 / 未指定主手机 / 未连接 WiFi。 */
    public String syncState() { return p.getString("sync_state", "还没同步过"); }
    public void syncState(String s) { p.edit().putString("sync_state", s).apply(); }

    public long lastRevSent() { return p.getLong("last_rev_sent", 0); }
    public void lastRevSent(long v) { p.edit().putLong("last_rev_sent", v).apply(); }

    /** 每台对端设备各自的水位线，只推它没见过的记录/事件，避免每次全量重传。 */
    public long peerRev(String peerId) { return p.getLong("rev_" + peerId, 0); }
    public void peerRev(String peerId, long v) {
        p.edit().putLong("rev_" + peerId, v).apply();
    }

    /** 已成功配对（拿到群配置）。 */
    public boolean paired() { return p.getBoolean("paired", false); }
    public void paired(boolean b) { p.edit().putBoolean("paired", b).apply(); }

    public boolean autoSync() { return p.getBoolean("auto_sync", true); }
    public void autoSync(boolean b) { p.edit().putBoolean("auto_sync", b).apply(); }

    /** 自动同步间隔：5 秒 ~ 24 小时，默认 30 秒。用户可在设置里手填秒 / 分 / 时。 */
    public long syncIntervalMs() {
        long v = p.getLong("sync_interval", 30_000L);
        return v < 5_000L ? 5_000L : (v > 86_400_000L ? 86_400_000L : v);
    }
    public void syncIntervalMs(long v) {
        if (v < 5_000L) v = 5_000L;
        if (v > 86_400_000L) v = 86_400_000L;
        p.edit().putLong("sync_interval", v).apply();
    }

    public static String intervalLabel(long ms) {
        if (ms >= 3_600_000L && ms % 3_600_000L == 0) return (ms / 3_600_000L) + " 小时";
        if (ms >= 60_000L && ms % 60_000L == 0) return (ms / 60_000L) + " 分钟";
        return (ms / 1000L) + " 秒";
    }

    /** 本机头像：96×96 JPEG 的 Base64，随设备名册同步，改了其它设备刷新即更新。 */
    public String avatar() { return p.getString("avatar", ""); }
    public void avatar(String s) {
        String v = s == null ? "" : s;
        if (!v.equals(avatar())) bumpProfileRev();
        p.edit().putString("avatar", v).apply();
    }

    /**
     * 资料版本：只有这台设备改自己的名字 / 头像时才自增，随名册同步给别的设备。
     * 第三台设备转发的旧名册版本号更小，接收方据此不覆盖，避免刚换的头像被顶回去。
     * 用 max(旧值+1, 当前时间) 而不是纯计数，换机导入备份后也不会比别人小。
     */
    public long profileRev() { return p.getLong("profile_rev", 0L); }
    public void profileRev(long v) { p.edit().putLong("profile_rev", v).apply(); }
    public long bumpProfileRev() {
        long v = Math.max(profileRev() + 1, System.currentTimeMillis());
        profileRev(v);
        return v;
    }

    public String manualIp() { return p.getString("manual_ip", ""); }
    public void manualIp(String s) {
        p.edit().putString("manual_ip", s == null ? "" : s.trim()).apply();
    }

    // ---------- NAS / 云端同步服务器配置与历史局域网 IP 记忆 ----------
    public boolean relayEnabled() { return p.getBoolean("relay_enabled", false); }
    public void relayEnabled(boolean b) { p.edit().putBoolean("relay_enabled", b).apply(); }

    public String relayUrl() { return p.getString("relay_url", ""); }
    public void relayUrl(String s) {
        p.edit().putString("relay_url", s == null ? "" : s.trim()).apply();
    }

    public String relayToken() { return p.getString("relay_token", ""); }
    public void relayToken(String s) {
        p.edit().putString("relay_token", s == null ? "" : s.trim()).apply();
    }

    public void rememberPeerIp(String peerId, String ip) {
        if (peerId == null || peerId.isEmpty() || ip == null || ip.isEmpty()
                || "127.0.0.1".equals(ip)) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(p.getString("peer_ips", "{}"));
            o.put(peerId, ip);
            p.edit().putString("peer_ips", o.toString()).apply();
        } catch (Exception ignored) {}
    }

    public java.util.List<String> knownPeerIps() {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        try {
            org.json.JSONObject o = new org.json.JSONObject(p.getString("peer_ips", "{}"));
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                String ip = o.optString(k, "").trim();
                if (!ip.isEmpty() && !out.contains(ip)) out.add(ip);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static String randomCode(int n) {
        java.security.SecureRandom r = new java.security.SecureRandom();
        StringBuilder s = new StringBuilder();
        final String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        for (int i = 0; i < n; i++) s.append(alphabet.charAt(r.nextInt(alphabet.length())));
        return s.toString();
    }

    public static String randomDigits(int n) {
        java.security.SecureRandom r = new java.security.SecureRandom();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append(r.nextInt(10));
        return s.toString();
    }
}
