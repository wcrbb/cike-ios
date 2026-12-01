"""纯标准库绘制「此刻」启动图标：B 默认 + 五套概念备选，各输出 5 个密度 PNG。"""
import math
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(ROOT, 'android', 'res')
DENSITIES = (('mdpi', 48), ('hdpi', 72), ('xhdpi', 96),
             ('xxhdpi', 144), ('xxxhdpi', 192))


def chunk(typ, payload):
    return struct.pack('>I', len(payload)) + typ + payload + \
        struct.pack('>I', zlib.crc32(typ + payload) & 0xffffffff)


def write_png(path, size, rows):
    raw = b''.join(b'\x00' + bytes(r) for r in rows)
    png = b'\x89PNG\r\n\x1a\n' + \
        chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0)) + \
        chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b'')
    with open(path, 'wb') as f:
        f.write(png)


def blend(dst, src, a):
    for c in range(3):
        dst[c] = int(dst[c] * (1 - a) + src[c] * a)


def draw_b(size):
    """已定稿的 B 时间轴默认图标：紫色表盘 + 时间轴三点。"""
    s = float(size)
    rows = [bytearray(size * 4) for _ in range(size)]
    radius = s * 0.225
    for y in range(size):
        row = rows[y]
        fy = (y + 0.5) / s
        for x in range(size):
            fx = (x + 0.5) / s
            cx = min(max(fx * s, radius), s - radius)
            cy = min(max(fy * s, radius), s - radius)
            dx, dy = fx * s - cx, fy * s - cy
            aa = max(0.0, min(1.0, radius - math.sqrt(dx * dx + dy * dy)))
            if aa <= 0:
                continue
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
            row[x * 4:x * 4 + 4] = bytes([p[0], p[1], p[2], int(255 * aa)])
    return rows


class C:
    """归一化坐标的极简画布，带 1px 覆盖率抗锯齿。"""

    def __init__(self, n):
        self.n = n
        self.buf = [bytearray(n * 4) for _ in range(n)]

    def cov(self, d):
        return max(0.0, min(1.0, 0.5 - d * self.n))

    def put(self, x, y, col, a):
        if a <= 0 or x < 0 or y < 0 or x >= self.n or y >= self.n:
            return
        row = self.buf[y]
        i = x * 4
        row[i] = int(row[i] * (1 - a) + col[0] * a)
        row[i + 1] = int(row[i + 1] * (1 - a) + col[1] * a)
        row[i + 2] = int(row[i + 2] * (1 - a) + col[2] * a)

    def bg(self, col, radius=0.225):
        n, r = self.n, radius
        for y in range(n):
            fy = (y + 0.5) / n
            for x in range(n):
                fx = (x + 0.5) / n
                cx, cy = min(max(fx, r), 1 - r), min(max(fy, r), 1 - r)
                d = math.sqrt((fx - cx) ** 2 + (fy - cy) ** 2) - r
                a = self.cov(d)
                if a > 0:
                    i = x * 4
                    self.buf[y][i:i + 4] = bytes([col[0], col[1], col[2], int(255 * a)])

    def rect(self, x0, y0, x1, y1, col, a=1.0):
        n = self.n
        for y in range(max(0, int(y0 * n) - 1), min(n, int(y1 * n) + 2)):
            fy = (y + 0.5) / n
            for x in range(max(0, int(x0 * n) - 1), min(n, int(x1 * n) + 2)):
                fx = (x + 0.5) / n
                d = max(x0 - fx, fx - x1, y0 - fy, fy - y1)
                v = self.cov(d)
                if v > 0:
                    self.put(x, y, col, v * a)

    def outline_rect(self, x0, y0, x1, y1, w, col):
        self.line(x0, y0, x1, y0, w, col)
        self.line(x1, y0, x1, y1, w, col)
        self.line(x1, y1, x0, y1, w, col)
        self.line(x0, y1, x0, y0, w, col)

    def circle(self, cx, cy, r, col):
        n = self.n
        for y in range(max(0, int((cy - r) * n) - 2), min(n, int((cy + r) * n) + 2)):
            fy = (y + 0.5) / n
            for x in range(max(0, int((cx - r) * n) - 2), min(n, int((cx + r) * n) + 2)):
                fx = (x + 0.5) / n
                v = self.cov(math.hypot(fx - cx, fy - cy) - r)
                if v > 0:
                    self.put(x, y, col, v)

    def ring(self, cx, cy, r, w, col):
        n = self.n
        rr = r + w
        for y in range(max(0, int((cy - rr) * n) - 2), min(n, int((cy + rr) * n) + 2)):
            fy = (y + 0.5) / n
            for x in range(max(0, int((cx - rr) * n) - 2), min(n, int((cx + rr) * n) + 2)):
                fx = (x + 0.5) / n
                v = self.cov(abs(math.hypot(fx - cx, fy - cy) - r) - w / 2)
                if v > 0:
                    self.put(x, y, col, v)

    def arc(self, cx, cy, r, w, a0, a1, col):
        n = self.n
        rr = r + w
        for y in range(max(0, int((cy - rr) * n) - 2), min(n, int((cy + rr) * n) + 2)):
            fy = (y + 0.5) / n
            for x in range(max(0, int((cx - rr) * n) - 2), min(n, int((cx + rr) * n) + 2)):
                fx = (x + 0.5) / n
                ang = math.atan2(fy - cy, fx - cx) % (2 * math.pi)
                if not (a0 <= ang <= a1):
                    continue
                v = self.cov(abs(math.hypot(fx - cx, fy - cy) - r) - w / 2)
                if v > 0:
                    self.put(x, y, col, v)

    def line(self, x0, y0, x1, y1, w, col):
        n = self.n
        dx, dy = x1 - x0, y1 - y0
        L = dx * dx + dy * dy
        lo, hi = min(x0, x1) - w, max(x0, x1) + w
        vlo, vhi = min(y0, y1) - w, max(y0, y1) + w
        for y in range(max(0, int(vlo * n) - 2), min(n, int(vhi * n) + 2)):
            fy = (y + 0.5) / n
            for x in range(max(0, int(lo * n) - 2), min(n, int(hi * n) + 2)):
                fx = (x + 0.5) / n
                t = 0.0 if L == 0 else max(0.0, min(1.0, ((fx - x0) * dx + (fy - y0) * dy) / L))
                v = self.cov(math.hypot(fx - (x0 + t * dx), fy - (y0 + t * dy)) - w / 2)
                if v > 0:
                    self.put(x, y, col, v)

    def polyline(self, pts, w, col):
        for i in range(len(pts) - 1):
            self.line(pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1], w, col)

    def tri(self, p0, p1, p2, col):
        n = self.n
        xs, ys = [p[0] for p in (p0, p1, p2)], [p[1] for p in (p0, p1, p2)]
        lo, hi, vlo, vhi = min(xs), max(xs), min(ys), max(ys)
        def side(ax, ay, bx, by, px, py):
            return (bx - ax) * (py - ay) - (by - ay) * (px - ax)
        s = 1 if side(*p0, *p1, *p2) >= 0 else -1
        for y in range(max(0, int(vlo * n) - 2), min(n, int(vhi * n) + 2)):
            fy = (y + 0.5) / n
            for x in range(max(0, int(lo * n) - 2), min(n, int(hi * n) + 2)):
                fx = (x + 0.5) / n
                a = s * side(*p0, *p1, fx, fy)
                b = s * side(*p1, *p2, fx, fy)
                c = s * side(*p2, *p0, fx, fy)
                if a >= 0 and b >= 0 and c >= 0:
                    self.put(x, y, col, 1.0)

    def poly(self, pts, col):
        for i in range(1, len(pts) - 1):
            self.tri(pts[0], pts[i], pts[i + 1], col)


def c1_fold(c):
    """1 折角便签：靛蓝底、奶油纸、珊瑚折角、三行文字线、此刻墨点。"""
    c.bg([46, 74, 125])
    c.rect(0.29, 0.22, 0.73, 0.80, [201, 211, 230])
    c.rect(0.24, 0.17, 0.74, 0.79, [255, 246, 224])
    c.tri((0.63, 0.17), (0.74, 0.17), (0.74, 0.28), [255, 122, 89])
    c.tri((0.63, 0.17), (0.63, 0.28), (0.74, 0.28), [228, 201, 168])
    for y, x1 in ((0.36, 0.66), (0.47, 0.66), (0.58, 0.56)):
        c.line(0.32, y, x1, y, 0.022, [46, 74, 125])
    c.circle(0.68, 0.70, 0.045, [255, 122, 89])


def c2_stamp(c):
    """2 此刻邮戳：朱砂虚线圆、内圈、指针、印泥点。"""
    c.bg([251, 243, 228])
    for k in range(24):
        a0 = 2 * math.pi * k / 24 + 0.02
        a1 = 2 * math.pi * (k + 0.62) / 24
        c.arc(0.5, 0.5, 0.355, 0.030, a0, a1, [214, 69, 61])
    c.ring(0.5, 0.5, 0.275, 0.006, [214, 69, 61])
    c.line(0.5, 0.5, 0.5, 0.30, 0.030, [43, 38, 34])
    c.line(0.5, 0.5, 0.66, 0.57, 0.030, [43, 38, 34])
    c.circle(0.5, 0.5, 0.038, [214, 69, 61])
    c.circle(0.19, 0.22, 0.030, [251, 243, 228])
    c.circle(0.81, 0.78, 0.030, [251, 243, 228])


def c3_wave(c):
    """3 声纹纸：墨绿底、米白纸卡、一道声波纹、荧光此刻点。"""
    c.bg([18, 76, 70])
    c.rect(0.16, 0.24, 0.84, 0.76, [242, 247, 236])
    c.tri((0.72, 0.24), (0.84, 0.24), (0.84, 0.36), [111, 227, 176])
    pts = [(0.21, 0.50), (0.29, 0.50), (0.35, 0.35), (0.43, 0.66),
           (0.51, 0.41), (0.58, 0.59), (0.65, 0.45), (0.71, 0.50)]
    c.polyline(pts, 0.022, [18, 76, 70])
    c.circle(0.78, 0.50, 0.046, [111, 227, 176])
    c.ring(0.78, 0.50, 0.046, 0.008, [18, 76, 70])


def c4_stack(c):
    """4 叠日：三张错位卡片、硬边影、亮黄衬底、紫圆点。"""
    c.bg([244, 240, 255])
    c.rect(0.19, 0.29, 0.71, 0.79, [27, 22, 48])
    c.rect(0.23, 0.21, 0.75, 0.71, [255, 216, 77])
    c.rect(0.28, 0.30, 0.80, 0.80, [255, 255, 255])
    c.outline_rect(0.28, 0.30, 0.80, 0.80, 0.012, [108, 76, 241])
    c.line(0.35, 0.43, 0.72, 0.43, 0.026, [108, 76, 241])
    c.line(0.35, 0.55, 0.60, 0.55, 0.026, [27, 22, 48])
    c.circle(0.73, 0.72, 0.050, [108, 76, 241])


def c5_aperture(c):
    """5 此刻光圈：炭黑底、方形取景框、橙色光圈叶片、中心亮点。"""
    c.bg([23, 23, 27])
    c.outline_rect(0.20, 0.20, 0.80, 0.80, 0.013, [247, 244, 238])
    c.ring(0.5, 0.5, 0.275, 0.018, [255, 107, 44])
    c.poly([(0.5, 0.25), (0.71, 0.375), (0.71, 0.625),
            (0.5, 0.75), (0.29, 0.625), (0.29, 0.375)], [255, 107, 44])
    c.circle(0.5, 0.50, 0.072, [23, 23, 27])
    c.circle(0.5, 0.50, 0.030, [247, 244, 238])
    c.line(0.20, 0.34, 0.20, 0.20, 0.022, [247, 244, 238])
    c.line(0.20, 0.20, 0.34, 0.20, 0.022, [247, 244, 238])
    c.line(0.80, 0.66, 0.80, 0.80, 0.022, [247, 244, 238])
    c.line(0.80, 0.80, 0.66, 0.80, 0.022, [247, 244, 238])


PAINTERS = [
    ('ic_launcher_c1.png', c1_fold),
    ('ic_launcher_c2.png', c2_stamp),
    ('ic_launcher_c3.png', c3_wave),
    ('ic_launcher_c4.png', c4_stack),
    ('ic_launcher_c5.png', c5_aperture),
]


def main():
    for density, size in DENSITIES:
        folder = os.path.join(RES, 'mipmap-' + density)
        os.makedirs(folder, exist_ok=True)
        write_png(os.path.join(folder, 'ic_launcher.png'), size, draw_b(size))
        for name, painter in PAINTERS:
            c = C(size)
            painter(c)
            write_png(os.path.join(folder, name), size, c.buf)
        print('mipmap-%s %dx%d  (B + 5 concepts)' % (density, size, size))


if __name__ == '__main__':
    main()
