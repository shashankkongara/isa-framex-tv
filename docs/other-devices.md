# Other devices

**Nothing in this file was tested on another device.** The app has run on one real device, the Hisense
laser projector described in [hisense-projector.md](hisense-projector.md), and on two emulators
(Android TV 12 and Android 17). It has never been tried on another Hisense, on Sony, on TCL or on any
other brand. What follows is what the code does when the maker's services are missing, what was read in
public sources, and a plan for finding out more.

If you try it on another device, write down what you find in this file, with model, Android version and
the word "measured".

## Contents

1. [What to expect](#what-to-expect)
2. [How the app behaves without the Hisense services](#how-the-app-behaves-without-the-hisense-services)
3. [A plan to investigate a new device](#a-plan-to-investigate-a-new-device)
4. [Adding a new maker to the code](#adding-a-new-maker-to-the-code)
5. [What was read about other devices](#what-was-read-about-other-devices)
6. [Rules](#rules)

## What to expect

The app installs on Android 8 or newer (API 26). Two things make it fully automatic on the tested
projector, and both are the maker's own software:

- **zooming only the film** in the video chip, also in Netflix;
- **measuring single points** of the picture, also in apps that are black in screenshots.

Without them the app falls back to ways that every Android has.

| | Tested projector (measured) | Other Hisense devices (guess) | Sony, TCL and others (guess) |
|---|---|---|---|
| Installing, helper, start after a restart | works | likely | likely. Newer systems may offer only wireless debugging, see the [README](../README.md) |
| Apps that show their picture in screenshots | bars found, zoom by itself | likely | likely, on Android 11 or newer |
| Protected apps (Netflix, Prime Video, Disney+): finding the bars | by itself | likely, if the point service is there | no; you pick the shape in the panel |
| Ordinary films: zooming | only the film grows | likely the same, if the video service is there | likely, but the whole screen grows, menus too |
| Tunneled films (Netflix): zooming | only the film grows | likely the same, if the video service is there | open. `crop` cannot work by its nature; `oversize` depends on the chip |
| Quality line in the panel | yes | likely, with the video service | no: the facts come from the maker's service |

Why other Hisense devices may be the same: public notes about Hisense TVs show the same device name
`hengshan`, the same screen setup and the same maker's software (`vt_hs_av_service`). See
[What was read about other devices](#what-was-read-about-other-devices). Whether the call numbers, the
rights of the shell and the point service are the same there is not known. Hisense devices with the
VIDAA system do not run Android; the app cannot be installed on them.

## How the app behaves without the Hisense services

This was read in the code. Most of it also runs in the unit tests and on the emulators.

- The helper asks for the video service. If it is not there, `INFO` answers `video=0`. The same goes for
  the points and `spots=0`. The app asks again a few times in the first ten minutes (`FilmCheck`),
  because a service may start late, and then stops asking.
- `MethodRule.prefer()` in `service/Detection.kt` picks the method:

  | Film | Method |
  |---|---|
  | tunneled | `oversize`, because `crop` cannot reach it |
  | ordinary, bars seen in screenshots, and screenshots under `crop` are not known to show the whole screen (under `oversize` they may) | `oversize` |
  | everything else | the first one that is ready: `crop`, `oversize`, `magnify` |

- The bars come from screenshots and from the place of the video on the screen; see
  [bar-detection.md](bar-detection.md).
- If a film cannot be seen, a note says "Hold Back to zoom", and the viewer picks the shape.
- A zoom of the whole screen goes off while menus are used, on pause and when the film is left.

The app cannot tell whether a method reached the film. If the chip ignores `oversize`, only the menus
grow, and the app still thinks that all is well. A person has to look. The method can be changed under
ISA FrameX TV > Zoom settings > Zoom method.

One warning from the tested projector: each screenshot stopped a 4K film for 0.6 to 0.9 seconds there.
Without the point service the app has to take screenshots. Whether other devices stall as well is not
known. Step 5 below checks it.

## A plan to investigate a new device

You need the device, a computer with ADB, and a person in front of the picture. Do the steps in order;
stop when the app already does what it should.

The commands use this:

```bash
export FRAMEX_DEVICE=192.168.1.50:5555
adb connect $FRAMEX_DEVICE
```

`tools/` scripts take the device from `FRAMEX_DEVICE`. For plain `adb`, add `-s $FRAMEX_DEVICE` when more
than one device is connected. The scripts are explained in [development.md](development.md).

### Step 1: write down what it is

```bash
tools/fingerprint.sh          # Android version, display, features, services with telling names
adb shell getenforce          # Enforcing: SELinux decides what the shell may reach
```

It only reads. The file it makes does not belong in the repository (`.gitignore` knows it).

### Step 2: install and try the app's own test film

```bash
tools/install.sh
```

Open the test film in the app. Bars found and gone after a few seconds: the helper and the general
methods work.

### Step 3: see how each app sends its film

Start a film, wait until the menus are gone, then:

```bash
adb shell dumpsys SurfaceFlinger | grep -A40 "HWC layers"
```

Look for the line of the film. Its name contains `SurfaceView` and the app.

| The table says | Meaning |
|---|---|
| `SIDEBAND` | tunneled: past Android's compositor. The hard case |
| `DEVICE` | ordinary layer, shown by the display chip. `crop` should work |
| `CLIENT` | mixed by the graphics processor |
| a place smaller than the screen | the app itself makes the film's window in the film's shape (as Apple TV does). `crop` is right |

Do this for each app. Write down app, type, place and crop.

### Step 4: try the general methods, with eyes on the picture

Play a film with bars above and below.

```bash
tools/try.sh crop
tools/try.sh reset
tools/try.sh oversize
tools/try.sh reset
```

After each: does **the film** grow, or only the menus? Black screen, stutter, wrong shape? The program
reports success even if the film did not change, so only the picture counts. If the app is running with a zoom of its own, set Zoom
to Off in the panel first.

If `crop` or `oversize` works for tunneled films too, the device needs no video chip code. Set the
method in the app's settings and go on with step 5.

### Step 5: look for stalls

```bash
python3 tools/dev/frames.py 20
```

It prints pauses between the frames of the film. Run it once with the app switched off and once with it
on. More pauses with the app on means that something it does disturbs the film; screenshots are the first
suspect. A tunneled film should give no times here (not tried), and some players give none either: on the
tested projector ZEE5 did not.

### Step 6: ask for the known Hisense services

Only useful on a Hisense, or on a device whose service list shows `vt.hs_av_service`:

```bash
adb shell "service list" | grep -i hs_av
adb shell "lshal 2>/dev/null" | grep -i hs_av
tools/dev/probes/build.sh VideoApi    # prints the commands to copy, run and remove it
tools/dev/probes/build.sh Points
```

With a film running, first only read: `VideoApi playing -- get -- format`. If the answers make sense (size
of the film, region 0 0 10000 10000), try `VideoApi hold 15000` and look at the wall. It enlarges the film
for 15 seconds and puts it back by itself.

Then the points. Set Zoom to Off in the app first, because there is only one measuring point:
`Points paced 20 5000,300 5000,1000 5000,5000`. In a film with wide bars the first two should stay at
0/0/0, and the last one should change with the film.

If both work, the app should already be using them. Its state says so:

```bash
adb shell am broadcast -a com.isa.framextv.DEBUG --es do state
adb shell cat /sdcard/Android/data/com.isa.framextv/files/state.txt | grep -E "helper|engine|edges"
```

`video=1` and `spots=1` in the line `helper` mean that both were found.

### Step 7: find the maker's own way

This is the way that led to success on the Hisense. Details, with commands, are in
[How the numbers were found](hisense-projector.md#how-the-numbers-were-found).

1. **Read the log while a film starts, stops and changes size.** Look for tags of the maker with words
   such as window, crop, region, display rect, aspect.

   ```bash
   adb logcat -v threadtime > film.log      # on the computer; stop with Ctrl+C
   grep -aiE "crop|region|window|aspect|zoom|overscan" film.log | awk '{print $6}' | sort | uniq -c | sort -rn | head -40
   ```

2. **Use the maker's own picture settings while recording.** If the TV has a "zoom" or "picture size" for
   its tuner or HDMI, change it. The log lines at that moment name the function.
3. **List the services.** `service list` shows the ordinary ones (AIDL). An interface name in the brackets
   usually means that the shell may talk to it. `lshal` shows the HIDL ones. `avc: denied` in the log
   shows what is closed.
4. **Copy the client libraries**, from `/vendor/lib`, `/vendor/lib64` and `/system_ext/lib`, whose names
   match a service. Copy the maker's settings and factory apps too. Read them on the computer, not on
   the device.
5. **List the calls** with `strings` and `c++filt`. Look for: source region, crop, zoom, picture size,
   overscan; and for measuring: pixel, histogram, luma, black, letterbox, ambient light.
6. **Read the number** of a call in the machine code, and check it with its neighbours.
7. **Write a probe** after the model of `tools/dev/probes/VideoApi.java`. The first call must be one
   that only reads and takes no arguments.
8. **Set something** only when you can read it back, know how to undo it, and somebody is watching. End
   every test with the normal picture.

What a video call must be able to do: show a part of the film on the whole screen, and say which part is
shown. What a measuring call must be able to do: tell how bright a place of the **finished** picture is,
including the outer eighth above and below. A total for the whole picture is not enough.

If nothing can be found, the result is still worth writing down: which layers, which methods, which
services were closed.

## Adding a new maker to the code

All of it runs in the helper process (`app/src/main/java/com/isa/framextv/helper/`). The app itself hardly
has to change: it only sees `video=1`, `spots=1` and the answers to `SET video`, `FILM` and `SPOTS`
(see `Protocol.kt` and [architecture.md](architecture.md)).

```mermaid
flowchart LR
    app[App: service and engine] -- "SET video, FILM, SPOTS over loopback" --> d[Daemon]
    d --> z[Zoomer] --> vz[VideoZoom] --> t[TimedChip] --> vc{{VideoChip}}
    d --> m[SpotMeter] --> ss{{SpotSource}}
    d --> ps[PatientSignal] --> fs{{FilmSignal}}
    vc --- h1[HisenseChip]
    vc -.- n1[new maker]
    ss --- h2[HisenseSpots]
    ss -.- n2[new maker]
    fs --- h3[SignalReader]
    fs -.- n3[new maker]
```

There are three places to plug in. Each works without the others.

### 1. The zoom: `VideoChip` in `VideoZoom.kt`

```kotlin
internal interface VideoChip {
    fun region(): FilmRegion?
    fun show(region: FilmRegion)
}
```

What the rest of the code relies on:

- Places and sizes are ten-thousandths of the film. Convert inside your class.
- `region()` gives `null` when no film is there, and **throws** when the chip cannot be asked. The
  difference matters: "no film" is normal, a throw means that this device has no such chip or that it
  is in trouble.
- `region()` must tell what is really shown, not what was asked for last. `VideoZoom` compares the two to
  notice a lost zoom. A difference up to 100 (one percent) counts as the same.
- `show()` must be cheap: a glide calls it every 16 ms. On the Hisense a call took 6 to 7 ms.
- `FilmRegion.WHOLE` must bring back the normal picture.
- No time limits are needed inside. `TimedChip` waits at most 1.5 s for each call.

### 2. The light meter: `SpotSource` in `SpotMeter.kt`

```kotlin
internal interface SpotSource {
    fun swap(next: Spot): Int
}
```

- `swap(next)` names the next point and returns the brightness, 0 to 255, of the point named **before**.
  The Hisense works like that. If a new device answers at once, keep the last value in your class and
  hand it out one call later.
- Use the strongest of the three colours, as `HisenseSpots.brightness()` does.
- The pause between points is `SpotMeter.FRAME_MS` (20 ms, one frame at 60 Hz). A 50 Hz panel or a slower
  service needs more.
- Black bars should read 0 to 2. From 3 on a point counts as picture (`EdgePass.LIT`); bars that are
  evenly grey up to 8 are allowed for. If the values are in another range, scale them.
- If the maker measures rectangles instead of points, a small rectangle is a point. Return its brightest
  value, not the average.

### 3. The quality line: `FilmSignal` in `FilmFacts.kt`

Optional. `picture()` returns size, frames a second and kind of HDR, or `null`.

### Choosing between makers

There is no choice in the code yet. The Hisense classes are the default values of the constructors:
`VideoZoom(chip = TimedChip(HisenseChip))`, `SpotMeter(source = HisenseSpots)`,
`PatientSignal(signal = SignalReader(HisenseChip::read))`. For a second maker, a small object that tries
each one once and keeps the first that answers would be enough. Two hints:

- Ask the device, not its name. "Does the service answer in the way expected?" is a better question than
  "is the brand X?".
- Do not let the search block. On a device without the service Android can take its time to say so;
  `VideoZoom.isAvailable` looks on a thread of its own and waits at most 1.5 s.

### Look at these rules too

- `MethodRule.prefer()` does not use `oversize` for a film that runs through a video chip that can be asked,
  because the Hisense refuses it.
- `Zoomer` never has two zooms on at the same time. On the Hisense both end in the same place of the chip.
- `VideoZoom.keep()` puts a lost zoom back, looking every 0.2 s at first. Find out when the new chip
  forgets its region: change of quality, next film, pause, change of app.
- A killed helper cannot undo anything. The mark file (`FileMark`) makes the next helper do it.

### Tests to write

The interfaces are there so that everything can be tested without the device. `VideoZoomTest` and
`ZoomerTest` have a stand-in chip, `SpotMeterTest` has a stand-in meter that answers one frame late like
the real one. Add a test for how your class reads the maker's answers, including empty and wrong ones,
and one in which the chip dies in the middle of a glide.

Passing tests and emulators prove nothing about a chip. The last test is always a real film, on the
device, with somebody watching.

## What was read about other devices

Found on the web during the first research on 24 and 25 December 2026. Not tried here.

| Device | What is reported | Use for this app |
|---|---|---|
| Hisense TVs with the device name `hengshan` | 3840x2160 with a 1920x1080 override at density 320, as on the tested projector. Picture settings go through `vt_hs_av_service`. Source: [notes of another project](https://github.com/Gathin23/cleanyourtv/blob/main/examples/hisense-u75-hengshan/README.md) | A good sign for the same services. Not proof |
| A TCL with Android TV | Netflix is tunneled (`SIDEBAND`), Prime Video is an ordinary layer | Expect the same difference as on the Hisense |
| Boxes with an Amlogic chip | For tunneled films the kernel sets only the window and no crop. If the window begins outside of the screen, the scaler does cut the film | `oversize` may work there where `crop` cannot |
| Some Amlogic boxes with Android 9 | Films larger than the screen were squeezed instead of cut | `oversize` can also fail in an ugly way: look at the shape |
| Google TV with Android 14 | On some devices port 5555 stays closed, and only wireless debugging with a pairing code works | The app can handle it; see the [README](../README.md) |

And from Android's own source code, which holds for all makers:

- `crop` cannot reach a tunneled film: such a layer has no buffer, so Android has no crop to hand down.
- `oversize` gives the maker's composer a place that is larger than the panel. The rules for composers
  say that this does not happen, so each maker does something different with it.
- The shell may change the display's projection on Android 9 to 16. The way to get the display's token
  changed in Android 10 and 14; `DisplayHack.kt` knows all three.
- Screenshots of protected films are black, or refused as a whole.

## Rules

- Only read until you know what a call does. Never try call numbers one after the other: the same
  interfaces can hold calls for the light source, motors and factory settings.
- Do not start the maker's own test programs. Copy and read them.
- Never add the maker's files, logs or screenshots to this repository.
- The light meter is for a few points. Nothing here may be used to copy a picture or to get round copy
  protection.
- End every session with the normal picture: `tools/try.sh reset`. The app never stores a zoom, so a
  restart should bring the normal picture back too.
- Say what was measured, what was read and what is a guess.
