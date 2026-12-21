#!/usr/bin/env python3
"""Builds resource-packs/coracoes.zip: colored hearts drawn over the vanilla heart row.

The row is part of an action bar text, so the pack only adds one font and touches no vanilla file.
Character codes and widths must match HeartStacks.java. The zip is reproducible (fixed dates).
"""
import io
import json
import struct
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUTPUTS = [ROOT / "resource-packs/coracoes.zip", ROOT / "src/main/resources/resource-packs/coracoes.zip"]
ASCENT = -26  # puts the top of the glyph on the vanilla heart row

HEART = [
    " ##   ## ",
    "#oo# #oo#",
    "#owo#ooo#",
    "#ooooooo#",
    "#ooooood#",
    " #ooood# ",
    "  #ood#  ",
    "   #d#   ",
    "    #    ",
]
COLORS = [(255, 19, 19), (255, 194, 26), (79, 211, 55), (47, 208, 224),
          (62, 107, 255), (166, 77, 255), (255, 111, 200), (242, 242, 242)]
DIGITS = {
    "0": "###/#.#/#.#/#.#/###", "1": ".#./##./.#./.#./###", "2": "###/..#/###/#../###",
    "3": "###/..#/.##/..#/###", "4": "#.#/#.#/###/..#/..#", "5": "###/#../###/..#/###",
    "6": "###/#../###/#.#/###", "7": "###/..#/..#/.#./.#.", "8": "###/#.#/###/#.#/###",
    "9": "###/#.#/###/..#/###", "x": ".../#.#/.#./#.#/...",
}


def png(rows):
    raw = b"".join(b"\0" + b"".join(bytes(p) for p in row) for row in rows)

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))

    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", len(rows[0]), len(rows), 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def heart(color, width=9):
    shades = {" ": (0, 0, 0, 0), "#": (0, 0, 0, 255), "o": (*color, 255),
              "w": tuple(min(255, c + (255 - c) * 7 // 10) for c in color) + (255,),
              "d": tuple(c * 7 // 10 for c in color) + (255,)}
    return png([[shades[c] for c in row[:width]] for row in HEART])


def symbol(shape):
    """3x5 white symbol with a black outline, 6 wide so that every one advances 7 pixels."""
    rows = shape.split("/")
    on = {(x + 1, y + 2) for y, row in enumerate(rows) for x, c in enumerate(row) if c == "#"}
    edge = {(x + dx, y + dy) for x, y in on for dx in (-1, 0, 1) for dy in (-1, 0, 1)}
    # A nearly invisible pixel fixes the glyph width, which the client measures from the texture.
    return png([[(255, 255, 255, 255) if (x, y) in on else (0, 0, 0, 255) if (x, y) in edge
                 else (0, 0, 0, 1) if x == 5 and y == 0 else (0, 0, 0, 0) for x in range(6)] for y in range(9)])


def main():
    files, providers = {}, []
    advances = {}
    for i, width in enumerate([1, 2, 3, 4, 5, 6, 7, 8, 16, 32, 64, 128], start=1):
        advances[chr(0xF800 + i)] = -width
        advances[chr(0xF820 + i)] = width
    providers.append({"type": "space", "advances": advances})

    def glyph(name, code, data):
        files[f"assets/rpg/textures/font/coracoes/{name}.png"] = data
        providers.append({"type": "bitmap", "file": f"rpg:font/coracoes/{name}.png",
                          "ascent": ASCENT, "height": 9, "chars": [chr(code)]})

    for i, color in enumerate(COLORS):
        glyph(f"full_{i}", 0xE100 + i, heart(color))
        glyph(f"half_{i}", 0xE110 + i, heart(color, 5))
    glyph("empty", 0xE120, heart((60, 20, 20)))
    for i, name in enumerate("0123456789x"):
        glyph(f"n_{name}", 0xE130 + i, symbol(DIGITS[name]))

    files["pack.mcmeta"] = json.dumps({"pack": {
        "description": "Corações em camadas do servidor Civs",
        "pack_format": 84, "min_format": 84, "max_format": 999}}, ensure_ascii=False).encode()
    files["assets/rpg/font/coracoes.json"] = json.dumps({"providers": providers}).encode()

    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as pack:
        for name in sorted(files):
            pack.writestr(zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0)), files[name], zipfile.ZIP_DEFLATED)
    for out in OUTPUTS:
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_bytes(buffer.getvalue())
        print(out, len(buffer.getvalue()))


if __name__ == "__main__":
    main()
