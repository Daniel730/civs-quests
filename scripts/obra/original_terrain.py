#!/usr/bin/env python3
"""Writes the land around a town as the world generator made it, for the Master Builder (ObraOriginal.java).

Needs the region files of a new world with the same seed as the server, generated around the town. The result goes to
plugins/RPGServer/obras-original/<town>.gz, with the name of the town in lower case.

    original_terrain.py REGION_DIR X Z REACH OUT.gz [--own own.csv]

REACH: columns to each side of the middle (X, Z) of the town: its radius and 28 more.
own.csv: lines "x,z" of columns that players shaped themselves, which the builder leaves alone.
"""
import argparse
import gzip
import os
import struct
import zlib

BOTTOM, TOP = 40, 200


def nbt(data):
    pos = 0

    def take(fmt):
        nonlocal pos
        size = struct.calcsize(fmt)
        value = struct.unpack_from(fmt, data, pos)
        pos += size
        return value[0] if len(value) == 1 else value

    def text():
        nonlocal pos
        n = take(">H")
        pos += n
        return data[pos - n:pos].decode("utf-8", "replace")

    def value(kind):
        nonlocal pos
        if kind in (1, 2, 3, 4, 5, 6):
            return take({1: ">b", 2: ">h", 3: ">i", 4: ">q", 5: ">f", 6: ">d"}[kind])
        if kind == 7:
            n = take(">i")
            pos += n
            return data[pos - n:pos]
        if kind == 8:
            return text()
        if kind == 9:
            inner, n = take(">b"), take(">i")
            return [value(inner) for _ in range(n)]
        if kind == 10:
            out = {}
            while (inner := take(">b")) != 0:
                key = text()
                out[key] = value(inner)
            return out
        n = take(">i")
        size = 4 if kind == 11 else 8
        pos += n * size
        return struct.unpack(">%d%s" % (n, "i" if kind == 11 else "Q"), data[pos - n * size:pos])

    take(">b")
    text()
    return value(10)


def chunk(regions, cx, cz):
    path = os.path.join(regions, "r.%d.%d.mca" % (cx >> 5, cz >> 5))
    with open(path, "rb") as f:
        f.seek(4 * ((cx & 31) + 32 * (cz & 31)))
        at = int.from_bytes(f.read(4), "big") >> 8
        if at == 0:
            raise SystemExit("chunk %d,%d was not generated" % (cx, cz))
        f.seek(at * 4096)
        size, kind = struct.unpack(">IB", f.read(5))
        raw = f.read(size - 1)
    root = nbt(zlib.decompress(raw) if kind == 2 else gzip.decompress(raw) if kind == 1 else raw)
    if root["Status"] != "minecraft:full":
        raise SystemExit("chunk %d,%d is not finished" % (cx, cz))
    return root


def state(entry):
    if isinstance(entry, dict) and "" in entry:  # a list that mixes plain names with whole states
        entry = entry[""]
    if isinstance(entry, str):
        entry = {"id": entry}
    name = (entry.get("id") or entry["Name"]).removeprefix("minecraft:")
    props = entry.get("properties") or entry.get("Properties")
    if name in ("cave_air", "void_air"):
        return "air"
    if name.endswith("_leaves"):
        props = dict(props, persistent="true")  # nobody has to grow the tree again
    if not props or name in ("grass_block", "podzol", "mycelium"):
        return name
    return name + "[" + ",".join("%s=%s" % p for p in sorted(props.items())) + "]"


def blocks(root):
    """States by (x, y, z) inside the chunk, without air."""
    for section in root["sections"]:
        base = section["Y"] * 16
        if base + 16 <= BOTTOM or base > TOP or "block_states" not in section:
            continue
        palette = [state(e) for e in section["block_states"]["palette"]]
        data = section["block_states"].get("data")
        bits = max(4, (len(palette) - 1).bit_length())
        per = 64 // bits
        mask = (1 << bits) - 1
        for i in range(4096):
            s = palette[data[i // per] >> bits * (i % per) & mask] if data else palette[0]
            if s != "air":
                yield i & 15, base + (i >> 8), i >> 4 & 15, s


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("regions")
    ap.add_argument("x", type=int)
    ap.add_argument("z", type=int)
    ap.add_argument("reach", type=int)
    ap.add_argument("out")
    ap.add_argument("--own")
    a = ap.parse_args()
    x0, z0, size = a.x - a.reach, a.z - a.reach, 2 * a.reach + 1
    palette = {"air": 0}
    columns = [{} for _ in range(size * size)]
    for cx in range(x0 >> 4, (x0 + size - 1 >> 4) + 1):
        for cz in range(z0 >> 4, (z0 + size - 1 >> 4) + 1):
            for i, y, j, s in blocks(chunk(a.regions, cx, cz)):
                x, z = cx * 16 + i - x0, cz * 16 + j - z0
                if 0 <= x < size and 0 <= z < size and y >= BOTTOM:
                    columns[x * size + z][y] = palette.setdefault(s, len(palette))
    own = []
    if a.own:
        with open(a.own) as f:
            own = sorted({tuple(map(int, line.split(","))) for line in f if line.strip()})
    out = [b"ONA1", struct.pack(">5i", x0, z0, size, size, BOTTOM), struct.pack(">H", len(palette))]
    for s in palette:
        out.append(struct.pack(">H", len(s)) + s.encode())
    for column in columns:
        top = max(column, default=BOTTOM - 1)
        ids = [column.get(y, 0) for y in range(BOTTOM, top + 1)]
        out.append(struct.pack(">H", len(ids)))
        i = 0
        while i < len(ids):
            k = i
            while k < len(ids) and ids[k] == ids[i]:
                k += 1
            out.append(struct.pack(">HH", ids[i], k - i))
            i = k
    out.append(struct.pack(">i", len(own)))
    for x, z in own:
        out.append(struct.pack(">2i", x, z))
    with gzip.open(a.out, "wb") as f:
        f.write(b"".join(out))
    print("%s: %d kinds of blocks, %d own columns" % (a.out, len(palette), len(own)))


if __name__ == "__main__":
    main()
