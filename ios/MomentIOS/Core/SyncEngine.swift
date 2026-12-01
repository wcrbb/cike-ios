import Foundation
import UIKit
import CryptoKit
import Darwin

/// 同一 WiFi 局域网端到端加密同步引擎（与安卓 Sync.java 100% 协议字节级对齐）：
/// - 发现：UDP 47831 广播（同时发向子网广播地址与 255.255.255.255）
/// - 传输：TCP 47832 监听与直连；握手交换长期 secp256r1 公钥 + 临时 ECDH 公钥
/// - 加密：HKDF-SHA256 派生会话密钥 + AES-256-GCM（9字节 AAD 方向+严格递增序号防重放）
/// - 配对：主手机 6 位配对码 + 双方独立计算 6 位 SAS 核对码防中间人
/// - 附件：192KB 流式分块 + 对端已有文件跳过 + 离线加密信封转发
final class SyncEngine: ObservableObject {
    static let shared = SyncEngine()

    static let UDP_PORT: UInt16 = 47831
    static let TCP_PORT: UInt16 = 47832
    private static let CHUNK_SIZE = 192 * 1024

    struct PeerInfo: Identifiable, Equatable {
        var id: String
        var name: String
        var group: String
        var epoch: Int64
        var paired: Bool
        var pairing: Bool
        var ip: String
        var port: UInt16
        var seenAt: Int64
    }

    struct PendingPairPrompt: Identifiable {
        let id = UUID()
        let deviceId: String
        let name: String
        let model: String
        let sas: String
    }

    @Published var statusText: String = "同一 WiFi 自动同步"
    @Published var discoveredPeers: [PeerInfo] = []
    @Published var activePairCode: String? = nil
    @Published var pendingPairPrompt: PendingPairPrompt? = nil
    @Published var lastSas: String = ""
    @Published var dataChangedTick: Int = 0

    private var started = false
    private var running = false
    private var udpSock: Int32 = -1
    private var tcpServerSock: Int32 = -1
    private let peersLock = NSLock()
    private var peers: [String: PeerInfo] = [:]
    private var syncing = false
    private var lastRound: Int64 = 0

    private var pairCode: String? = nil
    private var pairUntil: Int64 = 0
    private var pendingSemaphore: DispatchSemaphore?
    private var pendingApproved = false
    private var pendingRole: String = MomentConst.ROLE_SELF
    private var pendingGuestPerm: String = MomentConst.GUEST_SELECTED

    private var mediaParts: [String: [Data?]] = [:]
    private let mediaLock = NSLock()
    private var autoTimer: Timer?

    private init() {}

    func start() {
        guard !started else { return }
        started = true
        running = true
        ensureSelfInRoster()
        startTcpServer()
        startUdpDiscovery()
        restartAutoTimer()
    }

    func restartAutoTimer() {
        DispatchQueue.main.async {
            self.autoTimer?.invalidate()
            let prefs = MomentPrefs.shared
            guard prefs.autoSync else { return }
            let sec = Double(max(5, prefs.syncIntervalSec))
            self.autoTimer = Timer.scheduledTimer(withTimeInterval: sec, repeats: true) { [weak self] _ in
                if MomentPrefs.shared.autoSync {
                    self?.kick(manual: false)
                }
            }
        }
    }

    func ensureSelfInRoster() {
        let prefs = MomentPrefs.shared
        let db = MomentDB.shared
        let id = prefs.deviceId
        let pub = MomentCrypto.identity().publicKey
        var d = db.device(id) ?? DeviceItem(
            id: id,
            pubKey: MomentCrypto.encodePublicKey(pub),
            fingerprint: MomentCrypto.fingerprint(pub),
            status: MomentConst.DEV_ACTIVE,
            joinedAt: MomentPayload.nowMs(),
            isAdmin: prefs.isAdmin ? 1 : 0
        )
        d.name = prefs.deviceName
        d.avatar = prefs.avatar
        d.profileRev = prefs.profileRev
        d.model = UIDevice.current.model
        d.isAdmin = prefs.isAdmin ? 1 : 0
        d.lastSeen = MomentPayload.nowMs()
        db.putDevice(d)
    }

    // MARK: - WiFi & Broadcast IP
    func localWiFiInfo() -> (ip: String, broadcast: String)? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let cur = ptr {
            let iface = cur.pointee
            let name = String(cString: iface.ifa_name)
            if let addr = iface.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET),
               (name == "en0" || name == "en1" || name.hasPrefix("bridge")) {
                var hostBuf = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                getnameinfo(addr, socklen_t(addr.pointee.sa_len), &hostBuf, socklen_t(hostBuf.count), nil, 0, NI_NUMERICHOST)
                let ip = String(cString: hostBuf)
                var bcast = "255.255.255.255"
                if let dst = iface.ifa_dstaddr, dst.pointee.sa_family == UInt8(AF_INET) {
                    var bBuf = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                    getnameinfo(dst, socklen_t(dst.pointee.sa_len), &bBuf, socklen_t(bBuf.count), nil, 0, NI_NUMERICHOST)
                    let bs = String(cString: bBuf)
                    if !bs.isEmpty { bcast = bs }
                }
                if !ip.isEmpty && !ip.hasPrefix("169.254") {
                    return (ip, bcast)
                }
            }
            ptr = iface.ifa_next
        }
        return nil
    }

    var isOnWiFi: Bool {
        localWiFiInfo() != nil
    }

    // MARK: - UDP 47831 发现
    private func startUdpDiscovery() {
        DispatchQueue.global(qos: .utility).async { [weak self] in
            guard let self = self else { return }
            while self.running {
                let s = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
                if s >= 0 {
                    var yes: Int32 = 1
                    setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &yes, socklen_t(MemoryLayout<Int32>.size))
                    setsockopt(s, SOL_SOCKET, SO_REUSEPORT, &yes, socklen_t(MemoryLayout<Int32>.size))
                    setsockopt(s, SOL_SOCKET, SO_BROADCAST, &yes, socklen_t(MemoryLayout<Int32>.size))

                    var addr = sockaddr_in()
                    addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
                    addr.sin_family = sa_family_t(AF_INET)
                    addr.sin_port = Self.UDP_PORT.bigEndian
                    addr.sin_addr.s_addr = in_addr_t(0)

                    let bindRes = withUnsafePointer(to: &addr) {
                        $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                            Darwin.bind(s, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
                        }
                    }
                    if bindRes == 0 {
                        self.udpSock = s
                        var buf = [UInt8](repeating: 0, count: 2048)
                        while self.running {
                            var sender = sockaddr_in()
                            var senderLen = socklen_t(MemoryLayout<sockaddr_in>.size)
                            let n = withUnsafeMutablePointer(to: &sender) { sp in
                                sp.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                                    Darwin.recvfrom(s, &buf, buf.count, 0, sa, &senderLen)
                                }
                            }
                            if n <= 0 { break }
                            var ipBuf = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
                            var sinAddr = sender.sin_addr
                            inet_ntop(AF_INET, &sinAddr, &ipBuf, socklen_t(INET_ADDRSTRLEN))
                            let senderIp = String(cString: ipBuf)
                            if let str = String(bytes: buf[0..<n], encoding: .utf8) {
                                self.handleBeacon(str, ip: senderIp)
                            }
                        }
                    }
                    Darwin.close(s)
                    if self.udpSock == s { self.udpSock = -1 }
                }
                if self.running { Thread.sleep(forTimeInterval: 1.5) }
            }
        }

        DispatchQueue.global(qos: .utility).async { [weak self] in
            guard let self = self else { return }
            while self.running {
                self.sendBeacon()
                Thread.sleep(forTimeInterval: 5.0)
            }
        }
    }

    func sendBeacon() {
        let prefs = MomentPrefs.shared
        let isPairing = (pairCode != nil && MomentPayload.nowMs() < pairUntil)
        let payload: [String: Any] = [
            "t": "discover",
            "id": prefs.deviceId,
            "name": prefs.deviceName,
            "group": prefs.groupId,
            "epoch": prefs.epoch,
            "paired": prefs.paired || prefs.isAdmin,
            "admin": prefs.adminId,
            "pairing": isPairing,
            "port": Int(Self.TCP_PORT)
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: payload) else { return }

        let s = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard s >= 0 else { return }
        defer { Darwin.close(s) }
        var yes: Int32 = 1
        setsockopt(s, SOL_SOCKET, SO_BROADCAST, &yes, socklen_t(MemoryLayout<Int32>.size))

        var targets = ["255.255.255.255"]
        if let info = localWiFiInfo(), info.broadcast != "255.255.255.255" {
            targets.insert(info.broadcast, at: 0)
        }
        for targetIp in targets {
            var dst = sockaddr_in()
            dst.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
            dst.sin_family = sa_family_t(AF_INET)
            dst.sin_port = Self.UDP_PORT.bigEndian
            inet_pton(AF_INET, targetIp, &dst.sin_addr)
            data.withUnsafeBytes { raw in
                guard let ptr = raw.baseAddress else { return }
                withUnsafePointer(to: &dst) {
                    $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                        _ = Darwin.sendto(s, ptr, data.count, 0, sa, socklen_t(MemoryLayout<sockaddr_in>.size))
                    }
                }
            }
        }
    }

    private func handleBeacon(_ text: String, ip: String) {
        guard let data = text.data(using: .utf8),
              let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (o["t"] as? String) == "discover",
              let id = o["id"] as? String, !id.isEmpty,
              id != MomentPrefs.shared.deviceId else {
            return
        }
        let info = PeerInfo(
            id: id,
            name: (o["name"] as? String) ?? "设备",
            group: (o["group"] as? String) ?? "",
            epoch: MomentPayload.int64Val(o["epoch"]),
            paired: (o["paired"] as? Bool) ?? false,
            pairing: (o["pairing"] as? Bool) ?? false,
            ip: ip,
            port: UInt16(MomentPayload.intVal(o["port"]) > 0 ? MomentPayload.intVal(o["port"]) : Int(Self.TCP_PORT)),
            seenAt: MomentPayload.nowMs()
        )
        peersLock.lock()
        peers[id] = info
        let snapshot = peers.values.filter { MomentPayload.nowMs() - $0.seenAt < 25_000 }.sorted { $0.name < $1.name }
        peersLock.unlock()
        if !MomentPrefs.shared.groupId.isEmpty && info.group == MomentPrefs.shared.groupId {
            MomentPrefs.shared.rememberPeerIp(id, ip: ip)
        }
        DispatchQueue.main.async {
            self.discoveredPeers = snapshot
        }
    }

    // MARK: - TCP 47832 服务端
    private func startTcpServer() {
        DispatchQueue.global(qos: .utility).async { [weak self] in
            guard let self = self else { return }
            while self.running {
                let ss = Darwin.socket(AF_INET, SOCK_STREAM, IPPROTO_TCP)
                if ss >= 0 {
                    var yes: Int32 = 1
                    setsockopt(ss, SOL_SOCKET, SO_REUSEADDR, &yes, socklen_t(MemoryLayout<Int32>.size))
                    setsockopt(ss, SOL_SOCKET, SO_NOSIGPIPE, &yes, socklen_t(MemoryLayout<Int32>.size))

                    var addr = sockaddr_in()
                    addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
                    addr.sin_family = sa_family_t(AF_INET)
                    addr.sin_port = Self.TCP_PORT.bigEndian
                    addr.sin_addr.s_addr = in_addr_t(0)

                    let ok = withUnsafePointer(to: &addr) {
                        $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                            Darwin.bind(ss, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
                        }
                    }
                    if ok == 0 && Darwin.listen(ss, 8) == 0 {
                        self.tcpServerSock = ss
                        while self.running {
                            var cliAddr = sockaddr_in()
                            var cliLen = socklen_t(MemoryLayout<sockaddr_in>.size)
                            let clientFd = withUnsafeMutablePointer(to: &cliAddr) { cp in
                                cp.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                                    Darwin.accept(ss, sa, &cliLen)
                                }
                            }
                            if clientFd < 0 { break }
                            var ipBuf = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
                            var sinAddr = cliAddr.sin_addr
                            inet_ntop(AF_INET, &sinAddr, &ipBuf, socklen_t(INET_ADDRSTRLEN))
                            let clientIp = String(cString: ipBuf)
                            self.configureSocketTimeouts(clientFd, seconds: 120)
                            DispatchQueue.global(qos: .userInitiated).async {
                                self.serveClient(fd: clientFd, peerIp: clientIp)
                            }
                        }
                    }
                    Darwin.close(ss)
                    if self.tcpServerSock == ss { self.tcpServerSock = -1 }
                }
                if self.running { Thread.sleep(forTimeInterval: 1.0) }
            }
        }
    }

    private func configureSocketTimeouts(_ fd: Int32, seconds: Int) {
        var yes: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &yes, socklen_t(MemoryLayout<Int32>.size))
        var tv = timeval(tv_sec: __darwin_time_t(seconds), tv_usec: 0)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))
    }

    private func connectTcp(ip: String, port: UInt16, timeoutSec: Int = 6) -> Int32 {
        let fd = Darwin.socket(AF_INET, SOCK_STREAM, IPPROTO_TCP)
        guard fd >= 0 else { return -1 }
        var flags = fcntl(fd, F_GETFL)
        _ = fcntl(fd, F_SETFL, flags | O_NONBLOCK)

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = port.bigEndian
        guard inet_pton(AF_INET, ip, &addr.sin_addr) == 1 else {
            Darwin.close(fd)
            return -1
        }
        let rc = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                Darwin.connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        if rc != 0 && errno != EINPROGRESS {
            Darwin.close(fd)
            return -1
        }
        var pfd = pollfd(fd: fd, events: Int16(POLLOUT), revents: 0)
        let pr = Darwin.poll(&pfd, 1, Int32(timeoutSec * 1000))
        if pr <= 0 {
            Darwin.close(fd)
            return -1
        }
        var soErr: Int32 = 0
        var errLen = socklen_t(MemoryLayout<Int32>.size)
        getsockopt(fd, SOL_SOCKET, SO_ERROR, &soErr, &errLen)
        if soErr != 0 {
            Darwin.close(fd)
            return -1
        }
        flags = fcntl(fd, F_GETFL)
        _ = fcntl(fd, F_SETFL, flags & ~O_NONBLOCK)
        configureSocketTimeouts(fd, seconds: 120)
        return fd
    }

    // MARK: - 帧读写与 Wire 加密通道
    private func writeFrame(_ fd: Int32, data: Data) throws {
        var lenBE = UInt32(data.count).bigEndian
        var packet = Data(bytes: &lenBE, count: 4)
        packet.append(data)
        try packet.withUnsafeBytes { raw in
            guard let base = raw.baseAddress else { return }
            var sent = 0
            while sent < packet.count {
                let n = Darwin.send(fd, base.advanced(by: sent), packet.count - sent, 0)
                if n <= 0 { throw NSError(domain: "MomentSync", code: 10, userInfo: [NSLocalizedDescriptionKey: "连接中断"]) }
                sent += n
            }
        }
    }

    private func readExact(_ fd: Int32, count: Int) throws -> Data {
        var out = Data(count: count)
        try out.withUnsafeMutableBytes { raw in
            guard let base = raw.baseAddress else { return }
            var got = 0
            while got < count {
                let n = Darwin.recv(fd, base.advanced(by: got), count - got, 0)
                if n <= 0 { throw NSError(domain: "MomentSync", code: 11, userInfo: [NSLocalizedDescriptionKey: "读取超时或断开"]) }
                got += n
            }
        }
        return out
    }

    private func readPlainJson(_ fd: Int32) throws -> [String: Any] {
        let lenData = try readExact(fd, count: 4)
        let len = Int(lenData.withUnsafeBytes { $0.load(as: UInt32.self).bigEndian })
        guard len > 0 && len <= 64 * 1024 else {
            throw NSError(domain: "MomentSync", code: 12, userInfo: [NSLocalizedDescriptionKey: "无效握手帧"])
        }
        let body = try readExact(fd, count: len)
        guard let obj = try? JSONSerialization.jsonObject(with: body) as? [String: Any] else {
            throw NSError(domain: "MomentSync", code: 13, userInfo: [NSLocalizedDescriptionKey: "握手 JSON 解析失败"])
        }
        return obj
    }

    private func writeHello(_ fd: Int32, eph: P256.KeyAgreement.PrivateKey, salt: Data, type: String, code: String?) throws {
        let prefs = MomentPrefs.shared
        var o: [String: Any] = [
            "t": type,
            "id": prefs.deviceId,
            "name": prefs.deviceName,
            "model": UIDevice.current.model,
            "group": prefs.groupId,
            "admin": prefs.adminId,
            "epoch": prefs.epoch,
            "paired": prefs.paired || prefs.isAdmin,
            "bidir": true,
            "long": MomentCrypto.identityPublicB64(),
            "eph": MomentCrypto.encodePublicKey(eph.publicKey),
            "salt": salt.base64EncodedString()
        ]
        if let c = code { o["code"] = c }
        let data = try JSONSerialization.data(withJSONObject: o)
        try writeFrame(fd, data: data)
    }

    private func writePlainMsg(_ fd: Int32, type: String, msg: String) {
        let o: [String: Any] = ["t": type, "msg": msg]
        if let d = try? JSONSerialization.data(withJSONObject: o) {
            try? writeFrame(fd, data: d)
        }
    }

    private final class WireChannel {
        let fd: Int32
        let key: Data
        let sendDir: UInt8
        let recvDir: UInt8
        var sendSeq: UInt64 = 0
        var recvSeq: UInt64 = 0
        unowned let engine: SyncEngine

        init(fd: Int32, key: Data, sendDir: UInt8, recvDir: UInt8, engine: SyncEngine) {
            self.fd = fd
            self.key = key
            self.sendDir = sendDir
            self.recvDir = recvDir
            self.engine = engine
        }

        func send(_ obj: [String: Any]) throws {
            let plain = try JSONSerialization.data(withJSONObject: obj)
            sendSeq += 1
            guard let blob = MomentCrypto.seal(key: key, plain: plain, aad: makeAad(dir: sendDir, seq: sendSeq)) else {
                throw NSError(domain: "MomentSync", code: 20, userInfo: [NSLocalizedDescriptionKey: "加密失败"])
            }
            try engine.writeFrame(fd, data: blob)
        }

        func recv() throws -> [String: Any] {
            let lenData = try engine.readExact(fd, count: 4)
            let len = Int(lenData.withUnsafeBytes { $0.load(as: UInt32.self).bigEndian })
            guard len > 0 && len <= 8 * 1024 * 1024 else {
                throw NSError(domain: "MomentSync", code: 21, userInfo: [NSLocalizedDescriptionKey: "帧长度异常"])
            }
            let blob = try engine.readExact(fd, count: len)
            recvSeq += 1
            guard let plain = MomentCrypto.open(key: key, blob: blob, aad: makeAad(dir: recvDir, seq: recvSeq)),
                  let obj = try? JSONSerialization.jsonObject(with: plain) as? [String: Any] else {
                throw NSError(domain: "MomentSync", code: 22, userInfo: [NSLocalizedDescriptionKey: "解密校验失败"])
            }
            return obj
        }

        private func makeAad(dir: UInt8, seq: UInt64) -> Data {
            var out = Data(count: 9)
            out[0] = dir
            for i in 0..<8 {
                out[1 + i] = UInt8((seq >> (56 - 8 * i)) & 0xFF)
            }
            return out
        }
    }

    // MARK: - 服务端处理会话
    private func serveClient(fd: Int32, peerIp: String = "") {
        defer { Darwin.close(fd) }
        do {
            let first = try readPlainJson(fd)
            let type = (first["t"] as? String) ?? "hello"
            if type == MomentConst.MSG_PAIR {
                handlePairServer(fd: fd, first: first, peerIp: peerIp)
                return
            }
            guard type == MomentConst.MSG_HELLO,
                  let peerId = first["id"] as? String, !peerId.isEmpty else { return }

            let prefs = MomentPrefs.shared
            let db = MomentDB.shared
            guard let dev = db.device(peerId) else {
                writePlainMsg(fd, type: "deny", msg: "这台设备还没加入，先在主手机上点「添加设备」")
                return
            }
            if dev.status == MomentConst.DEV_REMOVED {
                writePlainMsg(fd, type: "kicked", msg: "你已被移出这个群")
                return
            }
            if (first["group"] as? String) != prefs.groupId {
                writePlainMsg(fd, type: "deny", msg: "不在同一个群")
                return
            }
            db.touchDevice(peerId, at: MomentPayload.nowMs())
            if !peerIp.isEmpty { prefs.rememberPeerIp(peerId, ip: peerIp) }

            let eph = MomentCrypto.ephemeral()
            let saltB = MomentCrypto.nonce(16)
            try writeHello(fd, eph: eph, salt: saltB, type: MomentConst.MSG_HELLO, code: nil)

            guard let saltA = Data(base64Encoded: (first["salt"] as? String) ?? ""),
                  let peerEphB64 = first["eph"] as? String,
                  let peerEph = MomentCrypto.decodePublicKey(peerEphB64),
                  let peerLongB64 = first["long"] as? String,
                  let key = MomentCrypto.sessionKey(
                    myPrivate: eph,
                    peerPublic: peerEph,
                    salt: saltA + saltB,
                    context: MomentCrypto.context(MomentCrypto.identityPublicB64(), peerLongB64)
                  ),
                  let peerEphRaw = Data(base64Encoded: peerEphB64) else { return }

            let sas = MomentCrypto.sas(sessionKey: key, ephA: peerEphRaw, ephB: eph.publicKey.derRepresentation)
            DispatchQueue.main.async { self.lastSas = sas }

            let wire = WireChannel(fd: fd, key: key, sendDir: 2, recvDir: 1, engine: self)
            let req = try wire.recv()
            guard (req["t"] as? String) == MomentConst.MSG_PULL else { return }

            let wm = Int64(db.cfg("push_\(peerId)", default: "0")) ?? 0
            let haveArr = (req["have"] as? [String]) ?? []
            try pushTo(wire: wire, peerId: peerId, since: wm, have: Set(haveArr))
            try wire.send(["t": MomentConst.MSG_DONE])
            db.setCfg("push_\(peerId)", String(db.nextRev() - 1))

            // v2.3 单连接双向互推互拉：立刻把对方的新记录、设备明细和本子拉回来
            let peerBidir = ((first["bidir"] as? Bool) == true) && ((req["bidir"] as? Bool) == true)
            if peerBidir {
                try wire.send([
                    "t": MomentConst.MSG_PULL,
                    "since": 0,
                    "have": MediaStore.shared.existingMediaFileNames()
                ])
                var more = true
                var anyDirty = false
                while more {
                    let frame = try wire.recv()
                    let ft = (frame["t"] as? String) ?? ""
                    if ft == MomentConst.MSG_PUSH {
                        if applyPush(frame, fromId: peerId) { anyDirty = true }
                    } else if ft == MomentConst.MSG_MEDIA {
                        if applyMedia(frame) { anyDirty = true }
                    } else if ft == MomentConst.MSG_DONE {
                        more = false
                    }
                }
                let now = MomentPayload.nowMs()
                DispatchQueue.main.async {
                    prefs.lastSyncAt = now
                    if anyDirty {
                        self.dataChangedTick += 1
                        BackupManager.triggerExternalMirrorIfEnabled()
                    }
                }
                if anyDirty {
                    updateState("已同步 · \(MomentFmt.time(now))")
                }
            }
        } catch {
            // 传输中断在下一轮自动恢复
        }
    }

    // MARK: - 客户端拉取同步
    private func runClientSync(ip: String, port: UInt16, manual: Bool) {
        let fd = connectTcp(ip: ip, port: port, timeoutSec: 6)
        guard fd >= 0 else {
            if manual { updateState("没连上 \(ip) · 确认两台在同一 WiFi 并已打开") }
            return
        }
        defer { Darwin.close(fd) }

        do {
            let prefs = MomentPrefs.shared
            let eph = MomentCrypto.ephemeral()
            let saltA = MomentCrypto.nonce(16)
            try writeHello(fd, eph: eph, salt: saltA, type: MomentConst.MSG_HELLO, code: nil)

            let second = try readPlainJson(fd)
            let stype = (second["t"] as? String) ?? ""
            if stype == "deny" {
                if manual { updateState("对方还没把你加进群 · 在主手机上点「添加设备」") }
                return
            }
            if stype == "kicked" {
                onKicked()
                return
            }
            guard stype == MomentConst.MSG_HELLO,
                  let peerId = second["id"] as? String,
                  let saltB = Data(base64Encoded: (second["salt"] as? String) ?? ""),
                  let peerEphB64 = second["eph"] as? String,
                  let peerEph = MomentCrypto.decodePublicKey(peerEphB64),
                  let peerLongB64 = second["long"] as? String,
                  let key = MomentCrypto.sessionKey(
                    myPrivate: eph,
                    peerPublic: peerEph,
                    salt: saltA + saltB,
                    context: MomentCrypto.context(MomentCrypto.identityPublicB64(), peerLongB64)
                  ),
                  let peerEphRaw = Data(base64Encoded: peerEphB64) else { return }

            let sas = MomentCrypto.sas(sessionKey: key, ephA: eph.publicKey.derRepresentation, ephB: peerEphRaw)
            DispatchQueue.main.async { self.lastSas = sas }
            prefs.rememberPeerIp(peerId, ip: ip)

            let wire = WireChannel(fd: fd, key: key, sendDir: 1, recvDir: 2, engine: self)
            try wire.send([
                "t": MomentConst.MSG_PULL,
                "since": 0,
                "bidir": true,
                "have": MediaStore.shared.existingMediaFileNames()
            ])

            var more = true
            var anyDirty = false
            while more {
                let frame = try wire.recv()
                let ft = (frame["t"] as? String) ?? ""
                if ft == MomentConst.MSG_PUSH {
                    let dirty = applyPush(frame, fromId: peerId)
                    if dirty { anyDirty = true }
                    DispatchQueue.main.async {
                        prefs.lastSyncAt = MomentPayload.nowMs()
                        if dirty { self.dataChangedTick += 1 }
                    }
                    updateState(dirty ? "已收到新内容 · 正在传附件…" : "对齐中 · 正在传附件…")
                } else if ft == MomentConst.MSG_MEDIA {
                    if applyMedia(frame) { anyDirty = true }
                } else if ft == MomentConst.MSG_DONE {
                    more = false
                }
            }

            // v2.3 单连接双向互推：紧接着把本机的全部新记录、名册、本子反向推给对方
            if (second["bidir"] as? Bool) == true {
                let revReq = try wire.recv()
                if (revReq["t"] as? String) == MomentConst.MSG_PULL {
                    let db = MomentDB.shared
                    let wm = Int64(db.cfg("push_\(peerId)", default: "0")) ?? 0
                    let rHave = (revReq["have"] as? [String]) ?? []
                    try pushTo(wire: wire, peerId: peerId, since: wm, have: Set(rHave))
                    try wire.send(["t": MomentConst.MSG_DONE])
                    db.setCfg("push_\(peerId)", String(db.nextRev() - 1))
                }
            }
            let now = MomentPayload.nowMs()
            DispatchQueue.main.async {
                prefs.lastSyncAt = now
                if anyDirty {
                    self.dataChangedTick += 1
                    BackupManager.triggerExternalMirrorIfEnabled()
                }
            }
            updateState("已同步 · \(MomentFmt.time(now))")
        } catch {
            if manual { updateState("同步中断 · 等对方在线会自动补齐") }
        }
    }

    // MARK: - 推送与接收合并
    private func pushTo(wire: WireChannel, peerId: String, since: Int64, have: Set<String>) throws {
        let db = MomentDB.shared
        let prefs = MomentPrefs.shared
        ensureSelfInRoster()

        let toSend = db.shareableFor(targetDeviceId: peerId, sinceRev: since, limit: 300)
        var mediaNames = Set<String>()
        let ensArr: [[String: Any]] = toSend.map { e in
            for a in e.allMediaAtts where !a.fileName.isEmpty {
                mediaNames.insert(a.fileName)
            }
            return MomentPayload.entryDict(e)
        }

        let evsArr: [[String: Any]] = db.eventsSince(since, limit: 200)
            .filter { $0.target.isEmpty || $0.target == peerId }
            .map { MomentPayload.eventDict($0) }

        let purgeArr = db.purgeIdsFor(targetDeviceId: peerId, sinceRev: since, limit: 300)

        var envsArr: [[String: Any]] = []
        for dev in db.devices(activeOnly: true) {
            for env in db.envelopesFor(dev.id, limit: 60) {
                envsArr.append(MomentPayload.envelopeDict(env))
            }
        }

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

        try wire.send([
            "t": MomentConst.MSG_PUSH,
            "entries": ensArr,
            "notebooks": db.allNotebooks().map { MomentPayload.notebookDict($0) },
            "events": evsArr,
            "purge": purgeArr,
            "envelopes": envsArr,
            "config": cfg
        ])

        let sentAt = MomentPayload.nowMs()
        for e in toSend {
            if e.origin == 1 {
                db.clearPendingEdit(e.id)
            } else {
                db.markDelivered(entryId: e.id, deviceId: peerId, at: sentAt)
            }
        }

        let store = MediaStore.shared
        for fn in mediaNames where !have.contains(fn) {
            let f = store.fileURL(fn)
            if FileManager.default.fileExists(atPath: f.path) {
                try sendMediaFile(wire: wire, fileURL: f, name: fn)
            }
        }
    }

    private func sendMediaFile(wire: WireChannel, fileURL: URL, name: String) throws {
        let data = try Data(contentsOf: fileURL, options: .mappedIfSafe)
        let total = max(1, (data.count + Self.CHUNK_SIZE - 1) / Self.CHUNK_SIZE)
        for idx in 0..<total {
            let start = idx * Self.CHUNK_SIZE
            let end = min(data.count, start + Self.CHUNK_SIZE)
            let chunk = start < end ? data.subdata(in: start..<end) : Data()
            try wire.send([
                "t": MomentConst.MSG_MEDIA,
                "name": name,
                "idx": idx,
                "total": total,
                "bytes": chunk.base64EncodedString()
            ])
        }
    }

    private func applyMedia(_ frame: [String: Any]) -> Bool {
        guard let rawName = frame["name"] as? String, !rawName.isEmpty,
              let b64 = frame["bytes"] as? String,
              let chunk = Data(base64Encoded: b64) else { return false }
        let name = (rawName as NSString).lastPathComponent
        let idx = MomentPayload.intVal(frame["idx"])
        let total = max(1, MomentPayload.intVal(frame["total"]))

        mediaLock.lock()
        defer { mediaLock.unlock() }
        var parts = mediaParts[name] ?? Array(repeating: nil, count: total)
        if idx >= 0 && idx < parts.count {
            parts[idx] = chunk
        }
        mediaParts[name] = parts
        if parts.contains(where: { $0 == nil }) { return false }

        var combined = Data()
        for p in parts { if let d = p { combined.append(d) } }
        mediaParts.removeValue(forKey: name)

        let dest = MediaStore.shared.mediaDir.appendingPathComponent(name)
        if !FileManager.default.fileExists(atPath: dest.path) {
            try? combined.write(to: dest, options: .atomic)
        }
        return true
    }

    private func applyPush(_ frame: [String: Any], fromId: String) -> Bool {
        let db = MomentDB.shared
        let prefs = MomentPrefs.shared
        var changed = false

        if let cfg = frame["config"] as? [String: Any] {
            let group = (cfg["group"] as? String) ?? ""
            let admin = (cfg["admin"] as? String) ?? ""
            let ep = MomentPayload.int64Val(cfg["epoch"])
            let key = (cfg["apikey"] as? String) ?? ""
            let th = (cfg["transfer_hash"] as? String) ?? ""
            let effectiveAdmin = !admin.isEmpty ? admin : prefs.adminId
            let fromAdmin = !effectiveAdmin.isEmpty && (fromId == effectiveAdmin)

            DispatchQueue.main.async {
                if !group.isEmpty && group != prefs.groupId && !prefs.hasAdmin { prefs.groupId = group }
                if !admin.isEmpty && (!prefs.hasAdmin || fromId == admin) { prefs.adminId = admin }
                if ep > prefs.epoch { prefs.epoch = ep }
                if !key.isEmpty && !prefs.hasAmapKey { prefs.amapKey = key }
                if !th.isEmpty { prefs.adminTransferHash = th }
                prefs.paired = true
            }

            if let roster = cfg["roster"] as? [[String: Any]] {
                for item in roster {
                    guard var d = MomentPayload.parseDevice(item) else { continue }
                    if d.id == prefs.deviceId {
                        if fromAdmin, var me = db.device(d.id) {
                            if me.role != d.role || me.guestPerm != d.guestPerm || me.status != d.status {
                                me.role = d.role
                                me.guestPerm = d.guestPerm
                                me.status = d.status
                                db.putDevice(me)
                                changed = true
                                if d.status == MomentConst.DEV_REMOVED { onKicked() }
                            }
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
                        if !fromAdmin && prefs.isAdmin {
                            d.role = old.role
                            d.guestPerm = old.guestPerm
                            d.status = old.status
                            d.isAdmin = old.isAdmin
                        }
                    } else {
                        changed = true
                    }
                    db.putDevice(d)
                }
            }
        }

        if let nbs = frame["notebooks"] as? [[String: Any]] {
            let curBooks = db.allNotebooks()
            for item in nbs {
                guard let nb = MomentPayload.parseNotebook(item) else { continue }
                let same = curBooks.contains { $0.id == nb.id && $0.name == nb.name && $0.deleted == nb.deleted }
                if !same { changed = true }
                db.mergeNotebook(nb)
            }
        }

        let senderDev = db.device(fromId)
        let senderIsOwner = (senderDev == nil || senderDev!.isOwnerDevice)

        if let ens = frame["entries"] as? [[String: Any]] {
            for item in ens {
                guard var e = MomentPayload.parseEntry(item), e.state != MomentConst.PENDING else { continue }
                let isMine = (e.deviceId == prefs.deviceId)
                if let local = db.entry(e.id) {
                    guard local.canEdit(myDeviceId: fromId, isAuthorDevice: senderIsOwner) else { continue }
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
                    if !senderIsOwner {
                        e.state = local.state
                        e.visibility = local.visibility
                        e.sharedTo = local.sharedTo
                        e.editableTo = local.editableTo
                        e.editAll = local.editAll
                    }
                } else {
                    e.origin = isMine ? 0 : 1
                }
                if e.lastOpAt <= 0 { e.lastOpAt = MomentPayload.nowMs() }
                if db.mergeRemote(e) { changed = true }
            }
        }

        if let evs = frame["events"] as? [[String: Any]] {
            for item in evs {
                if let ev = MomentPayload.parseEvent(item) {
                    applyEvent(ev)
                    changed = true
                }
            }
        }

        let myDev = db.device(prefs.deviceId)
        let amOwner = (myDev == nil || myDev!.isOwnerDevice)
        if !amOwner, let pg = frame["purge"] as? [String] {
            for id in pg where !id.isEmpty {
                deleteSharedEntry(id)
                changed = true
            }
        }

        if let envs = frame["envelopes"] as? [[String: Any]] {
            for item in envs {
                guard let env = MomentPayload.parseEnvelope(item) else { continue }
                if env.toDevice == prefs.deviceId {
                    if openEnvelope(env) { changed = true }
                } else {
                    db.putEnvelope(env)
                }
            }
        }

        GeoService.retryPendingGeocodes { [weak self] in
            DispatchQueue.main.async { self?.dataChangedTick += 1 }
        }
        return changed
    }

    private func applyEvent(_ ev: SyncEventItem) {
        let db = MomentDB.shared
        let prefs = MomentPrefs.shared
        guard let data = ev.payloadJson.data(using: .utf8),
              let p = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return }

        switch ev.kind {
        case MomentConst.EV_REMOVE_DEVICE:
            let id = (p["device"] as? String) ?? ""
            if !id.isEmpty { db.removeDevice(id) }
            let ep = MomentPayload.int64Val(p["epoch"])
            DispatchQueue.main.async { if ep > prefs.epoch { prefs.epoch = ep } }
            if id == prefs.deviceId { onKicked() }

        case MomentConst.EV_REKEY:
            let ep = MomentPayload.int64Val(p["epoch"])
            DispatchQueue.main.async { if ep > prefs.epoch { prefs.epoch = ep } }

        case MomentConst.EV_GRANT:
            let entryId = (p["entry"] as? String) ?? ""
            let who = (p["device"] as? String) ?? ""
            if let e = db.entry(entryId), !who.isEmpty {
                let parts = e.sharedTo.split(separator: ",").map(String.init)
                if !parts.contains(who) {
                    let joined = (parts + [who]).joined(separator: ",")
                    db.setVisibility(e.id, visibility: MomentConst.VIS_MEMBERS, sharedTo: joined)
                }
            }

        case MomentConst.EV_REVOKE:
            let entryId = (p["entry"] as? String) ?? ""
            let who = (p["device"] as? String) ?? ""
            if let e = db.entry(entryId), e.origin == 1 {
                let keep = e.sharedTo.split(separator: ",").map(String.init).filter { !$0.isEmpty && $0 != who }
                db.setVisibility(e.id, visibility: keep.isEmpty ? MomentConst.VIS_PRIVATE : MomentConst.VIS_MEMBERS, sharedTo: keep.joined(separator: ","))
                if who == prefs.deviceId { deleteSharedEntry(entryId) }
            }
            dropEntryEnvelopes(entryId)

        case MomentConst.EV_PURGE_ENTRY:
            let entryId = (p["entry"] as? String) ?? ""
            if !entryId.isEmpty {
                deleteSharedEntry(entryId)
                dropEntryEnvelopes(entryId)
            }

        case MomentConst.EV_CONFIG:
            let key = (p["apikey"] as? String) ?? ""
            let admin = (p["admin"] as? String) ?? ""
            let ep = MomentPayload.int64Val(p["epoch"])
            let th = (p["transfer_hash"] as? String) ?? ""
            DispatchQueue.main.async {
                if !key.isEmpty && !prefs.hasAmapKey { prefs.amapKey = key }
                if !admin.isEmpty && !prefs.hasAdmin { prefs.adminId = admin }
                if ep > prefs.epoch { prefs.epoch = ep }
                if !th.isEmpty { prefs.adminTransferHash = th }
            }

        case MomentConst.EV_PURGE_SHARED:
            db.purgeSharedNotOwn(prefs.deviceId)

        default:
            break
        }
        db.addEvent(ev)
    }

    private func deleteSharedEntry(_ id: String) {
        let db = MomentDB.shared
        guard let e = db.entry(id), e.origin == 1 else { return }
        db.hardDelete(id)
        MediaStore.shared.deleteUnusedFiles(e, db: db)
    }

    func emitEvent(kind: String, target: String = "", payload: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: payload),
              let s = String(data: data, encoding: .utf8) else { return }
        let db = MomentDB.shared
        let ev = SyncEventItem(
            id: UUID().uuidString.lowercased(),
            kind: kind,
            target: target,
            payloadJson: s,
            createdAt: MomentPayload.nowMs(),
            rev: db.nextRev(),
            delivered: 0
        )
        db.addEvent(ev)
    }

    func emitPurgeEntry(_ entryId: String) {
        emitEvent(kind: MomentConst.EV_PURGE_ENTRY, payload: ["entry": entryId])
        dropEntryEnvelopes(entryId)
    }

    func dropEntryEnvelopes(_ entryId: String) {
        let db = MomentDB.shared
        let ids = db.devices(activeOnly: true).map { Self.envelopeId(entryId: entryId, targetId: $0.id) }
        db.dropEnvelopes(ids)
    }

    static func envelopeId(entryId: String, targetId: String) -> String {
        let hex = MomentCrypto.sha256Hex("\(entryId)|\(targetId)")
        return "env-" + String(hex.prefix(24))
    }

    func queueEnvelope(_ entry: EntryItem, targetId: String) {
        let db = MomentDB.shared
        guard let d = db.device(targetId), !d.pubKey.isEmpty,
              let targetPub = MomentCrypto.decodePublicKey(d.pubKey) else { return }
        let envId = Self.envelopeId(entryId: entry.id, targetId: targetId)
        if db.hasEnvelope(envId) { return }

        let body: [String: Any] = ["entries": [MomentPayload.entryDict(entry)]]
        guard let bodyData = try? JSONSerialization.data(withJSONObject: body) else { return }
        let eph = MomentCrypto.ephemeral()
        let salt = Data("moment-envelope".utf8)
        guard let key = MomentCrypto.sessionKey(myPrivate: eph, peerPublic: targetPub, salt: salt, context: MomentCrypto.encodePublicKey(targetPub)),
              let sealed = MomentCrypto.seal(key: key, plain: bodyData, aad: Data(envId.utf8)) else { return }

        let ephBytes = eph.publicKey.derRepresentation
        var head = Data(count: 2)
        head[0] = UInt8((ephBytes.count >> 8) & 0xFF)
        head[1] = UInt8(ephBytes.count & 0xFF)
        let blob = head + ephBytes + sealed

        db.putEnvelope(EnvelopeItem(
            id: envId,
            toDevice: targetId,
            fromDevice: MomentPrefs.shared.deviceId,
            kind: "ENTRY",
            cipher: blob.base64EncodedString(),
            createdAt: MomentPayload.nowMs()
        ))
    }

    func queueForAllRecipients(_ entry: EntryItem) {
        let me = MomentPrefs.shared.deviceId
        for d in MomentDB.shared.devices(activeOnly: true) where d.id != me && entry.visibleTo(d.id) {
            queueEnvelope(entry, targetId: d.id)
        }
    }

    private func openEnvelope(_ env: EnvelopeItem) -> Bool {
        guard let blob = Data(base64Encoded: env.cipher), blob.count >= 100 else { return false }
        let n = (Int(blob[0]) << 8) | Int(blob[1])
        guard blob.count > 2 + n else { return false }
        let ephBytes = blob.subdata(in: 2..<(2 + n))
        let payload = blob.subdata(in: (2 + n)..<blob.count)
        guard let senderEph = try? P256.KeyAgreement.PublicKey(derRepresentation: ephBytes),
              let key = MomentCrypto.sessionKey(
                myPrivate: MomentCrypto.identity(),
                peerPublic: senderEph,
                salt: Data("moment-envelope".utf8),
                context: MomentCrypto.identityPublicB64()
              ),
              let plain = MomentCrypto.open(key: key, blob: payload, aad: Data(env.id.utf8)),
              let obj = try? JSONSerialization.jsonObject(with: plain) as? [String: Any],
              let ens = obj["entries"] as? [[String: Any]] else { return false }

        let db = MomentDB.shared
        var merged = false
        for item in ens {
            if var e = MomentPayload.parseEntry(item) {
                e.origin = 1
                if db.mergeRemote(e) { merged = true }
            }
        }
        db.dropEnvelopes([env.id])
        return merged
    }

    private func onKicked() {
        let prefs = MomentPrefs.shared
        DispatchQueue.main.async {
            prefs.paired = false
            prefs.adminId = ""
            self.dataChangedTick += 1
        }
        updateState("已被移出同步组 · 已有记录完整保留，停止后续同步")
    }

    // MARK: - 配对：主手机等待添加 / 新设备加入群
    func beginPair() -> String {
        let code = MomentPrefs.randomDigits(6)
        pairCode = code
        pairUntil = MomentPayload.nowMs() + 3 * 60 * 1000
        DispatchQueue.main.async { self.activePairCode = code }
        sendBeacon()
        updateState("等待新设备配对…")
        return code
    }

    func cancelPair() {
        pairCode = nil
        pairUntil = 0
        DispatchQueue.main.async {
            self.activePairCode = nil
            self.pendingPairPrompt = nil
        }
        respondToPairPrompt(approved: false)
    }

    func respondToPairPrompt(approved: Bool, role: String = MomentConst.ROLE_SELF, guestPerm: String = MomentConst.GUEST_SELECTED) {
        pendingApproved = approved
        pendingRole = role.isEmpty ? MomentConst.ROLE_SELF : role
        pendingGuestPerm = guestPerm.isEmpty ? MomentConst.GUEST_SELECTED : guestPerm
        pendingSemaphore?.signal()
        DispatchQueue.main.async { self.pendingPairPrompt = nil }
    }

    private func handlePairServer(fd: Int32, first: [String: Any], peerIp: String = "") {
        let code = (first["code"] as? String) ?? ""
        guard let activeCode = pairCode, MomentPayload.nowMs() <= pairUntil, activeCode == code else {
            writePlainMsg(fd, type: "deny", msg: "配对码不对，或主手机没在等待添加")
            return
        }
        guard let saltA = Data(base64Encoded: (first["salt"] as? String) ?? ""),
              let peerLongB64 = first["long"] as? String,
              let peerLong = MomentCrypto.decodePublicKey(peerLongB64),
              let peerEphB64 = first["eph"] as? String,
              let peerEph = MomentCrypto.decodePublicKey(peerEphB64),
              let peerEphRaw = Data(base64Encoded: peerEphB64),
              let peerId = first["id"] as? String else { return }

        let peerName = (first["name"] as? String) ?? "新设备"
        let peerModel = (first["model"] as? String) ?? ""
        let eph = MomentCrypto.ephemeral()
        let saltB = MomentCrypto.nonce(16)

        guard let shared = MomentCrypto.sessionKey(
            myPrivate: eph,
            peerPublic: peerEph,
            salt: saltA + saltB,
            context: MomentCrypto.context(MomentCrypto.identityPublicB64(), peerLongB64)
        ) else { return }

        let sas = MomentCrypto.sas(sessionKey: shared, ephA: peerEphRaw, ephB: eph.publicKey.derRepresentation)
        let ack: [String: Any] = [
            "t": "pair_ack",
            "eph": MomentCrypto.encodePublicKey(eph.publicKey),
            "salt": saltB.base64EncodedString(),
            "sas": sas
        ]
        guard let ackData = try? JSONSerialization.data(withJSONObject: ack) else { return }
        try? writeFrame(fd, data: ackData)

        let sem = DispatchSemaphore(value: 0)
        pendingSemaphore = sem
        pendingApproved = false
        DispatchQueue.main.async {
            self.lastSas = sas
            self.pendingPairPrompt = PendingPairPrompt(deviceId: peerId, name: peerName, model: peerModel, sas: sas)
        }

        let waitRes = sem.wait(timeout: .now() + 120)
        pendingSemaphore = nil
        guard waitRes == .success && pendingApproved else {
            writePlainMsg(fd, type: "deny", msg: "主手机没有确认这次添加")
            return
        }

        do {
            try writeHello(fd, eph: eph, salt: saltB, type: MomentConst.MSG_HELLO, code: nil)
            let db = MomentDB.shared
            var d = db.device(peerId) ?? DeviceItem()
            d.id = peerId
            d.name = peerName
            d.model = peerModel
            d.pubKey = peerLongB64
            d.fingerprint = MomentCrypto.fingerprint(peerLong)
            d.status = MomentConst.DEV_ACTIVE
            if d.joinedAt <= 0 { d.joinedAt = MomentPayload.nowMs() }
            d.lastSeen = MomentPayload.nowMs()
            d.isAdmin = 0
            d.role = pendingRole
            d.guestPerm = pendingGuestPerm
            db.putDevice(d)
            db.setCfg("push_\(peerId)", "0")
            if !peerIp.isEmpty { MomentPrefs.shared.rememberPeerIp(peerId, ip: peerIp) }
            pairCode = nil
            DispatchQueue.main.async { self.activePairCode = nil }

            let wire = WireChannel(fd: fd, key: shared, sendDir: 2, recvDir: 1, engine: self)
            let req = try wire.recv()
            if (req["t"] as? String) == MomentConst.MSG_PULL {
                let haveArr = (req["have"] as? [String]) ?? []
                try pushTo(wire: wire, peerId: peerId, since: 0, have: Set(haveArr))
                try wire.send(["t": MomentConst.MSG_DONE])
                db.setCfg("push_\(peerId)", String(db.nextRev() - 1))
            }
            updateState("已添加「\(peerName)」")
            DispatchQueue.main.async { self.dataChangedTick += 1 }
        } catch {}
    }

    func joinGroup(ip: String, code: String, completion: @escaping (Bool, String) -> Void) {
        DispatchQueue.global(qos: .userInitiated).async {
            let fd = self.connectTcp(ip: ip, port: Self.TCP_PORT, timeoutSec: 6)
            guard fd >= 0 else {
                DispatchQueue.main.async { completion(false, "没连上主手机 \(ip)，请确认同一 WiFi 且已允许本地网络权限") }
                return
            }
            defer { Darwin.close(fd) }

            do {
                let eph = MomentCrypto.ephemeral()
                let saltA = MomentCrypto.nonce(16)
                try self.writeHello(fd, eph: eph, salt: saltA, type: MomentConst.MSG_PAIR, code: code)

                let ack = try self.readPlainJson(fd)
                if (ack["t"] as? String) != "pair_ack" {
                    let msg = (ack["msg"] as? String) ?? "对方拒绝了配对"
                    DispatchQueue.main.async { completion(false, "配对没成功：\(msg)") }
                    return
                }
                guard let saltB = Data(base64Encoded: (ack["salt"] as? String) ?? ""),
                      let peerEphB64 = ack["eph"] as? String,
                      let peerEph = MomentCrypto.decodePublicKey(peerEphB64),
                      let peerEphRaw = Data(base64Encoded: peerEphB64) else {
                    DispatchQueue.main.async { completion(false, "配对密钥格式无效") }
                    return
                }

                // 等待主手机点击「确认添加」后发来的 hello
                let second = try self.readPlainJson(fd)
                if (second["t"] as? String) != MomentConst.MSG_HELLO {
                    let msg = (second["msg"] as? String) ?? "主手机未确认添加"
                    DispatchQueue.main.async { completion(false, msg) }
                    return
                }
                guard let peerId = second["id"] as? String,
                      let peerLongB64 = second["long"] as? String,
                      let key = MomentCrypto.sessionKey(
                        myPrivate: eph,
                        peerPublic: peerEph,
                        salt: saltA + saltB,
                        context: MomentCrypto.context(MomentCrypto.identityPublicB64(), peerLongB64)
                      ) else {
                    DispatchQueue.main.async { completion(false, "会话密钥派生失败") }
                    return
                }

                let mineSas = MomentCrypto.sas(sessionKey: key, ephA: eph.publicKey.derRepresentation, ephB: peerEphRaw)
                let theirSas = (ack["sas"] as? String) ?? ""
                if mineSas != theirSas {
                    DispatchQueue.main.async { completion(false, "核对码不一致，已中止配对") }
                    return
                }

                let wire = WireChannel(fd: fd, key: key, sendDir: 1, recvDir: 2, engine: self)
                try wire.send([
                    "t": MomentConst.MSG_PULL,
                    "since": 0,
                    "have": MediaStore.shared.existingMediaFileNames()
                ])

                var more = true
                while more {
                    let f = try wire.recv()
                    let ft = (f["t"] as? String) ?? ""
                    if ft == MomentConst.MSG_PUSH { _ = self.applyPush(f, fromId: peerId) }
                    else if ft == MomentConst.MSG_MEDIA { _ = self.applyMedia(f) }
                    else if ft == MomentConst.MSG_DONE { more = false }
                }

                MomentPrefs.shared.rememberPeerIp(peerId, ip: ip)
                DispatchQueue.main.async {
                    MomentPrefs.shared.paired = true
                    self.lastSas = mineSas
                    self.dataChangedTick += 1
                    self.updateState("已加入群 · 核对码 \(mineSas)")
                    completion(true, "已成功加入群！核对码：\(mineSas)")
                }
                self.kick(manual: false)
            } catch {
                DispatchQueue.main.async { completion(false, "配对连接中断：\(error.localizedDescription)") }
            }
        }
    }

    // MARK: - 触发调度
    func now() {
        lastRound = 0
        kick(manual: true)
    }

    func kick(manual: Bool) {
        let nowMs = MomentPayload.nowMs()
        if syncing && (nowMs - lastRound < 40_000) {
            if manual { updateState("正在同步…") }
            return
        }
        let prefs = MomentPrefs.shared
        let hasRelay = prefs.relayEnabled && !prefs.relayUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let wifi = isOnWiFi
        guard wifi || hasRelay else {
            updateState("未连接 WiFi · 连上同一 WiFi 或配置 NAS 服务器后自动同步")
            return
        }
        if !manual && (nowMs - lastRound < 1_000) { return }
        lastRound = nowMs
        syncing = true
        updateState("同步中…")

        DispatchQueue.global(qos: .userInitiated).async {
            defer { self.syncing = false }
            var relayOk = false
            if hasRelay {
                do {
                    _ = try RelayClient.syncOnce()
                    relayOk = true
                    self.updateState("已通过服务器同步 · \(MomentFmt.time(MomentPayload.nowMs()))")
                } catch {
                    if manual && !wifi {
                        self.updateState("连不上服务器 · \(error.localizedDescription)")
                    }
                }
            }
            if wifi {
                var ips = self.livePeerIps()
                if ips.isEmpty {
                    self.sendBeacon()
                    for _ in 0..<4 where ips.isEmpty {
                        Thread.sleep(forTimeInterval: 0.5)
                        ips = self.livePeerIps()
                    }
                }
                for ip in ips {
                    self.runClientSync(ip: ip, port: Self.TCP_PORT, manual: manual && !relayOk)
                }
                if ips.isEmpty && !relayOk {
                    self.updateState("等对方上线 · 同一 WiFi 即可自动同步")
                }
            }
        }
    }

    private func livePeerIps() -> [String] {
        var out: [String] = []
        let now = MomentPayload.nowMs()
        peersLock.lock()
        for p in peers.values where (now - p.seenAt < 60_000) && !out.contains(p.ip) {
            out.append(p.ip)
        }
        peersLock.unlock()
        let prefs = MomentPrefs.shared
        let manualIp = prefs.manualIp.trimmingCharacters(in: .whitespacesAndNewlines)
        if !manualIp.isEmpty && !out.contains(manualIp) {
            out.append(manualIp)
        }
        for hip in prefs.knownPeerIps() where !hip.isEmpty && !out.contains(hip) {
            out.append(hip)
        }
        return out
    }

    func updateState(_ s: String) {
        DispatchQueue.main.async {
            self.statusText = s
            MomentPrefs.shared.syncState = s
        }
    }
}
