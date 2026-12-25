#!/usr/bin/env python3
"""Notes what the app does by itself while somebody uses the device: a line each time the app in
front, the film, the bars found or the zoom changes. It only looks, and takes no screenshots.

usage: watchauto.py [device] <minutes> [seconds to follow a film] [--all] [--auto]

  device    for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
  seconds   45 if left out. Once a film has run this long in an app not seen before, it prints the
            whole state and ends. The apps seen are kept in tools/dev/out/auto-seen.json; delete that
            file to begin anew.
  --all     do not end at a new app, go on until the minutes are over
  --auto    where somebody picked a fixed size, switch back to automatic (this does change something)

Its lines name the films somebody watches. Do not put them into a bug report or a commit.
"""
import json, os, sys, time
import emu

SEEN = os.path.join(emu.OUT, "auto-seen.json")
FACTS = ("playback", "edges", "video surface", "detected", "engine", "decision")


def between(text, start, end):
    """What stands between two pieces of a line; the pieces may be missing."""
    return text.split(start)[-1].split(end)[0]


def main():
    args = sys.argv[1:]
    emu.show_help(__doc__, args)
    everything, to_auto = "--all" in args, "--auto" in args
    device, args = emu.take_device([a for a in args if a not in ("--all", "--auto")])
    if not 1 <= len(args) <= 2 or not all(map(emu.is_number, args)):
        sys.exit("usage: watchauto.py [device] <minutes> [seconds to follow a film] [--all] [--auto]")
    minutes, follow = float(args[0]), float(args[1]) if len(args) > 1 else 45

    seen = []
    if os.path.exists(SEEN):
        with open(SEEN) as f:
            seen = json.load(f)
    e, begun = emu.Emu(device), time.time()
    last = film = None
    since, corrected = begun, set()
    while time.time() - begun < minutes * 60:
        at = f"{time.time() - begun:5.0f}s"
        try:
            st = e.state()
        except Exception as x:  # adb was cut off, say: the device may come back
            st = {}
            print(at, "no answer:", str(x)[:80], flush=True)
        if not st:
            time.sleep(5)
            continue
        app, title = st.get("front app", "").split(" ")[0], st.get("title", "")
        playing = " playing=true" in st.get("watching", "")
        choice = st.get("choice", "").split(", remember")[0]
        if to_auto and "Aspect" in choice and playing and (app, title) not in corrected:
            e.dbg("choice", value="auto")
            corrected.add((app, title))
            print(f"        a fixed size was set here ({choice}); back to automatic", flush=True)
        now = (app, title, "playing" if playing else "not playing",
               "bars: " + st.get("edges", "").split(", can measure")[0],
               st.get("engine", "").split(" ")[0] + " " + between(st.get("engine", ""), "on screen=ZoomSpec(", ", cx="),
               between(st.get("decision", ""), " because ", ", made")[:70],
               "stream began anew: " + between(st.get("edges", ""), "stream began anew=", ", checked"))
        if now != last:
            print(at, " | ".join(now), flush=True)
            last = now
        if (app, title) != film or not playing:
            film, since = (app, title), time.time()
        if playing and app not in seen and time.time() - since >= follow:
            seen.append(app)
            os.makedirs(emu.OUT, exist_ok=True)
            with open(SEEN, "w") as f:
                json.dump(seen, f)
            print("followed", app)
            for k in FACTS:
                print(f"    {k}: {st.get(k, '')[:260]}")
            if not everything:
                break
        time.sleep(1.5)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
