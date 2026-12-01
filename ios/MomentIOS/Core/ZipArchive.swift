import Foundation
import zlib

/// 纯标准库 zlib 实现的 PKZIP 读写器：
/// - 读取走末尾 Central Directory，完美兼容安卓 java.util.zip.ZipOutputStream 的 Data Descriptor 模式
/// - 写入支持 UTF-8 文件名与标准 Deflate / Store，安卓 ZipInputStream 可无损读取
enum ZipArchive {
    struct Entry {
        let name: String
        let data: Data
    }

    static func createZip(entries: [Entry], to destURL: URL) throws {
        var archive = Data()
        var centralDir = Data()
        var count: UInt16 = 0

        for item in entries {
            let nameBytes = Data(item.name.utf8)
            let rawData = item.data
            let crc = crc32Checksum(rawData)
            // 媒体文件（jpg/mp4/m4a）本身已压缩，直接 STORE 速度极快且省内存；JSON 文本走 DEFLATE
            let isJson = item.name.hasSuffix(".json")
            let compressed: Data
            let method: UInt16
            if isJson && !rawData.isEmpty, let def = rawDeflate(rawData) {
                compressed = def
                method = 8
            } else {
                compressed = rawData
                method = 0
            }

            let localOffset = UInt32(archive.count)
            // Local file header (0x04034b50)
            archive.appendUInt32LE(0x04034b50)
            archive.appendUInt16LE(20)          // version needed
            archive.appendUInt16LE(0x0800)      // bit 11 = UTF-8 filename
            archive.appendUInt16LE(method)
            archive.appendUInt16LE(0)           // mod time
            archive.appendUInt16LE(0)           // mod date
            archive.appendUInt32LE(crc)
            archive.appendUInt32LE(UInt32(compressed.count))
            archive.appendUInt32LE(UInt32(rawData.count))
            archive.appendUInt16LE(UInt16(nameBytes.count))
            archive.appendUInt16LE(0)           // extra len
            archive.append(nameBytes)
            archive.append(compressed)

            // Central directory header (0x02014b50)
            centralDir.appendUInt32LE(0x02014b50)
            centralDir.appendUInt16LE(20)       // version made by
            centralDir.appendUInt16LE(20)       // version needed
            centralDir.appendUInt16LE(0x0800)   // UTF-8
            centralDir.appendUInt16LE(method)
            centralDir.appendUInt16LE(0)
            centralDir.appendUInt16LE(0)
            centralDir.appendUInt32LE(crc)
            centralDir.appendUInt32LE(UInt32(compressed.count))
            centralDir.appendUInt32LE(UInt32(rawData.count))
            centralDir.appendUInt16LE(UInt16(nameBytes.count))
            centralDir.appendUInt16LE(0)        // extra
            centralDir.appendUInt16LE(0)        // comment
            centralDir.appendUInt16LE(0)        // disk
            centralDir.appendUInt16LE(0)        // internal attr
            centralDir.appendUInt32LE(0)        // external attr
            centralDir.appendUInt32LE(localOffset)
            centralDir.append(nameBytes)

            count &+= 1
        }

        let cdOffset = UInt32(archive.count)
        let cdSize = UInt32(centralDir.count)
        archive.append(centralDir)

        // End of central directory (0x06054b50)
        archive.appendUInt32LE(0x06054b50)
        archive.appendUInt16LE(0)
        archive.appendUInt16LE(0)
        archive.appendUInt16LE(count)
        archive.appendUInt16LE(count)
        archive.appendUInt32LE(cdSize)
        archive.appendUInt32LE(cdOffset)
        archive.appendUInt16LE(0)

        try archive.write(to: destURL, options: .atomic)
    }

    static func extractZip(from sourceURL: URL) throws -> [String: Data] {
        let data = try Data(contentsOf: sourceURL, options: .mappedIfSafe)
        guard data.count >= 22 else {
            throw NSError(domain: "ZipArchive", code: 1, userInfo: [NSLocalizedDescriptionKey: "不是有效的 ZIP 备份包"])
        }
        // 从尾部向前寻找 EOCD 签名 0x06054b50
        let minPos = max(0, data.count - 65557)
        var eocdPos = -1
        var p = data.count - 22
        while p >= minPos {
            if data.readUInt32LE(at: p) == 0x06054b50 {
                eocdPos = p
                break
            }
            p -= 1
        }
        guard eocdPos >= 0 else {
            throw NSError(domain: "ZipArchive", code: 2, userInfo: [NSLocalizedDescriptionKey: "未找到 ZIP 目录索引"])
        }

        let totalEntries = Int(data.readUInt16LE(at: eocdPos + 10))
        let cdOffset = Int(data.readUInt32LE(at: eocdPos + 16))
        var result: [String: Data] = [:]
        var pos = cdOffset

        for _ in 0..<totalEntries {
            guard pos + 46 <= data.count, data.readUInt32LE(at: pos) == 0x02014b50 else { break }
            let method = data.readUInt16LE(at: pos + 10)
            let compSize = Int(data.readUInt32LE(at: pos + 20))
            let uncompSize = Int(data.readUInt32LE(at: pos + 24))
            let nameLen = Int(data.readUInt16LE(at: pos + 28))
            let extraLen = Int(data.readUInt16LE(at: pos + 30))
            let commentLen = Int(data.readUInt16LE(at: pos + 32))
            let localOffset = Int(data.readUInt32LE(at: pos + 42))

            guard pos + 46 + nameLen <= data.count else { break }
            let nameData = data.subdata(in: (pos + 46)..<(pos + 46 + nameLen))
            let name = String(data: nameData, encoding: .utf8) ?? ""
            pos += 46 + nameLen + extraLen + commentLen

            if name.isEmpty || name.hasSuffix("/") { continue }
            guard localOffset + 30 <= data.count, data.readUInt32LE(at: localOffset) == 0x04034b50 else { continue }
            let lNameLen = Int(data.readUInt16LE(at: localOffset + 26))
            let lExtraLen = Int(data.readUInt16LE(at: localOffset + 28))
            let dataStart = localOffset + 30 + lNameLen + lExtraLen
            guard dataStart + compSize <= data.count else { continue }
            let slice = data.subdata(in: dataStart..<(dataStart + compSize))

            if method == 0 {
                result[name] = slice
            } else if method == 8 {
                if let inflated = rawInflate(slice, expectedSize: uncompSize) {
                    result[name] = inflated
                } else {
                    throw NSError(domain: "ZipArchive", code: 3, userInfo: [NSLocalizedDescriptionKey: "解压失败：\(name)"])
                }
            }
        }
        return result
    }

    private static func crc32Checksum(_ data: Data) -> UInt32 {
        data.withUnsafeBytes { rawBuf in
            guard let base = rawBuf.bindMemory(to: Bytef.self).baseAddress else { return 0 }
            let c = zlib.crc32(0, base, uInt(data.count))
            return UInt32(c & 0xffffffff)
        }
    }

    private static func rawDeflate(_ data: Data) -> Data? {
        var stream = z_stream()
        let initRes = deflateInit2_(&stream, Z_DEFAULT_COMPRESSION, Z_DEFLATED, -MAX_WBITS, 8, Z_DEFAULT_STRATEGY, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initRes == Z_OK else { return nil }
        defer { deflateEnd(&stream) }

        let cap = data.count + 512
        var out = Data(count: cap)
        let status: Int32 = data.withUnsafeBytes { inBuf in
            out.withUnsafeMutableBytes { outBuf in
                stream.next_in = UnsafeMutablePointer<Bytef>(mutating: inBuf.bindMemory(to: Bytef.self).baseAddress!)
                stream.avail_in = uInt(data.count)
                stream.next_out = outBuf.bindMemory(to: Bytef.self).baseAddress!
                stream.avail_out = uInt(cap)
                return deflate(&stream, Z_FINISH)
            }
        }
        guard status == Z_STREAM_END else { return nil }
        out.count = Int(stream.total_out)
        return out
    }

    private static func rawInflate(_ data: Data, expectedSize: Int) -> Data? {
        if data.isEmpty { return Data() }
        var stream = z_stream()
        let initRes = inflateInit2_(&stream, -MAX_WBITS, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initRes == Z_OK else { return nil }
        defer { inflateEnd(&stream) }

        var out = Data(count: max(expectedSize, data.count * 2, 1024))
        var finished = false

        data.withUnsafeBytes { inBuf in
            guard let inBase = inBuf.bindMemory(to: Bytef.self).baseAddress else { return }
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: inBase)
            stream.avail_in = uInt(data.count)

            while true {
                if Int(stream.total_out) >= out.count {
                    out.count += max(65536, out.count / 2)
                }
                let produced = Int(stream.total_out)
                let avail = out.count - produced
                let rc: Int32 = out.withUnsafeMutableBytes { outBuf in
                    let ptr = outBuf.bindMemory(to: Bytef.self).baseAddress!.advanced(by: produced)
                    stream.next_out = ptr
                    stream.avail_out = uInt(avail)
                    return inflate(&stream, Z_SYNC_FLUSH)
                }
                if rc == Z_STREAM_END {
                    finished = true
                    break
                }
                if rc != Z_OK {
                    break
                }
                if stream.avail_in == 0 && stream.avail_out > 0 {
                    finished = true
                    break
                }
            }
        }
        guard finished else { return nil }
        out.count = Int(stream.total_out)
        return out
    }
}

private extension Data {
    mutating func appendUInt16LE(_ v: UInt16) {
        var le = v.littleEndian
        Swift.withUnsafeBytes(of: &le) { append(contentsOf: $0) }
    }

    mutating func appendUInt32LE(_ v: UInt32) {
        var le = v.littleEndian
        Swift.withUnsafeBytes(of: &le) { append(contentsOf: $0) }
    }

    func readUInt16LE(at offset: Int) -> UInt16 {
        let b0 = UInt16(self[offset])
        let b1 = UInt16(self[offset + 1]) << 8
        return b0 | b1
    }

    func readUInt32LE(at offset: Int) -> UInt32 {
        let b0 = UInt32(self[offset])
        let b1 = UInt32(self[offset + 1]) << 8
        let b2 = UInt32(self[offset + 2]) << 16
        let b3 = UInt32(self[offset + 3]) << 24
        return b0 | b1 | b2 | b3
    }
}
