"""
Renders the watch app's icons from the Android app's own vector drawables, so the watch uses the same PTV pictograms
and Material Symbols as the phone.

    python garmin-app/tools/render_icons.py

Reads app/src/main/res/drawable/*.xml (Android VectorDrawable) and writes PNGs to garmin-app/resources/drawables/.
Only Pillow is needed: paths are flattened and filled here with the non-zero winding rule, 4x supersampled.
"""

import math
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "app" / "src" / "main" / "res" / "drawable"
OUT = ROOT / "garmin-app" / "resources" / "drawables"
ANDROID = "{http://schemas.android.com/apk/res/android}"
SS = 4  # supersampling

# name in the watch app -> (drawable, size in px, colour override for white/black fills or None to keep)
ICONS = {
    "mode_train": ("pictogram_train", 50, None),
    "mode_tram": ("pictogram_tram", 50, None),
    "mode_bus": ("pictogram_bus", 50, None),
    "mode_vline": ("pictogram_vline", 50, None),
    "mode_nightbus": ("pictogram_night_bus", 50, None),
    # Small copies for the glance, which has its own 64 KB and loads only resources scoped to it.
    "glance_train": ("pictogram_train", 30, None),
    "glance_tram": ("pictogram_tram", 30, None),
    "glance_bus": ("pictogram_bus", 30, None),
    "glance_vline": ("pictogram_vline", 30, None),
    "glance_nightbus": ("pictogram_night_bus", 30, None),
    "ic_walk": ("rounded_directions_walk_24px", 30, "#FFFFFF"),
    "ic_run": ("ic_pace_run", 30, "#FFFFFF"),
    "ic_warning": ("rounded_warning_fill_24px", 30, "#FFFFFF"),
    "ic_settings": ("rounded_settings_24px", 30, "#FFFFFF"),
    "ic_star": ("rounded_star_fill_24px", 30, "#FFFFFF"),
    "ic_link": ("rounded_sync_alt_24px", 30, "#FFFFFF"),
    "ic_check": ("rounded_check_circle_24px", 30, "#FFFFFF"),
    "ic_offline": ("rounded_cloud_off_24px", 22, "#FFFFFF"),
    "ic_route": ("rounded_route_24px", 30, "#FFFFFF"),
    "ic_schedule": ("rounded_schedule_24px", 30, "#FFFFFF"),
}

NUM = re.compile(r"[-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?")
TOKEN = re.compile(r"[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?")


def parse_colour(value: str | None):
    if not value or not value.startswith("#"):
        return (255, 255, 255, 255)
    h = value[1:]
    if len(h) == 6:
        h = "FF" + h
    a, r, g, b = (int(h[i:i + 2], 16) for i in range(0, 8, 2))
    return (r, g, b, a)


def cubic(p0, p1, p2, p3, n=12):
    return [
        (
            (1 - t) ** 3 * p0[0] + 3 * (1 - t) ** 2 * t * p1[0] + 3 * (1 - t) * t * t * p2[0] + t ** 3 * p3[0],
            (1 - t) ** 3 * p0[1] + 3 * (1 - t) ** 2 * t * p1[1] + 3 * (1 - t) * t * t * p2[1] + t ** 3 * p3[1],
        )
        for t in (i / n for i in range(1, n + 1))
    ]


def quad(p0, p1, p2, n=10):
    return [
        ((1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * p1[0] + t * t * p2[0], (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * p1[1] + t * t * p2[1])
        for t in (i / n for i in range(1, n + 1))
    ]


def arc(p0, rx, ry, phi, large, sweep, p1, n=16):
    """SVG elliptical arc to points (endpoint parameterisation, per the SVG spec F.6.5)."""
    if rx == 0 or ry == 0:
        return [p1]
    phi = math.radians(phi)
    cos, sin = math.cos(phi), math.sin(phi)
    dx, dy = (p0[0] - p1[0]) / 2, (p0[1] - p1[1]) / 2
    x1, y1 = cos * dx + sin * dy, -sin * dx + cos * dy
    rx, ry = abs(rx), abs(ry)
    lam = x1 * x1 / (rx * rx) + y1 * y1 / (ry * ry)
    if lam > 1:
        rx, ry = rx * math.sqrt(lam), ry * math.sqrt(lam)
    num = rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1
    den = rx * rx * y1 * y1 + ry * ry * x1 * x1
    co = math.sqrt(max(0, num / den)) * (-1 if large == sweep else 1)
    cx1, cy1 = co * rx * y1 / ry, -co * ry * x1 / rx
    cx = cos * cx1 - sin * cy1 + (p0[0] + p1[0]) / 2
    cy = sin * cx1 + cos * cy1 + (p0[1] + p1[1]) / 2

    def angle(u, v):
        a = math.atan2(u[0] * v[1] - u[1] * v[0], u[0] * v[0] + u[1] * v[1])
        return a

    t1 = angle((1, 0), ((x1 - cx1) / rx, (y1 - cy1) / ry))
    dt = angle(((x1 - cx1) / rx, (y1 - cy1) / ry), ((-x1 - cx1) / rx, (-y1 - cy1) / ry))
    if not sweep and dt > 0:
        dt -= 2 * math.pi
    elif sweep and dt < 0:
        dt += 2 * math.pi
    pts = []
    for i in range(1, n + 1):
        t = t1 + dt * i / n
        x, y = rx * math.cos(t), ry * math.sin(t)
        pts.append((cos * x - sin * y + cx, sin * x + cos * y + cy))
    return pts


def flatten(d: str):
    """Path data to a list of closed polylines."""
    tokens = TOKEN.findall(d)
    i = 0
    subpaths, cur = [], []
    pos = (0.0, 0.0)
    start = (0.0, 0.0)
    last_ctrl = None
    cmd = None

    def num():
        nonlocal i
        v = float(tokens[i])
        i += 1
        return v

    while i < len(tokens):
        if re.fullmatch(r"[A-Za-z]", tokens[i]):
            cmd = tokens[i]
            i += 1
            if cmd in "Zz":
                if cur:
                    subpaths.append(cur)
                cur = []
                pos = start
                last_ctrl = None
                continue
        rel = cmd.islower()
        c = cmd.upper()
        ox, oy = pos if rel else (0.0, 0.0)
        if c == "M":
            if cur:
                subpaths.append(cur)
            pos = (ox + num(), oy + num())
            start = pos
            cur = [pos]
            cmd = "l" if rel else "L"
            last_ctrl = None
        elif c == "L":
            pos = (ox + num(), oy + num())
            cur.append(pos)
            last_ctrl = None
        elif c == "H":
            pos = ((pos[0] if rel else 0) + num(), pos[1])
            cur.append(pos)
            last_ctrl = None
        elif c == "V":
            pos = (pos[0], (pos[1] if rel else 0) + num())
            cur.append(pos)
            last_ctrl = None
        elif c == "C":
            p1 = (ox + num(), oy + num())
            p2 = (ox + num(), oy + num())
            p3 = (ox + num(), oy + num())
            cur += cubic(pos, p1, p2, p3)
            last_ctrl, pos = ("C", p2), p3
        elif c == "S":
            p1 = (2 * pos[0] - last_ctrl[1][0], 2 * pos[1] - last_ctrl[1][1]) if last_ctrl and last_ctrl[0] == "C" else pos
            p2 = (ox + num(), oy + num())
            p3 = (ox + num(), oy + num())
            cur += cubic(pos, p1, p2, p3)
            last_ctrl, pos = ("C", p2), p3
        elif c == "Q":
            p1 = (ox + num(), oy + num())
            p2 = (ox + num(), oy + num())
            cur += quad(pos, p1, p2)
            last_ctrl, pos = ("Q", p1), p2
        elif c == "T":
            p1 = (2 * pos[0] - last_ctrl[1][0], 2 * pos[1] - last_ctrl[1][1]) if last_ctrl and last_ctrl[0] == "Q" else pos
            p2 = (ox + num(), oy + num())
            cur += quad(pos, p1, p2)
            last_ctrl, pos = ("Q", p1), p2
        elif c == "A":
            rx, ry, phi, large, sweep = num(), num(), num(), num(), num()
            p1 = (ox + num(), oy + num())
            cur += arc(pos, rx, ry, phi, int(large), int(sweep), p1)
            pos = p1
            last_ctrl = None
        else:
            raise ValueError(f"unsupported path command {cmd}")
    if cur:
        subpaths.append(cur)
    return subpaths


def fill(img: Image.Image, polys, colour, even_odd: bool):
    """Scanline fill of [polys] (already in pixel space) with the non-zero (or even-odd) rule."""
    w, h = img.size
    px = img.load()
    edges = []
    for poly in polys:
        for (x0, y0), (x1, y1) in zip(poly, poly[1:] + poly[:1]):
            if y0 == y1:
                continue
            edges.append((x0, y0, x1, y1, 1 if y1 > y0 else -1))
    ys = [y for e in edges for y in (e[1], e[3])]
    if not ys:
        return
    for y in range(max(0, int(min(ys))), min(h, int(max(ys)) + 1)):
        sy = y + 0.5
        xs = []
        for x0, y0, x1, y1, wdir in edges:
            if (y0 <= sy < y1) or (y1 <= sy < y0):
                xs.append((x0 + (sy - y0) * (x1 - x0) / (y1 - y0), wdir))
        xs.sort()
        winding = 0
        for k in range(len(xs) - 1):
            winding = winding + 1 if even_odd else winding + xs[k][1]
            inside = (winding % 2 == 1) if even_odd else winding != 0
            if inside:
                for x in range(max(0, int(xs[k][0] + 0.5)), min(w, int(xs[k + 1][0] + 0.5))):
                    px[x, y] = colour


def render(drawable: str, size: int, override: str | None) -> Image.Image:
    root = ET.parse(SRC / f"{drawable}.xml").getroot()
    vw = float(root.get(ANDROID + "viewportWidth"))
    vh = float(root.get(ANDROID + "viewportHeight"))
    big = size * SS
    img = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    for path in root.iter("path"):
        d = path.get(ANDROID + "pathData")
        colour = parse_colour(path.get(ANDROID + "fillColor"))
        if override:
            colour = parse_colour(override)
        polys = [[(x * big / vw, y * big / vh) for x, y in poly] for poly in flatten(d)]
        layer = Image.new("RGBA", (big, big), (0, 0, 0, 0))
        fill(layer, polys, colour, path.get(ANDROID + "fillType") == "evenOdd")
        img = Image.alpha_composite(img, layer)
    return img.resize((size, size), Image.LANCZOS)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for name, (drawable, size, override) in ICONS.items():
        render(drawable, size, override).save(OUT / f"{name}.png")
        print("wrote", name)
    # Launcher icon (60 px on the Forerunner 265), from the round Android launcher icon.
    launcher = ROOT / "app" / "src" / "main" / "res" / "mipmap-xxxhdpi" / "ic_launcher_round.webp"
    Image.open(launcher).convert("RGBA").resize((60, 60), Image.LANCZOS).save(OUT / "launcher_icon.png")
    print("wrote launcher_icon")


if __name__ == "__main__":
    sys.exit(main())
