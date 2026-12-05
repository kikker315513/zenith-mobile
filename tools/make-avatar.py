# -*- coding: utf-8 -*-
"""群头像 / 应用图标（1024x1024，4x 超采样）。
几何和 App 图标同源：向上的箭头 + 两条推进线。
QQ 群头像会被裁成圆形，所以整个图形收在直径 1024 的圆内（最远点距圆心 < 512）。"""
import os
from PIL import Image, ImageDraw, ImageFilter

# 输出到工程上层目录（和 APK 放一起）
OUT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))

SIZE = 1024
SS = 4                 # 超采样
W = SIZE * SS

ARROW_W = 560.0 * SS   # 箭头宽度（超采样画布下）
U = ARROW_W / 1000.0   # 单位坐标 → 像素

# 图形组的垂直范围 -475 .. 795，中点 160，用来把整组对齐画布中心
GROUP_MID = 160.0
CY = W / 2.0 - GROUP_MID * U

ARROW = [(0, -475), (500, -20), (215, -20), (215, 430),
         (-215, 430), (-215, -20), (-500, -20)]
BARS = [(-475, 600, 475, 675), (-360, 720, 360, 795)]


def poly(cx, cy):
    return [(cx + x * U, cy + y * U) for x, y in ARROW]


def add_bars(draw, cx, cy, fill):
    for x0, y0, x1, y1 in BARS:
        draw.rounded_rectangle(
            [cx + x0 * U, cy + y0 * U, cx + x1 * U, cy + y1 * U],
            radius=37 * U, fill=fill)


def vgrad(size, top, bottom):
    g = Image.new("RGB", (1, size))
    for y in range(size):
        t = y / (size - 1)
        g.putpixel((0, y), tuple(int(top[i] + (bottom[i] - top[i]) * t) for i in range(3)))
    return g.resize((size, size))


def dgrad(size, c1, c2):
    """对角渐变：左上 → 右下"""
    g = Image.new("RGB", (size, size))
    d = ImageDraw.Draw(g)
    for i in range(size * 2):
        t = i / (size * 2 - 1)
        d.line([(i, 0), (0, i)],
               fill=tuple(int(c1[k] + (c2[k] - c1[k]) * t) for k in range(3)))
    return g


def build(dark=True):
    cx = W / 2.0

    if dark:
        img = vgrad(W, (18, 26, 35), (7, 10, 14)).convert("RGB")
        fg = dgrad(W, (180, 251, 242), (20, 172, 158))
        glow_col = (37, 208, 192)
        bar_col = (94, 236, 220)
    else:
        img = dgrad(W, (53, 226, 210), (13, 150, 140)).convert("RGB")
        fg = Image.new("RGB", (W, W), (9, 13, 18))
        glow_col = (255, 255, 255)
        bar_col = (9, 13, 18)

    # 中心柔光
    if dark:
        glow = Image.new("L", (W, W), 0)
        gd = ImageDraw.Draw(glow)
        GR = W * 0.66
        steps = 90
        for i in range(steps, 0, -1):
            f = i / steps
            r = GR * f
            gd.ellipse([cx - r, CY - r, cx + r, CY + r], fill=int(56 * (1 - f) ** 2))
        img = Image.composite(Image.new("RGB", (W, W), glow_col), img, glow)

    # 外发光
    halo = Image.new("L", (W, W), 0)
    hd = ImageDraw.Draw(halo)
    hd.polygon(poly(cx, CY), fill=100)
    add_bars(hd, cx, CY, 100)
    halo = halo.filter(ImageFilter.GaussianBlur(radius=W * 0.032))
    img = Image.composite(Image.new("RGB", (W, W), glow_col), img,
                          halo.point(lambda v: int(v * (0.7 if dark else 0.3))))

    # 箭头
    mask = Image.new("L", (W, W), 0)
    md = ImageDraw.Draw(mask)
    md.polygon(poly(cx, CY), fill=255)
    img = Image.composite(fg, img, mask)

    # 两条推进线
    bar_mask = Image.new("L", (W, W), 0)
    add_bars(ImageDraw.Draw(bar_mask), cx, CY, 255)
    img = Image.composite(Image.new("RGB", (W, W), bar_col), img, bar_mask)

    # 顶部高光，给一点体积
    if dark:
        hi = Image.new("L", (W, W), 0)
        hid = ImageDraw.Draw(hi)
        hid.polygon([(cx + x * U, CY + y * U) for x, y in
                     [(0, -475), (500, -20), (215, -20), (215, -60),
                      (-215, -60), (-215, -20), (-500, -20)]], fill=58)
        hi = hi.filter(ImageFilter.GaussianBlur(radius=W * 0.006))
        img = Image.composite(Image.new("RGB", (W, W), (255, 255, 255)), img, hi)

    return img.resize((SIZE, SIZE), Image.LANCZOS)


a = build(True)
b = build(False)
a.save(os.path.join(OUT, "group-avatar-dark.png"))
b.save(os.path.join(OUT, "group-avatar-accent.png"))

# 预览：方图 + 圆形裁切 + 小尺寸
sheet = Image.new("RGB", (1024 + 640 + 40, 1024), (26, 26, 26))
sheet.paste(a, (0, 0))
for i, src in enumerate([a, b]):
    ox = 1024 + 30 + i * 320
    small = src.resize((280, 280), Image.LANCZOS)
    m = Image.new("L", (280, 280), 0)
    ImageDraw.Draw(m).ellipse([0, 0, 279, 279], fill=255)
    out = Image.new("RGB", (280, 280), (26, 26, 26))
    out.paste(small, (0, 0), m)
    sheet.paste(out, (ox, 40))
    mini = src.resize((48, 48), Image.LANCZOS).resize((144, 144), Image.NEAREST)
    sheet.paste(mini, (ox + 68, 350))
sheet.save(os.path.join(OUT, "group-avatar-preview.png"))
print("ok")
