#!/usr/bin/env python3
"""Reads a PNG picture without any extra library, and finds the black bars in it.

usage: png.py <file.png> [darkest brightness that is not black, 0 to 255: 24]

Prints the size of the picture and how much of it is black at each edge. For a screenshot that is
there already. Do not take one of a real device while a film plays: each stalls the film, and a
protected film is black in it anyway.

For other scripts: read(path) gives the pixels, bars(...) the edges. Only 8-bit pictures that are not
interlaced and have no colour table, which is what Android's screencap and "sips" write. A 4K picture
takes some seconds.
"""
import struct, sys, zlib

CHANNELS = {0: 1, 2: 3, 4: 2, 6: 4}  # grey, RGB, grey and alpha, RGB and alpha


def read(path):
    """Decodes a PNG. Returns width, height, channels per pixel, and the rows as bytearrays."""
    with open(path, "rb") as f:
        d = f.read()
    if d[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"{path} is not a PNG file")
    at, packed = 8, b""
    while at < len(d):
        n, kind = struct.unpack(">I4s", d[at:at + 8])
        body = d[at + 8:at + 8 + n]
        at += 12 + n
        if kind == b"IHDR":
            w, h, depth, colour, _, _, interlaced = struct.unpack(">IIBBBBB", body)
            if depth != 8 or colour not in CHANNELS or interlaced:
                raise ValueError(f"{path}: this kind of PNG is not supported")
        elif kind == b"IDAT":
            packed += body
    ch = CHANNELS[colour]
    raw, stride = zlib.decompress(packed), w * ch
    rows, prev, p = [], bytearray(stride), 0
    for _ in range(h):
        # Each row says how it was filtered: as the difference to the pixel on the left (a),
        # above (b), both, or the best guess from these and the one between them (c).
        kind, r = raw[p], bytearray(raw[p + 1:p + 1 + stride])
        p += 1 + stride
        if kind == 1:
            for i in range(ch, stride):
                r[i] = (r[i] + r[i - ch]) & 255
        elif kind == 2:
            for i in range(stride):
                r[i] = (r[i] + prev[i]) & 255
        elif kind == 3:
            for i in range(stride):
                r[i] = (r[i] + (((r[i - ch] if i >= ch else 0) + prev[i]) >> 1)) & 255
        elif kind == 4:
            for i in range(stride):
                a, b, c = (r[i - ch], prev[i], prev[i - ch]) if i >= ch else (0, prev[i], 0)
                q = a + b - c
                pa, pb, pc = abs(q - a), abs(q - b), abs(q - c)
                r[i] = (r[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        rows.append(r)
        prev = r
    return w, h, ch, rows


def bars(w, h, ch, rows, limit=24):
    """How many rows and columns are black at the (top, bottom, left, right), or None for an all black picture."""
    colours = range(1 if ch <= 2 else 3)  # without the alpha channel
    brightest = [max(max(r[c::ch]) for c in colours) for r in rows]
    lit = [y for y, v in enumerate(brightest) if v >= limit]
    if not lit:
        return None
    first, last = w, -1
    for y in lit:
        r = rows[y]
        for x in range(first):
            if any(r[x * ch + c] >= limit for c in colours):
                first = x
                break
        for x in range(w - 1, last, -1):
            if any(r[x * ch + c] >= limit for c in colours):
                last = x
                break
    return lit[0], h - 1 - lit[-1], first, w - 1 - last


def main():
    args = sys.argv[1:]
    if not args or args[0] in ("-h", "--help"):
        print(__doc__.strip())
        sys.exit(0 if args else 1)
    try:
        w, h, ch, rows = read(args[0])
    except (OSError, ValueError) as x:
        sys.exit(str(x))
    print(f"{w}x{h}, {ch} channels")
    found = bars(w, h, ch, rows, int(args[1]) if len(args) > 1 else 24)
    if not found:
        print("all black (a protected film, or nothing on the screen)")
        return
    top, bottom, left, right = found
    print(f"black at the top {top}, bottom {bottom}, left {left}, right {right} pixels")
    print(f"the picture between them is {(w - left - right) / (h - top - bottom):.2f}:1")


if __name__ == "__main__":
    main()
