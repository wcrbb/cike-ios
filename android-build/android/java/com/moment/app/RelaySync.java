package com.moment.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * NAS / 云端同步客户端：与 server/moment_server.py 对接。
 * 当用户在「设置 → 设备同步」里填写并启用了 NAS / 服务器地址时，
 * 无需两台手机同时亮屏或在同一 WiFi，任意设备随时与 NAS/服务器双向同步。
 */
public final class RelaySync {

    public interface Callback { void done(boolean ok, String msg); }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "http://" + s;
        }
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    public static void testConnection(final String rawUrl, final String token, final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                String base = normalizeBaseUrl(rawUrl);
                if (base.isEmpty()) {
                    cb.done(false, "请先填写 NAS 或服务器地址");
                    return;
                }
                HttpURLConnection conn = null;
                try {
                    long t0 = System.currentTimeMillis();
                    conn = open(base + "/ping", "GET", token, 6000);
                    int code = conn.getResponseCode();
                    String body = readString(conn);
                    long ms = System.currentTimeMillis() - t0;
                    if (code == 200) {
                        cb.done(true, "✓ 连接成功（延迟 " + ms + "ms）");
                    } else if (code == 401) {
                        cb.done(false, "✕ 口令不正确（HTTP 401）");
                    } else {
                        cb.done(false, "✕ 服务器返回状态 " + code + "：" + body);
                    }
                } catch (Exception e) {
                    cb.done(false, "✕ 无法连接：" + e.getMessage());
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }, "moment-relay-ping").start();
    }

    /** 与 NAS / 服务器执行一轮完整双向同步。返回是否有本地数据变更。 */
    public static boolean syncOnce(Context app) throws Exception {
        Prefs prefs = new Prefs(app);
        String base = normalizeBaseUrl(prefs.relayUrl());
        if (!prefs.relayEnabled() || base.isEmpty()) return false;
        String token = prefs.relayToken();

        Db db = new Db(app);
        Store store = new Store(app);
        boolean changed = false;
        try {
            JSONObject req = new JSONObject();
            req.put("group", prefs.groupId());
            req.put("device_id", prefs.deviceId());

            JSONObject cfg = new JSONObject();
            cfg.put("admin", prefs.adminId());
            cfg.put("group", prefs.groupId());
            cfg.put("epoch", prefs.epoch());
            cfg.put("apikey", prefs.amapKey());
            if (prefs.isAdmin()) {
                cfg.put("transfer_hash", Crypto.sha256Hex(prefs.transferCode()));
            }

            Models.Device self = db.device(prefs.deviceId());
            if (self != null) {
                self.name = prefs.deviceName();
                self.avatar = prefs.avatar();
                self.profileRev = prefs.profileRev();
                db.putDevice(self);
            }
            JSONArray roster = new JSONArray();
            for (Models.Device d : db.devices(false)) roster.put(Payload.deviceJson(d));
            cfg.put("roster", roster);
            req.put("config", cfg);

            JSONArray nbs = new JSONArray();
            for (Models.Notebook n : db.allNotebooks()) nbs.put(Payload.notebookJson(n));
            req.put("notebooks", nbs);

            JSONArray ens = new JSONArray();
            Set<String> localMedia = new HashSet<>();
            List<Models.Entry> allEntries = db.allForBackup();
            for (Models.Entry e : allEntries) {
                if (Models.PENDING.equals(e.state)) continue;
                ens.put(Payload.entryJson(e));
                for (Models.Att a : e.allMediaAtts()) {
                    if (a.path != null && !a.path.isEmpty()) localMedia.add(new File(a.path).getName());
                }
            }
            req.put("entries", ens);

            JSONArray have = new JSONArray();
            File[] fs = store.mediaDir.listFiles();
            if (fs != null) for (File f : fs) if (f.isFile()) have.put(f.getName());
            req.put("have", have);

            JSONArray localMediaArr = new JSONArray();
            for (String m : localMedia) localMediaArr.put(m);
            req.put("local_media", localMediaArr);

            HttpURLConnection conn = open(base + "/sync", "POST", token, 25000);
            byte[] payload = req.toString().getBytes("UTF-8");
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.close();

            int code = conn.getResponseCode();
            String respText = readString(conn);
            conn.disconnect();

            if (code == 403) {
                JSONObject err = new JSONObject(respText);
                if (err.optBoolean("kicked", false)) {
                    prefs.paired(false);
                    Sync.get().state("已被主手机移出同步组 · 本机记录完整保留");
                }
                return false;
            }
            if (code != 200) throw new Exception("HTTP " + code);

            JSONObject resp = new JSONObject(respText);
            JSONObject rcfg = resp.optJSONObject("config");
            if (rcfg != null) {
                String g = rcfg.optString("group", "");
                if (!g.isEmpty() && !prefs.hasAdmin()) prefs.groupId(g);
                String adm = rcfg.optString("admin", "");
                if (!adm.isEmpty() && !prefs.hasAdmin()) prefs.adminId(adm);
                long ep = rcfg.optLong("epoch", prefs.epoch());
                if (ep > prefs.epoch()) prefs.epoch(ep);
                String key = rcfg.optString("apikey", "");
                if (!key.isEmpty() && !prefs.hasAmapKey()) prefs.amapKey(key);
                String th = rcfg.optString("transfer_hash", "");
                if (!th.isEmpty()) prefs.adminTransferHash(th);

                JSONArray rRoster = rcfg.optJSONArray("roster");
                if (rRoster != null) {
                    for (int i = 0; i < rRoster.length(); i++) {
                        Models.Device d = Payload.parseDevice(rRoster.optJSONObject(i));
                        if (d == null) continue;
                        if (d.id.equals(prefs.deviceId())) {
                            // 更新本机被主手机设定的角色/外人权限
                            Models.Device me = db.device(d.id);
                            if (me != null && (!d.role.equals(me.role) || !d.guestPerm.equals(me.guestPerm))) {
                                me.role = d.role;
                                me.guestPerm = d.guestPerm;
                                db.putDevice(me);
                                changed = true;
                            }
                            continue;
                        }
                        Models.Device old = db.device(d.id);
                        if (old != null && old.profileRev > d.profileRev) {
                            d.name = old.name;
                            d.avatar = old.avatar;
                            d.profileRev = old.profileRev;
                        }
                        db.putDevice(d);
                        changed = true;
                    }
                }
                prefs.paired(true);
            }

            JSONArray rNbs = resp.optJSONArray("notebooks");
            if (rNbs != null) {
                for (int i = 0; i < rNbs.length(); i++) {
                    Models.Notebook nb = Payload.parseNotebook(rNbs.optJSONObject(i));
                    if (nb != null) { db.mergeNotebook(nb); changed = true; }
                }
            }

            JSONArray rEns = resp.optJSONArray("entries");
            if (rEns != null) {
                for (int i = 0; i < rEns.length(); i++) {
                    Models.Entry e = Payload.parseEntry(rEns.optJSONObject(i));
                    if (e == null) continue;
                    e.origin = prefs.deviceId().equals(e.deviceId) ? 0 : 1;
                    if (db.mergeRemote(e)) changed = true;
                }
            }

            Models.Device myDev = db.device(prefs.deviceId());
            boolean amOwner = (myDev == null || myDev.isOwnerDevice());
            if (!amOwner) {
                JSONArray pg = resp.optJSONArray("purge");
                if (pg != null) {
                    for (int i = 0; i < pg.length(); i++) {
                        String id = pg.optString(i, "");
                        Models.Entry cur = db.entry(id);
                        if (cur != null && cur.origin == 1) {
                            db.hardDelete(id);
                            changed = true;
                        }
                    }
                }
            }

            // 上传服务器缺失的媒体文件
            JSONArray upArr = resp.optJSONArray("upload_media");
            if (upArr != null) {
                for (int i = 0; i < upArr.length(); i++) {
                    String fn = upArr.optString(i, "");
                    File f = store.file(fn);
                    if (f != null && f.exists()) uploadMedia(base, token, f);
                }
            }

            // 下载本机缺失的媒体文件
            JSONArray downArr = resp.optJSONArray("download_media");
            if (downArr != null) {
                for (int i = 0; i < downArr.length(); i++) {
                    String fn = downArr.optString(i, "");
                    if (!fn.isEmpty()) {
                        if (downloadMedia(base, token, new File(store.mediaDir, fn))) changed = true;
                    }
                }
            }

            prefs.lastSyncAt(System.currentTimeMillis());
            return changed;
        } finally {
            db.close();
        }
    }

    private static void uploadMedia(String base, String token, File f) {
        HttpURLConnection c = null;
        try {
            c = open(base + "/media/" + f.getName(), "POST", token, 90000);
            c.setFixedLengthStreamingMode((int) f.length());
            OutputStream out = c.getOutputStream();
            FileInputStream in = new FileInputStream(f);
            Store.copy(in, out);
            in.close();
            out.close();
            c.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static boolean downloadMedia(String base, String token, File dest) {
        if (dest.exists()) return false;
        HttpURLConnection c = null;
        try {
            c = open(base + "/media/" + dest.getName(), "GET", token, 90000);
            if (c.getResponseCode() != 200) return false;
            File tmp = new File(dest.getParentFile(), dest.getName() + ".part");
            InputStream in = c.getInputStream();
            FileOutputStream out = new FileOutputStream(tmp);
            Store.copy(in, out);
            out.close();
            in.close();
            return tmp.renameTo(dest);
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static HttpURLConnection open(String urlStr, String method, String token, int timeoutMs)
            throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(6000);
        c.setReadTimeout(timeoutMs);
        if (token != null && !token.isEmpty()) c.setRequestProperty("X-Moment-Token", token);
        if ("POST".equals(method)) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/octet-stream");
        }
        return c;
    }

    private static String readString(HttpURLConnection c) {
        try {
            InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) return "";
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private RelaySync() {}
}
