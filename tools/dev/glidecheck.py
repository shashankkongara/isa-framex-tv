#!/usr/bin/env python3
"""Checks the glide, the soft move into the zoom: how many steps it had, how long it took, and
whether a step came late.

usage: glidecheck.py [device] <longest wait in s>    waits until the film is zoomed, then reports
       glidecheck.py --log <file>                    reports every glide in a saved log, no device needed

  device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
  file     made with: adb logcat -v threadtime > film.log

Start it, then start a film with black bars. If the film is zoomed already, there is no glide to see.

The steps are read from lines the Hisense's own software writes (tag DispLink), one for each new part
of the film shown. They were seen with the zoom methods "video" and "crop"; it was not tried with a
tunneled film (Netflix). Other devices do not write them, and then it says so. When the zoom is on, it also watches two seconds of the film for stalls
(frames.py). What it reads of the log live is kept in tools/dev/out/glidecheck.log.
"""
import os, re, subprocess, sys, time
from datetime import datetime
import emu, frames

ZOOM = re.compile(r"FrameX\s*: zoom ZoomSpec.*-> ZoomSpec\(sx=([\d.]+), sy=([\d.]+)")
STEP = re.compile(r"setWinToRender\].*crop\[(\d+), (\d+), (\d+), (\d+)\]")
LONGEST = 2.5  # seconds: steps later than this do not belong to the same glide


def when(line):
    """The time a log line starts with ("12-31 23:59:59.999"), or None. The year is not in it."""
    try:
        return datetime.strptime("2000-" + line[:18], "%Y-%m-%d %H:%M:%S.%f")
    except ValueError:
        return None


def glides(lines):
    """Every zoom in these log lines, as [time, scale, [(time, width shown), ...]]."""
    found, current = [], None
    for line in lines:
        zoom = ZOOM.search(line)
        step = None if zoom else STEP.search(line)
        at = when(line) if zoom or step else None
        if not at:
            continue
        if zoom:
            scale = max(float(zoom.group(1)), float(zoom.group(2)))
            current = [at, scale, []] if scale > 1 else None
            if current:
                found.append(current)
        elif current and (at - (current[2][0][0] if current[2] else current[0])).total_seconds() < LONGEST:
            current[2].append((at, int(step.group(3))))
    return found


def tell(glide):
    at, scale, steps = glide
    start = f"{at:%H:%M:%S} zoom {scale:.3f}: "
    if len(steps) < 2:
        return start + f"{len(steps) or 'no'} step{'' if len(steps) == 1 else 's'} in the log: no glide, or a device that does not tell"
    pauses = [(b[0] - a[0]).total_seconds() * 1000 for a, b in zip(steps, steps[1:])]
    widths = [w for _, w in steps]
    return (start + f"{len(steps)} steps in {(steps[-1][0] - steps[0][0]).total_seconds():.2f} s, longest pause {max(pauses):.0f} ms, "
            f"width shown {widths[::max(1, len(widths) // 9)]} to {widths[-1]}")


def from_file(path):
    with open(path, errors="replace") as f:
        found = glides(f)
    print("\n".join(map(tell, found)) or "no zoom in this log")


def live(e, longest):
    os.makedirs(emu.OUT, exist_ok=True)
    path = os.path.join(emu.OUT, "glidecheck.log")
    with open(path, "wb") as out:
        # -T 1: from now on, with the last line that is there already.
        log = subprocess.Popen([e.adb, "-s", e.serial, "logcat", "-v", "threadtime", "-T", "1", "FrameX:I", "DispLink:I", "*:S"],
                               stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.DEVNULL)
        try:
            begun, st, zoomed = time.time(), {}, False
            while not zoomed and time.time() - begun < longest:
                time.sleep(0.8)
                st = e.state()
                zoomed = max(z or 1.0 for z in e.zoom(st or {"engine": ""})) > 1.03
            quality = st.get("quality", "").split("told=")[-1].split(", fast Wi-Fi")[0]
            print(f"{'zoomed' if zoomed else 'not zoomed'} after {time.time() - begun:.0f} s, method {st.get('engine', '?').split(' ')[0]}, film: {quality or '-'}")
            if zoomed:
                time.sleep(1.5)
                print(frames.measure(e, 2))
        finally:
            log.terminate()
            log.wait()
    if zoomed:
        with open(path, errors="replace") as f:
            found = glides(f)
        print(tell(found[-1]) if found else "no glide seen: the film was zoomed before this started")
    return zoomed


def main():
    args = sys.argv[1:]
    emu.show_help(__doc__, args)
    if args[0] == "--log" and len(args) == 2:
        return from_file(args[1])
    if args[0].startswith("-"):
        sys.exit("usage: glidecheck.py [device] <longest wait in s>, or glidecheck.py --log <file>")
    device, args = emu.take_device(args)
    if len(args) != 1 or not emu.is_number(args[0]):
        sys.exit("usage: glidecheck.py [device] <longest wait in s>")
    sys.exit(0 if live(emu.Emu(device), float(args[0])) else 1)


if __name__ == "__main__":
    main()
