package com.moment.app;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 自包含备份包：manifest.json + records.json + media/* + checksums.json。
 * 媒体一律是原文件字节，不压缩画质、不重编码；这个包的结构也是将来接云同步的现成出口。
 */
public final class Backup {
    public static final String FORMAT = "moment-backup";
    public static final int VERSION = 2;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private Backup() {}

    public static String export(Context c, Uri target, Db db, Store store, Prefs prefs)
            throws Exception {
        List<Models.Entry> all = db.allForBackup();
        List<Models.Notebook> nbs = db.notebooks();
        JSONObject records = new JSONObject();
        records.put("schema", VERSION);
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
        Set<String> mediaNames = new HashSet<>();
        for (Models.Entry e : all) {
            enArr.put(entryJson(e));
            for (Models.Att a : e.allMediaAtts()) {
                File f = store.file(a.path);
                if (f != null && f.exists()) mediaNames.add(f.getName());
            }
        }
        records.put("entries", enArr);
        // 置顶是本机时间轴的视图属性：不进同步，但换机还原时要一起带过去
        JSONArray pinArr = new JSONArray();
        for (String s : db.pinnedForBackup()) pinArr.put(new JSONObject(s));
        records.put("pinned", pinArr);
        // 本机资料：自己上传的头像和设备名也跟着换机走；只有本人能改，主手机改不了别人的
        JSONObject profile = new JSONObject();
        profile.put("name", prefs.deviceName());
        profile.put("avatar", prefs.avatar());
        profile.put("profile_rev", prefs.profileRev());
        records.put("profile", profile);

        JSONObject manifest = new JSONObject();
        manifest.put("format", FORMAT);
        manifest.put("version", VERSION);
        manifest.put("app", "此刻");
        manifest.put("created_at", System.currentTimeMillis());
        manifest.put("device_id", prefs.deviceId());
        manifest.put("entries", all.size());
        manifest.put("media_files", mediaNames.size());
        manifest.put("schema_version", 2);
        // 刻意不含：PIN、高德 Key、设备私钥、设备名册公钥、管理员恢复码。
        // 这些每台设备自己设/自己填；备份包可能被拷到别处，绝不能带密钥。
        // 例外：只带「本机自己的名字 + 头像」，让换机后仍是我自己那张图。
        manifest.put("excludes", "pin,amap_key,identity,device_roster,transfer_code");

        JSONObject checks = new JSONObject();
        java.io.OutputStream raw = c.getContentResolver().openOutputStream(target, "w");
        if (raw == null) throw new Exception("无法打开导出文件");
        ZipOutputStream zos = new ZipOutputStream(raw, UTF8);
        try {
            putText(zos, "manifest.json", manifest.toString());
            putText(zos, "records.json", records.toString());
            for (String name : mediaNames) {
                File f = new File(store.mediaDir, name);
                if (!f.exists()) continue;
                checks.put(name, Store.sha256(f));
                zos.putNextEntry(new ZipEntry("media/" + name));
                InputStream in = new java.io.FileInputStream(f);
                Store.copy(in, zos);
                in.close();
                zos.closeEntry();
            }
            // 草稿目录里未发布的东西不进备份（它们还不是记录）
            putText(zos, "checksums.json", checks.toString());
        } finally {
            zos.finish();
            zos.flush();
            zos.close();
        }
        prefs.lastExport(System.currentTimeMillis());
        return "已导出 " + all.size() + " 条记录、" + mediaNames.size() + " 个原文件";
    }

    public static String importZip(Context c, Uri source, Db db, Store store, Prefs prefs)
            throws Exception {
        String manifestText = readText(c, source, "manifest.json");
        if (manifestText == null) throw new Exception("不是「此刻」备份包（缺 manifest.json）");
        JSONObject manifest = new JSONObject(manifestText);
        if (!FORMAT.equals(manifest.optString("format")))
            throw new Exception("备份格式不匹配");
        if (manifest.optInt("version") > VERSION)
            throw new Exception("备份包来自更新版本，请先升级 App");

        String recText = readText(c, source, "records.json");
        if (recText == null) throw new Exception("备份包缺少 records.json");
        JSONObject records = new JSONObject(recText);
        String checkText = readText(c, source, "checksums.json");
        JSONObject checks = checkText == null ? new JSONObject() : new JSONObject(checkText);

        // 第一遍：把媒体原文件落到临时目录并逐个校验 sha256
        File tmp = new File(c.getCacheDir(), "moment_import");
        clearDir(tmp);
        tmp.mkdirs();
        int mediaCount = 0;
        InputStream in = c.getContentResolver().openInputStream(source);
        if (in == null) throw new Exception("无法读取备份包");
        ZipInputStream zis = new ZipInputStream(new BufferedInputStream(in), UTF8);
        try {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                String n = ze.getName();
                if (n.startsWith("media/") && !ze.isDirectory()) {
                    String fn = new File(n).getName();
                    File out = new File(tmp, fn);
                    FileOutputStream fo = new FileOutputStream(out);
                    Store.copy(zis, fo);
                    fo.close();
                    String want = checks.optString(fn, "");
                    if (!want.isEmpty() && !want.equals(Store.sha256(out)))
                        throw new Exception("文件校验失败：" + fn);
                    mediaCount++;
                }
            }
        } finally {
            zis.close();
        }

        // 第二遍：按 ID 只增不覆盖地写入数据库，媒体文件搬进正式目录
        JSONArray nbs = records.optJSONArray("notebooks");
        if (nbs != null) {
            for (int i = 0; i < nbs.length(); i++) {
                JSONObject o = nbs.getJSONObject(i);
                Models.Notebook n = new Models.Notebook();
                n.id = o.getString("id");
                n.name = o.optString("name", "未命名");
                n.createdAt = o.optLong("created_at", System.currentTimeMillis());
                n.deleted = o.optInt("deleted", 0);
                db.addNotebook(n);
            }
        }
        int added = 0;
        JSONArray ens = records.optJSONArray("entries");
        if (ens != null) {
            for (int i = 0; i < ens.length(); i++) {
                JSONObject o = ens.getJSONObject(i);
                Models.Entry e = parseEntry(o);
                if (e == null || db.hasEntry(e.id)) continue;
                for (Models.Att a : e.allMediaAtts()) {
                    File src = new File(tmp, new File(a.path).getName());
                    if (src.exists()) {
                        File dest = new File(store.mediaDir, src.getName());
                        if (!dest.exists()) {
                            InputStream fi = new java.io.FileInputStream(src);
                            FileOutputStream fo = new FileOutputStream(dest);
                            Store.copy(fi, fo);
                            fi.close();
                            fo.close();
                        }
                        a.path = dest.getName();
                    }
                }
                db.insertEntry(e);
                added++;
            }
        }
        JSONArray pins = records.optJSONArray("pinned");
        if (pins != null) {
            for (int i = 0; i < pins.length(); i++) {
                JSONObject o = pins.optJSONObject(i);
                if (o != null) db.setPinnedAt(o.optString("id", ""), o.optLong("at", 0));
            }
        }
        // 换机还原自己上传的头像和名字；资料版本由本机重新抬，不照抄备份里的号。
        JSONObject prof = records.optJSONObject("profile");
        if (prof != null) {
            String name = prof.optString("name", "");
            String avatar = prof.optString("avatar", "");
            if (!name.isEmpty()) prefs.deviceName(name);
            if (!avatar.isEmpty()) prefs.avatar(avatar);
        }
        clearDir(tmp);
        db.finalizeExpired(System.currentTimeMillis());
        return "已导入 " + added + " 条新记录、" + mediaCount + " 个媒体文件（已有记录未覆盖）";
    }

    private static JSONObject entryJson(Models.Entry e) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", e.id);
        o.put("notebook_id", e.notebookId);
        o.put("created_at", e.createdAt);
        o.put("tz_id", e.tzId == null ? "" : e.tzId);
        o.put("text", e.text == null ? "" : e.text);
        o.put("state", e.state);
        o.put("published_at", e.publishedAt);
        o.put("pending_until", e.pendingUntil);
        if (e.hasLocation()) {
            o.put("lat", e.lat);
            o.put("lon", e.lon);
        }
        o.put("accuracy", (double) e.accuracy);
        o.put("address", e.address == null ? "" : e.address);
        o.put("location_at", e.locationAt);
        o.put("device_id", e.deviceId == null ? "" : e.deviceId);
        o.put("schema_version", e.schemaVersion);
        o.put("visibility", e.visibility == null ? Models.VIS_PRIVATE : e.visibility);
        o.put("shared_to", e.sharedTo == null ? "" : e.sharedTo);
        o.put("rev", e.rev);
        o.put("last_op_at", e.lastOpAt);
        o.put("origin", e.origin);
        o.put("editable_to", e.editableTo == null ? "" : e.editableTo);
        o.put("edit_all", e.editAll);
        o.put("edited_by", e.editedBy == null ? "" : e.editedBy);
        o.put("edited_at", e.editedAt);
        o.put("edit_log", e.editLog == null ? "[]" : e.editLog);
        JSONArray arr = new JSONArray();
        for (Models.Att a : e.atts) {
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
            j.put("sort_order", a.sortOrder);
            arr.put(j);
        }
        o.put("attachments", arr);
        o.put("revisions", Payload.revisionsJson(e.revisions));
        return o;
    }

    private static Models.Entry parseEntry(JSONObject o) throws Exception {
        Models.Entry e = new Models.Entry();
        e.id = o.getString("id");
        e.notebookId = o.optString("notebook_id", Db.DEFAULT_NOTEBOOK);
        e.createdAt = o.getLong("created_at");
        e.tzId = o.optString("tz_id", "");
        e.text = o.optString("text", "");
        e.state = o.optString("state", Models.FINAL);
        e.publishedAt = o.optLong("published_at", e.createdAt);
        e.pendingUntil = o.optLong("pending_until", e.createdAt);
        if (o.has("lat") && o.has("lon")) {
            e.lat = o.getDouble("lat");
            e.lon = o.getDouble("lon");
        }
        e.accuracy = (float) o.optDouble("accuracy", 0);
        e.address = o.optString("address", "");
        e.locationAt = o.optLong("location_at", 0);
        e.deviceId = o.optString("device_id", "");
        e.schemaVersion = o.optInt("schema_version", 1);
        e.visibility = o.optString("visibility", Models.VIS_PRIVATE);
        e.sharedTo = o.optString("shared_to", "");
        e.rev = o.optLong("rev", 0);
        e.lastOpAt = o.optLong("last_op_at", e.createdAt);
        e.origin = o.optInt("origin", 0);
        e.editableTo = o.optString("editable_to", "");
        e.editAll = o.optBoolean("edit_all", false);
        e.editedBy = o.optString("edited_by", "");
        e.editedAt = o.optLong("edited_at", 0);
        e.editLog = o.optString("edit_log", "[]");
        JSONArray arr = o.optJSONArray("attachments");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject j = arr.getJSONObject(i);
                Models.Att a = new Models.Att();
                a.id = j.getString("id");
                a.entryId = e.id;
                a.kind = j.optString("kind", Models.IMAGE);
                a.path = j.getString("path");
                a.mime = j.optString("mime", "");
                a.sha256 = j.optString("sha256", "");
                a.pairId = j.optString("pair_id", "");
                a.durationMs = j.optLong("duration_ms", 0);
                a.sizeBytes = j.optLong("size_bytes", 0);
                a.width = j.optInt("width", 0);
                a.height = j.optInt("height", 0);
                a.sortOrder = j.optInt("sort_order", i);
                e.atts.add(a);
            }
        }
        Payload.parseRevisionsInto(e.revisions, o.optJSONArray("revisions"), e.id);
        return e;
    }

    private static void putText(ZipOutputStream zos, String name, String text) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(text.getBytes(UTF8));
        zos.closeEntry();
    }

    private static String readText(Context c, Uri uri, String name) throws Exception {
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) return null;
        ZipInputStream zis = new ZipInputStream(new BufferedInputStream(in), UTF8);
        try {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (ze.getName().equals(name)) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    Store.copy(zis, bo);
                    return new String(bo.toByteArray(), UTF8);
                }
            }
        } finally {
            zis.close();
        }
        return null;
    }

    private static void clearDir(File dir) {
        File[] fs = dir == null ? null : dir.listFiles();
        if (fs != null) for (File f : fs) if (f.isFile()) f.delete();
    }
}
