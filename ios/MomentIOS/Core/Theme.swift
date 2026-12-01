import SwiftUI
import UIKit

struct ThemePalette {
    let index: Int
    let name: String
    let iconName: String? // nil = 默认 B 图标
    let bgHex: UInt32
    let cardHex: UInt32
    let accentHex: UInt32
    let softHex: UInt32
    let inkHex: UInt32
    let mutedHex: UInt32
    let lineHex: UInt32
    let dangerHex: UInt32
    let liveHex: UInt32
    let cardRadius: CGFloat

    var bg: Color { Color(hex: bgHex) }
    var card: Color { Color(hex: cardHex) }
    var accent: Color { Color(hex: accentHex) }
    var soft: Color { Color(hex: softHex) }
    var ink: Color { Color(hex: inkHex) }
    var muted: Color { Color(hex: mutedHex) }
    var line: Color { Color(hex: lineHex) }
    var danger: Color { Color(hex: dangerHex) }
    var live: Color { Color(hex: liveHex) }
}

extension Color {
    init(hex: UInt32) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(red: r, green: g, blue: b)
    }
}

enum MomentTheme {
    static let all: [ThemePalette] = [
        ThemePalette(index: 0, name: "B 时间轴（默认）", iconName: nil,
                     bgHex: 0xF7F6F3, cardHex: 0xFFFFFF, accentHex: 0x6C5CE7, softHex: 0xEFEBFF,
                     inkHex: 0x22212A, mutedHex: 0x8A8896, lineHex: 0xECEAF0, dangerHex: 0xE05252, liveHex: 0xF0A03C, cardRadius: 14),
        ThemePalette(index: 1, name: "折角便签", iconName: "AppIconC1",
                     bgHex: 0xF7F5EE, cardHex: 0xFFFDF6, accentHex: 0x2E4A7D, softHex: 0xE6ECF8,
                     inkHex: 0x222C3C, mutedHex: 0x7C8494, lineHex: 0xE5DFCF, dangerHex: 0xC0392B, liveHex: 0xD98A4B, cardRadius: 6),
        ThemePalette(index: 2, name: "此刻邮戳", iconName: "AppIconC2",
                     bgHex: 0xFBF3E4, cardHex: 0xFFFCF5, accentHex: 0xD6453D, softHex: 0xF8E4DC,
                     inkHex: 0x2B2622, mutedHex: 0x8C8172, lineHex: 0xEADCC6, dangerHex: 0xB5342C, liveHex: 0xC98A3C, cardRadius: 4),
        ThemePalette(index: 3, name: "声纹纸", iconName: "AppIconC3",
                     bgHex: 0xF2F7EC, cardHex: 0xFFFFFF, accentHex: 0x124C46, softHex: 0xDCEFE2,
                     inkHex: 0x16302B, mutedHex: 0x7E9A8E, lineHex: 0xE0EDE3, dangerHex: 0xC0453D, liveHex: 0xD98A4B, cardRadius: 14),
        ThemePalette(index: 4, name: "叠日", iconName: "AppIconC4",
                     bgHex: 0xF4F0FF, cardHex: 0xFFFFFF, accentHex: 0x6C4CF1, softHex: 0xE8E0FF,
                     inkHex: 0x1B1630, mutedHex: 0x8A82A8, lineHex: 0xE7E0FA, dangerHex: 0xD0445B, liveHex: 0xE0A020, cardRadius: 6),
        ThemePalette(index: 5, name: "此刻光圈", iconName: "AppIconC5",
                     bgHex: 0xF7F4EE, cardHex: 0xFFFFFF, accentHex: 0xFF6B2C, softHex: 0xFFE9DC,
                     inkHex: 0x17171B, mutedHex: 0x8C8880, lineHex: 0xE7E2D8, dangerHex: 0xD0443C, liveHex: 0xE0933C, cardRadius: 5)
    ]

    static func palette(_ idx: Int) -> ThemePalette {
        if idx >= 0 && idx < all.count { return all[idx] }
        return all[0]
    }

    static func nextIndex(_ cur: Int) -> Int {
        (cur <= 0 || cur >= 5) ? 1 : (cur + 1)
    }

    static func syncAppIcon(_ idx: Int) {
        guard UIApplication.shared.supportsAlternateIcons else { return }
        let target = palette(idx).iconName
        if UIApplication.shared.alternateIconName != target {
            UIApplication.shared.setAlternateIconName(target) { _ in }
        }
    }
}
