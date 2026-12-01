import Foundation
import CryptoKit
import Security

/// 与安卓端 Crypto.java 100% 字节级互通的密码学实现：
/// - 长期身份密钥：secp256r1 (NIST P-256)，公钥编码为 X.509 SubjectPublicKeyInfo DER Base64
/// - 会话协商：临时 ECDH + RFC5869 HKDF-SHA256 -> 32字节会话密钥
/// - 帧加密：AES-256-GCM（12字节 nonce + ciphertext + 16字节 tag，绑定 9字节 AAD 方向+递增序号）
/// - 配对核对码：6 位 SAS（SHA-256(sessionKey || min(ephA, ephB) || max(ephA, ephB)) % 1_000_000）
enum MomentCrypto {
    private static var cachedIdentity: P256.KeyAgreement.PrivateKey?
    private static let lock = NSLock()

    private static var identityFileURL: URL {
        let docs = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: docs, withIntermediateDirectories: true)
        return docs.appendingPathComponent("identity_p256.der")
    }

    static func identity() -> P256.KeyAgreement.PrivateKey {
        lock.lock()
        defer { lock.unlock() }
        if let existing = cachedIdentity { return existing }
        let url = identityFileURL
        if let data = try? Data(contentsOf: url),
           let key = try? P256.KeyAgreement.PrivateKey(derRepresentation: data) {
            cachedIdentity = key
            return key
        }
        let generated = P256.KeyAgreement.PrivateKey()
        try? generated.derRepresentation.write(to: url, options: .atomic)
        cachedIdentity = generated
        return generated
    }

    static func identityPublicB64() -> String {
        encodePublicKey(identity().publicKey)
    }

    static func ephemeral() -> P256.KeyAgreement.PrivateKey {
        P256.KeyAgreement.PrivateKey()
    }

    /// 输出与 Android PublicKey.getEncoded() 完全一致的 91 字节 X.509 SubjectPublicKeyInfo DER Base64
    static func encodePublicKey(_ pub: P256.KeyAgreement.PublicKey) -> String {
        pub.derRepresentation.base64EncodedString()
    }

    static func decodePublicKey(_ b64: String) -> P256.KeyAgreement.PublicKey? {
        guard let data = Data(base64Encoded: b64) else { return nil }
        return try? P256.KeyAgreement.PublicKey(derRepresentation: data)
    }

    static func sessionKey(myPrivate: P256.KeyAgreement.PrivateKey,
                           peerPublic: P256.KeyAgreement.PublicKey,
                           salt: Data,
                           context: String) -> Data? {
        guard let shared = try? myPrivate.sharedSecretFromKeyAgreement(with: peerPublic) else {
            return nil
        }
        let actualSalt = salt.isEmpty ? Data(count: 32) : salt
        let sym = shared.hkdfDerivedSymmetricKey(
            using: SHA256.self,
            salt: actualSalt,
            sharedInfo: Data(context.utf8),
            outputByteCount: 32
        )
        return sym.withUnsafeBytes { Data($0) }
    }

    /// 绑定双方长期身份公钥的顺序无关 context（与 Sync.java context(a,b) 完全一致）
    static func context(_ a: String, _ b: String) -> String {
        let x = Data(a.utf8)
        let y = Data(b.utf8)
        let first = (x + y).base64EncodedString()
        let second = (y + x).base64EncodedString()
        return first <= second ? first : second
    }

    /// 6 位 SAS 核对码：与 Crypto.java sas(shared, a, b) 严格逐字节对齐
    static func sas(sessionKey: Data, ephA: Data, ephB: Data) -> String {
        let both = lexLess(ephA, ephB) ? (ephA + ephB) : (ephB + ephA)
        var hasher = SHA256()
        hasher.update(data: sessionKey)
        hasher.update(data: both)
        let digest = Array(hasher.finalize())
        let val = ((Int(digest[0]) << 16) | (Int(digest[1]) << 8) | Int(digest[2])) % 1_000_000
        return String(format: "%06d", val)
    }

    private static func lexLess(_ a: Data, _ b: Data) -> Bool {
        let n = min(a.count, b.count)
        return a.withUnsafeBytes { pa in
            b.withUnsafeBytes { pb in
                let ua = pa.bindMemory(to: UInt8.self)
                let ub = pb.bindMemory(to: UInt8.self)
                for i in 0..<n {
                    if ua[i] != ub[i] { return ua[i] < ub[i] }
                }
                return a.count < b.count
            }
        }
    }

    static func fingerprint(_ pub: P256.KeyAgreement.PublicKey) -> String {
        let digest = Array(SHA256.hash(data: pub.derRepresentation))
        var out = ""
        for i in 0..<8 {
            if i == 4 { out.append(" ") }
            out.append(String(format: "%02X", digest[i]))
        }
        return out
    }

    static func seal(key: Data, plain: Data, aad: Data?) -> Data? {
        let symKey = SymmetricKey(data: key)
        let nonce = AES.GCM.Nonce()
        let box: AES.GCM.SealedBox?
        if let aad = aad {
            box = try? AES.GCM.seal(plain, using: symKey, nonce: nonce, authenticating: aad)
        } else {
            box = try? AES.GCM.seal(plain, using: symKey, nonce: nonce)
        }
        return box?.combined
    }

    static func open(key: Data, blob: Data, aad: Data?) -> Data? {
        guard blob.count >= 28,
              let box = try? AES.GCM.SealedBox(combined: blob) else {
            return nil
        }
        let symKey = SymmetricKey(data: key)
        if let aad = aad {
            return try? AES.GCM.open(box, using: symKey, authenticating: aad)
        } else {
            return try? AES.GCM.open(box, using: symKey)
        }
    }

    static func nonce(_ count: Int) -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        _ = SecRandomCopyBytes(kSecRandomDefault, count, &bytes)
        return Data(bytes)
    }

    static func sha256Hex(_ string: String) -> String {
        sha256Hex(Data(string.utf8))
    }

    static func sha256Hex(_ data: Data) -> String {
        let digest = SHA256.hash(data: data)
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}
