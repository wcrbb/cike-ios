import Foundation
import SQLite3

private let SQLITE_TRANSIENT_DESTRUCTOR = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

/// 本地 SQLite 数据库（与安卓端 Db.java v6 九张表 100% 对齐）
final class MomentDB {
    static let shared = MomentDB()

    private var db: OpaquePointer?
    private let lock = NSRecursiveLock()

    private init() {
        openDB()
        createSchema()
    }

    private func openDB() {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let url = dir.appendingPathComponent("moment.db")
        sqlite3_open_v2(url.path, &db, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX, nil)
    }

    private func exec(_ sql: String) {
        lock.lock()
        defer { lock.unlock() }
        sqlite3_exec(db, sql, nil, nil, nil)
    }

    private func createSchema() {
        exec("""
        CREATE TABLE IF NOT EXISTS notebooks (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            deleted INTEGER NOT NULL DEFAULT 0
        );
        CREATE TABLE IF NOT EXISTS entries (
            id TEXT PRIMARY KEY,
            notebook_id TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            tz_id TEXT,
            text TEXT,
            state TEXT NOT NULL,
            published_at INTEGER,
            pending_until INTEGER,
            lat REAL,
            lon REAL,
            accuracy REAL,
            address TEXT,
            location_at INTEGER,
            device_id TEXT,
            schema_version INTEGER NOT NULL DEFAULT 2,
            visibility TEXT NOT NULL DEFAULT 'private',
            shared_to TEXT NOT NULL DEFAULT '',
            rev INTEGER NOT NULL DEFAULT 0,
            last_op_at INTEGER NOT NULL DEFAULT 0,
            origin INTEGER NOT NULL DEFAULT 0,
            editable_to TEXT NOT NULL DEFAULT '',
            edit_all INTEGER NOT NULL DEFAULT 0,
            edited_by TEXT NOT NULL DEFAULT '',
            edited_at INTEGER NOT NULL DEFAULT 0,
            edit_log TEXT NOT NULL DEFAULT '[]',
            revisions_json TEXT NOT NULL DEFAULT '[]'
        );
        CREATE INDEX IF NOT EXISTS idx_entry_nb_time ON entries (notebook_id, created_at DESC);
        CREATE TABLE IF NOT EXISTS attachments (
            id TEXT PRIMARY KEY,
            entry_id TEXT NOT NULL,
            kind TEXT NOT NULL,
            path TEXT NOT NULL,
            mime TEXT,
            sha256 TEXT,
            pair_id TEXT,
            duration_ms INTEGER,
            size_bytes INTEGER,
            width INTEGER,
            height INTEGER,
            sort_order INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX IF NOT EXISTS idx_att_entry ON attachments (entry_id);
        CREATE TABLE IF NOT EXISTS devices (
            id TEXT PRIMARY KEY,
            name TEXT,
            model TEXT,
            pub_key TEXT,
            fingerprint TEXT,
            status TEXT NOT NULL DEFAULT 'ACTIVE',
            joined_at INTEGER,
            last_seen INTEGER,
            is_admin INTEGER NOT NULL DEFAULT 0,
            avatar TEXT NOT NULL DEFAULT '',
            profile_rev INTEGER NOT NULL DEFAULT 0,
            role TEXT NOT NULL DEFAULT 'self',
            guest_perm TEXT NOT NULL DEFAULT 'selected'
        );
        CREATE TABLE IF NOT EXISTS sync_events (
            id TEXT PRIMARY KEY,
            kind TEXT NOT NULL,
            target TEXT,
            payload_json TEXT,
            created_at INTEGER,
            rev INTEGER,
            delivered INTEGER NOT NULL DEFAULT 0
        );
        CREATE TABLE IF NOT EXISTS envelopes (
            id TEXT PRIMARY KEY,
            to_device TEXT NOT NULL,
            from_device TEXT,
            kind TEXT,
            cipher TEXT,
            created_at INTEGER
        );
        CREATE INDEX IF NOT EXISTS idx_env_to ON envelopes (to_device);
        CREATE TABLE IF NOT EXISTS config (
            k TEXT PRIMARY KEY,
            v TEXT
        );
        CREATE TABLE IF NOT EXISTS delivery (
            entry_id TEXT NOT NULL,
            device_id TEXT NOT NULL,
            at INTEGER NOT NULL,
            PRIMARY KEY(entry_id, device_id)
        );
        CREATE TABLE IF NOT EXISTS local_flags (
            entry_id TEXT PRIMARY KEY,
            pinned_at INTEGER NOT NULL DEFAULT 0
        );
        """)
        let now = MomentPayload.nowMs()
        exec("INSERT OR IGNORE INTO notebooks (id, name, created_at, deleted) VALUES ('\(MomentConst.DEFAULT_NOTEBOOK)', '随手记', \(now), 0);")
        // v2.2 → v2.3 平滑升级迁移（老库若已有列 SQLite 会安全忽略）
        exec("ALTER TABLE devices ADD COLUMN role TEXT NOT NULL DEFAULT 'self';")
        exec("ALTER TABLE devices ADD COLUMN guest_perm TEXT NOT NULL DEFAULT 'selected';")
    }

    // MARK: - Helpers
    private func bindText(_ stmt: OpaquePointer?, _ idx: Int32, _ val: String?) {
        if let v = val {
            sqlite3_bind_text(stmt, idx, v, -1, SQLITE_TRANSIENT_DESTRUCTOR)
        } else {
            sqlite3_bind_null(stmt, idx)
        }
    }

    private func colString(_ stmt: OpaquePointer?, _ idx: Int32) -> String {
        guard let c = sqlite3_column_text(stmt, idx) else { return "" }
        return String(cString: c)
    }

    // MARK: - Lamport Clock & Config
    func nextRev() -> Int64 {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        let sql = "SELECT MAX(m) FROM (SELECT MAX(rev) AS m FROM entries UNION ALL SELECT MAX(rev) AS m FROM sync_events)"
        var maxRev: Int64 = 0
        if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
            if sqlite3_step(stmt) == SQLITE_ROW {
                maxRev = sqlite3_column_int64(stmt, 0)
            }
        }
        sqlite3_finalize(stmt)
        return maxRev + 1
    }

    func cfg(_ key: String, default dft: String = "") -> String {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var out = dft
        if sqlite3_prepare_v2(db, "SELECT v FROM config WHERE k=? LIMIT 1", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, key)
            if sqlite3_step(stmt) == SQLITE_ROW {
                out = colString(stmt, 0)
            }
        }
        sqlite3_finalize(stmt)
        return out
    }

    func setCfg(_ key: String, _ val: String) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "INSERT OR REPLACE INTO config (k, v) VALUES (?, ?)", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, key)
            bindText(stmt, 2, val)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    // MARK: - Notebooks
    func notebooks() -> [NotebookItem] {
        lock.lock()
        defer { lock.unlock() }
        var list: [NotebookItem] = []
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT id, name, created_at, deleted FROM notebooks WHERE deleted=0 ORDER BY created_at ASC", -1, &stmt, nil) == SQLITE_OK {
            while sqlite3_step(stmt) == SQLITE_ROW {
                list.append(NotebookItem(
                    id: colString(stmt, 0),
                    name: colString(stmt, 1),
                    createdAt: sqlite3_column_int64(stmt, 2),
                    deleted: Int(sqlite3_column_int(stmt, 3))
                ))
            }
        }
        sqlite3_finalize(stmt)
        return list
    }

    func allNotebooks() -> [NotebookItem] {
        lock.lock()
        defer { lock.unlock() }
        var list: [NotebookItem] = []
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT id, name, created_at, deleted FROM notebooks ORDER BY created_at ASC", -1, &stmt, nil) == SQLITE_OK {
            while sqlite3_step(stmt) == SQLITE_ROW {
                list.append(NotebookItem(
                    id: colString(stmt, 0),
                    name: colString(stmt, 1),
                    createdAt: sqlite3_column_int64(stmt, 2),
                    deleted: Int(sqlite3_column_int(stmt, 3))
                ))
            }
        }
        sqlite3_finalize(stmt)
        return list
    }

    func mergeNotebook(_ n: NotebookItem) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "INSERT OR REPLACE INTO notebooks (id, name, created_at, deleted) VALUES (?, ?, ?, ?)", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, n.id)
            bindText(stmt, 2, n.name)
            sqlite3_bind_int64(stmt, 3, n.createdAt)
            sqlite3_bind_int(stmt, 4, Int32(n.deleted))
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func notebookName(_ id: String) -> String {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var res = "随手记"
        if sqlite3_prepare_v2(db, "SELECT name FROM notebooks WHERE id=? LIMIT 1", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, id)
            if sqlite3_step(stmt) == SQLITE_ROW {
                let s = colString(stmt, 0)
                if !s.isEmpty { res = s }
            }
        }
        sqlite3_finalize(stmt)
        return res
    }

    func addNotebook(_ n: NotebookItem) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "INSERT OR IGNORE INTO notebooks (id, name, created_at, deleted) VALUES (?, ?, ?, ?)", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, n.id)
            bindText(stmt, 2, n.name)
            sqlite3_bind_int64(stmt, 3, n.createdAt)
            sqlite3_bind_int(stmt, 4, Int32(n.deleted))
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func renameNotebook(_ id: String, _ name: String) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "UPDATE notebooks SET name=? WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, name)
            bindText(stmt, 2, id)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func deleteNotebook(_ id: String) {
        guard id != MomentConst.DEFAULT_NOTEBOOK else { return }
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "UPDATE notebooks SET deleted=1 WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, id)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    // MARK: - Entries & Attachments
    func hasEntry(_ id: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var exists = false
        if sqlite3_prepare_v2(db, "SELECT 1 FROM entries WHERE id=? LIMIT 1", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, id)
            exists = (sqlite3_step(stmt) == SQLITE_ROW)
        }
        sqlite3_finalize(stmt)
        return exists
    }

    func insertEntry(_ e: EntryItem) {
        lock.lock()
        defer { lock.unlock() }
        exec("BEGIN TRANSACTION")
        upsertEntryRow(e, replace: false)
        for a in e.atts { insertAttRow(entryId: e.id, a) }
        exec("COMMIT")
    }

    func saveEdit(_ e: EntryItem) {
        lock.lock()
        defer { lock.unlock() }
        exec("BEGIN TRANSACTION")
        execDeleteAtts(e.id)
        upsertEntryRow(e, replace: true)
        for a in e.atts { insertAttRow(entryId: e.id, a) }
        exec("COMMIT")
    }

    @discardableResult
    func mergeRemote(_ remote: EntryItem) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if let local = entry(remote.id) {
            let rRevs = remote.revisions.count
            let lRevs = local.revisions.count
            let sameContent = (rRevs == lRevs)
                && (remote.state == local.state)
                && (remote.visibility == local.visibility)
                && (remote.sharedTo == local.sharedTo)
                && (remote.editableTo == local.editableTo)
                && (remote.editAll == local.editAll)
            if sameContent { return false }
            if rRevs < lRevs { return false }
            if rRevs == lRevs && remote.lastOpAt < local.lastOpAt { return false }
        }
        var updated = remote
        updated.rev = nextRev()
        exec("BEGIN TRANSACTION")
        execDeleteAtts(updated.id)
        upsertEntryRow(updated, replace: true)
        for a in updated.atts { insertAttRow(entryId: updated.id, a) }
        exec("COMMIT")
        return true
    }

    private func execDeleteAtts(_ entryId: String) {
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "DELETE FROM attachments WHERE entry_id=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, entryId)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    private func upsertEntryRow(_ e: EntryItem, replace: Bool) {
        let verb = replace ? "INSERT OR REPLACE" : "INSERT OR IGNORE"
        let sql = """
        \(verb) INTO entries (
            id, notebook_id, created_at, tz_id, text, state, published_at, pending_until,
            lat, lon, accuracy, address, location_at, device_id, schema_version,
            visibility, shared_to, rev, last_op_at, origin,
            editable_to, edit_all, edited_by, edited_at, edit_log, revisions_json
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, e.id)
            bindText(stmt, 2, e.notebookId)
            sqlite3_bind_int64(stmt, 3, e.createdAt)
            bindText(stmt, 4, e.tzId)
            bindText(stmt, 5, e.text)
            bindText(stmt, 6, e.state)
            sqlite3_bind_int64(stmt, 7, e.publishedAt)
            sqlite3_bind_int64(stmt, 8, e.pendingUntil)
            if e.hasLocation, let la = e.lat, let lo = e.lon {
                sqlite3_bind_double(stmt, 9, la)
                sqlite3_bind_double(stmt, 10, lo)
            } else {
                sqlite3_bind_null(stmt, 9)
                sqlite3_bind_null(stmt, 10)
            }
            sqlite3_bind_double(stmt, 11, Double(e.accuracy))
            bindText(stmt, 12, e.address)
            sqlite3_bind_int64(stmt, 13, e.locationAt)
            bindText(stmt, 14, e.deviceId)
            sqlite3_bind_int(stmt, 15, Int32(e.schemaVersion))
            bindText(stmt, 16, e.visibility)
            bindText(stmt, 17, e.sharedTo)
            sqlite3_bind_int64(stmt, 18, e.rev)
            sqlite3_bind_int64(stmt, 19, e.lastOpAt)
            sqlite3_bind_int(stmt, 20, Int32(e.origin))
            bindText(stmt, 21, e.editableTo)
            sqlite3_bind_int(stmt, 22, e.editAll ? 1 : 0)
            bindText(stmt, 23, e.editedBy)
            sqlite3_bind_int64(stmt, 24, e.editedAt)
            bindText(stmt, 25, e.editLog)
            bindText(stmt, 26, MomentPayload.revisionsToJsonString(e.revisions))
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    private func insertAttRow(entryId: String, _ a: AttItem) {
        let sql = """
        INSERT OR REPLACE INTO attachments (
            id, entry_id, kind, path, mime, sha256, pair_id, duration_ms, size_bytes, width, height, sort_order
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, a.id)
            bindText(stmt, 2, entryId)
            bindText(stmt, 3, a.kind)
            bindText(stmt, 4, a.fileName)
            bindText(stmt, 5, a.mime)
            bindText(stmt, 6, a.sha256)
            bindText(stmt, 7, a.pairId)
            sqlite3_bind_int64(stmt, 8, a.durationMs)
            sqlite3_bind_int64(stmt, 9, a.sizeBytes)
            sqlite3_bind_int(stmt, 10, Int32(a.width))
            sqlite3_bind_int(stmt, 11, Int32(a.height))
            sqlite3_bind_int(stmt, 12, Int32(a.sortOrder))
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    private let entrySelectCols = """
        id, notebook_id, created_at, tz_id, text, state, published_at, pending_until,
        lat, lon, accuracy, address, location_at, device_id, schema_version,
        visibility, shared_to, rev, last_op_at, origin,
        editable_to, edit_all, edited_by, edited_at, edit_log, revisions_json
    """

    private func fillEntry(_ stmt: OpaquePointer?) -> EntryItem {
        var e = EntryItem()
        e.id = colString(stmt, 0)
        e.notebookId = colString(stmt, 1)
        e.createdAt = sqlite3_column_int64(stmt, 2)
        e.tzId = colString(stmt, 3)
        e.text = colString(stmt, 4)
        e.state = colString(stmt, 5)
        e.publishedAt = sqlite3_column_int64(stmt, 6)
        e.pendingUntil = sqlite3_column_int64(stmt, 7)
        if sqlite3_column_type(stmt, 8) != SQLITE_NULL && sqlite3_column_type(stmt, 9) != SQLITE_NULL {
            e.lat = sqlite3_column_double(stmt, 8)
            e.lon = sqlite3_column_double(stmt, 9)
        }
        e.accuracy = Float(sqlite3_column_double(stmt, 10))
        e.address = colString(stmt, 11)
        e.locationAt = sqlite3_column_int64(stmt, 12)
        e.deviceId = colString(stmt, 13)
        e.schemaVersion = Int(sqlite3_column_int(stmt, 14))
        let vis = colString(stmt, 15)
        e.visibility = vis.isEmpty ? MomentConst.VIS_PRIVATE : vis
        e.sharedTo = colString(stmt, 16)
        e.rev = sqlite3_column_int64(stmt, 17)
        e.lastOpAt = sqlite3_column_int64(stmt, 18)
        e.origin = Int(sqlite3_column_int(stmt, 19))
        e.editableTo = colString(stmt, 20)
        e.editAll = sqlite3_column_int(stmt, 21) != 0
        e.editedBy = colString(stmt, 22)
        e.editedAt = sqlite3_column_int64(stmt, 23)
        let elog = colString(stmt, 24)
        e.editLog = elog.isEmpty ? "[]" : elog
        let rjson = colString(stmt, 25)
        e.revisions = MomentPayload.parseRevisionsString(rjson, entryId: e.id)
        return e
    }

    private func loadAtts(_ entryId: String) -> [AttItem] {
        var list: [AttItem] = []
        var stmt: OpaquePointer?
        let sql = "SELECT id, entry_id, kind, path, mime, sha256, pair_id, duration_ms, size_bytes, width, height, sort_order FROM attachments WHERE entry_id=? ORDER BY sort_order ASC, rowid ASC"
        if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, entryId)
            while sqlite3_step(stmt) == SQLITE_ROW {
                var a = AttItem()
                a.id = colString(stmt, 0)
                a.entryId = colString(stmt, 1)
                a.kind = colString(stmt, 2)
                a.path = colString(stmt, 3)
                a.mime = colString(stmt, 4)
                a.sha256 = colString(stmt, 5)
                a.pairId = colString(stmt, 6)
                a.durationMs = sqlite3_column_int64(stmt, 7)
                a.sizeBytes = sqlite3_column_int64(stmt, 8)
                a.width = Int(sqlite3_column_int(stmt, 9))
                a.height = Int(sqlite3_column_int(stmt, 10))
                a.sortOrder = Int(sqlite3_column_int(stmt, 11))
                list.append(a)
            }
        }
        sqlite3_finalize(stmt)
        return list
    }

    func entry(_ id: String) -> EntryItem? {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var out: EntryItem?
        if sqlite3_prepare_v2(db, "SELECT \(entrySelectCols) FROM entries WHERE id=? LIMIT 1", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, id)
            if sqlite3_step(stmt) == SQLITE_ROW {
                var item = fillEntry(stmt)
                item.atts = loadAtts(item.id)
                out = item
            }
        }
        sqlite3_finalize(stmt)
        return out
    }

    func entries(notebookId: String, limit: Int = 500) -> [EntryItem] {
        lock.lock()
        defer { lock.unlock() }
        var list: [EntryItem] = []
        var stmt: OpaquePointer?
        let cols = entrySelectCols.split(separator: ",").map { "e." + $0.trimmingCharacters(in: .whitespacesAndNewlines) }.joined(separator: ", ")
        let sql = """
        SELECT \(cols) FROM entries e
        LEFT JOIN local_flags f ON f.entry_id = e.id
        WHERE e.notebook_id = ? AND e.state <> ?
        ORDER BY CASE WHEN f.pinned_at > 0 THEN 0 ELSE 1 END ASC, f.pinned_at ASC, e.created_at DESC
        LIMIT \(limit)
        """
        if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, notebookId)
            bindText(stmt, 2, MomentConst.DELETED)
            while sqlite3_step(stmt) == SQLITE_ROW {
                list.append(fillEntry(stmt))
            }
        }
        sqlite3_finalize(stmt)
        for i in list.indices {
            list[i].atts = loadAtts(list[i].id)
        }
        return list
    }

    func setState(_ id: String, state: String, publishedAt: Int64) {
        lock.lock()
        defer { lock.unlock() }
        let r = nextRev()
        let now = MomentPayload.nowMs()
        var stmt: OpaquePointer?
        if publishedAt > 0 {
            if sqlite3_prepare_v2(db, "UPDATE entries SET state=?, published_at=?, rev=?, last_op_at=? WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, 1, state)
                sqlite3_bind_int64(stmt, 2, publishedAt)
                sqlite3_bind_int64(stmt, 3, r)
                sqlite3_bind_int64(stmt, 4, now)
                bindText(stmt, 5, id)
                sqlite3_step(stmt)
            }
        } else {
            if sqlite3_prepare_v2(db, "UPDATE entries SET state=?, rev=?, last_op_at=? WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, 1, state)
                sqlite3_bind_int64(stmt, 2, r)
                sqlite3_bind_int64(stmt, 3, now)
                bindText(stmt, 4, id)
                sqlite3_step(stmt)
            }
        }
        sqlite3_finalize(stmt)
    }

    func setVisibility(_ id: String, visibility: String, sharedTo: String) {
        lock.lock()
        defer { lock.unlock() }
        let r = nextRev()
        let now = MomentPayload.nowMs()
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "UPDATE entries SET visibility=?, shared_to=?, rev=?, last_op_at=? WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, visibility)
            bindText(stmt, 2, sharedTo)
            sqlite3_bind_int64(stmt, 3, r)
            sqlite3_bind_int64(stmt, 4, now)
            bindText(stmt, 5, id)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func setEditPermission(_ id: String, editableTo: String, editAll: Bool) {
        lock.lock()
        defer { lock.unlock() }
        let r = nextRev()
        let now = MomentPayload.nowMs()
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "UPDATE entries SET editable_to=?, edit_all=?, rev=?, last_op_at=? WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, editableTo)
            sqlite3_bind_int(stmt, 2, editAll ? 1 : 0)
            sqlite3_bind_int64(stmt, 3, r)
            sqlite3_bind_int64(stmt, 4, now)
            bindText(stmt, 5, id)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func setAddress(_ id: String, address: String) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "UPDATE entries SET address=? WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, address)
            bindText(stmt, 2, id)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func needGeocode() -> [EntryItem] {
        lock.lock()
        defer { lock.unlock() }
        var list: [EntryItem] = []
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT \(entrySelectCols) FROM entries WHERE lat IS NOT NULL AND (address IS NULL OR address='') ORDER BY created_at DESC LIMIT 100", -1, &stmt, nil) == SQLITE_OK {
            while sqlite3_step(stmt) == SQLITE_ROW { list.append(fillEntry(stmt)) }
        }
        sqlite3_finalize(stmt)
        return list
    }

    func deletedOwnEntries() -> [EntryItem] {
        lock.lock()
        defer { lock.unlock() }
        var list: [EntryItem] = []
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT \(entrySelectCols) FROM entries WHERE state=? ORDER BY published_at DESC, created_at DESC LIMIT 200", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, MomentConst.DELETED)
            while sqlite3_step(stmt) == SQLITE_ROW { list.append(fillEntry(stmt)) }
        }
        sqlite3_finalize(stmt)
        for i in list.indices { list[i].atts = loadAtts(list[i].id) }
        return list
    }

    func trashCount() -> Int {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var count = 0
        if sqlite3_prepare_v2(db, "SELECT COUNT(*) FROM entries WHERE state=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, MomentConst.DELETED)
            if sqlite3_step(stmt) == SQLITE_ROW { count = Int(sqlite3_column_int(stmt, 0)) }
        }
        sqlite3_finalize(stmt)
        return count
    }

    func hardDelete(_ id: String) {
        lock.lock()
        defer { lock.unlock() }
        exec("BEGIN TRANSACTION")
        for tbl in [("attachments", "entry_id"), ("entries", "id"), ("local_flags", "entry_id")] {
            var stmt: OpaquePointer?
            if sqlite3_prepare_v2(db, "DELETE FROM \(tbl.0) WHERE \(tbl.1)=?", -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, 1, id)
                sqlite3_step(stmt)
            }
            sqlite3_finalize(stmt)
        }
        exec("COMMIT")
    }

    func mediaUsed(_ fileName: String) -> Bool {
        guard !fileName.isEmpty else { return false }
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var used = false
        if sqlite3_prepare_v2(db, "SELECT 1 FROM attachments WHERE path=? LIMIT 1", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, fileName)
            used = (sqlite3_step(stmt) == SQLITE_ROW)
        }
        sqlite3_finalize(stmt)
        if used { return true }
        if sqlite3_prepare_v2(db, "SELECT 1 FROM entries WHERE revisions_json LIKE ? LIMIT 1", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, "%\"\(fileName)\"%")
            used = (sqlite3_step(stmt) == SQLITE_ROW)
        }
        sqlite3_finalize(stmt)
        return used
    }

    func purgeSharedNotOwn(_ myDeviceId: String) {
        // v2.3 按用户定稿口径：设备被移除后，已有记录完整保留，绝不随移除清除
    }

    // MARK: - Pinning
    func pinnedMap() -> [String: Int64] {
        lock.lock()
        defer { lock.unlock() }
        var map: [String: Int64] = [:]
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT entry_id, pinned_at FROM local_flags WHERE pinned_at>0", -1, &stmt, nil) == SQLITE_OK {
            while sqlite3_step(stmt) == SQLITE_ROW {
                map[colString(stmt, 0)] = sqlite3_column_int64(stmt, 1)
            }
        }
        sqlite3_finalize(stmt)
        return map
    }

    func setPinned(_ id: String, on: Bool) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if on {
            if sqlite3_prepare_v2(db, "INSERT OR REPLACE INTO local_flags (entry_id, pinned_at) VALUES (?, ?)", -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, 1, id)
                sqlite3_bind_int64(stmt, 2, MomentPayload.nowMs())
                sqlite3_step(stmt)
            }
        } else {
            if sqlite3_prepare_v2(db, "DELETE FROM local_flags WHERE entry_id=?", -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, 1, id)
                sqlite3_step(stmt)
            }
        }
        sqlite3_finalize(stmt)
    }

    func clearAllPins() {
        lock.lock()
        defer { lock.unlock() }
        exec("DELETE FROM local_flags;")
    }

    func setPinnedAt(_ id: String, at: Int64) {
        guard at > 0 && hasEntry(id) else { return }
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "INSERT OR REPLACE INTO local_flags (entry_id, pinned_at) VALUES (?, ?)", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, id)
            sqlite3_bind_int64(stmt, 2, at)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    // MARK: - Sync & Backup Queries
    func markPendingEdit(_ id: String) {
        var arr = pendingEdits()
        if !arr.contains(id) {
            arr.append(id)
            if let d = try? JSONSerialization.data(withJSONObject: arr),
               let s = String(data: d, encoding: .utf8) {
                setCfg("pending_edits", s)
            }
        }
    }

    func clearPendingEdit(_ id: String) {
        let arr = pendingEdits().filter { $0 != id }
        if let d = try? JSONSerialization.data(withJSONObject: arr),
           let s = String(data: d, encoding: .utf8) {
            setCfg("pending_edits", s)
        }
    }

    private func pendingEdits() -> [String] {
        let raw = cfg("pending_edits", default: "[]")
        guard let d = raw.data(using: .utf8),
              let arr = try? JSONSerialization.jsonObject(with: d) as? [String] else {
            return []
        }
        return arr
    }

    func shareableFor(targetDeviceId: String, sinceRev: Int64, limit: Int = 300) -> [EntryItem] {
        lock.lock()
        defer { lock.unlock() }
        let target = device(targetDeviceId)
        let targetIsOwner = (target == nil || target!.isOwnerDevice)
        var out: [EntryItem] = []
        var included = Set<String>()
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT \(entrySelectCols) FROM entries WHERE state<>? AND rev>? ORDER BY rev ASC LIMIT \(limit)", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, MomentConst.PENDING)
            sqlite3_bind_int64(stmt, 2, sinceRev)
            while sqlite3_step(stmt) == SQLITE_ROW {
                let e = fillEntry(stmt)
                if targetIsOwner {
                    out.append(e)
                    included.insert(e.id)
                } else if e.state != MomentConst.DELETED && e.visibleToDevice(target, targetDeviceId: targetDeviceId) {
                    out.append(e)
                    included.insert(e.id)
                }
            }
        }
        sqlite3_finalize(stmt)
        for id in pendingEdits() where !included.contains(id) {
            if let e = entry(id), e.state == MomentConst.FINAL, (targetIsOwner || e.deviceId == targetDeviceId) {
                out.append(e)
                included.insert(id)
            }
        }
        for i in out.indices where out[i].atts.isEmpty {
            out[i].atts = loadAtts(out[i].id)
        }
        return out
    }

    func purgeIdsFor(targetDeviceId: String, sinceRev: Int64, limit: Int = 300) -> [String] {
        lock.lock()
        defer { lock.unlock() }
        let target = device(targetDeviceId)
        if target == nil || target!.isOwnerDevice { return [] }
        var out: [String] = []
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT \(entrySelectCols) FROM entries WHERE rev>? ORDER BY rev ASC LIMIT \(limit)", -1, &stmt, nil) == SQLITE_OK {
            sqlite3_bind_int64(stmt, 1, sinceRev)
            while sqlite3_step(stmt) == SQLITE_ROW {
                let e = fillEntry(stmt)
                if !e.visibleToDevice(target, targetDeviceId: targetDeviceId) || e.state == MomentConst.DELETED || e.state == MomentConst.PENDING {
                    out.append(e.id)
                }
            }
        }
        sqlite3_finalize(stmt)
        return out
    }

    func allForBackup() -> [EntryItem] {
        lock.lock()
        defer { lock.unlock() }
        var out: [EntryItem] = []
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT \(entrySelectCols) FROM entries ORDER BY created_at ASC", -1, &stmt, nil) == SQLITE_OK {
            while sqlite3_step(stmt) == SQLITE_ROW { out.append(fillEntry(stmt)) }
        }
        sqlite3_finalize(stmt)
        for i in out.indices { out[i].atts = loadAtts(out[i].id) }
        return out
    }

    func lastPublishedAt(notebookId: String) -> Int64 {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var res: Int64 = 0
        if sqlite3_prepare_v2(db, "SELECT MAX(created_at) FROM entries WHERE notebook_id=? AND state<>?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, notebookId)
            bindText(stmt, 2, MomentConst.DELETED)
            if sqlite3_step(stmt) == SQLITE_ROW { res = sqlite3_column_int64(stmt, 0) }
        }
        sqlite3_finalize(stmt)
        return res
    }

    func entryCount() -> Int {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var n = 0
        if sqlite3_prepare_v2(db, "SELECT COUNT(*) FROM entries WHERE state<>?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, MomentConst.DELETED)
            if sqlite3_step(stmt) == SQLITE_ROW { n = Int(sqlite3_column_int(stmt, 0)) }
        }
        sqlite3_finalize(stmt)
        return n
    }

    // MARK: - Devices, Deliveries, Events, Envelopes
    private let deviceSelectCols = "id, name, model, pub_key, fingerprint, status, joined_at, last_seen, is_admin, avatar, profile_rev, role, guest_perm"

    func devices(activeOnly: Bool) -> [DeviceItem] {
        lock.lock()
        defer { lock.unlock() }
        var list: [DeviceItem] = []
        var stmt: OpaquePointer?
        let sql = activeOnly
            ? "SELECT \(deviceSelectCols) FROM devices WHERE status='ACTIVE' ORDER BY joined_at ASC"
            : "SELECT \(deviceSelectCols) FROM devices ORDER BY joined_at ASC"
        if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
            while sqlite3_step(stmt) == SQLITE_ROW { list.append(fillDevice(stmt)) }
        }
        sqlite3_finalize(stmt)
        return list
    }

    func device(_ id: String) -> DeviceItem? {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var d: DeviceItem?
        if sqlite3_prepare_v2(db, "SELECT \(deviceSelectCols) FROM devices WHERE id=? LIMIT 1", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, id)
            if sqlite3_step(stmt) == SQLITE_ROW { d = fillDevice(stmt) }
        }
        sqlite3_finalize(stmt)
        return d
    }

    private func fillDevice(_ stmt: OpaquePointer?) -> DeviceItem {
        let r = colString(stmt, 11)
        let gp = colString(stmt, 12)
        return DeviceItem(
            id: colString(stmt, 0),
            name: colString(stmt, 1),
            model: colString(stmt, 2),
            pubKey: colString(stmt, 3),
            fingerprint: colString(stmt, 4),
            status: colString(stmt, 5),
            joinedAt: sqlite3_column_int64(stmt, 6),
            lastSeen: sqlite3_column_int64(stmt, 7),
            isAdmin: Int(sqlite3_column_int(stmt, 8)),
            avatar: colString(stmt, 9),
            profileRev: sqlite3_column_int64(stmt, 10),
            role: r.isEmpty ? MomentConst.ROLE_SELF : r,
            guestPerm: gp.isEmpty ? MomentConst.GUEST_SELECTED : gp
        )
    }

    func putDevice(_ d: DeviceItem) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        let sql = "INSERT OR REPLACE INTO devices (id, name, model, pub_key, fingerprint, status, joined_at, last_seen, is_admin, avatar, profile_rev, role, guest_perm) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
        if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, d.id)
            bindText(stmt, 2, d.name)
            bindText(stmt, 3, d.model)
            bindText(stmt, 4, d.pubKey)
            bindText(stmt, 5, d.fingerprint)
            bindText(stmt, 6, d.status)
            sqlite3_bind_int64(stmt, 7, d.joinedAt)
            sqlite3_bind_int64(stmt, 8, d.lastSeen)
            sqlite3_bind_int(stmt, 9, Int32(d.isAdmin))
            bindText(stmt, 10, d.avatar)
            sqlite3_bind_int64(stmt, 11, d.profileRev)
            bindText(stmt, 12, d.role.isEmpty ? MomentConst.ROLE_SELF : d.role)
            bindText(stmt, 13, d.guestPerm.isEmpty ? MomentConst.GUEST_SELECTED : d.guestPerm)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func touchDevice(_ id: String, at: Int64) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "UPDATE devices SET last_seen=? WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
            sqlite3_bind_int64(stmt, 1, at)
            bindText(stmt, 2, id)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func removeDevice(_ id: String) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "UPDATE devices SET status=? WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, MomentConst.DEV_REMOVED)
            bindText(stmt, 2, id)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func markDelivered(entryId: String, deviceId: String, at: Int64) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "INSERT OR REPLACE INTO delivery (entry_id, device_id, at) VALUES (?, ?, ?)", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, entryId)
            bindText(stmt, 2, deviceId)
            sqlite3_bind_int64(stmt, 3, at)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func deliveries(entryId: String) -> [DeliveryItem] {
        lock.lock()
        defer { lock.unlock() }
        var list: [DeliveryItem] = []
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT entry_id, device_id, at FROM delivery WHERE entry_id=? ORDER BY at DESC", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, entryId)
            while sqlite3_step(stmt) == SQLITE_ROW {
                list.append(DeliveryItem(entryId: colString(stmt, 0), deviceId: colString(stmt, 1), at: sqlite3_column_int64(stmt, 2)))
            }
        }
        sqlite3_finalize(stmt)
        return list
    }

    func clearDelivered(entryId: String, deviceId: String) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "DELETE FROM delivery WHERE entry_id=? AND device_id=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, entryId)
            bindText(stmt, 2, deviceId)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func clearDeliveredEntry(_ entryId: String) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "DELETE FROM delivery WHERE entry_id=?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, entryId)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func addEvent(_ e: SyncEventItem) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "INSERT OR IGNORE INTO sync_events (id, kind, target, payload_json, created_at, rev, delivered) VALUES (?, ?, ?, ?, ?, ?, ?)", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, e.id)
            bindText(stmt, 2, e.kind)
            bindText(stmt, 3, e.target)
            bindText(stmt, 4, e.payloadJson)
            sqlite3_bind_int64(stmt, 5, e.createdAt)
            sqlite3_bind_int64(stmt, 6, e.rev)
            sqlite3_bind_int(stmt, 7, Int32(e.delivered))
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func eventsSince(_ sinceRev: Int64, limit: Int = 200) -> [SyncEventItem] {
        lock.lock()
        defer { lock.unlock() }
        var list: [SyncEventItem] = []
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT id, kind, target, payload_json, created_at, rev FROM sync_events WHERE rev>? ORDER BY rev ASC LIMIT \(limit)", -1, &stmt, nil) == SQLITE_OK {
            sqlite3_bind_int64(stmt, 1, sinceRev)
            while sqlite3_step(stmt) == SQLITE_ROW {
                list.append(SyncEventItem(
                    id: colString(stmt, 0),
                    kind: colString(stmt, 1),
                    target: colString(stmt, 2),
                    payloadJson: colString(stmt, 3),
                    createdAt: sqlite3_column_int64(stmt, 4),
                    rev: sqlite3_column_int64(stmt, 5)
                ))
            }
        }
        sqlite3_finalize(stmt)
        return list
    }

    func putEnvelope(_ e: EnvelopeItem) {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "INSERT OR IGNORE INTO envelopes (id, to_device, from_device, kind, cipher, created_at) VALUES (?, ?, ?, ?, ?, ?)", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, e.id)
            bindText(stmt, 2, e.toDevice)
            bindText(stmt, 3, e.fromDevice)
            bindText(stmt, 4, e.kind)
            bindText(stmt, 5, e.cipher)
            sqlite3_bind_int64(stmt, 6, e.createdAt)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func hasEnvelope(_ id: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        var exists = false
        if sqlite3_prepare_v2(db, "SELECT 1 FROM envelopes WHERE id=? LIMIT 1", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, id)
            exists = (sqlite3_step(stmt) == SQLITE_ROW)
        }
        sqlite3_finalize(stmt)
        return exists
    }

    func envelopesFor(_ deviceId: String, limit: Int = 60) -> [EnvelopeItem] {
        lock.lock()
        defer { lock.unlock() }
        var list: [EnvelopeItem] = []
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "SELECT id, to_device, from_device, kind, cipher, created_at FROM envelopes WHERE to_device=? ORDER BY created_at ASC LIMIT \(limit)", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, 1, deviceId)
            while sqlite3_step(stmt) == SQLITE_ROW {
                list.append(EnvelopeItem(
                    id: colString(stmt, 0),
                    toDevice: colString(stmt, 1),
                    fromDevice: colString(stmt, 2),
                    kind: colString(stmt, 3),
                    cipher: colString(stmt, 4),
                    createdAt: sqlite3_column_int64(stmt, 5)
                ))
            }
        }
        sqlite3_finalize(stmt)
        return list
    }

    func dropEnvelopes(_ ids: [String]) {
        lock.lock()
        defer { lock.unlock() }
        for id in ids {
            var stmt: OpaquePointer?
            if sqlite3_prepare_v2(db, "DELETE FROM envelopes WHERE id=?", -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, 1, id)
                sqlite3_step(stmt)
            }
            sqlite3_finalize(stmt)
        }
    }
}
