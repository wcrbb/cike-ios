import SwiftUI
import UIKit

/// 与安卓 Rich.java 100% 互通的轻量富文本标记引擎：`[s:b:u:h:RRGGBB]文字[/s]`（方括号用 U+E000 转义）
enum RichText {
    static let colors: [UInt32] = [
        0xE5484D, 0xF0703F, 0xF0A62A, 0xD9B828,
        0x63A83C, 0x189A78, 0x1595BE, 0x3A6FD8,
        0x6B51CF, 0xAC4BC6, 0xDD4C8F, 0x7B624E
    ]

    static let colorNames: [String] = [
        "红", "橘红", "橙", "金黄", "草绿", "青绿",
        "湖蓝", "蓝", "紫", "品红", "粉", "棕"
    ]

    struct Segment {
        var text: String
        var bold: Bool = false
        var underline: Bool = false
        var highlight: Bool = false
        var colorHex: UInt32? = nil
    }

    static func escape(_ s: String) -> String {
        s.replacingOccurrences(of: "[", with: "\u{E000}")
    }

    static func unescape(_ s: String) -> String {
        s.replacingOccurrences(of: "\u{E000}", with: "[")
    }

    static func parseSegments(_ marked: String) -> [Segment] {
        guard !marked.isEmpty else { return [] }
        var out: [Segment] = []
        let ns = marked as NSString
        var i = 0
        let len = ns.length
        while i < len {
            let searchRange = NSRange(location: i, length: len - i)
            let open = ns.range(of: "[s:", options: [], range: searchRange)
            if open.location == NSNotFound {
                out.append(Segment(text: unescape(ns.substring(from: i))))
                break
            }
            if open.location > i {
                out.append(Segment(text: unescape(ns.substring(with: NSRange(location: i, length: open.location - i)))))
            }
            let afterOpen = open.location + 3
            let tagEnd = ns.range(of: "]", options: [], range: NSRange(location: afterOpen, length: len - afterOpen))
            if tagEnd.location == NSNotFound {
                out.append(Segment(text: unescape(ns.substring(from: open.location))))
                break
            }
            let afterTag = tagEnd.location + 1
            let close = ns.range(of: "[/s]", options: [], range: NSRange(location: afterTag, length: len - afterTag))
            if close.location == NSNotFound {
                out.append(Segment(text: unescape(ns.substring(from: open.location))))
                break
            }
            let spec = ns.substring(with: NSRange(location: afterOpen, length: tagEnd.location - afterOpen))
            let body = unescape(ns.substring(with: NSRange(location: afterTag, length: close.location - afterTag)))
            let parts = spec.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
            if !body.isEmpty {
                var seg = Segment(text: body)
                if parts.count >= 4 {
                    seg.bold = (parts[0] == "1")
                    seg.underline = (parts[1] == "1")
                    seg.highlight = (parts[2] == "1")
                    if parts[3] != "-", let hex = UInt32(parts[3], radix: 16) {
                        seg.colorHex = hex & 0xFFFFFF
                    }
                }
                out.append(seg)
            }
            i = close.location + 4
        }
        return out
    }

    static func strip(_ marked: String) -> String {
        parseSegments(marked).map(\.text).joined()
    }

    static func attributedString(_ marked: String, palette: ThemePalette, fontSize: CGFloat = 15) -> AttributedString {
        let segments = parseSegments(marked)
        var result = AttributedString()
        for seg in segments {
            var part = AttributedString(seg.text)
            part.font = seg.bold ? .system(size: fontSize, weight: .bold) : .system(size: fontSize)
            if seg.underline {
                part.underlineStyle = .single
            }
            if seg.highlight {
                part.backgroundColor = palette.soft
            }
            if let hex = seg.colorHex {
                part.foregroundColor = Color(hex: hex)
            } else {
                part.foregroundColor = palette.ink
            }
            result.append(part)
        }
        return result
    }

    // MARK: - NSAttributedString <-> Marked String（供富文本编辑器所见即所得使用）
    static let highlightKey = NSAttributedString.Key("MomentHighlight")
    static let colorHexKey = NSAttributedString.Key("MomentColorHex")

    static func nsAttributed(_ marked: String, palette: ThemePalette, fontSize: CGFloat = 16) -> NSMutableAttributedString {
        let res = NSMutableAttributedString()
        let baseColor = UIColor(palette.ink)
        let softColor = UIColor(palette.soft)
        let pStyle = NSMutableParagraphStyle()
        pStyle.lineSpacing = 4

        for seg in parseSegments(marked) {
            var attrs: [NSAttributedString.Key: Any] = [
                .font: seg.bold ? UIFont.boldSystemFont(ofSize: fontSize) : UIFont.systemFont(ofSize: fontSize),
                .foregroundColor: baseColor,
                .paragraphStyle: pStyle
            ]
            if seg.underline {
                attrs[.underlineStyle] = NSUnderlineStyle.single.rawValue
            }
            if seg.highlight {
                attrs[.backgroundColor] = softColor
                attrs[highlightKey] = true
            }
            if let hex = seg.colorHex {
                let r = CGFloat((hex >> 16) & 0xFF) / 255.0
                let g = CGFloat((hex >> 8) & 0xFF) / 255.0
                let b = CGFloat(hex & 0xFF) / 255.0
                attrs[.foregroundColor] = UIColor(red: r, green: g, blue: b, alpha: 1.0)
                attrs[colorHexKey] = NSNumber(value: hex)
            }
            res.append(NSAttributedString(string: seg.text, attributes: attrs))
        }
        return res
    }

    static func serialize(_ attr: NSAttributedString) -> String {
        let fullLen = attr.length
        guard fullLen > 0 else { return "" }
        var out = ""
        attr.enumerateAttributes(in: NSRange(location: 0, length: fullLen), options: []) { attrs, range, _ in
            let sub = (attr.string as NSString).substring(with: range)
            guard !sub.isEmpty else { return }
            var bold = false
            if let font = attrs[.font] as? UIFont {
                bold = font.fontDescriptor.symbolicTraits.contains(.traitBold)
            }
            let under = ((attrs[.underlineStyle] as? Int) ?? 0) != 0
            let hl = ((attrs[highlightKey] as? Bool) ?? false) || (attrs[.backgroundColor] != nil)
            var hexStr = "-"
            if let num = attrs[colorHexKey] as? NSNumber {
                hexStr = String(format: "%06X", num.uint32Value & 0xFFFFFF)
            }
            if !bold && !under && !hl && hexStr == "-" {
                out.append(escape(sub))
            } else {
                out.append("[s:\(bold ? 1 : 0):\(under ? 1 : 0):\(hl ? 1 : 0):\(hexStr)]\(escape(sub))[/s]")
            }
        }
        return out
    }
}
