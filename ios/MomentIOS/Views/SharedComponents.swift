import SwiftUI
import UIKit

// MARK: - 圆形头像（支持上传头像 Base64 或设备首字彩色圆底，与安卓 Avatar.java 对齐）
struct AvatarCircleView: View {
    let base64: String
    let seed: String
    let label: String
    let size: CGFloat

    private static let paletteColors: [UInt32] = [
        0x6C5CE7, 0x2E86DE, 0x10AC84, 0xE17055,
        0xD63031, 0x8E44AD, 0x16A085, 0xD35400
    ]

    var body: some View {
        if !base64.isEmpty,
           let data = Data(base64Encoded: base64),
           let uiImg = UIImage(data: data) {
            Image(uiImage: uiImg)
                .resizable()
                .scaledToFill()
                .frame(width: size, height: size)
                .clipShape(Circle())
        } else {
            let color = Self.colorForSeed(seed.isEmpty ? label : seed)
            let ch = label.trimmingCharacters(in: .whitespacesAndNewlines).first.map(String.init) ?? "我"
            ZStack {
                Circle().fill(Color(hex: color))
                Text(ch)
                    .font(.system(size: size * 0.44, weight: .bold))
                    .foregroundColor(.white)
            }
            .frame(width: size, height: size)
        }
    }

    private static func colorForSeed(_ s: String) -> UInt32 {
        var h = 0
        for b in s.utf8 { h = (h &* 31 &+ Int(b)) & 0x7fffffff }
        return paletteColors[h % paletteColors.count]
    }
}

// MARK: - 微信式语音条（整条可点、波形着色进度、秒数倒计时，与安卓 VoiceBar.java 对齐）
struct VoiceBarView: View {
    let att: AttItem
    let palette: ThemePalette
    @ObservedObject private var audio = AudioController.shared

    var body: some View {
        let url = MediaStore.shared.fileURL(att.path)
        let isPlaying = (audio.playingPath == url.path)
        let bars = AudioController.waveform(seed: att.fileName.isEmpty ? att.id : att.fileName, bars: 26)
        let displayMs = isPlaying ? audio.remainingMs : att.durationMs
        let sec = max(1, Int((displayMs + 500) / 1000))

        Button {
            audio.togglePlay(url: url, fallbackDurationMs: att.durationMs)
        } label: {
            HStack(spacing: 10) {
                Text(isPlaying ? "■" : "▶")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.accent)
                    .frame(width: 24)

                GeometryReader { geo in
                    let count = bars.count
                    let gap: CGFloat = 2.5
                    let w = max(2, (geo.size.width - gap * CGFloat(count - 1)) / CGFloat(count))
                    HStack(alignment: .center, spacing: gap) {
                        ForEach(0..<count, id: \.self) { idx in
                            let ratio = Double(idx) / Double(max(1, count))
                            let active = isPlaying && ratio <= audio.progress
                            Capsule()
                                .fill(active ? palette.accent : palette.accent.opacity(0.32))
                                .frame(width: w, height: max(4, bars[idx] * geo.size.height))
                        }
                    }
                    .frame(maxHeight: .infinity, alignment: .center)
                }
                .frame(height: 22)

                Text("\(sec)″")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(palette.ink)
                    .frame(minWidth: 32, alignment: .trailing)
            }
            .padding(.horizontal, 12)
            .frame(height: 44)
            .background(
                RoundedRectangle(cornerRadius: 11)
                    .fill(palette.soft)
            )
        }
        .buttonStyle(.plain)
    }
}

// MARK: - 图片 / 视频横排缩略图行
struct MediaStripView: View {
    let entry: EntryItem
    let atts: [AttItem]
    let palette: ThemePalette
    let thumbSize: CGFloat
    let onTap: (AttItem) -> Void

    var body: some View {
        let visual = atts.filter {
            $0.kind == MomentConst.IMAGE || $0.kind == MomentConst.VIDEO || $0.kind == MomentConst.LIVE_STILL
        }
        if !visual.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(visual) { a in
                        Button {
                            onTap(a)
                        } label: {
                            ZStack(alignment: .bottomLeading) {
                                if let uiImg = MediaStore.shared.thumbnail(for: a, maxSide: thumbSize * 2) {
                                    Image(uiImage: uiImg)
                                        .resizable()
                                        .scaledToFill()
                                        .frame(width: thumbSize, height: thumbSize)
                                        .clipped()
                                } else {
                                    Rectangle()
                                        .fill(palette.line)
                                        .frame(width: thumbSize, height: thumbSize)
                                        .overlay(
                                            Image(systemName: a.kind == MomentConst.VIDEO ? "video.fill" : "photo")
                                                .foregroundColor(palette.muted)
                                        )
                                }

                                if a.kind == MomentConst.VIDEO {
                                    Text("▶ 视频")
                                        .font(.system(size: 10, weight: .bold))
                                        .foregroundColor(.white)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 3)
                                        .background(Color.black.opacity(0.65))
                                        .cornerRadius(6)
                                        .padding(5)
                                }
                            }
                            .frame(width: thumbSize, height: thumbSize)
                            .cornerRadius(10)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }
}

// MARK: - 「谁可以看这一条 / 权限」弹窗（与安卓 VisDialog.java + EditPermDialog.java 一致）
struct VisibilityPermSheet: View {
    @ObservedObject var vm: AppViewModel
    let entry: EntryItem?
    @Binding var draftVis: String
    @Binding var draftSharedTo: String
    @Binding var draftEditableTo: String
    @Binding var draftEditAll: Bool
    let isPostPublish: Bool
    @Environment(\.dismiss) private var dismiss

    @State private var showMemberPicker = false
    @State private var showEditPermPicker = false
    @State private var showDeliveryList = false
    @State private var pickedMembers: Set<String> = []

    var palette: ThemePalette { vm.prefs.palette }

    var otherDevices: [DeviceItem] {
        vm.db.devices(activeOnly: true).filter { $0.id != vm.prefs.deviceId }
    }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(spacing: 10) {
                    optionRow(title: "本人设备可看（默认）", subtitle: "自动同步到你自己的所有手机与平板；外人需「全部可看」权限才可见", selected: currentVis == MomentConst.VIS_OWNERS) {
                        selectVis(MomentConst.VIS_OWNERS, shared: "")
                    }
                    optionRow(title: "仅本人私密", subtitle: "只在本人设备间保留，任何外人设备一律不可看", selected: currentVis == MomentConst.VIS_PRIVATE) {
                        selectVis(MomentConst.VIS_PRIVATE, shared: "")
                    }
                    optionRow(title: "指定外人设备可看", subtitle: "本人设备照常可见，并从名册勾选允许查看的外人设备", selected: currentVis == MomentConst.VIS_MEMBERS) {
                        pickedMembers = Set(currentShared.split(separator: ",").map(String.init))
                        showMemberPicker = true
                    }
                    optionRow(title: "所有人全部可看", subtitle: "本人设备与群内所有外人设备均可看", selected: currentVis == MomentConst.VIS_ALL) {
                        selectVis(MomentConst.VIS_ALL, shared: "")
                    }

                    Divider().padding(.vertical, 6)

                    optionRow(title: "✎  谁可以修改这一条", subtitle: editPermSummary, selected: false) {
                        showEditPermPicker = true
                    }

                    if isPostPublish, let e = entry {
                        let delivCount = vm.db.deliveries(entryId: e.id).count
                        optionRow(title: "👁  已送达名单", subtitle: "已送达 \(delivCount) 台 · 点开看名单", selected: false) {
                            showDeliveryList = true
                        }
                    }
                }
                .padding(16)
            }
            .background(palette.bg.ignoresSafeArea())
            .navigationTitle("谁可以看这一条")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
            .sheet(isPresented: $showMemberPicker) {
                memberPickerSheet
            }
            .sheet(isPresented: $showEditPermPicker) {
                EditPermissionSheet(
                    vm: vm,
                    entry: entry,
                    draftVis: $draftVis,
                    draftEditableTo: $draftEditableTo,
                    draftEditAll: $draftEditAll,
                    isPostPublish: isPostPublish
                )
            }
            .sheet(isPresented: $showDeliveryList) {
                if let e = entry {
                    DeliveryListSheet(vm: vm, entry: e)
                }
            }
        }
    }

    private var currentVis: String {
        if isPostPublish, let e = entry, let fresh = vm.db.entry(e.id) { return fresh.visibility }
        return draftVis
    }

    private var currentShared: String {
        if isPostPublish, let e = entry, let fresh = vm.db.entry(e.id) { return fresh.sharedTo }
        return draftSharedTo
    }

    private var editPermSummary: String {
        if isPostPublish, let e = entry, let fresh = vm.db.entry(e.id) {
            if fresh.editAll { return "所有设备均可修改 · 点一下可收回外人修改权" }
            let n = fresh.editableTo.split(separator: ",").filter { !$0.isEmpty }.count
            return n > 0 ? "本人设备 + 已授权 \(n) 台外人可改" : "本人设备均可改 · 外人默认不可改"
        } else {
            if draftEditAll { return "所有设备均可修改" }
            let n = draftEditableTo.split(separator: ",").filter { !$0.isEmpty }.count
            return n > 0 ? "本人设备 + 已授权 \(n) 台外人可改" : "本人设备均可改 · 外人默认不可改"
        }
    }

    private func selectVis(_ vis: String, shared: String) {
        if isPostPublish, let e = entry {
            vm.applyVisibility(entry: e, visibility: vis, sharedTo: shared)
        } else {
            draftVis = vis
            draftSharedTo = shared
            if vis == MomentConst.VIS_PRIVATE {
                draftEditableTo = ""
                draftEditAll = false
            }
        }
        dismiss()
    }

    private func optionRow(title: String, subtitle: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(palette.ink)
                    Text(subtitle)
                        .font(.system(size: 12))
                        .foregroundColor(palette.muted)
                }
                Spacer()
                if selected {
                    Text("✓")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(palette.accent)
                } else {
                    Text("›")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(palette.accent)
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 12).fill(palette.card))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var memberPickerSheet: some View {
        NavigationView {
            VStack(spacing: 12) {
                if otherDevices.isEmpty {
                    VStack(spacing: 14) {
                        Text("名册里还没有其它设备。")
                            .font(.system(size: 15))
                            .foregroundColor(palette.ink)
                        Button("去设备管理添加设备") {
                            showMemberPicker = false
                            dismiss()
                            vm.navigate(.subDevices)
                        }
                        .padding(.horizontal, 18)
                        .padding(.vertical, 10)
                        .background(palette.accent)
                        .foregroundColor(.white)
                        .cornerRadius(10)
                    }
                    .frame(maxHeight: .infinity)
                } else {
                    List(otherDevices) { dev in
                        Button {
                            if pickedMembers.contains(dev.id) { pickedMembers.remove(dev.id) }
                            else { pickedMembers.insert(dev.id) }
                        } label: {
                            HStack(spacing: 12) {
                                AvatarCircleView(base64: dev.avatar, seed: dev.id, label: dev.name, size: 32)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(dev.name).font(.system(size: 15, weight: .medium)).foregroundColor(palette.ink)
                                    if !dev.fingerprint.isEmpty {
                                        Text(dev.fingerprint).font(.system(size: 11)).foregroundColor(palette.muted)
                                    }
                                }
                                Spacer()
                                Image(systemName: pickedMembers.contains(dev.id) ? "checkmark.circle.fill" : "circle")
                                    .foregroundColor(palette.accent)
                            }
                        }
                    }
                    .listStyle(.insetGrouped)
                }
            }
            .navigationTitle("指定给谁看")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { showMemberPicker = false }
                }
                if !otherDevices.isEmpty {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("确定") {
                            let joined = pickedMembers.sorted().joined(separator: ",")
                            showMemberPicker = false
                            selectVis(pickedMembers.isEmpty ? MomentConst.VIS_PRIVATE : MomentConst.VIS_MEMBERS, shared: joined)
                        }
                    }
                }
            }
        }
    }
}

// MARK: - 「谁可以修改这一条」弹窗
struct EditPermissionSheet: View {
    @ObservedObject var vm: AppViewModel
    let entry: EntryItem?
    @Binding var draftVis: String
    @Binding var draftEditableTo: String
    @Binding var draftEditAll: Bool
    let isPostPublish: Bool
    @Environment(\.dismiss) private var dismiss

    @State private var selectedIds: Set<String> = []
    @State private var allowAll: Bool = false

    var palette: ThemePalette { vm.prefs.palette }
    var otherDevices: [DeviceItem] {
        vm.db.devices(activeOnly: true).filter { $0.id != vm.prefs.deviceId }
    }

    var isVisAll: Bool {
        if isPostPublish, let e = entry, let fresh = vm.db.entry(e.id) {
            return fresh.visibility == MomentConst.VIS_ALL || fresh.visibility == MomentConst.VIS_OWNERS
        }
        return draftVis == MomentConst.VIS_ALL || draftVis == MomentConst.VIS_OWNERS
    }

    var body: some View {
        NavigationView {
            List {
                Section {
                    Button {
                        allowAll = false
                        selectedIds.removeAll()
                        commitAndClose()
                    } label: {
                        HStack {
                            Text("锁死（只有我自己能改）").foregroundColor(palette.ink)
                            Spacer()
                            if !allowAll && selectedIds.isEmpty {
                                Text("✓").foregroundColor(palette.accent).bold()
                            }
                        }
                    }

                    if isVisAll {
                        Toggle("允许群内所有设备修改", isOn: $allowAll)
                            .tint(palette.accent)
                    }
                } header: {
                    Text("原稿永远保留在卡片上方，别人修改后的内容会展示在下方")
                }

                if !allowAll && !otherDevices.isEmpty {
                    Section("单独指定可修改的设备") {
                        ForEach(otherDevices) { dev in
                            Button {
                                if selectedIds.contains(dev.id) { selectedIds.remove(dev.id) }
                                else { selectedIds.insert(dev.id) }
                            } label: {
                                HStack {
                                    AvatarCircleView(base64: dev.avatar, seed: dev.id, label: dev.name, size: 28)
                                    Text(dev.name).foregroundColor(palette.ink)
                                    Spacer()
                                    Image(systemName: selectedIds.contains(dev.id) ? "checkmark.circle.fill" : "circle")
                                        .foregroundColor(palette.accent)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("谁可以修改这一条")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { commitAndClose() }
                }
            }
            .onAppear {
                if isPostPublish, let e = entry, let fresh = vm.db.entry(e.id) {
                    allowAll = fresh.editAll
                    selectedIds = Set(fresh.editableTo.split(separator: ",").map(String.init))
                } else {
                    allowAll = draftEditAll
                    selectedIds = Set(draftEditableTo.split(separator: ",").map(String.init))
                }
            }
        }
    }

    private func commitAndClose() {
        let joined = allowAll ? "" : selectedIds.sorted().joined(separator: ",")
        if isPostPublish, let e = entry {
            vm.setEditPermission(entry: e, editableTo: joined, editAll: allowAll)
        } else {
            draftEditableTo = joined
            draftEditAll = allowAll
        }
        dismiss()
    }
}

// MARK: - 已送达名单弹窗
struct DeliveryListSheet: View {
    @ObservedObject var vm: AppViewModel
    let entry: EntryItem
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let list = vm.db.deliveries(entryId: entry.id)
        NavigationView {
            List {
                if list.isEmpty {
                    Text("还没送达任何设备。对方上线并同步一次后会出现在这里。")
                        .font(.system(size: 14))
                        .foregroundColor(vm.prefs.palette.muted)
                } else {
                    ForEach(list) { d in
                        HStack {
                            Text("✓  \(vm.deviceName(d.deviceId))")
                                .font(.system(size: 14, weight: .medium))
                            Spacer()
                            Text(MomentFmt.full(d.at))
                                .font(.system(size: 12))
                                .foregroundColor(vm.prefs.palette.muted)
                        }
                    }
                }
                Section {
                    Text("「已送达」表示记录已同步到那台设备并出现在它的时间轴上。")
                        .font(.system(size: 12))
                        .foregroundColor(vm.prefs.palette.muted)
                }
            }
            .navigationTitle("已送达 · \(list.count) 台设备")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }
}

// MARK: - 历史修改完整记录弹窗（方案 B：点开查看最初原稿 + 第 1..N 次全部修改过程）
struct RevisionHistorySheet: View {
    @ObservedObject var vm: AppViewModel
    let entry: EntryItem
    @Environment(\.dismiss) private var dismiss

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        let fresh = vm.db.entry(entry.id) ?? entry
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if !fresh.revisions.isEmpty {
                        let origId = fresh.origin == 0 ? vm.prefs.deviceId : fresh.deviceId
                        let origBase = vm.deviceName(origId)
                        let authorName = (origId == vm.prefs.deviceId) ? "\(origBase)（本机）" : origBase
                        versionCard(
                            whoId: origId,
                            whoLabel: origBase,
                            title: "最初原稿 · \(authorName) · \(MomentFmt.full(fresh.createdAt))",
                            richText: fresh.text,
                            atts: fresh.atts,
                            place: fresh.hasLocation ? MomentFmt.location(fresh) : "",
                            lat: fresh.lat,
                            lon: fresh.lon,
                            highlight: false,
                            owner: fresh
                        )

                        ForEach(Array(fresh.revisions.enumerated()), id: \.element.id) { idx, rev in
                            let isLatest = (idx == fresh.revisions.count - 1)
                            let revBase = vm.deviceName(rev.who)
                            let whoName = (rev.who == vm.prefs.deviceId) ? "\(revBase)（本机）" : revBase
                            versionCard(
                                whoId: rev.who,
                                whoLabel: revBase,
                                title: "✎ 第 \(idx + 1) 次修改\(isLatest ? "（当前最新）" : "") · \(whoName) · \(MomentFmt.full(rev.at))",
                                richText: rev.text,
                                atts: rev.atts,
                                place: rev.hasLocation ? MomentFmt.revisionLocation(rev) : "",
                                lat: rev.lat,
                                lon: rev.lon,
                                highlight: isLatest,
                                owner: fresh
                            )
                        }
                    } else {
                        Text("暂无详细修改快照。")
                            .font(.system(size: 14))
                            .foregroundColor(palette.muted)
                            .padding()
                    }
                }
                .padding(16)
            }
            .background(palette.bg.ignoresSafeArea())
            .navigationTitle("修改历史 · 共 \(fresh.editCount) 次修改")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }

    private func versionCard(whoId: String, whoLabel: String, title: String, richText: String, atts: [AttItem], place: String, lat: Double?, lon: Double?, highlight: Bool, owner: EntryItem) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 7) {
                AvatarCircleView(base64: vm.deviceAvatar(whoId), seed: whoId, label: whoLabel, size: 22)
                Text(title)
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(highlight ? palette.accent : palette.muted)
            }

            if !RichText.strip(richText).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Text(RichText.attributedString(richText, palette: palette, fontSize: 15))
                    .lineSpacing(4)
            }

            MediaStripView(entry: owner, atts: atts, palette: palette, thumbSize: 76) { tapped in
                dismiss()
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                    vm.viewerContext = ViewerContext(entry: owner, att: tapped)
                }
            }

            ForEach(atts.filter { $0.kind == MomentConst.AUDIO }) { audioAtt in
                VoiceBarView(att: audioAtt, palette: palette)
            }

            if !place.isEmpty {
                Button {
                    if let la = lat, let lo = lon {
                        vm.markTransientLeave()
                        GeoService.openInSystemMaps(lat: la, lon: lo, name: place)
                    }
                } label: {
                    Text("⌖  \(place)")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(palette.accent)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 12)
                .fill(highlight ? palette.soft : palette.card)
        )
    }
}
