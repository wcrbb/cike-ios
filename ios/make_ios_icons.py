"""生成 iOS 版「此刻」6 套桌面图标（不透明 RGB PNG，完全符合苹果 AppIcon 规范 + 支持全能签重签后动态换图标）。"""
import json
import math
import os
import struct
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS_ICONSET = os.path.join(HERE, 'MomentIOS', 'Resources', 'Assets.xcassets', 'AppIcon.appiconset')
ALT_DIR = os.path.join(HERE, 'MomentIOS', 'Resources', 'AlternateIcons')


def chunk(typ, payload):
    return struct.pack('>I', len(payload)) + typ + payload + struct.pack('>I', zlib.crc32(typ + payload) & 0xffffffff)


def write_rgb_png(path, size, rgba_rows, bg_rgb=(98, 84, 220)):
    """iOS 桌面图标要求无 Alpha 通道（Color Type 2 = Truecolor RGB），四角由系统自动裁切超椭圆。"""
    rgb_rows = []
    for r in rgba_rows:
        out = bytearray(size * 3)
        for x in range(size):
            a = r[x * 4 + 3] / 255.0
            out[x * 3] = int(bg_rgb[0] * (1 - a) + r[x * 4] * a)
            out[x * 3 + 1] = int(bg_rgb[1] * (1 - a) + r[x * 4 + 1] * a)
            out[x * 3 + 2] = int(bg_rgb[2] * (1 - a) + r[x * 4 + 2] * a)
        rgb_rows.append(out)
    raw = b''.join(b'\x00' + bytes(r) for r in rgb_rows)
    png = (b'\x89PNG\r\n\x1a\n' +
           chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 2, 0, 0, 0)) +
           chunk(b'IDAT', zlib.compress(raw, 9)) +
           chunk(b'IEND', b''))
    with open(path, 'wb') as f:
        f.write(png)


def blend(dst, src, a):
    for c in range(3):
        dst[c] = int(dst[c] * (1 - a) + src[c] * a)


def draw_b_fullbleed(size):
    s = float(size)
    rows = [bytearray(size * 4) for _ in range(size)]
    for y in range(size):
        row = rows[y]
        fy = (y + 0.5) / s
        for x in range(size):
            fx = (x + 0.5) / s
            t = max(0.0, min(1.0, fx * 0.6 + fy * 0.4))
            p = [int(90 + 48 * t), int(78 + 62 * t), int(214 + 30 * t), 255]
            ox, oy = fx - 0.5, fy - 0.5
            r = math.sqrt(ox * ox + oy * oy)
            ring = abs(r - 0.245)
            if ring < 0.016:
                blend(p, [255, 255, 255], max(0.0, min(1.0, (0.016 - ring) / 0.004)))
            if r < 0.22:
                for ang, thick, length in ((math.radians(-28), 0.014, 0.17),
                                          (math.radians(-118), 0.018, 0.115)):
                    vx, vy = math.sin(ang), -math.cos(ang)
                    proj = ox * vx + oy * vy
                    perp = abs(ox * vy - oy * vx)
                    if 0 <= proj <= length and perp < thick:
                        blend(p, [255, 255, 255], max(0.0, min(1.0, (thick - perp) / 0.003)))
            if r < 0.021:
                blend(p, [255, 255, 255], max(0.0, min(1.0, (0.021 - r) / 0.004)))
            for i, px in enumerate((0.36, 0.5, 0.64)):
                rr = math.sqrt((fx - px) ** 2 + (fy - 0.855) ** 2)
                rad = 0.026 if i == 1 else 0.019
                if rr < rad:
                    blend(p, [255, 255, 255], (0.92 if i == 1 else 0.62) *
                          max(0.0, min(1.0, (rad - rr) / 0.004)))
            row[x * 4:x * 4 + 4] = bytes([p[0], p[1], p[2], 255])
    return rows


# 复用安卓端 make_icons.py 的五套概念画法（改为铺满正方形底色供 iOS 系统切圆角）
import sys
sys.path.insert(0, os.path.abspath(os.path.join(HERE, '..', 'android-build')))
import make_icons as android_icons  # noqa: E402


def render_concept(painter, bg_col, size):
    c = android_icons.C(size)
    for y in range(size):
        for x in range(size):
            c.buf[y][x * 4:x * 4 + 4] = bytes([bg_col[0], bg_col[1], bg_col[2], 255])
    orig_bg = c.bg
    c.bg = lambda col, radius=0.0: None
    painter(c)
    c.bg = orig_bg
    return c.buf


def main():
    os.makedirs(ASSETS_ICONSET, exist_ok=True)
    os.makedirs(ALT_DIR, exist_ok=True)

    # 默认图标 AppIcon.appiconset
    primary_sizes = [
        ('icon-60@2x.png', 120, 'iphone', '60x60', '2x'),
        ('icon-60@3x.png', 180, 'iphone', '60x60', '3x'),
        ('icon-76@2x.png', 152, 'ipad', '76x76', '2x'),
        ('icon-83.5@2x.png', 167, 'ipad', '83.5x83.5', '2x'),
        ('icon-512.png', 512, 'ios-marketing', '1024x1024', '1x'),
    ]
    # 生成 1024x1024 营销图标（由 256 栅格 4x 超清放大或直接绘 512->1024，速度快且平滑）
    for fname, sz, idiom, pt, scale in primary_sizes:
        if sz == 512:
            rows256 = draw_b_fullbleed(256)
            rows1024 = []
            for y in range(1024):
                src_r = rows256[y // 4]
                dst_r = bytearray(1024 * 4)
                for x in range(1024):
                    sx = (x // 4) * 4
                    dst_r[x * 4:x * 4 + 4] = src_r[sx:sx + 4]
                rows1024.append(dst_r)
            write_rgb_png(os.path.join(ASSETS_ICONSET, 'icon-1024.png'), 1024, rows1024)
        else:
            write_rgb_png(os.path.join(ASSETS_ICONSET, fname), sz, draw_b_fullbleed(sz))

    contents = {
        "images": [
            {"filename": "icon-60@2x.png", "idiom": "iphone", "scale": "2x", "size": "60x60"},
            {"filename": "icon-60@3x.png", "idiom": "iphone", "scale": "3x", "size": "60x60"},
            {"filename": "icon-76@2x.png", "idiom": "ipad", "scale": "2x", "size": "76x76"},
            {"filename": "icon-83.5@2x.png", "idiom": "ipad", "scale": "2x", "size": "83.5x83.5"},
            {"filename": "icon-1024.png", "idiom": "ios-marketing", "scale": "1x", "size": "1024x1024"}
        ],
        "info": {"author": "xcode", "version": 1}
    }
    with open(os.path.join(ASSETS_ICONSET, 'Contents.json'), 'w', encoding='utf-8') as f:
        json.dump(contents, f, indent=2)

    with open(os.path.join(HERE, 'MomentIOS', 'Resources', 'Assets.xcassets', 'Contents.json'), 'w', encoding='utf-8') as f:
        json.dump({"info": {"author": "xcode", "version": 1}}, f, indent=2)

    # 同时输出散装主图标文件（确保全能签解析与桌面显示 100% 命中紫色表盘主图标）
    for suffix, sz in (('@2x.png', 120), ('@3x.png', 180), ('@2x~ipad.png', 167)):
        write_rgb_png(os.path.join(ALT_DIR, 'AppIcon' + suffix), sz, draw_b_fullbleed(sz))

    # 五套可切换桌面图标（AppIconC1..AppIconC5）
    concepts = [
        ('AppIconC1', android_icons.c1_fold, [46, 74, 125]),
        ('AppIconC2', android_icons.c2_stamp, [251, 243, 228]),
        ('AppIconC3', android_icons.c3_wave, [18, 76, 70]),
        ('AppIconC4', android_icons.c4_stack, [244, 240, 255]),
        ('AppIconC5', android_icons.c5_aperture, [23, 23, 27]),
    ]
    for base, painter, bg_col in concepts:
        for suffix, sz in (('@2x.png', 120), ('@3x.png', 180), ('@2x~ipad.png', 167)):
            buf = render_concept(painter, bg_col, sz)
            write_rgb_png(os.path.join(ALT_DIR, base + suffix), sz, buf, tuple(bg_col))
    print('iOS AppIcons generated successfully (Primary + 5 Alternate Icons).')


if __name__ == '__main__':
    main()
