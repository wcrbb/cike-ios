package com.moment.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * 本地 SQLite。表里刻意没有 updated_at / edited_at —— 发布即定稿写进结构里。
 * v2 增加：可见性、成员名册、同步事件、离线加密信封、本机配置。
 */
public final class Db extends SQLiteOpenHelper {
    private static final String NAME = "moment.db";
    private static final int VERSION = 7;
    public static final String DEFAULT_NOTEBOOK = "default";

    private static final String T_NB = "notebooks";
    private static final String T_ENTRY = "entries";
    private static final String T_ATT = "attachments";
    private static final String T_DEV = "devices";
    private static final String T_EVENT = "sync_events";
    private static final String T_ENV = "envelopes";
    private static final String T_CFG = "config";
    /** 纯本机视图属性：置顶。刻意不进同步载荷、不进 mergeRemote，只进备份包。 */
    private static final String T_FLAG = "local_flags";
    /** 已送达名单：只记作者本机「推给了谁」，不进同步通道。 */
    private static final String T_DELIVERY = "delivery";

    public Db(Context c) {
        super(c, NAME, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE " + T_NB + " ("
                + "id TEXT PRIMARY KEY, name TEXT NOT NULL, "
                + "created_at INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0)");
        createEntries(d);
        d.execSQL("CREATE INDEX idx_entry_nb_time ON " + T_ENTRY
                + " (notebook_id, created_at DESC)");
        d.execSQL("CREATE TABLE " + T_ATT + " ("
                + "id TEXT PRIMARY KEY, entry_id TEXT NOT NULL, kind TEXT NOT NULL, "
                + "path TEXT NOT NULL, mime TEXT, sha256 TEXT, pair_id TEXT, "
                + "duration_ms INTEGER, size_bytes INTEGER, width INTEGER, height INTEGER, "
                + "sort_order INTEGER NOT NULL DEFAULT 0)");
        d.execSQL("CREATE INDEX idx_att_entry ON " + T_ATT + " (entry_id)");
        createExtra(d);
        createFlags(d);
        d.execSQL("INSERT INTO " + T_NB + " (id,name,created_at,deleted) VALUES ('"
                + DEFAULT_NOTEBOOK + "','随手记'," + System.currentTimeMillis() + ",0)");
    }

    private void createEntries(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE " + T_ENTRY + " ("
                + "id TEXT PRIMARY KEY, notebook_id TEXT NOT NULL, "
                + "created_at INTEGER NOT NULL, tz_id TEXT, text TEXT, "
                + "state TEXT NOT NULL, published_at INTEGER, pending_until INTEGER, "
                + "lat REAL, lon REAL, accuracy REAL, address TEXT, location_at INTEGER, "
                + "device_id TEXT, schema_version INTEGER NOT NULL DEFAULT 2, "
                + "visibility TEXT NOT NULL DEFAULT 'private', shared_to TEXT NOT NULL DEFAULT '', "
                + "rev INTEGER NOT NULL DEFAULT 0, last_op_at INTEGER NOT NULL DEFAULT 0, "
                + "origin INTEGER NOT NULL DEFAULT 0, "
                + "editable_to TEXT NOT NULL DEFAULT '', edit_all INTEGER NOT NULL DEFAULT 0, "
                + "edited_by TEXT NOT NULL DEFAULT '', edited_at INTEGER NOT NULL DEFAULT 0, "
                + "edit_log TEXT NOT NULL DEFAULT '[]', "
                + "revisions_json TEXT NOT NULL DEFAULT '[]')");
    }

    private void createExtra(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE " + T_DEV + " ("
                + "id TEXT PRIMARY KEY, name TEXT, model TEXT, pub_key TEXT, fingerprint TEXT, "
                + "status TEXT NOT NULL DEFAULT 'ACTIVE', joined_at INTEGER, last_seen INTEGER, "
                + "is_admin INTEGER NOT NULL DEFAULT 0, "
                + "avatar TEXT NOT NULL DEFAULT '', "
                + "profile_rev INTEGER NOT NULL DEFAULT 0, "
                + "role TEXT NOT NULL DEFAULT 'self', "
                + "guest_perm TEXT NOT NULL DEFAULT 'selected')");
        d.execSQL("CREATE TABLE " + T_EVENT + " ("
                + "id TEXT PRIMARY KEY, kind TEXT NOT NULL, target TEXT, payload_json TEXT, "
                + "created_at INTEGER, rev INTEGER, delivered INTEGER NOT NULL DEFAULT 0)");
        d.execSQL("CREATE TABLE " + T_ENV + " ("
                + "id TEXT PRIMARY KEY, to_device TEXT NOT NULL, from_device TEXT, kind TEXT, "
                + "cipher TEXT, created_at INTEGER)");
        d.execSQL("CREATE INDEX idx_env_to ON " + T_ENV + " (to_device)");
        d.execSQL("CREATE TABLE " + T_CFG + " (k TEXT PRIMARY KEY, v TEXT)");
        d.execSQL("CREATE TABLE IF NOT EXISTS " + T_DELIVERY + " ("
                + "entry_id TEXT NOT NULL, device_id TEXT NOT NULL, at INTEGER NOT NULL, "
                + "PRIMARY KEY(entry_id, device_id))");
    }

    private void createFlags(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE IF NOT EXISTS " + T_FLAG + " ("
                + "entry_id TEXT PRIMARY KEY, pinned_at INTEGER NOT NULL DEFAULT 0)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase d, int oldV, int newV) {
        if (oldV < 2) {
            // 逐列补，缺哪列补哪列；已有记录一条不动、时间戳一个不改
            addColumn(d, "visibility", "TEXT NOT NULL DEFAULT 'private'");
            addColumn(d, "shared_to", "TEXT NOT NULL DEFAULT ''");
            addColumn(d, "rev", "INTEGER NOT NULL DEFAULT 0");
            addColumn(d, "last_op_at", "INTEGER NOT NULL DEFAULT 0");
            addColumn(d, "origin", "INTEGER NOT NULL DEFAULT 0");
            d.execSQL("UPDATE " + T_ENTRY + " SET last_op_at = created_at WHERE last_op_at = 0");
            createExtra(d);
        }
        if (oldV < 3) {
            createFlags(d);
            // 旧版「待定稿」是撤销窗口的中间状态；v2.1 发布即定稿，历史记录一次性归一。
            d.execSQL("UPDATE " + T_ENTRY + " SET state='" + Models.FINAL
                    + "' WHERE state='" + Models.PENDING + "'");
            d.execSQL("UPDATE " + T_ENTRY + " SET published_at=created_at WHERE published_at=0");
        }
        if (oldV < 4) {
            // v4：单条「可修改」授权 + 修改留痕 + 设备头像 + 已送达名单。
            // 全部默认关闭，老记录一条不动、首次时间一个不改。
            addColumnTo(d, T_ENTRY, "editable_to", "TEXT NOT NULL DEFAULT ''");
            addColumnTo(d, T_ENTRY, "edit_all", "INTEGER NOT NULL DEFAULT 0");
            addColumnTo(d, T_ENTRY, "edited_by", "TEXT NOT NULL DEFAULT ''");
            addColumnTo(d, T_ENTRY, "edited_at", "INTEGER NOT NULL DEFAULT 0");
            addColumnTo(d, T_ENTRY, "edit_log", "TEXT NOT NULL DEFAULT '[]'");
            addColumnTo(d, T_DEV, "avatar", "TEXT NOT NULL DEFAULT ''");
            d.execSQL("CREATE TABLE IF NOT EXISTS " + T_DELIVERY + " ("
                    + "entry_id TEXT NOT NULL, device_id TEXT NOT NULL, at INTEGER NOT NULL, "
                    + "PRIMARY KEY(entry_id, device_id))");
        }
        if (oldV < 5) {
            // v5：设备资料版本号。只有本人改自己的名字/头像才会抬版本，
            // 防止第三台设备转发的旧名册把刚上传的头像覆盖回去。
            addColumnTo(d, T_DEV, "profile_rev", "INTEGER NOT NULL DEFAULT 0");
        }
        if (oldV < 6) {
            // v6：保留最初发布的原始正文与附件，每次修改追加到 revisions_json。
            addColumnTo(d, T_ENTRY, "revisions_json", "TEXT NOT NULL DEFAULT '[]'");
        }
        if (oldV < 7) {
            // v7：设备分「本人设备 / 外人设备」及外人查看范围（全部可看 / 选择内容可看）。
            addColumnTo(d, T_DEV, "role", "TEXT NOT NULL DEFAULT 'self'");
            addColumnTo(d, T_DEV, "guest_perm", "TEXT NOT NULL DEFAULT 'selected'");
        }
    }

    private void addColumn(SQLiteDatabase d, String name, String def) {
        addColumnTo(d, T_ENTRY, name, def);
    }

    private void addColumnTo(SQLiteDatabase d, String table, String name, String def) {
        Cursor c = d.rawQuery("PRAGMA table_info(" + table + ")", null);
        boolean has = false;
        while (c.moveToNext()) {
            if (name.equals(c.getString(c.getColumnIndex("name")))) { has = true; break; }
        }
        c.close();
        if (!has) d.execSQL("ALTER TABLE " + table + " ADD COLUMN " + name + " " + def);
    }

    /** Lamport 时钟：本机每次操作都取全局最大 +1，跨设备合并时才有可比性。 */
    public long nextRev() {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT MAX(m) FROM (SELECT MAX(rev) AS m FROM " + T_ENTRY
                        + " UNION ALL SELECT MAX(rev) AS m FROM " + T_EVENT + ")", null);
        long max = 0;
        if (c.moveToFirst()) max = c.getLong(0);
        c.close();
        return max + 1;
    }

    // ---------- 本机配置（APIK 等；不进备份包） ----------

    public String cfg(String k, String dft) {
        Cursor c = getReadableDatabase().query(T_CFG, new String[]{"v"},
                "k=?", new String[]{k}, null, null, null);
        String s = dft;
        if (c.moveToFirst()) s = c.getString(0);
        c.close();
        return s == null ? dft : s;
    }

    public void setCfg(String k, String v) {
        ContentValues x = new ContentValues();
        x.put("k", k);
        x.put("v", v);
        getWritableDatabase().insertWithOnConflict(T_CFG, null, x,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    // ---------- 本子 ----------

    public List<Models.Notebook> notebooks() {
        ArrayList<Models.Notebook> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_NB, null, "deleted=0", null,
                null, null, "created_at ASC");
        while (c.moveToNext()) {
            Models.Notebook n = new Models.Notebook();
            n.id = c.getString(c.getColumnIndexOrThrow("id"));
            n.name = c.getString(c.getColumnIndexOrThrow("name"));
            n.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
            n.deleted = c.getInt(c.getColumnIndexOrThrow("deleted"));
            out.add(n);
        }
        c.close();
        return out;
    }

    public String notebookName(String id) {
        Cursor c = getReadableDatabase().query(T_NB, new String[]{"name"},
                "id=?", new String[]{id}, null, null, null);
        String s = "随手记";
        if (c.moveToFirst()) s = c.getString(0);
        c.close();
        return s;
    }

    public void addNotebook(Models.Notebook n) {
        ContentValues v = new ContentValues();
        v.put("id", n.id);
        v.put("name", n.name);
        v.put("created_at", n.createdAt);
        v.put("deleted", n.deleted);
        getWritableDatabase().insertWithOnConflict(T_NB, null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    public void renameNotebook(String id, String name) {
        ContentValues v = new ContentValues();
        v.put("name", name);
        getWritableDatabase().update(T_NB, v, "id=?", new String[]{id});
    }

    public void deleteNotebook(String id) {
        if (DEFAULT_NOTEBOOK.equals(id)) return;
        ContentValues v = new ContentValues();
        v.put("deleted", 1);
        getWritableDatabase().update(T_NB, v, "id=?", new String[]{id});
    }

    public List<Models.Notebook> allNotebooks() {
        ArrayList<Models.Notebook> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_NB, null, null, null,
                null, null, "created_at ASC");
        while (c.moveToNext()) {
            Models.Notebook n = new Models.Notebook();
            n.id = c.getString(c.getColumnIndexOrThrow("id"));
            n.name = c.getString(c.getColumnIndexOrThrow("name"));
            n.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
            n.deleted = c.getInt(c.getColumnIndexOrThrow("deleted"));
            out.add(n);
        }
        c.close();
        return out;
    }

    public void mergeNotebook(Models.Notebook n) {
        if (n == null || n.id == null || n.id.isEmpty()) return;
        ContentValues v = new ContentValues();
        v.put("id", n.id);
        v.put("name", n.name == null ? "随手记" : n.name);
        v.put("created_at", n.createdAt);
        v.put("deleted", DEFAULT_NOTEBOOK.equals(n.id) ? 0 : n.deleted);
        getWritableDatabase().insertWithOnConflict(T_NB, null, v,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    // ---------- 记录 ----------

    public void insertEntry(Models.Entry e) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            d.insertWithOnConflict(T_ENTRY, null, entryValues(e),
                    SQLiteDatabase.CONFLICT_IGNORE);
            for (Models.Att a : e.atts) d.insert(T_ATT, null, attValues(e.id, a));
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    private static boolean eqStr(String a, String b) {
        String x = a == null ? "" : a;
        String y = b == null ? "" : b;
        return x.equals(y);
    }

    /** 同步接入：支持多设备多跳接力（收下变更后推进本机 rev 水位线，同时避免内容相同时乒乓循环）。 */
    public boolean mergeRemote(Models.Entry remote) {
        Models.Entry local = entry(remote.id);
        if (local != null) {
            int rRevs = remote.revisions == null ? 0 : remote.revisions.size();
            int lRevs = local.revisions == null ? 0 : local.revisions.size();
            boolean sameContent = rRevs == lRevs
                    && eqStr(remote.state, local.state)
                    && eqStr(remote.visibility, local.visibility)
                    && eqStr(remote.sharedTo, local.sharedTo)
                    && eqStr(remote.editableTo, local.editableTo)
                    && remote.editAll == local.editAll;
            if (sameContent) return false;
            if (rRevs < lRevs) return false;
            if (rRevs == lRevs && remote.lastOpAt < local.lastOpAt) return false;
        }
        remote.rev = nextRev();
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            d.delete(T_ATT, "entry_id=?", new String[]{remote.id});
            d.insertWithOnConflict(T_ENTRY, null, entryValues(remote),
                    SQLiteDatabase.CONFLICT_REPLACE);
            for (Models.Att a : remote.atts) d.insert(T_ATT, null, attValues(remote.id, a));
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
        return true;
    }

    private ContentValues entryValues(Models.Entry e) {
        ContentValues v = new ContentValues();
        v.put("id", e.id);
        v.put("notebook_id", e.notebookId);
        v.put("created_at", e.createdAt);
        v.put("tz_id", e.tzId);
        v.put("text", e.text);
        v.put("state", e.state);
        v.put("published_at", e.publishedAt);
        v.put("pending_until", e.pendingUntil);
        if (e.hasLocation()) {
            v.put("lat", e.lat);
            v.put("lon", e.lon);
        } else {
            v.putNull("lat");
            v.putNull("lon");
        }
        v.put("accuracy", e.accuracy);
        v.put("address", e.address);
        v.put("location_at", e.locationAt);
        v.put("device_id", e.deviceId);
        v.put("schema_version", e.schemaVersion);
        v.put("visibility", e.visibility == null ? Models.VIS_PRIVATE : e.visibility);
        v.put("shared_to", e.sharedTo == null ? "" : e.sharedTo);
        v.put("rev", e.rev);
        v.put("last_op_at", e.lastOpAt);
        v.put("origin", e.origin);
        v.put("editable_to", e.editableTo == null ? "" : e.editableTo);
        v.put("edit_all", e.editAll ? 1 : 0);
        v.put("edited_by", e.editedBy == null ? "" : e.editedBy);
        v.put("edited_at", e.editedAt);
        v.put("edit_log", e.editLog == null ? "[]" : e.editLog);
        v.put("revisions_json", Payload.revisionsToJsonString(e.revisions));
        return v;
    }

    private ContentValues attValues(String entryId, Models.Att a) {
        ContentValues v = new ContentValues();
        v.put("id", a.id);
        v.put("entry_id", entryId);
        v.put("kind", a.kind);
        v.put("path", a.path);
        v.put("mime", a.mime);
        v.put("sha256", a.sha256);
        v.put("pair_id", a.pairId);
        v.put("duration_ms", a.durationMs);
        v.put("size_bytes", a.sizeBytes);
        v.put("width", a.width);
        v.put("height", a.height);
        v.put("sort_order", a.sortOrder);
        return v;
    }

    public boolean hasEntry(String id) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM " + T_ENTRY + " WHERE id=? LIMIT 1", new String[]{id});
        boolean yes = c.moveToFirst();
        c.close();
        return yes;
    }

    /** 状态/可见性变更都要推进 rev，否则跨设备会被当成旧操作丢掉。 */
    public void setState(String id, String state, long publishedAt) {
        ContentValues v = new ContentValues();
        v.put("state", state);
        if (publishedAt > 0) v.put("published_at", publishedAt);
        v.put("rev", nextRev());
        v.put("last_op_at", System.currentTimeMillis());
        getWritableDatabase().update(T_ENTRY, v, "id=?", new String[]{id});
    }

    public void setVisibility(String id, String visibility, String sharedTo) {
        ContentValues v = new ContentValues();
        v.put("visibility", visibility);
        v.put("shared_to", sharedTo == null ? "" : sharedTo);
        v.put("rev", nextRev());
        v.put("last_op_at", System.currentTimeMillis());
        getWritableDatabase().update(T_ENTRY, v, "id=?", new String[]{id});
    }

    /** 作者改「谁可以修改」：权限跟可见性一样推进 rev，对方下一轮同步就拿到。 */
    public void setEditPermission(String id, String editableTo, boolean editAll) {
        ContentValues v = new ContentValues();
        v.put("editable_to", editableTo == null ? "" : editableTo);
        v.put("edit_all", editAll ? 1 : 0);
        v.put("rev", nextRev());
        v.put("last_op_at", System.currentTimeMillis());
        getWritableDatabase().update(T_ENTRY, v, "id=?", new String[]{id});
    }

    /**
     * 保存一次修改：整条覆盖，但 created_at / published_at / device_id / origin /
     * visibility / shared_to / editable_to / edit_all 由调用方从原记录原样带回，
     * 这里一个都不动 —— 首次发布时间因此永远保持。
     */
    public void saveEdit(Models.Entry e) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            d.delete(T_ATT, "entry_id=?", new String[]{e.id});
            d.insertWithOnConflict(T_ENTRY, null, entryValues(e),
                    SQLiteDatabase.CONFLICT_REPLACE);
            for (Models.Att a : e.atts) d.insert(T_ATT, null, attValues(e.id, a));
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    /** 修改留痕追加一条；数组整体跟着记录同步，别的设备也能看到完整修改历史。 */
    public static String appendEditLog(String old, String who, long at) {
        org.json.JSONArray a;
        try { a = new org.json.JSONArray(old == null ? "[]" : old); }
        catch (Exception ex) { a = new org.json.JSONArray(); }
        try {
            a.put(new org.json.JSONObject().put("who", who == null ? "" : who).put("at", at));
        } catch (Exception ignored) {}
        if (a.length() > 100) {
            org.json.JSONArray b = new org.json.JSONArray();
            for (int i = a.length() - 100; i < a.length(); i++) {
                try { b.put(a.get(i)); } catch (Exception ignored) {}
            }
            a = b;
        }
        return a.toString();
    }

    // ---------- 已送达（只记作者本机） ----------

    public void markDelivered(String entryId, String deviceId, long at) {
        ContentValues v = new ContentValues();
        v.put("entry_id", entryId);
        v.put("device_id", deviceId);
        v.put("at", at);
        getWritableDatabase().insertWithOnConflict(T_DELIVERY, null, v,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public List<Models.Delivery> deliveries(String entryId) {
        ArrayList<Models.Delivery> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_DELIVERY, null, "entry_id=?",
                new String[]{entryId}, null, null, "at DESC");
        while (c.moveToNext()) {
            Models.Delivery d = new Models.Delivery();
            d.entryId = c.getString(c.getColumnIndexOrThrow("entry_id"));
            d.deviceId = c.getString(c.getColumnIndexOrThrow("device_id"));
            d.at = c.getLong(c.getColumnIndexOrThrow("at"));
            out.add(d);
        }
        c.close();
        return out;
    }

    public void clearDelivered(String entryId, String deviceId) {
        getWritableDatabase().delete(T_DELIVERY, "entry_id=? AND device_id=?",
                new String[]{entryId, deviceId});
    }

    public void clearDeliveredEntry(String entryId) {
        getWritableDatabase().delete(T_DELIVERY, "entry_id=?", new String[]{entryId});
    }

    // ---------- 本机编辑过的别人记录：等作者来拉时回传一次 ----------

    public void markPendingEdit(String id) {
        org.json.JSONArray a = pendingEdits();
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optString(i, ""))) return;
        a.put(id);
        setCfg("pending_edits", a.toString());
    }

    public void clearPendingEdit(String id) {
        org.json.JSONArray a = pendingEdits();
        org.json.JSONArray b = new org.json.JSONArray();
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "");
            if (!s.isEmpty() && !s.equals(id)) b.put(s);
        }
        setCfg("pending_edits", b.toString());
    }

    private org.json.JSONArray pendingEdits() {
        try { return new org.json.JSONArray(cfg("pending_edits", "[]")); }
        catch (Exception e) { return new org.json.JSONArray(); }
    }

    /** 高德地名回填：只补 address，不动正文、不动时间戳，也不推 rev（纯本机展示增强）。 */
    public void setAddress(String id, String address) {
        ContentValues v = new ContentValues();
        v.put("address", address);
        getWritableDatabase().update(T_ENTRY, v, "id=?", new String[]{id});
    }

    /** 有坐标、没地名的记录：拿到 Key 或连上网后自动补。 */
    public List<Models.Entry> needGeocode() {
        ArrayList<Models.Entry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_ENTRY, null,
                "lat IS NOT NULL AND (address IS NULL OR address='')",
                null, null, null, "created_at DESC", "100");
        while (c.moveToNext()) out.add(fill(c));
        c.close();
        return out;
    }

    /** 旧备份里的「待定稿」一次性归一成已定稿：v2.1 不再有待定稿状态。 */
    public int finalizeExpired(long now) {
        ContentValues v = new ContentValues();
        v.put("state", Models.FINAL);
        return getWritableDatabase().update(T_ENTRY, v,
                "state=?", new String[]{Models.PENDING});
    }

    /** 本人所有设备都可在暂弃箱看到和恢复已删记录。 */
    public List<Models.Entry> deletedOwnEntries() {
        ArrayList<Models.Entry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_ENTRY, null, "state=?",
                new String[]{Models.DELETED}, null, null,
                "published_at DESC, created_at DESC", "200");
        while (c.moveToNext()) out.add(fill(c));
        c.close();
        for (Models.Entry e : out) loadAtts(e);
        return out;
    }

    public Models.Entry latestPending() {
        Cursor c = getReadableDatabase().query(T_ENTRY, null, "state=?",
                new String[]{Models.PENDING}, null, null, "created_at DESC", "1");
        Models.Entry e = null;
        if (c.moveToFirst()) {
            e = fill(c);
            loadAtts(e);
        }
        c.close();
        return e;
    }

    public List<Models.Entry> deletedEntries() {
        ArrayList<Models.Entry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_ENTRY, null, "state=?",
                new String[]{Models.DELETED}, null, null,
                "published_at DESC, created_at DESC", "200");
        while (c.moveToNext()) out.add(fill(c));
        c.close();
        for (Models.Entry e : out) loadAtts(e);
        return out;
    }

    public int trashCount() {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM " + T_ENTRY + " WHERE state=? AND origin=0",
                new String[]{Models.DELETED});
        int n = 0;
        if (c.moveToFirst()) n = c.getInt(0);
        c.close();
        return n;
    }

    public void hardDelete(String id) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            d.delete(T_ATT, "entry_id=?", new String[]{id});
            d.delete(T_ENTRY, "id=?", new String[]{id});
            d.delete(T_FLAG, "entry_id=?", new String[]{id});
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    /** 媒体文件是否还被别的记录或历史修改版本引用；共享附件可能同名，删记录时不能误删。 */
    public boolean mediaUsed(String path) {
        if (path == null || path.isEmpty()) return false;
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM " + T_ATT + " WHERE path=? LIMIT 1", new String[]{path});
        boolean yes = c.moveToFirst();
        c.close();
        if (yes) return true;
        Cursor c2 = getReadableDatabase().rawQuery(
                "SELECT 1 FROM " + T_ENTRY + " WHERE revisions_json LIKE ? LIMIT 1",
                new String[]{"%\"" + path + "\"%"});
        boolean yes2 = c2.moveToFirst();
        c2.close();
        return yes2;
    }

    /** 按用户定稿口径：设备被移除后，已有记录一律完整保留，绝不随移除清除。 */
    public int purgeSharedNotOwn(String myDeviceId) {
        return 0;
    }

    public Models.Entry entry(String id) {
        Cursor c = getReadableDatabase().query(T_ENTRY, null, "id=?",
                new String[]{id}, null, null, null);
        Models.Entry e = null;
        if (c.moveToFirst()) {
            e = fill(c);
            loadAtts(e);
        }
        c.close();
        return e;
    }

    /** 时间轴：置顶的排最前（按置顶先后），其余仍按发布时间倒序。置顶只影响本机视图。 */
    public List<Models.Entry> entries(String notebookId, int limit) {
        ArrayList<Models.Entry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT e.* FROM " + T_ENTRY + " e LEFT JOIN " + T_FLAG
                        + " f ON f.entry_id=e.id"
                        + " WHERE e.notebook_id=? AND e.state<>?"
                        + " ORDER BY CASE WHEN f.pinned_at>0 THEN 0 ELSE 1 END ASC,"
                        + " f.pinned_at ASC, e.created_at DESC LIMIT " + limit,
                new String[]{notebookId, Models.DELETED});
        while (c.moveToNext()) out.add(fill(c));
        c.close();
        for (Models.Entry e : out) loadAtts(e);
        return out;
    }

    // ---------- 置顶：本机视图属性，不进同步载荷，只进备份包 ----------

    public boolean isPinned(String id) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT pinned_at FROM " + T_FLAG + " WHERE entry_id=? AND pinned_at>0",
                new String[]{id});
        boolean yes = c.moveToFirst();
        c.close();
        return yes;
    }

    public java.util.Map<String, Long> pinnedMap() {
        java.util.HashMap<String, Long> m = new java.util.HashMap<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT entry_id,pinned_at FROM " + T_FLAG + " WHERE pinned_at>0", null);
        while (c.moveToNext()) m.put(c.getString(0), c.getLong(1));
        c.close();
        return m;
    }

    public void setPinned(String id, boolean on) {
        if (on) {
            ContentValues v = new ContentValues();
            v.put("entry_id", id);
            v.put("pinned_at", System.currentTimeMillis());
            getWritableDatabase().insertWithOnConflict(T_FLAG, null, v,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } else {
            getWritableDatabase().delete(T_FLAG, "entry_id=?", new String[]{id});
        }
    }

    public void clearAllPins() {
        getWritableDatabase().delete(T_FLAG, null, null);
    }

    /** 备份还原：保留原来的置顶先后。 */
    public void setPinnedAt(String id, long at) {
        if (at <= 0 || !hasEntry(id)) return;
        ContentValues v = new ContentValues();
        v.put("entry_id", id);
        v.put("pinned_at", at);
        getWritableDatabase().insertWithOnConflict(T_FLAG, null, v,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public java.util.List<String> pinnedForBackup() {
        ArrayList<String> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT entry_id,pinned_at FROM " + T_FLAG + " WHERE pinned_at>0", null);
        while (c.moveToNext()) {
            try {
                out.add(new org.json.JSONObject().put("id", c.getString(0))
                        .put("at", c.getLong(1)).toString());
            } catch (Exception ignored) {}
        }
        c.close();
        return out;
    }

    /**
     * v7 全量接力与外人分级同步：
     * - 目标为「本人设备（role=self）」：推送本机持有的全部记录（含从第 3、4 台设备收来的记录），实现多设备无缝接力；
     * - 目标为「外人设备（role=guest）」：按外人权限（全部可看 / 选择内容可看）严格过滤。
     */
    public List<Models.Entry> shareableFor(String targetDeviceId, long sinceRev, int limit) {
        ArrayList<Models.Entry> out = new ArrayList<>();
        Models.Device target = device(targetDeviceId);
        boolean targetIsOwner = (target == null || target.isOwnerDevice());

        Cursor c = getReadableDatabase().query(T_ENTRY, null,
                "state<>? AND rev>?",
                new String[]{Models.PENDING, String.valueOf(sinceRev)},
                null, null, "rev ASC", String.valueOf(limit));
        java.util.HashSet<String> included = new java.util.HashSet<>();
        while (c.moveToNext()) {
            Models.Entry e = fill(c);
            if (targetIsOwner) {
                out.add(e);
                included.add(e.id);
            } else if (!Models.DELETED.equals(e.state) && e.visibleToDevice(target, targetDeviceId)) {
                out.add(e);
                included.add(e.id);
            }
        }
        c.close();

        org.json.JSONArray pending = pendingEdits();
        for (int i = 0; i < pending.length(); i++) {
            String id = pending.optString(i, "");
            if (id.isEmpty() || included.contains(id)) continue;
            Models.Entry e = entry(id);
            if (e != null && Models.FINAL.equals(e.state)
                    && (targetIsOwner || targetDeviceId.equals(e.deviceId))) {
                e.atts.clear();
                out.add(e);
                included.add(id);
            }
        }
        for (Models.Entry e : out) loadAtts(e);
        return out;
    }

    /**
     * 权限兜底：仅针对外人设备返回它无权继续持有的记录 ID；
     * 本人设备拥有全部查看权，删除走 state=DELETED 同步进暂弃箱，不硬删。
     */
    public List<String> purgeIdsFor(String targetDeviceId, long sinceRev, int limit) {
        ArrayList<String> out = new ArrayList<>();
        Models.Device target = device(targetDeviceId);
        if (target == null || target.isOwnerDevice()) return out;

        Cursor c = getReadableDatabase().query(T_ENTRY, null,
                "rev>?", new String[]{String.valueOf(sinceRev)},
                null, null, "rev ASC", String.valueOf(limit));
        while (c.moveToNext()) {
            Models.Entry e = fill(c);
            if (!e.visibleToDevice(target, targetDeviceId) || Models.DELETED.equals(e.state)
                    || Models.PENDING.equals(e.state)) out.add(e.id);
        }
        c.close();
        return out;
    }

    public List<Models.Entry> allForBackup() {
        ArrayList<Models.Entry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_ENTRY, null, null, null,
                null, null, "created_at ASC");
        while (c.moveToNext()) out.add(fill(c));
        c.close();
        for (Models.Entry e : out) loadAtts(e);
        return out;
    }

    public long lastPublishedAt(String notebookId) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT MAX(created_at) FROM " + T_ENTRY
                        + " WHERE notebook_id=? AND state<>?",
                new String[]{notebookId, Models.DELETED});
        long t = 0;
        if (c.moveToFirst()) t = c.getLong(0);
        c.close();
        return t;
    }

    public int entryCount() {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM " + T_ENTRY + " WHERE state<>?",
                new String[]{Models.DELETED});
        int n = 0;
        if (c.moveToFirst()) n = c.getInt(0);
        c.close();
        return n;
    }

    private Models.Entry fill(Cursor c) {
        Models.Entry e = new Models.Entry();
        e.id = c.getString(c.getColumnIndexOrThrow("id"));
        e.notebookId = c.getString(c.getColumnIndexOrThrow("notebook_id"));
        e.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        e.tzId = c.getString(c.getColumnIndexOrThrow("tz_id"));
        e.text = c.getString(c.getColumnIndexOrThrow("text"));
        e.state = c.getString(c.getColumnIndexOrThrow("state"));
        e.publishedAt = c.getLong(c.getColumnIndexOrThrow("published_at"));
        e.pendingUntil = c.getLong(c.getColumnIndexOrThrow("pending_until"));
        int latIdx = c.getColumnIndexOrThrow("lat");
        if (!c.isNull(latIdx)) {
            e.lat = c.getDouble(latIdx);
            e.lon = c.getDouble(c.getColumnIndexOrThrow("lon"));
        }
        e.accuracy = c.getFloat(c.getColumnIndexOrThrow("accuracy"));
        e.address = c.getString(c.getColumnIndexOrThrow("address"));
        e.locationAt = c.getLong(c.getColumnIndexOrThrow("location_at"));
        e.deviceId = c.getString(c.getColumnIndexOrThrow("device_id"));
        e.schemaVersion = c.getInt(c.getColumnIndexOrThrow("schema_version"));
        e.visibility = c.getString(c.getColumnIndex("visibility"));
        if (e.visibility == null || e.visibility.isEmpty()) e.visibility = Models.VIS_PRIVATE;
        e.sharedTo = c.getString(c.getColumnIndex("shared_to"));
        if (e.sharedTo == null) e.sharedTo = "";
        e.rev = c.getLong(c.getColumnIndex("rev"));
        e.lastOpAt = c.getLong(c.getColumnIndex("last_op_at"));
        e.origin = c.getInt(c.getColumnIndex("origin"));
        int et = c.getColumnIndex("editable_to");
        if (et >= 0) e.editableTo = c.getString(et) == null ? "" : c.getString(et);
        int ea = c.getColumnIndex("edit_all");
        if (ea >= 0) e.editAll = c.getInt(ea) != 0;
        int eb = c.getColumnIndex("edited_by");
        if (eb >= 0) e.editedBy = c.getString(eb) == null ? "" : c.getString(eb);
        int eat = c.getColumnIndex("edited_at");
        if (eat >= 0) e.editedAt = c.getLong(eat);
        int el = c.getColumnIndex("edit_log");
        if (el >= 0) e.editLog = c.getString(el) == null ? "[]" : c.getString(el);
        int rj = c.getColumnIndex("revisions_json");
        if (rj >= 0) {
            String rs = c.getString(rj);
            Payload.parseRevisionsString(e.revisions, rs, e.id);
        }
        return e;
    }

    private void loadAtts(Models.Entry e) {
        Cursor c = getReadableDatabase().query(T_ATT, null, "entry_id=?",
                new String[]{e.id}, null, null, "sort_order ASC, rowid ASC");
        while (c.moveToNext()) {
            Models.Att a = new Models.Att();
            a.id = c.getString(c.getColumnIndexOrThrow("id"));
            a.entryId = e.id;
            a.kind = c.getString(c.getColumnIndexOrThrow("kind"));
            a.path = c.getString(c.getColumnIndexOrThrow("path"));
            a.mime = c.getString(c.getColumnIndexOrThrow("mime"));
            a.sha256 = c.getString(c.getColumnIndexOrThrow("sha256"));
            a.pairId = c.getString(c.getColumnIndexOrThrow("pair_id"));
            a.durationMs = c.getLong(c.getColumnIndexOrThrow("duration_ms"));
            a.sizeBytes = c.getLong(c.getColumnIndexOrThrow("size_bytes"));
            a.width = c.getInt(c.getColumnIndexOrThrow("width"));
            a.height = c.getInt(c.getColumnIndexOrThrow("height"));
            a.sortOrder = c.getInt(c.getColumnIndexOrThrow("sort_order"));
            e.atts.add(a);
        }
        c.close();
    }

    // ---------- 设备名册 ----------

    public List<Models.Device> devices(boolean activeOnly) {
        ArrayList<Models.Device> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_DEV, null,
                activeOnly ? "status=?" : null,
                activeOnly ? new String[]{Models.DEV_ACTIVE} : null,
                null, null, "joined_at ASC");
        while (c.moveToNext()) out.add(fillDevice(c));
        c.close();
        return out;
    }

    public Models.Device device(String id) {
        Cursor c = getReadableDatabase().query(T_DEV, null, "id=?",
                new String[]{id}, null, null, null);
        Models.Device d = null;
        if (c.moveToFirst()) d = fillDevice(c);
        c.close();
        return d;
    }

    private Models.Device fillDevice(Cursor c) {
        Models.Device d = new Models.Device();
        d.id = c.getString(c.getColumnIndexOrThrow("id"));
        d.name = c.getString(c.getColumnIndexOrThrow("name"));
        d.model = c.getString(c.getColumnIndexOrThrow("model"));
        d.pubKey = c.getString(c.getColumnIndexOrThrow("pub_key"));
        d.fingerprint = c.getString(c.getColumnIndexOrThrow("fingerprint"));
        d.status = c.getString(c.getColumnIndexOrThrow("status"));
        d.joinedAt = c.getLong(c.getColumnIndexOrThrow("joined_at"));
        d.lastSeen = c.getLong(c.getColumnIndexOrThrow("last_seen"));
        d.isAdmin = c.getInt(c.getColumnIndexOrThrow("is_admin"));
        int av = c.getColumnIndex("avatar");
        if (av >= 0) d.avatar = c.getString(av) == null ? "" : c.getString(av);
        int pr = c.getColumnIndex("profile_rev");
        if (pr >= 0) d.profileRev = c.getLong(pr);
        int rl = c.getColumnIndex("role");
        if (rl >= 0 && c.getString(rl) != null && !c.getString(rl).isEmpty())
            d.role = c.getString(rl);
        int gp = c.getColumnIndex("guest_perm");
        if (gp >= 0 && c.getString(gp) != null && !c.getString(gp).isEmpty())
            d.guestPerm = c.getString(gp);
        return d;
    }

    public void putDevice(Models.Device d) {
        ContentValues v = new ContentValues();
        v.put("id", d.id);
        v.put("name", d.name);
        v.put("model", d.model);
        v.put("pub_key", d.pubKey);
        v.put("fingerprint", d.fingerprint);
        v.put("status", d.status);
        v.put("joined_at", d.joinedAt);
        v.put("last_seen", d.lastSeen);
        v.put("is_admin", d.isAdmin);
        v.put("avatar", d.avatar == null ? "" : d.avatar);
        v.put("profile_rev", d.profileRev);
        v.put("role", d.role == null || d.role.isEmpty() ? Models.ROLE_SELF : d.role);
        v.put("guest_perm", d.guestPerm == null || d.guestPerm.isEmpty() ? Models.GUEST_SELECTED : d.guestPerm);
        getWritableDatabase().insertWithOnConflict(T_DEV, null, v,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void touchDevice(String id, long at) {
        ContentValues v = new ContentValues();
        v.put("last_seen", at);
        getWritableDatabase().update(T_DEV, v, "id=?", new String[]{id});
    }

    public void removeDevice(String id) {
        ContentValues v = new ContentValues();
        v.put("status", Models.DEV_REMOVED);
        getWritableDatabase().update(T_DEV, v, "id=?", new String[]{id});
    }

    public boolean isAdmin(String id) {
        Models.Device d = device(id);
        return d != null && d.status.equals(Models.DEV_ACTIVE) && d.isAdmin == 1;
    }

    public int activeDeviceCount() {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM " + T_DEV + " WHERE status=?",
                new String[]{Models.DEV_ACTIVE});
        int n = 0;
        if (c.moveToFirst()) n = c.getInt(0);
        c.close();
        return n;
    }

    // ---------- 同步事件 ----------

    public void addEvent(Models.SyncEvent e) {
        ContentValues v = new ContentValues();
        v.put("id", e.id);
        v.put("kind", e.kind);
        v.put("target", e.target);
        v.put("payload_json", e.payloadJson);
        v.put("created_at", e.createdAt);
        v.put("rev", e.rev);
        v.put("delivered", e.delivered);
        getWritableDatabase().insertWithOnConflict(T_EVENT, null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    public List<Models.SyncEvent> eventsSince(long sinceRev, int limit) {
        ArrayList<Models.SyncEvent> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_EVENT, null, "rev>?",
                new String[]{String.valueOf(sinceRev)}, null, null,
                "rev ASC", String.valueOf(limit));
        while (c.moveToNext()) {
            Models.SyncEvent e = new Models.SyncEvent();
            e.id = c.getString(c.getColumnIndexOrThrow("id"));
            e.kind = c.getString(c.getColumnIndexOrThrow("kind"));
            e.target = c.getString(c.getColumnIndexOrThrow("target"));
            e.payloadJson = c.getString(c.getColumnIndexOrThrow("payload_json"));
            e.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
            e.rev = c.getLong(c.getColumnIndexOrThrow("rev"));
            out.add(e);
        }
        c.close();
        return out;
    }

    // ---------- 离线加密信封（暂存转发，中转方只有密文） ----------

    public void putEnvelope(Models.Envelope e) {
        ContentValues v = new ContentValues();
        v.put("id", e.id);
        v.put("to_device", e.toDevice);
        v.put("from_device", e.fromDevice);
        v.put("kind", e.kind);
        v.put("cipher", e.cipher);
        v.put("created_at", e.createdAt);
        getWritableDatabase().insertWithOnConflict(T_ENV, null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    public boolean hasEnvelope(String id) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM " + T_ENV + " WHERE id=? LIMIT 1", new String[]{id});
        boolean yes = c.moveToFirst();
        c.close();
        return yes;
    }

    public List<Models.Envelope> envelopesFor(String deviceId, int limit) {
        ArrayList<Models.Envelope> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query(T_ENV, null, "to_device=?",
                new String[]{deviceId}, null, null, "created_at ASC", String.valueOf(limit));
        while (c.moveToNext()) {
            Models.Envelope e = new Models.Envelope();
            e.id = c.getString(c.getColumnIndexOrThrow("id"));
            e.toDevice = c.getString(c.getColumnIndexOrThrow("to_device"));
            e.fromDevice = c.getString(c.getColumnIndexOrThrow("from_device"));
            e.kind = c.getString(c.getColumnIndexOrThrow("kind"));
            e.cipher = c.getString(c.getColumnIndexOrThrow("cipher"));
            e.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
            out.add(e);
        }
        c.close();
        return out;
    }

    public void dropEnvelopes(List<String> ids) {
        SQLiteDatabase d = getWritableDatabase();
        for (String id : ids) d.delete(T_ENV, "id=?", new String[]{id});
    }
}
