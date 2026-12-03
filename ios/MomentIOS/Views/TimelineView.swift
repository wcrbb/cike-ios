import SwiftUI

struct TimelineView: View {
    @ObservedObject var vm: AppViewModel
    @ObservedObject var sync = SyncEngine.shared

    @State private var permSheetEntry: EntryItem? = nil
    @State private var historySheetEntry: EntryItem? = nil
    @State private var deliverySheetEntry: EntryItem? = nil
    @State private var otherDeviceSheetId: String? = nil
    @State private var renamingPlaceEntry: EntryItem? = nil
    @State private var customPlaceInput: String = ""
    @State private var dummyVis = MomentConst.VIS_OWNERS
    @State private var dummyShared = ""
    @State private var dummyEditTo = ""
    @State private var dummyEditAll = false

    var palette: ThemePalette { vm.prefs.palette }

    var pinnedEntries: [EntryItem] {
        vm.entries.filter { (vm.pinnedMap[$0.id] ?? 0) > 0 }
    }

    var normalGroupedByDay: [(dayKey: String, dayTitle: String, items: [EntryItem])] {
        var result: [(String, String, [EntryItem])] = []
        let unpinned = vm.entries.filter { (vm.pinnedMap[$0.id] ?? 0) == 0 }
        for e in unpinned {
            let k = MomentFmt.dayKey(e.createdAt)
            if let lastIdx = result.indices.last, result[lastIdx].0 == k {
                result[lastIdx].2.append(e)
            } else {
                result.append((k, MomentFmt.dayTitle(e.createdAt), [e]))
            }
        }
        return result
    }

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            VStack(spacing: 0) {
                topBar
                syncStatusRow

                if vm.selectMode {
                    batchSelectBar
                }

                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 10) {
                        summaryBanner
                        if shouldRemindExport {
                            remindExportBanner
                        }
                        if vm.entries.isEmpty {
                            emptyStateCard
                        } else {
                            if !pinnedEntries.isEmpty {
                                sectionTitle("📌  置顶")
                                ForEach(pinnedEntries) { entry in
                                    entryCard(entry, isPinned: true)
                                }
                            }
                            ForEach(normalGroupedByDay, id: \.dayKey) { group in
                                dayHeader(group.dayTitle)
                                ForEach(group.items) { entry in
                                    entryCard(entry, isPinned: false)
                                }
                            }
                        }
                        Spacer().frame(height: 84)
                    }
                    .padding(.horizontal, 14)
                    .padding(.top, 8)
                }
                .refreshable {
                    sync.now()
                    try? await Task.sleep(nanoseconds: 900_000_000)
                    vm.reloadAll()
                }
            }
            .background(palette.bg.ignoresSafeArea())

            if !vm.selectMode {
                Button {
                    vm.navigate(.editor(editingId: nil))
                } label: {
                    Text("＋")
                        .font(.system(size: 28, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: 56, height: 56)
                        .background(Circle().fill(palette.accent).shadow(color: Color.black.opacity(0.18), radius: 8, x: 0, y: 4))
                }
                .padding(.trailing, 20)
                .padding(.bottom, 22)
            }
        }
        .sheet(item: $permSheetEntry) { e in
            VisibilityPermSheet(
                vm: vm,
                entry: e,
                draftVis: $dummyVis,
                draftSharedTo: $dummyShared,
                draftEditableTo: $dummyEditTo,
                draftEditAll: $dummyEditAll,
                isPostPublish: true
            )
        }
        .sheet(item: $historySheetEntry) { e in
            RevisionHistorySheet(vm: vm, entry: e)
        }
        .sheet(item: $deliverySheetEntry) { e in
            DeliveryListSheet(vm: vm, entry: e)
        }
        .alert("设备资料", isPresented: Binding(
            get: { otherDeviceSheetId != nil },
            set: { if !$0 { otherDeviceSheetId = nil } }
        )) {
            Button("关闭", role: .cancel) { otherDeviceSheetId = nil }
        } message: {
            if let did = otherDeviceSheetId {
                let d = vm.db.device(did)
                Text("\(vm.deviceName(did))\n\(d?.model ?? "群内设备")\n\n头像和设备名由本人自己在那台设备上设置；这台设备只能查看。")
            }
        }
        .alert("地点名字", isPresented: Binding(
            get: { renamingPlaceEntry != nil },
            set: { if !$0 { renamingPlaceEntry = nil } }
        )) {
            TextField("给这个地点起个名字", text: $customPlaceInput)
            Button("取消", role: .cancel) { renamingPlaceEntry = nil }
            Button("保存") {
                if let e = renamingPlaceEntry {
                    let s = customPlaceInput.trimmingCharacters(in: .whitespacesAndNewlines)
                    vm.db.setAddress(e.id, address: s)
                    vm.reloadAll()
                    BackupManager.triggerExternalMirrorIfEnabled()
                    vm.showToast(s.isEmpty ? "已清除地名" : "已记下地名")
                }
                renamingPlaceEntry = nil
            }
        }
    }

    // MARK: - 顶部栏与状态行
    private var topBar: some View {
        HStack(spacing: 10) {
            Button {
                vm.navigate(.menu)
            } label: {
                Text("☰")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundColor(palette.ink)
                    .frame(width: 36, height: 36)
                    .background(RoundedRectangle(cornerRadius: 10).fill(palette.card))
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Text(vm.db.notebookName(vm.prefs.notebookId))
                .font(.system(size: 19, weight: .bold))
                .foregroundColor(palette.ink)

            Spacer()

            Button {
                vm.cycleTheme()
            } label: {
                Text("主题")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.accent)
                    .padding(.horizontal, 14)
                    .frame(height: 34)
                    .background(RoundedRectangle(cornerRadius: 9).fill(palette.soft))
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    private var syncStatusRow: some View {
        Button {
            vm.navigate(.subSync)
        } label: {
            HStack {
                Text("⟳  \(sync.statusText)  · 下拉可立即同步 · 同步状态 ›")
                    .font(.system(size: 11))
                    .foregroundColor(palette.muted)
                    .lineLimit(1)
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var batchSelectBar: some View {
        VStack(spacing: 8) {
            HStack {
                Button("全选") {
                    for e in vm.entries { vm.selectedIds.insert(e.id) }
                }
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(palette.accent)

                Spacer()
                Text("已选 \(vm.selectedIds.count) 条")
                    .font(.system(size: 13))
                    .foregroundColor(palette.muted)
                Spacer()

                Button("取消") {
                    vm.selectMode = false
                    vm.selectedIds.removeAll()
                }
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(palette.accent)
            }

            HStack(spacing: 10) {
                Button {
                    vm.batchPinSelected()
                } label: {
                    Text("📌  批量置顶")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(palette.accent)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(RoundedRectangle(cornerRadius: 8).fill(palette.soft))
                }

                Button {
                    vm.batchTrashSelected()
                } label: {
                    Text("🗑  移入暂弃箱")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(palette.danger)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(RoundedRectangle(cornerRadius: 8).fill(palette.soft))
                }
            }
        }
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 12).fill(palette.card))
        .padding(.horizontal, 14)
        .padding(.bottom, 6)
    }

    private var summaryBanner: some View {
        let lastAt = vm.db.lastPublishedAt(notebookId: vm.prefs.notebookId)
        let total = vm.db.entryCount()
        return HStack {
            VStack(alignment: .leading, spacing: 3) {
                Text(MomentFmt.ago(lastAt))
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(palette.accent)
                Text("共 \(total) 条记录 · 私密记录只留本机")
                    .font(.system(size: 12))
                    .foregroundColor(palette.muted)
            }
            Spacer()
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(RoundedRectangle(cornerRadius: 14).fill(palette.soft))
    }

    private var shouldRemindExport: Bool {
        if vm.prefs.autoExternalBackup { return false }
        guard vm.prefs.remindExport, !vm.entries.isEmpty else { return false }
        let last = max(vm.prefs.lastExportAt, vm.prefs.lastExternalBackupAt)
        return last == 0 || (MomentPayload.nowMs() - last > 7 * 24 * 3600 * 1000)
    }

    private var remindExportBanner: some View {
        HStack {
            Text("有一阵子没导出备份了，建议到「数据备份」存一份或开启防掉签自动双备份")
                .font(.system(size: 12))
                .foregroundColor(Color(hex: 0x95661C))
            Spacer()
            Button("去设置") {
                vm.navigate(.subBackup)
            }
            .font(.system(size: 12, weight: .bold))
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(Color.white)
            .foregroundColor(Color(hex: 0x95661C))
            .cornerRadius(8)
        }
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 14).fill(Color(hex: 0xFFF3DF)))
    }

    private var emptyStateCard: some View {
        VStack(spacing: 12) {
            Text("还没有第一条")
                .font(.system(size: 17, weight: .bold))
                .foregroundColor(palette.ink)
            Text("想到什么，抬手就发一条。\n文字、语音、照片、视频都行，时间会自动记下。")
                .font(.system(size: 13))
                .foregroundColor(palette.muted)
                .multilineTextAlignment(.center)
                .lineSpacing(4)
            Button {
                vm.navigate(.editor(editingId: nil))
            } label: {
                Text("写第一条")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(.white)
                    .padding(.horizontal, 22)
                    .padding(.vertical, 10)
                    .background(RoundedRectangle(cornerRadius: 12).fill(palette.accent))
            }
            .padding(.top, 4)
        }
        .padding(.vertical, 38)
        .padding(.horizontal, 24)
        .frame(maxWidth: .infinity)
        .background(RoundedRectangle(cornerRadius: 18).fill(palette.card))
    }

    private func sectionTitle(_ s: String) -> some View {
        Text(s)
            .font(.system(size: 12, weight: .bold))
            .foregroundColor(palette.muted)
            .padding(.top, 6)
    }

    private func dayHeader(_ s: String) -> some View {
        Text(s)
            .font(.system(size: 13, weight: .bold))
            .foregroundColor(palette.ink)
            .padding(.top, 8)
    }

    // MARK: - 单条记录卡片（上半部分：最初原稿永久锁死；下半部分：最新一次修改 + 查看历史修改记录）
    private func entryCard(_ e: EntryItem, isPinned: Bool) -> some View {
        let mine = (e.origin == 0 || e.deviceId == vm.prefs.deviceId)
        let canManage = mine || vm.isMyDeviceOwner
        let authorId = mine ? vm.prefs.deviceId : e.deviceId
        let authorBaseName = vm.deviceName(authorId)
        let who = mine ? "\(authorBaseName)（本机）" : authorBaseName
        let latest = e.latestRevision

        return VStack(alignment: .leading, spacing: 8) {
            // 卡片头部：头像 + 作者 + 首次发布时间 + 可见范围标签
            HStack(spacing: 8) {
                if vm.selectMode {
                    Image(systemName: vm.selectedIds.contains(e.id) ? "checkmark.square.fill" : "square")
                        .font(.system(size: 18))
                        .foregroundColor(palette.accent)
                }

                Button {
                    guard !vm.selectMode else { return }
                    if mine { vm.navigate(.profile) }
                    else { otherDeviceSheetId = authorId }
                } label: {
                    AvatarCircleView(base64: vm.deviceAvatar(authorId), seed: authorId, label: authorBaseName, size: 28)
                }
                .buttonStyle(.plain)

                Text("\(who) · 发布于 \(MomentFmt.time(e.createdAt))")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(palette.ink)
                    .lineLimit(1)

                Spacer()

                if canManage {
                    let isPriv = (e.visibility == MomentConst.VIS_PRIVATE)
                    Button {
                        guard !vm.selectMode else { return }
                        permSheetEntry = e
                    } label: {
                        Text(visibilityTagText(e))
                            .font(.system(size: 10, weight: .bold))
                            .foregroundColor(isPriv ? palette.muted : palette.accent)
                            .lineLimit(1)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(RoundedRectangle(cornerRadius: 8).fill(isPriv ? palette.bg : palette.soft))
                    }
                    .buttonStyle(.plain)
                }

                if isPinned {
                    Text("📌").font(.system(size: 11))
                }
            }

            // 上半部分：最初发布的原始定稿内容（永远保留）
            if !RichText.strip(e.text).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Text(RichText.attributedString(e.text, palette: palette, fontSize: 15))
                    .lineSpacing(4)
            }

            MediaStripView(entry: e, atts: e.atts, palette: palette, thumbSize: 92) { tapped in
                guard !vm.selectMode else { return }
                vm.viewerContext = ViewerContext(entry: e, att: tapped)
            }

            ForEach(e.atts.filter { $0.kind == MomentConst.AUDIO }) { audioAtt in
                VoiceBarView(att: audioAtt, palette: palette)
            }

            if e.hasLocation {
                Menu {
                    if canManage {
                        Button("给这个地点命名") {
                            customPlaceInput = e.address
                            renamingPlaceEntry = e
                        }
                        Button("让高德自动解析地名") {
                            resolvePlace(e)
                        }
                    }
                    Button("在地图里看") {
                        if let la = e.lat, let lo = e.lon {
                            vm.markTransientLeave()
                            GeoService.openInSystemMaps(lat: la, lon: lo, name: e.address)
                        }
                    }
                } label: {
                    Text("⌖  \(MomentFmt.location(e))")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(palette.accent)
                }
            }

            // 下半部分（方案 B + 修改手机圆形头像与昵称）：原版保留在上方，下方独立展示最新修改
            if let rev = latest {
                let revMine = (rev.who == vm.prefs.deviceId)
                let revBaseName = vm.deviceName(rev.who)
                let revWho = revMine ? "\(revBaseName)（本机）" : revBaseName
                VStack(alignment: .leading, spacing: 7) {
                    HStack(spacing: 7) {
                        Button {
                            guard !vm.selectMode else { return }
                            if revMine { vm.navigate(.profile) }
                            else if !rev.who.isEmpty { otherDeviceSheetId = rev.who }
                        } label: {
                            AvatarCircleView(base64: vm.deviceAvatar(rev.who), seed: rev.who, label: revBaseName, size: 24)
                        }
                        .buttonStyle(.plain)

                        Text("✎ \(revWho) · 修改于 \(MomentFmt.full(rev.at))")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(palette.accent)
                            .lineLimit(1)
                    }

                    if !RichText.strip(rev.text).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text(RichText.attributedString(rev.text, palette: palette, fontSize: 15))
                            .lineSpacing(4)
                    }

                    MediaStripView(entry: e, atts: rev.atts, palette: palette, thumbSize: 88) { tapped in
                        guard !vm.selectMode else { return }
                        vm.viewerContext = ViewerContext(entry: e, att: tapped)
                    }

                    ForEach(rev.atts.filter { $0.kind == MomentConst.AUDIO }) { audioAtt in
                        VoiceBarView(att: audioAtt, palette: palette)
                    }

                    if rev.hasLocation {
                        Button {
                            if let la = rev.lat, let lo = rev.lon {
                                vm.markTransientLeave()
                                GeoService.openInSystemMaps(lat: la, lon: lo, name: rev.address)
                            }
                        } label: {
                            Text("⌖  \(MomentFmt.revisionLocation(rev))")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(palette.accent)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 12).fill(palette.bg))
            }

            // 本人设备或作者本机底部「👥 权限 ›」入口
            if canManage {
                Button {
                    guard !vm.selectMode else { return }
                    permSheetEntry = e
                } label: {
                    HStack {
                        Text("👥  权限  ›")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(palette.accent)
                        Spacer()
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 11)
                    .background(RoundedRectangle(cornerRadius: 12).fill(palette.soft))
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .padding(.top, 2)
            }

            // 历史修改记录入口（点开查看最初原稿与中间历次修改过程）
            let edits = e.editCount
            if edits > 0 {
                Button {
                    guard !vm.selectMode else { return }
                    historySheetEntry = e
                } label: {
                    Text(latest != nil
                         ? "✎  查看历史修改记录（共 \(edits) 次） ›"
                         : "✎  已修改 \(edits) 次 · 最后 \(MomentFmt.time(e.editedAt)) 由 \(vm.deviceName(e.editedBy))")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundColor(palette.accent)
                }
                .buttonStyle(.plain)
            }

            // 作者本机「已送达」状态行
            if mine {
                let delivCount = vm.db.deliveries(entryId: e.id).count
                Button {
                    guard !vm.selectMode else { return }
                    deliverySheetEntry = e
                } label: {
                    Text("👁  已送达 \(delivCount) 台设备 · 点开看名单")
                        .font(.system(size: 11))
                        .foregroundColor(palette.muted)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(14)
        .background(RoundedRectangle(cornerRadius: palette.cardRadius).fill(palette.card))
        .contentShape(Rectangle())
        .onTapGesture {
            if vm.selectMode {
                if vm.selectedIds.contains(e.id) { vm.selectedIds.remove(e.id) }
                else { vm.selectedIds.insert(e.id) }
            }
        }
        .contextMenu {
            Button(isPinned ? "取消置顶" : "📌  置顶") {
                vm.togglePin(e)
            }
            if vm.canEditEntry(e) {
                Button("✎  修改这一条") {
                    vm.navigate(.editor(editingId: e.id))
                }
            }
            let savable = e.allMediaAtts.filter { $0.kind == MomentConst.IMAGE || $0.kind == MomentConst.VIDEO || $0.kind == MomentConst.LIVE_STILL }
            if !savable.isEmpty {
                Button("💾  保存到相册（\(savable.count) 个）") {
                    vm.store.saveToPhotoLibrary(savable) { n in
                        vm.showToast(n > 0 ? "已保存 \(n) 个到相册" : "保存失败，请检查相册权限")
                    }
                }
            }
            Button("☐  多选") {
                vm.selectMode = true
                vm.selectedIds = [e.id]
            }
            if canManage {
                Button(role: .destructive) {
                    vm.moveToTrash(e)
                } label: {
                    Text("🗑  移到暂弃箱")
                }
            }
        }
    }

    private func visibilityTagText(_ e: EntryItem) -> String {
        if e.visibility == MomentConst.VIS_ALL { return "所有人可看" }
        if e.visibility == MomentConst.VIS_OWNERS { return "本人设备可看" }
        if e.visibility == MomentConst.VIS_MEMBERS {
            let ids = e.sharedTo.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
            if ids.count == 1 { return "指定：\(vm.deviceName(ids[0]))" }
            return "指定 \(ids.count) 台可看"
        }
        return "仅本人私密"
    }

    private func resolvePlace(_ e: EntryItem) {
        guard vm.prefs.hasAmapKey else {
            vm.showToast("还没填高德 Key：设置 → 高德地点服务")
            return
        }
        guard let la = e.lat, let lo = e.lon else { return }
        vm.showToast("正在解析地名…")
        GeoService.resolvePlace(lat: la, lon: lo, apiKey: vm.prefs.amapKey) { place in
            if let p = place, !p.isEmpty {
                vm.db.setAddress(e.id, address: p)
                vm.reloadAll()
                BackupManager.triggerExternalMirrorIfEnabled()
                vm.showToast("地名：\(p)")
            } else {
                vm.showToast("没解析出来，可以手动命名")
            }
        }
    }
}
