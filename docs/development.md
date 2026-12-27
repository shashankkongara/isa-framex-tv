# Development

How to build, test, debug, measure and release ISA FrameX TV.

Other questions have their own file:

| Question | File |
|---|---|
| Which part does what, and how do the parts talk to each other? | [architecture.md](architecture.md) |
| Why was it built this way? | [decisions.md](decisions.md) |
| How are the black bars found? | [bar-detection.md](bar-detection.md) |
| What does the projector's own software offer? | [hisense-projector.md](hisense-projector.md) |
| How do I look into another TV or projector? | [other-devices.md](other-devices.md) |
| How good is the picture each app sends? | [streaming-quality.md](streaming-quality.md) |
| What was tried, in which order? | [timeline.md](timeline.md) |

"The projector" below is the only real device this app was ever tested on: a Hisense laser projector
that calls itself "SmartLaser 4K", with Android TV 12. `192.168.1.50:5555` is an example address.

**Contents:** [The short version](#the-short-version) ·
[What you need](#what-you-need) · [Building](#building) · [Unit tests](#unit-tests) ·
[Emulators](#emulators) · [The test film](#the-test-film) · [A real device](#a-real-device) ·
[Debug commands](#debug-commands) · [The state dump](#the-state-dump-line-by-line) ·
[The helper by hand](#the-helper-by-hand) · [Scripts](#scripts) ·
[Measuring stalls and the glide](#measuring-stalls-and-the-glide) ·
[Release checklist](#release-checklist) · [Code style](#code-style) ·
[Troubleshooting](#troubleshooting)

## The short version

```bash
./build.sh                                   # builds the release APK
./build.sh :app:testDebugUnitTest            # runs the unit tests
tools/install.sh 192.168.1.50:5555           # installs, gives permissions, starts the helper
python3 tools/dev/emu.py emulator-5580 pixels keys crash   # tests the whole app on an emulator
adb shell am broadcast -a com.isa.framextv.DEBUG --es do state   # what does the app think?
```

A change goes through these steps, and none can stand in for another:

```mermaid
flowchart LR
    A[Change and its test] --> B[Unit tests]
    B --> C[Emulator<br/>Android TV 12]
    B --> D[Emulator<br/>Android 17]
    C --> E[Projector<br/>with real films]
    D --> E
    E --> F[Stalls and glide<br/>measured]
```

The emulators have no such video chip. Everything about the chip, about protected films and about
smoothness shows only on the projector.

## What you need

| Thing | Version used | Remarks |
|---|---|---|
| Computer | a Mac with an Apple processor | Nothing was tried on Linux or Windows. The scripts look in the usual places of a Mac first. |
| JDK | 17 | `build.sh` looks for one if `JAVA_HOME` is not set. |
| Android SDK | platform `android-37.0`, build tools 36.0.0 | In `~/Library/Android/sdk`, or where `ANDROID_HOME` points. |
| Gradle | 9.9.4 | Comes with the project (`gradlew`). |
| Android Gradle plugin | 9.5.3 | It brings its own Kotlin; there is no separate Kotlin plugin in the build files. |
| Python | 3 | Only for `tools/dev`. No extra packages. |

The app itself has no dependencies. The only library is JUnit 4.13.2, for the unit tests. Keep it
that way: the helper runs from the same APK in a bare process, where a library that expects a normal
app would not work.

| Android level | Value | Meaning |
|---|---|---|
| `minSdk` | 26 | Android 8. Never tried below Android 12. |
| `targetSdk` | 34 | |
| `compileSdk` | 37 | |

## Building

`./build.sh` without arguments builds the release APK and prints where it is:
`app/build/outputs/apk/release/app-release.apk`. With arguments it passes them on to Gradle.

What the script does for you:

1. It looks for a JDK if `JAVA_HOME` does not name one: first those Gradle has downloaded
   (`~/.gradle/jdks`), then the one inside Android Studio, then `/Library/Java`.
2. It writes `local.properties` (where the SDK is) if the file is missing. This file belongs to one
   machine and is not in the repository.
3. It runs Gradle with `--offline`.

**The first build on a new machine needs the network**, because Gradle's cache is still empty:

```bash
ONLINE=1 ./build.sh
ONLINE=1 ./build.sh :app:testDebugUnitTest     # fetches JUnit as well
```

After that both work offline. The same is needed after a version in a build file was changed.

**Why the release build?** It runs faster than a debug build. It is not shortened or renamed
(`isMinifyEnabled = false`), and must not be: the helper process finds its classes in the APK by name.

**Lint** (`:app:lintDebug`) is not part of the build. It does not run offline here, because its
parts were never fetched.

### Signing, and what it means for updates

The release APK is signed with the **debug key of the machine that built it**
(`~/.android/debug.keystore`; the Android tools make one if there is none). That is enough for an app
that is installed by hand. It has consequences:

- Android installs an update only if it is signed with the **same key**. An APK built on another
  machine is refused with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.
- The way out is to remove the app first (`tools/uninstall.sh`). Its settings, the remembered films
  and its own ADB key are then gone, and somebody has to stand in front of the projector and allow
  debugging for the app once more.
- So keep a safe copy of that key file. It never goes into the repository (`.gitignore` covers
  `*.jks` and `*.keystore`).
- A debug key is no proof of who built an APK. For a public release you would make a real key and
  keep it secret. That change breaks updates once, for everybody.

## Unit tests

```bash
./build.sh :app:testDebugUnitTest
./build.sh :app:testDebugUnitTest --tests '*EdgeFinderTest*'
./build.sh :app:testDebugUnitTest --tests 'com.isa.framextv.helper.*' --rerun
```

On 27 December 2026 there are 1499 tests with no failure. Two of them, in `AdbEmulatorTest`, are
skipped unless you ask for them (see below). The report is in
`app/build/reports/tests/testDebugUnitTest/index.html`.

The tests run on the computer, without a device. That works because every rule is kept apart from
Android: a class such as `EdgeFinder`, `AutoPilot`, `VideoZoom` or `EngineConductor` gets its clock,
its timer and its device as parameters, and a test passes in made-up ones. When you add a rule,
build it the same way.

Things to know:

- **Android's own classes do nothing here.** They answer 0, false or null
  (`isReturnDefaultValues = true`). A test that passes only because `SystemClock.uptimeMillis()`
  is always 0 proves nothing. Pass in a clock.
- **Tests run in up to five processes at once.** They must not share files or ports.
- **`ToolsInStepTest`** compares `tools/common.sh` with `helper/Protocol.kt` and `helper/Main.kt`. The
  scripts repeat a few strings of the app, and this test fails when only one side was changed.
- **Stand-ins are written by hand** (`FakeAdbd`, `FakeDevice`, `FakeHelper`, `FakeScheduler`,
  `FrameBuilder`). There is no mocking library.

`AdbEmulatorTest` tries the app's own ADB client against the real debug service of a running
emulator. It leaves a throwaway key in that emulator's list of allowed keys:

```bash
FRAMEX_ADB_IT=1 ./build.sh :app:testDebugUnitTest --tests '*AdbEmulatorTest*' --rerun
```

`FRAMEX_ADB_SERIAL` names another emulator than `emulator-5580`, `FRAMEX_ADB_BIN` another adb.

## Emulators

Two are used, because Android changed a lot between them:

| | `emulator-5580` | `emulator-5582` |
|---|---|---|
| System image | `system-images;android-37.0;google_apis_playstore;arm64-v8a` | `system-images;android-31;android-tv;arm64-v8a` |
| Android | 17. This is **not** a TV image, only a wide screen with a remote | TV 12, the same version as the projector |
| Name (AVD) | `FrameX_TV` | `FrameX_TV12` |
| Screen | 1920x1080, density 320 | 1920x1080, density 320 |
| Memory | 3072 MB | 2048 MB |
| Arrow keys | `hw.dPad=yes` | `hw.dPad=yes` |

You can make them in Android Studio's Device Manager with these values (not tried: here their settings
files were written by hand). Names and ports are free; the examples use these. Start each one without a
window:

```bash
~/Library/Android/sdk/emulator/emulator -avd FrameX_TV -port 5580 \
  -no-window -no-audio -no-boot-anim -no-snapshot -gpu auto
```

Then install as on a real device: `tools/install.sh emulator-5580`.

### Scenarios

`tools/dev/emu.py` starts the test film, steers the app and compares what the app *says* with what the
display *does* (read from Android's compositor, the part that puts the screen together).

```bash
python3 tools/dev/emu.py list
python3 tools/dev/emu.py emulator-5580 pixels shapes geometry secure size memory pause \
    keys engines crash opens own standby info
```

| Scenario | What it proves | Checks |
|---|---|---|
| `pixels` | Bars inside the picture are found from screenshots; the zoom stays steady for 10 s | 5 |
| `shapes` | 1.85, 2.00 and 4:3 get their own zoom; a film without bars is left alone | 4 |
| `geometry` | A video view smaller than the screen is zoomed to fill it | 2 |
| `secure` | Protected video: no guessing; a shape picked by hand works | 5 |
| `size` | The size set by the viewer: smaller, bigger, one percent a press, and for a film without bars | 5 |
| `memory` | A choice belongs to the film it was made for | 3 |
| `pause` | Pause shows the whole picture, play zooms again | 2 |
| `keys` | Button presses, holding Back, the panel, a short Back | 8 |
| `engines` | Oversize, magnifier and crop, never two at once; the home screen stays whole | 4 |
| `crash` | The helper is killed, then the app: the zoom comes back or goes off as it should | 6 |
| `opens` | A film that opens to the full screen half way | 3 |
| `own` | The app's own pages are never zoomed | 3 |
| `standby` | Standby takes the zoom off, waking up brings it back | 4 |
| `kind` | The box beside the picture menu (pretended) and its switch: waits for the end of a film, survives a killed helper, puts everything back | 10 |
| `info` | Prints the state dump; checks nothing | - |

That makes 64 checks on each emulator, 128 in all, in about three minutes when both run at the same
time:

```bash
tools/dev/round.sh -i emulator-5580 all emulator-5582 all     # -i installs the last build first
```

Use it on emulators only. On a real device it takes over the screen, kills the helper on purpose and
goes to standby.

Four details that cost time once:

- **`adb shell input keyevent` does not reach the app's button handling.** Android lets injected keys
  pass by the filter that accessibility services use. `emu.py` therefore plugs in a virtual remote
  with Android's `uinput` tool. For single tries use the debug command `key`.
- **Screenshots differ.** With the crop method on Android TV 12 a screenshot shows the zoomed picture;
  on Android 17 it shows the whole one. The app learns this by itself (`ShotCalibrator`), so test
  both.
- **A new Android 17 emulator shows a message, "Viewing full screen", over the first film** until its "Got it"
  button is pressed. It hides the film from the screenshots and takes the first Back: 11 checks failed in `pixels`,
  `shapes`, `secure`, `opens` and `keys`, with old and new versions alike. Start the test film once and press it:
  `adb shell input tap 1342 380`.
- **The Android TV 12 emulator forgets allowed ADB keys at every start.** So it cannot show that the
  app starts its helper by itself after a restart. Android 17 can.

What no emulator can show: the video chip (`video=0 spots=0` there), tunneled films (sent past the
compositor straight to the chip), real copy protection, stalls, HDR.

## The test film

`ui/TestPatternActivity` looks to the rest of the system like a real player: a video surface, a media
session with a title, and (silent) sound. It works on emulators and on the projector:

```bash
adb shell "am start -n com.isa.framextv/.ui.TestPatternActivity --ef aspect 2.39 --es title Test"
```

| Extra | Type | Default | Meaning |
|---|---|---|---|
| `aspect` | `--ef` | 2.39 | Shape of the picture. `--es aspect 16:9` works too |
| `layout` | `--es` | `baked` | `baked`: the bars are part of the video. `view`: the video view itself is smaller |
| `secure` | `--ez` | false | Black in screenshots, like protected video |
| `title` | `--es` | "FrameX test film" | Another title counts as another film |
| `session` | `--ez` | true | Publish a media session |
| `sound` | `--ez` | true | Play silence |
| `playing` | `--ez` | true | Start playing or paused |
| `subs` | `--ez` | false | Show a subtitle line |

Every start describes the film in full: an extra you leave out goes back to its default, also when the
film is already on screen. Do **not** add `-S` to `am start`: that force-stops the app, and Android
then switches its accessibility service off.

## A real device

### First time

Debugging has to be switched on at the device; [README.md](../README.md) has the steps for the
viewer. Then:

```bash
tools/fingerprint.sh 192.168.1.50:5555    # only reads: Android version, display, services
./build.sh
tools/install.sh 192.168.1.50:5555
```

`install.sh` installs the APK, gives two permissions (`WRITE_SECURE_SETTINGS`, `DUMP`), lets the app
read media sessions, sets `adb_allowed_connection_time` to 0 so that allowed keys do not expire,
switches the accessibility service on without touching others, and starts the helper. It ends by saying
what still has to be done at the device: the app needs its **own** permission for ADB, once, to start
the helper after a restart.

### Installing a new version

```bash
./build.sh && tools/install.sh 192.168.1.50:5555
```

- **`install.sh` does not rebuild.** It builds only when there is no APK at all. If the source is newer
  it says so and installs the old one.
- Settings, remembered films and permissions stay.
- A zoom that is on goes off for a moment, because the helper is replaced. A choice made "for this
  visit only" is lost. So ask before you install while somebody is watching.

### Testing with real films

1. Start a film with bars. Read the state (below): `engine`, `edges`, `decision`.
2. Look at the wall. Only a person can say that the film really grew. In the first Netflix try the app
   reported a zoom and the film had not changed, because that film goes past the compositor.
3. Pause, go on, press buttons, open the panel, skip ahead, go to the app's menu, start another film.
   Press Home: the home screen must be whole.
4. Try a film without bars in the same app. Nothing may happen.
5. Go to standby and back. Restart the device: app and helper must come back by themselves.
6. Measure [stalls and the glide](#measuring-stalls-and-the-glide).

Try the apps one by one. They differ a lot in how they show a film; see
[hisense-projector.md](hisense-projector.md).

**Never take screenshots of the projector while a film plays**, whether with the debug command `shot` or
with `screencap`. Each one stops a 4K film for more than half a second. (`tools/dev/tv.sh shot` refuses
while something plays.)

The projector has a small processor. Copy files to the computer and search them there, instead of
running long searches on the device while somebody watches.

## Debug commands

The running service listens to broadcasts from the ADB shell (`service/DebugCommands.kt`). Senders need
the `DUMP` permission, so ordinary apps cannot use them.

```bash
adb shell am broadcast -a com.isa.framextv.DEBUG --es do <command> [extras]
```

| Command | Extras | What it does |
|---|---|---|
| `state` | | Everything the app knows, to the log (tag `FrameXState`) and to `state.txt` |
| `layers` | | The front app's layers on screen, to the log and to `layers.txt` |
| `panel` | `--ez show true` or `false` | Opens or closes the quick panel; without the extra, the other of the two |
| `key` | `--ei code 4 --es gesture long` | As if a button had been pressed (4 is Back). Gestures: `single`, `long`, `double` |
| `choice` | `--es value off`, `auto` or `2.39` | The panel's Zoom row |
| `prefs` | `--es shape crop\|balanced\|stretch`, `--ef fill`, `--ef extra`, `--ef shiftY`, `--ez subs` | The panel's other rows |
| `remember` | `--es value title`, `app` or `none` | Where a choice is kept |
| `engine` | `--es value auto`, `crop`, `oversize`, `magnify` or `video` | The zoom method, for all apps |
| `hold` | `--ez on true` or `false` | Counts as watching although nothing reports playback |
| `reset` | `--ez shots true` | Forgets where the picture is and measures again; with `shots` also what was learned about screenshots |
| `helper` | `--es line "INFO"` | Sends one line to the helper; the answer goes to the log |
| `shot` | `--es name before` | Saves a screenshot. Not while a film plays on the projector |

Files land in `/sdcard/Android/data/com.isa.framextv/files/`.

- Android answers "Broadcast completed" even when nobody listens. If no `state.txt` appears, the
  accessibility service is off.
- A line with spaces needs quotes for both shells:
  `adb shell "am broadcast -a com.isa.framextv.DEBUG --es do helper --es line 'SPOTS 5000,120 5000,5000'"`
- `choice`, `prefs` and `remember` are kept like a choice in the panel, and `engine` is a setting.
  **Put them back to `auto` when you are done**, or the owner's next film behaves strangely.

## The state dump, line by line

```bash
adb shell "am broadcast -a com.isa.framextv.DEBUG --es do state" >/dev/null; sleep 1
adb shell cat /sdcard/Android/data/com.isa.framextv/files/state.txt
```

It is written by `ZoomController.describe()`. Read `decision` first: it says what the app does and why.
The dump names the film. Do not paste it into public places.

| Line | What it says |
|---|---|
| `front app` | The app in front and its visible name; then the home app, which is never zoomed |
| `video app` | Whether it counts as a video app; may be zoomed; is in the list of known apps (`VideoApps`); must never be zoomed; has a remembered choice |
| `playback` | What the app's media session says; whether sound comes out; whether sessions can be read at all (`false`: the listener permission is missing); the general answer over all apps |
| `watching` | Whether a film counts as being watched, and for how long; playing, paused; the debug command `hold` |
| `title` | The film's title from the media session, or `none`. Netflix and Prime Video gave none here |
| `choice` | `Auto`, `Off` or `Aspect(...)`; where it is remembered (`title`, `app`, `none`); whether it lasts for this visit only |
| `preferences` | Shape (`CROP`, `BALANCED`, `STRETCH`), size (`fill`), extra zoom, shift up or down, room for subtitles |
| `on/off button` | Whether the bars cannot be seen here, and which shape the on/off button would then pick |
| `settings` | The main settings; the zoom method set for all apps and for this app |
| `pixels` | What screenshots gave: a steady picture or `null`; `blind=true` when they are black; whether screenshots are possible |
| `edges` | The picture as **measured by the projector**; `can measure=true` when the helper has the light meter; time to the next measurement; failures in a row; how often the stream began anew (so the chip showed the film whole again); checks in a row that found nothing new |
| `stream` | The layer the bars were measured on. It tells the same film in better quality from the next film |
| `video surface` | Where the video sits on screen; `preview` is a small trailer in a menu; `layer table available` needs `DUMP`; `tunneled` means it goes past the compositor; `on the chip`; `gone` means no video; `measuring again` holds the zoom back |
| `quality` | Size, frames and HDR now and at best; `CLIMBING`, `AT_BEST` or `STEADY_BELOW_4K`; time played; time below 4K; Mbit/s of the whole device; `told` is the line in the panel; whether Wi-Fi is kept at full speed |
| `detected` | The answer that is used, and its source: `MEASURED` (projector), `PIXELS` (screenshots) or `GEOMETRY` (place of the video) |
| `frame shape` | Width divided by height of the screen |
| `wanted zoom` | The zoom that fits, whether or not it may come on now |
| `engine` | The zoom method in use; `film only=true` for the video chip; what was asked for, what is on screen, the last error. "On screen" is what the app has **sent**, not a proof that the picture followed |
| `engines` | Which of the four methods are ready |
| `helper` | Whether it is linked; its answer to `INFO`; whether Android knows the app's own ADB key (`adb paired`); why the last start failed |
| `decision` | `Zoom(...)` or `Rest`, the reason, the same in the viewer's words, how long ago, and what caused the last look |
| `buttons` | Time since the last button; panel open; comparing; screen off |
| `looks` | Whether the app is looking for the picture; the last look (`CLEAN`, `ZOOMED`, `MOVING`); for each method, whether screenshots show the `whole` or the `zoomed` picture |

Rectangles are parts of the screen from 0 to 1: `top=0.128, bottom=0.872` is a 2.39:1 film. In a
`ZoomSpec`, `sx` and `sy` are the scale and `cx`, `cy` the point that goes to the middle.

Healthy on the projector, with a 2.39:1 film in Netflix:

```text
edges: PictureRect(left=0.0, top=0.128, ...), can measure=true, ...
engine: video (stretch=true, film only=true), asked=..., on screen=ZoomSpec(sx=1.34..., ...), error=none
helper: linked=true, display=logical=1920x1080 physical=3840x2160 rotation=0 display=1 video=1 spots=1, ...
```

All reasons are listed with an explanation in `service/Reason.kt`. The ones you will meet most:

| Reason | Usual cause |
|---|---|
| `NOT_A_VIDEO_APP` | The app is not in the list, has no media session, and no choice was made for it. Or it is a screen that is never zoomed |
| `LOOKING` | Not measured yet, often a dark opening |
| `BLIND` | No light meter, and screenshots are black |
| `NO_BARS` | The picture fills the screen |
| `SETTLING` | The film began less than 1.2 s ago |
| `PEEKING` | A button was pressed less than 5 s ago. Not with the video chip, because menus stay whole there |
| `MEASURING` | A new film, or the video moved under the zoom. The zoom waits for a look at the layers, at most 4 s |
| `NO_ENGINE` | No zoom method is ready, mostly because the helper was lost while a zoom was on. The magnifier then waits as well |

### Logs

| Tag | Who |
|---|---|
| `FrameX` | The app. `zoom ... -> ... (why)`, `measured picture: ...`, `zoom method is now ...`, `front app is now ...` |
| `FrameXState` | The state dump |
| `FrameXHelper` | The helper: started, stopped and why, problems with the zoom |

```bash
adb logcat -v time -s FrameX:V FrameXHelper:V
```

The projector's own software writes a great deal: the log of two hours and twenty minutes was almost
200 MB. Old lines are gone quickly, so record to a file from the beginning. Its useful tags are in
[hisense-projector.md](hisense-projector.md).

## The helper by hand

The helper is the second process, which runs with the rights of the ADB shell. The same APK can also
carry out single commands (`helper/Main.kt`):

```bash
APK=$(adb shell pm path com.isa.framextv | sed 's/^package://' | tr -d '\r')
adb shell "CLASSPATH='$APK' app_process / com.isa.framextv.helper.Main info"
```

| Command | Meaning |
|---|---|
| `info` | What it sees of the display; whether a helper runs (`helper=running`, `starting` or `stopped`) |
| `crop`, `oversize`, `video` `<scale> [cx cy]`, `stretch <sx> <sy> [cx cy]` | One zoom by hand |
| `reset` | Takes every zoom off |
| `stop` | Stops a running helper and takes the zoom off |
| `media` | What is playing |
| `setup` | Gives the permissions, as at the first installation |

**A zoom set this way stays until `reset`.** Nothing watches over it. The running helper, in contrast,
takes its zoom off when it hears nothing from the app for 8 seconds.

The lines between app and helper are described at the top of `helper/Protocol.kt`. You can send any of
them through the debug command `helper`, for example `INFO`, `FILM` or `SPOTS 5000,120 5000,5000`
(brightness of points, given in ten-thousandths of the screen).

## Scripts

### tools/: for whoever owns a device

All of them take the device as an argument; without one they use `FRAMEX_DEVICE`, or the only device
connected. `-h` shows the help.

| Script | What it does |
|---|---|
| `install.sh` | Installs, gives permissions, switches the service on, starts the helper |
| `uninstall.sh [-y]` | Removes everything except the setting `adb_allowed_connection_time`; asks first |
| `start-helper.sh`, `stop-helper.sh` | The helper alone. While the service is on, the app may start it again |
| `reset-zoom.sh` | Rescue: the normal picture. If the app is zooming, the zoom comes back; set Zoom to Off |
| `try.sh crop\|oversize\|stretch\|video\|reset` | A zoom without the app, until `reset` |
| `fingerprint.sh` | Facts about the device in a text file, without address and serial number |
| `diagnose.sh` | A folder with everything about the film that is playing. Can hold private things: read it before you pass it on |
| `open-debugging.sh` | For devices that only offer wireless debugging: opens port 5555 until the next restart |
| `common.sh` | Shared functions. Repeats strings of the app; see `ToolsInStepTest` |

`FRAMEX_APK_ON_DEVICE=/data/local/tmp/framex.apk` makes the scripts run the helper from an APK you have
pushed there, instead of from the installed app. That is a way to try a new helper without an update.

### tools/dev: for measuring and testing

Those that need a device take it in the same way (`round.sh` takes several). The head of each file has its usage, and
[tools/dev/README.md](../tools/dev/README.md) has examples. What they record goes to `tools/dev/out/`,
which is not in the repository; it can name films.

| File | What it does |
|---|---|
| `emu.py` | The scenarios above. `frames.py`, `glidecheck.py` and `watchauto.py` use it as a library |
| `round.sh` | Runs scenarios on several emulators at the same time; the usual check before a release |
| `frames.py` | Finds stalls of the film that is playing |
| `glidecheck.py` | Waits for the next zoom, then reports its steps and any stall |
| `playtest.sh` | Every few seconds: picture size and received Mbit/s, then the app's log |
| `watchauto.py` | Notes what the app does by itself while somebody uses the device. With `--auto` it also sets a shape picked by hand back to automatic |
| `tv.sh` | Short remote control: keys, open an app, what is in front, what the chip shows, a screenshot |
| `png.py` | Reads a PNG without extra packages and tells how much of it is black at each edge |

### tools/dev/probes: asking the projector's software

Small Java programs that run as the shell user, outside the app. They only make sense on a Hisense
device with the same services. The calls are explained in [hisense-projector.md](hisense-projector.md).

| Probe | What it does |
|---|---|
| `VideoApi.java` | Reads and sets the shown part of the film (calls 330 and 329), format, brightness, "is something playing"; `glide` moves in small steps and tells how long the calls take |
| `Points.java` | Colour of single points: `at`, `paced`, `scan`, `rate`, `lag` |
| `PqHist.java` | The brightness histogram. A dead end for finding bars, kept as proof |

`build.sh` compiles a probe and prints the commands to copy it to the device, run it and remove it:

```bash
tools/dev/probes/build.sh VideoApi
adb push tools/dev/out/probes/videoapi.dex /data/local/tmp/
adb shell "CLASSPATH=/data/local/tmp/videoapi.dex app_process / VideoApi playing -- get -- format"
```

**A region set with `VideoApi set` stays.** End with `VideoApi set 0 0 10000 10000`. The app's helper
does not know about it, and may put its own zoom over it.

## Measuring stalls and the glide

Do not judge smoothness by eye alone, and do not trust "the call returned OK". Measure.

### Stalls

Android's compositor keeps the times at which the last frames of a layer were shown:

```bash
adb shell dumpsys SurfaceFlinger --list
adb shell "dumpsys SurfaceFlinger --latency '<name of the SurfaceView layer>'"
```

The second of the three columns is the time a frame was shown, in nanoseconds. `frames.py` asks again
and again, puts the times together and lists every gap over 75 ms. A film with 24 frames a second on a
60 Hz panel has gaps of 33 and 50 ms by nature, so 75 ms means that a frame was missing.

Limits: for some players there are no times, and the tool says so (seen in ZEE5). For a tunneled film
such as Netflix none are to be expected, because it never passes the compositor.

| Measured on the projector, 4K film in YouTube | Gaps over 75 ms |
|---|---|
| The app took a screenshot about once a second while zoomed | 14 in 12 s; eleven of them 0.6 to 0.9 s long |
| Without those screenshots | 0 in 29 s |
| Around a glide of 0.9 s | 0 in three glides (YouTube, Disney+, Prime Video); one of 81 ms in a fourth (YouTube) |

The first row was a mistake of this project and the owner saw it as heavy flicker. The rule since
then: **where the projector can be asked, the app takes no screenshots** (`ZoomController.look`,
`wantPixels`). One gap in this rule is known: when the helper is not linked, or for one minute after
three failed measurements in a row, the app goes back to screenshots.

If you suspect the app, compare with and without it in the same film: once with `choice auto`, once
with `choice off`.

### The glide

A zoom for a film grows for 0.9 s in steps of 16 ms (`VideoZoom.STEP_MS`). On the video chip it follows
the curve in `helper/SoftLanding.kt`; crop and oversize have a simpler curve in `Projector.runGlide`.
Everything else (taking the zoom off, trying shapes in the panel) takes the
0.3 s of the setting; the factor is `ZoomController.SLOWLY`. When the screen goes off, or another app
comes to the front while the chip zooms, there is no glide.

The projector's software logs every step under the tag `DispLink`, with the part of the film it shows:

```text
[setWinToRender] setWin disp[0, 0, 3840, 2160], crop[406, 228, 3026, 1702], ...
```

`glidecheck.py` counts these lines after the app's own `zoom ... -> ...` line. Start it first, then the
film: a film that is zoomed already has no glide to show. Good values, measured in four apps:

| | Value |
|---|---|
| Steps | 50 to 54 in 0.90 to 0.91 s, in five of six glides. The sixth, in ZEE5, had 33 in 0.81 s; why is not known |
| Longest pause between two steps | 33 to 53 ms (63 ms in the sixth) |
| Stalls of the film meanwhile | none over 0.1 s, see the table above. ZEE5 gives no times |
| One call to the chip (measured apart, with the probe) | 6 to 9 ms on average, at worst 53 ms |

## Release checklist

1. The unit tests pass: `./build.sh :app:testDebugUnitTest`.
2. `versionCode` (up by one) and `versionName` are set in `app/build.gradle.kts`. The app shows the name
   under Help.
3. If the wording between app and helper changed so that an old helper would misunderstand it,
   `Protocol.VERSION` went up. The scripts still match (`ToolsInStepTest`).
4. `./build.sh`, then `tools/install.sh` on both emulators.
5. All scenarios pass on both emulators: 128 of 128, 64 on each.
6. Installed on the projector **as an update** over the last version, not only fresh. Ask first if
   somebody is watching.
7. Real films: one with and one without bars, in an app on the chip (Netflix or Prime Video), in
   YouTube, and in Apple TV, which uses the crop method.
8. The normal picture comes back after pause (crop method), Home, standby, a killed app, a killed
   helper, a restart, and `tools/uninstall.sh`.
9. Stalls and the glide are measured; the numbers are no worse than above.
10. The projector is back on automatic (`choice auto`, `engine auto`), and probes are removed from
    `/data/local/tmp`.
11. New words on screen are short and plain, and are in `res/values`.
12. README, `CLAUDE.md` and `docs/` say what the app does now. Nothing claims a device that was not
    tested.
13. Nothing private is in the repository: addresses, names, serial numbers, logs, screenshots, titles
    of what somebody watched, keys, the maker's files.
14. The APK is built on the machine with the right key (see [signing](#signing-and-what-it-means-for-updates)).

## Code style

Read a few files before you write; they are alike on purpose.

- Kotlin's official style (`kotlin.code.style=official`), no wildcard imports.
- **No dependencies**, neither libraries nor Google services.
- **Rules apart from Android.** Decisions live in small classes that know no Android and get time as a
  parameter (`nowMs`). The classes that touch Android stay thin.
- **Comments say why**, in full plain sentences, and name the measurement behind a number:
  "measured: 8 of 40 launches lost". Every class and every constant that is not obvious has one.
- Units belong in names: `limitMs`, `STEP_MS`.
- `internal` or `private` unless others need it.
- **Nothing thrown inside a callback may reach Android.** It would take the service down. Use the
  `safely { }` and `guarded { }` helpers and log it.
- The controller, the engines and the panel run on the main thread only. Slow work has a thread of its
  own, and the answer is checked for still being valid when it comes back (`generation`,
  `stillValid`).
- **Everything that asks the maker's service has a time limit** and a thread of its own (`TimedChip`,
  `SpotMeter`, `PatientSignal`). That service can hang while it lives.
- Hidden Android calls stay in `helper/` (`DisplayHack`, `KeyInjector`, `HisenseChip`,
  `HisenseSpots`).
- Calls of newer Android versions sit in a nested object (`Api30`, `Api33`), so that older ones never
  load them.
- Words the viewer sees are in `res/values`, short, without technical terms.
- A bug fix comes with a test that fails without it.

## Troubleshooting

### Building and installing

| What you see | Cause and cure |
|---|---|
| `No JDK found` | Install JDK 17, or set `JAVA_HOME` |
| `No cached version ... available for offline mode` | Once: `ONLINE=1 ./build.sh` |
| `SDK location not found` | `local.properties` names a wrong folder. Delete it, set `ANDROID_HOME`, build again |
| `ToolsInStepTest` fails | A string in `Protocol.kt` or `Main.kt` changed. Change `tools/common.sh` too |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | Signed with another key. See [signing](#signing-and-what-it-means-for-updates) |
| "has not allowed this Mac yet" | Accept the question on the device's screen. Cancel may be highlighted first |
| My change has no effect | `install.sh` does not rebuild. Run `./build.sh` first |

### The app

| What you see | Cause and cure |
|---|---|
| No `state.txt` | The accessibility service is off. "Force stop" and `am start -S` switch it off. Run `tools/install.sh` or switch it on under Set up |
| `helper: linked=false` | `adb logcat -s FrameXHelper`, then `tools/start-helper.sh`. With `adb paired=false` the app cannot start it by itself: Set up > Start the helper, and choose "Always allow" |
| The helper is gone after an update | Normal. It stops when the APK it was started from is gone, and is started again |
| `video=0` on a Hisense device | The maker's service was not ready, or the device has none. The app asks again. See [other-devices.md](other-devices.md) |
| `can measure=false` although `spots=1` | Three measurements failed in a row; it tries again after a minute. Look for "the picture cannot be measured" in the log |
| The app reports a zoom, the film did not grow | The film goes past the compositor, and the method is not `video` |
| Only the menus grow | The same |
| An orange frame around the picture | Android's magnifier is in use, because the helper is missing |
| The zoom drops for a moment, then returns | The stream changed its quality, and the system showed the film whole. The helper looks every 0.2 s in the first two minutes and puts the zoom back |
| The film flickers or stops | Something takes screenshots, or the network is too slow. [Measure stalls](#measuring-stalls-and-the-glide) |
| A film is cut at top and bottom | It opened from wide to full screen under the zoom. The app cannot see that on the chip. Zoom Off in the panel |
| `try.sh video` says "No film is playing right now" | True for the chip: start the film first |
| The picture stays enlarged | `tools/reset-zoom.sh`. If that fails, restart the device: the zoom is never stored |

### Tests

| What you see | Cause and cure |
|---|---|
| Buttons sent with `input keyevent` do nothing in the app | They pass by its filter. Use `emu.py` or the debug command `key` |
| The service disappears for a moment | `uiautomator dump` sets accessibility services aside while it runs |
| `AdbEmulatorTest` is skipped | Set `FRAMEX_ADB_IT=1` |
| The helper does not come back after a restart of the Android TV 12 emulator | That image forgets allowed keys. Test it on Android 17 or on a real device |
| `frames.py` finds no layer with times | Nothing is playing, or this player gives no times |
