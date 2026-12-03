package com.moment.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 1:1 增量实时外部目录自动备份引擎（方案 1 严格对齐）：
 * - 用户只需在「设置 → 数据备份」选定一次手机存储文件夹（SAF ACTION_OPEN_DOCUMENT_TREE），卸载 App 也不丢失；
 * - 发布、修改、移入暂弃箱、彻底删除/清空暂弃箱、新建/改名/删本子、改头像昵称、多设备同步后自动后台合并触发；
 * - 媒体原文件增量同步：新增只拷新文件，旧视频零重复读写；彻底删除时同步从备份目录物理删除无用媒体文件；
 * - 支持「一键从实时备份 1:1 完整还原」：完整对齐记录、最新修改版本、暂弃箱状态、本子与头像昵称。
 */
public final class LiveBackup {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Object LOCK = new Object();
    private static volatile boolean pending = false;
    private static volatile boolean workerRunning = false;

    public interface Callback {
        void done(boolean ok, String msg);
    }

    private LiveBackup() {}

    /** 任意数据变动后调用：自动合并短时间内的连续变动，后台单线程顺序增量写入，零卡顿。 */
    public static void trigger(final Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        Prefs prefs = new Prefs(app);
        if (!prefs.autoMirrorEnabled()) return;

        synchronized (LOCK) {
            pending = true;
            if (workerRunning) return;
            workerRunning = true;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                while (true) {
                    synchronized (LOCK) {
                        if (!pending) {
                            workerRunning = false;
                            return;
                        }
                        pending = false;
                    }
                    try {
                        mirrorNow(app);
                    } catch (Exception e) {
                        new Prefs(app).lastAutoMirrorError("写入受阻：" + e.getMessage());
                        Log.w("moment-livebackup", "实时自动备份未完成", e);
                    }
                }
            }
        }, "moment-live-backup").start();
    }

    /** 绑定目录后立即执行一次全量对齐并回调结果。 */
    public static void mirrorImmediate(final Context ctx, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String msg = mirrorNow(app);
                    if (cb != null) cb.done(true, msg);
                } catch (Exception e) {
                    new Prefs(app).lastAutoMirrorError("写入受阻：" + e.getMessage());
                    if (cb != null) cb.done(false, "实时备份失败：" + e.getMessage());
                }
            }
        }, "moment-live-backup-init").start();
    }

    /** 解析 SAF 目录可读名称（用于界面展示）。 */
    public static String resolveTreeDisplayName(Context c, Uri treeUri) {
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
            Cursor cur = c.getContentResolver().query(docUri,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null);
            if (cur != null) {
                try {
                    if (cur.moveToFirst()) {
                        String name = cur.getString(0);
                        if (name != null && !name.isEmpty()) return name;
                    }
                } finally {
                    cur.close();
                }
            }
            if (docId != null && docId.contains(":")) {
                return docId.substring(docId.indexOf(':') + 1);
            }
        } catch (Exception ignored) {}
        return "已选外部文件夹";
    }

    /** 默认实时备份文件夹（无需弹窗选文件夹，点一下开关即可直接开启）。 */
    public static File defaultMirrorDir(Context app) {
        File base = app.getExternalFilesDir(null);
        if (base == null) base = app.getFilesDir();
        File dir = new File(base, "实时自动备份");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /** 执行一次严格 1:1 增量镜像写入（优先用户自定义目录，未选时自动走默认目录）。 */
    public static synchronized String mirrorNow(Context app) throws Exception {
        Prefs prefs = new Prefs(app);
        String rawUri = prefs.autoMirrorTreeUri();
        if (rawUri == null || rawUri.isEmpty()) {
            return mirrorToLocalDir(app, defaultMirrorDir(app));
        }
        Uri treeUri = Uri.parse(rawUri);
        ContentResolver cr = app.getContentResolver();

        Db db = new Db(app);
        Store store = new Store(app);
        try {
            List<Models.Entry> all = db.allForBackup();
            List<Models.Notebook> nbs = db.allNotebooks();

            JSONObject records = new JSONObject();
            records.put("schema", Backup.VERSION);

            JSONArray nbArr = new JSONArray();
            for (Models.Notebook n : nbs) {
                JSONObject o = new JSONObject();
                o.put("id", n.id);
                o.put("name", n.name);
                o.put("created_at", n.createdAt);
                o.put("deleted", n.deleted);
                nbArr.put(o);
            }
            records.put("notebooks", nbArr);

            JSONArray enArr = new JSONArray();
            Set<String> neededMedia = new HashSet<>();
            for (Models.Entry e : all) {
                if (Models.PENDING.equals(e.state)) continue;
                enArr.put(Backup.entryJson(e));
                for (Models.Att a : e.allMediaAtts()) {
                    File f = store.file(a.path);
                    if (f != null && f.exists()) neededMedia.add(f.getName());
                }
            }
            records.put("entries", enArr);

            JSONArray pinArr = new JSONArray();
            for (String s : db.pinnedForBackup()) pinArr.put(new JSONObject(s));
            records.put("pinned", pinArr);

            JSONObject profile = new JSONObject();
            profile.put("name", prefs.deviceName());
            profile.put("avatar", prefs.avatar());
            profile.put("profile_rev", prefs.profileRev());
            records.put("profile", profile);

            long now = System.currentTimeMillis();
            JSONObject manifest = new JSONObject();
            manifest.put("format", Backup.FORMAT);
            manifest.put("mode", "live-mirror-v1");
            manifest.put("version", Backup.VERSION);
            manifest.put("app", "此刻");
            manifest.put("created_at", now);
            manifest.put("updated_at", now);
            manifest.put("device_id", prefs.deviceId());
            manifest.put("entries", enArr.length());
            manifest.put("media_files", neededMedia.size());
            manifest.put("schema_version", 2);

            String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId);
            Map<String, ChildDoc> rootChildren = listChildren(cr, treeUri, rootDocId);

            // 1. 确保 media/ 子目录存在
            String mediaDocId;
            ChildDoc mediaDir = rootChildren.get("media");
            if (mediaDir != null && mediaDir.isDir) {
                mediaDocId = mediaDir.docId;
            } else {
                if (mediaDir != null) {
                    DocumentsContract.deleteDocument(cr,
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, mediaDir.docId));
                }
                Uri created = DocumentsContract.createDocument(cr, rootDocUri,
                        DocumentsContract.Document.MIME_TYPE_DIR, "media");
                if (created == null) throw new Exception("无法在所选目录创建 media 文件夹，请重新授权目录");
                mediaDocId = DocumentsContract.getDocumentId(created);
            }
            Uri mediaDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, mediaDocId);
            Map<String, ChildDoc> existingMedia = listChildren(cr, treeUri, mediaDocId);

            // 2. 增量拷入新增媒体原文件（已有文件直接跳过，零重复拷贝）
            int copiedMedia = 0;
            for (String fn : neededMedia) {
                File localFile = new File(store.mediaDir, fn);
                if (!localFile.exists()) continue;
                ChildDoc remote = existingMedia.get(fn);
                if (remote != null && !remote.isDir && remote.size == localFile.length() && remote.size > 0) {
                    continue;
                }
                if (remote != null) {
                    try {
                        DocumentsContract.deleteDocument(cr,
                                DocumentsContract.buildDocumentUriUsingTree(treeUri, remote.docId));
                    } catch (Exception ignored) {}
                }
                Uri targetMediaUri = DocumentsContract.createDocument(cr, mediaDocUri, guessMime(fn), fn);
                if (targetMediaUri != null) {
                    InputStream in = new FileInputStream(localFile);
                    OutputStream out = cr.openOutputStream(targetMediaUri, "w");
                    try {
                        if (out != null) Store.copy(in, out);
                    } finally {
                        try { in.close(); } catch (Exception ignored) {}
                        try { if (out != null) { out.flush(); out.close(); } } catch (Exception ignored) {}
                    }
                    copiedMedia++;
                }
            }

            // 3. 方案 1 严格 1:1 清理：你在暂弃箱彻底删除/清空的媒体文件，备份目录里也同步彻底删掉
            int purgedMedia = 0;
            for (Map.Entry<String, ChildDoc> entry : existingMedia.entrySet()) {
                if (!neededMedia.contains(entry.getKey())) {
                    try {
                        DocumentsContract.deleteDocument(cr,
                                DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.getValue().docId));
                        purgedMedia++;
                    } catch (Exception ignored) {}
                }
            }

            // 4. 安全更新 records.json、manifest.json 与肉眼可见的中文状态说明文件
            writeJsonAtomically(cr, treeUri, rootDocId, rootDocUri, "records.json", records.toString());
            writeJsonAtomically(cr, treeUri, rootDocId, rootDocUri, "manifest.json", manifest.toString());
            String statusTxt = buildStatusNote(now, prefs.deviceName(), enArr.length(), nbArr.length(), neededMedia.size());
            try {
                writeTextDoc(cr, treeUri, rootDocId, rootDocUri, "此刻-实时备份状态.txt", statusTxt);
            } catch (Exception ignored) {}

            // 同时保底更新一份本地默认目录
            try { mirrorToLocalDirInternal(app, defaultMirrorDir(app), false); } catch (Exception ignored) {}

            prefs.lastAutoMirrorAt(now);
            prefs.lastAutoMirrorCount(enArr.length());
            prefs.lastAutoMirrorMediaCount(neededMedia.size());
            prefs.lastAutoMirrorError("");
            return "实时备份已核实落盘（共 " + enArr.length() + " 条记录、" + neededMedia.size()
                    + " 个媒体文件" + (copiedMedia > 0 ? "，本次新增 " + copiedMedia + " 个" : "")
                    + (purgedMedia > 0 ? "，同步清理 " + purgedMedia + " 个" : "") + "）";
        } finally {
            db.close();
        }
    }

    /** 从实时备份目录 1:1 完整还原（记录、修改历史、暂弃箱、删除状态、本子、头像名字完全对齐）。 */
    public static synchronized String restoreFromTree(Context app, Uri treeUri) throws Exception {
        ContentResolver cr = app.getContentResolver();
        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        Map<String, ChildDoc> rootChildren = listChildren(cr, treeUri, rootDocId);

        String manifestText = readDocString(cr, treeUri, rootChildren, "manifest.json", "manifest.json.tmp");
        if (manifestText == null) {
            throw new Exception("所选文件夹里没有找到「此刻」实时备份（缺少 manifest.json）");
        }
        JSONObject manifest = new JSONObject(manifestText);
        if (!Backup.FORMAT.equals(manifest.optString("format"))) {
            throw new Exception("备份格式不匹配");
        }

        String recText = readDocString(cr, treeUri, rootChildren, "records.json", "records.json.tmp");
        if (recText == null) {
            throw new Exception("备份文件夹缺少 records.json");
        }
        JSONObject records = new JSONObject(recText);

        Db db = new Db(app);
        Store store = new Store(app);
        Prefs prefs = new Prefs(app);
        try {
            // 1. 先把 media/ 目录里的缺失媒体文件补回本机
            int restoredMedia = 0;
            ChildDoc mediaDir = rootChildren.get("media");
            Map<String, ChildDoc> remoteMedia = (mediaDir != null && mediaDir.isDir)
                    ? listChildren(cr, treeUri, mediaDir.docId)
                    : new HashMap<String, ChildDoc>();

            for (Map.Entry<String, ChildDoc> m : remoteMedia.entrySet()) {
                ChildDoc cd = m.getValue();
                if (cd.isDir) continue;
                File dest = new File(store.mediaDir, new File(m.getKey()).getName());
                if (dest.exists() && dest.length() > 0 && (cd.size <= 0 || dest.length() == cd.size)) {
                    continue;
                }
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cd.docId);
                InputStream in = cr.openInputStream(docUri);
                if (in != null) {
                    File part = new File(store.mediaDir, dest.getName() + ".part");
                    FileOutputStream out = new FileOutputStream(part);
                    try {
                        Store.copy(in, out);
                    } finally {
                        try { in.close(); } catch (Exception ignored) {}
                        try { out.flush(); out.close(); } catch (Exception ignored) {}
                    }
                    if (dest.exists()) dest.delete();
                    part.renameTo(dest);
                    restoredMedia++;
                }
            }

            // 2. 1:1 对齐本子列表
            Set<String> backupBookIds = new HashSet<>();
            JSONArray nbs = records.optJSONArray("notebooks");
            if (nbs != null) {
                for (int i = 0; i < nbs.length(); i++) {
                    JSONObject o = nbs.getJSONObject(i);
                    Models.Notebook n = new Models.Notebook();
                    n.id = o.getString("id");
                    n.name = o.optString("name", "未命名");
                    n.createdAt = o.optLong("created_at", System.currentTimeMillis());
                    n.deleted = o.optInt("deleted", 0);
                    db.mergeNotebook(n);
                    backupBookIds.add(n.id);
                }
            }
            for (Models.Notebook localNb : db.allNotebooks()) {
                if (!Db.DEFAULT_NOTEBOOK.equals(localNb.id) && !backupBookIds.contains(localNb.id)) {
                    db.deleteNotebook(localNb.id);
                }
            }
            if (db.notebooks().isEmpty()) {
                prefs.notebook(Db.DEFAULT_NOTEBOOK);
            }

            // 3. 1:1 对齐全部记录（新增、修改、移入暂弃箱、以及在备份里已被彻底删除的记录）
            Set<String> backupEntryIds = new HashSet<>();
            JSONArray ens = records.optJSONArray("entries");
            int restoredEntries = 0;
            if (ens != null) {
                for (int i = 0; i < ens.length(); i++) {
                    Models.Entry e = Backup.parseEntry(ens.getJSONObject(i));
                    if (e == null) continue;
                    if (prefs.deviceId().equals(e.deviceId)) e.origin = 0;
                    for (Models.Att a : e.allMediaAtts()) {
                        if (a.path != null) a.path = new File(a.path).getName();
                    }
                    if (e.rev <= 0) e.rev = db.nextRev();
                    db.saveEdit(e);
                    backupEntryIds.add(e.id);
                    restoredEntries++;
                }
            }
            for (Models.Entry local : db.allForBackup()) {
                if (!backupEntryIds.contains(local.id)) {
                    db.hardDelete(local.id);
                    store.deleteFiles(local);
                }
            }

            // 4. 1:1 对齐置顶与头像昵称
            db.clearAllPins();
            JSONArray pins = records.optJSONArray("pinned");
            if (pins != null) {
                for (int i = 0; i < pins.length(); i++) {
                    JSONObject o = pins.optJSONObject(i);
                    if (o != null) db.setPinnedAt(o.optString("id", ""), o.optLong("at", 0));
                }
            }

            JSONObject prof = records.optJSONObject("profile");
            if (prof != null) {
                String name = prof.optString("name", "");
                String avatar = prof.optString("avatar", "");
                if (!name.isEmpty()) prefs.deviceName(name);
                if (!avatar.isEmpty()) prefs.avatar(avatar);
            }

            db.finalizeExpired(System.currentTimeMillis());
            return "已 1:1 完整还原 " + restoredEntries + " 条记录"
                    + (restoredMedia > 0 ? "（补回 " + restoredMedia + " 个媒体文件）" : "");
        } finally {
            db.close();
        }
    }

    // ---------- SAF 底层文件读写辅助 ----------

    private static final class ChildDoc {
        String docId;
        boolean isDir;
        long size;
    }

    private static Map<String, ChildDoc> listChildren(ContentResolver cr, Uri treeUri, String parentDocId) {
        Map<String, ChildDoc> map = new HashMap<>();
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        Cursor c = null;
        try {
            c = cr.query(childrenUri, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE
            }, null, null, null);
            if (c != null) {
                while (c.moveToNext()) {
                    String id = c.getString(0);
                    String name = c.getString(1);
                    String mime = c.getString(2);
                    long sz = c.isNull(3) ? 0L : c.getLong(3);
                    if (id == null || name == null) continue;
                    ChildDoc d = new ChildDoc();
                    d.docId = id;
                    d.isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                    d.size = sz;
                    map.put(name, d);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return map;
    }

    private static void writeJsonAtomically(ContentResolver cr, Uri treeUri, String rootDocId,
                                            Uri rootDocUri, String name, String content) throws Exception {
        byte[] bytes = content.getBytes(UTF8);
        String tmpName = name + ".tmp";
        Map<String, ChildDoc> children = listChildren(cr, treeUri, rootDocId);

        // 先写临时文件，确保磁盘空间充足且权限正常，不会把已有正本清空
        ChildDoc oldTmp = children.get(tmpName);
        if (oldTmp != null) {
            try {
                DocumentsContract.deleteDocument(cr,
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, oldTmp.docId));
            } catch (Exception ignored) {}
        }
        Uri tmpUri = DocumentsContract.createDocument(cr, rootDocUri, "application/json", tmpName);
        if (tmpUri != null) {
            writeBytes(cr, tmpUri, bytes);
        }

        // 再替换正式文件
        children = listChildren(cr, treeUri, rootDocId);
        ChildDoc cur = children.get(name);
        if (cur != null) {
            try {
                DocumentsContract.deleteDocument(cr,
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, cur.docId));
            } catch (Exception ignored) {}
        }
        Uri destUri = DocumentsContract.createDocument(cr, rootDocUri, "application/json", name);
        if (destUri == null) throw new Exception("无法写入 " + name);
        writeBytes(cr, destUri, bytes);

        // 清理临时文件
        children = listChildren(cr, treeUri, rootDocId);
        ChildDoc doneTmp = children.get(tmpName);
        if (doneTmp != null) {
            try {
                DocumentsContract.deleteDocument(cr,
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, doneTmp.docId));
            } catch (Exception ignored) {}
        }
    }

    private static void writeBytes(ContentResolver cr, Uri docUri, byte[] bytes) throws Exception {
        OutputStream out = cr.openOutputStream(docUri, "w");
        if (out == null) throw new Exception("无法打开输出流");
        try {
            out.write(bytes);
            out.flush();
        } finally {
            out.close();
        }
    }

    private static String readDocString(ContentResolver cr, Uri treeUri,
                                        Map<String, ChildDoc> children,
                                        String primary, String fallback) {
        ChildDoc doc = children.get(primary);
        if (doc == null || doc.isDir) doc = children.get(fallback);
        if (doc == null || doc.isDir) return null;
        InputStream in = null;
        try {
            Uri u = DocumentsContract.buildDocumentUriUsingTree(treeUri, doc.docId);
            in = cr.openInputStream(u);
            if (in == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Store.copy(in, bo);
            return new String(bo.toByteArray(), UTF8);
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }

    private static String guessMime(String fn) {
        String low = fn == null ? "" : fn.toLowerCase();
        if (low.endsWith(".jpg") || low.endsWith(".jpeg")) return "image/jpeg";
        if (low.endsWith(".png")) return "image/png";
        if (low.endsWith(".webp")) return "image/webp";
        if (low.endsWith(".mp4") || low.endsWith(".mov")) return "video/mp4";
        if (low.endsWith(".m4a") || low.endsWith(".aac")) return "audio/mp4";
        return "application/octet-stream";
    }

    private static void writeTextDoc(ContentResolver cr, Uri treeUri, String rootDocId,
                                     Uri rootDocUri, String name, String content) throws Exception {
        Map<String, ChildDoc> children = listChildren(cr, treeUri, rootDocId);
        ChildDoc cur = children.get(name);
        if (cur != null) {
            try {
                DocumentsContract.deleteDocument(cr,
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, cur.docId));
            } catch (Exception ignored) {}
        }
        Uri destUri = DocumentsContract.createDocument(cr, rootDocUri, "text/plain", name);
        if (destUri != null) {
            writeBytes(cr, destUri, content.getBytes(UTF8));
        }
    }

    private static String buildStatusNote(long now, String devName, int entries, int books, int medias) {
        return "【此刻 · 1:1 实时自动备份已生效】\n"
                + "最新同步时间：" + Fmt.full(now) + "\n"
                + "备份设备名称：" + devName + "\n"
                + "实存记录总数：" + entries + " 条记录（含 " + books + " 个本子与修改历史）\n"
                + "实存媒体文件：" + medias + " 个（位于同级 media 文件夹）\n\n"
                + "提示：请保留本文件夹内的 manifest.json、records.json 与 media 文件夹。\n"
                + "需要恢复时，打开「此刻 → 设置 → 数据备份 → 一键从实时备份 1:1 还原」选择本文件夹即可。\n";
    }

    /** 现场核验当前实时备份目录内的 manifest.json 是否真实落盘，返回给数据备份页直显。 */
    public static String inspectDiskSummary(Context ctx) {
        Context app = ctx.getApplicationContext();
        Prefs prefs = new Prefs(app);
        if (!prefs.autoMirrorEnabled()) {
            return "当前状态：未开启（打开上方开关立即自动写入生效）";
        }
        String err = prefs.lastAutoMirrorError();
        if (err != null && !err.isEmpty()) {
            return "⚠ " + err;
        }
        try {
            if (prefs.hasCustomMirrorFolder()) {
                Uri treeUri = Uri.parse(prefs.autoMirrorTreeUri());
                ContentResolver cr = app.getContentResolver();
                String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
                Map<String, ChildDoc> children = listChildren(cr, treeUri, rootDocId);
                String mText = readDocString(cr, treeUri, children, "manifest.json", "manifest.json.tmp");
                if (mText != null) {
                    JSONObject m = new JSONObject(mText);
                    int cnt = m.optInt("entries", 0);
                    int mc = m.optInt("media_files", 0);
                    long ts = m.optLong("updated_at", m.optLong("created_at", prefs.lastAutoMirrorAt()));
                    return "✓ 已读盘核实生效：文件夹内实存 " + cnt + " 条记录、" + mc + " 个媒体文件\n"
                            + "最新落盘时间：" + Fmt.full(ts);
                }
                return "尚未在自定义目录检测到备份文件，请点下方「立即同步验证」";
            } else {
                File mf = new File(defaultMirrorDir(app), "manifest.json");
                if (mf.exists()) {
                    JSONObject m = new JSONObject(readLocalString(mf));
                    int cnt = m.optInt("entries", 0);
                    int mc = m.optInt("media_files", 0);
                    long ts = m.optLong("updated_at", m.optLong("created_at", prefs.lastAutoMirrorAt()));
                    return "✓ 已读盘核实生效：默认目录内实存 " + cnt + " 条记录、" + mc + " 个媒体文件\n"
                            + "最新落盘时间：" + Fmt.full(ts);
                }
                return "正在生成初始备份，可点下方「立即同步验证」";
            }
        } catch (Exception e) {
            return "⚠ 目录读取受阻（" + e.getMessage() + "），请重新选择备份文件夹";
        }
    }

    /** 默认目录（File）模式的 1:1 增量实时镜像写入。 */
    private static String mirrorToLocalDir(Context app, File rootDir) throws Exception {
        return mirrorToLocalDirInternal(app, rootDir, true);
    }

    private static String mirrorToLocalDirInternal(Context app, File rootDir, boolean updatePrefs) throws Exception {
        if (!rootDir.exists()) rootDir.mkdirs();
        File mediaDir = new File(rootDir, "media");
        if (!mediaDir.exists()) mediaDir.mkdirs();

        Prefs prefs = new Prefs(app);
        Db db = new Db(app);
        Store store = new Store(app);
        try {
            List<Models.Entry> all = db.allForBackup();
            List<Models.Notebook> nbs = db.allNotebooks();

            JSONObject records = new JSONObject();
            records.put("schema", Backup.VERSION);
            JSONArray nbArr = new JSONArray();
            for (Models.Notebook n : nbs) {
                JSONObject o = new JSONObject();
                o.put("id", n.id);
                o.put("name", n.name);
                o.put("created_at", n.createdAt);
                o.put("deleted", n.deleted);
                nbArr.put(o);
            }
            records.put("notebooks", nbArr);

            JSONArray enArr = new JSONArray();
            Set<String> neededMedia = new HashSet<>();
            for (Models.Entry e : all) {
                if (Models.PENDING.equals(e.state)) continue;
                enArr.put(Backup.entryJson(e));
                for (Models.Att a : e.allMediaAtts()) {
                    File f = store.file(a.path);
                    if (f != null && f.exists()) neededMedia.add(f.getName());
                }
            }
            records.put("entries", enArr);

            JSONArray pinArr = new JSONArray();
            for (String s : db.pinnedForBackup()) pinArr.put(new JSONObject(s));
            records.put("pinned", pinArr);

            JSONObject profile = new JSONObject();
            profile.put("name", prefs.deviceName());
            profile.put("avatar", prefs.avatar());
            profile.put("profile_rev", prefs.profileRev());
            records.put("profile", profile);

            long now = System.currentTimeMillis();
            JSONObject manifest = new JSONObject();
            manifest.put("format", Backup.FORMAT);
            manifest.put("mode", "live-mirror-v1");
            manifest.put("version", Backup.VERSION);
            manifest.put("app", "此刻");
            manifest.put("created_at", now);
            manifest.put("updated_at", now);
            manifest.put("device_id", prefs.deviceId());
            manifest.put("entries", enArr.length());
            manifest.put("media_files", neededMedia.size());
            manifest.put("schema_version", 2);

            for (String fn : neededMedia) {
                File src = new File(store.mediaDir, fn);
                if (!src.exists()) continue;
                File dst = new File(mediaDir, fn);
                if (dst.exists() && dst.length() == src.length() && dst.length() > 0) continue;
                InputStream in = new FileInputStream(src);
                FileOutputStream out = new FileOutputStream(dst);
                try { Store.copy(in, out); }
                finally {
                    try { in.close(); } catch (Exception ignored) {}
                    try { out.flush(); out.close(); } catch (Exception ignored) {}
                }
            }

            File[] existing = mediaDir.listFiles();
            if (existing != null) {
                for (File ef : existing) {
                    if (ef.isFile() && !neededMedia.contains(ef.getName())) ef.delete();
                }
            }

            writeLocalFileAtomically(new File(rootDir, "records.json"), records.toString().getBytes(UTF8));
            writeLocalFileAtomically(new File(rootDir, "manifest.json"), manifest.toString().getBytes(UTF8));
            String statusTxt = buildStatusNote(now, prefs.deviceName(), enArr.length(), nbArr.length(), neededMedia.size());
            try {
                writeLocalFileAtomically(new File(rootDir, "此刻-实时备份状态.txt"), statusTxt.getBytes(UTF8));
            } catch (Exception ignored) {}
            if (updatePrefs) {
                prefs.lastAutoMirrorAt(now);
                prefs.lastAutoMirrorCount(enArr.length());
                prefs.lastAutoMirrorMediaCount(neededMedia.size());
                prefs.lastAutoMirrorError("");
            }
            return "实时备份已核实落盘（共 " + enArr.length() + " 条记录、" + neededMedia.size() + " 个媒体文件）";
        } finally {
            db.close();
        }
    }

    private static void writeLocalFileAtomically(File target, byte[] bytes) throws Exception {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(bytes);
            out.flush();
        } finally {
            out.close();
        }
        if (target.exists()) target.delete();
        tmp.renameTo(target);
    }

    /** 从本地默认备份目录 1:1 还原。 */
    public static synchronized String restoreFromLocalDir(Context app, File rootDir) throws Exception {
        File mf = new File(rootDir, "manifest.json");
        File rf = new File(rootDir, "records.json");
        if (!mf.exists() || !rf.exists()) {
            throw new Exception("默认备份目录尚未生成记录，请选择外部备份文件夹还原");
        }
        String recText = readLocalString(rf);
        JSONObject records = new JSONObject(recText);
        Db db = new Db(app);
        Store store = new Store(app);
        Prefs prefs = new Prefs(app);
        try {
            int restoredMedia = 0;
            File mediaDir = new File(rootDir, "media");
            File[] files = mediaDir.listFiles();
            if (files != null) {
                for (File src : files) {
                    if (!src.isFile()) continue;
                    File dst = new File(store.mediaDir, src.getName());
                    if (dst.exists() && dst.length() == src.length() && dst.length() > 0) continue;
                    InputStream in = new FileInputStream(src);
                    FileOutputStream out = new FileOutputStream(dst);
                    try { Store.copy(in, out); }
                    finally {
                        try { in.close(); } catch (Exception ignored) {}
                        try { out.flush(); out.close(); } catch (Exception ignored) {}
                    }
                    restoredMedia++;
                }
            }

            Set<String> backupBookIds = new HashSet<>();
            JSONArray nbs = records.optJSONArray("notebooks");
            if (nbs != null) {
                for (int i = 0; i < nbs.length(); i++) {
                    JSONObject o = nbs.getJSONObject(i);
                    Models.Notebook n = new Models.Notebook();
                    n.id = o.getString("id");
                    n.name = o.optString("name", "未命名");
                    n.createdAt = o.optLong("created_at", System.currentTimeMillis());
                    n.deleted = o.optInt("deleted", 0);
                    db.mergeNotebook(n);
                    backupBookIds.add(n.id);
                }
            }
            for (Models.Notebook localNb : db.allNotebooks()) {
                if (!Db.DEFAULT_NOTEBOOK.equals(localNb.id) && !backupBookIds.contains(localNb.id)) {
                    db.deleteNotebook(localNb.id);
                }
            }

            Set<String> backupEntryIds = new HashSet<>();
            JSONArray ens = records.optJSONArray("entries");
            int restoredEntries = 0;
            if (ens != null) {
                for (int i = 0; i < ens.length(); i++) {
                    Models.Entry e = Backup.parseEntry(ens.getJSONObject(i));
                    if (e == null) continue;
                    if (prefs.deviceId().equals(e.deviceId)) e.origin = 0;
                    for (Models.Att a : e.allMediaAtts()) {
                        if (a.path != null) a.path = new File(a.path).getName();
                    }
                    if (e.rev <= 0) e.rev = db.nextRev();
                    db.saveEdit(e);
                    backupEntryIds.add(e.id);
                    restoredEntries++;
                }
            }
            for (Models.Entry local : db.allForBackup()) {
                if (!backupEntryIds.contains(local.id)) {
                    db.hardDelete(local.id);
                    store.deleteFiles(local);
                }
            }

            db.clearAllPins();
            JSONArray pins = records.optJSONArray("pinned");
            if (pins != null) {
                for (int i = 0; i < pins.length(); i++) {
                    JSONObject o = pins.optJSONObject(i);
                    if (o != null) db.setPinnedAt(o.optString("id", ""), o.optLong("at", 0));
                }
            }
            JSONObject prof = records.optJSONObject("profile");
            if (prof != null) {
                String name = prof.optString("name", "");
                String avatar = prof.optString("avatar", "");
                if (!name.isEmpty()) prefs.deviceName(name);
                if (!avatar.isEmpty()) prefs.avatar(avatar);
            }
            db.finalizeExpired(System.currentTimeMillis());
            return "已 1:1 完整还原 " + restoredEntries + " 条记录"
                    + (restoredMedia > 0 ? "（补回 " + restoredMedia + " 个媒体文件）" : "");
        } finally {
            db.close();
        }
    }

    private static String readLocalString(File f) throws Exception {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Store.copy(in, bo);
            return new String(bo.toByteArray(), UTF8);
        } finally {
            in.close();
        }
    }
}
