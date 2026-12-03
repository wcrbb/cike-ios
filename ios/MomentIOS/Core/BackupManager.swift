import Foundation

/// 完整备份导出/导入（与安卓 Backup.java / LiveBackup.java 100% 互通）
/// + 1:1 增量实时外部文件夹自动备份（方案 1：发布/修改/暂弃箱/彻底删除实时同步，免手动导出）
enum BackupManager {
    static let FORMAT = "moment-backup"
    static let VERSION = 2
    static let LEGACY_AUTO_ZIP = "此刻-防掉签自动实时备份.zip"

    private static let mirrorQueue = DispatchQueue(label: "com.moment.livebackup", qos: .utility)
    private static let stateLock = NSLock()
    private static let ioLock = NSRecursiveLock()
    private static let scopedLock = NSLock()
    private static var mirrorPending = false
    private static var mirrorRunning = false
    private static var activeScopedURL: URL? = nil
    private static var activeScopedAccessed = false

    struct FolderDiskReport {
        let exists: Bool
        let entryCount: Int
        let mediaCount: Int
        let updatedAt: Int64
        let locationLabel: String
        let errorMsg: String
    }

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
        let prefs = MomentPrefs.shared
        return !prefs.externalFolderName.isEmpty && (prefs.externalBookmarkData != nil || !prefs.externalFolderPath.isEmpty)
    }

    static var currentLocationLabel: String {
        if isUsingCustomFolder {
            return "自定义目录：「\(MomentPrefs.shared.externalFolderName)」（卸载重装不丢）"
        }
        return "默认目录：文件 → 我的 iPhone → 此刻 → 实时自动备份"
    }

    private static func retainScopedFolder(_ url: URL) {
        scopedLock.lock()
        defer { scopedLock.unlock() }
        if let old = activeScopedURL, old.standardizedFileURL == url.standardizedFileURL {
            if !activeScopedAccessed {
                activeScopedAccessed = url.startAccessingSecurityScopedResource()
            }
            return
        }
        if let old = activeScopedURL, activeScopedAccessed {
            old.stopAccessingSecurityScopedResource()
        }
        activeScopedURL = url
        activeScopedAccessed = url.startAccessingSecurityScopedResource()
    }

    private static func releaseScopedFolder() {
        scopedLock.lock()
        defer { scopedLock.unlock() }
        if let old = activeScopedURL, activeScopedAccessed {
            old.stopAccessingSecurityScopedResource()
        }
        activeScopedURL = nil
        activeScopedAccessed = false
    }

    /// 解析当前生效的自定义外部目录 URL（优先复用会话期内已开启权限的 URL，其次解析安全书签或路径）
    private static func resolveCustomFolderURL() -> URL? {
        scopedLock.lock()
        if let live = activeScopedURL {
            scopedLock.unlock()
            return live
        }
        scopedLock.unlock()

        let prefs = MomentPrefs.shared
        if let bdata = prefs.externalBookmarkData {
            var stale = false
            if let folderURL = try? URL(resolvingBookmarkData: bdata, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) {
                retainScopedFolder(folderURL)
                if stale, let fresh = try? folderURL.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
                    if Thread.isMainThread {
                        prefs.externalBookmarkData = fresh
                    } else {
                        DispatchQueue.main.async { prefs.externalBookmarkData = fresh }
                    }
                }
                return folderURL
            }
        }
        if !prefs.externalFolderPath.isEmpty {
            let pathURL = URL(fileURLWithPath: prefs.externalFolderPath, isDirectory: true)
            retainScopedFolder(pathURL)
            return pathURL
        }
        return nil
    }

    private static func applyPrefsState(now: Int64, entryCount: Int, mediaCount: Int, errorMsg: String) {
        let apply = {
            let p = MomentPrefs.shared
            if now > 0 { p.lastExternalBackupAt = now }
            if entryCount >= 0 { p.lastExternalBackupCount = entryCount }
            if mediaCount >= 0 { p.lastExternalBackupMediaCount = mediaCount }
            p.lastExternalBackupError = errorMsg
        }
        if Thread.isMainThread {
            apply()
        } else {
            DispatchQueue.main.async(execute: apply)
        }
    }

    /// 兼容 iOS 26 外部文件夹与全能签沙盒的安全直写（规避 .atomic 隐藏临时文件改名被拒问题，并强制读盘核实）
    private static func writeDataVerified(_ data: Data, to fileURL: URL) throws {
        let fm = FileManager.default
        var coordError: NSError?
        var writeErr: Error?
        let coordinator = NSFileCoordinator(filePresenter: nil)
        coordinator.coordinate(writingItemAt: fileURL, options: .forReplacing, error: &coordError) { targetURL in
            do {
                try data.write(to: targetURL, options: [])
            } catch {
                if fm.fileExists(atPath: targetURL.path) {
                    try? fm.removeItem(at: targetURL)
                }
                if !fm.createFile(atPath: targetURL.path, contents: data) {
                    writeErr = error
                }
            }
        }
        if let err = writeErr ?? coordError {
            // 最后尝试一次无协调器直接写入
            try data.write(to: fileURL, options: [])
            _ = err
        }
        guard fm.fileExists(atPath: fileURL.path) else {
            throw NSError(domain: "MomentBackup", code: 21, userInfo: [NSLocalizedDescriptionKey: "系统未允许在该文件夹创建备份文件"])
        }
    }

    private static func formatReadableTime(_ ms: Int64) -> String {
        let df = DateFormatter()
        df.locale = Locale(identifier: "zh_CN")
        df.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return df.string(from: Date(timeIntervalSince1970: TimeInterval(ms) / 1000.0))
    }

    /// 一键开启实时自动备份，并当场同步写入 + 读盘核验
    @discardableResult
    static func enableDefaultMirror() -> (ok: Bool, message: String) {
        let prefs = MomentPrefs.shared
        prefs.autoExternalBackup = true
        return syncMirrorImmediately()
    }

    /// 立即同步执行一次实时备份并核验磁盘结果（供开关开启、手动点「立即同步」调用）
    @discardableResult
    static func syncMirrorImmediately() -> (ok: Bool, message: String) {
        let prefs = MomentPrefs.shared
        guard prefs.autoExternalBackup else {
            return (false, "实时自动备份尚未开启")
        }
        return performMirrorPass()
    }

    /// 绑定用户选择的外部 / iCloud 文件夹，当场实写校验成功才算绑定成功（绝不静默假成功）
    static func bindExternalFolder(_ folderURL: URL) -> (ok: Bool, message: String) {
        let docsRoot = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].standardizedFileURL
        let pickedStd = folderURL.standardizedFileURL

        // 如果用户选的就是默认备份目录本身，直接切回默认目录模式即可
        if pickedStd.path == defaultMirrorDirectory.standardizedFileURL.path || pickedStd.path == docsRoot.path {
            switchToDefaultFolder()
            return syncMirrorImmediately()
        }

        retainScopedFolder(folderURL)
        let bookmark = try? folderURL.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil)

        do {
            ioLock.lock()
            defer { ioLock.unlock() }
            let msg = try mirrorDirectoryNow(to: folderURL)
            // 同时保底更新一份默认目录
            let defDir = defaultMirrorDirectory
            try? FileManager.default.createDirectory(at: defDir, withIntermediateDirectories: true)
            _ = try? mirrorDirectoryNow(to: defDir, updatePrefs: false)

            let prefs = MomentPrefs.shared
            prefs.externalBookmarkData = bookmark
            prefs.externalFolderPath = folderURL.path
            prefs.externalFolderName = folderURL.lastPathComponent
            prefs.autoExternalBackup = true
            prefs.lastExternalBackupError = ""
            return (true, "✓ 已写入「\(folderURL.lastPathComponent)」· \(msg)")
        } catch {
            releaseScopedFolder()
            return (false, "无法写入所选文件夹：\(error.localizedDescription)")
        }
    }

    /// 切回默认目录并立即同步一份
    @discardableResult
    static func switchToDefaultFolder() -> (ok: Bool, message: String) {
        releaseScopedFolder()
        let prefs = MomentPrefs.shared
        prefs.externalBookmarkData = nil
        prefs.externalFolderPath = ""
        prefs.externalFolderName = ""
        prefs.lastExternalBackupError = ""
        prefs.autoExternalBackup = true
        return syncMirrorImmediately()
    }

    static func disableExternalMirror() {
        let prefs = MomentPrefs.shared
        prefs.autoExternalBackup = false
        prefs.lastExternalBackupError = ""
    }

    /// 现场读取当前备份文件夹里的 manifest.json 与 records.json，核实真实落盘状态
    static func inspectCurrentBackupFolder() -> FolderDiskReport {
        let fm = FileManager.default
        let prefs = MomentPrefs.shared
        let targetURL: URL
        if isUsingCustomFolder {
            if let custom = resolveCustomFolderURL() {
                targetURL = custom
            } else {
                return FolderDiskReport(
                    exists: false,
                    entryCount: 0,
                    mediaCount: 0,
                    updatedAt: 0,
                    locationLabel: currentLocationLabel,
                    errorMsg: "自定义文件夹授权已过期，请点「更换备份文件夹」重新选一次"
                )
            }
        } else {
            targetURL = defaultMirrorDirectory
        }

        let manifestURL = targetURL.appendingPathComponent("manifest.json")
        let recordsURL = targetURL.appendingPathComponent("records.json")
        guard fm.fileExists(atPath: manifestURL.path),
              fm.fileExists(atPath: recordsURL.path),
              let mData = try? Data(contentsOf: manifestURL),
              let manifest = try? JSONSerialization.jsonObject(with: mData) as? [String: Any] else {
            return FolderDiskReport(
                exists: false,
                entryCount: 0,
                mediaCount: 0,
                updatedAt: 0,
                locationLabel: currentLocationLabel,
                errorMsg: prefs.lastExternalBackupError
            )
        }

        let entries = MomentPayload.intVal(manifest["entries"])
        let mediaFiles = MomentPayload.intVal(manifest["media_files"])
        let updatedAt = MomentPayload.int64Val(manifest["updated_at"] ?? manifest["created_at"])
        return FolderDiskReport(
            exists: true,
            entryCount: entries,
            mediaCount: mediaFiles,
            updatedAt: updatedAt,
            locationLabel: currentLocationLabel,
            errorMsg: prefs.lastExternalBackupError
        )
    }

    @discardableResult
    private static func performMirrorPass() -> (ok: Bool, message: String) {
        ioLock.lock()
        defer { ioLock.unlock() }

        let fm = FileManager.default
        let defDir = defaultMirrorDirectory
        try? fm.createDirectory(at: defDir, withIntermediateDirectories: true)

        if isUsingCustomFolder {
            if let customURL = resolveCustomFolderURL() {
                do {
                    let msg = try mirrorDirectoryNow(to: customURL, updatePrefs: true)
                    _ = try? mirrorDirectoryNow(to: defDir, updatePrefs: false)
                    return (true, msg)
                } catch {
                    // 自定义目录写入失败时：绝不静默假装成功，如实记录原因，并自动保底写入内部默认目录防丢数据
                    let fallbackMsg = (try? mirrorDirectoryNow(to: defDir, updatePrefs: false)) ?? ""
                    let errStr = "自定义目录「\(MomentPrefs.shared.externalFolderName)」写入受阻（\(error.localizedDescription)），请点「更换备份文件夹」重新授权；已自动保底备份至默认目录"
                    applyPrefsState(now: MomentPayload.nowMs(), entryCount: -1, mediaCount: -1, errorMsg: errStr)
                    return (false, fallbackMsg.isEmpty ? errStr : errStr)
                }
            } else {
                _ = try? mirrorDirectoryNow(to: defDir, updatePrefs: false)
                let errStr = "自定义目录授权已失效，请点「更换备份文件夹」重新选一次；已自动保底备份至默认目录"
                applyPrefsState(now: MomentPayload.nowMs(), entryCount: -1, mediaCount: -1, errorMsg: errStr)
                return (false, errStr)
            }
        } else {
            do {
                let msg = try mirrorDirectoryNow(to: defDir, updatePrefs: true)
                return (true, msg)
            } catch {
                let errStr = "默认目录写入失败：\(error.localizedDescription)"
                applyPrefsState(now: 0, entryCount: -1, mediaCount: -1, errorMsg: errStr)
                return (false, errStr)
            }
        }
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
                _ = performMirrorPass()
            }
        }
    }

    @discardableResult
    static func mirrorDirectoryNow(to folderURL: URL, updatePrefs: Bool = true) throws -> String {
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

        // 0. 确保目标文件夹及 media/ 子目录存在
        try fm.createDirectory(at: folderURL, withIntermediateDirectories: true)
        let mediaDirURL = folderURL.appendingPathComponent("media", isDirectory: true)
        try fm.createDirectory(at: mediaDirURL, withIntermediateDirectories: true)

        // 1. 增量复制新增媒体原文件（已存在且大小一致的直接跳过，绝不重复拷贝大视频）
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
            try fm.copyItem(at: src, to: dst)
        }

        // 2. 严格 1:1 清理：在暂弃箱彻底删除/清空后，备份目录里的无用媒体文件同步彻底删除
        if let existingUrls = try? fm.contentsOfDirectory(at: mediaDirURL, includingPropertiesForKeys: nil) {
            for fileUrl in existingUrls {
                let fn = fileUrl.lastPathComponent
                if !neededMedia.contains(fn) {
                    try? fm.removeItem(at: fileUrl)
                }
            }
        }

        // 3. 安全直写并核实 records.json、manifest.json 与肉眼可见的中文状态文件
        let recordsData = try JSONSerialization.data(withJSONObject: records)
        let manifestData = try JSONSerialization.data(withJSONObject: manifest)
        try writeDataVerified(recordsData, to: folderURL.appendingPathComponent("records.json"))
        try writeDataVerified(manifestData, to: folderURL.appendingPathComponent("manifest.json"))

        let statusText = """
        【此刻 · 1:1 实时自动备份已生效】
        最新同步时间：\(formatReadableTime(now))
        备份设备名称：\(prefs.deviceName)
        实存记录总数：\(enArr.count) 条记录（含 \(nbArr.count) 个本子与修改历史）
        实存媒体文件：\(neededMedia.count) 个（位于同级 media 文件夹）

        提示：请保留本文件夹内的 manifest.json、records.json 与 media 文件夹。
        需要恢复时，打开「此刻 → 设置 → 数据备份 → 一键 1:1 还原」选择本文件夹即可完整恢复。
        """
        if let txtData = statusText.data(using: .utf8) {
            try? writeDataVerified(txtData, to: folderURL.appendingPathComponent("此刻-实时备份状态.txt"))
        }

        // 确保「文件 → 我的 iPhone → 此刻」根目录下始终有可见说明文件，防止 iOS 隐藏空根目录
        let docsRoot = fm.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let rootReadme = docsRoot.appendingPathComponent("此刻-备份目录说明.txt")
        if !fm.fileExists(atPath: rootReadme.path) {
            let rootNote = "「实时自动备份」子文件夹内存放着「此刻」App 的 1:1 实时备份数据。\n若担心全能签掉签卸载重装，建议在「此刻 → 设置 → 数据备份 → 更换备份文件夹」中选择 iCloud 云盘或「我的 iPhone」下的独立文件夹。\n"
            try? rootNote.data(using: .utf8)?.write(to: rootReadme)
        }

        // 若目录中遗留旧版单包备份文件，清理释放空间
        let legacyZip = folderURL.appendingPathComponent(LEGACY_AUTO_ZIP)
        if fm.fileExists(atPath: legacyZip.path) {
            try? fm.removeItem(at: legacyZip)
        }

        if updatePrefs {
            applyPrefsState(now: now, entryCount: enArr.count, mediaCount: neededMedia.count, errorMsg: "")
        }
        return "已实时同步 \(enArr.count) 条记录、\(neededMedia.count) 个媒体文件"
    }

    /// 从当前正在使用的实时备份目录直接 1:1 还原（优先自定义目录，否则默认目录）
    static func restoreFromBoundFolder() throws -> String {
        if isUsingCustomFolder, let folderURL = resolveCustomFolderURL() {
            if FileManager.default.fileExists(atPath: folderURL.appendingPathComponent("manifest.json").path) {
                return try restoreFromExternalFolder(folderURL)
            }
        }
        let defDir = defaultMirrorDirectory
        if FileManager.default.fileExists(atPath: defDir.appendingPathComponent("manifest.json").path) {
            return try restoreFromExternalFolder(defDir)
        }
        throw NSError(domain: "MomentBackup", code: 10, userInfo: [NSLocalizedDescriptionKey: "当前目录还没有备份文件，请先选择存有备份的外部文件夹还原"])
    }

    /// 从选定的实时备份目录 1:1 完整还原（同时兼容旧版 .zip 备份目录）
    static func restoreFromExternalFolder(_ folderURL: URL) throws -> String {
        scopedLock.lock()
        let isAlreadyRetained = (activeScopedURL?.standardizedFileURL == folderURL.standardizedFileURL && activeScopedAccessed)
        scopedLock.unlock()
        let accessed = isAlreadyRetained ? false : folderURL.startAccessingSecurityScopedResource()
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
