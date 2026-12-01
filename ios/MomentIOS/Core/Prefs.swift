import Foundation
import UIKit

final class MomentPrefs: ObservableObject {
    static let shared = MomentPrefs()
    private let ud = UserDefaults.standard

    @Published var themeIndex: Int {
        didSet { ud.set(themeIndex, forKey: "theme") }
    }
    @Published var notebookId: String {
        didSet { ud.set(notebookId, forKey: "notebook") }
    }
    @Published var deviceName: String {
        didSet { ud.set(deviceName, forKey: "device_name") }
    }
    @Published var avatar: String {
        didSet { ud.set(avatar, forKey: "avatar") }
    }
    @Published var profileRev: Int64 {
        didSet { ud.set(profileRev, forKey: "profile_rev") }
    }
    @Published var pinHash: String {
        didSet { ud.set(pinHash, forKey: "pin_hash") }
    }
    @Published var remindExport: Bool {
        didSet { ud.set(remindExport, forKey: "remind_export") }
    }
    @Published var autoSync: Bool {
        didSet { ud.set(autoSync, forKey: "auto_sync") }
    }
    @Published var syncIntervalSec: Int {
        didSet { ud.set(syncIntervalSec, forKey: "sync_interval_sec") }
    }
    @Published var syncState: String {
        didSet { ud.set(syncState, forKey: "sync_state") }
    }
    @Published var lastSyncAt: Int64 {
        didSet { ud.set(lastSyncAt, forKey: "last_sync_at") }
    }
    @Published var lastExportAt: Int64 {
        didSet { ud.set(lastExportAt, forKey: "last_export") }
    }
    @Published var amapKey: String {
        didSet { ud.set(amapKey, forKey: "amap_key") }
    }
    @Published var groupId: String {
        didSet { ud.set(groupId, forKey: "group_id") }
    }
    @Published var adminId: String {
        didSet { ud.set(adminId, forKey: "admin_id") }
    }
    @Published var epoch: Int64 {
        didSet { ud.set(epoch, forKey: "epoch") }
    }
    @Published var paired: Bool {
        didSet { ud.set(paired, forKey: "paired") }
    }
    @Published var manualIp: String {
        didSet { ud.set(manualIp, forKey: "manual_ip") }
    }
    @Published var transferCode: String {
        didSet { ud.set(transferCode, forKey: "transfer_code") }
    }
    @Published var adminTransferHash: String {
        didSet { ud.set(adminTransferHash, forKey: "admin_transfer_hash") }
    }
    /// 全能签防掉签自动双备份：保存在 iPhone「文件」App 独立外部目录的 Security-Scoped Bookmark
    @Published var autoExternalBackup: Bool {
        didSet { ud.set(autoExternalBackup, forKey: "auto_external_backup") }
    }
    @Published var externalFolderName: String {
        didSet { ud.set(externalFolderName, forKey: "external_folder_name") }
    }
    @Published var lastExternalBackupAt: Int64 {
        didSet { ud.set(lastExternalBackupAt, forKey: "last_external_backup_at") }
    }
    /// v2.3 NAS / 云端服务器同步接口配置
    @Published var relayEnabled: Bool {
        didSet { ud.set(relayEnabled, forKey: "relay_enabled") }
    }
    @Published var relayUrl: String {
        didSet { ud.set(relayUrl, forKey: "relay_url") }
    }
    @Published var relayToken: String {
        didSet { ud.set(relayToken, forKey: "relay_token") }
    }

    let deviceId: String

    private init() {
        if let savedId = ud.string(forKey: "device_id"), !savedId.isEmpty {
            deviceId = savedId
        } else {
            let newId = UUID().uuidString.lowercased()
            ud.set(newId, forKey: "device_id")
            deviceId = newId
        }
        themeIndex = ud.integer(forKey: "theme")
        notebookId = ud.string(forKey: "notebook") ?? MomentConst.DEFAULT_NOTEBOOK
        let defaultName = UIDevice.current.name.isEmpty ? "我的 iPhone" : UIDevice.current.name
        deviceName = ud.string(forKey: "device_name") ?? defaultName
        avatar = ud.string(forKey: "avatar") ?? ""
        profileRev = Int64(ud.integer(forKey: "profile_rev"))
        pinHash = ud.string(forKey: "pin_hash") ?? ""
        remindExport = ud.object(forKey: "remind_export") == nil ? true : ud.bool(forKey: "remind_export")
        autoSync = ud.object(forKey: "auto_sync") == nil ? true : ud.bool(forKey: "auto_sync")
        let iv = ud.integer(forKey: "sync_interval_sec")
        syncIntervalSec = iv > 0 ? iv : 15
        syncState = ud.string(forKey: "sync_state") ?? "同一 WiFi 自动同步"
        lastSyncAt = Int64(ud.integer(forKey: "last_sync_at"))
        lastExportAt = Int64(ud.integer(forKey: "last_export"))
        amapKey = ud.string(forKey: "amap_key") ?? ""
        if let g = ud.string(forKey: "group_id"), !g.isEmpty {
            groupId = g
        } else {
            let g = "grp-" + UUID().uuidString.lowercased().prefix(12)
            ud.set(g, forKey: "group_id")
            groupId = g
        }
        adminId = ud.string(forKey: "admin_id") ?? ""
        let ep = Int64(ud.integer(forKey: "epoch"))
        epoch = ep > 0 ? ep : 1
        paired = ud.bool(forKey: "paired")
        manualIp = ud.string(forKey: "manual_ip") ?? ""
        transferCode = ud.string(forKey: "transfer_code") ?? ""
        adminTransferHash = ud.string(forKey: "admin_transfer_hash") ?? ""
        autoExternalBackup = ud.bool(forKey: "auto_external_backup")
        externalFolderName = ud.string(forKey: "external_folder_name") ?? ""
        lastExternalBackupAt = Int64(ud.integer(forKey: "last_external_backup_at"))
        relayEnabled = ud.bool(forKey: "relay_enabled")
        relayUrl = ud.string(forKey: "relay_url") ?? ""
        relayToken = ud.string(forKey: "relay_token") ?? ""
    }

    var palette: ThemePalette {
        MomentTheme.palette(themeIndex)
    }

    var isLockedEnabled: Bool { !pinHash.isEmpty }
    var isAdmin: Bool { !adminId.isEmpty && adminId == deviceId }
    var hasAdmin: Bool { !adminId.isEmpty }
    var hasAmapKey: Bool { !amapKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    func setPin(_ rawPin: String) {
        if rawPin.isEmpty {
            pinHash = ""
        } else {
            pinHash = MomentCrypto.sha256Hex("moment-pin:" + deviceId + ":" + rawPin)
        }
    }

    func verifyPin(_ rawPin: String) -> Bool {
        guard !pinHash.isEmpty else { return true }
        return pinHash == MomentCrypto.sha256Hex("moment-pin:" + deviceId + ":" + rawPin)
    }

    func bumpProfileRev() {
        let now = MomentPayload.nowMs()
        profileRev = max(profileRev + 1, now)
    }

    func bumpEpoch() -> Int64 {
        epoch += 1
        return epoch
    }

    var draftJson: String {
        get { ud.string(forKey: "draft_v2") ?? "" }
        set { ud.set(newValue, forKey: "draft_v2") }
    }

    var externalBookmarkData: Data? {
        get { ud.data(forKey: "external_backup_bookmark") }
        set { ud.set(newValue, forKey: "external_backup_bookmark") }
    }

    private let peerIpLock = NSLock()

    func rememberPeerIp(_ peerId: String, ip: String) {
        let trimmed = ip.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !peerId.isEmpty, !trimmed.isEmpty, !trimmed.hasPrefix("127.") else { return }
        peerIpLock.lock()
        defer { peerIpLock.unlock() }
        var map = (ud.dictionary(forKey: "known_peer_ips") as? [String: String]) ?? [:]
        if map[peerId] != trimmed {
            map[peerId] = trimmed
            ud.set(map, forKey: "known_peer_ips")
        }
    }

    func knownPeerIps() -> [String] {
        peerIpLock.lock()
        defer { peerIpLock.unlock() }
        guard let map = ud.dictionary(forKey: "known_peer_ips") as? [String: String] else { return [] }
        var out: [String] = []
        for ip in map.values where !ip.isEmpty && !out.contains(ip) {
            out.append(ip)
        }
        return out
    }

    static func randomDigits(_ count: Int) -> String {
        (0..<count).map { _ in String(Int.random(in: 0...9)) }.joined()
    }
}
