import SwiftUI
import UIKit
import AVKit
import UniformTypeIdentifiers

// MARK: - 苹果原生整行可点样式（100% 满宽触控热区 + 按下高亮反馈，彻底消除点击空白处无反应）
struct FullRowButtonStyle: ButtonStyle {
    let normalBg: Color
    let pressedBg: Color
    let cornerRadius: CGFloat

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: cornerRadius)
                    .fill(configuration.isPressed ? pressedBg : normalBg)
            )
            .contentShape(Rectangle())
    }
}

// MARK: - 统一顶部导航骨架
struct SubPageScaffold<Content: View>: View {
    let title: String
    let palette: ThemePalette
    var trailingTitle: String? = nil
    var onTrailing: (() -> Void)? = nil
    let onBack: () -> Void
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                Button(action: onBack) {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(palette.ink)
                        .frame(width: 38, height: 38)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.card))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                Text(title)
                    .font(.system(size: 18, weight: .bold))
                    .foregroundColor(palette.ink)

                Spacer()

                if let tTitle = trailingTitle, let tAct = onTrailing {
                    Button(action: tAct) {
                        Text(tTitle)
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 14)
                            .frame(height: 34)
                            .background(RoundedRectangle(cornerRadius: 9).fill(palette.accent))
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 6)

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    content()
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 32)
            }
        }
        .background(palette.bg.ignoresSafeArea())
        .gesture(
            DragGesture(minimumDistance: 24, coordinateSpace: .local)
                .onEnded { val in
                    if val.startLocation.x < 36 && val.translation.width > 72 && abs(val.translation.height) < 90 {
                        onBack()
                    }
                }
        )
    }
}

// MARK: - ☰ 菜单页（v9 固定四段：我的资料 → 设置 → 暂弃箱 → 本子）
struct MenuNotebooksView: View {
    @ObservedObject var vm: AppViewModel
    @State private var showNewNb = false
    @State private var newNbName = ""
    @State private var editingNb: NotebookItem? = nil
    @State private var renameInput = ""

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        SubPageScaffold(
            title: "菜单",
            palette: palette,
            trailingTitle: "＋ 新建",
            onTrailing: {
                newNbName = ""
                showNewNb = true
            },
            onBack: { vm.goBack() }
        ) {
            Text("功能")
                .font(.system(size: 12, weight: .bold))
                .foregroundColor(palette.accent)
                .padding(.leading, 4)

            // 1. 我的资料 + 2. 设置 + 3. 暂弃箱（每一行均为独立 100% 满宽整行按钮）
            VStack(spacing: 0) {
                Button {
                    vm.navigate(.profile)
                } label: {
                    HStack(spacing: 12) {
                        AvatarCircleView(base64: vm.prefs.avatar, seed: vm.prefs.deviceId, label: vm.prefs.deviceName, size: 46)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(vm.prefs.deviceName)
                                .font(.system(size: 16, weight: .bold))
                                .foregroundColor(palette.ink)
                            Text("我的资料 · 点这里换头像或改名")
                                .font(.system(size: 12))
                                .foregroundColor(palette.muted)
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(palette.accent)
                    }
                    .padding(.horizontal, 15)
                    .padding(.vertical, 14)
                    .contentShape(Rectangle())
                }
                .buttonStyle(FullRowButtonStyle(normalBg: palette.card, pressedBg: palette.line.opacity(0.6), cornerRadius: 0))

                Divider().padding(.leading, 15)

                menuRow(title: "设置", subtitle: "设备管理、地点、同步、外观、备份、隐私") {
                    vm.navigate(.settings)
                }

                Divider().padding(.leading, 15)

                menuRow(title: "暂弃箱", subtitle: "已删除的记录（当前 \(vm.db.trashCount()) 条），可恢复或清空") {
                    vm.navigate(.recycle)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 14))

            // 4. 本子分类
            VStack(alignment: .leading, spacing: 4) {
                Text("本子")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(palette.accent)
                Text("本子只是分类，里面的记录按时间往后追加。")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
            }
            .padding(.leading, 4)
            .padding(.top, 4)

            VStack(spacing: 9) {
                ForEach(vm.notebooks) { nb in
                    let active = (nb.id == vm.prefs.notebookId)
                    let cnt = vm.db.entries(notebookId: nb.id, limit: 10000).count
                    HStack(spacing: 8) {
                        Button {
                            vm.prefs.notebookId = nb.id
                            vm.goTimelineReset()
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(nb.name)
                                        .font(.system(size: 16, weight: .bold))
                                        .foregroundColor(palette.ink)
                                    Text("\(cnt) 条记录")
                                        .font(.system(size: 12))
                                        .foregroundColor(palette.muted)
                                }
                                Spacer()
                                if active {
                                    Text("当前")
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundColor(palette.accent)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6)
                                        .background(RoundedRectangle(cornerRadius: 8).fill(palette.soft))
                                }
                            }
                            .padding(.horizontal, 15)
                            .padding(.vertical, 13)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(FullRowButtonStyle(normalBg: palette.card, pressedBg: palette.line.opacity(0.6), cornerRadius: 14))
                        .contextMenu {
                            Button("重命名") {
                                renameInput = nb.name
                                editingNb = nb
                            }
                            if nb.id != MomentConst.DEFAULT_NOTEBOOK {
                                Button("删除本子", role: .destructive) {
                                    vm.db.deleteNotebook(nb.id)
                                    if vm.prefs.notebookId == nb.id {
                                        vm.prefs.notebookId = MomentConst.DEFAULT_NOTEBOOK
                                    }
                                    vm.sync.kick(manual: true)
                                    BackupManager.triggerExternalMirrorIfEnabled()
                                    vm.reloadAll()
                                }
                            }
                        }
                    }
                }
            }

            Text("长按本子可以重命名或删除（默认本子不能删）。")
                .font(.system(size: 12))
                .foregroundColor(palette.muted)
                .padding(.leading, 4)
        }
        .alert("新建本子", isPresented: $showNewNb) {
            TextField("本子名称", text: $newNbName)
            Button("取消", role: .cancel) {}
            Button("创建") {
                let s = newNbName.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !s.isEmpty else { return }
                let nb = NotebookItem(id: UUID().uuidString.lowercased(), name: s, createdAt: MomentPayload.nowMs())
                vm.db.addNotebook(nb)
                vm.prefs.notebookId = nb.id
                vm.sync.kick(manual: true)
                BackupManager.triggerExternalMirrorIfEnabled()
                vm.goTimelineReset()
            }
        }
        .alert("重命名本子", isPresented: Binding(get: { editingNb != nil }, set: { if !$0 { editingNb = nil } })) {
            TextField("新名称", text: $renameInput)
            Button("取消", role: .cancel) { editingNb = nil }
            Button("保存") {
                if let nb = editingNb {
                    let s = renameInput.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !s.isEmpty {
                        vm.db.renameNotebook(nb.id, s)
                        vm.sync.kick(manual: true)
                        BackupManager.triggerExternalMirrorIfEnabled()
                        vm.reloadAll()
                    }
                }
                editingNb = nil
            }
        }
    }

    private func menuRow(title: String, subtitle: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).font(.system(size: 15, weight: .bold)).foregroundColor(palette.ink)
                    Text(subtitle).font(.system(size: 12)).foregroundColor(palette.muted)
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(palette.accent)
            }
            .padding(.horizontal, 15)
            .padding(.vertical, 14)
            .contentShape(Rectangle())
        }
        .buttonStyle(FullRowButtonStyle(normalBg: palette.card, pressedBg: palette.line.opacity(0.6), cornerRadius: 0))
    }
}

// MARK: - 我的资料页（上传头像 / 拍照 / 恢复默认 / 改名）
struct ProfileView: View {
    @ObservedObject var vm: AppViewModel
    @State private var nameInput: String = ""
    @State private var showPhotoLibrary = false
    @State private var showCamera = false

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        SubPageScaffold(title: "我的资料", palette: palette, onBack: { vm.goBack() }) {
            VStack(spacing: 14) {
                AvatarCircleView(base64: vm.prefs.avatar, seed: vm.prefs.deviceId, label: vm.prefs.deviceName, size: 84)

                HStack(spacing: 10) {
                    Button("从相册选") {
                        vm.markTransientLeave()
                        showPhotoLibrary = true
                    }
                    .font(.system(size: 13, weight: .semibold))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(RoundedRectangle(cornerRadius: 9).fill(palette.soft))
                    .foregroundColor(palette.accent)

                    Button("拍一张") {
                        vm.markTransientLeave()
                        showCamera = true
                    }
                    .font(.system(size: 13, weight: .semibold))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(RoundedRectangle(cornerRadius: 9).fill(palette.soft))
                    .foregroundColor(palette.accent)

                    if !vm.prefs.avatar.isEmpty {
                        Button("恢复默认") {
                            vm.prefs.avatar = ""
                            vm.prefs.bumpProfileRev()
                            vm.profileChanged()
                            vm.showToast("已恢复默认字母头像")
                        }
                        .font(.system(size: 13))
                        .foregroundColor(palette.muted)
                    }
                }
            }
            .frame(maxWidth: .infinity)
            .padding(20)
            .background(RoundedRectangle(cornerRadius: 16).fill(palette.card))

            VStack(alignment: .leading, spacing: 10) {
                Text("这台设备的名字")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.muted)
                TextField("设备名字", text: $nameInput)
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 10).fill(palette.bg))
                Button {
                    let s = nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !s.isEmpty else { return }
                    if s != vm.prefs.deviceName {
                        vm.prefs.deviceName = s
                        vm.prefs.bumpProfileRev()
                        vm.profileChanged()
                    }
                    vm.showToast("名字已保存")
                } label: {
                    Text("保存名字")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.accent))
                }
            }
            .padding(16)
            .background(RoundedRectangle(cornerRadius: 16).fill(palette.card))
        }
        .onAppear { nameInput = vm.prefs.deviceName }
        .sheet(isPresented: $showPhotoLibrary) {
            SingleImagePicker(sourceType: .photoLibrary) { img in
                applyAvatarImage(img)
            }
        }
        .fullScreenCover(isPresented: $showCamera) {
            SingleImagePicker(sourceType: .camera) { img in
                applyAvatarImage(img)
            }
            .ignoresSafeArea()
        }
    }

    private func applyAvatarImage(_ img: UIImage?) {
        guard let img = img else { return }
        let b64 = MediaStore.makeAvatarBase64(img)
        guard !b64.isEmpty else { return }
        vm.prefs.avatar = b64
        vm.prefs.bumpProfileRev()
        vm.profileChanged()
        vm.showToast("头像已更新，同步后其它设备即时生效")
    }
}

struct SingleImagePicker: UIViewControllerRepresentable {
    let sourceType: UIImagePickerController.SourceType
    let onPicked: (UIImage?) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let p = UIImagePickerController()
        p.sourceType = UIImagePickerController.isSourceTypeAvailable(sourceType) ? sourceType : .photoLibrary
        p.allowsEditing = true
        p.delegate = context.coordinator
        return p
    }

    func updateUIViewController(_ uiViewController: UIImagePickerController, context: Context) {}

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: SingleImagePicker
        init(_ parent: SingleImagePicker) { self.parent = parent }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            parent.dismiss()
            parent.onPicked(nil)
        }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            parent.dismiss()
            let img = (info[.editedImage] as? UIImage) ?? (info[.originalImage] as? UIImage)
            parent.onPicked(img)
        }
    }
}

// MARK: - 暂弃箱页
struct RecycleBinView: View {
    @ObservedObject var vm: AppViewModel
    @State private var confirmClearAll = false
    @State private var confirmPurgeItem: EntryItem? = nil

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        let items = vm.db.deletedOwnEntries()
        SubPageScaffold(title: "暂弃箱", palette: palette, onBack: { vm.goBack() }) {
            if !items.isEmpty {
                HStack {
                    Text("共 \(items.count) 条 · 恢复可回到原时间轴位置")
                        .font(.system(size: 12))
                        .foregroundColor(palette.muted)
                    Spacer()
                    Button("清空暂弃箱") { confirmClearAll = true }
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(palette.danger)
                }
            }

            if items.isEmpty {
                Text("暂弃箱是空的。")
                    .font(.system(size: 14))
                    .foregroundColor(palette.muted)
                    .frame(maxWidth: .infinity)
                    .padding(32)
                    .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))
            } else {
                ForEach(items) { e in
                    VStack(alignment: .leading, spacing: 8) {
                        Text(MomentFmt.full(e.createdAt))
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(palette.muted)
                        if !RichText.strip(e.text).isEmpty {
                            Text(RichText.attributedString(e.text, palette: palette, fontSize: 14))
                                .lineLimit(4)
                        }
                        if !e.atts.isEmpty {
                            Text("含 \(e.atts.count) 个媒体附件")
                                .font(.system(size: 12))
                                .foregroundColor(palette.muted)
                        }
                        HStack(spacing: 10) {
                            Button("恢复") { vm.restoreFromTrash(e) }
                                .font(.system(size: 13, weight: .bold))
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(RoundedRectangle(cornerRadius: 8).fill(palette.soft))
                                .foregroundColor(palette.accent)

                            Button("彻底删除") { confirmPurgeItem = e }
                                .font(.system(size: 13, weight: .bold))
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(RoundedRectangle(cornerRadius: 8).fill(palette.bg))
                                .foregroundColor(palette.danger)
                        }
                        .padding(.top, 4)
                    }
                    .padding(14)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))
                }
            }
        }
        .alert("清空暂弃箱？", isPresented: $confirmClearAll) {
            Button("取消", role: .cancel) {}
            Button("清空", role: .destructive) { vm.purgeAllTrash() }
        } message: {
            Text("将永久删除所有暂弃箱记录及其语音、照片、视频原文件，无法恢复。")
        }
        .alert("彻底删除这条记录？", isPresented: Binding(get: { confirmPurgeItem != nil }, set: { if !$0 { confirmPurgeItem = nil } })) {
            Button("取消", role: .cancel) { confirmPurgeItem = nil }
            Button("彻底删除", role: .destructive) {
                if let item = confirmPurgeItem { vm.purgeEntryForever(item) }
                confirmPurgeItem = nil
            }
        } message: {
            Text("原文件会一并删除，无法恢复。")
        }
    }
}

// MARK: - 设置首页（6 个子页入口 + 底部 3 块直显，与安卓 v9 完全一致）
struct SettingsHomeView: View {
    @ObservedObject var vm: AppViewModel
    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        SubPageScaffold(title: "设置", palette: palette, onBack: { vm.goBack() }) {
            VStack(spacing: 0) {
                subRow("设备管理", "主手机、本人/外人设备权限、加入群、设备明细") { vm.navigate(.subDevices) }
                Divider().padding(.leading, 15)
                subRow("高德地点服务", vm.prefs.hasAmapKey ? "已配置 Key" : "填写 API Key 解析村镇地名") { vm.navigate(.subAmap) }
                Divider().padding(.leading, 15)
                subRow("设备同步", vm.prefs.relayEnabled && !vm.prefs.relayUrl.isEmpty
                       ? "局域网 + NAS/服务器同步已开启"
                       : (vm.prefs.autoSync ? "局域网自动同步已开启（\(vm.prefs.syncIntervalSec) 秒）· 可配 NAS" : "仅手动同步 · 可配 NAS")) { vm.navigate(.subSync) }
                Divider().padding(.leading, 15)
                subRow("外观", MomentTheme.palette(vm.prefs.themeIndex).name) { vm.navigate(.subAppearance) }
                Divider().padding(.leading, 15)
                subRow("数据备份", vm.prefs.autoExternalBackup
                       ? (BackupManager.isUsingCustomFolder ? "实时自动备份已开启（\(vm.prefs.externalFolderName)）" : "实时自动备份已开启（默认目录）")
                       : "一键开启免手动实时备份、导出或导入备份") { vm.navigate(.subBackup) }
                Divider().padding(.leading, 15)
                subRow("隐私", vm.prefs.isLockedEnabled ? "4 位 PIN 锁已启用" : "应用锁 PIN 与导出提醒") { vm.navigate(.subPrivacy) }
            }
            .clipShape(RoundedRectangle(cornerRadius: 14))

            // 底部三块直显（换手机怎么搬 / 关于 / 版本）
            VStack(alignment: .leading, spacing: 6) {
                Text("换手机 / 跨安卓苹果怎么搬")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(palette.ink)
                Text("在旧手机「数据备份」导出一个 .zip 备份包，发到新手机（安卓和 iPhone 完全通用）点「导入备份」，文字、时间戳、本子、原图原视频与头像全部还原。使用全能签建议同时开启「防掉签自动双备份」。")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
                    .lineSpacing(3)
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))

            VStack(alignment: .leading, spacing: 6) {
                Text("关于「此刻」")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(palette.ink)
                Text("本机优先的私人时间轴。无账号、无广告、无第三方追踪；私密记录永不离开本机，同 WiFi 下端到端加密同步。")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
                    .lineSpacing(3)
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))

            Button {
                vm.navigate(.about)
            } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("版本与更新记录")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(palette.ink)
                        Text("此刻 iOS v2.6（与安卓 v2.6 协议同步）")
                            .font(.system(size: 12))
                            .foregroundColor(palette.muted)
                    }
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(palette.accent)
                }
                .padding(.horizontal, 15)
                .padding(.vertical, 14)
                .contentShape(Rectangle())
            }
            .buttonStyle(FullRowButtonStyle(normalBg: palette.card, pressedBg: palette.line.opacity(0.6), cornerRadius: 14))
        }
    }

    private func subRow(_ title: String, _ sub: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).font(.system(size: 15, weight: .bold)).foregroundColor(palette.ink)
                    Text(sub).font(.system(size: 12)).foregroundColor(palette.muted)
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(palette.accent)
            }
            .padding(.horizontal, 15)
            .padding(.vertical, 14)
            .contentShape(Rectangle())
        }
        .buttonStyle(FullRowButtonStyle(normalBg: palette.card, pressedBg: palette.line.opacity(0.6), cornerRadius: 0))
    }
}

// MARK: - 子页 1：设备管理
struct DevicesSubView: View {
    @ObservedObject var vm: AppViewModel
    @ObservedObject var sync = SyncEngine.shared

    @State private var showJoinDialog = false
    @State private var joinIpInput = ""
    @State private var joinCodeInput = ""
    @State private var manualIpText = ""
    @State private var showTakeOver = false
    @State private var takeOverInput = ""
    @State private var pendingRemoveDevice: DeviceItem? = nil

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        SubPageScaffold(title: "设备管理", palette: palette, onBack: { vm.goBack() }) {
            // 主手机状态卡
            VStack(alignment: .leading, spacing: 10) {
                Text("主手机（群管理员）")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.muted)

                if vm.prefs.isAdmin {
                    Text("当前这台 iPhone 是主手机")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(palette.accent)
                    if !vm.prefs.transferCode.isEmpty {
                        Text("管理员转移恢复码：\(vm.prefs.transferCode)")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(palette.ink)
                    }
                } else if vm.prefs.hasAdmin {
                    Text("当前主手机：\(vm.deviceName(vm.prefs.adminId))")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(palette.ink)
                    Button("用恢复码接管主手机") {
                        takeOverInput = ""
                        showTakeOver = true
                    }
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.accent)
                } else {
                    Text("尚未指定主手机。若已有安卓平板作为主手机，点下方「加入这个群」配对即可；或将本机设为主手机。")
                        .font(.system(size: 12))
                        .foregroundColor(palette.muted)
                    Button("将这台设备设为主手机") {
                        vm.claimAdmin()
                    }
                    .font(.system(size: 13, weight: .bold))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(RoundedRectangle(cornerRadius: 9).fill(palette.accent))
                    .foregroundColor(.white)
                }

                if let wifi = sync.localWiFiInfo() {
                    Text("本机局域网 IP：\(wifi.ip)")
                        .font(.system(size: 12))
                        .foregroundColor(palette.muted)
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))

            // 配对操作区
            VStack(alignment: .leading, spacing: 10) {
                if vm.prefs.isAdmin {
                    if let code = sync.activePairCode {
                        Text("配对码：\(code)")
                            .font(.system(size: 24, weight: .bold))
                            .foregroundColor(palette.accent)
                        Text("在另一台设备点「加入这个群」输入此 6 位码，随后核对双方显示的 6 位安全码。")
                            .font(.system(size: 12))
                            .foregroundColor(palette.muted)
                        Button("取消等待") { sync.cancelPair() }
                            .font(.system(size: 13))
                            .foregroundColor(palette.danger)
                    } else {
                        Button {
                            _ = sync.beginPair()
                        } label: {
                            Text("＋  添加设备进来（生成 6 位配对码）")
                                .font(.system(size: 14, weight: .bold))
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 11)
                                .background(RoundedRectangle(cornerRadius: 10).fill(palette.accent))
                        }
                    }
                }

                Button {
                    if let p = sync.discoveredPeers.first(where: { $0.pairing }) ?? sync.discoveredPeers.first {
                        joinIpInput = p.ip
                    } else {
                        joinIpInput = vm.prefs.manualIp
                    }
                    joinCodeInput = ""
                    showJoinDialog = true
                } label: {
                    Text("加入这个群（连主手机配对）")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(palette.accent)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.soft))
                }

                if !sync.discoveredPeers.isEmpty {
                    Text("同一 WiFi 已发现：\(sync.discoveredPeers.map { "\($0.name)(\($0.ip))" }.joined(separator: "、"))")
                        .font(.system(size: 12))
                        .foregroundColor(palette.muted)
                }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))

            // 手动填对方 IP（路由器隔离广播时兜底）
            VStack(alignment: .leading, spacing: 8) {
                Text("手动填对方 IP（自动发现正常时留空即可）")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(palette.muted)
                HStack {
                    TextField("例如 192.168.1.105", text: $manualIpText)
                        .keyboardType(.numbersAndPunctuation)
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 9).fill(palette.bg))
                    Button("保存") {
                        vm.prefs.manualIp = manualIpText.trimmingCharacters(in: .whitespacesAndNewlines)
                        vm.showToast(vm.prefs.manualIp.isEmpty ? "已清空手动 IP" : "已保存手动 IP")
                    }
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.accent)
                }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))

            // 设备明细列表
            Text("群内设备明细（\(vm.devices.count) 台）")
                .font(.system(size: 13, weight: .bold))
                .foregroundColor(palette.muted)

            ForEach(vm.devices) { d in
                let isSelf = (d.id == vm.prefs.deviceId)
                let isRemoved = (d.status == MomentConst.DEV_REMOVED)
                let badgeText = isRemoved ? "已移除"
                    : d.isOwnerDevice ? "本人设备"
                    : (d.guestPerm == MomentConst.GUEST_ALL ? "外人 · 全部可看" : "外人 · 选择可看")
                let descText = d.isOwnerDevice
                    ? "本人设备（自动同步全部历史与新内容 · 可修改记录）"
                    : (d.guestPerm == MomentConst.GUEST_ALL
                       ? "外人设备 · 全部可看（不可删 · 单独授权才可改）"
                       : "外人设备 · 选择内容可看（不可删 · 单独授权才可改）")

                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 10) {
                        AvatarCircleView(base64: d.avatar, seed: d.id, label: d.name, size: 38)
                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 6) {
                                Text(d.name + (isSelf ? "（本机）" : ""))
                                    .font(.system(size: 15, weight: .bold))
                                    .foregroundColor(isRemoved ? palette.muted : palette.ink)
                                if d.id == vm.prefs.adminId {
                                    Text("主手机")
                                        .font(.system(size: 10, weight: .bold))
                                        .foregroundColor(palette.accent)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(RoundedRectangle(cornerRadius: 6).fill(palette.soft))
                                }
                            }
                            Text("\(d.model)  ·  \(d.fingerprint)" + (isRemoved ? "  · 已停同步（历史记录保留）" : ""))
                                .font(.system(size: 11))
                                .foregroundColor(palette.muted)
                        }
                        Spacer()
                        Text(badgeText)
                            .font(.system(size: 11, weight: .bold))
                            .foregroundColor(isRemoved ? palette.muted : palette.accent)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(RoundedRectangle(cornerRadius: 7).fill(isRemoved ? palette.bg : palette.soft))
                    }

                    Text(descText)
                        .font(.system(size: 12))
                        .foregroundColor(palette.accent)

                    if vm.prefs.isAdmin && !isSelf {
                        HStack(spacing: 10) {
                            Menu {
                                Button((isRemoved ? "恢复并设为：" : "设为：") + "本人设备（看全部历史与新内容）") {
                                    vm.updateDeviceRoleAndStatus(d, status: MomentConst.DEV_ACTIVE, role: MomentConst.ROLE_SELF, guestPerm: MomentConst.GUEST_ALL)
                                    vm.showToast("已将「\(d.name)」设为本人设备")
                                }
                                Button((isRemoved ? "恢复并设为：" : "设为：") + "外人设备 · 选择内容可看") {
                                    vm.updateDeviceRoleAndStatus(d, status: MomentConst.DEV_ACTIVE, role: MomentConst.ROLE_GUEST, guestPerm: MomentConst.GUEST_SELECTED)
                                    vm.showToast("已将「\(d.name)」设为外人（选择内容可看）")
                                }
                                Button((isRemoved ? "恢复并设为：" : "设为：") + "外人设备 · 全部可看") {
                                    vm.updateDeviceRoleAndStatus(d, status: MomentConst.DEV_ACTIVE, role: MomentConst.ROLE_GUEST, guestPerm: MomentConst.GUEST_ALL)
                                    vm.showToast("已将「\(d.name)」设为外人（全部可看）")
                                }
                            } label: {
                                Text(isRemoved ? "重新加回 / 设权限" : "设置身份与权限")
                                    .font(.system(size: 12, weight: .bold))
                                    .foregroundColor(palette.accent)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                    .background(RoundedRectangle(cornerRadius: 8).fill(palette.soft))
                            }

                            if !isRemoved {
                                Button {
                                    pendingRemoveDevice = d
                                } label: {
                                    Text("移除设备")
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundColor(.white)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 7)
                                        .background(RoundedRectangle(cornerRadius: 8).fill(palette.danger))
                                }
                            }
                            Spacer()
                        }
                        .padding(.top, 2)
                    }
                }
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))
            }

            Text("· 本人设备：自动同步并查看全部历史与新发记录，三四台设备拿起任意一台随时记、全员对齐。\n· 外人设备：可设「全部可看」或「选择内容可看」，禁删，默认不可改。\n· 移除设备后，该设备写过的所有历史记录完整保留，绝不清除；日后再次加回仍可查看允许的内容及它自己写过的记录。")
                .font(.system(size: 12))
                .foregroundColor(palette.muted)
                .lineSpacing(3)
        }
        .onAppear {
            manualIpText = vm.prefs.manualIp
            sync.sendBeacon()
        }
        .sheet(isPresented: $showJoinDialog) {
            NavigationView {
                Form {
                    if !sync.discoveredPeers.isEmpty {
                        Section("点选已发现的主手机") {
                            ForEach(sync.discoveredPeers) { p in
                                Button("\(p.name)（\(p.ip)）") {
                                    joinIpInput = p.ip
                                }
                            }
                        }
                    }
                    Section("主手机 IP 与 6 位配对码") {
                        TextField("主手机 IP 地址（如 192.168.1.10）", text: $joinIpInput)
                            .keyboardType(.numbersAndPunctuation)
                        TextField("主手机显示的 6 位配对码", text: $joinCodeInput)
                            .keyboardType(.numberPad)
                    }
                }
                .navigationTitle("加入这个群")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("取消") { showJoinDialog = false }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("连接配对") {
                            let ip = joinIpInput.trimmingCharacters(in: .whitespacesAndNewlines)
                            let code = joinCodeInput.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !ip.isEmpty, !code.isEmpty else { return }
                            showJoinDialog = false
                            vm.showToast("正在连接主手机，请在主手机上点确认…")
                            sync.joinGroup(ip: ip, code: code) { _, msg in
                                vm.reloadAll()
                                vm.showToast(msg)
                            }
                        }
                    }
                }
            }
        }
        .alert("接管主手机", isPresented: $showTakeOver) {
            TextField("输入管理员转移恢复码", text: $takeOverInput)
            Button("取消", role: .cancel) {}
            Button("确认接管") { _ = vm.takeOverAdmin(inputCode: takeOverInput) }
        }
        .alert("移除设备？", isPresented: Binding(get: { pendingRemoveDevice != nil }, set: { if !$0 { pendingRemoveDevice = nil } })) {
            Button("取消", role: .cancel) { pendingRemoveDevice = nil }
            Button("确认移除", role: .destructive) {
                if let dev = pendingRemoveDevice {
                    vm.removeMemberDevice(dev.id)
                }
                pendingRemoveDevice = nil
            }
        } message: {
            if let dev = pendingRemoveDevice {
                Text("移除后「\(dev.name)」将停止接收后续新内容，但它之前写过的所有记录都会完整保留在群内与本机，绝不会随移除而消失。日后若再次加回，仍能看到允许它看的内容及它自己写的记录。")
            }
        }
    }
}

// MARK: - 子页 2：高德地点服务
struct AmapSubView: View {
    @ObservedObject var vm: AppViewModel
    @State private var keyInput = ""
    @State private var showPlain = false
    @State private var testResult = ""

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        SubPageScaffold(title: "高德地点服务", palette: palette, onBack: { vm.goBack() }) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text("高德 Web 服务 API Key")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(palette.muted)
                    Spacer()
                    Button(showPlain ? "🙈 隐藏" : "👁 查看明文") {
                        showPlain.toggle()
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(palette.accent)
                }

                if showPlain {
                    TextField("粘贴高德 Web 服务 Key", text: $keyInput)
                        .autocapitalization(.none)
                        .padding(11)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.bg))
                } else {
                    SecureField("粘贴高德 Web 服务 Key", text: $keyInput)
                        .padding(11)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.bg))
                }

                HStack(spacing: 10) {
                    Button {
                        let k = keyInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        vm.prefs.amapKey = k
                        if !k.isEmpty {
                            vm.sync.emitEvent(kind: MomentConst.EV_CONFIG, payload: ["apikey": k])
                            vm.sync.kick(manual: true)
                            GeoService.retryPendingGeocodes { vm.reloadAll() }
                        }
                        vm.showToast("高德 Key 已保存")
                    } label: {
                        Text("保存并下发群内")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(RoundedRectangle(cornerRadius: 10).fill(palette.accent))
                    }

                    Button {
                        let k = keyInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !k.isEmpty else {
                            testResult = "请先填写 Key"
                            return
                        }
                        testResult = "正在测试连接…"
                        GeoService.resolvePlace(lat: 30.2741, lon: 120.1551, apiKey: k) { p in
                            testResult = p != nil ? "✓ 连接成功（示例：\(p!)）" : "✕ 解析失败，请检查是否为「Web服务」类型 Key"
                        }
                    } label: {
                        Text("测试连接")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(palette.accent)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .background(RoundedRectangle(cornerRadius: 10).fill(palette.soft))
                    }
                }

                if !testResult.isEmpty {
                    Text(testResult)
                        .font(.system(size: 12))
                        .foregroundColor(palette.ink)
                }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))

            Text("说明：只用于把单次坐标转成村镇/街道文字地名，不显示经纬度与误差。配对后会自动收到主手机下发的同一个 Key；备份 zip 里刻意不含此 Key。")
                .font(.system(size: 12))
                .foregroundColor(palette.muted)
                .lineSpacing(3)
        }
        .onAppear { keyInput = vm.prefs.amapKey }
    }
}

// MARK: - 子页 3：设备同步
struct SyncSubView: View {
    @ObservedObject var vm: AppViewModel
    @ObservedObject var sync = SyncEngine.shared
    @State private var customSec = ""
    @State private var relayUrlInput = ""
    @State private var relayTokenInput = ""
    @State private var relayTestMsg = ""

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        SubPageScaffold(title: "设备同步", palette: palette, onBack: { vm.goBack() }) {
            VStack(alignment: .leading, spacing: 10) {
                Text("当前状态：\(sync.statusText)")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(palette.ink)
                if vm.prefs.lastSyncAt > 0 {
                    Text("上次同步：\(MomentFmt.full(vm.prefs.lastSyncAt))")
                        .font(.system(size: 12))
                        .foregroundColor(palette.muted)
                }
                Button {
                    sync.now()
                } label: {
                    Text("⟳  立即同步一次")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.accent))
                }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))

            VStack(alignment: .leading, spacing: 12) {
                Toggle("前台自动同步（打开软件即刷）", isOn: Binding(
                    get: { vm.prefs.autoSync },
                    set: { val in
                        vm.prefs.autoSync = val
                        sync.restartAutoTimer()
                    }
                ))
                .tint(palette.accent)

                Text("自动同步间隔（当前：\(vm.prefs.syncIntervalSec) 秒）")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.muted)

                HStack(spacing: 8) {
                    ForEach([5, 15, 30, 60, 300], id: \.self) { sec in
                        Button(sec < 60 ? "\(sec)秒" : "\(sec / 60)分") {
                            vm.prefs.syncIntervalSec = sec
                            customSec = "\(sec)"
                            sync.restartAutoTimer()
                        }
                        .font(.system(size: 12, weight: .bold))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(RoundedRectangle(cornerRadius: 8).fill(vm.prefs.syncIntervalSec == sec ? palette.accent : palette.soft))
                        .foregroundColor(vm.prefs.syncIntervalSec == sec ? .white : palette.accent)
                    }
                }

                HStack {
                    TextField("自定义秒数（5～86400）", text: $customSec)
                        .keyboardType(.numberPad)
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 9).fill(palette.bg))
                    Button("应用") {
                        if let v = Int(customSec), v >= 5 {
                            vm.prefs.syncIntervalSec = min(86400, v)
                            sync.restartAutoTimer()
                            vm.showToast("同步间隔已设为 \(vm.prefs.syncIntervalSec) 秒")
                        }
                    }
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.accent)
                }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))

            // NAS / 云端服务器同步接口
            VStack(alignment: .leading, spacing: 11) {
                Text("NAS / 云端服务器（可选）")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(palette.ink)

                Toggle("启用 NAS / 服务器同步", isOn: Binding(
                    get: { vm.prefs.relayEnabled },
                    set: { val in
                        let cleanUrl = relayUrlInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        if val && cleanUrl.isEmpty {
                            vm.showToast("请先填写 NAS 或服务器地址")
                            return
                        }
                        vm.prefs.relayUrl = cleanUrl
                        vm.prefs.relayToken = relayTokenInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        vm.prefs.relayEnabled = val
                        if val { sync.now() }
                        vm.showToast(val ? "NAS / 服务器同步已开启" : "NAS / 服务器同步已关闭")
                    }
                ))
                .tint(palette.accent)

                VStack(alignment: .leading, spacing: 6) {
                    Text("服务器地址（NAS 局域网 IP:端口 或 云端域名）")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(palette.muted)
                    TextField("例如 192.168.1.88:47833 或 https://nas.example.com", text: $relayUrlInput)
                        .autocapitalization(.none)
                        .disableAutocorrection(true)
                        .keyboardType(.URL)
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 9).fill(palette.bg))
                }

                VStack(alignment: .leading, spacing: 6) {
                    Text("访问口令（可选，若服务端未设口令则留空）")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(palette.muted)
                    TextField("留空表示无口令", text: $relayTokenInput)
                        .autocapitalization(.none)
                        .disableAutocorrection(true)
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 9).fill(palette.bg))
                }

                HStack(spacing: 10) {
                    Button {
                        let u = relayUrlInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        let t = relayTokenInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        vm.prefs.relayUrl = u
                        vm.prefs.relayToken = t
                        if u.isEmpty {
                            vm.prefs.relayEnabled = false
                            vm.showToast("已清空服务器地址")
                        } else {
                            vm.showToast("服务器配置已保存")
                            if vm.prefs.relayEnabled { sync.now() }
                        }
                    } label: {
                        Text("保存配置")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(RoundedRectangle(cornerRadius: 10).fill(palette.accent))
                    }

                    Button {
                        let u = relayUrlInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        let t = relayTokenInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        vm.prefs.relayUrl = u
                        vm.prefs.relayToken = t
                        guard !u.isEmpty else {
                            relayTestMsg = "请先填写 NAS 或服务器地址"
                            return
                        }
                        relayTestMsg = "正在连接测试…"
                        RelayClient.testConnection(rawUrl: u, token: t) { ok, msg in
                            relayTestMsg = msg
                            vm.showToast(msg)
                            if ok && vm.prefs.relayEnabled { sync.now() }
                        }
                    } label: {
                        Text("测试连接")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(palette.accent)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .background(RoundedRectangle(cornerRadius: 10).fill(palette.soft))
                    }
                }

                if !relayTestMsg.isEmpty {
                    Text(relayTestMsg)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(palette.accent)
                }

                Text("说明：填入家用 NAS 或云服务器接口后，即便多台手机不同时亮屏或不在同一 WiFi，也能通过服务器自动中转对齐全部设备名册、本子与记录。未开启时默认走纯局域网同步。")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
                    .lineSpacing(3)
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))
        }
        .onAppear {
            customSec = "\(vm.prefs.syncIntervalSec)"
            relayUrlInput = vm.prefs.relayUrl
            relayTokenInput = vm.prefs.relayToken
        }
    }
}

// MARK: - 子页 4：外观（6 套主题与桌面图标切换）
struct AppearanceSubView: View {
    @ObservedObject var vm: AppViewModel
    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        SubPageScaffold(title: "外观", palette: palette, onBack: { vm.goBack() }) {
            ForEach(MomentTheme.all, id: \.index) { item in
                let selected = (vm.prefs.themeIndex == item.index)
                Button {
                    vm.prefs.themeIndex = item.index
                    MomentTheme.syncAppIcon(item.index)
                    vm.showToast("已切换到「\(item.name)」")
                } label: {
                    HStack(spacing: 12) {
                        Circle()
                            .fill(item.accent)
                            .frame(width: 26, height: 26)
                        Text(item.name)
                            .font(.system(size: 15, weight: selected ? .bold : .medium))
                            .foregroundColor(palette.ink)
                        Spacer()
                        if selected {
                            Text("✓ 当前").font(.system(size: 13, weight: .bold)).foregroundColor(palette.accent)
                        }
                    }
                    .padding(14)
                    .contentShape(Rectangle())
                }
                .buttonStyle(FullRowButtonStyle(normalBg: palette.card, pressedBg: palette.line.opacity(0.6), cornerRadius: 12))
            }

            Button {
                vm.resetTheme()
            } label: {
                Text("恢复 B 时间轴默认外观")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(palette.accent)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(RoundedRectangle(cornerRadius: 12).fill(palette.soft))
            }
        }
    }
}

// MARK: - 子页 5：数据备份（含安卓互通 .zip 导出导入 + 全能签防掉签外部目录自动双备份）
struct BackupSubView: View {
    @ObservedObject var vm: AppViewModel
    @ObservedObject var prefs = MomentPrefs.shared
    @State private var exportingURL: IdentifiableURL? = nil
    @State private var showRestoreChoice = false
    @State private var activeImporter: ImporterPurpose? = nil
    @State private var showSystemImporter = false
    @State private var diskReport: BackupManager.FolderDiskReport = BackupManager.inspectCurrentBackupFolder()

    enum ImporterPurpose {
        case bindFolder
        case restoreFolder
        case importZip
    }

    var palette: ThemePalette { prefs.palette }

    struct IdentifiableURL: Identifiable {
        let id = UUID()
        let url: URL
    }

    private var importerAllowedTypes: [UTType] {
        switch activeImporter {
        case .importZip:
            return [.zip, .archive, .data]
        case .bindFolder, .restoreFolder, .none:
            return [.folder]
        }
    }

    private func refreshDiskReport() {
        diskReport = BackupManager.inspectCurrentBackupFolder()
    }

    var body: some View {
        SubPageScaffold(title: "数据备份", palette: palette, onBack: { vm.goBack() }) {
            // 1:1 增量实时自动备份（一键开关直开 + 现场读盘核验 + 可选外部/iCloud 文件夹防掉签）
            VStack(alignment: .leading, spacing: 12) {
                Toggle(isOn: Binding(
                    get: { prefs.autoExternalBackup },
                    set: { on in
                        if on {
                            let res = BackupManager.enableDefaultMirror()
                            refreshDiskReport()
                            vm.showToast(res.ok ? "✓ \(res.message)" : res.message)
                        } else {
                            BackupManager.disableExternalMirror()
                            refreshDiskReport()
                            vm.showToast("已关闭实时自动备份")
                        }
                    }
                )) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("⚡ 开启实时自动备份")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(palette.ink)
                        Text("打开开关即刻写入生效，发布、修改、删除都会自动 1:1 实时同步")
                            .font(.system(size: 12))
                            .foregroundColor(palette.muted)
                    }
                }
                .tint(palette.accent)

                Divider()

                // 实时读盘核验状态框（真实读取目标文件夹内的 manifest.json 与 records.json，绝不黑盒）
                VStack(alignment: .leading, spacing: 5) {
                    Text(BackupManager.currentLocationLabel)
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(prefs.autoExternalBackup ? palette.ink : palette.muted)

                    if prefs.autoExternalBackup {
                        if !prefs.lastExternalBackupError.isEmpty {
                            Text("⚠ \(prefs.lastExternalBackupError)")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(palette.danger)
                                .lineSpacing(2)
                        } else if diskReport.exists {
                            Text("✓ 已读盘核实生效：文件夹内实存 \(diskReport.entryCount) 条记录、\(diskReport.mediaCount) 个媒体文件")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(palette.accent)
                            let ts = diskReport.updatedAt > 0 ? diskReport.updatedAt : prefs.lastExternalBackupAt
                            if ts > 0 {
                                Text("最新落盘时间：\(MomentFmt.full(ts))（文件夹内含「此刻-实时备份状态.txt」可随时查看）")
                                    .font(.system(size: 11))
                                    .foregroundColor(palette.muted)
                            }
                        } else {
                            Text("尚未检测到备份文件，请点击下方「立即同步验证」生成")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(palette.danger)
                        }
                    } else {
                        Text("当前状态：未开启（打开上方开关立即自动生成实时备份）")
                            .font(.system(size: 12))
                            .foregroundColor(palette.muted)
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 10).fill(palette.soft.opacity(0.65)))

                Text("提示：默认目录随开随用；若用全能签担心日后掉签卸载重装，建议在「文件」App 新建一个独立文件夹（不要用系统自动生成的同名容器），再点下方「更换备份文件夹」选定它。")
                    .font(.system(size: 11))
                    .foregroundColor(palette.muted)
                    .lineSpacing(3)

                HStack(spacing: 10) {
                    Button {
                        vm.markTransientLeave()
                        activeImporter = .bindFolder
                        showSystemImporter = true
                    } label: {
                        Text("更换备份文件夹")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(RoundedRectangle(cornerRadius: 10).fill(palette.accent))
                    }

                    Button {
                        if !prefs.autoExternalBackup {
                            prefs.autoExternalBackup = true
                        }
                        let res = BackupManager.syncMirrorImmediately()
                        refreshDiskReport()
                        vm.showToast(res.ok ? "✓ 已核实落盘：\(res.message)" : res.message)
                    } label: {
                        Text("立即同步验证")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(palette.accent)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 10)
                            .background(RoundedRectangle(cornerRadius: 10).fill(palette.soft))
                    }
                }

                Button {
                    let defHasBackup = FileManager.default.fileExists(
                        atPath: BackupManager.defaultMirrorDirectory.appendingPathComponent("manifest.json").path
                    )
                    if BackupManager.isUsingCustomFolder || defHasBackup {
                        showRestoreChoice = true
                    } else {
                        vm.markTransientLeave()
                        activeImporter = .restoreFolder
                        showSystemImporter = true
                    }
                } label: {
                    Text("一键 1:1 还原（从实时备份文件夹恢复）")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(palette.accent)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.soft))
                }

                if BackupManager.isUsingCustomFolder {
                    Button("切回默认备份目录") {
                        let res = BackupManager.switchToDefaultFolder()
                        refreshDiskReport()
                        vm.showToast(res.ok ? "✓ 已切回默认目录并完成同步" : res.message)
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(palette.muted)
                }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))
            .confirmationDialog("一键从实时备份 1:1 还原", isPresented: $showRestoreChoice, titleVisibility: .visible) {
                Button(BackupManager.isUsingCustomFolder
                       ? "从当前目录「\(prefs.externalFolderName)」还原"
                       : "从当前默认备份目录还原") {
                    do {
                        let msg = try BackupManager.restoreFromBoundFolder()
                        vm.profileChanged()
                        refreshDiskReport()
                        vm.showToast(msg)
                    } catch {
                        vm.showToast("还原失败：\(error.localizedDescription)")
                    }
                }
                Button("选择其它实时备份文件夹还原…") {
                    vm.markTransientLeave()
                    activeImporter = .restoreFolder
                    showSystemImporter = true
                }
                Button("取消", role: .cancel) {}
            } message: {
                Text("将按实时备份目录里的最新状态（含修改记录与删除状态）完整 1:1 还原。")
            }

            // 标准 .zip 导出导入（与安卓完全互通）
            VStack(alignment: .leading, spacing: 10) {
                Text("手动导出 / 导入备份包（与安卓版 100% 互通）")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.muted)

                Button {
                    exportManualZip()
                } label: {
                    Text("导出完整备份 (.zip)")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.accent))
                }

                Button {
                    vm.markTransientLeave()
                    activeImporter = .importZip
                    showSystemImporter = true
                } label: {
                    Text("导入备份包（按 ID 只增不覆盖）")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(palette.accent)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(RoundedRectangle(cornerRadius: 10).fill(palette.soft))
                }

                Text("上次手动导出：\(prefs.lastExportAt > 0 ? MomentFmt.full(prefs.lastExportAt) : "尚未导出")")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
                Text("本机数据：\(vm.db.entryCount()) 条有效记录 · 媒体占用 \(MomentFmt.size(vm.store.mediaTotalSize()))")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))
        }
        .onAppear {
            if prefs.autoExternalBackup {
                _ = BackupManager.syncMirrorImmediately()
            }
            refreshDiskReport()
        }
        .onChange(of: prefs.lastExternalBackupAt) { _ in refreshDiskReport() }
        .onChange(of: prefs.externalFolderName) { _ in refreshDiskReport() }
        .onChange(of: prefs.autoExternalBackup) { _ in refreshDiskReport() }
        .sheet(item: $exportingURL) { item in
            ShareActivityView(url: item.url)
        }
        .fileImporter(
            isPresented: $showSystemImporter,
            allowedContentTypes: importerAllowedTypes,
            allowsMultipleSelection: false
        ) { result in
            let purpose = activeImporter
            activeImporter = nil
            switch result {
            case .failure(let err):
                vm.showToast("未完成选择：\(err.localizedDescription)")
            case .success(let urls):
                guard let u = urls.first else { return }
                switch purpose {
                case .bindFolder:
                    let res = BackupManager.bindExternalFolder(u)
                    refreshDiskReport()
                    vm.showToast(res.message)
                case .restoreFolder:
                    do {
                        let msg = try BackupManager.restoreFromExternalFolder(u)
                        _ = BackupManager.bindExternalFolder(u)
                        vm.profileChanged()
                        refreshDiskReport()
                        vm.showToast(msg)
                    } catch {
                        vm.showToast("还原失败：\(error.localizedDescription)")
                    }
                case .importZip:
                    let acc = u.startAccessingSecurityScopedResource()
                    defer { if acc { u.stopAccessingSecurityScopedResource() } }
                    do {
                        let msg = try BackupManager.importZip(from: u)
                        vm.profileChanged()
                        refreshDiskReport()
                        vm.showToast(msg)
                    } catch {
                        vm.showToast("导入失败：\(error.localizedDescription)")
                    }
                case .none:
                    break
                }
            }
        }
    }

    private func exportManualZip() {
        vm.markTransientLeave()
        let f = DateFormatter()
        f.dateFormat = "yyyyMMdd-HHmm"
        let name = "此刻-备份-\(f.string(from: Date())).zip"
        let tmpURL = FileManager.default.temporaryDirectory.appendingPathComponent(name)
        try? FileManager.default.removeItem(at: tmpURL)
        do {
            let msg = try BackupManager.exportZip(to: tmpURL)
            vm.showToast(msg)
            exportingURL = IdentifiableURL(url: tmpURL)
        } catch {
            vm.showToast("导出失败：\(error.localizedDescription)")
        }
    }
}

struct ShareActivityView: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }
    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

struct DocumentPickerView: UIViewControllerRepresentable {
    let folderMode: Bool
    let onPick: (URL?) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let types: [UTType] = folderMode ? [.folder] : [.zip, .archive, .data]
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: types, asCopy: false)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let parent: DocumentPickerView
        init(_ parent: DocumentPickerView) { self.parent = parent }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            parent.dismiss()
            parent.onPick(nil)
        }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            parent.dismiss()
            parent.onPick(urls.first)
        }
    }
}

// MARK: - 子页 6：隐私（4 位独立 PIN 应用锁）
struct PrivacySubView: View {
    @ObservedObject var vm: AppViewModel
    @State private var pinInput = ""

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        SubPageScaffold(title: "隐私", palette: palette, onBack: { vm.goBack() }) {
            VStack(alignment: .leading, spacing: 10) {
                Text("4 位数字 PIN 应用锁（退到后台即锁定）")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(palette.ink)
                Text("当前状态：\(vm.prefs.isLockedEnabled ? "已开启（仅锁本机，不参与同步与备份）" : "未开启")")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)

                SecureField("输入新的 4 位数字 PIN", text: $pinInput)
                    .keyboardType(.numberPad)
                    .padding(11)
                    .background(RoundedRectangle(cornerRadius: 10).fill(palette.bg))

                HStack(spacing: 10) {
                    Button {
                        let digits = pinInput.filter(\.isNumber)
                        guard digits.count == 4 else {
                            vm.showToast("请输入刚好 4 位数字")
                            return
                        }
                        vm.prefs.setPin(digits)
                        vm.unlocked = true
                        pinInput = ""
                        vm.showToast("4 位 PIN 应用锁已启用")
                    } label: {
                        Text(vm.prefs.isLockedEnabled ? "修改 PIN" : "开启 PIN 锁")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(RoundedRectangle(cornerRadius: 10).fill(palette.accent))
                    }

                    if vm.prefs.isLockedEnabled {
                        Button("关闭应用锁") {
                            vm.prefs.setPin("")
                            vm.unlocked = true
                            vm.showToast("已关闭应用锁")
                        }
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(palette.danger)
                    }
                }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))

            VStack {
                Toggle("超过 7 天未导出备份时在时间轴提醒", isOn: Binding(
                    get: { vm.prefs.remindExport },
                    set: { vm.prefs.remindExport = $0 }
                ))
                .tint(palette.accent)
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))
        }
    }
}

// MARK: - 版本与更新记录页
struct AboutView: View {
    @ObservedObject var vm: AppViewModel
    var palette: ThemePalette { vm.prefs.palette }

    private let history: [(String, String, [String])] = [
        ("2026-12-03 15:45", "修复外部文件夹实时写入与落盘状态实时核验", [
            "根治 iOS 26 外部文件夹与全能签环境下隐藏临时文件被系统拦截导致备份目录为空的问题（改用 NSFileCoordinator 协调直写 + 现场读盘校验）",
            "修复数据备份页开关打开或更换文件夹后状态文字与时间不刷新的问题，新增实时读盘核验框与「立即同步验证」按钮",
            "备份文件夹内自动生成中文可读的「此刻-实时备份状态.txt」，打开系统「文件」App 一眼即可核对最新备份时间与记录条数"
        ]),
        ("2026-12-03 15:10", "实时自动备份一键直开开关 · 修复 iOS 26 文件夹选择", [
            "数据备份页新增「开启实时自动备份」直接开关：无需先选文件夹，点一下开关立即在默认目录自动开启 1:1 实时备份",
            "修复 iOS 26 液态玻璃系统下文件夹选择器点击「打开」无响应的问题（升级为苹果原生 SwiftUI fileImporter 接口）",
            "支持随时点击「更换备份文件夹」切到 iCloud 云盘或外部独立文件夹，选完自动保持开启状态"
        ]),
        ("2026-12-03 09:50", "1:1 增量实时自动备份 · 改删同步变 · 免手动导出", [
            "设置 → 数据备份全面升级为「1:1 增量实时自动备份」：只需首次选定一次外部文件夹（支持我的 iPhone 或 iCloud 云盘），全程免手动导出",
            "发布记录、修改内容、移入暂弃箱、新建/重命名本子、换头像昵称、多设备同步后，后台自动增量对齐",
            "媒体文件增量镜像：新增只拷新文件，绝不重复打包旧视频，丝滑不发热",
            "严格 1:1 清理：在暂弃箱彻底删除或清空时，备份目录里对应的记录与照片/视频/语音原文件同步彻底删除",
            "一键 1:1 还原：重装或换机后按备份目录最新状态完整还原，安卓与苹果实时备份目录结构 100% 互通"
        ]),
        ("2026-12-01 13:50", "本人多机全量同步 · 外人分级权限 · 修改头像留痕 · NAS 接口", [
            "新增设备身份分类：「本人设备」自动同步并查看全部历史与新发记录，三四台手机/平板拿起任意一台随时记、全员实时对齐",
            "保留「外人设备」分级权限：添加或管理设备时可设为「外人 · 全部可看」或「外人 · 选择内容可看」，默认不可删不可改，单独授权才可改",
            "移除与重加规则升级：移除设备绝不清除该设备写过的任何历史记录；再次加回后自动恢复查看允许的内容与它自己写过的记录",
            "修改记录展示升级：上方永久保留原版，下方修改块完整展示修改那台手机的「圆形头像 + 昵称 + 修改时间」及修改内容",
            "根治局域网设备明细不同步与时灵时不灵：升级单连接双向互推互拉 + 多跳全量接力同步（含设备名册、本子、记录）+ 历史 IP 自动记忆",
            "设置 → 设备同步新增「NAS / 云端服务器」接口：支持手动填写 NAS 或云服务器地址与口令、一键测速及跨网段中转同步"
        ]),
        ("2026-12-01 11:00", "iOS 原生版首发 · 原稿永久保留与修改历史对齐", [
            "纯 Swift + SwiftUI + SQLite 原生实现，与安卓 v2.2 数据库及加密协议 100% 互通",
            "同 WiFi 局域网自动发现（UDP 47831）与端到端加密同步（TCP 47832 + ECDH + AES-256-GCM）",
            "修改已发布记录不再覆盖原内容：原稿与原附件永久锁死在卡片上方，下方直接展示最新一次修改，点开可看完整修改历史过程",
            "收回成「仅自己可看」时自动收回授给别人的「可修改」权限",
            "专门内置「全能签防掉签外部目录自动双备份」，支持一键无损恢复全部记录与媒体原文件",
            "完整支持 6 套主题配色与 6 套 iPhone 桌面图标动态切换"
        ])
    ]

    var body: some View {
        SubPageScaffold(title: "版本与更新记录", palette: palette, onBack: { vm.goBack() }) {
            VStack(alignment: .leading, spacing: 6) {
                Text("此刻  v2.6 (iOS Native)")
                    .font(.system(size: 22, weight: .bold))
                    .foregroundColor(palette.accent)
                Text("内部版本 14 · 2026-12-03 构建")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
                Text("无需账号 · 无需服务器 · 数据只在这台设备和你授权的群里")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
                    .padding(.top, 4)
            }
            .padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 16).fill(palette.soft))

            ForEach(0..<history.count, id: \.self) { idx in
                let h = history[idx]
                VStack(alignment: .leading, spacing: 6) {
                    Text(h.0).font(.system(size: 12)).foregroundColor(palette.muted)
                    Text(h.1).font(.system(size: 15, weight: .bold)).foregroundColor(palette.ink)
                    ForEach(h.2, id: \.self) { line in
                        Text("·  \(line)")
                            .font(.system(size: 12))
                            .foregroundColor(palette.muted)
                            .lineSpacing(3)
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))
            }
        }
    }
}

// MARK: - 4 位 PIN 锁屏页（居中简洁无多余图标，与安卓 LockPage.java 一致）
struct LockScreenView: View {
    @ObservedObject var vm: AppViewModel
    @State private var digits: String = ""
    @State private var shakeError = false

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        VStack(spacing: 26) {
            Spacer()
            Text("此刻已锁定")
                .font(.system(size: 22, weight: .bold))
                .foregroundColor(palette.ink)
            Text(shakeError ? "PIN 不正确，请重试" : "请输入 PIN 查看你的时间轴")
                .font(.system(size: 14))
                .foregroundColor(shakeError ? palette.danger : palette.muted)

            HStack(spacing: 18) {
                ForEach(0..<4, id: \.self) { i in
                    Circle()
                        .fill(i < digits.count ? palette.accent : palette.line)
                        .frame(width: 14, height: 14)
                }
            }
            .padding(.vertical, 8)

            VStack(spacing: 14) {
                ForEach([[1, 2, 3], [4, 5, 6], [7, 8, 9]], id: \.self) { row in
                    HStack(spacing: 22) {
                        ForEach(row, id: \.self) { num in
                            keyBtn("\(num)") { appendDigit("\(num)") }
                        }
                    }
                }
                HStack(spacing: 22) {
                    Color.clear.frame(width: 68, height: 68)
                    keyBtn("0") { appendDigit("0") }
                    keyBtn("⌫") {
                        if !digits.isEmpty { digits.removeLast() }
                    }
                }
            }
            Spacer()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.bg.ignoresSafeArea())
        .onAppear { digits = "" }
    }

    private func keyBtn(_ label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 24, weight: .semibold))
                .foregroundColor(palette.ink)
                .frame(width: 68, height: 68)
                .background(Circle().fill(palette.card))
        }
        .buttonStyle(.plain)
    }

    private func appendDigit(_ d: String) {
        guard digits.count < 4 else { return }
        digits.append(d)
        shakeError = false
        if digits.count == 4 {
            if vm.prefs.verifyPin(digits) {
                digits = ""
                vm.unlocked = true
            } else {
                digits = ""
                shakeError = true
            }
        }
    }
}

// MARK: - 全屏查看照片 / 视频（右上角一键存相册）
struct MediaViewerSheet: View {
    @ObservedObject var vm: AppViewModel
    let context: ViewerContext
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let url = vm.store.fileURL(context.att.path)
        ZStack {
            Color(hex: 0x111116).ignoresSafeArea()
            VStack(spacing: 0) {
                HStack {
                    Button("‹ 返回") { dismiss() }
                        .font(.system(size: 16, weight: .medium))
                        .foregroundColor(.white)
                    Spacer()
                    Text(MomentFmt.full(context.entry.createdAt))
                        .font(.system(size: 13))
                        .foregroundColor(.gray)
                    Spacer()
                    Button("存相册") {
                        vm.store.saveToPhotoLibrary([context.att]) { n in
                            vm.showToast(n > 0 ? "已存到系统相册" : "保存失败，请检查相册权限")
                        }
                    }
                    .font(.system(size: 13, weight: .bold))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(Color.white.opacity(0.16))
                    .foregroundColor(.white)
                    .cornerRadius(8)
                }
                .padding(14)

                Spacer()

                if context.att.kind == MomentConst.VIDEO || context.att.kind == MomentConst.LIVE_VIDEO {
                    VideoPlayer(player: AVPlayer(url: url))
                        .frame(maxWidth: .infinity, maxHeight: 520)
                } else if let img = UIImage(contentsOfFile: url.path) {
                    Image(uiImage: img)
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    Text("媒体文件还在同步传输中…")
                        .foregroundColor(.white.opacity(0.7))
                }

                Spacer()
            }
        }
    }
}
