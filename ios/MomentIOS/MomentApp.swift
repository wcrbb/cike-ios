import SwiftUI

@main
struct MomentApp: App {
    @StateObject private var vm = AppViewModel()
    @StateObject private var prefs = MomentPrefs.shared
    @StateObject private var sync = SyncEngine.shared
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ZStack(alignment: .bottom) {
                if prefs.isLockedEnabled && !vm.unlocked {
                    LockScreenView(vm: vm)
                } else {
                    activeScreen
                }

                if let toast = vm.toastMessage {
                    Text(toast)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(Capsule().fill(Color.black.opacity(0.82)))
                        .padding(.bottom, 42)
                        .transition(.opacity)
                        .zIndex(99)
                }
            }
            .onChange(of: scenePhase) { phase in
                if phase == .background {
                    vm.onSceneBackground()
                } else if phase == .active {
                    vm.onSceneActive()
                }
            }
            .onChange(of: sync.dataChangedTick) { _ in
                vm.reloadAll()
            }
            .fullScreenCover(item: $vm.viewerContext) { ctx in
                MediaViewerSheet(vm: vm, context: ctx)
            }
            .sheet(item: $sync.pendingPairPrompt) { prompt in
                PairApproveRoleSheet(vm: vm, prompt: prompt)
            }
        }
    }

    @ViewBuilder
    private var activeScreen: some View {
        switch vm.route {
        case .timeline:
            TimelineView(vm: vm)
        case .editor(let editingId):
            EditorView(vm: vm, editingId: editingId)
        case .menu:
            MenuNotebooksView(vm: vm)
        case .profile:
            ProfileView(vm: vm)
        case .recycle:
            RecycleBinView(vm: vm)
        case .settings:
            SettingsHomeView(vm: vm)
        case .subDevices:
            DevicesSubView(vm: vm)
        case .subAmap:
            AmapSubView(vm: vm)
        case .subSync:
            SyncSubView(vm: vm)
        case .subAppearance:
            AppearanceSubView(vm: vm)
        case .subBackup:
            BackupSubView(vm: vm)
        case .subPrivacy:
            PrivacySubView(vm: vm)
        case .about:
            AboutView(vm: vm)
        }
    }
}

struct PairApproveRoleSheet: View {
    @ObservedObject var vm: AppViewModel
    let prompt: SyncEngine.PendingPairPrompt

    var palette: ThemePalette { vm.prefs.palette }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("请求加入设备：「\(prompt.name)」")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(palette.ink)
                        if !prompt.model.isEmpty {
                            Text("机型：\(prompt.model)")
                                .font(.system(size: 12))
                                .foregroundColor(palette.muted)
                        }
                        Text("6 位安全核对码：\(prompt.sas)")
                            .font(.system(size: 20, weight: .bold))
                            .foregroundColor(palette.accent)
                            .padding(.top, 4)
                        Text("请先确认对方设备显示同一串 6 位数字，然后选择将它添加为哪种身份：")
                            .font(.system(size: 12))
                            .foregroundColor(palette.muted)
                    }
                    .padding(16)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 14).fill(palette.soft))

                    roleOption(
                        title: "✓  添加为「本人设备」（推荐）",
                        subtitle: "你自己的另一台手机或平板：自动同步并查看全部历史与新发记录，可直接修改记录"
                    ) {
                        SyncEngine.shared.respondToPairPrompt(approved: true, role: MomentConst.ROLE_SELF, guestPerm: MomentConst.GUEST_ALL)
                        vm.showToast("已添加为本人设备 · 正在同步全部记录与名册")
                    }

                    roleOption(
                        title: "✓  添加为「外人设备 · 选择内容可看」",
                        subtitle: "只看你单条勾选允许它看的记录；禁删，默认不可改（单独授权才可改）"
                    ) {
                        SyncEngine.shared.respondToPairPrompt(approved: true, role: MomentConst.ROLE_GUEST, guestPerm: MomentConst.GUEST_SELECTED)
                        vm.showToast("已添加为外人设备（选择内容可看）")
                    }

                    roleOption(
                        title: "✓  添加为「外人设备 · 全部可看」",
                        subtitle: "可看除私密外的全部记录；禁删，默认不可改（单独授权才可改）"
                    ) {
                        SyncEngine.shared.respondToPairPrompt(approved: true, role: MomentConst.ROLE_GUEST, guestPerm: MomentConst.GUEST_ALL)
                        vm.showToast("已添加为外人设备（全部可看）")
                    }

                    Button {
                        SyncEngine.shared.respondToPairPrompt(approved: false)
                        vm.showToast("已拒绝这次添加")
                    } label: {
                        Text("拒绝这次添加")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(palette.danger)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(RoundedRectangle(cornerRadius: 12).fill(palette.card))
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
                .padding(16)
            }
            .background(palette.bg.ignoresSafeArea())
            .navigationTitle("有设备请求加入")
            .navigationBarTitleDisplayMode(.inline)
        }
        .interactiveDismissDisabled(true)
    }

    private func roleOption(title: String, subtitle: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 5) {
                Text(title)
                    .font(.system(size: 15, weight: .bold))
                    .foregroundColor(palette.accent)
                Text(subtitle)
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
                    .lineSpacing(3)
            }
            .padding(15)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 14).fill(palette.card))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
