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
            .alert(item: $sync.pendingPairPrompt) { prompt in
                Alert(
                    title: Text("新设备请求加入群"),
                    message: Text("设备：「\(prompt.name)」（\(prompt.model)）\n6 位安全核对码：\(prompt.sas)\n\n请确认对方屏幕显示同一串 6 位数字后再点允许。"),
                    primaryButton: .default(Text("确认添加")) {
                        sync.respondToPairPrompt(approved: true)
                    },
                    secondaryButton: .cancel(Text("拒绝")) {
                        sync.respondToPairPrompt(approved: false)
                    }
                )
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
