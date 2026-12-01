import Foundation

/// NAS / 云端服务器 HTTP(S) 同步客户端（与安卓 RelaySync.java 及 server/moment_server.py 100% 互通）
enum RelayClient {

    static func normalizeBaseUrl(_ raw: String) -> String {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty else { return "" }
        if !s.lowercased().hasPrefix("http://") && !s.lowercased().hasPrefix("https://") {
            s = "http://" + s
        }
        while s.hasSuffix("/") {
            s.removeLast()
        }
        return s
    }

    static func testConnection(rawUrl: String, token: String, completion: @escaping (Bool, String) -> Void) {
        let base = normalizeBaseUrl(rawUrl)
        guard !base.isEmpty, let url = URL(string: base + "/ping") else {
            DispatchQueue.main.async { completion(false, "请先填写有效的 NAS 或服务器地址") }
            return
        }
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalAndRemoteCacheData, timeoutInterval: 6.0)
        req.httpMethod = "GET"
        let cleanToken = token.trimmingCharacters(in: .whitespacesAndNewlines)
        if !cleanToken.isEmpty {
            req.setValue(cleanToken, forHTTPHeaderField: "X-Moment-Token")
        }

        let t0 = MomentPayload.nowMs()
        URLSession.shared.dataTask(with: req) { data, resp, err in
            if let err = err {
                DispatchQueue.main.async { completion(false, "✕ 无法连接：\(err.localizedDescription)") }
                return
            }
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            let ms = max(1, MomentPayload.nowMs() - t0)
            if code == 200 {
                DispatchQueue.main.async { completion(true, "✓ 连接成功（延迟 \(ms)ms）") }
            } else if code == 401 {
                DispatchQueue.main.async { completion(false, "✕ 访问口令不正确（HTTP 401）") }
            } else {
                let body = data.flatMap { String(data: $0, encoding: .utf8) } ?? ""
                DispatchQueue.main.async { completion(false, "✕ 服务器返回状态 \(code) \(body)") }
            }
        }.resume()
    }

    /// 执行一轮完整的 NAS / 服务器双向对齐。在后台队列调用。
    static func syncOnce() throws -> Bool {
        let prefs = MomentPrefs.shared
        let base = normalizeBaseUrl(prefs.relayUrl)
        guard prefs.relayEnabled, !base.isEmpty, let syncUrl = URL(string: base + "/sync") else {
            return false
        }
        let token = prefs.relayToken.trimmingCharacters(in: .whitespacesAndNewlines)
        let db = MomentDB.shared
        let store = MediaStore.shared
        SyncEngine.shared.ensureSelfInRoster()

        var cfg: [String: Any] = [
            "admin": prefs.adminId,
            "group": prefs.groupId,
            "epoch": prefs.epoch,
            "apikey": prefs.amapKey,
            "roster": db.devices(activeOnly: false).map { MomentPayload.deviceDict($0) }
        ]
        if prefs.isAdmin && !prefs.transferCode.isEmpty {
            cfg["transfer_hash"] = MomentCrypto.sha256Hex(prefs.transferCode)
        }

        let notebooksArr = db.allNotebooks().map { MomentPayload.notebookDict($0) }
        var localMedia = Set<String>()
        var entriesArr: [[String: Any]] = []
        for e in db.allForBackup() where e.state != MomentConst.PENDING {
            entriesArr.append(MomentPayload.entryDict(e))
            for a in e.allMediaAtts where !a.fileName.isEmpty {
                localMedia.insert(a.fileName)
            }
        }

        let reqObj: [String: Any] = [
            "group": prefs.groupId,
            "device_id": prefs.deviceId,
            "config": cfg,
            "notebooks": notebooksArr,
            "entries": entriesArr,
            "have": store.existingMediaFileNames(),
            "local_media": Array(localMedia)
        ]

        let reqBody = try JSONSerialization.data(withJSONObject: reqObj)
        let (code, respData) = try performRequest(url: syncUrl, method: "POST", token: token, body: reqBody, timeout: 25.0)

        if code == 403 {
            if let errObj = try? JSONSerialization.jsonObject(with: respData) as? [String: Any],
               (errObj["kicked"] as? Bool) == true {
                DispatchQueue.main.async {
                    prefs.paired = false
                }
                SyncEngine.shared.updateState("已被主手机移出同步组 · 本机记录完整保留")
            }
            return false
        }
        guard code == 200,
              let resp = try? JSONSerialization.jsonObject(with: respData) as? [String: Any] else {
            throw NSError(domain: "MomentRelay", code: code, userInfo: [NSLocalizedDescriptionKey: "HTTP \(code)"])
        }

        var changed = false

        if let rcfg = resp["config"] as? [String: Any] {
            let g = (rcfg["group"] as? String) ?? ""
            let adm = (rcfg["admin"] as? String) ?? ""
            let ep = MomentPayload.int64Val(rcfg["epoch"])
            let key = (rcfg["apikey"] as? String) ?? ""
            let th = (rcfg["transfer_hash"] as? String) ?? ""

            DispatchQueue.main.async {
                if !g.isEmpty && !prefs.hasAdmin { prefs.groupId = g }
                if !adm.isEmpty && !prefs.hasAdmin { prefs.adminId = adm }
                if ep > prefs.epoch { prefs.epoch = ep }
                if !key.isEmpty && !prefs.hasAmapKey { prefs.amapKey = key }
                if !th.isEmpty { prefs.adminTransferHash = th }
                prefs.paired = true
            }

            if let rRoster = rcfg["roster"] as? [[String: Any]] {
                for item in rRoster {
                    guard var d = MomentPayload.parseDevice(item) else { continue }
                    if d.id == prefs.deviceId {
                        if var me = db.device(d.id), (me.role != d.role || me.guestPerm != d.guestPerm) {
                            me.role = d.role
                            me.guestPerm = d.guestPerm
                            db.putDevice(me)
                            changed = true
                        }
                        continue
                    }
                    if let old = db.device(d.id) {
                        if old.name != d.name || old.avatar != d.avatar || old.status != d.status
                            || old.role != d.role || old.guestPerm != d.guestPerm || old.isAdmin != d.isAdmin {
                            changed = true
                        }
                        if old.profileRev > d.profileRev {
                            d.name = old.name
                            d.avatar = old.avatar
                            d.profileRev = old.profileRev
                        }
                    } else {
                        changed = true
                    }
                    db.putDevice(d)
                }
            }
        }

        if let rNbs = resp["notebooks"] as? [[String: Any]] {
            let curBooks = db.allNotebooks()
            for item in rNbs {
                guard let nb = MomentPayload.parseNotebook(item) else { continue }
                let same = curBooks.contains { $0.id == nb.id && $0.name == nb.name && $0.deleted == nb.deleted }
                if !same { changed = true }
                db.mergeNotebook(nb)
            }
        }

        if let rEns = resp["entries"] as? [[String: Any]] {
            for item in rEns {
                guard var e = MomentPayload.parseEntry(item) else { continue }
                let isMine = (e.deviceId == prefs.deviceId)
                if let local = db.entry(e.id) {
                    e.origin = isMine ? 0 : local.origin
                    e.createdAt = local.createdAt
                    e.publishedAt = local.publishedAt
                    e.tzId = local.tzId
                    e.notebookId = local.notebookId
                    e.deviceId = local.deviceId
                    e.text = local.text
                    e.lat = local.lat
                    e.lon = local.lon
                    e.accuracy = local.accuracy
                    if !local.address.isEmpty { e.address = local.address }
                    e.locationAt = local.locationAt
                    e.atts = local.atts
                } else {
                    e.origin = isMine ? 0 : 1
                }
                if db.mergeRemote(e) { changed = true }
            }
        }

        let myDev = db.device(prefs.deviceId)
        let amOwner = (myDev == nil || myDev!.isOwnerDevice)
        if !amOwner, let pg = resp["purge"] as? [String] {
            for id in pg where !id.isEmpty {
                if let cur = db.entry(id), cur.origin == 1 {
                    db.hardDelete(id)
                    MediaStore.shared.deleteUnusedFiles(cur, db: db)
                    changed = true
                }
            }
        }

        if let upArr = resp["upload_media"] as? [String] {
            for fn in upArr where !fn.isEmpty {
                let f = store.fileURL(fn)
                if FileManager.default.fileExists(atPath: f.path),
                   let mediaUrl = URL(string: base + "/media/" + fn),
                   let data = try? Data(contentsOf: f, options: .mappedIfSafe) {
                    _ = try? performRequest(url: mediaUrl, method: "POST", token: token, body: data, timeout: 90.0)
                }
            }
        }

        if let downArr = resp["download_media"] as? [String] {
            for fn in downArr where !fn.isEmpty {
                let dest = store.mediaDir.appendingPathComponent((fn as NSString).lastPathComponent)
                if !FileManager.default.fileExists(atPath: dest.path),
                   let mediaUrl = URL(string: base + "/media/" + fn),
                   let (mCode, mData) = try? performRequest(url: mediaUrl, method: "GET", token: token, body: nil, timeout: 90.0),
                   mCode == 200, !mData.isEmpty {
                    try? mData.write(to: dest, options: .atomic)
                    changed = true
                }
            }
        }

        let now = MomentPayload.nowMs()
        DispatchQueue.main.async {
            prefs.lastSyncAt = now
            if changed {
                SyncEngine.shared.dataChangedTick += 1
                BackupManager.triggerExternalMirrorIfEnabled()
            }
        }
        return changed
    }

    private static func performRequest(url: URL, method: String, token: String, body: Data?, timeout: TimeInterval) throws -> (Int, Data) {
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalAndRemoteCacheData, timeoutInterval: timeout)
        req.httpMethod = method
        if !token.isEmpty {
            req.setValue(token, forHTTPHeaderField: "X-Moment-Token")
        }
        if let b = body {
            req.httpBody = b
            req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        }
        let sem = DispatchSemaphore(value: 0)
        var outCode = 0
        var outData = Data()
        var outErr: Error?
        URLSession.shared.dataTask(with: req) { data, resp, err in
            outErr = err
            outCode = (resp as? HTTPURLResponse)?.statusCode ?? 0
            outData = data ?? Data()
            sem.signal()
        }.resume()
        _ = sem.wait(timeout: .now() + timeout + 5.0)
        if let e = outErr { throw e }
        return (outCode, outData)
    }
}
