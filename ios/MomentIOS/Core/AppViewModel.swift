import SwiftUI
import UIKit
import Combine

enum AppRoute: Equatable {
    case timeline
    case editor(editingId: String?)
    case menu
    case profile
    case recycle
    case settings
    case subDevices
    case subAmap
    case subSync
    case subAppearance
    case subBackup
    case subPrivacy
    case about
}

struct ViewerContext: Identifiable {
    let id = UUID()
    let entry: EntryItem
    let att: AttItem
}

final class AppViewModel: ObservableObject {
    @Published var route: AppRoute = .timeline
    @Published var unlocked: Bool = false
    @Published var entries: [EntryItem] = []
    @Published var pinnedMap: [String: Int64] = [:]
    @Published var notebooks: [NotebookItem] = []
    @Published var devices: [DeviceItem] = []
    @Published var selectMode: Bool = false
    @Published var selectedIds: Set<String> = []
    @Published var toastMessage: String? = nil
    @Published var viewerContext: ViewerContext? = nil

    private var routeStack: [AppRoute] = []
    private var transientLeave = false
    private var transientAt: Int64 = 0
    private var toastWork: DispatchWorkItem?
    private var prefsCancellable: AnyCancellable?

    let prefs = MomentPrefs.shared
    let db = MomentDB.shared
    let store = MediaStore.shared
    let sync = SyncEngine.shared

    init() {
        unlocked = !prefs.isLockedEnabled
        prefsCancellable = prefs.objectWillChange.sink { [weak self] _ in
            DispatchQueue.main.async {
                self?.objectWillChange.send()
            }
        }
        reloadAll()
    }

    func reloadAll() {
        notebooks = db.notebooks()
        entries = db.entries(notebookId: prefs.notebookId)
        pinnedMap = db.pinnedMap()
        devices = db.devices(activeOnly: false)
    }

    var isMyDeviceOwner: Bool {
        guard let me = db.device(prefs.deviceId) else { return true }
        return me.isOwnerDevice
    }

    func navigate(_ target: AppRoute) {
        if target != route {
            routeStack.append(route)
            route = target
        }
        reloadAll()
    }

    func goBack() {
        AudioController.shared.stopPlay()
        if let prev = routeStack.popLast() {
            route = prev
        } else {
            route = .timeline
        }
        reloadAll()
    }

    func goTimelineReset() {
        AudioController.shared.stopPlay()
        routeStack.removeAll()
        route = .timeline
        reloadAll()
    }

    func markTransientLeave() {
        transientLeave = true
        transientAt = MomentPayload.nowMs()
    }

    func onSceneBackground() {
        AudioController.shared.stopPlay()
        BackupManager.triggerExternalMirrorIfEnabled()
        if prefs.isLockedEnabled {
            if transientLeave {
                transientAt = MomentPayload.nowMs()
            } else {
                unlocked = false
            }
        }
        transientLeave = false
    }

    func onSceneActive() {
        if prefs.isLockedEnabled {
            if transientAt > 0 && (MomentPayload.nowMs() - transientAt > 3 * 60 * 1000) {
                unlocked = false
            }
            transientAt = 0
        }
        sync.start()
        if prefs.autoSync {
            sync.now()
        }
        BackupManager.triggerExternalMirrorIfEnabled()
        GeoService.retryPendingGeocodes { [weak self] in
            self?.reloadAll()
        }
        reloadAll()
    }

    func showToast(_ msg: String) {
        toastWork?.cancel()
        withAnimation(.easeInOut(duration: 0.2)) {
            toastMessage = msg
        }
        let w = DispatchWorkItem { [weak self] in
            withAnimation(.easeInOut(duration: 0.2)) {
                self?.toastMessage = nil
            }
        }
        toastWork = w
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.3, execute: w)
    }

    // MARK: - 设备名字与头像查询
    func deviceName(_ id: String) -> String {
        if id.isEmpty { return "某台设备" }
        if id == prefs.deviceId { return prefs.deviceName }
        if let d = db.device(id), !d.name.isEmpty { return d.name }
        return "某台设备"
    }

    func deviceAvatar(_ id: String) -> String {
        if id.isEmpty { return "" }
        if id == prefs.deviceId { return prefs.avatar }
        return db.device(id)?.avatar ?? ""
    }

    func profileChanged() {
        sync.ensureSelfInRoster()
        sync.kick(manual: true)
        BackupManager.triggerExternalMirrorIfEnabled()
        reloadAll()
    }

    // MARK: - 主题切换
    func cycleTheme() {
        let next = MomentTheme.nextIndex(prefs.themeIndex)
        prefs.themeIndex = next
        MomentTheme.syncAppIcon(next)
        showToast("已切换到「\(MomentTheme.palette(next).name)」")
    }

    func resetTheme() {
        prefs.themeIndex = 0
        MomentTheme.syncAppIcon(0)
        showToast("已恢复 B 时间轴默认外观")
    }

    // MARK: - 发布与修改（原稿永久保留 + 下方展示最新修改）
    func publishNew(_ draft: DraftItem) {
        let now = MomentPayload.nowMs()
        var e = EntryItem()
        e.id = UUID().uuidString.lowercased()
        e.notebookId = prefs.notebookId
        e.createdAt = now
        e.publishedAt = now
        e.tzId = TimeZone.current.identifier
        e.deviceId = prefs.deviceId
        e.state = MomentConst.FINAL
        e.text = draft.text
        e.visibility = draft.visibility
        e.sharedTo = draft.sharedTo
        e.editableTo = draft.editableTo
        e.editAll = draft.editAll
        e.rev = db.nextRev()
        e.lastOpAt = now
        e.origin = 0

        var promoted = draft.atts
        for i in promoted.indices {
            promoted[i].entryId = e.id
            promoted[i].sortOrder = i
        }
        store.promoteList(&promoted)
        e.atts = promoted

        if draft.hasLocation {
            e.lat = draft.lat
            e.lon = draft.lon
            e.accuracy = draft.accuracy
            e.address = draft.address ?? ""
            e.locationAt = draft.locationAt
        }

        db.insertEntry(e)
        prefs.draftJson = ""
        goTimelineReset()
        GeoService.retryPendingGeocodes { [weak self] in self?.reloadAll() }
        sync.queueForAllRecipients(e)
        if prefs.autoSync { sync.kick(manual: false) }
        BackupManager.triggerExternalMirrorIfEnabled()
    }

    func canEditEntry(_ e: EntryItem) -> Bool {
        e.canEdit(myDeviceId: prefs.deviceId, isAuthorDevice: e.origin == 0 || isMyDeviceOwner)
    }

    func saveEdit(entryId: String, draft: DraftItem) {
        guard var e = db.entry(entryId) else {
            showToast("这条记录已不存在")
            return
        }
        let isAuthor = (e.origin == 0)
        let canActAsOwner = isAuthor || isMyDeviceOwner
        let me = prefs.deviceId
        guard e.canEdit(myDeviceId: me, isAuthorDevice: canActAsOwner) else {
            showToast("没有修改权限 · 需主手机或作者授权后才能修改")
            return
        }

        let now = MomentPayload.nowMs()
        var rev = RevisionItem()
        rev.id = UUID().uuidString.lowercased()
        rev.who = me
        rev.at = now
        rev.text = draft.text

        var promoted = draft.atts
        for i in promoted.indices {
            promoted[i].entryId = e.id
            promoted[i].sortOrder = i
        }
        store.promoteList(&promoted)
        rev.atts = promoted

        if draft.hasLocation {
            rev.lat = draft.lat
            rev.lon = draft.lon
            rev.accuracy = draft.accuracy
            rev.address = draft.address ?? ""
            rev.locationAt = draft.locationAt
        }

        // 原稿 e.text / e.atts / e.address 永远保留不动，仅追加 revision
        e.revisions.append(rev)
        e.rev = db.nextRev()
        e.lastOpAt = now
        e.editedBy = me
        e.editedAt = now
        e.editLog = MomentPayload.appendEditLog(e.editLog, who: me, at: now)

        db.saveEdit(e)
        if !isAuthor {
            db.markPendingEdit(e.id)
        }
        goTimelineReset()
        sync.kick(manual: true)
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast(isAuthor ? "已保存修改 · 原稿完整保留" : "已保存修改 · 原作者同步后全群更新")
    }

    // MARK: - 可见性与修改权限（收回仅自己可看时自动收回修改权限）
    func applyVisibility(entry: EntryItem, visibility: String, sharedTo: String) {
        guard entry.origin == 0 || isMyDeviceOwner else {
            showToast("只有本人设备可设置查看与修改权限")
            return
        }
        if visibility == MomentConst.VIS_PRIVATE {
            db.setVisibility(entry.id, visibility: MomentConst.VIS_PRIVATE, sharedTo: "")
            db.setEditPermission(entry.id, editableTo: "", editAll: false)
            sync.emitPurgeEntry(entry.id)
            db.clearDeliveredEntry(entry.id)
            reloadAll()
            sync.kick(manual: true)
            BackupManager.triggerExternalMirrorIfEnabled()
            showToast("已设为仅本人私密（外人一律不可看）")
            return
        }
        if visibility == MomentConst.VIS_OWNERS {
            db.setVisibility(entry.id, visibility: MomentConst.VIS_OWNERS, sharedTo: "")
            if let fresh = db.entry(entry.id) {
                sync.queueForAllRecipients(fresh)
            }
            reloadAll()
            sync.kick(manual: true)
            BackupManager.triggerExternalMirrorIfEnabled()
            showToast("已设为本人设备可看")
            return
        }
        if visibility == MomentConst.VIS_ALL {
            db.setVisibility(entry.id, visibility: MomentConst.VIS_ALL, sharedTo: "")
            if let fresh = db.entry(entry.id) {
                sync.queueForAllRecipients(fresh)
            }
            reloadAll()
            sync.kick(manual: true)
            BackupManager.triggerExternalMirrorIfEnabled()
            showToast("已共享给所有人全部可看")
            return
        }

        let oldSet = Set(entry.sharedTo.split(separator: ",").map(String.init))
        let nowSet = Set(sharedTo.split(separator: ",").map(String.init))
        db.setVisibility(entry.id, visibility: MomentConst.VIS_MEMBERS, sharedTo: sharedTo)

        // 移出可见名单的设备同步收回修改权限，且关闭全群可改
        let keptEdit = entry.editableTo.split(separator: ",").map(String.init).filter { nowSet.contains($0) }
        db.setEditPermission(entry.id, editableTo: keptEdit.joined(separator: ","), editAll: false)

        let fresh = db.entry(entry.id)
        var staleEnvs: [String] = []
        for d in db.devices(activeOnly: true) where d.id != prefs.deviceId {
            let had = oldSet.contains(d.id)
            let has = nowSet.contains(d.id)
            if has, let f = fresh { sync.queueEnvelope(f, targetId: d.id) }
            if !has {
                staleEnvs.append(SyncEngine.envelopeId(entryId: entry.id, targetId: d.id))
                db.clearDelivered(entryId: entry.id, deviceId: d.id)
            }
            if had != has {
                sync.emitEvent(kind: has ? MomentConst.EV_GRANT : MomentConst.EV_REVOKE, target: d.id, payload: ["entry": entry.id, "device": d.id])
            }
        }
        if !staleEnvs.isEmpty { db.dropEnvelopes(staleEnvs) }
        reloadAll()
        sync.kick(manual: true)
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast("权限已更新")
    }

    func setEditPermission(entry: EntryItem, editableTo: String, editAll: Bool) {
        guard entry.origin == 0 || isMyDeviceOwner else {
            showToast("只有本人设备能设置修改权限")
            return
        }
        db.setEditPermission(entry.id, editableTo: editableTo, editAll: editAll)
        reloadAll()
        sync.kick(manual: true)
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast("可修改权限已更新")
    }

    // MARK: - 置顶、删除与暂弃箱
    func togglePin(_ e: EntryItem) {
        let cur = (pinnedMap[e.id] ?? 0) > 0
        db.setPinned(e.id, on: !cur)
        reloadAll()
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast(cur ? "已取消置顶" : "已置顶到最上面")
    }

    func moveToTrash(_ e: EntryItem) {
        guard e.origin == 0 || isMyDeviceOwner else {
            showToast("外人设备只有查看权限，不能删除记录")
            return
        }
        db.setState(e.id, state: MomentConst.DELETED, publishedAt: MomentPayload.nowMs())
        sync.emitPurgeEntry(e.id)
        reloadAll()
        sync.kick(manual: true)
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast("已移到暂弃箱 · 可在暂弃箱恢复")
    }

    func batchPinSelected() {
        guard !selectedIds.isEmpty else {
            showToast("先勾几条记录")
            return
        }
        for id in selectedIds { db.setPinned(id, on: true) }
        let n = selectedIds.count
        selectMode = false
        selectedIds.removeAll()
        reloadAll()
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast("已批量置顶 \(n) 条")
    }

    func batchTrashSelected() {
        let ownerDev = isMyDeviceOwner
        var moved = 0
        for id in selectedIds {
            if let e = db.entry(id), (e.origin == 0 || ownerDev) {
                db.setState(id, state: MomentConst.DELETED, publishedAt: MomentPayload.nowMs())
                sync.emitPurgeEntry(id)
                moved += 1
            }
        }
        selectMode = false
        selectedIds.removeAll()
        reloadAll()
        sync.kick(manual: true)
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast(moved > 0 ? "已把 \(moved) 条移到暂弃箱" : "外人设备不能删除他人记录")
    }

    func restoreFromTrash(_ e: EntryItem) {
        guard e.origin == 0 || isMyDeviceOwner else { return }
        db.setState(e.id, state: MomentConst.FINAL, publishedAt: MomentPayload.nowMs())
        reloadAll()
        sync.kick(manual: true)
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast("已恢复，回到原来的时间位置")
    }

    func purgeEntryForever(_ e: EntryItem) {
        guard e.origin == 0 || isMyDeviceOwner else { return }
        db.hardDelete(e.id)
        store.deleteUnusedFiles(e, db: db)
        reloadAll()
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast("已彻底删除")
    }

    func purgeAllTrash() {
        let items = db.deletedOwnEntries()
        for e in items {
            db.hardDelete(e.id)
            store.deleteUnusedFiles(e, db: db)
        }
        reloadAll()
        BackupManager.triggerExternalMirrorIfEnabled()
        showToast("暂弃箱已清空")
    }

    // MARK: - 主手机与设备管理
    func claimAdmin() {
        let code = MomentPrefs.randomDigits(8)
        prefs.adminId = prefs.deviceId
        prefs.transferCode = code
        prefs.paired = true
        sync.ensureSelfInRoster()
        sync.emitEvent(kind: MomentConst.EV_CONFIG, payload: [
            "admin": prefs.deviceId,
            "transfer_hash": MomentCrypto.sha256Hex(code),
            "epoch": prefs.epoch
        ])
        sync.kick(manual: true)
        reloadAll()
        showToast("已设为主手机 · 请妥善记下恢复码")
    }

    func takeOverAdmin(inputCode: String) -> Bool {
        let trimmed = inputCode.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        guard !trimmed.isEmpty else { return false }
        let hash = MomentCrypto.sha256Hex(trimmed)
        let ok = !prefs.adminTransferHash.isEmpty ? (hash == prefs.adminTransferHash) : (trimmed == prefs.transferCode)
        if !ok {
            showToast("恢复码不正确")
            return false
        }
        prefs.adminId = prefs.deviceId
        prefs.transferCode = trimmed
        prefs.adminTransferHash = hash
        let ep = prefs.bumpEpoch()
        sync.ensureSelfInRoster()
        sync.emitEvent(kind: MomentConst.EV_CONFIG, payload: [
            "admin": prefs.deviceId,
            "transfer_hash": hash,
            "epoch": ep
        ])
        sync.kick(manual: true)
        reloadAll()
        showToast("已接管主手机身份")
        return true
    }

    func removeMemberDevice(_ deviceId: String) {
        db.removeDevice(deviceId)
        let ep = prefs.bumpEpoch()
        sync.emitEvent(kind: MomentConst.EV_REMOVE_DEVICE, payload: ["device": deviceId, "epoch": ep])
        sync.emitEvent(kind: MomentConst.EV_REKEY, payload: ["epoch": ep])
        sync.kick(manual: true)
        reloadAll()
        showToast("已移除设备 · 历史记录完整保留")
    }

    func updateDeviceRoleAndStatus(_ d: DeviceItem, status: String, role: String, guestPerm: String) {
        var updated = d
        updated.status = status
        updated.role = role
        updated.guestPerm = guestPerm
        db.putDevice(updated)
        db.setCfg("push_\(d.id)", "0")
        _ = prefs.bumpEpoch()
        sync.kick(manual: true)
        reloadAll()
    }
}
