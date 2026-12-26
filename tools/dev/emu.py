#!/usr/bin/env python3
"""Drives ISA FrameX TV on an emulator or a device and checks what it does.

usage: emu.py [device] <scenario> [scenario ...]
       emu.py list                                   shows the scenarios

  device   for example emulator-5554 or 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only
           connected device.

The app has to be installed there and its helper running (tools/install.sh does both). Needs
Android 12 or later. Ends with 1 when a check failed. The other tools here use this file too.

The film is the app's own test film, so no streaming app is needed. Every wait polls for the result
with a time limit, so a passing run is quick. Key presses go through a virtual remote (Android's
uinput tool), because "adb shell input" skips the accessibility key filter that the app relies on.

Meant for emulators. On a real device it takes over the screen: it starts films, presses Home,
stops the helper by force ("crash") and goes to standby ("standby"). Only "info" just looks.

Pictures of the screen (emulators only) go to tools/dev/out/shots-<device>/.
"""
import json, os, re, shutil, subprocess, sys, tempfile, time

PKG = "com.isa.framextv"
FILES = f"/sdcard/Android/data/{PKG}/files"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "out")  # .gitignore leaves this folder out
# Linux key codes, which is what a real remote sends.
KEYS = dict(left=105, right=106, up=103, down=108, ok=28, back=158, play=164, volup=115, home=172, f1=59)


# --- finding adb and the device, by the same rules as tools/common.sh

def find_adb():
    """adb from the SDK that ANDROID_HOME names, then from the usual place on a Mac, then from the PATH."""
    places = [os.path.expanduser("~/Library/Android/sdk/platform-tools/adb")]
    if os.environ.get("ANDROID_HOME"):
        places.insert(0, os.path.join(os.environ["ANDROID_HOME"], "platform-tools", "adb"))
    for p in places:
        if os.access(p, os.X_OK):
            return p
    return shutil.which("adb") or sys.exit("adb was not found. Install the Android platform tools, or set ANDROID_HOME.")


def pick_device(name=None):
    """The device named, else FRAMEX_DEVICE, else the only one connected. Stops when it cannot be reached."""
    adb = find_adb()

    def devices():
        t = subprocess.run([adb, "devices"], capture_output=True, text=True).stdout
        return dict(l.split()[:2] for l in t.splitlines()[1:] if len(l.split()) >= 2)

    name = name or os.environ.get("FRAMEX_DEVICE")
    if not name:
        ready = [d for d, state in devices().items() if state == "device"]
        if len(ready) != 1:
            sys.exit("Name a device as the first argument, or set FRAMEX_DEVICE: " +
                     ("more than one is connected." if ready else "none is connected."))
        return ready[0]
    if devices().get(name) != "device" and ":" in name:  # a network address has to be connected first
        subprocess.run([adb, "connect", name], capture_output=True)
    state = devices().get(name)
    if state != "device":
        sys.exit(f"Cannot reach {name}" + (f": adb says {state}." if state else ". Is it on, and is debugging allowed?"))
    return name


def is_number(text):
    try:
        float(text)
        return True
    except ValueError:
        return False


def take_device(args, is_own=is_number):
    """Splits the arguments: a first one that is not the tool's own names the device. Returns (device, rest)."""
    if args and not is_own(args[0]):
        return pick_device(args[0]), args[1:]
    return pick_device(), args


def show_help(doc, args):
    """Prints the tool's help and stops when it was asked for, or when nothing was said."""
    if not args or args[0] in ("-h", "--help"):
        print(doc.strip())
        sys.exit(0 if args else 1)


class Emu:
    def __init__(self, serial):
        self.adb = find_adb()
        self.serial = serial
        self.results = []
        self.remote = None
        self.shots = os.path.join(OUT, "shots-" + re.sub(r"[^\w.-]", "-", serial))

    # --- plumbing
    def sh(self, cmd, timeout=30):
        r = subprocess.run([self.adb, "-s", self.serial, "shell", cmd], capture_output=True, timeout=timeout,
                           stdin=subprocess.DEVNULL)
        return r.stdout.decode("utf-8", "replace").replace("\r", "")

    def dbg(self, do, **extras):
        parts = [f"am broadcast -a {PKG}.DEBUG --es do {do}"]
        for k, v in extras.items():
            if isinstance(v, bool):
                parts.append(f"--ez {k} {'true' if v else 'false'}")
            elif isinstance(v, int):
                parts.append(f"--ei {k} {v}")
            elif isinstance(v, float):
                parts.append(f"--ef {k} {v}")
            else:
                parts.append(f"--es {k} '{v}'")
        return self.sh(" ".join(parts))

    def state(self):
        """The app's own account of itself, as {line name: text}."""
        # A file that cannot be removed (storage not ready after a restart) would be read as today's.
        if "state.txt" in self.sh(f"rm -f {FILES}/state.txt; ls {FILES}/state.txt 2>/dev/null"):
            return {}
        self.dbg("state")
        for _ in range(20):
            t = self.sh(f"cat {FILES}/state.txt 2>/dev/null")
            if "looks:" in t:
                out = {}
                for line in t.splitlines():
                    k, _, v = line.partition(": ")
                    out[k.strip()] = v.strip()
                return out
            time.sleep(0.15)
        return {}

    def zoom(self, st=None):
        """Scale on screen according to the app: (sx, sy)."""
        st = st or self.state()
        m = re.search(r"on screen=ZoomSpec\(sx=([\d.]+), sy=([\d.]+)", st.get("engine", ""))
        return (float(m.group(1)), float(m.group(2))) if m else (None, None)

    def panel(self):
        """What the panel really does with the picture, read from the compositor, as (sx, sy)."""
        t = self.sh("dumpsys SurfaceFlinger")
        def rect(name):
            m = re.search(name + r"=ProjectionSpace[({](?:bounds ?= ?Rect\([^)]*\), )?.*?content ?= ?Rect\((-?\d+), (-?\d+), (-?\d+), (-?\d+)\)", t)
            return tuple(int(x) for x in m.groups()) if m else None
        src, dst = rect("layerStackSpace"), rect("orientedDisplaySpace")
        if not src or not dst:
            return (None, None)
        # With the UI drawn smaller than the panel, the plain projection already enlarges it.
        if not hasattr(self, "base"):
            sizes = [int(x) for x in re.findall(r"size: (\d+)x", self.sh("wm size"))]
            self.base = sizes[-1] / sizes[0]
        return ((dst[2] - dst[0]) / (src[2] - src[0]) * self.base, (dst[3] - dst[1]) / (src[3] - src[1]) * self.base)

    def wait(self, what, test, limit=12.0, every=0.35):
        end = time.time() + limit
        last = None
        while True:
            last = test()
            if last:
                return last
            if time.time() > end:
                return None
            time.sleep(every)

    def check(self, name, ok, detail=""):
        self.results.append((name, bool(ok)))
        print(f"  {'ok  ' if ok else 'FAIL'} {name}{('  | ' + str(detail)[:260]) if (detail != '' and (not ok or detail)) else ''}", flush=True)
        return ok

    def film(self, **extras):
        """Starts the stand-in film with these extras."""
        parts = [f"am start -n {PKG}/.ui.TestPatternActivity"]
        for k, v in extras.items():
            if isinstance(v, bool):
                parts.append(f"--ez {k} {'true' if v else 'false'}")
            elif isinstance(v, float):
                parts.append(f"--ef {k} {v}")
            else:
                parts.append(f"--es {k} '{v}'")
        self.sh(" ".join(parts))
        if "title" in extras:
            if not self.wait("title", lambda: self.state().get("title") == extras["title"], 10):
                self.check(f"the app sees the film '{extras['title']}'", False, self.state().get("title"))

    def front(self):
        t = self.sh("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head -1")
        m = re.search(r" ([\w.]+/[\w.]+)", t)
        return m.group(1) if m else t.strip()

    def shot(self, name):
        """What an emulator's panel shows, as a PNG file. Never on a real device: there a screenshot
        makes a playing film stall."""
        if not self.serial.startswith("emulator-"):
            return None
        # The emulator chooses the file name, and cannot write to a folder with a space in its path.
        with tempfile.TemporaryDirectory() as d:
            subprocess.run([self.adb, "-s", self.serial, "emu", "screenrecord", "screenshot", d], capture_output=True, timeout=30)
            got = [f for f in os.listdir(d) if f.endswith(".png")]
            if not got:
                return None
            os.makedirs(self.shots, exist_ok=True)
            out = os.path.join(self.shots, name + ".png")
            shutil.copyfile(os.path.join(d, got[0]), out)
        if shutil.which("sips"):  # only a Mac has it; elsewhere the picture keeps its size
            subprocess.run(["sips", "-Z", "960", out], capture_output=True)
        return out

    # --- the virtual remote
    def plug_in(self):
        if self.remote:
            return
        self.remote = subprocess.Popen([self.adb, "-s", self.serial, "shell", "uinput", "-"], stdin=subprocess.PIPE,
                                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self._say({"id": 7, "command": "register", "name": "FrameX test remote B", "vid": 6353, "pid": 11331, "bus": "usb",
                   "configuration": [{"type": 100, "data": [1]}, {"type": 101, "data": sorted(set(KEYS.values()) | {1, 113, 114, 116})}]})
        self.wait("remote", lambda: "FrameX test remote B" in self.sh("dumpsys input | grep 'test remote B'"), 6)
        time.sleep(0.6)

    def _say(self, msg):
        self.remote.stdin.write((json.dumps(msg) + "\n").encode())
        self.remote.stdin.flush()

    def key(self, name, hold=0.08):
        self.plug_in()
        c = KEYS[name]
        self._say({"id": 7, "command": "inject", "events": [1, c, 1, 0, 0, 0]})
        time.sleep(hold)
        self._say({"id": 7, "command": "inject", "events": [1, c, 0, 0, 0, 0]})
        time.sleep(0.2)

    def unplug(self):
        if self.remote:
            try:
                self.remote.stdin.close()
                self.remote.wait(3)
            except Exception:
                self.remote.kill()
            self.remote = None

    # --- shared steps
    def reset(self):
        """A clean start: default engine, nothing remembered for these test films, home screen."""
        self.dbg("engine", value="auto")
        self.dbg("hold", on=False)
        self.dbg("panel", show=False)

    def go_home(self):
        self.sh("input keyevent 3")
        self.wait("home", lambda: PKG not in self.front(), 5)


def close(a, b, tol=0.02):
    return a is not None and abs(a - b) <= tol


# ------------------------------------------------------------------ scenarios

def s_pixels(e):
    """Bars inside the picture, found by looking at the screen."""
    title = f"Pixel film {int(time.time())}"
    t0 = time.time()
    e.film(aspect=2.39, layout="baked", title=title)
    st = e.wait("zoom", lambda: (lambda s: s if close(e.zoom(s)[1], 1.344) else None)(e.state()), 15)
    e.check("bars found on screen and zoomed", st, "" if st else {k: e.state().get(k) for k in ("title", "pixels", "detected", "decision")})
    if st:
        e.check("the answer came from the picture itself", "PIXELS" in st.get("detected", ""), st.get("detected"))
        print(f"       took {time.time() - t0:.1f} s from the start of the film")
    p = e.wait("panel", lambda: (lambda z: z if close(z[1], 1.344) else None)(e.panel()), 4)
    e.check("the panel really shows it zoomed", p, e.panel())
    # must stay put: sample for ~10 s
    seen = set()
    end = time.time() + 10
    while time.time() < end:
        z = e.zoom()
        seen.add(None if z[1] is None else round(z[1], 2))
        time.sleep(0.5)
    e.check("the zoom stays steady for 10 s", len(seen) == 1 and close(next(iter(seen)), 1.344), seen)
    st = e.state()
    eng = st.get("engine", "").split(" ")[0]
    learned = e.wait("learned", lambda: f"{eng}=unknown" not in e.state().get("looks", ""), 12)
    e.check(f"screenshot behaviour learned for this zoom method ({eng})", learned, e.state().get("looks"))
    e.shot("pixels")


def s_shapes(e):
    """Other picture shapes, and none at all."""
    for aspect, want in ((1.85, 1.0406), (2.0, 1.125), (4 / 3, 1.3333)):
        e.film(aspect=float(round(aspect, 4)), layout="baked", title=f"Shape {aspect:.2f} {int(time.time())}")
        ok = e.wait("zoom", lambda: (lambda z: z if close(z[0], want, 0.03) else None)(e.zoom()), 14)
        e.check(f"{aspect:.2f}:1 zooms by {want:.2f}", ok, e.zoom() if ok else {k: e.state().get(k) for k in ("pixels", "detected", "decision")})
    e.film(aspect=1.7778, layout="baked", title=f"Full {int(time.time())}")
    ok = e.wait("none", lambda: (lambda s: s if close(e.zoom(s)[1], 1.0) and "NO_BARS" in s.get("decision", "") else None)(e.state()), 14)
    e.check("a film without bars is left alone", ok, e.state().get("decision"))


def s_geometry(e):
    """The app makes the bars by using a smaller video view."""
    e.film(aspect=2.39, layout="view", title=f"View film {int(time.time())}")
    st = e.wait("zoom", lambda: (lambda s: s if close(e.zoom(s)[1], 1.344) else None)(e.state()), 14)
    e.check("smaller video view is zoomed to fill", st, "" if st else e.state().get("detected"))
    e.check("the panel really shows it zoomed", e.wait("p", lambda: close(e.panel()[1], 1.344), 4), e.panel())


def s_secure(e):
    """Protected video: screenshots are black."""
    e.film(aspect=2.39, layout="baked", secure=True, title=f"Protected {int(time.time())}")
    st = e.wait("blind", lambda: (lambda s: s if "blind=true" in s.get("pixels", "") else None)(e.state()), 14)
    e.check("the app knows it cannot see the picture", st, e.state().get("pixels"))
    e.check("and does not zoom by guesswork", close(e.zoom()[1], 1.0), e.zoom())
    st = e.state()
    e.check("the reason line says so", "BLIND" in st.get("decision", ""), st.get("decision"))
    e.dbg("choice", value="2.39")
    ok = e.wait("zoom", lambda: close(e.panel()[1], 1.344), 6)
    e.check("a shape picked by hand zooms it", ok, e.panel())
    # protected video with a smaller view is found from its place on screen
    e.film(aspect=2.39, layout="view", secure=True, title=f"Protected view {int(time.time())}")
    st = e.wait("zoom", lambda: (lambda s: s if close(e.zoom(s)[1], 1.344) and "GEOMETRY" in s.get("detected", "") else None)(e.state()), 14)
    e.check("protected video in a smaller view is zoomed by its place", st, e.state().get("detected"))


def s_memory(e):
    """A choice is remembered for the film it was made for."""
    n = int(time.time())
    e.film(aspect=2.39, layout="baked", secure=True, title=f"Film A {n}")
    e.wait("title", lambda: f"Film A {n}" in e.state().get("title", ""), 8)
    e.dbg("remember", value="title")
    e.dbg("choice", value="2")
    e.check("film A zoomed by hand to 2.00:1", e.wait("z", lambda: close(e.zoom()[1], 1.125), 6), e.zoom())
    e.film(aspect=2.39, layout="baked", secure=True, title=f"Film B {n}")
    ok = e.wait("b", lambda: (lambda s: s if f"Film B {n}" in s.get("title", "") and close(e.zoom(s)[1], 1.0) else None)(e.state()), 10)
    e.check("film B starts without film A's choice", ok, e.state().get("choice"))
    e.film(aspect=2.39, layout="baked", secure=True, title=f"Film A {n}")
    ok = e.wait("a", lambda: close(e.zoom()[1], 1.125), 10)
    e.check("film A gets its own choice back", ok, e.state().get("choice"))


def s_size(e):
    """The size the viewer sets: smaller, bigger, one percent at a time, and for a film without bars."""
    e.film(aspect=2.39, layout="view", title=f"Size film {int(time.time())}")
    e.wait("z", lambda: close(e.zoom()[1], 1.344), 14)
    e.dbg("prefs", extra=0.9)
    e.check("90% shows more of the sides", e.wait("s", lambda: close(e.panel()[1], 1.21), 6), e.panel())
    e.key("f1")  # the first press of a remote that was just plugged in can get lost
    e.key("back", 0.8)
    e.wait("panel", lambda: "panel open=true" in e.state().get("buttons", ""), 4)
    e.key("down"); e.key("left")
    e.check("one press is one percent", e.wait("p", lambda: "extra=0.89" in e.state().get("preferences", ""), 4), e.state().get("preferences"))
    e.shot("size")
    # Size is the second row, Reset the eighth.
    for _ in range(6):
        e.key("down")
    e.shot("reset")
    e.key("ok")
    e.check("reset goes back to the default size", e.wait("d", lambda: "extra=1.0," in e.state().get("preferences", ""), 4), e.state().get("preferences"))
    e.check("and to the zoom of Auto", e.wait("a", lambda: close(e.panel()[1], 1.344), 6), e.panel())
    e.key("back")
    e.dbg("prefs", extra=0.6)
    e.check("no smaller than the film came, without a video chip", e.wait("n", lambda: close(e.panel()[1], 1.0, 0.004), 6), e.panel())
    e.film(aspect=1.7778, layout="baked", title=f"Size full {int(time.time())}")
    e.wait("none", lambda: "NO_BARS" in e.state().get("decision", ""), 14)
    e.dbg("prefs", extra=1.2)
    e.check("a film without bars gets bigger too", e.wait("b", lambda: close(e.panel()[1], 1.2), 6), e.panel())
    e.dbg("prefs", extra=1.0)
    e.check("and goes back", e.wait("w", lambda: close(e.panel()[1], 1.0, 0.004), 6), e.panel())


def s_pause(e):
    """Pause shows the whole frame, play zooms again."""
    e.film(aspect=2.39, layout="view", title=f"Pause film {int(time.time())}")
    e.wait("z", lambda: close(e.zoom()[1], 1.344), 14)
    e.key("play")
    e.check("paused: whole frame", e.wait("p", lambda: close(e.panel()[1], 1.0), 6), e.state().get("decision"))
    e.key("play")
    e.check("playing: zoomed again", e.wait("z", lambda: close(e.panel()[1], 1.344), 14), e.state().get("decision"))


def s_keys(e):
    """The remote: peek, hold Back, panel, short Back."""
    e.film(aspect=2.39, layout="view", title=f"Key film {int(time.time())}")
    e.wait("z", lambda: close(e.zoom()[1], 1.344), 14)
    e.key("f1")  # a button that means nothing to the film (its arrows change the picture's shape)
    e.check("a button press shows the whole frame", e.wait("p", lambda: close(e.panel()[1], 1.0), 4), e.panel())
    e.check("and the zoom comes back by itself", e.wait("z", lambda: close(e.panel()[1], 1.344), 9), e.state().get("decision"))
    e.key("back", 0.8)
    ok = e.wait("panel", lambda: "panel open=true" in e.state().get("buttons", ""), 4)
    e.check("holding Back opens the panel", ok, e.state().get("buttons"))
    e.check("the film is still in front", "TestPattern" in e.front(), e.front())
    e.key("down"); e.key("down"); e.key("right")
    ok = e.wait("shape", lambda: "BALANCED" in e.state().get("preferences", ""), 4)
    e.check("arrows change the shape row", ok, e.state().get("preferences"))
    e.shot("panel")
    e.key("back")
    e.check("Back closes only the panel", e.wait("closed", lambda: "panel open=false" in e.state().get("buttons", ""), 4) and "TestPattern" in e.front(), e.front())
    e.key("back")
    e.check("a short Back still reaches the app", e.wait("left", lambda: "TestPattern" not in e.front(), 5), e.front())
    e.check("and nothing stays zoomed", e.wait("off", lambda: close(e.panel()[1], 1.0), 5), e.panel())


def s_engines(e):
    """Each zoom method, one after the other, never two at once."""
    e.film(aspect=2.39, layout="view", title=f"Engine film {int(time.time())}")
    e.wait("z", lambda: close(e.zoom()[1], 1.344), 14)
    for eng in ("oversize", "magnify", "crop"):
        e.dbg("engine", value=eng)
        ok = e.wait(eng, lambda: (lambda s: s if s.get("engine", "").startswith(eng) and close(e.zoom(s)[1], 1.344) else None)(e.state()), 14)
        z = e.panel()
        want = 1.0 if eng == "magnify" else 1.344
        ok2 = e.wait("panel", lambda: close(e.panel()[1], want), 5)
        e.check(f"{eng}: zoomed, and the display itself is at {want:.2f}", ok and ok2, (e.state().get("engine"), e.panel()))
        e.shot("engine-" + eng)
    e.dbg("engine", value="auto")
    e.go_home()
    e.check("home screen is never zoomed", e.wait("off", lambda: close(e.panel()[1], 1.0), 5), e.panel())


def s_crash(e):
    """The helper is killed while a zoom is on, and the app's process too."""
    e.film(aspect=2.39, layout="view", title=f"Crash film {int(time.time())}")
    e.wait("z", lambda: close(e.panel()[1], 1.344), 14)
    pid = e.sh("ps -A -o PID,ARGS | grep 'helper.Main worker' | grep -v grep | awk '{print $1}'").split()
    e.check("a helper worker is running", pid, pid)
    if pid:
        e.sh(f"kill -9 {pid[0]}")
        new = e.wait("new worker", lambda: [x for x in e.sh("ps -A -o PID,ARGS | grep 'helper.Main worker' | grep -v grep | awk '{print $1}'").split() if x != pid[0]], 12)
        e.check("it is started again by its supervisor", new, new)
        e.check("and the zoom is put back", e.wait("z", lambda: close(e.panel()[1], 1.344), 15), (e.panel(), e.state().get("engine")))
    app = e.sh(f"pidof {PKG}").split()
    # The test film lives in the same process, so killing it also ends the film: the zoom must go.
    e.sh(f"am crash {PKG}")
    e.check("the app's process really died", e.wait("died", lambda: app and app[0] not in e.sh(f"pidof {PKG}").split(), 5), app)
    e.check("the app dies: the zoom is taken off", e.wait("off", lambda: close(e.panel()[1], 1.0), 14), e.panel())
    ok = e.wait("service back", lambda: e.state().get("helper", "").startswith("linked=true"), 25, 1.0)
    e.check("the service comes back and links to the helper", ok, e.state().get("helper"))


def s_opens(e):
    """A film that opens up from 2.39 to full height half way, with nobody touching the remote."""
    title = f"Imax film {int(time.time())}"
    e.film(aspect=2.39, layout="baked", title=title)
    e.check("zoomed at first", e.wait("z", lambda: close(e.panel()[1], 1.35, 0.03), 14), e.panel())
    time.sleep(6)  # let the app settle and learn, as in a real film
    e.film(aspect=1.7778, layout="baked", title=title)
    t = time.time()
    e.check("the zoom comes off when the picture opens up", e.wait("off", lambda: close(e.panel()[1], 1.0), 25), (f"{time.time() - t:.0f} s", e.panel()))
    e.film(aspect=2.39, layout="baked", title=title)
    t = time.time()
    e.check("and returns when the bars return", e.wait("z", lambda: close(e.panel()[1], 1.35, 0.03), 25), (f"{time.time() - t:.0f} s", e.panel()))


def s_standby(e):
    """Standby in the middle of a zoomed film, and waking up again."""
    title = f"Night film {int(time.time())}"
    e.film(aspect=2.39, layout="view", title=title)
    e.check("zoomed", e.wait("z", lambda: close(e.panel()[1], 1.344), 14), e.panel())
    e.sh("input keyevent 223")
    e.check("standby takes the zoom off", e.wait("off", lambda: "screen off=true" in e.state().get("buttons", "") and close(e.zoom()[1], 1.0), 6), (e.zoom(), e.state().get("buttons")))
    time.sleep(2)
    e.sh("input keyevent 224")
    e.check("awake: the app knows the screen is on", e.wait("on", lambda: "screen off=false" in e.state().get("buttons", ""), 6), e.state().get("buttons"))
    e.sh("wm dismiss-keyguard; input keyevent 82")
    e.film(aspect=2.39, layout="view", title=title)
    e.check("the film is zoomed again", e.wait("z", lambda: close(e.panel()[1], 1.344, 0.03), 15), (e.panel(), e.state().get("decision")))


def s_own(e):
    """This app's own pages are never zoomed, also right after its test film."""
    title = f"Own film {int(time.time())}"
    e.film(aspect=2.39, layout="view", title=title)
    e.check("the test film is zoomed", e.wait("z", lambda: close(e.panel()[1], 1.344), 14), e.panel())
    e.sh(f"am start -n {PKG}/.MainActivity")
    e.check("the app's own page is not", e.wait("off", lambda: close(e.panel()[1], 1.0) and "MainActivity" in e.front(), 5), (e.panel(), e.front()))
    time.sleep(4)
    e.check("and stays that way", close(e.panel()[1], 1.0), (e.panel(), e.state().get("decision")))
    e.shot("own-status")
    e.sh("input keyevent 4")
    e.go_home()


def s_kind(e):
    """The box beside the picture menu: Dolby Vision, HDR10, SDR. The menu itself is only pretended."""
    def left_out():
        """What Android leaves out for the apps, or "" for nothing."""
        ignored = e.sh("settings get global are_user_disabled_hdr_formats_allowed").strip() != "0"
        types = e.sh("settings get global user_disabled_hdr_formats").strip()
        return "" if ignored or types == "null" else types
    line = lambda: e.state().get("picture type", "")
    e.dbg("kind", value="dolby")
    e.go_home()
    e.check("at first nothing is left out", e.wait("none", lambda: left_out() == "" and "active=dolby" in line(), 8), (left_out(), line()))
    e.dbg("kind", menu=True)
    e.check("the box opens with the menu", e.wait("box", lambda: "box=true" in line(), 5), line())
    e.key("down"); e.key("right"); e.key("down")
    e.check("moving in the box changes nothing", "chosen=dolby" in line(), line())
    e.shot("kind")
    e.key("ok")
    e.check("OK chooses HDR10, at once on the home screen", e.wait("hdr", lambda: left_out() == "1" and "active=hdr10" in line(), 8), (left_out(), line()))
    e.film(aspect=2.39, layout="view", title=f"Kind film {int(time.time())}")
    e.wait("z", lambda: close(e.zoom()[1], 1.344), 14)
    e.key("down"); e.key("ok")
    time.sleep(5)
    e.check("under a film the choice waits", "chosen=sdr, active=hdr10" in line() and left_out() == "1", (left_out(), line()))
    e.key("left"); e.key("back")
    e.check("Left gives the remote back to the menu", e.wait("left", lambda: "TestPattern" not in e.front(), 5), e.front())
    e.dbg("kind", menu=False)
    e.go_home()
    e.check("after the film it is made", e.wait("sdr", lambda: left_out() == "1,2,3,4", 10), (left_out(), line()))
    worker = lambda: re.findall(r"(\d+) [^\n]*helper.Main worker", e.sh("ps -A -o PID,ARGS"))
    old = worker()
    e.sh("kill -9 " + " ".join(old))
    new = e.wait("new", lambda: [p for p in worker() if p not in old], 12)
    e.check("a killed helper changes nothing", old and new and e.wait("back", lambda: "active=sdr" in line(), 12) and left_out() == "1,2,3,4", (old, new, left_out(), line()))
    e.dbg("kind", value="dolby")
    e.check("and Dolby Vision brings back everything", e.wait("usual", lambda: left_out() == "" and "active=dolby" in line(), 10), (left_out(), line()))
    e.check("the box is gone with the menu", "box=false" in line(), line())


def s_info(e):
    """Only prints what the app says about itself. Changes nothing."""
    print("  " + "\n  ".join(f"{k}: {v}" for k, v in e.state().items()))


SCENARIOS = {k[2:]: v for k, v in list(globals().items()) if k.startswith("s_")}


def main():
    args = sys.argv[1:]
    show_help(__doc__, args)
    if args == ["list"]:
        for k, v in SCENARIOS.items():
            print(f"{k:10s} {(v.__doc__ or '').strip()}")
        return
    device, names = take_device(args, lambda a: a in SCENARIOS)
    unknown = [n for n in names if n not in SCENARIOS]
    if unknown or not names:
        sys.exit((f"There is no scenario {unknown[0]}. " if unknown else "Name a scenario. ") + "They are: " + ", ".join(SCENARIOS))
    e = Emu(device)
    if set(names) == {"info"}:
        s_info(e)
        return
    t = time.time()
    try:
        for name in names:
            print(f"[{e.serial}] {name}: {(SCENARIOS[name].__doc__ or '').strip()}", flush=True)
            e.reset()
            t0 = time.time()
            try:
                SCENARIOS[name](e)
            except Exception as x:
                e.check(f"{name} ran to the end", False, repr(x))
            print(f"       ({time.time() - t0:.0f} s)", flush=True)
        e.go_home()
    finally:
        e.unplug()
    bad = [n for n, ok in e.results if not ok]
    print(f"[{e.serial}] {len(e.results) - len(bad)} of {len(e.results)} checks passed in {time.time() - t:.0f} s" + (f"; failed: {bad}" if bad else ""))
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
