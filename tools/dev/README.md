# Test tools

Small tools for whoever works on ISA FrameX TV. They run on a Mac (Linux should do, but was not
tried) with Python 3.9 or later, bash and `adb`. Only the probes need more: a JDK and the Android SDK.

The scripts for using the app (install, diagnose, reset) are one folder up, in [`tools/`](..). What
the app is stands in the [README](../../README.md) of the project.

## Which tool for what

| I want to | Tool | Example |
|---|---|---|
| check on an emulator that the app still does what it should | `emu.py` | `tools/dev/emu.py emulator-5580 pixels keys` |
| do that on several emulators at once | `round.sh` | `tools/dev/round.sh -i emulator-5580 all emulator-5582 all` |
| read what the app thinks right now | `emu.py ... info` | `tools/dev/emu.py 192.168.1.50:5555 info` |
| see whether the move into the zoom is smooth | `glidecheck.py` | `tools/dev/glidecheck.py 192.168.1.50:5555 60` |
| see whether a film stalls | `frames.py` | `tools/dev/frames.py 192.168.1.50:5555 30` |
| see how fast an app gets to 4K | `playtest.sh` | `tools/dev/playtest.sh 192.168.1.50:5555 10 KEYCODE_DPAD_CENTER` |
| note what the app does by itself during an evening | `watchauto.py` | `tools/dev/watchauto.py 192.168.1.50:5555 120 --all` |
| press keys, start an app, see what is in front | `tv.sh` | `tools/dev/tv.sh 192.168.1.50:5555 front` |
| measure the black bars in a screenshot | `png.py` | `tools/dev/png.py picture.png` |
| ask the Hisense's own services something | `probes/` | `tools/dev/probes/build.sh VideoApi` |

Every tool tells more with `-h`.

**The device** is the first argument. Leave it out to use the one `FRAMEX_DEVICE` names, or else the
only one that is connected. `adb` is taken from `ANDROID_HOME`, the usual place on a Mac, or the PATH.

**Output** goes to `tools/dev/out/`. Git leaves that folder out, because logs and pictures can show
what somebody watches. Keep it that way.

## Before you use them on a real projector

- **Take no screenshots while a film plays.** On the Hisense tested (model "SmartLaser 4K") each one
  stopped a 4K film for 0.6 to 0.9 seconds. `tv.sh shot` therefore refuses while something plays.
- **Leave the scenarios of `emu.py` to emulators.** They take over the screen, stop the helper by
  force and go to standby. `info` only looks.
- **`frames.py` sees only films that go through Android's compositor**, the part of Android that puts
  the picture together. A tunneled film, as in Netflix on the Hisense, goes past it to the video chip.
- **`glidecheck.py` finds single steps only on the Hisense**, whose own software logs them. It can
  also read a saved log, without a device: `tools/dev/glidecheck.py --log film.log`

## A round on the emulators

An emulator of Android TV 12 and one of a new Android are a good pair. Once for each:

```bash
./build.sh
tools/install.sh emulator-5580
tools/install.sh emulator-5582
```

Then after each change:

```bash
./build.sh
tools/dev/round.sh -i emulator-5580 all emulator-5582 all
```

It takes about two minutes. On 25 December 2026 all 49 checks passed on Android TV 12 and on
Android 17. `tools/dev/emu.py list` shows the scenarios. The emulators have no Hisense chip, so
nothing here checks the zoom method "video" or finding the bars by points of light; the unit tests do
that with a stand-in, and only a real projector shows whether it is true.

## The probes

A probe is one Java file that asks a service of the maker something, without the app. It runs as the
ADB shell user, because apps may not ask these services. `tools/dev/probes/build.sh` compiles a probe
and prints the commands that copy it to the device, run it and remove it again.

| Probe | Asks | Good for |
|---|---|---|
| [`VideoApi`](probes/VideoApi.java) | the video service (`IHisVideoApi`) | the part of the film shown, size, frame rate, brightness; zoom by hand; time a glide |
| [`Points`](probes/Points.java) | the system service (`IHisSystemApiAidl`) | the colour of a few points of the picture, which is how the app finds the bars |
| [`PqHist`](probes/PqHist.java) | MediaTek's picture service (`IPq`) | a brightness histogram. A dead end: it leaves out the top and the bottom, where the bars are |

Example, with the device in `FRAMEX_DEVICE`:

```bash
export FRAMEX_DEVICE=192.168.1.50:5555
tools/dev/probes/build.sh VideoApi
adb -s $FRAMEX_DEVICE push tools/dev/out/probes/videoapi.dex /data/local/tmp/
adb -s $FRAMEX_DEVICE shell "CLASSPATH=/data/local/tmp/videoapi.dex app_process / VideoApi playing -- format -- get"
```

- `playtest.sh` uses `VideoApi` when it is on the device. `tv.sh film` does not work without it.
- `set` and `glide` leave the film enlarged. Put it back with `VideoApi set 0 0 10000 10000`.
- While the app zooms, it looks after the same setting and may undo what a probe does. Hold Back and
  set Zoom to Off first.
- On a device without the service, `VideoApi` and `PqHist` print `ERR` and `Points` prints
  `service found: false`. That is a quick way to learn whether another Hisense has them.

`VideoApi`, `Points` and `PqHist` were tidied up after their last run on the projector. The calls are
the same; since then they were only compiled and started on the emulators.
