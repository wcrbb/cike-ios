import SwiftUI
import UIKit
import PhotosUI
import UniformTypeIdentifiers

// MARK: - 富文本所见即所得编辑框（缓存最后选区范围，点 12 色或加粗绝不丢选区）
struct RichUITextView: UIViewRepresentable {
    @Binding var markedText: String
    @Binding var cachedSelection: NSRange
    let palette: ThemePalette

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> UITextView {
        let tv = UITextView()
        tv.backgroundColor = .clear
        tv.font = .systemFont(ofSize: 16)
        tv.textColor = UIColor(palette.ink)
        tv.delegate = context.coordinator
        tv.textContainerInset = UIEdgeInsets(top: 6, left: 2, bottom: 6, right: 2)
        tv.attributedText = RichText.nsAttributed(markedText, palette: palette, fontSize: 16)
        context.coordinator.lastAppliedMarked = markedText
        return tv
    }

    func updateUIView(_ uiView: UITextView, context: Context) {
        if context.coordinator.lastAppliedMarked != markedText {
            let oldSel = uiView.selectedRange
            uiView.attributedText = RichText.nsAttributed(markedText, palette: palette, fontSize: 16)
            context.coordinator.lastAppliedMarked = markedText
            let safeLoc = min(oldSel.location, uiView.attributedText.length)
            let safeLen = min(oldSel.length, max(0, uiView.attributedText.length - safeLoc))
            uiView.selectedRange = NSRange(location: safeLoc, length: safeLen)
        }
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        var parent: RichUITextView
        var lastAppliedMarked: String = ""

        init(_ parent: RichUITextView) {
            self.parent = parent
        }

        func textViewDidChange(_ textView: UITextView) {
            let serialized = RichText.serialize(textView.attributedText)
            lastAppliedMarked = serialized
            parent.markedText = serialized
        }

        func textViewDidChangeSelection(_ textView: UITextView) {
            let r = textView.selectedRange
            if r.length > 0 {
                parent.cachedSelection = r
            }
        }
    }
}

// MARK: - 微信式写记录 / 修改记录页
struct EditorView: View {
    @ObservedObject var vm: AppViewModel
    let editingId: String?

    @State private var draft = DraftItem()
    @State private var editingOriginEntry: EntryItem? = nil
    @State private var cachedSelection: NSRange = NSRange(location: 0, length: 0)
    @State private var quickInput: String = ""
    @State private var voiceMode: Bool = false
    @State private var showFormatBar: Bool = false
    @State private var showPlusMenu: Bool = false
    @State private var showPhotoPicker: Bool = false
    @State private var showCameraImage: Bool = false
    @State private var showCameraVideo: Bool = false
    @State private var showPermSheet: Bool = false
    @State private var showEditPermSheet: Bool = false
    @State private var showPlaceRename: Bool = false
    @State private var placeInput: String = ""

    // 语音按住说话状态
    @State private var isHoldingVoice: Bool = false
    @State private var holdCancel: Bool = false
    @State private var recElapsedMs: Int64 = 0
    @State private var recAmps: [CGFloat] = Array(repeating: 0.16, count: 20)
    @State private var recTimer: Timer? = nil
    @State private var pendingVoiceAtt: AttItem? = nil

    var palette: ThemePalette { vm.prefs.palette }
    var isEditingExisting: Bool { editingId != nil }

    var body: some View {
        ZStack {
            VStack(spacing: 0) {
                topBar

                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        Text("发到「\(vm.db.notebookName(vm.prefs.notebookId))」")
                            .font(.system(size: 12))
                            .foregroundColor(palette.muted)

                        if !isEditingExisting {
                            visibilityEntryRow
                            editPermEntryRow
                        } else {
                            VStack(alignment: .leading, spacing: 8) {
                                Text("最初发布的原稿与附件会完整保留在上方 · 本次修改作为最新版本展示在下方")
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.muted)

                                if let orig = editingOriginEntry, !orig.revisions.isEmpty {
                                    Button {
                                        loadFromOriginal(orig)
                                        vm.showToast("已填入最初原稿内容")
                                    } label: {
                                        Text("↺  填入最初原稿内容来改")
                                            .font(.system(size: 12, weight: .bold))
                                            .foregroundColor(palette.accent)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 7)
                                            .background(RoundedRectangle(cornerRadius: 8).fill(palette.soft))
                                    }
                                }
                            }
                        }

                        // 上方主草稿卡片
                        VStack(alignment: .leading, spacing: 10) {
                            ZStack(alignment: .topLeading) {
                                if RichText.strip(draft.text).isEmpty {
                                    Text("发送的内容会出现在这里，随时能改…")
                                        .font(.system(size: 16))
                                        .foregroundColor(palette.muted.opacity(0.6))
                                        .padding(.top, 12)
                                        .padding(.leading, 6)
                                }
                                RichUITextView(
                                    markedText: $draft.text,
                                    cachedSelection: $cachedSelection,
                                    palette: palette
                                )
                                .frame(minHeight: 150)
                                .onChange(of: draft.text) { _ in persistDraftIfNeeded() }
                            }

                            // 图片/视频附件横滚
                            let mediaAtts = draft.atts.filter { $0.kind != MomentConst.AUDIO }
                            if !mediaAtts.isEmpty {
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 8) {
                                        ForEach(mediaAtts) { a in
                                            ZStack(alignment: .topTrailing) {
                                                if let img = MediaStore.shared.thumbnail(for: a, maxSide: 180) {
                                                    Image(uiImage: img)
                                                        .resizable()
                                                        .scaledToFill()
                                                        .frame(width: 84, height: 84)
                                                        .cornerRadius(10)
                                                } else {
                                                    RoundedRectangle(cornerRadius: 10)
                                                        .fill(palette.line)
                                                        .frame(width: 84, height: 84)
                                                }
                                                Button {
                                                    draft.atts.removeAll { $0.id == a.id }
                                                    persistDraftIfNeeded()
                                                } label: {
                                                    Text("×")
                                                        .font(.system(size: 14, weight: .bold))
                                                        .foregroundColor(.white)
                                                        .frame(width: 22, height: 22)
                                                        .background(Circle().fill(Color.black.opacity(0.65)))
                                                }
                                                .padding(4)
                                            }
                                        }
                                    }
                                }
                            }

                            // 已加入草稿的语音条（一条一行）
                            ForEach(draft.atts.filter { $0.kind == MomentConst.AUDIO }) { a in
                                HStack(spacing: 8) {
                                    VoiceBarView(att: a, palette: palette)
                                    Button {
                                        draft.atts.removeAll { $0.id == a.id }
                                        persistDraftIfNeeded()
                                    } label: {
                                        Text("×")
                                            .font(.system(size: 16, weight: .bold))
                                            .foregroundColor(palette.danger)
                                            .frame(width: 30, height: 30)
                                    }
                                }
                            }

                            // 位置条
                            if draft.hasLocation {
                                HStack {
                                    Button {
                                        placeInput = draft.address ?? ""
                                        showPlaceRename = true
                                    } label: {
                                        Text("⌖  \((draft.address ?? "").isEmpty ? "已记录位置 · 点一下命名" : (draft.address ?? ""))")
                                            .font(.system(size: 12, weight: .semibold))
                                            .foregroundColor(palette.accent)
                                    }
                                    Spacer()
                                    Button("移除") {
                                        draft.hasLocation = false
                                        draft.lat = nil
                                        draft.lon = nil
                                        draft.address = nil
                                        persistDraftIfNeeded()
                                    }
                                    .font(.system(size: 12))
                                    .foregroundColor(palette.muted)
                                }
                                .padding(10)
                                .background(RoundedRectangle(cornerRadius: 10).fill(palette.bg))
                            }
                        }
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 16).fill(palette.card))
                    }
                    .padding(16)
                }

                // 录好待发送试听条
                if let pendingAudio = pendingVoiceAtt {
                    HStack(spacing: 8) {
                        VoiceBarView(att: pendingAudio, palette: palette)
                        Button {
                            try? FileManager.default.removeItem(atPath: pendingAudio.path)
                            pendingVoiceAtt = nil
                        } label: {
                            Text("×")
                                .font(.system(size: 18, weight: .bold))
                                .foregroundColor(palette.danger)
                                .frame(width: 32, height: 32)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 6)
                    .background(palette.card)
                }

                // 悬浮 12 色富文本格式面板
                if showFormatBar {
                    formatToolbar
                }

                // ＋ 展开面板
                if showPlusMenu {
                    plusPanel
                }

                // 底部微信式输入栏
                bottomWeChatBar
            }
            .background(palette.bg.ignoresSafeArea())

            // 居中微信式录音浮层
            if isHoldingVoice {
                recordingOverlay
            }
        }
        .onAppear {
            setupInitialData()
        }
        .sheet(isPresented: $showPermSheet) {
            VisibilityPermSheet(
                vm: vm,
                entry: nil,
                draftVis: $draft.visibility,
                draftSharedTo: $draft.sharedTo,
                draftEditableTo: $draft.editableTo,
                draftEditAll: $draft.editAll,
                isPostPublish: false
            )
        }
        .sheet(isPresented: $showEditPermSheet) {
            EditPermissionSheet(
                vm: vm,
                entry: nil,
                draftVis: $draft.visibility,
                draftEditableTo: $draft.editableTo,
                draftEditAll: $draft.editAll,
                isPostPublish: false
            )
        }
        .sheet(isPresented: $showPhotoPicker) {
            MultiMediaPicker(vm: vm) { picked in
                draft.atts.append(contentsOf: picked)
                persistDraftIfNeeded()
            }
        }
        .fullScreenCover(isPresented: $showCameraImage) {
            CameraCaptureView(videoMode: false, vm: vm) { att in
                if let a = att {
                    draft.atts.append(a)
                    persistDraftIfNeeded()
                }
            }
            .ignoresSafeArea()
        }
        .fullScreenCover(isPresented: $showCameraVideo) {
            CameraCaptureView(videoMode: true, vm: vm) { att in
                if let a = att {
                    draft.atts.append(a)
                    persistDraftIfNeeded()
                }
            }
            .ignoresSafeArea()
        }
        .alert("地点名字", isPresented: $showPlaceRename) {
            TextField("输入地点名称", text: $placeInput)
            Button("取消", role: .cancel) {}
            Button("确定") {
                draft.address = placeInput.trimmingCharacters(in: .whitespacesAndNewlines)
                persistDraftIfNeeded()
            }
        }
    }

    // MARK: - 顶部栏与权限入口
    private var topBar: some View {
        HStack(spacing: 10) {
            Button {
                vm.goBack()
            } label: {
                Text("‹")
                    .font(.system(size: 22, weight: .medium))
                    .foregroundColor(palette.ink)
                    .frame(width: 36, height: 36)
                    .background(RoundedRectangle(cornerRadius: 10).fill(palette.card))
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Text(isEditingExisting ? "修改这一条" : "新的一条")
                .font(.system(size: 19, weight: .bold))
                .foregroundColor(palette.ink)

            Spacer()

            Button {
                doPublish()
            } label: {
                Text(isEditingExisting ? "保存修改" : "发布")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(.white)
                    .padding(.horizontal, 18)
                    .frame(height: 34)
                    .background(RoundedRectangle(cornerRadius: 9).fill(palette.accent))
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    private var visibilityEntryRow: some View {
        Button {
            showPermSheet = true
        } label: {
            HStack {
                Text("👥  谁可以看这一条")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(palette.ink)
                Spacer()
                Text(draftVisibilityLabel)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(palette.accent)
                Text("›").foregroundColor(palette.accent)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .background(RoundedRectangle(cornerRadius: 12).fill(palette.card))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var editPermEntryRow: some View {
        Button {
            showEditPermSheet = true
        } label: {
            HStack {
                Text("✎  谁可以修改")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(palette.ink)
                Spacer()
                Text(draftEditLabel)
                    .font(.system(size: 13))
                    .foregroundColor(palette.muted)
                Text("›").foregroundColor(palette.accent)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .background(RoundedRectangle(cornerRadius: 12).fill(palette.card))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var draftVisibilityLabel: String {
        if draft.visibility == MomentConst.VIS_ALL { return "所有人可看" }
        if draft.visibility == MomentConst.VIS_PRIVATE { return "仅本人私密" }
        if draft.visibility == MomentConst.VIS_MEMBERS {
            let n = draft.sharedTo.split(separator: ",").filter { !$0.isEmpty }.count
            return "指定 \(n) 台设备"
        }
        return "本人设备可看（默认）"
    }

    private var draftEditLabel: String {
        if draft.editAll { return "全群可改" }
        let n = draft.editableTo.split(separator: ",").filter { !$0.isEmpty }.count
        return n > 0 ? "本人设备 + \(n) 台外人" : "本人设备均可改"
    }

    // MARK: - 12 色富文本格式条
    private var formatToolbar: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                fmtChip("B 加粗") { applyStyle(kind: .bold) }
                fmtChip("U 画线") { applyStyle(kind: .underline) }
                fmtChip("荧光") { applyStyle(kind: .highlight) }
                fmtChip("默认色") { applyStyle(kind: .color(nil)) }
                Spacer()
                Button("收起") { showFormatBar = false }
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
            }

            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 6), spacing: 8) {
                ForEach(0..<RichText.colors.count, id: \.self) { idx in
                    let hex = RichText.colors[idx]
                    Button {
                        applyStyle(kind: .color(hex))
                    } label: {
                        RoundedRectangle(cornerRadius: 7)
                            .fill(Color(hex: hex))
                            .frame(height: 28)
                            .overlay(
                                Text(RichText.colorNames[idx])
                                    .font(.system(size: 10, weight: .bold))
                                    .foregroundColor(.white)
                            )
                    }
                }
            }
        }
        .padding(12)
        .background(palette.card)
        .overlay(Divider(), alignment: .top)
    }

    private func fmtChip(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12, weight: .bold))
                .foregroundColor(palette.accent)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(RoundedRectangle(cornerRadius: 8).fill(palette.soft))
        }
    }

    private enum StyleOp {
        case bold
        case underline
        case highlight
        case color(UInt32?)
    }

    private func applyStyle(kind: StyleOp) {
        let attr = RichText.nsAttributed(draft.text, palette: palette, fontSize: 16)
        guard cachedSelection.length > 0,
              cachedSelection.location + cachedSelection.length <= attr.length else {
            vm.showToast("请先在上方草稿框里长按选中一段文字")
            return
        }
        let range = cachedSelection
        switch kind {
        case .bold:
            var hasBold = false
            attr.enumerateAttribute(.font, in: range) { v, _, _ in
                if let f = v as? UIFont, f.fontDescriptor.symbolicTraits.contains(.traitBold) { hasBold = true }
            }
            attr.addAttribute(.font, value: hasBold ? UIFont.systemFont(ofSize: 16) : UIFont.boldSystemFont(ofSize: 16), range: range)

        case .underline:
            var hasU = false
            attr.enumerateAttribute(.underlineStyle, in: range) { v, _, _ in
                if ((v as? Int) ?? 0) != 0 { hasU = true }
            }
            if hasU { attr.removeAttribute(.underlineStyle, range: range) }
            else { attr.addAttribute(.underlineStyle, value: NSUnderlineStyle.single.rawValue, range: range) }

        case .highlight:
            var hasH = false
            attr.enumerateAttribute(RichText.highlightKey, in: range) { v, _, _ in
                if (v as? Bool) == true { hasH = true }
            }
            if hasH {
                attr.removeAttribute(.backgroundColor, range: range)
                attr.removeAttribute(RichText.highlightKey, range: range)
            } else {
                attr.addAttribute(.backgroundColor, value: UIColor(palette.soft), range: range)
                attr.addAttribute(RichText.highlightKey, value: true, range: range)
            }

        case .color(let hexOpt):
            attr.removeAttribute(RichText.colorHexKey, range: range)
            if let hex = hexOpt {
                let r = CGFloat((hex >> 16) & 0xFF) / 255.0
                let g = CGFloat((hex >> 8) & 0xFF) / 255.0
                let b = CGFloat(hex & 0xFF) / 255.0
                attr.addAttribute(.foregroundColor, value: UIColor(red: r, green: g, blue: b, alpha: 1.0), range: range)
                attr.addAttribute(RichText.colorHexKey, value: NSNumber(value: hex), range: range)
            } else {
                attr.addAttribute(.foregroundColor, value: UIColor(palette.ink), range: range)
            }
        }
        draft.text = RichText.serialize(attr)
        persistDraftIfNeeded()
    }

    // MARK: - ＋ 面板与底部微信输入栏
    private var plusPanel: some View {
        HStack(spacing: 12) {
            plusItem(icon: "🖼️", label: "相册") {
                showPlusMenu = false
                vm.markTransientLeave()
                showPhotoPicker = true
            }
            plusItem(icon: "📷", label: "拍照") {
                showPlusMenu = false
                vm.markTransientLeave()
                showCameraImage = true
            }
            plusItem(icon: "🎥", label: "录像") {
                showPlusMenu = false
                vm.markTransientLeave()
                showCameraVideo = true
            }
            plusItem(icon: "⌖", label: "位置") {
                showPlusMenu = false
                fetchSingleLocation()
            }
            plusItem(icon: "Aa", label: "文字格式") {
                showPlusMenu = false
                showFormatBar.toggle()
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity)
        .background(palette.card)
        .overlay(Divider(), alignment: .top)
    }

    private func plusItem(icon: String, label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Text(icon)
                    .font(.system(size: 20, weight: .bold))
                    .frame(width: 46, height: 46)
                    .background(RoundedRectangle(cornerRadius: 12).fill(palette.bg))
                Text(label)
                    .font(.system(size: 11))
                    .foregroundColor(palette.ink)
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.plain)
    }

    private var hasPendingInput: Bool {
        !quickInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || pendingVoiceAtt != nil
    }

    private var bottomWeChatBar: some View {
        HStack(spacing: 8) {
            Button {
                voiceMode.toggle()
                showPlusMenu = false
            } label: {
                Text(voiceMode ? "⌨️" : "🎤")
                    .font(.system(size: 20))
                    .frame(width: 38, height: 38)
                    .background(RoundedRectangle(cornerRadius: 10).fill(palette.bg))
            }

            if voiceMode {
                Text(isHoldingVoice ? (holdCancel ? "松开取消" : "● 录音中 · 松手结束") : (pendingVoiceAtt != nil ? "已录好 · 点右侧发送加入" : "按住 说话"))
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(holdCancel ? palette.danger : palette.ink)
                    .frame(maxWidth: .infinity)
                    .frame(height: 40)
                    .background(RoundedRectangle(cornerRadius: 10).fill(isHoldingVoice ? palette.soft : palette.bg))
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { val in
                                if !isHoldingVoice {
                                    beginHoldRecord()
                                }
                                holdCancel = (val.translation.height < -65)
                            }
                            .onEnded { _ in
                                finishHoldRecord(keep: !holdCancel)
                            }
                    )
            } else {
                TextField("输入一句话，点发送加进上方草稿…", text: $quickInput)
                    .padding(.horizontal, 12)
                    .frame(height: 40)
                    .background(RoundedRectangle(cornerRadius: 10).fill(palette.bg))
            }

            Button {
                showPlusMenu.toggle()
                if showPlusMenu { showFormatBar = false }
            } label: {
                Text("＋")
                    .font(.system(size: 22, weight: .bold))
                    .foregroundColor(palette.ink)
                    .frame(width: 38, height: 38)
                    .background(RoundedRectangle(cornerRadius: 10).fill(palette.bg))
            }

            if hasPendingInput {
                Button {
                    doSendIntoDraft()
                } label: {
                    Text("发送")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 12)
                        .frame(height: 38)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.accent))
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(palette.card)
        .overlay(Divider(), alignment: .top)
    }

    private var recordingOverlay: some View {
        ZStack {
            Color(uiColor: holdCancel ? UIColor(red: 0.25, green: 0.08, blue: 0.08, alpha: 0.55) : UIColor.black.withAlphaComponent(0.38))
                .ignoresSafeArea()
            VStack(spacing: 10) {
                Text("🎤").font(.system(size: 36))
                Text(MomentFmt.duration(recElapsedMs))
                    .font(.system(size: 22, weight: .bold))
                    .foregroundColor(.white)
                HStack(spacing: 3) {
                    ForEach(0..<recAmps.count, id: \.self) { i in
                        Capsule()
                            .fill(Color(hex: 0x9C8CFF))
                            .frame(width: 4, height: max(4, recAmps[i] * 34))
                    }
                }
                .frame(height: 36)
                Text(holdCancel ? "松开手指，取消这段录音" : "松手结束 · 上滑取消")
                    .font(.system(size: 13))
                    .foregroundColor(holdCancel ? Color(hex: 0xFF8A80) : Color(white: 0.86))
            }
            .padding(.horizontal, 28)
            .padding(.vertical, 22)
            .background(RoundedRectangle(cornerRadius: 18).fill(Color(white: 0.16, opacity: 0.92)))
        }
        .allowsHitTesting(false)
    }

    // MARK: - 录音与发送发布逻辑
    private func beginHoldRecord() {
        isHoldingVoice = true
        holdCancel = false
        recElapsedMs = 0
        vm.markTransientLeave()
        AudioController.shared.requestAndStartRecord { ok in
            guard ok else {
                isHoldingVoice = false
                vm.showToast("无法录音，请在系统设置允许麦克风权限")
                return
            }
            if !isHoldingVoice {
                _ = AudioController.shared.stopRecord(keep: false)
                return
            }
            recTimer?.invalidate()
            recTimer = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { _ in
                let ms = AudioController.shared.elapsedMs()
                recElapsedMs = ms
                var next = recAmps
                next.removeFirst()
                next.append(AudioController.shared.currentAmplitude())
                recAmps = next
                if ms >= 60_000 {
                    finishHoldRecord(keep: true)
                }
            }
        }
    }

    private func finishHoldRecord(keep: Bool) {
        guard isHoldingVoice else { return }
        isHoldingVoice = false
        recTimer?.invalidate()
        recTimer = nil
        if let (url, ms) = AudioController.shared.stopRecord(keep: keep) {
            if let old = pendingVoiceAtt { try? FileManager.default.removeItem(atPath: old.path) }
            pendingVoiceAtt = MediaStore.shared.fromRecordedAudio(url, durationMs: ms)
        } else {
            vm.showToast(keep ? "说话时间太短" : "已取消录音")
        }
        holdCancel = false
    }

    private func doSendIntoDraft() {
        let trimmed = quickInput.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty {
            let escaped = RichText.escape(trimmed)
            if draft.text.isEmpty {
                draft.text = escaped
            } else {
                draft.text += "\n" + escaped
            }
            quickInput = ""
        }
        if let pv = pendingVoiceAtt {
            draft.atts.append(pv)
            pendingVoiceAtt = nil
        }
        persistDraftIfNeeded()
    }

    private func doPublish() {
        if isHoldingVoice {
            vm.showToast("先松开录音再发布")
            return
        }
        if hasPendingInput {
            doSendIntoDraft()
        }
        if draft.isEmpty {
            vm.showToast("写点什么，或加一张照片 / 一段语音再发布")
            return
        }
        if let eid = editingId {
            vm.saveEdit(entryId: eid, draft: draft)
        } else {
            vm.publishNew(draft)
        }
    }

    private func fetchSingleLocation() {
        vm.markTransientLeave()
        vm.showToast("正在获取当前位置…")
        GeoService.shared.requestSingleLocation { loc in
            guard let loc = loc else {
                vm.showToast("未能获取到位置，请检查定位权限")
                return
            }
            draft.hasLocation = true
            draft.lat = loc.coordinate.latitude
            draft.lon = loc.coordinate.longitude
            draft.accuracy = Float(loc.horizontalAccuracy)
            draft.locationAt = MomentPayload.nowMs()
            persistDraftIfNeeded()
            if vm.prefs.hasAmapKey {
                GeoService.resolvePlace(lat: loc.coordinate.latitude, lon: loc.coordinate.longitude, apiKey: vm.prefs.amapKey) { place in
                    if let p = place, !p.isEmpty {
                        draft.address = p
                        persistDraftIfNeeded()
                    }
                }
            }
        }
    }

    // MARK: - 初始化与草稿持久化
    private func setupInitialData() {
        if let eid = editingId, let e = vm.db.entry(eid) {
            editingOriginEntry = e
            if let latest = e.latestRevision {
                draft.text = latest.text
                draft.atts = latest.atts
                draft.hasLocation = latest.hasLocation
                draft.lat = latest.lat
                draft.lon = latest.lon
                draft.accuracy = latest.accuracy
                draft.address = latest.address
                draft.locationAt = latest.locationAt
            } else {
                loadFromOriginal(e)
            }
            draft.visibility = e.visibility
            draft.sharedTo = e.sharedTo
            draft.editableTo = e.editableTo
            draft.editAll = e.editAll
        } else {
            loadSavedDraft()
        }
    }

    private func loadFromOriginal(_ e: EntryItem) {
        draft.text = e.text
        draft.atts = e.atts
        draft.hasLocation = e.hasLocation
        draft.lat = e.lat
        draft.lon = e.lon
        draft.accuracy = e.accuracy
        draft.address = e.address
        draft.locationAt = e.locationAt
    }

    private func persistDraftIfNeeded() {
        guard !isEditingExisting else { return }
        var obj: [String: Any] = [
            "text": draft.text,
            "has_location": draft.hasLocation,
            "visibility": draft.visibility,
            "shared_to": draft.sharedTo,
            "editable_to": draft.editableTo,
            "edit_all": draft.editAll,
            "atts": draft.atts.map { MomentPayload.attDict($0, keepFullPath: true) }
        ]
        if draft.hasLocation, let la = draft.lat, let lo = draft.lon {
            obj["lat"] = la
            obj["lon"] = lo
            obj["accuracy"] = Double(draft.accuracy)
            obj["location_at"] = draft.locationAt
            obj["address"] = draft.address ?? ""
        }
        if let d = try? JSONSerialization.data(withJSONObject: obj),
           let s = String(data: d, encoding: .utf8) {
            vm.prefs.draftJson = s
        }
    }

    private func loadSavedDraft() {
        let raw = vm.prefs.draftJson
        guard !raw.isEmpty,
              let data = raw.data(using: .utf8),
              let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return }
        draft.text = (o["text"] as? String) ?? ""
        draft.hasLocation = (o["has_location"] as? Bool) ?? false
        if draft.hasLocation {
            draft.lat = MomentPayload.doubleOpt(o["lat"])
            draft.lon = MomentPayload.doubleOpt(o["lon"])
            draft.accuracy = Float(MomentPayload.doubleOpt(o["accuracy"]) ?? 0)
            draft.locationAt = MomentPayload.int64Val(o["location_at"])
            draft.address = o["address"] as? String
        }
        draft.visibility = (o["visibility"] as? String) ?? MomentConst.VIS_OWNERS
        draft.sharedTo = (o["shared_to"] as? String) ?? ""
        draft.editableTo = (o["editable_to"] as? String) ?? ""
        draft.editAll = (o["edit_all"] as? Bool) ?? false
        if let arr = o["atts"] as? [[String: Any]] {
            var loaded: [AttItem] = []
            for (idx, item) in arr.enumerated() {
                var a = MomentPayload.parseAtt(item, entryId: "", defaultOrder: idx)
                if let full = item["path"] as? String, FileManager.default.fileExists(atPath: full) {
                    a.path = full
                    loaded.append(a)
                }
            }
            draft.atts = loaded
        }
    }
}

// MARK: - 系统相册多选（照片 + 视频，最多 9 个）
struct MultiMediaPicker: UIViewControllerRepresentable {
    let vm: AppViewModel
    let onPicked: ([AttItem]) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var cfg = PHPickerConfiguration()
        cfg.selectionLimit = 9
        cfg.filter = .any(of: [.images, .videos])
        let picker = PHPickerViewController(configuration: cfg)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: PHPickerViewController, context: Context) {}

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        let parent: MultiMediaPicker
        init(_ parent: MultiMediaPicker) { self.parent = parent }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            parent.dismiss()
            guard !results.isEmpty else { return }
            var collected: [AttItem] = []
            let group = DispatchGroup()

            for r in results {
                let prov = r.itemProvider
                if prov.hasItemConformingToTypeIdentifier(UTType.movie.identifier) {
                    group.enter()
                    prov.loadFileRepresentation(forTypeIdentifier: UTType.movie.identifier) { url, _ in
                        if let u = url, let att = MediaStore.shared.importVideoFile(u) {
                            DispatchQueue.main.async { collected.append(att) }
                        }
                        group.leave()
                    }
                } else if prov.canLoadObject(ofClass: UIImage.self) {
                    group.enter()
                    prov.loadObject(ofClass: UIImage.self) { obj, _ in
                        if let img = obj as? UIImage,
                           let jpg = img.jpegData(compressionQuality: 0.9),
                           let att = MediaStore.shared.importImageData(jpg, ext: "jpg", mime: "image/jpeg") {
                            DispatchQueue.main.async { collected.append(att) }
                        }
                        group.leave()
                    }
                }
            }
            group.notify(queue: .main) {
                self.parent.onPicked(collected)
            }
        }
    }
}

// MARK: - 系统相机拍照 / 录像
struct CameraCaptureView: UIViewControllerRepresentable {
    let videoMode: Bool
    let vm: AppViewModel
    let onCaptured: (AttItem?) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        if UIImagePickerController.isSourceTypeAvailable(.camera) {
            picker.sourceType = .camera
            if videoMode, let types = UIImagePickerController.availableMediaTypes(for: .camera), types.contains(UTType.movie.identifier) {
                picker.mediaTypes = [UTType.movie.identifier]
                picker.videoQuality = .typeHigh
            }
        } else {
            picker.sourceType = .photoLibrary
        }
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIImagePickerController, context: Context) {}

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: CameraCaptureView
        init(_ parent: CameraCaptureView) { self.parent = parent }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            parent.dismiss()
            parent.onCaptured(nil)
        }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            parent.dismiss()
            if let mediaURL = info[.mediaURL] as? URL {
                parent.onCaptured(MediaStore.shared.importVideoFile(mediaURL))
            } else if let img = info[.originalImage] as? UIImage,
                      let jpg = img.jpegData(compressionQuality: 0.9) {
                parent.onCaptured(MediaStore.shared.importImageData(jpg, ext: "jpg", mime: "image/jpeg"))
            } else {
                parent.onCaptured(nil)
            }
        }
    }
}
