"""Builds the raster brand assets from the same geometry as logo.svg.

    python design/build_assets.py

Writes app/src/main/res/drawable-nodpi/banner.png (Google TV launcher banner, 640x360) and
design/store-icon-512.png. Needs Pillow. The launcher icon itself is vector (res/drawable/ic_launcher_*.xml).
"""
import math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
BG_TOP, BG_BOT = (29, 36, 56), (11, 13, 18)
AMBER, CORAL = (255, 179, 71), (255, 95, 82)


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def gradient(size, c0, c1, diagonal=True):
    w, h = size
    img = Image.new("RGB", size)
    px = img.load()
    for y in range(h):
        for x in range(w):
            t = (x / w + y / h) / 2 if diagonal else y / h
            px[x, y] = lerp(c0, c1, t)
    return img


def mark(size):
    """The ring and the play triangle on a transparent square of `size` (viewBox 108)."""
    s = size / 108.0
    ss = 4  # supersample
    big = Image.new("L", (size * ss, size * ss), 0)
    d = ImageDraw.Draw(big)
    cx = cy = 54 * s * ss
    r = 22 * s * ss
    w = int(5 * s * ss)
    # arc from -45deg + gap to -45deg - gap (angles in PIL: clockwise from 3 o'clock)
    start, end = -45 + 0.1 * 360, -45 + 360 - 0.06 * 360
    d.arc([cx - r, cy - r, cx + r, cy + r], start, end, fill=255, width=w)
    for ang in (start, end):  # round caps
        x, y = cx + r * math.cos(math.radians(ang)), cy + r * math.sin(math.radians(ang))
        d.ellipse([x - w / 2, y - w / 2, x + w / 2, y + w / 2], fill=255)
    dx, dy = cx + r * math.cos(math.radians(-45)), cy + r * math.sin(math.radians(-45))
    dr = 3 * s * ss
    d.ellipse([dx - dr, dy - dr, dx + dr, dy + dr], fill=255)
    tri = [(48 * s * ss, 43.5 * s * ss), (48 * s * ss, 64.5 * s * ss), (65 * s * ss, 54 * s * ss)]
    d.polygon(tri, fill=255)
    d.line(tri + [tri[0]], fill=255, width=int(3 * s * ss), joint="curve")
    mask = big.resize((size, size), Image.LANCZOS)
    fill = gradient((size, size), AMBER, CORAL).convert("RGBA")
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(fill, (0, 0), mask)
    return out


def store_icon():
    size = 512
    img = gradient((size, size), BG_TOP, BG_BOT).convert("RGBA")
    glow = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([size * 0.13, size * 0.13, size * 0.87, size * 0.87], fill=(255, 138, 76, 24))
    img.alpha_composite(glow)
    img.alpha_composite(mark(size))
    img.convert("RGB").save(ROOT / "design" / "store-icon-512.png")


def banner():
    w, h = 640, 360
    img = gradient((w, h), BG_TOP, BG_BOT).convert("RGBA")
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([-80, 20, 360, 460], fill=(255, 138, 76, 34))
    glow = glow.filter(ImageFilter.GaussianBlur(40))
    img.alpha_composite(glow)
    m = mark(220)
    img.alpha_composite(m, (56, 70))
    d = ImageDraw.Draw(img)
    font_path = "C:/Windows/Fonts/bahnschrift.ttf"
    try:
        big = ImageFont.truetype(font_path, 54)
        small = ImageFont.truetype(font_path, 26)
    except OSError:
        big = small = ImageFont.load_default()
    d.text((300, 120), "Personal", font=big, fill=(238, 240, 244))
    d.text((300, 178), "Media Server", font=big, fill=(238, 240, 244))
    d.text((302, 250), "YOUR LIBRARY, AT HOME", font=small, fill=(163, 171, 189))
    out = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi" / "banner.png"
    out.parent.mkdir(parents=True, exist_ok=True)
    img.convert("RGB").save(out)


if __name__ == "__main__":
    store_icon()
    banner()
    print("ok")
