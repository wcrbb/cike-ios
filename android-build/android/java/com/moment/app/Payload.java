package com.moment.app;

import org.json.JSONArray;
import org.json.JSONObject;

/** 同步载荷的 JSON 序列化 / 反序列化。结构平台无关，将来 iOS 端照此对接。 */
public final class Payload {

    public static JSONObject entryJson(Models.Entry e) throws Exception {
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
        o.put("editable_to", e.editableTo == null ? "" : e.editableTo);
        o.put("edit_all", e.editAll);
        o.put("edited_by", e.editedBy == null ? "" : e.editedBy);
        o.put("edited_at", e.editedAt);
        o.put("edit_log", e.editLog == null ? "[]" : e.editLog);
        o.put("attachments", attsJson(e.atts));
        o.put("revisions", revisionsJson(e.revisions));
        return o;
    }

    public static JSONArray attsJson(java.util.List<Models.Att> list) throws Exception {
        JSONArray arr = new JSONArray();
        if (list == null) return arr;
        for (Models.Att a : list) {
            JSONObject j = new JSONObject();
            j.put("id", a.id);
            j.put("kind", a.kind);
            j.put("path", new java.io.File(a.path == null ? "" : a.path).getName());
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
        return arr;
    }

    public static void parseAttsInto(java.util.List<Models.Att> out, JSONArray arr, String entryId) {
        if (arr == null || out == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject j = arr.optJSONObject(i);
            if (j == null) continue;
            Models.Att a = new Models.Att();
            a.id = j.optString("id", Models.uuid());
            a.entryId = entryId;
            a.kind = j.optString("kind", Models.IMAGE);
            a.path = new java.io.File(j.optString("path", "")).getName();
            a.mime = j.optString("mime", "");
            a.sha256 = j.optString("sha256", "");
            a.pairId = j.optString("pair_id", "");
            a.durationMs = j.optLong("duration_ms", 0);
            a.sizeBytes = j.optLong("size_bytes", 0);
            a.width = j.optInt("width", 0);
            a.height = j.optInt("height", 0);
            a.sortOrder = j.optInt("sort_order", i);
            out.add(a);
        }
    }

    public static JSONArray revisionsJson(java.util.List<Models.Revision> revs) throws Exception {
        JSONArray arr = new JSONArray();
        if (revs == null) return arr;
        for (Models.Revision r : revs) {
            JSONObject o = new JSONObject();
            o.put("id", r.id == null || r.id.isEmpty() ? Models.uuid() : r.id);
            o.put("who", r.who == null ? "" : r.who);
            o.put("at", r.at);
            o.put("text", r.text == null ? "" : r.text);
            if (r.hasLocation()) {
                o.put("lat", r.lat);
                o.put("lon", r.lon);
            }
            o.put("accuracy", (double) r.accuracy);
            o.put("address", r.address == null ? "" : r.address);
            o.put("location_at", r.locationAt);
            o.put("attachments", attsJson(r.atts));
            arr.put(o);
        }
        return arr;
    }

    public static String revisionsToJsonString(java.util.List<Models.Revision> revs) {
        try { return revisionsJson(revs).toString(); }
        catch (Exception e) { return "[]"; }
    }

    public static void parseRevisionsInto(java.util.List<Models.Revision> out, JSONArray arr, String entryId) {
        if (arr == null || out == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Models.Revision r = new Models.Revision();
            r.id = o.optString("id", Models.uuid());
            r.who = o.optString("who", "");
            r.at = o.optLong("at", 0);
            r.text = o.optString("text", "");
            if (o.has("lat") && o.has("lon")) {
                r.lat = o.optDouble("lat", Double.NaN);
                r.lon = o.optDouble("lon", Double.NaN);
            }
            r.accuracy = (float) o.optDouble("accuracy", 0);
            r.address = o.optString("address", "");
            r.locationAt = o.optLong("location_at", 0);
            parseAttsInto(r.atts, o.optJSONArray("attachments"), entryId);
            out.add(r);
        }
    }

    public static void parseRevisionsString(java.util.List<Models.Revision> out, String json, String entryId) {
        if (json == null || json.isEmpty() || "[]".equals(json)) return;
        try { parseRevisionsInto(out, new JSONArray(json), entryId); }
        catch (Exception ignored) {}
    }

    public static Models.Entry parseEntry(JSONObject o) {
        if (o == null) return null;
        try {
            Models.Entry e = new Models.Entry();
            e.id = o.getString("id");
            e.notebookId = o.optString("notebook_id", Db.DEFAULT_NOTEBOOK);
            e.createdAt = o.getLong("created_at");
            e.tzId = o.optString("tz_id", "");
            e.text = o.optString("text", "");
            e.state = o.optString("state", Models.FINAL);
            // 兼容旧版设备：那边可能还发「待定稿」过来，这里一律按已发布处理
            if (Models.PENDING.equals(e.state)) e.state = Models.FINAL;
            e.publishedAt = o.optLong("published_at", e.createdAt);
            e.pendingUntil = o.optLong("pending_until", 0);
            if (o.has("lat") && o.has("lon")) {
                e.lat = o.getDouble("lat");
                e.lon = o.getDouble("lon");
            }
            e.accuracy = (float) o.optDouble("accuracy", 0);
            e.address = o.optString("address", "");
            e.locationAt = o.optLong("location_at", 0);
            e.deviceId = o.optString("device_id", "");
            e.schemaVersion = o.optInt("schema_version", 2);
            e.visibility = o.optString("visibility", Models.VIS_PRIVATE);
            e.sharedTo = o.optString("shared_to", "");
            e.rev = o.optLong("rev", 0);
            e.lastOpAt = o.optLong("last_op_at", System.currentTimeMillis());
            e.editableTo = o.optString("editable_to", "");
            e.editAll = o.optBoolean("edit_all", false);
            e.editedBy = o.optString("edited_by", "");
            e.editedAt = o.optLong("edited_at", 0);
            e.editLog = o.optString("edit_log", "[]");
            parseAttsInto(e.atts, o.optJSONArray("attachments"), e.id);
            parseRevisionsInto(e.revisions, o.optJSONArray("revisions"), e.id);
            return e;
        } catch (Exception ex) {
            return null;
        }
    }

    public static JSONObject eventJson(Models.SyncEvent e) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", e.id);
        o.put("kind", e.kind);
        o.put("target", e.target == null ? "" : e.target);
        o.put("payload", e.payloadJson == null ? "{}" : e.payloadJson);
        o.put("created_at", e.createdAt);
        o.put("rev", e.rev);
        return o;
    }

    public static Models.SyncEvent parseEvent(JSONObject o) {
        if (o == null) return null;
        try {
            Models.SyncEvent e = new Models.SyncEvent();
            e.id = o.getString("id");
            e.kind = o.optString("kind", "");
            e.target = o.optString("target", "");
            e.payloadJson = o.optString("payload", "{}");
            e.createdAt = o.optLong("created_at", System.currentTimeMillis());
            e.rev = o.optLong("rev", 0);
            return e;
        } catch (Exception ex) { return null; }
    }

    public static JSONObject deviceJson(Models.Device d) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", d.id);
        o.put("name", d.name == null ? "" : d.name);
        o.put("model", d.model == null ? "" : d.model);
        o.put("pub_key", d.pubKey == null ? "" : d.pubKey);
        o.put("fingerprint", d.fingerprint == null ? "" : d.fingerprint);
        o.put("status", d.status);
        o.put("joined_at", d.joinedAt);
        o.put("last_seen", d.lastSeen);
        o.put("is_admin", d.isAdmin);
        o.put("avatar", d.avatar == null ? "" : d.avatar);
        o.put("profile_rev", d.profileRev);
        o.put("role", d.role == null || d.role.isEmpty() ? Models.ROLE_SELF : d.role);
        o.put("guest_perm", d.guestPerm == null || d.guestPerm.isEmpty() ? Models.GUEST_SELECTED : d.guestPerm);
        return o;
    }

    public static Models.Device parseDevice(JSONObject o) {
        if (o == null) return null;
        try {
            Models.Device d = new Models.Device();
            d.id = o.getString("id");
            d.name = o.optString("name", "设备");
            d.model = o.optString("model", "");
            d.pubKey = o.optString("pub_key", "");
            d.fingerprint = o.optString("fingerprint", "");
            d.status = o.optString("status", Models.DEV_ACTIVE);
            d.joinedAt = o.optLong("joined_at", 0);
            d.lastSeen = o.optLong("last_seen", 0);
            d.isAdmin = o.optInt("is_admin", 0);
            d.avatar = o.optString("avatar", "");
            d.profileRev = o.optLong("profile_rev", 0L);
            d.role = o.optString("role", Models.ROLE_SELF);
            d.guestPerm = o.optString("guest_perm", Models.GUEST_SELECTED);
            return d;
        } catch (Exception ex) { return null; }
    }

    public static JSONObject notebookJson(Models.Notebook n) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", n.id);
        o.put("name", n.name == null ? "随手记" : n.name);
        o.put("created_at", n.createdAt);
        o.put("deleted", n.deleted);
        return o;
    }

    public static Models.Notebook parseNotebook(JSONObject o) {
        if (o == null) return null;
        try {
            Models.Notebook n = new Models.Notebook();
            n.id = o.getString("id");
            n.name = o.optString("name", "随手记");
            n.createdAt = o.optLong("created_at", System.currentTimeMillis());
            n.deleted = o.optInt("deleted", 0);
            return n;
        } catch (Exception ex) { return null; }
    }

    public static JSONObject envelopeJson(Models.Envelope e) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", e.id);
        o.put("to", e.toDevice);
        o.put("from", e.fromDevice);
        o.put("kind", e.kind);
        o.put("cipher", e.cipher);
        o.put("created_at", e.createdAt);
        return o;
    }

    public static Models.Envelope parseEnvelope(JSONObject o) {
        if (o == null) return null;
        try {
            Models.Envelope e = new Models.Envelope();
            e.id = o.getString("id");
            e.toDevice = o.optString("to", "");
            e.fromDevice = o.optString("from", "");
            e.kind = o.optString("kind", "");
            e.cipher = o.optString("cipher", "");
            e.createdAt = o.optLong("created_at", 0);
            return e;
        } catch (Exception ex) { return null; }
    }

    private Payload() {}
}
