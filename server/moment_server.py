#!/usr/bin/env python3
"""
「此刻」通用私有同步服务端（同时支持家用 NAS / Docker / 云服务器 ECS）
- 零第三方依赖：仅使用 Python 3 标准库（http.server + sqlite3 + hashlib + json）
- 支持多群隔离（按 group_id）与访问口令校验（MOMENT_TOKEN 环境变量或请求头）
- 自动持久化保存设备名册（含本人/外人角色）、本子分类、记录与历史修改版本、删除状态及原图/语音/视频文件
- 手机端只需在「此刻 → 设置 → 设备同步 → NAS / 服务器地址」填入 `IP:47833` 或 `http://域名:47833` 即可双向实时同步！
"""
import base64
import hashlib
import hmac
import json
import os
import sqlite3
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(os.environ.get("MOMENT_PORT", "47833"))
DATA_DIR = os.environ.get("MOMENT_DATA_DIR", os.path.join(os.path.dirname(os.path.abspath(__file__)), "data"))
SERVER_TOKEN = os.environ.get("MOMENT_TOKEN", "").strip()

MEDIA_DIR = os.path.join(DATA_DIR, "media")
DB_PATH = os.path.join(DATA_DIR, "relay.db")
os.makedirs(MEDIA_DIR, exist_ok=True)

db_lock = threading.RLock()


def get_db():
    conn = sqlite3.connect(DB_PATH, check_same_thread=False)
    conn.row_factory = sqlite3.Row
    return conn


CONN = get_db()
with db_lock:
    CONN.executescript("""
    CREATE TABLE IF NOT EXISTS devices (
        group_id TEXT NOT NULL,
        id TEXT NOT NULL,
        json TEXT NOT NULL,
        profile_rev INTEGER NOT NULL DEFAULT 0,
        status TEXT NOT NULL DEFAULT 'ACTIVE',
        updated_at INTEGER NOT NULL,
        PRIMARY KEY (group_id, id)
    );
    CREATE TABLE IF NOT EXISTS notebooks (
        group_id TEXT NOT NULL,
        id TEXT NOT NULL,
        json TEXT NOT NULL,
        updated_at INTEGER NOT NULL,
        PRIMARY KEY (group_id, id)
    );
    CREATE TABLE IF NOT EXISTS entries (
        group_id TEXT NOT NULL,
        id TEXT NOT NULL,
        author_id TEXT NOT NULL DEFAULT '',
        visibility TEXT NOT NULL DEFAULT 'owners',
        shared_to TEXT NOT NULL DEFAULT '',
        state TEXT NOT NULL DEFAULT 'FINAL',
        rev INTEGER NOT NULL DEFAULT 0,
        last_op_at INTEGER NOT NULL DEFAULT 0,
        json TEXT NOT NULL,
        seq INTEGER NOT NULL,
        PRIMARY KEY (group_id, id)
    );
    CREATE TABLE IF NOT EXISTS events (
        group_id TEXT NOT NULL,
        id TEXT NOT NULL,
        target TEXT NOT NULL DEFAULT '',
        json TEXT NOT NULL,
        seq INTEGER NOT NULL,
        PRIMARY KEY (group_id, id)
    );
    CREATE TABLE IF NOT EXISTS group_meta (
        group_id TEXT PRIMARY KEY,
        admin_id TEXT NOT NULL DEFAULT '',
        epoch INTEGER NOT NULL DEFAULT 1,
        apikey TEXT NOT NULL DEFAULT '',
        transfer_hash TEXT NOT NULL DEFAULT '',
        seq INTEGER NOT NULL DEFAULT 0
    );
    """)
    CONN.commit()


def next_seq(group_id: str) -> int:
    cur = CONN.execute("SELECT seq FROM group_meta WHERE group_id=?", (group_id,))
    row = cur.fetchone()
    if row is None:
        CONN.execute("INSERT INTO group_meta (group_id, seq) VALUES (?, 1)", (group_id,))
        return 1
    s = int(row["seq"]) + 1
    CONN.execute("UPDATE group_meta SET seq=? WHERE group_id=?", (s, group_id))
    return s


def entry_visible_to(entry_obj: dict, target_dev: dict, target_id: str) -> bool:
    role = (target_dev.get("role") or "self") if target_dev else "self"
    if role == "self":
        return True
    if entry_obj.get("device_id") == target_id:
        return True
    guest_perm = (target_dev.get("guest_perm") or "selected") if target_dev else "selected"
    vis = entry_obj.get("visibility") or "owners"
    if vis == "all":
        return True
    if guest_perm == "all" and vis != "private":
        return True
    if vis == "members":
        shared = [x.strip() for x in (entry_obj.get("shared_to") or "").split(",") if x.strip()]
        return target_id in shared
    return False


def collect_media_names(entry_obj: dict):
    names = set()
    for a in entry_obj.get("attachments") or []:
        p = os.path.basename(a.get("path") or "")
        if p:
            names.add(p)
    for r in entry_obj.get("revisions") or []:
        for a in r.get("attachments") or []:
            p = os.path.basename(a.get("path") or "")
            if p:
                names.add(p)
    return names


class RelayHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        print("[%s] %s" % (time.strftime("%Y-%m-%d %H:%M:%S"), fmt % args), flush=True)

    def _check_auth(self) -> bool:
        if not SERVER_TOKEN:
            return True
        got = (self.headers.get("X-Moment-Token") or "").strip()
        return hmac.compare_digest(got, SERVER_TOKEN)

    def _send_json(self, code: int, obj: dict):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _read_body(self) -> bytes:
        length = int(self.headers.get("Content-Length") or "0")
        return self.rfile.read(length) if length > 0 else b""

    def do_GET(self):
        if self.path.startswith("/ping"):
            if not self._check_auth():
                self._send_json(401, {"ok": False, "msg": "服务器访问口令不正确"})
                return
            self._send_json(200, {"ok": True, "service": "cike-moment-relay", "version": "2.3", "ts": int(time.time() * 1000)})
            return

        if self.path.startswith("/media/"):
            if not self._check_auth():
                self._send_json(401, {"ok": False, "msg": "unauthorized"})
                return
            fname = os.path.basename(self.path[len("/media/"):].split("?")[0])
            fpath = os.path.join(MEDIA_DIR, fname)
            if not fname or not os.path.isfile(fpath):
                self._send_json(404, {"ok": False, "msg": "not found"})
                return
            size = os.path.getsize(fpath)
            self.send_response(200)
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Content-Length", str(size))
            self.end_headers()
            with open(fpath, "rb") as f:
                while True:
                    buf = f.read(65536)
                    if not buf:
                        break
                    self.wfile.write(buf)
            return

        self._send_json(404, {"ok": False, "msg": "unknown endpoint"})

    def do_POST(self):
        if not self._check_auth():
            self._send_json(401, {"ok": False, "msg": "服务器访问口令不正确"})
            return

        if self.path.startswith("/media/"):
            fname = os.path.basename(self.path[len("/media/"):].split("?")[0])
            if not fname:
                self._send_json(400, {"ok": False, "msg": "bad filename"})
                return
            data = self._read_body()
            dest = os.path.join(MEDIA_DIR, fname)
            if not os.path.exists(dest):
                tmp = dest + ".tmp"
                with open(tmp, "wb") as f:
                    f.write(data)
                os.replace(tmp, dest)
            self._send_json(200, {"ok": True, "name": fname, "size": len(data)})
            return

        if self.path.startswith("/pair_host"):
            raw = self._read_body()
            req = json.loads(raw.decode("utf-8"))
            action = req.get("action") or ""
            with db_lock:
                if action == "register":
                    # 主手机在服务器上挂一个 3 分钟配对码，供不在同一 WiFi 的新设备远程配对
                    code = str(req.get("code") or "")
                    CONN.execute(
                        "CREATE TABLE IF NOT EXISTS pair_codes (code TEXT PRIMARY KEY, data TEXT NOT NULL, expires_at INTEGER NOT NULL)"
                    )
                    CONN.execute(
                        "INSERT OR REPLACE INTO pair_codes (code, data, expires_at) VALUES (?, ?, ?)",
                        (code, json.dumps(req, ensure_ascii=False), int(time.time() * 1000) + 180000),
                    )
                    CONN.commit()
                    self._send_json(200, {"ok": True})
                    return
                elif action == "claim":
                    code = str(req.get("code") or "")
                    CONN.execute(
                        "CREATE TABLE IF NOT EXISTS pair_codes (code TEXT PRIMARY KEY, data TEXT NOT NULL, expires_at INTEGER NOT NULL)"
                    )
                    row = CONN.execute("SELECT data, expires_at FROM pair_codes WHERE code=?", (code,)).fetchone()
                    if not row or int(row["expires_at"]) < int(time.time() * 1000):
                        self._send_json(404, {"ok": False, "msg": "配对码不存在或已过期"})
                        return
                    host_info = json.loads(row["data"])
                    # 登记新设备并返回群信息
                    group_id = host_info.get("group") or ""
                    dev = req.get("device") or {}
                    role = host_info.get("preset_role") or "self"
                    guest_perm = host_info.get("preset_guest_perm") or "selected"
                    dev["role"] = role
                    dev["guest_perm"] = guest_perm
                    dev["status"] = "ACTIVE"
                    now_ms = int(time.time() * 1000)
                    dev["joined_at"] = now_ms
                    dev["last_seen"] = now_ms
                    CONN.execute(
                        "INSERT OR REPLACE INTO devices (group_id, id, json, profile_rev, status, updated_at) VALUES (?, ?, ?, ?, 'ACTIVE', ?)",
                        (group_id, dev.get("id", ""), json.dumps(dev, ensure_ascii=False), int(dev.get("profile_rev") or 0), now_ms),
                    )
                    CONN.execute("DELETE FROM pair_codes WHERE code=?", (code,))
                    CONN.commit()
                    self._send_json(200, {
                        "ok": True,
                        "group": group_id,
                        "admin": host_info.get("admin") or "",
                        "epoch": host_info.get("epoch") or 1,
                        "apikey": host_info.get("apikey") or "",
                        "role": role,
                        "guest_perm": guest_perm,
                    })
                    return

        if self.path.startswith("/sync"):
            raw = self._read_body()
            req = json.loads(raw.decode("utf-8"))
            group_id = (req.get("group") or "").strip()
            device_id = (req.get("device_id") or "").strip()
            if not group_id or not device_id:
                self._send_json(400, {"ok": False, "msg": "missing group or device_id"})
                return

            now_ms = int(time.time() * 1000)
            with db_lock:
                # 检查该设备是否已被主手机移除
                dev_row = CONN.execute("SELECT json, status FROM devices WHERE group_id=? AND id=?", (group_id, device_id)).fetchone()
                if dev_row and dev_row["status"] == "REMOVED":
                    self._send_json(403, {"ok": False, "kicked": True, "msg": "该设备已被主手机移出同步组"})
                    return

                # 1. 更新群元数据
                cfg_in = req.get("config") or {}
                meta_row = CONN.execute("SELECT * FROM group_meta WHERE group_id=?", (group_id,)).fetchone()
                if meta_row is None:
                    CONN.execute(
                        "INSERT INTO group_meta (group_id, admin_id, epoch, apikey, transfer_hash, seq) VALUES (?, ?, ?, ?, ?, 0)",
                        (group_id, cfg_in.get("admin") or "", int(cfg_in.get("epoch") or 1), cfg_in.get("apikey") or "", cfg_in.get("transfer_hash") or ""),
                    )
                else:
                    admin_id = cfg_in.get("admin") or meta_row["admin_id"]
                    epoch = max(int(cfg_in.get("epoch") or 1), int(meta_row["epoch"]))
                    apikey = cfg_in.get("apikey") or meta_row["apikey"]
                    th = cfg_in.get("transfer_hash") or meta_row["transfer_hash"]
                    CONN.execute(
                        "UPDATE group_meta SET admin_id=?, epoch=?, apikey=?, transfer_hash=? WHERE group_id=?",
                        (admin_id, epoch, apikey, th, group_id),
                    )

                meta_row = CONN.execute("SELECT * FROM group_meta WHERE group_id=?", (group_id,)).fetchone()
                is_admin_sender = (meta_row["admin_id"] == device_id) or (not meta_row["admin_id"])

                # 2. 合并设备名册（主手机可修改别人 status/role/guest_perm；每台设备可更新自己的头像/昵称 profile_rev）
                for d in (cfg_in.get("roster") or []):
                    did = d.get("id") or ""
                    if not did:
                        continue
                    old_r = CONN.execute("SELECT json, profile_rev, status FROM devices WHERE group_id=? AND id=?", (group_id, did)).fetchone()
                    if old_r is None:
                        CONN.execute(
                            "INSERT INTO devices (group_id, id, json, profile_rev, status, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                            (group_id, did, json.dumps(d, ensure_ascii=False), int(d.get("profile_rev") or 0), d.get("status") or "ACTIVE", now_ms),
                        )
                    else:
                        old_obj = json.loads(old_r["json"])
                        merged = dict(old_obj)
                        if int(d.get("profile_rev") or 0) >= int(old_r["profile_rev"]):
                            merged["name"] = d.get("name") or old_obj.get("name", "")
                            merged["avatar"] = d.get("avatar") if d.get("avatar") is not None else old_obj.get("avatar", "")
                            merged["profile_rev"] = int(d.get("profile_rev") or 0)
                            merged["model"] = d.get("model") or old_obj.get("model", "")
                            merged["pub_key"] = d.get("pub_key") or old_obj.get("pub_key", "")
                            merged["fingerprint"] = d.get("fingerprint") or old_obj.get("fingerprint", "")
                        if is_admin_sender:
                            merged["status"] = d.get("status") or old_obj.get("status", "ACTIVE")
                            merged["role"] = d.get("role") or old_obj.get("role", "self")
                            merged["guest_perm"] = d.get("guest_perm") or old_obj.get("guest_perm", "selected")
                            merged["is_admin"] = int(d.get("is_admin") or 0)
                        merged["last_seen"] = max(int(d.get("last_seen") or 0), int(old_obj.get("last_seen") or 0))
                        if did == device_id:
                            merged["last_seen"] = now_ms
                        CONN.execute(
                            "UPDATE devices SET json=?, profile_rev=?, status=?, updated_at=? WHERE group_id=? AND id=?",
                            (json.dumps(merged, ensure_ascii=False), int(merged.get("profile_rev") or 0), merged.get("status") or "ACTIVE", now_ms, group_id, did),
                        )

                sender_row = CONN.execute("SELECT json FROM devices WHERE group_id=? AND id=?", (group_id, device_id)).fetchone()
                sender_dev = json.loads(sender_row["json"]) if sender_row else {"id": device_id, "role": "self"}
                sender_is_owner = (sender_dev.get("role") or "self") == "self"

                # 3. 合并本子（仅本人设备可新增/重命名/删除群本子）
                if sender_is_owner:
                    for nb in (req.get("notebooks") or []):
                        nid = nb.get("id") or ""
                        if nid:
                            CONN.execute(
                                "INSERT OR REPLACE INTO notebooks (group_id, id, json, updated_at) VALUES (?, ?, ?, ?)",
                                (group_id, nid, json.dumps(nb, ensure_ascii=False), now_ms),
                            )

                # 4. 合并记录（保留原稿不可篡改，按 rev 合并修改与状态）
                for e in (req.get("entries") or []):
                    eid = e.get("id") or ""
                    if not eid:
                        continue
                    cur_e = CONN.execute("SELECT json, rev, last_op_at, author_id FROM entries WHERE group_id=? AND id=?", (group_id, eid)).fetchone()
                    in_rev = int(e.get("rev") or 0)
                    in_op = int(e.get("last_op_at") or now_ms)
                    if cur_e is None:
                        seq = next_seq(group_id)
                        CONN.execute(
                            "INSERT INTO entries (group_id, id, author_id, visibility, shared_to, state, rev, last_op_at, json, seq) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                            (group_id, eid, e.get("device_id") or device_id, e.get("visibility") or "owners", e.get("shared_to") or "", e.get("state") or "FINAL", in_rev, in_op, json.dumps(e, ensure_ascii=False), seq),
                        )
                    else:
                        old_e = json.loads(cur_e["json"])
                        # 外人设备只能向已授权修改的记录追加 revisions，不能删除或改原稿
                        if not sender_is_owner and cur_e["author_id"] != device_id:
                            editable_ids = [x.strip() for x in (old_e.get("editable_to") or "").split(",") if x.strip()]
                            can_edit = bool(old_e.get("edit_all")) or (device_id in editable_ids)
                            if not can_edit:
                                continue
                            old_e["revisions"] = e.get("revisions") or old_e.get("revisions") or []
                            old_e["edited_by"] = e.get("edited_by") or old_e.get("edited_by") or ""
                            old_e["edited_at"] = e.get("edited_at") or old_e.get("edited_at") or 0
                            old_e["edit_log"] = e.get("edit_log") or old_e.get("edit_log") or "[]"
                            old_e["rev"] = max(in_rev, int(cur_e["rev"]) + 1)
                            old_e["last_op_at"] = now_ms
                            seq = next_seq(group_id)
                            CONN.execute(
                                "UPDATE entries SET rev=?, last_op_at=?, json=?, seq=? WHERE group_id=? AND id=?",
                                (old_e["rev"], now_ms, json.dumps(old_e, ensure_ascii=False), seq, group_id, eid),
                            )
                        elif in_rev > int(cur_e["rev"]) or (in_rev == int(cur_e["rev"]) and in_op > int(cur_e["last_op_at"])):
                            # 永远保护原稿 text / attachments / created_at 不被空覆盖
                            e["created_at"] = old_e.get("created_at", e.get("created_at"))
                            e["device_id"] = old_e.get("device_id", e.get("device_id"))
                            seq = next_seq(group_id)
                            CONN.execute(
                                "UPDATE entries SET visibility=?, shared_to=?, state=?, rev=?, last_op_at=?, json=?, seq=? WHERE group_id=? AND id=?",
                                (e.get("visibility") or "owners", e.get("shared_to") or "", e.get("state") or "FINAL", in_rev, in_op, json.dumps(e, ensure_ascii=False), seq, group_id, eid),
                            )

                # 5. 记录事件
                for ev in (req.get("events") or []):
                    ev_id = ev.get("id") or ""
                    if ev_id:
                        seq = next_seq(group_id)
                        CONN.execute(
                            "INSERT OR IGNORE INTO events (group_id, id, target, json, seq) VALUES (?, ?, ?, ?, ?)",
                            (group_id, ev_id, ev.get("target") or "", json.dumps(ev, ensure_ascii=False), seq),
                        )

                CONN.commit()

                # 6. 构造返回给请求方的数据（按请求方的本人/外人身份严格过滤！）
                have_media = set(req.get("have") or [])
                roster_out = [
                    json.loads(r["json"])
                    for r in CONN.execute("SELECT json FROM devices WHERE group_id=? AND status='ACTIVE'", (group_id,)).fetchall()
                ]
                notebooks_out = [
                    json.loads(r["json"])
                    for r in CONN.execute("SELECT json FROM notebooks WHERE group_id=?", (group_id,)).fetchall()
                ]

                entries_out = []
                purge_out = []
                need_download_media = []
                seen_media = set()

                for r in CONN.execute("SELECT id, json, state FROM entries WHERE group_id=? ORDER BY seq ASC", (group_id,)).fetchall():
                    e_obj = json.loads(r["json"])
                    if entry_visible_to(e_obj, sender_dev, device_id):
                        if (not sender_is_owner) and e_obj.get("state") == "DELETED":
                            purge_out.append(r["id"])
                        else:
                            entries_out.append(e_obj)
                            for m in collect_media_names(e_obj):
                                if m not in have_media and m not in seen_media and os.path.isfile(os.path.join(MEDIA_DIR, m)):
                                    seen_media.add(m)
                                    need_download_media.append(m)
                    else:
                        purge_out.append(r["id"])

                # 客户端上传缺失到服务器的媒体清单
                upload_needed = []
                for m in (req.get("local_media") or []):
                    fn = os.path.basename(m)
                    if fn and not os.path.isfile(os.path.join(MEDIA_DIR, fn)):
                        upload_needed.append(fn)

                meta_now = CONN.execute("SELECT * FROM group_meta WHERE group_id=?", (group_id,)).fetchone()
                resp = {
                    "ok": True,
                    "config": {
                        "group": group_id,
                        "admin": meta_now["admin_id"],
                        "epoch": meta_now["epoch"],
                        "apikey": meta_now["apikey"],
                        "transfer_hash": meta_now["transfer_hash"],
                        "roster": roster_out,
                    },
                    "notebooks": notebooks_out,
                    "entries": entries_out,
                    "purge": purge_out,
                    "download_media": need_download_media,
                    "upload_media": upload_needed,
                }
                self._send_json(200, resp)
                return

        self._send_json(404, {"ok": False, "msg": "unknown endpoint"})


def main():
    print("====================================================", flush=True)
    print("  此刻 (CiKe Moment) NAS / 云端同步服务已启动", flush=True)
    print("  监听端口: %d" % PORT, flush=True)
    print("  数据目录: %s" % DATA_DIR, flush=True)
    print("  口令保护: %s" % ("已开启" if SERVER_TOKEN else "未设置（局域网免口令）"), flush=True)
    print("====================================================", flush=True)
    server = ThreadingHTTPServer(("0.0.0.0", PORT), RelayHandler)
    server.serve_forever()


if __name__ == "__main__":
    main()
