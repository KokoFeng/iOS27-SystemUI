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

# ============================ KONFIG (satuan: 1pt = 3.75 unit pada tinggi kanvas 45) ============================
# --- Cellular (kanvas 70x45; glyph 17x12pt -> 63.75x45 unit)
BAR_W, BAR_GAP, BAR_R = 12.75, 4.25, 4.0
BAR_H = [16.5, 26.0, 35.5, 45.0]
# --- Cellular 2 SIM: baris atas bertingkat (dasar y=28), baris bawah lebih kecil (dasar y=45)
DUAL_TOP_H = [11.0, 16.5, 22.0, 28.0]
DUAL_BOT_H = [8.0, 10.0, 12.0, 14.0]
# --- Wi-Fi (kanvas 64x45; glyph 15x12pt -> 56.25x45)
WIFI_CX, WIFI_CY = 32.0, 43.0
WIFI_T = 7.0          # tebal busur
WIFI_GAP = 4.0
WIFI_R_OUT = 43.0
WIFI_PHI = 43.0       # setengah sudut kipas (derajat)
WIFI_WEDGE_R = 14.0   # radius titik tengah (di luar stroke 4)
# --- Baterai (kanvas 97x45; badan 3..84, kepala 87..92, area isi 10..78 x 7..38 sesuai StatusBarView)
BAT_BODY = (3.8, 1.0, 84.0, 44.0)
BAT_OUTLINE = 3.4
BAT_R = 13.0
BAT_CAP = (87.5, 15.0, 92.0, 30.0)
BAT_ALPHA = 0.40
FILL = (10.0, 7.0, 78.0, 38.0)
FILL_R = 8.5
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
    """Kumpulan elemen: ('fill', d, alpha, color) | ('stroke', d, width, alpha, color, cap, join, fillColor|None)"""
    def __init__(self, name, w, h):
        self.name, self.w, self.h, self.items = name, w, h, []
    def fill(self, d, a=1.0, color="#FFFFFF", evenodd=False):
        self.items.append(dict(k="fill", d=d, a=a, c=color, eo=evenodd)); return self
    def stroke(self, d, w, a=1.0, color="#FFFFFF", cap="round", join="round", fill=False):
        self.items.append(dict(k="stroke", d=d, w=w, a=a, c=color, cap=cap, join=join, fill=fill)); return self

    def svg(self):
        o = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{self.w}" height="{self.h}" viewBox="0 0 {self.w} {self.h}">']
        for it in self.items:
            if it["k"] == "fill":
                eo = ' fill-rule="evenodd"' if it["eo"] else ''
                o.append(f'<path d="{it["d"]}" fill="{it["c"]}" fill-opacity="{it["a"]:.3f}"{eo}/>')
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
            if it["k"] == "fill":
                eo = '\n        android:fillType="evenOdd"' if it["eo"] else ''
                o.append(f'    <path\n        android:pathData="{it["d"]}"\n        android:fillColor="{col}"\n        android:fillAlpha="{it["a"]:.3f}"{eo}/>')
            else:
                fl = f'\n        android:fillColor="{col}"\n        android:fillAlpha="{it["a"]:.3f}"' if it["fill"] else ''
                o.append(f'    <path\n        android:pathData="{it["d"]}"{fl}\n        android:strokeColor="{col}"\n        android:strokeAlpha="{it["a"]:.3f}"\n'
                         f'        android:strokeWidth="{it["w"]:.3f}"\n        android:strokeLineCap="{it["cap"]}"\n        android:strokeLineJoin="{it["join"]}"/>')
        o.append('</vector>')
        return "\n".join(o)

    def png(self):
        return cairosvg.svg2png(bytestring=self.svg().encode(), output_width=self.w * S, output_height=self.h * S)

# ------------------------------------------------------------------ Cellular
def bar_x(i): return (70 - (4 * BAR_W + 3 * BAR_GAP)) / 2 + i * (BAR_W + BAR_GAP)

def signal(n, dim=False):
    ic = Icon(f"ic_wave_{n}" if not dim else "ic_wave_4", 70, 45)
    for i in range(n):
        h = BAR_H[i]
        ic.fill(rrect(bar_x(i), 45 - h, BAR_W, h, BAR_R))
    return ic

def dual(row, k):
    """row 1 = baris atas, 2 = baris bawah; k = level 0..4 (0 dan 1 -> satu batang menyala, seperti aset lama)"""
    ic = Icon(f"ic_wave_{row}_{k}", 70, 45)
    n = max(k, 1) if k > 0 else 0
    if k == 0: n = 1
    for i in range(n):
        if row == 1:
            h = DUAL_TOP_H[i]; ic.fill(rrect(bar_x(i), 28 - h, BAR_W, h, BAR_R))
        else:
            h = DUAL_BOT_H[i]; ic.fill(rrect(bar_x(i), 45 - h, BAR_W, h, BAR_R))
    return ic

def dual_bg():
    ic = Icon("ic_dual_wave_background_white", 70, 45)
    for i in range(4):
        h = DUAL_TOP_H[i]; ic.fill(rrect(bar_x(i), 28 - h, BAR_W, h, BAR_R), a=0.35)
        h = DUAL_BOT_H[i]; ic.fill(rrect(bar_x(i), 45 - h, BAR_W, h, BAR_R), a=0.35)
    return ic

def nosim():
    ic = Icon("ic_wave_nosim", 70, 45)
    d = 10.5
    for i in range(4):
        cx = bar_x(i) + BAR_W / 2
        ic.fill(f"M{cx-d/2:.3f},{45-d/2:.3f}a{d/2},{d/2} 0 1 0 {d},0a{d/2},{d/2} 0 1 0 {-d},0Z")
    return ic

# ------------------------------------------------------------------ Wi-Fi
def pol(r, ang):  # ang dari vertikal ke atas, searah jarum jam
    a = math.radians(ang)
    return WIFI_CX + r * math.sin(a), WIFI_CY - r * math.cos(a)

def wifi(level):
    ic = Icon(f"sb_wifi_{level}", 64, 45)
    t = WIFI_T
    rc3 = WIFI_R_OUT - t / 2
    rc2 = rc3 - t - WIFI_GAP
    for lv, rc in ((3, rc3), (2, rc2)):
        if level >= lv:
            th = WIFI_PHI - math.degrees(math.asin((t / 2) / rc))
            x1, y1 = pol(rc, -th); x2, y2 = pol(rc, th)
            ic.stroke(f"M{x1:.3f},{y1:.3f}A{rc:.3f},{rc:.3f} 0 0 1 {x2:.3f},{y2:.3f}", t, cap="round")
    # titik (kipas kecil) dengan sudut membulat
    r = WIFI_WEDGE_R
    th = 40.0
    x1, y1 = pol(r, -th); x2, y2 = pol(r, th)
    ic.stroke(f"M{WIFI_CX:.3f},{WIFI_CY:.3f}L{x1:.3f},{y1:.3f}A{r:.3f},{r:.3f} 0 0 1 {x2:.3f},{y2:.3f}Z", 4.0, join="round", fill=True)
    return ic

# ------------------------------------------------------------------ Baterai
def bolt_path(cx, cy, w, h):
    pts = [(0.66, 0.0), (0.0, 0.57), (0.40, 0.57), (0.30, 1.0), (1.0, 0.40), (0.58, 0.40)]
    P = [(cx - w / 2 + u * w, cy - h / 2 + v * h) for u, v in pts]
    return "M" + "L".join(f"{x:.3f},{y:.3f}" for x, y in P) + "Z"

def battery_border():
    ic = Icon("ic_battery_border_white", 97, 45)
    x, y, x2, y2 = BAT_BODY
    o = rrect(x, y, x2 - x, y2 - y, BAT_R)
    i = rrect(x + BAT_OUTLINE, y + BAT_OUTLINE, x2 - x - 2 * BAT_OUTLINE, y2 - y - 2 * BAT_OUTLINE, BAT_R - BAT_OUTLINE)
    ic.fill(o + i, a=BAT_ALPHA, evenodd=True)
    cx, cy, cx2, cy2 = BAT_CAP
    ic.fill(rrect(cx, cy, cx2 - cx, cy2 - cy, 2.2), a=BAT_ALPHA)
    return ic

def bolt_icon(name, dark=False, fill_n=None):
    ic = Icon(name, 97, 45)
    if fill_n is not None:
        l, t, r, b = FILL
        w = (r - l) * fill_n / 10.0
        if w > 0.5:
            ic.fill(rrect(l, t, max(w, FILL_R * 2) if fill_n > 0 else w, b - t, FILL_R), color=GREEN)
    cx = (FILL[0] + FILL[2]) / 2
    fg, edge = ("#000000", "#FFFFFF") if dark else ("#FFFFFF", "#000000")
    d = bolt_path(cx, 22.5, 14.0, 26.0)
    ic.stroke(d, 2.6, a=0.55, color=edge, join="round", fill=True)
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
    sheet = Image.new("RGBA", (1700, 720), (14, 14, 18, 255))
    def put(img, x, y, scale=1.0, tint=None):
        if scale != 1.0: img = img.resize((int(img.width * scale), int(img.height * scale)), Image.LANCZOS)
        sheet.alpha_composite(img, (x, y)); return img.width
    x = 30
    # baris 1: sinyal 1-4 (aktif) di atas latar redup
    for k in range(1, 5):
        bg = load("ic_wave_4"); a = bg.split()[3].point(lambda v: int(v * 0.35)); bg.putalpha(a)
        sheet.alpha_composite(bg, (x, 30)); sheet.alpha_composite(load(f"ic_wave_{k}"), (x, 30)); x += 300
    x = 30
    for k in range(1, 4):
        bg = load("sb_wifi_3"); a = bg.split()[3].point(lambda v: int(v * 0.35)); bg.putalpha(a)
        sheet.alpha_composite(bg, (x, 250)); sheet.alpha_composite(load(f"sb_wifi_{k}"), (x, 250)); x += 280
    sheet.alpha_composite(load("ic_location"), (900, 250))
    sheet.alpha_composite(load("ic_wave_nosim"), (1100, 250))
    x = 30
    for n, nm in ((0, 0), (5, 5), (10, 10)):
        base = load("ic_battery_border_white"); sheet.alpha_composite(base, (x, 470))
        sheet.alpha_composite(load(f"ic_battery_green_{n}"), (x, 470)); x += 450
    sheet.alpha_composite(load("ic_dual_wave_background_white"), (1380, 470))
    sheet.alpha_composite(load("ic_wave_2_3"), (1380, 470))
    sheet.alpha_composite(load("ic_wave_1_3"), (1380, 470))
    sheet.save(os.path.join(OUT, "preview.png"))
    print("selesai:", len(icons), "ikon")

if __name__ == "__main__":
    main()
