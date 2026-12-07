#!/usr/bin/env python3
"""Иконка приложения «Склад»: ящик на тёмно-зелёном фоне. Только stdlib."""
import os
import struct
import zlib

BASE = os.path.join("app", "src", "main", "res")
TOP = (24, 58, 44)
BOTTOM = (8, 20, 16)
LIGHT = (235, 245, 238)


def write_png(path, width, height, rows):
    raw = b"".join(b"\x00" + row for row in rows)
    comp = zlib.compress(raw, 9)

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

    with open(path, "wb") as fh:
        fh.write(b"\x89PNG\r\n\x1a\n")
        fh.write(chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)))
        fh.write(chunk(b"IDAT", comp))
        fh.write(chunk(b"IEND", b""))


def inside_rounded(x, y, x0, y0, x1, y1, r):
    if x < x0 or x > x1 or y < y0 or y > y1:
        return False
    cx = min(max(x, x0 + r), x1 - r)
    cy = min(max(y, y0 + r), y1 - r)
    return (x - cx) ** 2 + (y - cy) ** 2 <= r * r


def make_icon(size, round_=False, scale=4):
    s = size * scale
    buf = bytearray(s * s * 4)
    for y in range(s):
        t = y / max(1, s - 1)
        r = int(TOP[0] * (1 - t) + BOTTOM[0] * t)
        g = int(TOP[1] * (1 - t) + BOTTOM[1] * t)
        b = int(TOP[2] * (1 - t) + BOTTOM[2] * t)
        for x in range(s):
            if round_:
                dx, dy = x - s / 2, y - s / 2
                inside = dx * dx + dy * dy <= (s / 2) ** 2
            else:
                inside = inside_rounded(x, y, 0, 0, s - 1, s - 1, int(s * 0.22))
            if inside:
                i = (y * s + x) * 4
                buf[i], buf[i + 1], buf[i + 2], buf[i + 3] = r, g, b, 255

    def put(x, y):
        if 0 <= x < s and 0 <= y < s:
            i = (y * s + x) * 4
            buf[i], buf[i + 1], buf[i + 2], buf[i + 3] = LIGHT + (255,)

    def rect(x0, y0, x1, y1, radius=0):
        for yy in range(int(y0), int(y1) + 1):
            for xx in range(int(x0), int(x1) + 1):
                if radius <= 0 or inside_rounded(xx, yy, x0, y0, x1, y1, radius):
                    put(xx, yy)

    # коробка: крышка и корпус
    rect(s * 0.24, s * 0.30, s * 0.76, s * 0.40, int(s * 0.02))
    rect(s * 0.29, s * 0.43, s * 0.71, s * 0.72, int(s * 0.03))
    # «скотч» по центру — вырез (цвет фона) через корпус
    cut = s * 0.018
    for yy in range(int(s * 0.43), int(s * 0.72) + 1):
        for xx in range(int(s * 0.5 - cut), int(s * 0.5 + cut) + 1):
            if 0 <= xx < s and 0 <= yy < s:
                i = (yy * s + xx) * 4
                t = yy / max(1, s - 1)
                buf[i] = int(TOP[0] * (1 - t) + BOTTOM[0] * t)
                buf[i + 1] = int(TOP[1] * (1 - t) + BOTTOM[1] * t)
                buf[i + 2] = int(TOP[2] * (1 - t) + BOTTOM[2] * t)
                buf[i + 3] = 255

    rows = []
    for y in range(size):
        row = bytearray(size * 4)
        for x in range(size):
            acc = [0, 0, 0, 0]
            for dy in range(scale):
                for dx in range(scale):
                    i = ((y * scale + dy) * s + (x * scale + dx)) * 4
                    for k in range(4):
                        acc[k] += buf[i + k]
            n = scale * scale
            j = x * 4
            for k in range(4):
                row[j + k] = acc[k] // n
        rows.append(bytes(row))
    return rows


SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
for dpi, px in SIZES.items():
    folder = os.path.join(BASE, "mipmap-" + dpi)
    os.makedirs(folder, exist_ok=True)
    write_png(os.path.join(folder, "ic_launcher.png"), px, px, make_icon(px, False))
    write_png(os.path.join(folder, "ic_launcher_round.png"), px, px, make_icon(px, True))

os.makedirs(os.path.join(BASE, "mipmap-anydpi-v26"), exist_ok=True)
ADAPTIVE = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
"""
for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
    with open(os.path.join(BASE, "mipmap-anydpi-v26", name), "w", encoding="utf-8") as fh:
        fh.write(ADAPTIVE)

os.makedirs(os.path.join(BASE, "values"), exist_ok=True)
with open(os.path.join(BASE, "values", "colors.xml"), "w", encoding="utf-8") as fh:
    fh.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
             '    <color name="ic_launcher_background">#0E1A12</color>\n</resources>\n')

os.makedirs(os.path.join(BASE, "drawable"), exist_ok=True)
FOREGROUND = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:fillColor="#E8F2EC"
        android:pathData="M26,32 h56 v11 h-56 z" />
    <path android:fillColor="#E8F2EC"
        android:pathData="M31,46 h46 v32 a3,3 0 0 1 -3,3 h-40 a3,3 0 0 1 -3,-3 z" />
    <path android:fillColor="#0E1A12"
        android:pathData="M52,46 h4 v35 h-4 z" />
</vector>
"""
with open(os.path.join(BASE, "drawable", "ic_launcher_foreground.xml"), "w", encoding="utf-8") as fh:
    fh.write(FOREGROUND)

print("icons written to", BASE)
