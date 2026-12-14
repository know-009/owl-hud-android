#!/usr/bin/env python3
"""부엉이 HUD 런처 아이콘 PNG 생성 (API 26 미만 기기용).

android:density 별 mipmap-*/ic_launcher.png, ic_launcher_round.png 를 다시 만든다.
"""
import math
import os

from PIL import Image, ImageDraw

RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "res")
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

BG = (11, 14, 24, 255)
BODY = (244, 239, 255, 255)
BELLY = (255, 255, 255, 255)
TUFT = (201, 188, 240, 255)
GOLD = (232, 179, 58, 255)
DARK = (42, 35, 64, 255)
BEAK = (232, 165, 74, 255)


def draw_icon(size: int, round_icon: bool) -> Image.Image:
    ss = 8  # supersampling
    s = size * ss
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    # 배경
    if round_icon:
        d.ellipse([0, 0, s - 1, s - 1], fill=BG)
    else:
        r = int(s * 0.22)
        d.rounded_rectangle([0, 0, s - 1, s - 1], radius=r, fill=BG)

    # 좌표는 108 단위 도면 기준
    def px(v):
        return v / 108.0 * s

    # 귀깃
    d.polygon([(px(39), px(32)), (px(31), px(19)), (px(48), px(27))], fill=TUFT)
    d.polygon([(px(69), px(32)), (px(77), px(19)), (px(60), px(27))], fill=TUFT)

    # 몸통
    d.ellipse([px(30), px(26), px(78), px(87)], fill=BODY)
    # 배
    d.ellipse([px(41), px(56), px(67), px(86)], fill=BELLY)

    # 눈
    for cx in (42, 66):
        d.ellipse([px(cx - 10.5), px(53 - 10.5), px(cx + 10.5), px(53 + 10.5)], fill=(255, 255, 255, 255))
    for cx in (42, 66):
        d.ellipse([px(cx - 6), px(54 - 6), px(cx + 6), px(54 + 6)], fill=DARK)
    for cx in (42, 66):
        d.ellipse([px(cx - 4), px(51 - 2), px(cx), px(51 + 2)], fill=(255, 255, 255, 255))

    # 금테 안경
    w = max(1, int(s * 0.018))
    for cx in (42, 66):
        d.ellipse([px(cx - 12.2), px(53 - 12.2), px(cx + 12.2), px(53 + 12.2)], outline=GOLD, width=w)
    d.line([(px(54.2), px(53)), (px(53.8), px(53))], fill=GOLD, width=w)

    # 부리
    d.polygon([(px(54), px(63)), (px(58), px(67)), (px(54), px(72)), (px(50), px(67))], fill=BEAK)

    return img.resize((size, size), Image.LANCZOS)


def main():
    for density, size in DENSITIES.items():
        folder = os.path.join(RES, f"mipmap-{density}")
        os.makedirs(folder, exist_ok=True)
        draw_icon(size, False).save(os.path.join(folder, "ic_launcher.png"))
        draw_icon(size, True).save(os.path.join(folder, "ic_launcher_round.png"))
        print(f"mipmap-{density}: {size}x{size} 생성")


if __name__ == "__main__":
    main()
