import Foundation
import UIKit
import AVFoundation
import Photos

/// 媒体文件私有存储、缩略图、存系统相册与语音录制播放（MPEG-4 AAC .m4a，与安卓 Audio.java 100% 互通）
final class MediaStore {
    static let shared = MediaStore()

    let mediaDir: URL
    let draftDir: URL
    private let thumbCache = NSCache<NSString, UIImage>()

    private init() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        mediaDir = docs.appendingPathComponent("media", isDirectory: true)
        draftDir = docs.appendingPathComponent("draft", isDirectory: true)
        try? FileManager.default.createDirectory(at: mediaDir, withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(at: draftDir, withIntermediateDirectories: true)
    }

    func fileURL(_ path: String) -> URL {
        if path.hasPrefix("/") {
            return URL(fileURLWithPath: path)
        }
        return mediaDir.appendingPathComponent((path as NSString).lastPathComponent)
    }

    func mediaTotalSize() -> Int64 {
        guard let items = try? FileManager.default.contentsOfDirectory(at: mediaDir, includingPropertiesForKeys: [.fileSizeKey]) else {
            return 0
        }
        var total: Int64 = 0
        for u in items {
            if let sz = try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize {
                total += Int64(sz)
            }
        }
        return total
    }

    func existingMediaFileNames() -> [String] {
        (try? FileManager.default.contentsOfDirectory(atPath: mediaDir.path)) ?? []
    }

    func importImageData(_ data: Data, ext: String = "jpg", mime: String = "image/jpeg") -> AttItem? {
        let id = UUID().uuidString.lowercased()
        let dest = draftDir.appendingPathComponent("\(id).\(ext)")
        do {
            try data.write(to: dest, options: .atomic)
        } catch {
            return nil
        }
        var a = AttItem(id: id, kind: MomentConst.IMAGE, path: dest.path, mime: mime)
        a.sizeBytes = Int64(data.count)
        a.sha256 = MomentCrypto.sha256Hex(data)
        if let img = UIImage(data: data) {
            a.width = Int(img.size.width * img.scale)
            a.height = Int(img.size.height * img.scale)
        }
        return a
    }

    func importVideoFile(_ sourceURL: URL) -> AttItem? {
        let id = UUID().uuidString.lowercased()
        let ext = sourceURL.pathExtension.isEmpty ? "mp4" : sourceURL.pathExtension.lowercased()
        let dest = draftDir.appendingPathComponent("\(id).\(ext)")
        do {
            if FileManager.default.fileExists(atPath: dest.path) {
                try FileManager.default.removeItem(at: dest)
            }
            try FileManager.default.copyItem(at: sourceURL, to: dest)
            let data = try Data(contentsOf: dest, options: .mappedIfSafe)
            var a = AttItem(id: id, kind: MomentConst.VIDEO, path: dest.path, mime: ext == "mov" ? "video/quicktime" : "video/mp4")
            a.sizeBytes = Int64(data.count)
            a.sha256 = MomentCrypto.sha256Hex(data)
            let asset = AVURLAsset(url: dest)
            let dur = CMTimeGetSeconds(asset.duration)
            if dur.isFinite && dur > 0 { a.durationMs = Int64(dur * 1000) }
            if let track = asset.tracks(withMediaType: .video).first {
                let sz = track.naturalSize.applying(track.preferredTransform)
                a.width = Int(abs(sz.width))
                a.height = Int(abs(sz.height))
            }
            return a
        } catch {
            return nil
        }
    }

    func fromRecordedAudio(_ url: URL, durationMs: Int64) -> AttItem? {
        guard let data = try? Data(contentsOf: url) else { return nil }
        let id = UUID().uuidString.lowercased()
        return AttItem(
            id: id,
            kind: MomentConst.AUDIO,
            path: url.path,
            mime: "audio/mp4",
            sha256: MomentCrypto.sha256Hex(data),
            durationMs: durationMs,
            sizeBytes: Int64(data.count)
        )
    }

    func promoteList(_ atts: inout [AttItem]) {
        for i in atts.indices {
            let p = atts[i].path
            guard !p.isEmpty else { continue }
            let src = p.hasPrefix("/") ? URL(fileURLWithPath: p) : mediaDir.appendingPathComponent(atts[i].fileName)
            if !FileManager.default.fileExists(atPath: src.path) {
                atts[i].path = atts[i].fileName
                continue
            }
            if src.deletingLastPathComponent().standardizedFileURL != mediaDir.standardizedFileURL {
                let ext = src.pathExtension.isEmpty ? extFor(mime: atts[i].mime, kind: atts[i].kind) : src.pathExtension
                let dest = mediaDir.appendingPathComponent("\(atts[i].id).\(ext)")
                if !FileManager.default.fileExists(atPath: dest.path) {
                    try? FileManager.default.copyItem(at: src, to: dest)
                }
                try? FileManager.default.removeItem(at: src)
                atts[i].path = dest.lastPathComponent
            } else {
                atts[i].path = src.lastPathComponent
            }
        }
    }

    func deleteUnusedFiles(_ entry: EntryItem, db: MomentDB) {
        for a in entry.allMediaAtts {
            let fn = a.fileName
            if !fn.isEmpty && !db.mediaUsed(fn) {
                try? FileManager.default.removeItem(at: mediaDir.appendingPathComponent(fn))
            }
        }
    }

    func thumbnail(for att: AttItem, maxSide: CGFloat = 240) -> UIImage? {
        let url = fileURL(att.path)
        let key = "\(url.path)#\(Int(maxSide))" as NSString
        if let cached = thumbCache.object(forKey: key) { return cached }
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }

        var result: UIImage?
        if att.kind == MomentConst.VIDEO || att.kind == MomentConst.LIVE_VIDEO {
            let asset = AVURLAsset(url: url)
            let gen = AVAssetImageGenerator(asset: asset)
            gen.appliesPreferredTrackTransform = true
            gen.maximumSize = CGSize(width: maxSide * 2, height: maxSide * 2)
            if let cg = try? gen.copyCGImage(at: .zero, actualTime: nil) {
                result = UIImage(cgImage: cg)
            }
        } else {
            result = UIImage(contentsOfFile: url.path)
        }
        if let img = result {
            thumbCache.setObject(img, forKey: key)
        }
        return result
    }

    /// 裁剪成 96x96 JPEG Base64 头像（与安卓 Avatar.java 完全一致）
    static func makeAvatarBase64(_ image: UIImage) -> String {
        let side: CGFloat = 96
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: side, height: side))
        let scaled = renderer.image { _ in
            let w = image.size.width
            let h = image.size.height
            let s = max(side / max(w, 1), side / max(h, 1))
            let nw = w * s
            let nh = h * s
            image.draw(in: CGRect(x: (side - nw) / 2, y: (side - nh) / 2, width: nw, height: nh))
        }
        guard let jpg = scaled.jpegData(compressionQuality: 0.82) else { return "" }
        return jpg.base64EncodedString()
    }

    /// 保存照片或视频到系统相册（点到才申请相册写入权限）
    func saveToPhotoLibrary(_ atts: [AttItem], completion: @escaping (Int) -> Void) {
        let mediaAtts = atts.filter { $0.kind == MomentConst.IMAGE || $0.kind == MomentConst.VIDEO || $0.kind == MomentConst.LIVE_STILL }
        guard !mediaAtts.isEmpty else {
            completion(0)
            return
        }
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            guard status == .authorized || status == .limited else {
                DispatchQueue.main.async { completion(0) }
                return
            }
            var saved = 0
            let group = DispatchGroup()
            for a in mediaAtts {
                let url = self.fileURL(a.path)
                guard FileManager.default.fileExists(atPath: url.path) else { continue }
                group.enter()
                PHPhotoLibrary.shared().performChanges({
                    if a.kind == MomentConst.VIDEO {
                        PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: url)
                    } else {
                        PHAssetChangeRequest.creationRequestForAssetFromImage(atFileURL: url)
                    }
                }) { ok, _ in
                    if ok { saved += 1 }
                    group.leave()
                }
            }
            group.notify(queue: .main) {
                completion(saved)
            }
        }
    }

    private func extFor(mime: String, kind: String) -> String {
        let m = mime.lowercased()
        if m.contains("png") { return "png" }
        if m.contains("gif") { return "gif" }
        if m.contains("heic") || m.contains("heif") { return "heic" }
        if m.contains("quicktime") || m.contains("mov") { return "mov" }
        if m.contains("mp4") || kind == MomentConst.VIDEO { return "mp4" }
        if m.contains("audio") || kind == MomentConst.AUDIO { return "m4a" }
        return "jpg"
    }
}

// MARK: - 语音录制与播放管理
final class AudioController: NSObject, ObservableObject, AVAudioPlayerDelegate {
    static let shared = AudioController()

    @Published var playingPath: String? = nil
    @Published var progress: Double = 0
    @Published var remainingMs: Int64 = 0

    private var player: AVAudioPlayer?
    private var recorder: AVAudioRecorder?
    private var recordStart: Date?
    private(set) var recordingURL: URL?
    private var playTimer: Timer?

    func togglePlay(url: URL, fallbackDurationMs: Int64) {
        if playingPath == url.path {
            stopPlay()
            return
        }
        stopPlay()
        guard FileManager.default.fileExists(atPath: url.path) else { return }
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
            try AVAudioSession.sharedInstance().setActive(true)
            let p = try AVAudioPlayer(contentsOf: url)
            p.delegate = self
            p.prepareToPlay()
            p.play()
            player = p
            playingPath = url.path
            let totalMs = p.duration > 0 ? Int64(p.duration * 1000) : fallbackDurationMs
            remainingMs = totalMs
            playTimer = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { [weak self] _ in
                guard let self = self, let pl = self.player, pl.isPlaying else { return }
                let dur = max(pl.duration, 0.1)
                self.progress = min(1.0, max(0, pl.currentTime / dur))
                self.remainingMs = max(0, Int64((dur - pl.currentTime) * 1000))
            }
        } catch {
            stopPlay()
        }
    }

    func stopPlay() {
        playTimer?.invalidate()
        playTimer = nil
        player?.stop()
        player = nil
        playingPath = nil
        progress = 0
    }

    func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        DispatchQueue.main.async { self.stopPlay() }
    }

    func requestAndStartRecord(onStarted: @escaping (Bool) -> Void) {
        stopPlay()
        AVAudioSession.sharedInstance().requestRecordPermission { granted in
            DispatchQueue.main.async {
                guard granted else {
                    onStarted(false)
                    return
                }
                let outURL = MediaStore.shared.draftDir.appendingPathComponent("voice-\(MomentPayload.nowMs()).m4a")
                let settings: [String: Any] = [
                    AVFormatIDKey: Int(kAudioFormatMPEG4AAC),
                    AVSampleRateKey: 44100,
                    AVNumberOfChannelsKey: 1,
                    AVEncoderBitRateKey: 96000,
                    AVEncoderAudioQualityKey: AVAudioQuality.high.rawValue
                ]
                do {
                    try AVAudioSession.sharedInstance().setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker])
                    try AVAudioSession.sharedInstance().setActive(true)
                    let rec = try AVAudioRecorder(url: outURL, settings: settings)
                    rec.isMeteringEnabled = true
                    rec.prepareToPlayIfNeeded()
                    if rec.record() {
                        self.recorder = rec
                        self.recordingURL = outURL
                        self.recordStart = Date()
                        onStarted(true)
                    } else {
                        onStarted(false)
                    }
                } catch {
                    onStarted(false)
                }
            }
        }
    }

    func currentAmplitude() -> CGFloat {
        guard let rec = recorder, rec.isRecording else { return 0.15 }
        rec.updateMeters()
        let power = rec.averagePower(forChannel: 0) // -160 ... 0 dB
        let normalized = pow(10.0, (0.05 * Double(power)))
        return CGFloat(min(1.0, max(0.14, normalized * 2.4)))
    }

    func elapsedMs() -> Int64 {
        guard let st = recordStart else { return 0 }
        return Int64(Date().timeIntervalSince(st) * 1000)
    }

    func stopRecord(keep: Bool) -> (URL, Int64)? {
        let ms = elapsedMs()
        let url = recordingURL
        recorder?.stop()
        recorder = nil
        recordStart = nil
        recordingURL = nil
        guard keep, ms >= 800, let u = url, FileManager.default.fileExists(atPath: u.path) else {
            if let u = url { try? FileManager.default.removeItem(at: u) }
            return nil
        }
        return (u, ms)
    }

    static func waveform(seed: String, bars: Int = 26) -> [CGFloat] {
        var hash: UInt64 = 5381
        for b in seed.utf8 { hash = ((hash << 5) &+ hash) &+ UInt64(b) }
        var out: [CGFloat] = []
        for i in 0..<bars {
            hash = hash &* 6364136223846793005 &+ 1442695040888963407
            let rand = Double((hash >> 33) & 0xFFFF) / 65535.0
            let base = 0.22 + 0.58 * abs(sin(Double(i) * 0.55))
            let val = max(0.14, min(1.0, base * (0.55 + 0.65 * rand)))
            out.append(CGFloat(val))
        }
        return out
    }
}

private extension AVAudioRecorder {
    func prepareToPlayIfNeeded() {
        _ = prepareToRecord()
    }
}
