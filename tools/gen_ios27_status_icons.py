#!/usr/bin/env python3
"""
Generator ikon Status Bar gaya iOS 27 (Cellular, Wi-Fi, Baterai, Lokasi).

Sumber ukuran: ios27-design-system (spacing.json / system-ui.md / status-bar.md):
  Cellular 17x12pt, Wi-Fi 15x12pt, Baterai 25x12pt (+kepala), Lokasi 12x12pt, tinggi band status bar 54pt.
Repo tersebut hanya memuat dimensi, bukan gambar ikon, jadi bentuk digambar ulang di sini
mengikuti proporsi SF Symbols (cellularbars, wifi, battery, location.fill): batang lebih tebal dan rapat,
sudut batang kecil (bukan pil), kipas Wi-Fi lebih lebar dengan busur tebal, baterai lebih bulat.

Semua angka bisa diubah di blok KONFIG, lalu jalankan ulang:
    python3 tools/gen_ios27_status_icons.py

Keluaran:
  app/src/main/res/drawable-nodpi/*.png   (PNG putih transparan @4x, nama sama dengan aset lama)
  design/ios27-status-icons/svg/*.svg
  design/ios27-status-icons/vector/*.xml  (Vector Drawable Android)
  design/ios27-status-icons/preview.png
"""
import math, os, io
import cairosvg
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app/src/main/res/drawable-nodpi")
OUT = os.path.join(ROOT, "design/ios27-status-icons")
for d in ("svg", "vector", "png"):
    os.makedirs(os.path.join(OUT, d), exist_ok=True)

S = 4  # skala ekspor PNG

# ============================ KONFIG ============================
# Semua angka DIUKUR dari gambar acuan iOS 27 (tinggi glyph sinyal/Wi-Fi acuan = 118 px).
H_REF = 118.0
K = 42.5 / H_REF            # skala acuan -> kanvas (glyph sinyal/Wi-Fi setinggi 42.5 dari 45; badan baterai 45 = 1.06x lebih tinggi, sesuai acuan 125:118)
GLYPH_TOP = 1.25
GLYPH_BOT = GLYPH_TOP + 42.5

# --- Cellular: 4 batang pil penuh
BAR_W_REF, BAR_PITCH_REF = 31.0, 51.67
BAR_H_REF = [45.0, 67.0, 91.0, 118.0]
SIG_W = 186.0 * K                       # lebar glyph = 67.0
SIG_X0 = (70.0 - SIG_W) / 2.0
# --- Cellular 2 SIM (baris atas bertingkat, baris bawah lebih kecil)
DUAL_TOP_H = [11.0, 16.5, 22.0, 28.0]
DUAL_BOT_H = [8.0, 10.0, 12.0, 14.0]
# --- Wi-Fi (pusat busur = ujung titik bawah); radius titik-tengah garis busur dan tebal, sudut ujung (derajat dari vertikal)
WIFI_CX = 32.0
WIFI_CY_REF = 342.5 - 224.3             # jarak pusat dari tepi atas glyph (acuan)
ARC_THICK_REF = 21.8
ARC1_RC_REF, ARC1_DEG = 107.3, 40.9
ARC2_RC_REF, ARC2_DEG = 65.0, 38.2
ARC2_THICK_REF = 21.1
DOT_APEX_REF = 347.5 - 224.3            # sudut tajam irisan (di bawah ujung bulat)
DOT_R_REF, DOT_HALF_DEG, DOT_ROUND_REF = 37.8, 45.0, 9.7
# --- Baterai: badan tanpa garis tepi (trek redup + isi padat) dan kepala berbentuk segmen lingkaran
BAT_BODY = (0.5, 0.0, 87.3, 45.0)       # 241 x 125 acuan -> rasio 1.928
BAT_R = 34.0 / 125.0 * 45.0             # radius sudut = 0.272 x tinggi
BAT_CAP_X0, BAT_CAP_W = 90.9, 4.68      # jarak 10 px acuan, lebar 13 px acuan
BAT_CAP_CHORD = 37.0 / 125.0 * 45.0
BAT_TRACK_ALPHA = 0.35
FILL_R = BAT_R
GREEN = "#48DA64"
# --- Lokasi (kanvas 34x33)
LOC_PTS = [(29.8, 4.2), (4.6, 14.4), (16.2, 18.0), (19.6, 28.6)]
# ===================================================================================================

def rrect(x, y, w, h, r):
    r = min(r, w / 2, h / 2)
    return (f"M{x+r:.3f},{y:.3f}H{x+w-r:.3f}A{r:.3f},{r:.3f} 0 0 1 {x+w:.3f},{y+r:.3f}"
            f"V{y+h-r:.3f}A{r:.3f},{r:.3f} 0 0 1 {x+w-r:.3f},{y+h:.3f}H{x+r:.3f}"
            f"A{r:.3f},{r:.3f} 0 0 1 {x:.3f},{y+h-r:.3f}V{y+r:.3f}A{r:.3f},{r:.3f} 0 0 1 {x+r:.3f},{y:.3f}Z")

class Icon:
    """Elemen: fill(d, a, color, evenodd, clip) | stroke(d, w, a, color, cap, join, fill)"""
    def __init__(self, name, w, h):
        self.name, self.w, self.h, self.items = name, w, h, []
    def fill(self, d, a=1.0, color="#FFFFFF", evenodd=False, clip=None):
        self.items.append(dict(k="fill", d=d, a=a, c=color, eo=evenodd, clip=clip)); return self
    def stroke(self, d, w, a=1.0, color="#FFFFFF", cap="round", join="round", fill=False):
        self.items.append(dict(k="stroke", d=d, w=w, a=a, c=color, cap=cap, join=join, fill=fill, clip=None)); return self

    def svg(self):
        o = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{self.w}" height="{self.h}" viewBox="0 0 {self.w} {self.h}">']
        for n, it in enumerate(self.items):
            pre = post = ""
            if it.get("clip"):
                o.append(f'<clipPath id="c{n}"><path d="{it["clip"]}"/></clipPath>')
                pre, post = f'<g clip-path="url(#c{n})">', '</g>'
            if it["k"] == "fill":
                eo = ' fill-rule="evenodd"' if it["eo"] else ''
                o.append(f'{pre}<path d="{it["d"]}" fill="{it["c"]}" fill-opacity="{it["a"]:.3f}"{eo}/>{post}')
            else:
                f = f'fill="{it["c"]}" fill-opacity="{it["a"]:.3f}"' if it["fill"] else 'fill="none"'
                o.append(f'<path d="{it["d"]}" {f} stroke="{it["c"]}" stroke-opacity="{it["a"]:.3f}" stroke-width="{it["w"]:.3f}" '
                         f'stroke-linecap="{it["cap"]}" stroke-linejoin="{it["join"]}"/>')
        o.append('</svg>')
        return "\n".join(o)

    def xml(self):
        o = ['<?xml version="1.0" encoding="utf-8"?>',
             '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
             f'    android:width="{self.w/3.75:.2f}dp" android:height="{self.h/3.75:.2f}dp"',
             f'    android:viewportWidth="{self.w}" android:viewportHeight="{self.h}">']
        for it in self.items:
            col = it["c"].replace("#", "#FF")
            ind = "    "
            if it.get("clip"):
                o.append(f'    <group>\n        <clip-path android:pathData="{it["clip"]}"/>')
                ind = "        "
            if it["k"] == "fill":
                eo = f'\n{ind}    android:fillType="evenOdd"' if it["eo"] else ''
                o.append(f'{ind}<path\n{ind}    android:pathData="{it["d"]}"\n{ind}    android:fillColor="{col}"\n{ind}    android:fillAlpha="{it["a"]:.3f}"{eo}/>')
            else:
                fl = f'\n{ind}    android:fillColor="{col}"\n{ind}    android:fillAlpha="{it["a"]:.3f}"' if it["fill"] else ''
                o.append(f'{ind}<path\n{ind}    android:pathData="{it["d"]}"{fl}\n{ind}    android:strokeColor="{col}"\n{ind}    android:strokeAlpha="{it["a"]:.3f}"\n'
                         f'{ind}    android:strokeWidth="{it["w"]:.3f}"\n{ind}    android:strokeLineCap="{it["cap"]}"\n{ind}    android:strokeLineJoin="{it["join"]}"/>')
            if it.get("clip"):
                o.append('    </group>')
        o.append('</vector>')
        return "\n".join(o)

    def png(self):
        return cairosvg.svg2png(bytestring=self.svg().encode(), output_width=self.w * S, output_height=self.h * S)

# ------------------------------------------------------------------ Cellular
BW = BAR_W_REF * K
PITCH = BAR_PITCH_REF * K
def bar_x(i): return SIG_X0 + i * PITCH

def signal(n):
    ic = Icon(f"ic_wave_{n}", 70, 45)
    for i in range(n):
        h = BAR_H_REF[i] * K
        ic.fill(rrect(bar_x(i), GLYPH_BOT - h, BW, h, BW / 2))
    return ic

def dual(row, k):
    """row 1 = baris atas, 2 = baris bawah; k = level 0..4 (0 dan 1 -> satu batang menyala, seperti aset lama)"""
    ic = Icon(f"ic_wave_{row}_{k}", 70, 45)
    n = 1 if k == 0 else k
    for i in range(n):
        if row == 1:
            h = DUAL_TOP_H[i]; ic.fill(rrect(bar_x(i), 28 - h, BW, h, BW / 2))
        else:
            h = DUAL_BOT_H[i]; w = BW * 0.78; ic.fill(rrect(bar_x(i) + (BW - w) / 2, 45 - h, w, h, w / 2))
    return ic

def dual_bg():
    ic = Icon("ic_dual_wave_background_white", 70, 45)
    for i in range(4):
        h = DUAL_TOP_H[i]; ic.fill(rrect(bar_x(i), 28 - h, BW, h, BW / 2), a=0.35)
        h = DUAL_BOT_H[i]; w = BW * 0.78; ic.fill(rrect(bar_x(i) + (BW - w) / 2, 45 - h, w, h, w / 2), a=0.35)
    return ic

def nosim():
    ic = Icon("ic_wave_nosim", 70, 45)
    d = BW
    for i in range(4):
        cx = bar_x(i) + BW / 2
        cy = GLYPH_BOT - d / 2
        ic.fill(f"M{cx-d/2:.3f},{cy:.3f}a{d/2:.3f},{d/2:.3f} 0 1 0 {d:.3f},0a{d/2:.3f},{d/2:.3f} 0 1 0 {-d:.3f},0Z")
    return ic

# ------------------------------------------------------------------ Wi-Fi
def wifi_c():
    return WIFI_CX, GLYPH_TOP + WIFI_CY_REF * K

def pol(r, ang):
    cx, cy = wifi_c(); a = math.radians(ang)
    return cx + r * math.sin(a), cy - r * math.cos(a)

def dot_path():
    from shapely.geometry import Polygon
    cx, _ = wifi_c()
    ay = GLYPH_TOP + DOT_APEX_REF * K
    R = DOT_R_REF * K
    pts = [(cx, ay)]
    for i in range(0, 129):
        a = math.radians(-DOT_HALF_DEG + 2 * DOT_HALF_DEG * i / 128)
        pts.append((cx + R * math.sin(a), ay - R * math.cos(a)))
    r = DOT_ROUND_REF * K
    poly = Polygon(pts).buffer(-r, resolution=32).buffer(r, resolution=32)
    co = list(poly.exterior.coords)
    co = co[::2] if len(co) > 160 else co
    return "M" + "L".join(f"{x:.3f},{y:.3f}" for x, y in co) + "Z"

def wifi(level):
    ic = Icon(f"sb_wifi_{level}", 64, 45)
    for lv, rc, deg, tt in ((3, ARC1_RC_REF * K, ARC1_DEG, ARC_THICK_REF * K), (2, ARC2_RC_REF * K, ARC2_DEG, ARC2_THICK_REF * K)):
        if level >= lv:
            x1, y1 = pol(rc, -deg); x2, y2 = pol(rc, deg)
            ic.stroke(f"M{x1:.3f},{y1:.3f}A{rc:.3f},{rc:.3f} 0 0 1 {x2:.3f},{y2:.3f}", tt, cap="round")
    ic.fill(dot_path())
    return ic

# ------------------------------------------------------------------ Baterai
def body_path():
    x, y, x2, y2 = BAT_BODY
    return rrect(x, y, x2 - x, y2 - y, BAT_R)

def cap_path():
    x0 = BAT_CAP_X0; s = BAT_CAP_W; c = BAT_CAP_CHORD
    cy = (BAT_BODY[1] + BAT_BODY[3]) / 2
    R = (c * c / 4 + s * s) / (2 * s)
    return f"M{x0:.3f},{cy-c/2:.3f}A{R:.3f},{R:.3f} 0 0 1 {x0:.3f},{cy+c/2:.3f}Z"

def bolt_path(cx, cy, w, h):
    pts = [(0.66, 0.0), (0.0, 0.57), (0.40, 0.57), (0.30, 1.0), (1.0, 0.40), (0.58, 0.40)]
    P = [(cx - w / 2 + u * w, cy - h / 2 + v * h) for u, v in pts]
    return "M" + "L".join(f"{x:.3f},{y:.3f}" for x, y in P) + "Z"

def battery_border():
    """trek badan (redup) + kepala. Nama file lama dipertahankan: ic_battery_border_white"""
    ic = Icon("ic_battery_border_white", 97, 45)
    ic.fill(body_path(), a=BAT_TRACK_ALPHA)
    ic.fill(cap_path(), a=BAT_TRACK_ALPHA)
    return ic

def bolt_icon(name, dark=False, fill_n=None):
    ic = Icon(name, 97, 45)
    x, y, x2, y2 = BAT_BODY
    if fill_n is not None and fill_n > 0:
        w = (x2 - x) * fill_n / 10.0
        ic.fill(f"M{x:.3f},{y:.3f}H{x+w:.3f}V{y2:.3f}H{x:.3f}Z", color=GREEN, clip=body_path())
    cx = (x + x2) / 2
    fg, edge = ("#000000", "#FFFFFF") if dark else ("#FFFFFF", "#000000")
    d = bolt_path(cx, 22.5, 15.0, 28.0)
    ic.stroke(d, 2.4, a=0.5, color=edge, join="round", fill=True)
    ic.stroke(d, 1.0, a=1.0, color=fg, join="round", fill=True)
    ic.fill(d, color=fg)
    return ic

# ------------------------------------------------------------------ Lokasi
def location():
    ic = Icon("ic_location", 34, 33)
    d = "M" + "L".join(f"{x:.3f},{y:.3f}" for x, y in LOC_PTS) + "Z"
    ic.stroke(d, 4.6, fill=True)
    return ic

# ------------------------------------------------------------------ ekspor
def build_all():
    icons = []
    for n in (1, 2, 3, 4): icons.append(signal(n))
    for row in (1, 2):
        for k in range(5): icons.append(dual(row, k))
    icons += [dual_bg(), nosim()]
    for lv in (1, 2, 3): icons.append(wifi(lv))
    icons += [battery_border(), location()]
    icons.append(bolt_icon("icon_charging_white", dark=False))
    icons.append(bolt_icon("icon_charging_dark", dark=True))
    for n in range(11):
        icons.append(bolt_icon(f"ic_battery_green_{n}", dark=False, fill_n=n))
        icons.append(bolt_icon(f"ic_battery_green_dark_{n}", dark=True, fill_n=n))
    return icons

def pretty(name):
    return {"ic_wave_": "ios27_signal_", "ic_dual_wave_background_white": "ios27_signal_dual_bg", "ic_wave_nosim": "ios27_signal_nosim",
            "sb_wifi_": "ios27_wifi_", "ic_battery_border_white": "ios27_battery_frame", "ic_location": "ios27_location",
            "icon_charging_white": "ios27_bolt_light", "icon_charging_dark": "ios27_bolt_dark", "ic_battery_green_": "ios27_battery_charge_"}.get(name, name)

def vname(n):
    n2 = n
    if n.startswith("ic_battery_green_dark_"): return "ios27_battery_charge_dark_" + n.split("_")[-1]
    if n.startswith("ic_battery_green_"): return "ios27_battery_charge_" + n.split("_")[-1]
    if n.startswith("ic_wave_1_"): return "ios27_signal_sim1_" + n.split("_")[-1]
    if n.startswith("ic_wave_2_"): return "ios27_signal_sim2_" + n.split("_")[-1]
    if n.startswith("ic_wave_nosim"): return "ios27_signal_nosim"
    if n.startswith("ic_dual_wave"): return "ios27_signal_dual_bg"
    if n.startswith("ic_wave_"): return "ios27_signal_" + n.split("_")[-1]
    if n.startswith("sb_wifi_"): return "ios27_wifi_" + n.split("_")[-1]
    return {"ic_battery_border_white": "ios27_battery_frame", "ic_location": "ios27_location",
            "icon_charging_white": "ios27_bolt_light", "icon_charging_dark": "ios27_bolt_dark"}[n]

def main():
    icons = build_all()
    for ic in icons:
        png = ic.png()
        open(os.path.join(RES, ic.name + ".png"), "wb").write(png)          # menggantikan aset lama (nama sama)
        open(os.path.join(OUT, "png", vname(ic.name) + ".png"), "wb").write(png)
        open(os.path.join(OUT, "svg", vname(ic.name) + ".svg"), "w").write(ic.svg())
        open(os.path.join(OUT, "vector", vname(ic.name) + ".xml"), "w").write(ic.xml())
    # pratinjau
    def load(n): return Image.open(io.BytesIO(next(i for i in icons if i.name == n).png())).convert("RGBA")
    def dim(im, f=0.35):
        a = im.split()[3].point(lambda v: int(v * f)); im = im.copy(); im.putalpha(a); return im
    sheet = Image.new("RGBA", (1700, 760), (14, 14, 18, 255))
    x = 30
    for k in range(1, 5):
        sheet.alpha_composite(dim(load("ic_wave_4")), (x, 30)); sheet.alpha_composite(load(f"ic_wave_{k}"), (x, 30)); x += 300
    x = 30
    for k in range(1, 4):
        sheet.alpha_composite(dim(load("sb_wifi_3")), (x, 250)); sheet.alpha_composite(load(f"sb_wifi_{k}"), (x, 250)); x += 280
    sheet.alpha_composite(load("ic_location"), (900, 250))
    sheet.alpha_composite(load("ic_wave_nosim"), (1100, 250))
    x = 30
    for n in (0, 5, 10):
        sheet.alpha_composite(load("ic_battery_border_white"), (x, 470))
        sheet.alpha_composite(load(f"ic_battery_green_{n}"), (x, 470)); x += 450
    sheet.alpha_composite(load("ic_dual_wave_background_white"), (1380, 470))
    sheet.alpha_composite(load("ic_wave_2_3"), (1380, 470))
    sheet.alpha_composite(load("ic_wave_1_3"), (1380, 470))
    sheet.save(os.path.join(OUT, "preview.png"))
    print("selesai:", len(icons), "ikon")

if __name__ == "__main__":
    main()
