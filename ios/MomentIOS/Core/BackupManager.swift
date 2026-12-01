import Foundation

/// 完整备份导出/导入（与安卓 Backup.java 100% 互通）+ 全能签防掉签「文件」App 外部目录自动双备份
enum BackupManager {
    static let FORMAT = "moment-backup"
    static let VERSION = 2
    static let AUTO_BACKUP_FILENAME = "此刻-防掉签自动实时备份.zip"

    static func exportZip(to destURL: URL) throws -> String {
        let db = MomentDB.shared
        let store = MediaStore.shared
        let prefs = MomentPrefs.shared

        let all = db.allForBackup()
        let nbs = db.notebooks()

        let nbArr: [[String: Any]] = nbs.map { n in
            [
                "id": n.id,
                "name": n.name,
                "created_at": n.createdAt,
                "deleted": n.deleted
            ]
        }

        var mediaNames = Set<String>()
        var enArr: [[String: Any]] = []
        for e in all {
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
            "entries": all.count,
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
        return "已导出 \(all.count) 条记录、\(mediaNames.count) 个原文件"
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

        // 校验全部媒体文件 SHA-256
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
                guard let id = o["id"] as? String else { continue }
                let nb = NotebookItem(
                    id: id,
                    name: (o["name"] as? String) ?? "未命名",
                    createdAt: MomentPayload.int64Val(o["created_at"]),
                    deleted: MomentPayload.intVal(o["deleted"])
                )
                db.addNotebook(nb)
            }
        }

        var added = 0
        if let ens = records["entries"] as? [[String: Any]] {
            for o in ens {
                guard var e = MomentPayload.parseEntry(o), !db.hasEntry(e.id) else { continue }
                // 写入原稿及所有历史修改版本的媒体原文件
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

    // MARK: - 全能签防掉签双保险：iPhone「文件」App 外部文件夹安全书签自动镜像
    static func bindExternalFolder(_ folderURL: URL) -> Bool {
        let accessed = folderURL.startAccessingSecurityScopedResource()
        defer { if accessed { folderURL.stopAccessingSecurityScopedResource() } }
        guard let bookmark = try? folderURL.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) else {
            return false
        }
        let prefs = MomentPrefs.shared
        prefs.externalBookmarkData = bookmark
        prefs.externalFolderName = folderURL.lastPathComponent
        prefs.autoExternalBackup = true
        triggerExternalMirrorIfEnabled()
        return true
    }

    static func triggerExternalMirrorIfEnabled() {
        let prefs = MomentPrefs.shared
        guard prefs.autoExternalBackup, let bdata = prefs.externalBookmarkData else { return }
        DispatchQueue.global(qos: .utility).async {
            var stale = false
            guard let folderURL = try? URL(resolvingBookmarkData: bdata, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) else {
                return
            }
            if stale, let fresh = try? folderURL.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
                DispatchQueue.main.async { prefs.externalBookmarkData = fresh }
            }
            let accessed = folderURL.startAccessingSecurityScopedResource()
            defer { if accessed { folderURL.stopAccessingSecurityScopedResource() } }
            let target = folderURL.appendingPathComponent(AUTO_BACKUP_FILENAME)
            if (try? exportZip(to: target)) != nil {
                DispatchQueue.main.async {
                    prefs.lastExternalBackupAt = MomentPayload.nowMs()
                }
            }
        }
    }

    static func restoreFromExternalFolder(_ folderURL: URL) throws -> String {
        let accessed = folderURL.startAccessingSecurityScopedResource()
        defer { if accessed { folderURL.stopAccessingSecurityScopedResource() } }
        let autoFile = folderURL.appendingPathComponent(AUTO_BACKUP_FILENAME)
        if FileManager.default.fileExists(atPath: autoFile.path) {
            return try importZip(from: autoFile)
        }
        // 若目录内有用户手动导出的最新 .zip 也支持自动找到恢复
        if let items = try? FileManager.default.contentsOfDirectory(at: folderURL, includingPropertiesForKeys: [.contentModificationDateKey]),
           let latestZip = items.filter({ $0.pathExtension.lowercased() == "zip" }).first {
            return try importZip(from: latestZip)
        }
        throw NSError(domain: "MomentBackup", code: 6, userInfo: [NSLocalizedDescriptionKey: "所选文件夹里没找到「此刻」备份文件"])
    }
}
