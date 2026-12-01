import Foundation

enum MomentConst {
    static let PENDING = "PENDING"
    static let FINAL = "FINAL"
    static let DELETED = "DELETED"

    static let VIS_PRIVATE = "private"
    static let VIS_OWNERS = "owners"
    static let VIS_MEMBERS = "members"
    static let VIS_ALL = "all"

    static let ROLE_SELF = "self"
    static let ROLE_GUEST = "guest"
    static let GUEST_ALL = "all"
    static let GUEST_SELECTED = "selected"

    static let DEV_ACTIVE = "ACTIVE"
    static let DEV_REMOVED = "REMOVED"

    static let EV_GRANT = "GRANT"
    static let EV_REVOKE = "REVOKE"
    static let EV_REMOVE_DEVICE = "REMOVE_DEVICE"
    static let EV_REKEY = "REKEY"
    static let EV_CONFIG = "CONFIG"
    static let EV_PURGE_SHARED = "PURGE_SHARED"
    static let EV_PURGE_ENTRY = "PURGE_ENTRY"

    static let IMAGE = "IMAGE"
    static let VIDEO = "VIDEO"
    static let AUDIO = "AUDIO"
    static let LIVE_STILL = "LIVE_STILL"
    static let LIVE_VIDEO = "LIVE_VIDEO"

    static let MSG_HELLO = "hello"
    static let MSG_PAIR = "pair"
    static let MSG_PULL = "pull"
    static let MSG_PUSH = "push"
    static let MSG_MEDIA = "media"
    static let MSG_DONE = "done"

    static let DEFAULT_NOTEBOOK = "default"
}

struct NotebookItem: Identifiable, Equatable {
    var id: String
    var name: String
    var createdAt: Int64
    var deleted: Int = 0
}

struct AttItem: Identifiable, Equatable, Codable {
    var id: String = UUID().uuidString.lowercased()
    var entryId: String = ""
    var kind: String = MomentConst.IMAGE
    var path: String = ""
    var mime: String = ""
    var sha256: String = ""
    var pairId: String = ""
    var durationMs: Int64 = 0
    var sizeBytes: Int64 = 0
    var width: Int = 0
    var height: Int = 0
    var sortOrder: Int = 0

    var fileName: String {
        (path as NSString).lastPathComponent
    }
}

struct RevisionItem: Identifiable, Equatable {
    var id: String = UUID().uuidString.lowercased()
    var who: String = ""
    var at: Int64 = 0
    var text: String = ""
    var lat: Double? = nil
    var lon: Double? = nil
    var accuracy: Float = 0
    var address: String = ""
    var locationAt: Int64 = 0
    var atts: [AttItem] = []

    var hasLocation: Bool {
        if let la = lat, let lo = lon {
            return !la.isNaN && !lo.isNaN
        }
        return false
    }
}

struct EntryItem: Identifiable, Equatable {
    var id: String = UUID().uuidString.lowercased()
    var notebookId: String = MomentConst.DEFAULT_NOTEBOOK
    var text: String = ""
    var tzId: String = TimeZone.current.identifier
    var state: String = MomentConst.FINAL
    var address: String = ""
    var deviceId: String = ""
    var createdAt: Int64 = 0
    var publishedAt: Int64 = 0
    var pendingUntil: Int64 = 0
    var locationAt: Int64 = 0
    var lat: Double? = nil
    var lon: Double? = nil
    var accuracy: Float = 0
    var schemaVersion: Int = 2

    var visibility: String = MomentConst.VIS_OWNERS
    var sharedTo: String = ""
    var rev: Int64 = 0
    var lastOpAt: Int64 = 0
    var origin: Int = 0

    var editableTo: String = ""
    var editAll: Bool = false
    var editedBy: String = ""
    var editedAt: Int64 = 0
    var editLog: String = "[]"

    var atts: [AttItem] = []
    var revisions: [RevisionItem] = []

    var hasLocation: Bool {
        if let la = lat, let lo = lon {
            return !la.isNaN && !lo.isNaN
        }
        return false
    }

    var latestRevision: RevisionItem? {
        revisions.last
    }

    var allMediaAtts: [AttItem] {
        var result: [AttItem] = []
        var seen = Set<String>()
        for a in atts {
            result.append(a)
            if !a.fileName.isEmpty { seen.insert(a.fileName) }
        }
        for r in revisions {
            for a in r.atts {
                let key = a.fileName.isEmpty ? a.id : a.fileName
                if seen.contains(key) { continue }
                seen.insert(key)
                result.append(a)
            }
        }
        return result
    }

    func visibleToDevice(_ target: DeviceItem?, targetDeviceId: String) -> Bool {
        guard let t = target else { return true }
        if t.isOwnerDevice { return true }
        if !targetDeviceId.isEmpty && targetDeviceId == deviceId { return true }
        if visibility == MomentConst.VIS_ALL { return true }
        if t.guestPerm == MomentConst.GUEST_ALL && visibility != MomentConst.VIS_PRIVATE { return true }
        if visibility == MomentConst.VIS_MEMBERS {
            if sharedTo.isEmpty { return false }
            let items = sharedTo.split(separator: ",").map(String.init)
            return items.contains(targetDeviceId)
        }
        return false
    }

    func visibleTo(_ targetDeviceId: String) -> Bool {
        if visibility == MomentConst.VIS_ALL || visibility == MomentConst.VIS_OWNERS { return true }
        if visibility == MomentConst.VIS_MEMBERS {
            if sharedTo.isEmpty { return false }
            let items = sharedTo.split(separator: ",").map(String.init)
            return items.contains(targetDeviceId)
        }
        return false
    }

    func canEdit(myDeviceId: String, isAuthorDevice: Bool) -> Bool {
        if isAuthorDevice { return true }
        if editAll && (visibility == MomentConst.VIS_ALL || visibility == MomentConst.VIS_OWNERS) { return true }
        if editableTo.isEmpty { return false }
        let items = editableTo.split(separator: ",").map(String.init)
        return items.contains(myDeviceId)
    }

    var editCount: Int {
        if !revisions.isEmpty { return revisions.count }
        guard let data = editLog.data(using: .utf8),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return 0
        }
        return arr.count
    }
}

struct DeviceItem: Identifiable, Equatable {
    var id: String = ""
    var name: String = "设备"
    var model: String = ""
    var pubKey: String = ""
    var fingerprint: String = ""
    var status: String = MomentConst.DEV_ACTIVE
    var joinedAt: Int64 = 0
    var lastSeen: Int64 = 0
    var isAdmin: Int = 0
    var avatar: String = ""
    var profileRev: Int64 = 0
    var role: String = MomentConst.ROLE_SELF
    var guestPerm: String = MomentConst.GUEST_SELECTED

    var isOwnerDevice: Bool {
        role != MomentConst.ROLE_GUEST
    }
}

struct DeliveryItem: Identifiable, Equatable {
    var id: String { "\(entryId)|\(deviceId)" }
    var entryId: String
    var deviceId: String
    var at: Int64
}

struct SyncEventItem: Identifiable, Equatable {
    var id: String = UUID().uuidString.lowercased()
    var kind: String = ""
    var target: String = ""
    var payloadJson: String = "{}"
    var createdAt: Int64 = 0
    var rev: Int64 = 0
    var delivered: Int = 0
}

struct EnvelopeItem: Identifiable, Equatable {
    var id: String = ""
    var toDevice: String = ""
    var fromDevice: String = ""
    var kind: String = "ENTRY"
    var cipher: String = ""
    var createdAt: Int64 = 0
}

struct DraftItem {
    var text: String = ""
    var pendingText: String = ""
    var atts: [AttItem] = []
    var hasLocation: Bool = false
    var lat: Double? = nil
    var lon: Double? = nil
    var accuracy: Float = 0
    var address: String? = nil
    var locationAt: Int64 = 0
    var visibility: String = MomentConst.VIS_OWNERS
    var sharedTo: String = ""
    var editableTo: String = ""
    var editAll: Bool = false

    var isEmpty: Bool {
        RichText.strip(text).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && atts.isEmpty
    }
}

// MARK: - 跨平台同步与备份 JSON 序列化（与安卓 Payload.java / Backup.java 100% 互通）
enum MomentPayload {
    static func attDict(_ a: AttItem, keepFullPath: Bool = false) -> [String: Any] {
        [
            "id": a.id,
            "kind": a.kind,
            "path": keepFullPath ? a.path : a.fileName,
            "mime": a.mime,
            "sha256": a.sha256,
            "pair_id": a.pairId,
            "duration_ms": a.durationMs,
            "size_bytes": a.sizeBytes,
            "width": a.width,
            "height": a.height,
            "sort_order": a.sortOrder
        ]
    }

    static func parseAtt(_ d: [String: Any], entryId: String, defaultOrder: Int) -> AttItem {
        var a = AttItem()
        a.id = (d["id"] as? String) ?? UUID().uuidString.lowercased()
        a.entryId = entryId
        a.kind = (d["kind"] as? String) ?? MomentConst.IMAGE
        let rawPath = (d["path"] as? String) ?? ""
        a.path = (rawPath as NSString).lastPathComponent
        a.mime = (d["mime"] as? String) ?? ""
        a.sha256 = (d["sha256"] as? String) ?? ""
        a.pairId = (d["pair_id"] as? String) ?? ""
        a.durationMs = int64Val(d["duration_ms"])
        a.sizeBytes = int64Val(d["size_bytes"])
        a.width = intVal(d["width"])
        a.height = intVal(d["height"])
        a.sortOrder = d["sort_order"] != nil ? intVal(d["sort_order"]) : defaultOrder
        return a
    }

    static func revisionDict(_ r: RevisionItem) -> [String: Any] {
        var o: [String: Any] = [
            "id": r.id.isEmpty ? UUID().uuidString.lowercased() : r.id,
            "who": r.who,
            "at": r.at,
            "text": r.text,
            "accuracy": Double(r.accuracy),
            "address": r.address,
            "location_at": r.locationAt,
            "attachments": r.atts.map { attDict($0) }
        ]
        if r.hasLocation, let la = r.lat, let lo = r.lon {
            o["lat"] = la
            o["lon"] = lo
        }
        return o
    }

    static func parseRevision(_ d: [String: Any], entryId: String) -> RevisionItem {
        var r = RevisionItem()
        r.id = (d["id"] as? String) ?? UUID().uuidString.lowercased()
        r.who = (d["who"] as? String) ?? ""
        r.at = int64Val(d["at"])
        r.text = (d["text"] as? String) ?? ""
        if let la = doubleOpt(d["lat"]), let lo = doubleOpt(d["lon"]) {
            r.lat = la
            r.lon = lo
        }
        r.accuracy = Float(doubleOpt(d["accuracy"]) ?? 0)
        r.address = (d["address"] as? String) ?? ""
        r.locationAt = int64Val(d["location_at"])
        if let arr = d["attachments"] as? [[String: Any]] {
            r.atts = arr.enumerated().map { idx, item in parseAtt(item, entryId: entryId, defaultOrder: idx) }
        }
        return r
    }

    static func revisionsToJsonString(_ revs: [RevisionItem]) -> String {
        let arr = revs.map { revisionDict($0) }
        guard let data = try? JSONSerialization.data(withJSONObject: arr),
              let s = String(data: data, encoding: .utf8) else {
            return "[]"
        }
        return s
    }

    static func parseRevisionsString(_ json: String, entryId: String) -> [RevisionItem] {
        guard !json.isEmpty, json != "[]",
              let data = json.data(using: .utf8),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return []
        }
        return arr.map { parseRevision($0, entryId: entryId) }
    }

    static func entryDict(_ e: EntryItem, includeOrigin: Bool = false) -> [String: Any] {
        var o: [String: Any] = [
            "id": e.id,
            "notebook_id": e.notebookId,
            "created_at": e.createdAt,
            "tz_id": e.tzId,
            "text": e.text,
            "state": e.state,
            "published_at": e.publishedAt,
            "pending_until": e.pendingUntil,
            "accuracy": Double(e.accuracy),
            "address": e.address,
            "location_at": e.locationAt,
            "device_id": e.deviceId,
            "schema_version": e.schemaVersion,
            "visibility": e.visibility,
            "shared_to": e.sharedTo,
            "rev": e.rev,
            "last_op_at": e.lastOpAt,
            "editable_to": e.editableTo,
            "edit_all": e.editAll,
            "edited_by": e.editedBy,
            "edited_at": e.editedAt,
            "edit_log": e.editLog,
            "attachments": e.atts.map { attDict($0) },
            "revisions": e.revisions.map { revisionDict($0) }
        ]
        if includeOrigin {
            o["origin"] = e.origin
        }
        if e.hasLocation, let la = e.lat, let lo = e.lon {
            o["lat"] = la
            o["lon"] = lo
        }
        return o
    }

    static func parseEntry(_ d: [String: Any]) -> EntryItem? {
        guard let id = d["id"] as? String, !id.isEmpty else { return nil }
        var e = EntryItem()
        e.id = id
        e.notebookId = (d["notebook_id"] as? String) ?? MomentConst.DEFAULT_NOTEBOOK
        e.createdAt = int64Val(d["created_at"])
        e.tzId = (d["tz_id"] as? String) ?? ""
        e.text = (d["text"] as? String) ?? ""
        let st = (d["state"] as? String) ?? MomentConst.FINAL
        e.state = (st == MomentConst.PENDING) ? MomentConst.FINAL : st
        e.publishedAt = d["published_at"] != nil ? int64Val(d["published_at"]) : e.createdAt
        e.pendingUntil = int64Val(d["pending_until"])
        if let la = doubleOpt(d["lat"]), let lo = doubleOpt(d["lon"]) {
            e.lat = la
            e.lon = lo
        }
        e.accuracy = Float(doubleOpt(d["accuracy"]) ?? 0)
        e.address = (d["address"] as? String) ?? ""
        e.locationAt = int64Val(d["location_at"])
        e.deviceId = (d["device_id"] as? String) ?? ""
        e.schemaVersion = d["schema_version"] != nil ? intVal(d["schema_version"]) : 2
        e.visibility = (d["visibility"] as? String) ?? MomentConst.VIS_PRIVATE
        e.sharedTo = (d["shared_to"] as? String) ?? ""
        e.rev = int64Val(d["rev"])
        e.lastOpAt = d["last_op_at"] != nil ? int64Val(d["last_op_at"]) : nowMs()
        e.origin = intVal(d["origin"])
        e.editableTo = (d["editable_to"] as? String) ?? ""
        e.editAll = (d["edit_all"] as? Bool) ?? (intVal(d["edit_all"]) != 0)
        e.editedBy = (d["edited_by"] as? String) ?? ""
        e.editedAt = int64Val(d["edited_at"])
        e.editLog = (d["edit_log"] as? String) ?? "[]"
        if let arr = d["attachments"] as? [[String: Any]] {
            e.atts = arr.enumerated().map { idx, item in parseAtt(item, entryId: id, defaultOrder: idx) }
        }
        if let rarr = d["revisions"] as? [[String: Any]] {
            e.revisions = rarr.map { parseRevision($0, entryId: id) }
        }
        return e
    }

    static func eventDict(_ e: SyncEventItem) -> [String: Any] {
        [
            "id": e.id,
            "kind": e.kind,
            "target": e.target,
            "payload": e.payloadJson,
            "created_at": e.createdAt,
            "rev": e.rev
        ]
    }

    static func parseEvent(_ d: [String: Any]) -> SyncEventItem? {
        guard let id = d["id"] as? String, !id.isEmpty else { return nil }
        var e = SyncEventItem()
        e.id = id
        e.kind = (d["kind"] as? String) ?? ""
        e.target = (d["target"] as? String) ?? ""
        e.payloadJson = (d["payload"] as? String) ?? "{}"
        e.createdAt = d["created_at"] != nil ? int64Val(d["created_at"]) : nowMs()
        e.rev = int64Val(d["rev"])
        return e
    }

    static func notebookDict(_ n: NotebookItem) -> [String: Any] {
        [
            "id": n.id,
            "name": n.name,
            "created_at": n.createdAt,
            "deleted": n.deleted
        ]
    }

    static func parseNotebook(_ d: [String: Any]) -> NotebookItem? {
        guard let id = d["id"] as? String, !id.isEmpty else { return nil }
        return NotebookItem(
            id: id,
            name: (d["name"] as? String) ?? "随手记",
            createdAt: d["created_at"] != nil ? int64Val(d["created_at"]) : nowMs(),
            deleted: intVal(d["deleted"])
        )
    }

    static func deviceDict(_ d: DeviceItem) -> [String: Any] {
        [
            "id": d.id,
            "name": d.name,
            "model": d.model,
            "pub_key": d.pubKey,
            "fingerprint": d.fingerprint,
            "status": d.status,
            "joined_at": d.joinedAt,
            "last_seen": d.lastSeen,
            "is_admin": d.isAdmin,
            "avatar": d.avatar,
            "profile_rev": d.profileRev,
            "role": d.role,
            "guest_perm": d.guestPerm
        ]
    }

    static func parseDevice(_ d: [String: Any]) -> DeviceItem? {
        guard let id = d["id"] as? String, !id.isEmpty else { return nil }
        var dev = DeviceItem()
        dev.id = id
        dev.name = (d["name"] as? String) ?? "设备"
        dev.model = (d["model"] as? String) ?? ""
        dev.pubKey = (d["pub_key"] as? String) ?? ""
        dev.fingerprint = (d["fingerprint"] as? String) ?? ""
        dev.status = (d["status"] as? String) ?? MomentConst.DEV_ACTIVE
        dev.joinedAt = int64Val(d["joined_at"])
        dev.lastSeen = int64Val(d["last_seen"])
        dev.isAdmin = intVal(d["is_admin"])
        dev.avatar = (d["avatar"] as? String) ?? ""
        dev.profileRev = int64Val(d["profile_rev"])
        let rawRole = (d["role"] as? String) ?? MomentConst.ROLE_SELF
        dev.role = rawRole.isEmpty ? MomentConst.ROLE_SELF : rawRole
        let rawGp = (d["guest_perm"] as? String) ?? MomentConst.GUEST_SELECTED
        dev.guestPerm = rawGp.isEmpty ? MomentConst.GUEST_SELECTED : rawGp
        return dev
    }

    static func envelopeDict(_ e: EnvelopeItem) -> [String: Any] {
        [
            "id": e.id,
            "to": e.toDevice,
            "from": e.fromDevice,
            "kind": e.kind,
            "cipher": e.cipher,
            "created_at": e.createdAt
        ]
    }

    static func parseEnvelope(_ d: [String: Any]) -> EnvelopeItem? {
        guard let id = d["id"] as? String, !id.isEmpty else { return nil }
        var e = EnvelopeItem()
        e.id = id
        e.toDevice = (d["to"] as? String) ?? ""
        e.fromDevice = (d["from"] as? String) ?? ""
        e.kind = (d["kind"] as? String) ?? ""
        e.cipher = (d["cipher"] as? String) ?? ""
        e.createdAt = int64Val(d["created_at"])
        return e
    }

    static func appendEditLog(_ old: String, who: String, at: Int64) -> String {
        var arr: [[String: Any]] = []
        if let data = old.data(using: .utf8),
           let parsed = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] {
            arr = parsed
        }
        arr.append(["who": who, "at": at])
        if arr.count > 100 {
            arr = Array(arr.suffix(100))
        }
        guard let out = try? JSONSerialization.data(withJSONObject: arr),
              let s = String(data: out, encoding: .utf8) else {
            return "[]"
        }
        return s
    }

    static func nowMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }

    static func int64Val(_ v: Any?) -> Int64 {
        if let n = v as? Int64 { return n }
        if let n = v as? Int { return Int64(n) }
        if let n = v as? NSNumber { return n.int64Value }
        if let s = v as? String, let n = Int64(s) { return n }
        return 0
    }

    static func intVal(_ v: Any?) -> Int {
        if let n = v as? Int { return n }
        if let n = v as? Int64 { return Int(n) }
        if let n = v as? NSNumber { return n.intValue }
        if let s = v as? String, let n = Int(s) { return n }
        return 0
    }

    static func doubleOpt(_ v: Any?) -> Double? {
        if let n = v as? Double { return n }
        if let n = v as? Float { return Double(n) }
        if let n = v as? NSNumber { return n.doubleValue }
        if let s = v as? String, let n = Double(s) { return n }
        return nil
    }
}

// MARK: - 时间与位置展示格式化（与安卓 Fmt.java 完全一致）
enum MomentFmt {
    private static let cnLocale = Locale(identifier: "zh_CN")

    static func time(_ ms: Int64) -> String {
        let f = DateFormatter()
        f.locale = cnLocale
        f.dateFormat = "HH:mm"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000.0))
    }

    static func full(_ ms: Int64) -> String {
        let f = DateFormatter()
        f.locale = cnLocale
        f.dateFormat = "yyyy年M月d日 HH:mm"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000.0))
    }

    static func dayKey(_ ms: Int64) -> String {
        let f = DateFormatter()
        f.locale = cnLocale
        f.dateFormat = "yyyyMMdd"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000.0))
    }

    static func dayTitle(_ ms: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(ms) / 1000.0)
        let cal = Calendar.current
        let w = cal.component(.weekday, from: date)
        let weeks = ["", "星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"]
        let week = (w >= 1 && w <= 7) ? weeks[w] : ""
        let mdFmt = DateFormatter()
        mdFmt.locale = cnLocale
        mdFmt.dateFormat = "M月d日"
        let md = mdFmt.string(from: date)
        if cal.isDateInToday(date) { return "今天 · \(md) \(week)" }
        if cal.isDateInYesterday(date) { return "昨天 · \(md) \(week)" }
        return "\(md) \(week)"
    }

    static func ago(_ ms: Int64) -> String {
        if ms <= 0 { return "还没有发布过记录" }
        let diff = MomentPayload.nowMs() - ms
        if diff < 60_000 { return "刚刚发布过" }
        if diff < 3_600_000 { return "\(diff / 60_000) 分钟前发布过" }
        if diff < 86_400_000 { return "\(diff / 3_600_000) 小时前发布过" }
        if diff < 7 * 86_400_000 { return "\(diff / 86_400_000) 天前发布过" }
        return "上次发布于 \(full(ms))"
    }

    static func duration(_ ms: Int64) -> String {
        let s = max(0, ms) / 1000
        return String(format: "%d:%02d", s / 60, s % 60)
    }

    static func size(_ bytes: Int64) -> String {
        if bytes < 1024 { return "\(bytes) B" }
        if bytes < 1024 * 1024 { return String(format: "%.1f KB", Double(bytes) / 1024.0) }
        return String(format: "%.1f MB", Double(bytes) / 1048576.0)
    }

    static func location(_ e: EntryItem) -> String {
        guard e.hasLocation else { return "" }
        let trimmed = e.address.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "已记录位置 · 点一下命名" : trimmed
    }

    static func revisionLocation(_ r: RevisionItem) -> String {
        guard r.hasLocation else { return "" }
        let trimmed = r.address.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "已记录位置" : trimmed
    }
}
