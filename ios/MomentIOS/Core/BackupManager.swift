import Foundation

/// 完整备份导出/导入（与安卓 Backup.java / LiveBackup.java 100% 互通）
/// + 1:1 增量实时外部文件夹自动备份（方案 1：发布/修改/暂弃箱/彻底删除实时同步，免手动导出）
enum BackupManager {
    static let FORMAT = "moment-backup"
    static let VERSION = 2
    static let LEGACY_AUTO_ZIP = "此刻-防掉签自动实时备份.zip"

    private static let mirrorQueue = DispatchQueue(label: "com.moment.livebackup", qos: .utility)
    private static let stateLock = NSLock()
    private static var mirrorPending = false
    private static var mirrorRunning = false

    // MARK: - 手动导出 / 导入单个 .zip 备份包
    static func exportZip(to destURL: URL) throws -> String {
        let db = MomentDB.shared
        let store = MediaStore.shared
        let prefs = MomentPrefs.shared

        let all = db.allForBackup()
        let nbs = db.allNotebooks()

        let nbArr: [[String: Any]] = nbs.map { MomentPayload.notebookDict($0) }

        var mediaNames = Set<String>()
        var enArr: [[String: Any]] = []
        for e in all where e.state != MomentConst.PENDING {
            enArr.append(MomentPayload.entryDict(e, includeOrigin: true))
            for a in e.allMediaAtts {
                let fn = a.fileName
                if !fn.isEmpty && FileManager.default.fileExists(atPath: store.fileURL(fn).path) {
                    mediaNames.insert(fn)
                }
            }
        }

        let pinArr: [[String: Any]] = db.pinnedMap().map { k, v in ["id": k, "at": v] }
        let profile: [String: Any] = [
            "name": prefs.deviceName,
            "avatar": prefs.avatar,
            "profile_rev": prefs.profileRev
        ]

        let records: [String: Any] = [
            "schema": VERSION,
            "notebooks": nbArr,
            "entries": enArr,
            "pinned": pinArr,
            "profile": profile
        ]

        let manifest: [String: Any] = [
            "format": FORMAT,
            "version": VERSION,
            "app": "此刻",
            "created_at": MomentPayload.nowMs(),
            "device_id": prefs.deviceId,
            "entries": enArr.count,
            "media_files": mediaNames.count,
            "schema_version": 2,
            "excludes": "pin,amap_key,identity,device_roster,transfer_code"
        ]

        var zipEntries: [ZipArchive.Entry] = []
        let manifestData = try JSONSerialization.data(withJSONObject: manifest)
        let recordsData = try JSONSerialization.data(withJSONObject: records)
        zipEntries.append(ZipArchive.Entry(name: "manifest.json", data: manifestData))
        zipEntries.append(ZipArchive.Entry(name: "records.json", data: recordsData))

        var checks: [String: String] = [:]
        for name in mediaNames.sorted() {
            let f = store.fileURL(name)
            if let data = try? Data(contentsOf: f) {
                checks[name] = MomentCrypto.sha256Hex(data)
                zipEntries.append(ZipArchive.Entry(name: "media/\(name)", data: data))
            }
        }
        let checksData = try JSONSerialization.data(withJSONObject: checks)
        zipEntries.append(ZipArchive.Entry(name: "checksums.json", data: checksData))

        try ZipArchive.createZip(entries: zipEntries, to: destURL)
        DispatchQueue.main.async {
            prefs.lastExportAt = MomentPayload.nowMs()
        }
        return "已导出 \(enArr.count) 条记录、\(mediaNames.count) 个原文件"
    }

    static func importZip(from sourceURL: URL) throws -> String {
        let files = try ZipArchive.extractZip(from: sourceURL)
        guard let manifestData = files["manifest.json"],
              let manifest = try? JSONSerialization.jsonObject(with: manifestData) as? [String: Any] else {
            throw NSError(domain: "MomentBackup", code: 1, userInfo: [NSLocalizedDescriptionKey: "不是「此刻」备份包（缺 manifest.json）"])
        }
        guard (manifest["format"] as? String) == FORMAT else {
            throw NSError(domain: "MomentBackup", code: 2, userInfo: [NSLocalizedDescriptionKey: "备份格式不匹配"])
        }
        if MomentPayload.intVal(manifest["version"]) > VERSION {
            throw NSError(domain: "MomentBackup", code: 3, userInfo: [NSLocalizedDescriptionKey: "备份包来自更新版本，请先升级 App"])
        }
        guard let recData = files["records.json"],
              let records = try? JSONSerialization.jsonObject(with: recData) as? [String: Any] else {
            throw NSError(domain: "MomentBackup", code: 4, userInfo: [NSLocalizedDescriptionKey: "备份包缺少 records.json"])
        }

        var checks: [String: String] = [:]
        if let chkData = files["checksums.json"],
           let parsed = try? JSONSerialization.jsonObject(with: chkData) as? [String: String] {
            checks = parsed
        }

        var mediaMap: [String: Data] = [:]
        for (path, data) in files where path.hasPrefix("media/") {
            let fn = (path as NSString).lastPathComponent
            guard !fn.isEmpty else { continue }
            if let expected = checks[fn], !expected.isEmpty {
                let actual = MomentCrypto.sha256Hex(data)
                if expected.lowercased() != actual.lowercased() {
                    throw NSError(domain: "MomentBackup", code: 5, userInfo: [NSLocalizedDescriptionKey: "文件校验失败：\(fn)"])
                }
            }
            mediaMap[fn] = data
        }

        let db = MomentDB.shared
        let store = MediaStore.shared

        if let nbs = records["notebooks"] as? [[String: Any]] {
            for o in nbs {
                if let nb = MomentPayload.parseNotebook(o) {
                    db.addNotebook(nb)
                }
            }
        }

        var added = 0
        if let ens = records["entries"] as? [[String: Any]] {
            for o in ens {
                guard var e = MomentPayload.parseEntry(o), !db.hasEntry(e.id) else { continue }
                for i in e.atts.indices {
                    let fn = e.atts[i].fileName
                    if let mdata = mediaMap[fn] {
                        let dest = store.mediaDir.appendingPathComponent(fn)
                        if !FileManager.default.fileExists(atPath: dest.path) {
                            try? mdata.write(to: dest, options: .atomic)
                        }
                        e.atts[i].path = fn
                    }
                }
                for rIdx in e.revisions.indices {
                    for aIdx in e.revisions[rIdx].atts.indices {
                        let fn = e.revisions[rIdx].atts[aIdx].fileName
                        if let mdata = mediaMap[fn] {
                            let dest = store.mediaDir.appendingPathComponent(fn)
                            if !FileManager.default.fileExists(atPath: dest.path) {
                                try? mdata.write(to: dest, options: .atomic)
                            }
                            e.revisions[rIdx].atts[aIdx].path = fn
                        }
                    }
                }
                db.insertEntry(e)
                added += 1
            }
        }

        if let pins = records["pinned"] as? [[String: Any]] {
            for p in pins {
                if let id = p["id"] as? String {
                    db.setPinnedAt(id, at: MomentPayload.int64Val(p["at"]))
                }
            }
        }

        if let prof = records["profile"] as? [String: Any] {
            let name = (prof["name"] as? String) ?? ""
            let avatar = (prof["avatar"] as? String) ?? ""
            DispatchQueue.main.async {
                let prefs = MomentPrefs.shared
                if !name.isEmpty { prefs.deviceName = name }
                if !avatar.isEmpty { prefs.avatar = avatar }
                if !name.isEmpty || !avatar.isEmpty { prefs.bumpProfileRev() }
            }
        }

        return "已导入 \(added) 条新记录、\(mediaMap.count) 个媒体文件（已有记录未覆盖）"
    }

    // MARK: - 1:1 增量实时备份目录（支持一键直开默认目录 + 可选外部/iCloud 目录防卸载）

    /// 默认实时备份目录（无需选择文件夹即可一键直开，在 iPhone「文件 → 我的 iPhone → 此刻 → 实时自动备份」可见）
    static var defaultMirrorDirectory: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return docs.appendingPathComponent("实时自动备份", isDirectory: true)
    }

    static var isUsingCustomFolder: Bool {
        MomentPrefs.shared.externalBookmarkData != nil && !MomentPrefs.shared.externalFolderName.isEmpty
    }

    static var currentLocationLabel: String {
        if isUsingCustomFolder {
            return "自定义目录：「\(MomentPrefs.shared.externalFolderName)」（卸载重装不丢）"
        }
        return "默认目录：文件 → 我的 iPhone → 此刻 → 实时自动备份"
    }

    /// 一键开启默认实时备份（无需弹窗选文件夹）
    static func enableDefaultMirror() {
        let prefs = MomentPrefs.shared
        prefs.autoExternalBackup = true
        triggerExternalMirrorIfEnabled()
    }

    /// 绑定用户选择的外部 / iCloud 文件夹，并自动开启实时备份
    static func bindExternalFolder(_ folderURL: URL) -> Bool {
        let accessed = folderURL.startAccessingSecurityScopedResource()
        defer { if accessed { folderURL.stopAccessingSecurityScopedResource() } }

        let fm = FileManager.default
        try? fm.createDirectory(at: folderURL, withIntermediateDirectories: true)

        if let bookmark = try? folderURL.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
            let prefs = MomentPrefs.shared
            prefs.externalBookmarkData = bookmark
            prefs.externalFolderName = folderURL.lastPathComponent
            prefs.autoExternalBackup = true
            triggerExternalMirrorIfEnabled()
            return true
        }
        // 若用户选在了 App 自身可见容器内（无需安全书签也可直接读写）
        if fm.isWritableFile(atPath: folderURL.path) {
            let prefs = MomentPrefs.shared
            prefs.externalBookmarkData = nil
            prefs.externalFolderName = ""
            prefs.autoExternalBackup = true
            triggerExternalMirrorIfEnabled()
            return true
        }
        return false
    }

    /// 切回默认目录
    static func switchToDefaultFolder() {
        let prefs = MomentPrefs.shared
        prefs.externalBookmarkData = nil
        prefs.externalFolderName = ""
        prefs.autoExternalBackup = true
        triggerExternalMirrorIfEnabled()
    }

    static func disableExternalMirror() {
        let prefs = MomentPrefs.shared
        prefs.autoExternalBackup = false
    }

    static func triggerExternalMirrorIfEnabled() {
        let prefs = MomentPrefs.shared
        guard prefs.autoExternalBackup else { return }

        stateLock.lock()
        mirrorPending = true
        if mirrorRunning {
            stateLock.unlock()
            return
        }
        mirrorRunning = true
        stateLock.unlock()

        mirrorQueue.async {
            while true {
                stateLock.lock()
                if !mirrorPending {
                    mirrorRunning = false
                    stateLock.unlock()
                    return
                }
                mirrorPending = false
                stateLock.unlock()

                guard MomentPrefs.shared.autoExternalBackup else { continue }

                if let bdata = MomentPrefs.shared.externalBookmarkData {
                    var stale = false
                    if let folderURL = try? URL(resolvingBookmarkData: bdata, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) {
                        if stale, let fresh = try? folderURL.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
                            DispatchQueue.main.async { MomentPrefs.shared.externalBookmarkData = fresh }
                        }
                        let accessed = folderURL.startAccessingSecurityScopedResource()
                        defer { if accessed { folderURL.stopAccessingSecurityScopedResource() } }
                        if (try? mirrorDirectoryNow(to: folderURL)) != nil {
                            continue
                        }
                    }
                }
                // 默认目录（或自定义目录失效时自动兜底）
                let defDir = defaultMirrorDirectory
                try? FileManager.default.createDirectory(at: defDir, withIntermediateDirectories: true)
                try? mirrorDirectoryNow(to: defDir)
            }
        }
    }

    @discardableResult
    static func mirrorDirectoryNow(to folderURL: URL) throws -> String {
        let fm = FileManager.default
        let db = MomentDB.shared
        let store = MediaStore.shared
        let prefs = MomentPrefs.shared

        let all = db.allForBackup()
        let nbs = db.allNotebooks()
        let nbArr: [[String: Any]] = nbs.map { MomentPayload.notebookDict($0) }

        var neededMedia = Set<String>()
        var enArr: [[String: Any]] = []
        for e in all where e.state != MomentConst.PENDING {
            enArr.append(MomentPayload.entryDict(e, includeOrigin: true))
            for a in e.allMediaAtts {
                let fn = a.fileName
                if !fn.isEmpty && fm.fileExists(atPath: store.fileURL(fn).path) {
                    neededMedia.insert(fn)
                }
            }
        }

        let pinArr: [[String: Any]] = db.pinnedMap().map { k, v in ["id": k, "at": v] }
        let profile: [String: Any] = [
            "name": prefs.deviceName,
            "avatar": prefs.avatar,
            "profile_rev": prefs.profileRev
        ]

        let records: [String: Any] = [
            "schema": VERSION,
            "notebooks": nbArr,
            "entries": enArr,
            "pinned": pinArr,
            "profile": profile
        ]

        let now = MomentPayload.nowMs()
        let manifest: [String: Any] = [
            "format": FORMAT,
            "mode": "live-mirror-v1",
            "version": VERSION,
            "app": "此刻",
            "created_at": now,
            "updated_at": now,
            "device_id": prefs.deviceId,
            "entries": enArr.count,
            "media_files": neededMedia.count,
            "schema_version": 2
        ]

        // 1. 确保 media/ 子目录存在
        let mediaDirURL = folderURL.appendingPathComponent("media", isDirectory: true)
        try fm.createDirectory(at: mediaDirURL, withIntermediateDirectories: true)

        // 2. 增量复制新增媒体原文件（已存在且大小一致的直接跳过，绝不重复拷贝大视频）
        for fn in neededMedia {
            let src = store.fileURL(fn)
            let dst = mediaDirURL.appendingPathComponent(fn)
            let srcSize = (try? fm.attributesOfItem(atPath: src.path)[.size] as? UInt64) ?? 0
            let dstSize = (try? fm.attributesOfItem(atPath: dst.path)[.size] as? UInt64) ?? 0
            if dstSize > 0 && dstSize == srcSize {
                continue
            }
            if fm.fileExists(atPath: dst.path) {
                try? fm.removeItem(at: dst)
            }
            try? fm.copyItem(at: src, to: dst)
        }

        // 3. 方案 1 严格 1:1 清理：在暂弃箱彻底删除/清空后，备份目录里的无用媒体文件也同步彻底删除
        if let existingUrls = try? fm.contentsOfDirectory(at: mediaDirURL, includingPropertiesForKeys: nil) {
            for fileUrl in existingUrls {
                let fn = fileUrl.lastPathComponent
                if !neededMedia.contains(fn) {
                    try? fm.removeItem(at: fileUrl)
                }
            }
        }

        // 4. 原子写入 records.json 与 manifest.json
        let recordsData = try JSONSerialization.data(withJSONObject: records)
        let manifestData = try JSONSerialization.data(withJSONObject: manifest)
        try recordsData.write(to: folderURL.appendingPathComponent("records.json"), options: .atomic)
        try manifestData.write(to: folderURL.appendingPathComponent("manifest.json"), options: .atomic)

        // 若目录中遗留旧版单包备份文件，清理释放空间
        let legacyZip = folderURL.appendingPathComponent(LEGACY_AUTO_ZIP)
        if fm.fileExists(atPath: legacyZip.path) {
            try? fm.removeItem(at: legacyZip)
        }

        DispatchQueue.main.async {
            prefs.lastExternalBackupAt = now
        }
        return "实时备份已同步（\(enArr.count) 条记录）"
    }

    /// 从当前正在使用的实时备份目录直接 1:1 还原（优先自定义目录，否则默认目录）
    static func restoreFromBoundFolder() throws -> String {
        if let bdata = MomentPrefs.shared.externalBookmarkData {
            var stale = false
            if let folderURL = try? URL(resolvingBookmarkData: bdata, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) {
                return try restoreFromExternalFolder(folderURL)
            }
        }
        let defDir = defaultMirrorDirectory
        if FileManager.default.fileExists(atPath: defDir.appendingPathComponent("manifest.json").path) {
            return try restoreFromExternalFolder(defDir)
        }
        throw NSError(domain: "MomentBackup", code: 10, userInfo: [NSLocalizedDescriptionKey: "当前默认目录还没有备份记录，请先选择备份所在的外部文件夹还原"])
    }

    /// 从选定的实时备份目录 1:1 完整还原（同时兼容旧版 .zip 备份目录）
    static func restoreFromExternalFolder(_ folderURL: URL) throws -> String {
        let accessed = folderURL.startAccessingSecurityScopedResource()
        defer { if accessed { folderURL.stopAccessingSecurityScopedResource() } }

        let fm = FileManager.default
        let manifestURL = folderURL.appendingPathComponent("manifest.json")
        let recordsURL = folderURL.appendingPathComponent("records.json")

        if fm.fileExists(atPath: manifestURL.path) && fm.fileExists(atPath: recordsURL.path) {
            let mData = try Data(contentsOf: manifestURL)
            guard let manifest = try? JSONSerialization.jsonObject(with: mData) as? [String: Any],
                  (manifest["format"] as? String) == FORMAT else {
                throw NSError(domain: "MomentBackup", code: 7, userInfo: [NSLocalizedDescriptionKey: "备份目录格式不匹配"])
            }
            let rData = try Data(contentsOf: recordsURL)
            guard let records = try? JSONSerialization.jsonObject(with: rData) as? [String: Any] else {
                throw NSError(domain: "MomentBackup", code: 8, userInfo: [NSLocalizedDescriptionKey: "无法读取 records.json"])
            }

            let db = MomentDB.shared
            let store = MediaStore.shared
            let prefs = MomentPrefs.shared

            // 1. 补齐缺失媒体原文件
            var restoredMedia = 0
            let mediaDirURL = folderURL.appendingPathComponent("media", isDirectory: true)
            if let files = try? fm.contentsOfDirectory(at: mediaDirURL, includingPropertiesForKeys: [.fileSizeKey]) {
                for src in files {
                    let fn = src.lastPathComponent
                    guard !fn.isEmpty else { continue }
                    let dst = store.mediaDir.appendingPathComponent(fn)
                    let srcSz = (try? fm.attributesOfItem(atPath: src.path)[.size] as? UInt64) ?? 0
                    let dstSz = (try? fm.attributesOfItem(atPath: dst.path)[.size] as? UInt64) ?? 0
                    if dstSz > 0 && (srcSz == 0 || dstSz == srcSz) { continue }
                    if fm.fileExists(atPath: dst.path) { try? fm.removeItem(at: dst) }
                    if (try? fm.copyItem(at: src, to: dst)) != nil {
                        restoredMedia += 1
                    }
                }
            }

            // 2. 1:1 对齐本子
            var backupBookIds = Set<String>()
            if let nbs = records["notebooks"] as? [[String: Any]] {
                for o in nbs {
                    if let nb = MomentPayload.parseNotebook(o) {
                        db.mergeNotebook(nb)
                        backupBookIds.insert(nb.id)
                    }
                }
            }
            for localNb in db.allNotebooks() where localNb.id != MomentConst.DEFAULT_NOTEBOOK && !backupBookIds.contains(localNb.id) {
                db.deleteNotebook(localNb.id)
            }
            if db.notebooks().isEmpty {
                DispatchQueue.main.async { prefs.notebookId = MomentConst.DEFAULT_NOTEBOOK }
            }

            // 3. 1:1 对齐全部记录（新增、修改、暂弃箱、以及已在备份中彻底删除的记录）
            var backupEntryIds = Set<String>()
            var restoredEntries = 0
            if let ens = records["entries"] as? [[String: Any]] {
                for o in ens {
                    guard var e = MomentPayload.parseEntry(o) else { continue }
                    if e.deviceId == prefs.deviceId { e.origin = 0 }
                    for i in e.atts.indices { e.atts[i].path = e.atts[i].fileName }
                    for r in e.revisions.indices {
                        for a in e.revisions[r].atts.indices {
                            e.revisions[r].atts[a].path = e.revisions[r].atts[a].fileName
                        }
                    }
                    if e.rev <= 0 { e.rev = db.nextRev() }
                    db.saveEdit(e)
                    backupEntryIds.insert(e.id)
                    restoredEntries += 1
                }
            }
            for local in db.allForBackup() where !backupEntryIds.contains(local.id) {
                db.hardDelete(local.id)
                store.deleteUnusedFiles(local, db: db)
            }

            // 4. 1:1 对齐置顶与本机资料
            db.clearAllPins()
            if let pins = records["pinned"] as? [[String: Any]] {
                for p in pins {
                    if let id = p["id"] as? String {
                        db.setPinnedAt(id, at: MomentPayload.int64Val(p["at"]))
                    }
                }
            }

            if let prof = records["profile"] as? [String: Any] {
                let name = (prof["name"] as? String) ?? ""
                let avatar = (prof["avatar"] as? String) ?? ""
                DispatchQueue.main.async {
                    if !name.isEmpty { prefs.deviceName = name }
                    if !avatar.isEmpty { prefs.avatar = avatar }
                    if !name.isEmpty || !avatar.isEmpty { prefs.bumpProfileRev() }
                }
            }

            return "已 1:1 完整还原 \(restoredEntries) 条记录" + (restoredMedia > 0 ? "（补回 \(restoredMedia) 个媒体文件）" : "")
        }

        // 兼容旧版目录里的单文件 .zip
        let legacyFile = folderURL.appendingPathComponent(LEGACY_AUTO_ZIP)
        if fm.fileExists(atPath: legacyFile.path) {
            return try importZip(from: legacyFile)
        }
        if let items = try? fm.contentsOfDirectory(at: folderURL, includingPropertiesForKeys: nil),
           let latestZip = items.filter({ $0.pathExtension.lowercased() == "zip" }).first {
            return try importZip(from: latestZip)
        }
        throw NSError(domain: "MomentBackup", code: 6, userInfo: [NSLocalizedDescriptionKey: "所选文件夹里没找到「此刻」实时备份"])
    }
}
