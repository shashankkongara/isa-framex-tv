#!/usr/bin/env python3
"""Tells whether a playing film stalls: reads from Android's compositor (SurfaceFlinger) when each
frame of the film came on the screen, and prints the pauses that were too long.

usage: frames.py [device] <seconds> [longest pause in ms]

  device          for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
  longest pause   75 if left out: a little under two frames of a 24 fps film

It takes no screenshots, so it does not disturb the film. The film must be a SurfaceView that goes
through the compositor. A tunneled film (Netflix on the Hisense) goes straight to the video chip:
then there are no times, and this says so.
"""
import sys, time
import emu


def times(e, layer):
    """When the last frames of this layer were shown, in nanoseconds. Android keeps about the last 127."""
    out = set()
    for line in e.sh(f"dumpsys SurfaceFlinger --latency '{layer}'").splitlines()[1:]:
        p = line.split()
        if len(p) == 3 and 0 < int(p[1]) < 2 ** 62:  # a huge number means: not shown yet
            out.add(int(p[1]))
    return out


def measure(e, seconds, limit=75.0):
    """Watches the film for this long and returns what was seen, as text."""
    names = [l.strip() for l in e.sh("dumpsys SurfaceFlinger --list").splitlines() if "SurfaceView" in l and "Background" not in l]
    # Android 13 and later write RequestedLayerState{<name> parentId=...} around the name.
    names = [n[len("RequestedLayerState{"):].split(" parentId=")[0].rstrip("}") if n.startswith("RequestedLayerState{") else n for n in names]
    newest = {n: max(t) for n in names for t in [times(e, n)] if t}
    if not newest:
        return "no film layer with times: " + (", ".join(names) or "no SurfaceView at all")
    layer = max(newest, key=newest.get)
    seen, end = set(), time.time() + seconds
    while True:
        seen |= times(e, layer)
        if time.time() >= end:
            break
        time.sleep(0.7)
    t = sorted(seen)
    pauses = [((a - t[0]) / 1e9, (b - a) / 1e6) for a, b in zip(t, t[1:])]
    if not pauses:
        return f"{layer[:60]}: only {len(t)} frame"
    usual = sorted(p for _, p in pauses)[len(pauses) // 2]
    long = [f"{ms:.0f} ms at {at:.2f} s" for at, ms in pauses if ms > limit]
    return (f"{layer[:60]}: {len(t)} frames in {(t[-1] - t[0]) / 1e9:.1f} s, usually {usual:.1f} ms apart\n"
            f"pauses over {limit:.0f} ms: {len(long)}" + (" (" + ", ".join(long[:30]) + ")" if long else ""))


def main():
    emu.show_help(__doc__, sys.argv[1:])
    device, args = emu.take_device(sys.argv[1:])
    if not 1 <= len(args) <= 2 or not all(map(emu.is_number, args)):
        sys.exit("usage: frames.py [device] <seconds> [longest pause in ms]")
    print(measure(emu.Emu(device), *map(float, args)))


if __name__ == "__main__":
    main()
