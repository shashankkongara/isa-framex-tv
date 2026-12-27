# ISA FrameX TV: read this before you touch anything

An Android TV app (Kotlin, no dependencies, minSdk 26, package `com.isa.framextv`) that removes black
bars in any streaming app by enlarging the picture. **Tested on one real device only:** a Hisense laser
projector, model "SmartLaser 4K" (MediaTek MT5896, Android TV 12, 4K panel). Never claim more.

The code is the truth. If a document is wrong, correct the document.

## How it works, in five lines

1. An accessibility service (`FrameXService`) watches which app is in front and what plays.
2. A helper process with the rights of the ADB shell does what an app may not. They talk over loopback.
3. The bars are measured with the maker's light meter: brightness of single points of the picture.
4. The maker's video chip shows a smaller part of the film, larger, or the film smaller (`video`). Other methods: `crop`,
   `oversize`, `magnify`.
5. Every zoom the app makes has a guard that takes it off again. One tried by hand has none.

## Map of the code (`app/src/main/java/com/isa/framextv/`)

| Folder | What is in it | Start reading at |
|---|---|---|
| `service/` | Decides which zoom is on, and when; buttons; debug commands | `ZoomController`, `Detection` |
| `core/` | Pure rules without Android | `EdgeFinder`, `BarDetector`, `AutoPilot`, `ZoomMath` |
| `engine/` | The app's side of the zoom methods and the link to the helper | `EngineConductor`, `HelperChannel` |
| `helper/` | The process with shell rights | `Protocol`, `Daemon`, `VideoZoom`, `SpotMeter` |
| `sense/` | What plays, where the video sits, screenshots | `PlaybackSensor`, `LayerProbe`, `FrameSampler` |
| `align/`, `core/align/` | Straightening the picture: screen, phone photos, the sums. `helper/CornerDriver` moves the corners | `AlignSession`, `WallFinder` |
| `adb/`, `boot/` | The app's own ADB client; start after a restart | `StartFlow`, `ServiceKeeper` |
| `hud/`, `ui/`, `data/` | Quick panel; the app's pages and test film; settings | `PanelLogic.kt`, `Screen`, `Settings` |

Tests mirror these folders (`data/` has none). Scripts for users are in `tools/`, for developers in `tools/dev/`.

## Commands

```bash
./build.sh                                    # release APK, offline (first time: ONLINE=1 ./build.sh)
./build.sh :app:testDebugUnitTest             # all unit tests; add --tests '*EdgeFinderTest*' for some
tools/install.sh emulator-5580                # installs the APK that is there; does NOT rebuild
tools/dev/round.sh -i emulator-5580 all emulator-5582 all    # installs, then 64 checks on each
adb shell am broadcast -a com.isa.framextv.DEBUG --es do state          # then read state.txt or logcat
tools/reset-zoom.sh                           # rescue: the normal picture
```

`state.txt` is in `/sdcard/Android/data/com.isa.framextv/files/`. Read its line `decision` first.

## Hard rules

1. **Never leave a picture enlarged.** Whatever ends (film, app, helper, link, power), the normal
   picture comes back. Every new zoom path needs its way back and a test for it. After trying things by
   hand: `tools/try.sh reset`, and `choice` and `engine` back to `auto`. One gap is known: if Android's
   debug bridge stops during a zoom, the picture stays enlarged until a new helper starts,
   `tools/reset-zoom.sh` is run or the device is restarted.
2. **No screenshots while a film plays on the projector**, neither by the app nor by you (`screencap`,
   debug `shot`). Each one stops a 4K film for 0.6 to 0.9 s. The code still breaks this rule in one case:
   while the light meter cannot be used, the app falls back to screenshots.
3. **A wrong zoom is worse than a late one, and flicker is worse than both.** If unsure, do nothing.
4. **Leave protected content alone.** The light meter reads a few points, one per frame. Never build
   anything that copies, records or decrypts a film, or that gets round DRM or a certification.
5. **No false promises about quality.** Nothing on the device can raise it above what the app sends.
6. **Test in this order:** unit tests, both emulators (Android TV 12 and 17), then the projector with a
   real film. The emulators have no video chip: passing there proves nothing about it. "The call
   returned OK" is no proof either: read the value back, or ask the person in front of the picture.
7. **Ask before you install or restart** on the projector: somebody may be watching.
8. **Plain words on screen**, in `res/values`, short, no technical terms.
9. **Nothing private in the repository:** no addresses, names, serial numbers, logs, screenshots, film
   titles, keys, or files of the maker. Example address: `192.168.1.50`.
10. **No new dependencies.** Say what was measured, what was only read, and what is a guess.
11. **Never open the maker's factory app** (`com.vt.factory`) on the projector. Opening its page switches factory
    mode on, and that hides the home screen and many apps.
12. **Keep the way for ISA ArcX to close apps:** the receiver `CloseAppReceiver` (`com.isa.framextv.CLOSE_APP`) and
    its permission. ArcX is this author's home screen, signed with the same key. Change both apps together.
13. **Never write the list of accessibility services anew.** Other apps have theirs in it. `tools/install.sh` adds
    to the list.

## Traps that cost time

- `adb shell input keyevent` passes by the accessibility key filter. Use `emu.py` or debug `key`.
- "Force stop" and `am start -S` switch the accessibility service off. Then no debug command answers,
  although `am broadcast` says "completed".
- Netflix sends its film past Android's compositor (tunneled). `crop`, `oversize` and `magnify` leave it
  as it is. Only `video` works there. `on screen=` in the state dump is what was sent, not what is seen.
- Whenever a stream begins anew (sharper picture, next film), the chip shows the film whole again. The
  helper puts the zoom back and counts it (`lost=` in the answer to `FILM`).
- The light meter answers for the point named **one call before**, one frame late, and sees menus too.
- The chip rounds the region it is given. Compare with `FilmRegion.closeTo`, never with `==`.
- The maker's service can hang while it lives. Every call needs a time limit and its own thread.
- Netflix and Prime Video give no title. "Another film" has to be told from layers and stream changes.
- Screenshots under `crop` show the zoomed picture on Android TV 12 and the whole one on Android 17.
- Android hangs up on what a shell started. The odd launch command in `Protocol.launchCommand` (`trap`,
  `setsid`, `sleep 1`) is there for that: 8 of 40 starts were lost without it.
- Use `Protocol.LOOPBACK`. Android's own loopback address may be IPv6 at one end and IPv4 at the other.
- `tools/common.sh` repeats strings from `Protocol.kt` and `Main.kt`. Change both; a test compares them.
- In unit tests Android's classes answer 0 or null. Pass a clock in, do not read one.
- The release build must not be shortened or renamed: the helper finds its classes by name.
- Updates need the same signing key. Another machine's APK is refused.

## Read before you change

| You want to change | Read |
|---|---|
| anything | [docs/architecture.md](docs/architecture.md), [docs/decisions.md](docs/decisions.md) |
| finding the bars | [docs/bar-detection.md](docs/bar-detection.md) |
| the chip, the light meter | [docs/hisense-projector.md](docs/hisense-projector.md) |
| support for another brand | [docs/other-devices.md](docs/other-devices.md) |
| the quality line | [docs/streaming-quality.md](docs/streaming-quality.md) |
| build, tests, scripts, release | [docs/development.md](docs/development.md) |
| something that "should be simpler" | [docs/timeline.md](docs/timeline.md): it was probably tried |
