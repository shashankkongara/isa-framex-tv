# The Hisense projector

Everything learned about the one real device this app was tested on: what it is, how a film reaches
the wall, which of the maker's services can be asked, and what does not work.

All of it comes from one night, 25 December 2026, on one projector with one firmware. Another
firmware can differ. Three words are used with care in this file:

- **Measured**: tried on the projector, with the result seen in an answer, in the log or on the wall.
- **Read**: seen in the maker's program files, never tried.
- **Guess**: a conclusion without proof.

Related files: [architecture.md](architecture.md) (how the app is built),
[bar-detection.md](bar-detection.md) (how the bars are found from single points),
[decisions.md](decisions.md) (why it was done this way), [streaming-quality.md](streaming-quality.md)
(4K, HDR and data rates), [timeline.md](timeline.md) (the story, with its mistakes),
[development.md](development.md) (building and testing), [other-devices.md](other-devices.md) (other
makes).

## Contents

1. [The device](#the-device)
2. [The short version](#the-short-version)
3. [The path of a picture](#the-path-of-a-picture)
4. [The maker's services and calls](#the-makers-services-and-calls)
5. [How to make a call](#how-to-make-a-call)
6. [How the numbers were found](#how-the-numbers-were-found)
7. [Behaviour and timing](#behaviour-and-timing)
8. [Log tags worth reading](#log-tags-worth-reading)
9. [Dead ends](#dead-ends)
10. [Traps](#traps)
11. [Straightening the picture](#straightening-the-picture)
12. [Dolby Vision: a shade where the bars were](#dolby-vision-a-shade-where-the-bars-were)
13. [Open questions](#open-questions)

## The device

| Fact | Value | Where it comes from |
|---|---|---|
| Model, as it calls itself | `SmartLaser 4K` | `ro.product.model` |
| Brand, manufacturer | Hisense, `HVCL` | system properties, log |
| Device, product | `hengshan`, `hengshan_laser` | `ro.product.device`, `ro.product.name` |
| Chip (SoC) | MediaTek, `mt5896`; board `his9618`, platform `merak` | `ro.hardware`, `ro.product.board`, `ro.board.platform` |
| System | Android TV 12, API 31 | `ro.build.version.sdk` |
| Memory | 2.4 GB (2,489,624 kB) | `/proc/meminfo` |
| Panel | 3840x2160, one mode, 60 Hz | `dumpsys display` |
| Interface | 1920x1080, density 320, set by the maker as an override | `wm size`, `wm density` |
| Debugging over the network | port 5555 opens with "USB debugging"; there is no pairing | measured |
| SELinux (Android's rule book for processes) | enforcing | measured |

The name in the shop is **not known**. The projector does not say it, and this project does not guess.

The panel has one mode. A film at 24 or 25 frames a second is therefore shown on a 60 Hz panel, and
nothing in this app can change that.

`tools/fingerprint.sh` writes most of these facts to a file. It only reads.

## The short version

- Netflix sends its film past Android's own picture mixer. Nothing done to Android's display makes
  that film larger.
- The maker's video service can tell the chip to show only a part of the film, on the whole screen.
  That works in Netflix too. Only the film grows; menus and subtitles drawn by the app keep their
  size. This is the zoom method called `video` in the app.
- Another service of the maker tells the colour of one single point of the projected picture. With a
  few lines of such points the app finds where the bars end, also in films that are black in every
  screenshot.
- Both can be reached with the rights of the ADB shell (user id 2000). No root is needed. A normal
  app has not been tried; the app always asks through its helper process.

The point call is a light meter. A point takes a whole frame of the film, so a picture could never be
read out with it. The app never captures, copies or decrypts a film.

## The path of a picture

Some words first:

- **SurfaceFlinger** is the part of Android that puts the layers of all apps on top of each other.
- The **hardware composer** is the maker's part below it. It gives layers to the display chip.
- A **tunneled** film goes from the decoder straight to the display chip. SurfaceFlinger only knows
  the place where it goes. In its layer table such a layer is called `SIDEBAND`.
- A film that is not tunneled is an ordinary layer. If the display chip shows it directly, the table
  says `DEVICE`. `CLIENT` means that the graphics processor mixes it in.
- The **source region** is the part of the film that the chip takes and enlarges to the film's place
  on the screen.

```mermaid
flowchart TD
    subgraph app [Streaming app]
        ui[Menus, subtitles]
        dec[Video decoder, tag C2MtkVdecTv]
    end
    ui --> sf[SurfaceFlinger]
    dec -- "film as a layer: DEVICE" --> sf
    dec -- "tunneled film: SIDEBAND, only its place is known to SurfaceFlinger" --> dl
    sf -- "layers with place and crop" --> hwc[Hardware composer]
    hwc --> dl[DispLink: place on the panel and source region of the film]
    dl --> render[MI_RENDER: cuts, enlarges, mixes film and menus]
    hwc -- "menus" --> render
    render --> panel[Panel, 3840x2160 at 60 Hz]
    crop["App: crop or oversize (display projection)"] -.-> sf
    his["Maker's service hs_av_service"] -.-> |"call 329: source region"| dl
    render -.-> |"pixel_report: colour of one point"| his
    helper["App's helper process, uid 2000"] -.-> his
    helper -.-> crop
```

The layer names, windows and crops in this picture were seen in the log and in `dumpsys
SurfaceFlinger`. Which program calls which was partly read in the maker's libraries.

### What each app does here (measured)

| App | Layer of the film | Fills the screen | Method the app uses |
|---|---|---|---|
| Netflix | `SIDEBAND` (tunneled) | yes | `video` |
| Prime Video, Disney+ with Hulu, Aha | `DEVICE` | yes | `video` |
| YouTube, ZEE5 | an ordinary layer, not tunneled | yes | `video` |
| Apple TV | `DEVICE` | no: a 2.2:1 film sits in a window of its own shape | `crop` |

Ordinary films run through the same video chip here. That is why call 329 works for them as well.

The rule is in `MethodRule.prefer()` in `service/Detection.kt`.

### What each zoom method does to a film

Measured, except where the table says otherwise.

| Method | An ordinary film (`DEVICE`) | A tunneled film (`SIDEBAND`) |
|---|---|---|
| `crop`: Android shows only the middle of its screen, enlarged | grows, menus too | stays as it is; only the menus grow |
| `oversize`: Android's screen is made larger than the panel | Android accepted it for the app's own test film; nobody checked it on the wall | refused by the chip; the film stays as it is |
| `magnify`: Android's magnifier for people with poor sight | not tried on this projector with a film | stays as it is |
| `video`: the maker's call 329 | grows, menus stay | grows, menus stay |

Why `crop` fails for a tunneled film: SurfaceFlinger hands over a smaller source crop for each layer,
but a tunneled layer has no buffer to crop. Its crop in the layer table is `0 0 -1 -1`, with and
without the zoom.

Why `oversize` fails: the place of the film would begin left of and above the panel. The log says
`MI_RENDER_SetDispWindowRect ... Invaild window rect` (the maker's spelling), and the film keeps its
old place.

## The maker's services and calls

Two kinds of service matter. **HIDL** is the older way in which Android talks to a maker's code; its
binder is called *hwbinder*. **AIDL** is the ordinary one.

| Service | Kind | Can uid 2000 use it? |
|---|---|---|
| `vendor.vt.hs_av_service@1.0::IHisVideoApi/default` | HIDL | yes, measured |
| `vendor.vt.hs_av_service.IHisSystemApiAidl/default` | AIDL | yes, measured |
| `vendor.vt.hs_av_service@1.0::IHisSystemApi/default` | HIDL | not tried |
| `vendor.mediatek.hardware.pq@1.0::IPq/default` | HIDL | yes, measured |
| `vendor.mediatek.hardware.render@1.0::IRender/default` | HIDL | not tried |
| `vendor.vt.tvhsp.hidl_hspmw@1.0::IMWTransfer/default` | HIDL | no: refused by SELinux |

In the tables below the state is one of these:

- **used**: the app calls it.
- **works, not used**: tried, gives sensible answers, but the app does not need it.
- **useless**: tried, or read closely enough to know that it does not help.
- **not tried**: only its name, number and arguments were read.

Numbers are decimal. "ret" is the first number of an answer: 0 means that it went well. All places and
sizes are in ten-thousandths (0 to 10000) of the width or height.

### IHisVideoApi

The interface has 550 calls. These are the ones that were looked at. The names are the maker's, with
its spelling.

| Call | Name | Arguments | Answer | State |
|---|---|---|---|---|
| 329 | `testSetSourceRegion` | x, y, w, h of the film | none | **used**: shows this part of the film |
| 330 | `testGetSrouceRegion` | none | ret, x, y, w, h | **used**: ret 1 and zeros when no film plays |
| 259 | `getSignalVideoFormat` | none | ret, width, height, frames a second, one more number (always 1 here, meaning unknown) | **used** for the quality line |
| 266 | `getSignalIsDolby` | none | ret, 0 or 1 | **used**, together with 285 |
| 285 | `isDolby` | none | ret, 0 or 1 | **used**: Dolby Vision is named only if 266 and 285 agree |
| 289 | `isHDR` | none | ret, 0 or 1 | **used** |
| 290 | `isHDR10Plus` | none | ret, 0 or 1 | **used** |
| 291 | `isSignalPlaying` | none | ret, 0 or 1 | works, not used: 330 already says whether a film is there |
| 318 | `getSignalAPL` | none | ret, average brightness of the film | works, not used: one number for the whole film, taken before the source region |
| 470 | `setWindowHSLRange` | x, y, w, h | one number | useless: accepted, but the result of the measurement is not handed out |
| 471 | `getWindowHSLHist` | none | ret, then four lists | useless: the lists were always empty (the probe reads three of them) |
| 331, 332 | `testSetOutputRegion`, `testGetOutputRegion` | x, y, w, h / none | none / ret, x, y, w, h | **used**: the film's place on the panel, for a film smaller than the screen. Tried by hand: at once, no dark moment in the log, never beyond the panel, and a new stream fills the screen again by itself. Whether the shade of Dolby Vision shows there was not measured |
| 2, 3 | `setAspectRatio`, `getAspectRatio` | one number / none | none / ret, value | not tried: the log says that the maker locks the aspect ratio in network apps |
| 4, 5 | `setOverscanEnable`, `getOverscanEnable` | one number / none | none / ret, value | not tried |
| 257, 258, 262, 263, 265, 267 | `getSignalDRType`, `getSignalRatio`, `getSignalCodecType`, `getSignalColorSpace`, `getSignalIsUHD`, `getSignalFrameDelay` | none | ret, value (258: two values) | not tried |
| 415 | `setItemValue` | item, value | one number | **used**, only items 2 (the fast picture path) and 72 (holds it) |
| 416 | `getItemValue` | item | ret, value | **used**, only items 2 and 72 |
| 465 | `isGame` | none | ret, 0 or 1 | **used**: the same, see below |
| 409 | `getItemData` | number of an item | ret, list | not tried. Read: item 32 gives the darkest and brightest value of the whole screen, item 29 a map of the backlight zones |
| 428, 494 | `ItemInOut`, `getItemTable` | several | several | not tried. Read: nothing that measures a picture |

### IHisSystemApiAidl

| Call | Name | Arguments | Answer | State |
|---|---|---|---|---|
| 1 | `getItem` | one text: `{"get_value":["pixel_report"],"x":5000,"y":5000}` | status, then a text such as `{"B":45,"G":10,"R":205}` | **used** |
| 2 | `setItem` | one text | - | not tried. **Do not call it**: it changes settings |

The older HIDL form `IHisSystemApi` has the same two under the numbers 29 (`getItem`) and 27
(`setItem`). Read, not tried.

What was measured about `pixel_report`:

- x and y are ten-thousandths of the projected picture, from the top left corner.
- The three colours go from 0 to 255. The maker's library speaks of 12 bits (0 to 4095), but in about
  27,500 answers the highest value was 255, and the known colour of the app's own panel came out right.
- Black bars read exactly 0/0/0 in the films looked at.
- The answer belongs to the point named **one call before**. See
  [Behaviour and timing](#behaviour-and-timing).
- The point is taken after everything is mixed. Menus, subtitles, a channel logo and this app's own
  panel count as picture.
- It works for protected films, for tunneled ones (Netflix) as well as for ordinary ones.
- Edges come out sharply. In a 2.39:1 film the point at y = 1270 was black but for a trace (0/0/0 to
  0/0/4) and the one at y = 1290 was picture; the calculated edge is 1281.
- A few answers are empty (`null` instead of the colours): 5 in about 27,500. The reason is not known.
  The app drops that attempt and tries again.

### IPq, the chip's picture service

| Call | Name | Arguments | Answer | State |
|---|---|---|---|---|
| 73 | `getHistogram` | picture (0), type, number of steps | ret, then bytes | useless for bars: it counts only a part of the height |
| 42, 146 | `enableBlackBoundaryDetect`, `registerBbdResultCallback` | - | place through a callback | useless for bars above and below (read, not tried): it finds only left and right |

Layout of the histogram answer, measured: type 4 with 128 steps gives 32 bytes of header and 128 counts
of 32 bits, little endian. Type 3 with 32 steps gives 12 bytes of header and 32 counts. Never ask for
more than 128 steps: the service copies them from a fixed piece of memory that holds 129 (read).

### IRender, the display engine's service

| Call | Name | State |
|---|---|---|
| 152 | `GetPixelInfo` | not tried directly: `pixel_report` ends here |
| 133 | `GetCustomizedAttrAmbiLightData` | not tried: darkest, brightest and sum of any rectangle. It would be ideal, but it needs a handle that belongs to the maker's service |
| 135 | `GetOsdPixelInfo` | not tried |
| 5 | `OpenController` | not tried. **Do not call it**: a second controller could disturb the picture |

## How to make a call

The process must run as the ADB shell. The app's helper does; for tests the small programs in
`tools/dev/probes` do. They are started with `app_process`, which runs Java code without an app.
`build.sh` there compiles a probe and prints the commands to copy, run and remove it:

```bash
tools/dev/probes/build.sh VideoApi
adb -s 192.168.1.50:5555 push tools/dev/out/probes/videoapi.dex /data/local/tmp/
adb -s 192.168.1.50:5555 shell "CLASSPATH=/data/local/tmp/videoapi.dex app_process / VideoApi playing -- get -- format"
```

With a film running it prints lines like these:

```
uid 2000, interface found: true
signal playing: ret=0 value=1
source region: ret=0 x=0 y=0 w=10000 h=10000
video format: ret=0 3840 2160 24 1
```

| Probe | What it is for |
|---|---|
| `VideoApi` | The calls of `IHisVideoApi`: `get`, `set`, `format`, `playing`, `apl`, `glide`, `hold`, `toggle`, `watch`. Several commands are separated by `--` |
| `Points` | The colour of single points: `at`, `paced`, `scan`, `rate`, `lag`. `paced` is the right way to read them |
| `PqHist` | The histogram of `IPq`: `once`, `watch` |

What each command takes stands at the top of the probe's `.java` file.

**Always put the film back** after `set`: `VideoApi set 0 0 10000 10000`. `tools/reset-zoom.sh` does the
same through the app.

### HIDL: hwbinder by reflection

`android.os.HwBinder` and `android.os.HwParcel` exist on the device but not in the public SDK, so they
are looked up by name. A process started with `app_process` from the shell may use such hidden classes.
The steps, as in `HisenseChip` in `helper/VideoZoom.kt`:

1. `HwBinder.getService("vendor.vt.hs_av_service@1.0::IHisVideoApi", "default")`
2. Make two `HwParcel`s, one for the request and one for the reply.
3. `request.writeInterfaceToken(<the same interface name>)`, then `writeInt32` for each argument.
4. `service.transact(number, request, reply, 0)`
5. `reply.verifySuccess()`, then `request.releaseTemporaryStorage()`.
6. `reply.readInt32()` for each number of the answer.
7. `reply.release()`, always, also after an error. These parcels hold memory outside of Java.

### AIDL: an ordinary parcel

The steps, as in `HisenseSpots` in `helper/SpotMeter.kt`:

1. `ServiceManager.checkService("vendor.vt.hs_av_service.IHisSystemApiAidl/default")`. It is a hidden
   class too. `checkService` asks once; `getService` may wait for a service that is not there.
2. `writeInterfaceToken("vendor.vt.hs_av_service.IHisSystemApiAidl")`, `writeString(<the JSON text>)`
3. `transact(1, request, reply, 0)`, `readException()`, `readString()`

For a first look no program is needed at all:

```bash
adb -s 192.168.1.50:5555 shell \
  "service call vendor.vt.hs_av_service.IHisSystemApiAidl/default 1 s16 '{\"get_value\":[\"pixel_report\"],\"x\":5000,\"y\":5000}'"
```

The reply is a small dump in which the text with B, G and R can be read.

## How the numbers were found

A binder call is only a number. The number is fixed by the order of the calls in the interface file,
which the maker does not publish. But the maker's own client libraries lie on the device, readable for
the shell, and each function in them holds its number. Reading them needs no root.

The way that led there:

1. **Log.** While a film played, lines of the maker's code named the parts: `HISMW@video` spoke of a
   picture size and an output region, `DispLink` of windows and crops.
2. **Names.** The maker's factory program (`TvFactory.apk`) was copied from `/system_ext/app`. The texts
   in it list 749 named calls of `vt_hs_av_service`, among them `testSetSourceRegion` and
   `testGetSrouceRegion`.
3. **First door, closed.** That program talks over a message bus of the maker (`com.hsp.rod`,
   `IMWTransfer`). The shell may not use it. SELinux says `denied { find }`.
4. **Second door, open.** `lshal` lists the HIDL services. `IHisVideoApi` was there and not refused.
5. **Library.** `/vendor/lib/vendor.vt.hs_av_service@1.0.so` was copied to the computer. It holds a
   client function for every call (`BpHwHisVideoApi::_hidl_<name>`). The names show the arguments.
6. **Number.** In the machine code of such a function the call number is loaded into register r1 just
   before the binder's `transact`.
7. **Check.** The neighbours have to fit: `setAspectRatio` is 2, `getAspectRatio` is 3. Then the first
   call on the device was one that only reads (330).

Steps 5 and 6 as commands. `llvm-objdump` comes with the Android NDK and with Xcode:

```bash
adb -s 192.168.1.50:5555 pull /vendor/lib/vendor.vt.hs_av_service@1.0.so .
LIB=vendor.vt.hs_av_service@1.0.so; NAME=testGetSrouceRegion
SYM=$(strings -a "$LIB" | grep -E "BpHwHisVideoApi[0-9]+_hidl_${NAME}E" | head -1)
echo "$SYM" | c++filt
llvm-objdump -d --triple=thumbv7-linux-android --disassemble-symbols="$SYM" "$LIB" |
  awk '/writeInterfaceToken/{on=1} on && /mov.*r1, #0x/ {print}'
```

It prints a few lines. The first number after the arguments that is not zero is the call: here `#0x14a`,
which is 330. The library is 32-bit ARM code, so `thumbv7` is right for it; a 64-bit library needs
another triple and other registers.

The histogram of `IPq` (73) and the calls of `IRender` were read in the same way from
`vendor.mediatek.hardware.pq@1.0.so` and `vendor.mediatek.hardware.render@1.0.so`. `pixel_report` was
found by following the text through `libhis_av_middleware.so` and `libAvHui.so` to `GetPixelInfo`.

All numbers in the tables above were read a second time from the copied libraries when this file was
written.

The copied files are the maker's work. They are **not** in this repository and must not be added.

## Behaviour and timing

### The source region

| What | Value | Kind |
|---|---|---|
| Asked for 1280, 1280, 7440, 7440; read back | 1276, 1277, 7437, 7435 | measured, 1080p film |
| Reason for the difference | the chip rounds to whole pixels of the film | seen in the log |
| How far a glided zoom is off centre | about 3 pixels of 3840 | measured |
| One call 329 while gliding, a step every 16 ms | 6 to 7 ms on average, 21 ms at worst | measured, 4K film |
| The same, a step every 33 ms | 8 to 9 ms on average, 53 ms at worst | measured, 4K film |
| Stalls of the film during those glides | no pause over 75 ms | measured with `tools/dev/frames.py` |
| Steps in a glide of 0.9 s in the app | 50 to 54 in five glides; 33 in a sixth (ZEE5, 7 s after its 4K stream began), longest pause 63 ms, reason not known | counted in the log |

`FilmRegion.closeTo()` allows a difference of 60 when it compares what was asked with what is shown: more
than the rounding, less than the smallest step of the Size row (100).

**When the region is lost.** The system shows the film whole again whenever its stream begins anew. That
happens when the picture gets sharper or coarser, with the next film, and when another app takes over the
video. The new region then reads 0, 0, 10000, 10000, and nobody tells the app. So the helper looks every
0.2 s in the first two minutes after a zoom or a loss, and every second after that
(`VideoZoom.keep()`). In one case that was timed, the zoom was back after about 0.15 s.

**Call 330 also shows Android's own crop.** While `crop` was on in Apple TV, 330 read 973, 11, 8052,
9965 although nobody had called 329. The display projection and call 329 end in the same place in the
chip. The app therefore never uses both at once (`Zoomer` in `helper/VideoZoom.kt`).

**No film.** 330 answers with ret 1 and four zeros. That is not an error.

### The single points

The chip measures the point that was named last, once per frame, and keeps the result until the next
frame. In a test that jumped between a bar and the film, the new value came 9 to 17 ms after the new
point was named; one frame at 60 Hz is 16.7 ms.

```mermaid
sequenceDiagram
    participant H as Helper
    participant C as Chip
    H->>C: name point A
    C-->>H: colour of an older point (ignored)
    Note over C: next frame: A is measured
    H->>C: name point B, 20 ms later
    C-->>H: colour of A
    Note over C: next frame: B is measured
    H->>C: name point C, 20 ms later
    C-->>H: colour of B
```

| What | Value | Kind |
|---|---|---|
| One call without a pause | about 2.8 ms | measured |
| Pause between two points in the app (`SpotMeter.FRAME_MS`) | 20 ms | in the code |
| One point in the running app | 24 ms, middle value of about 26,700 | measured in the log |
| Largest step of the search, 28 points | about 0.7 s | calculated |

There is **one** measuring point in the whole chip. Two programs that ask at the same time disturb each
other. Close the app's measuring (set Zoom to Off in the panel) before running `Points`.

### Other times

| What | Value | Kind |
|---|---|---|
| Histogram call 73 | 0.7 ms | measured |
| Time limit for a chip call in the helper (`TimedChip`) | 1.5 s | in the code; the service was never seen to hang |
| Time limit for the picture facts (`PatientSignal`) | 0.1 s, then a rest of 15 s | in the code |
| One screenshot while a 4K film plays | stops the film for 0.6 to 0.9 s | measured, see [Traps](#traps) |

## Log tags worth reading

`adb logcat` shows them. Read them on the computer with a filter; the log is very long.

| Tag | Part | What it tells |
|---|---|---|
| `HISMW@video` | maker's service | `SetSignalSourceRegion` and `GetSignalSourceRegion` with their numbers, change of source, `sigFullType` with `FHD_SDR`, `UHD_SDR` or `DOLBY` |
| `HISMW@videoctrl` | maker's service | `GetPixelReportV2`: point and colour |
| `HISMW@eventhandler` | maker's service | changes of the regions |
| `HuiVout` | maker's service, lower layer | windows, crops and the size of the stream (`receive resolution`). Most lines are marked as errors and are none |
| `DispLink` | composer | `setWinToRender`: the film's place on the panel and the crop that is really used. The best line to see whether a zoom reached the film |
| `DispLinkRender`, `<MI_RENDER>` | composer, display engine | refused windows (`Invaild window rect`) |
| `RenderHal` | display engine | `GetPixelInfo`, one pair of lines for each measured point |
| `PQ_HIDL`, `PqLink` | picture service | histogram calls, windows for picture quality |
| `C2MtkVdecTv`, `CCodec`, `C2SideBand` | decoder | size and crop of the stream, tunneled playback |
| `FrameX`, `FrameXHelper` | this app | its decisions, its zooms, the helper's life |

A filter that is a good start:

```bash
adb -s 192.168.1.50:5555 logcat -v threadtime |
  grep -aE "setWinToRender|SignalSourceRegion|Invaild|FrameX"
```

`dumpsys SurfaceFlinger` has the table "HWC layers" with type, place and crop of each layer. It contains
no pixels, so it works for protected films too.

## Dead ends

Written down so that nobody walks them again.

| Idea | Result | Reason |
|---|---|---|
| Find the bars in screenshots | works only in apps that allow it | Protected films are black in every screenshot. Netflix forbids pictures of its menus as well. On this device screenshots also stop the film |
| Zoom Netflix with `crop`, `oversize` or the magnifier | the film stays as it is | It is tunneled; the chip refuses windows larger than the panel |
| Count the black pixels with the histogram (`IPq`, 73) | misses the bars | At full region it counts 3840 x 1621 pixels, three quarters of 2160 lines. They seem to be the middle ones (a conclusion from the numbers), and all but a sliver of the bars of a 2.39:1 film lies outside of them |
| Histogram of a window (`IHisVideoApi`, 470 and 471) | always empty | 470 does measure the window (read), but its answer has room for one number only. 471 seems to be an unfinished stub (guess) |
| The chip's own detector for black edges (`IPq`, 42) | not tried | It finds only left and right; top and height are always written as 0 (read). It also changes the picture mode of the chip (read) |
| Move a thin strip into view and watch the average brightness (318) | no use | 318 is taken before the source region. The value did not follow the strip, and the viewer would see the picture jump |
| Learn the shape from the stream (259, decoder log, crop, pixel aspect) | says nothing about bars inside the picture | A film with bars and one without both say 1920x1080 or 3840x2160. Exception: Apple TV sent its film without bars, and 259 said 3840x1746 |
| Netflix's own messages, media session, metrics | no shape, no title | Nothing about the picture in them |
| The maker's message bus (`com.hsp.rod`) | refused | SELinux does not let the shell reach it |
| The maker's test tools `/vendor/bin/avhui_cli` and `avmw_cli` | not started | They might set up the video output a second time |
| The maker's setting for aspect ratio | locked | The log says `lock aspect ratio due to network app source` |

## Traps

1. **No screenshots while a film plays.** Each one stopped a 4K film for more than half a second. A
   safety check that did this was seen as heavy flicker (14 stalls in 12 seconds) and was removed. Where
   the points can be measured, the app takes no screenshots to find bars (`wantPixels` in
   `service/ZoomController.kt`). It still falls back to them while the helper is not linked, and for one
   minute after three measurements in a row have failed (read in the code). The story is in [timeline.md](timeline.md).
2. **Accepted is not shown.** `oversize` is accepted by Android and refused further down. Always look at
   `DispLink: ... setWinToRender` or read 330.
3. **The first answer is an old one.** A scan of points without pauses gives smeared, wrong values.
4. **Black is not a bar.** Dark parts of a film read 0/0/0 as well. One point proves nothing; see
   [bar-detection.md](bar-detection.md).
5. **Under a zoom the bars are off the screen.** Edges can only be measured at normal size.
6. **A killed program leaves the film enlarged.** A film stays at its region until its stream begins
   anew or somebody puts it back. The helper leaves a mark file
   (`/data/local/tmp/isa-framex-tv-video.zoomed`), and the next helper puts the film back. A probe does
   not do that by itself, except with `hold` and `toggle`.
7. **Services come and go.** After a crash or restart of the maker's service the old binder is dead. The
   code forgets it after any error and looks it up again. Right after switching on, the service may not
   be there yet, so the app asks again later (`FilmCheck`).
8. **A program started from ADB dies with ADB.** Android hangs up on it when the shell ends: 8 of 40 quick
   starts were lost on the Android 17 emulator until the start line got `trap '' HUP`. See `Protocol.launchCommand`
   and [architecture.md](architecture.md).
9. **The log is huge.** About 1.4 MB a minute was written. Lines of the kernel carry a wrong date
   (31 December). Do not sort the log by time.
10. **Each measured point writes at least three log lines.** Measure in short bursts.
11. **Do not search the projector's programs on the projector.** Unpacking all APKs there took more than
    90 seconds while a film was running. Copy the likely ones and search on the computer.
12. **Leave `wm size` alone.** 1920x1080 is the maker's own override. `wm size reset` might remove it
    instead of restoring it (guess, not tried).
13. **Only call what you know.** The same interfaces hold calls for the laser, the fan and motors. Try
    calls that read first, and never try numbers one after the other.
14. **A call that only reads can crash the service.** 481 (`getDynamicContrast`) did: the maker's service ended and came back by
    itself, but knew nothing of the running film until its stream began anew. Do not call it, and try no unknown
    call while a film is open.

## Straightening the picture

Found and tried on 25 December 2026.

- The maker has two programs: `com.vt.geometriccorrection` (by hand) and `com.vt.AutoGeometricCorrection`.
- **Auto** (read): it shows a pattern, takes a photo from a phone through a small web page, and searches the
  photo for the frame of a projection screen (`ScreenFrameDetection`). On a bare wall there is no frame.
- **By hand** (measured): the action `com.vt.manual_correction_start` opens a welcome page, OK leads to the
  four corners, OK on a corner opens it for moving. A short press moves it by 1 of 3840 by 2160 points; at
  every fourth repeat of a held button it moves by 5. Each move takes about 0.27 s. Back closes the corner; Back again
  saves everything and may open the maker's settings menu.
- **Range** (read): corners go up to 220 points sideways, the upper ones 180 down, the lower ones 70 up, and
  never out of the picture. So the smallest even size is about 89 %.
- The page writes the corner and its place to the log (tag `ScreenAdjustDialogUSB`): once before a move, once after it.
  Its numbers for the corners are 0, 2, 6 and 8, row by row.
- The calls behind it (`setLaserManualGraphCorrection` and others of `vt_system`) go over the maker's message bus. SELinux
  opens that bus to the maker's and system apps only (measured: the shell gets `denied { find }`). The app does not
  try to get round that. It works the page with button presses instead.
- Android lists no camera and no sensors (measured), and moving the lens is reported as not supported (log).

How the app does it:

| Part | Where |
|---|---|
| Works the maker's page, checks every press against the log | `helper/CornerDriver.kt`, `HisenseCornerPage.kt`, `CornerDesk.kt`; commands `ALIGN ...` in `Protocol.kt` |
| Screen over the maker's page, buttons, photo page for the phone | `align/` |
| Finds the dots in a photo, the wall's true shape, the corners for each size | `core/align/` |

One photo cannot tell a crooked picture from a crooked view, and two leave two answers. Three photos from different
spots settle it (`WallFinder`). It needs a flat wall, the lens's focal length from the photo, and a projector that stands
level: "upright" is taken from the picture's middle line.

What was tried: corners read, picture made 2 % smaller and put back to the very same points, saved (projector); the photo page
reached over the home network (projector); the whole way from three photos to new corners (emulators, with
drawn photos). **Not tried: Auto with real photos.**

By hand on the emulator, where no projector moves:
`adb shell am broadcast -a com.isa.framextv.DEBUG --es do align --ez practice true`

## Dolby Vision: a shade where the bars were

Found and solved on 25 December 2026, measured with the light meter on frozen frames of Dolby Vision films in Disney+ and Netflix.

- **What is seen:** an enlarged Dolby Vision film has a darker strip along the top and the bottom, with a sharp edge. The strips read 7 to 35 %
  too low and lie where the black bars were *on the screen*. Not every title has it clearly.
- **Cause (partly a guess):** a Dolby Vision film carries the place of its picture area ("Level 5"). On its usual path the chip crops
  first and then treats everything outside that area as bars. No Android layer lies there.
- **What removes it (measured):** the fast picture path (`PQ::setMode ... bIsLowLatency:1`, `MODE_NONMEMC` in the log). The picture mode Game
  brings it, but **call 415 `setItemValue(2, 1)` switches it alone**: Bright, Dark and Custom stay as they are, the strips are gone, and
  points inside changed by 5 % at most. `setItemValue(2, 0)` goes back. Write no other item but 72, below.
- **Whether it is on:** the last `doConfig` line of the log for the film's layer says so (`MODE_NONMEMC`). Asked instead, 465 `isGame` and 416
  `getItemValue(2)` must both say 1; after a new stream each of them can still tell of the last one. Nothing is stored.
- **Why it was lost, and how it is held:** at every new stream and every change of the picture mode the maker's service runs `Set_SignalOutMode`,
  which sets the path by the mode. It skips that while its AirPlay state is on (read in the library, then measured). **Item 72** of the same call
  415 is that state. With it on, a sharpening stream in Disney+ and three changes of the mode passed without one dark moment. While it
  is on, "motion clearness" and the automatic game mode are off (read). Only the app's own hold may be taken back: AirPlay uses it too.
- **When the screen goes dark:** each change of the path takes 0.3 to 0.6 s of darkness, and on the path 0.15 to 0.5 s when a film begins or ceases
  to be enlarged ("Crop status change in game mode"). So while the path is on, a film at its normal size is shown without a hair of 0.2 % at the
  left and right (`FilmRegion.BRIM`): it counts as enlarged throughout, and a zoom that comes or goes costs nothing.
- **Flicker on the path with a coarse film (found and measured on 26 December 2026):** while the path is on and a Dolby Vision stream is
  960 by 540, the projector shows the film's pictures with two brightnesses in turn, panel frame by panel frame (one point read 440, 65, 440, ...).
  It is there however and whenever the path came on, also in the projector's own mode Game; it ends 0.3 s after the path goes off, and the second
  the stream leaves that size. 1280 by 720, 2560 by 1440 and 3840 by 2160 were steady (1920 by 1080 was not seen on the path). Disney+ begins every
  film at 960 by 540 and leaves it after 10 to 22 s, straight to 3840 by 2160 or by way of 2560 by 1440 or 1920 by 1080, 6 to 9 s apart. Netflix
  began at 3840 by 2160. The light meter shows it: read one point every frame and count "dropouts", jumps of 35 % or more that are back within
  four readings. Per 100 readings: 5 to 12 while it flickers, 0 to 1 without (up to 3 in five seconds of fast cutting). It is not the laser: a
  point of the app's own panel over the film kept its own share steady.
- **So the path waits for a fine stream (`service/DolbyGate.kt`):** a Dolby Vision film keeps its bars and the usual path until its stream has
  settled: 2 s after it reached 3840 by 2160, or 11 s after its last step at any other size from 1280 by 720. The bars are measured meanwhile.
  Then one change, covered by a loading ring that fades in and out (`hud/Curtain.kt`, 1.8 s in all): the helper (`helper/PathSwitch.kt`) orders
  the path, enlarges the film the moment the projector's log says that the film is on it, and answers when the picture has stayed for 0.15 s. The
  film is never enlarged on the usual path. Measured in 8 starts in Disney+: one ring each, one dark moment of 0.45 to 0.55 s wholly under it,
  15.9 to 25.1 s after the first picture (3.1 to 4.8 s after the last step), 0.0 to 0.6 dropouts per 100 before and after.
  Not at the first step: at every later step the chip shows the film whole again, and on the path no dark moment hides that.
  A film that turns coarse again on the path, or loses the path, goes back the same way, covered: zoom off, then the path (measured once, forced:
  seen 1 s after it began, covered 2 s later once the film had played for 3 s). A film that never gets fine keeps its bars. A path that is
  refused is asked for again after 15 s, three times at most. Nothing is changed within 3 s of a button or of the start of playing: a pause may follow.
  The order for the path must not wait behind a measurement of the bars (same connection): the measurement gives way, and none is made
  while the ring is up, which the light meter would take for the film.
- **A film that goes straight to the chip (Netflix)** has its layer one or two seconds before its first picture. `helper/EarlyPath.kt` asks for
  its path blindly, 30 ms after the layer's link is complete (`[createDispLink] out` in the log; an order 7 ms after the layer began went to the
  film before, whose link the service still held). The path and the hair then fall into the projector's own dark start, and no ring is needed
  (3 of 3 starts on 25 December; not measured again with this version). A film whose layer is an ordinary one (`deferConfigDispLink` in the log:
  Disney+) or that is announced coarse (`timing change: 960*540`, logged before the layer) is left alone at its start. Should a film turn out
  coarse after the order and before its first picture, the order is taken back in the dark.
- **The projector's log tells the truth sooner than its service** (`helper/StreamLog.kt`): the decoder `c2.mtk.dvhe...`, the layer, `doConfig -
  MODE_MEMC` or `MODE_NONMEMC` (the path a film was really set up on), `[setMute]` (dark, shown again) and `timing change: W*H`. Lines are lost
  now and then when the projector writes many at once (2 of 22 starts lacked those of a film's first second). So nothing hangs on one line:
  without the word of the log about a path that was ordered, the service is believed after half a second.
- **The picture menu over a film** (`PictureActivity`) leaves the film running, and the region too. The full settings page ends Disney+'s stream.
  `service/Away.kt` leaves the zoom alone meanwhile. Measured in both apps: two mode changes through the open menu, no change of the
  region and no dark moment. (The mode itself was set by call 36 with the menu open, not by pressing its buttons.)
- **The end:** 1.5 s after the film has ended the hold is given back, which also ends the path, and it is taken anew for the next film. Leaving the app gives it
  back for good. A mark file lets the next helper do it, should this one be killed. An ordinary film after it ran on the usual path (measured).
- A hair at the top and bottom as well moved the lower bar by half a percent, and the bars were no longer found.
- **Price (log):** motion smoothing and noise reduction rest while it is on. A film in Disney+ had no pause over 75 ms in 30 s.
- **Smooth or without the shade, not both (measured on 26 December 2026):** with one point read about every 25 ms, neighbouring readings
  were equal in 43 % of the moments with motion on the fast path (24 pictures a second, each shown two or three times) and in 8 % on the usual one,
  where the projector adds pictures of its own. HDR10 has no shade and stays on the usual path: 39 % with its motion level at 0, 9 % at 4 (call 53
  sets the level, 54 reads it, for the picture mode that is on). On the fast path neither the level nor `MJC_Effect` through IPq 92 brings the added
  pictures back. IPq 76 `setMode` with low latency on the usual path is refused, but for the moment in which the path changes; taken then, the film
  was smooth and the shade stayed. So the viewer chooses, in the panel's row "Dolby Vision zoom" (`PanelRow.DOLBY`, the setting `evenDolby`).
  Chosen during a film, the change goes through `DolbyGate`, both ways.
- **Never change path or mode while a film is paused, or just before a pause:** the frozen picture then jumps between two pictures, seen as
  heavy flicker (one point between 195 and 382). Playing on for a few seconds ends it. Pausing later, with the path on, was steady.
- Off with "No shade in Dolby Vision films" in the zoom settings: such a film is then enlarged like any other, on the usual path. The calls are in
  `helper/FastPath.kt`. It refuses the path for any film below 1280 by 720.
- **How to measure a start:** read one point of the picture through the helper (`SPOTS` with the same point a dozen times, twice a second) while the
  film starts, and count the dropouts as above. Two programs must never ask the light meter at once: the maker's service then gives an empty answer,
  and the app takes that for "cannot measure". Through the helper the readings queue with the app's own.
- **Second way, the viewer's choice** ([Picture type](#picture-type-dolby-vision-hdr10-or-sdr)): Android can hide Dolby Vision from the apps (`DisplayManagerGlobal.setUserDisabledHdrTypes`, kind 1). Then Disney+
  sent 4K HDR10+ and Netflix 4K HDR10, and no shade was seen. Measured again on 25 December 2026: one start in each app,
  Disney+ sharpening twice, and in Netflix four mode changes with the menu open. Only the projector's own dark start was there, and the region stayed.
- **What does not spare the dark moment (tried):** each new film layer starts as `MODE_MEMC`, also when the path was left
  on after the film before it, and also with motion smoothing off (53).
- Tried without success: motion smoothing off (53), `setAutoLowLatencyMode`, the look alone through IPq 92 (sent in the wrong form). Read, and ruled out:
  cropping in the output stage with `IDispLink.setWinToRender`; the crop it prints never reaches the chip.
- Do not ask `Look.ZOOMED` whether a film is enlarged by the video chip: the screen looks CLEAN then.
- Calls 10 and 11 set and read the laser's light, 36 and 37 the picture mode (Dolby Vision: 0 Bright, 1 Dark, 2 Custom, 4 Game), 512 and 513 the
  screen size (2 is 100, 4 is 120), 515 and 516 the screen type (2 Daylight, 0 Cinema; needs a restart). The app only reads 37 of these.

## Picture type: Dolby Vision, HDR10 or SDR

A small box at the right of the screen while the first page of the projector's picture menu is open. **Not tried on the projector yet**; the box
and the switch are tested on emulators, where the menu is only pretended.

- **Why beside the menu and not in it:** the menu is part of the maker's settings app (`com.android.tv.settings`). Its pages come from files inside
  that app, and it runs as the system. No way in for other apps was found (read in the app's file).
- **The menu (read):** a window of the system dialog type at the left, 418 dp wide, that the activity `PictureActivity` opens before it closes itself. So no
  activity tells of it. `sense/PictureMenu.kt` finds the window by its heading, compared with the settings app's own text `picture_settings_title`.
  The first page has no row that uses the right button, so Right steps into the box, and Left or Back leads out.
- **The switch:** `helper/KindSwitch.kt` sets the kinds of HDR that Android does not tell the apps about: `setUserDisabledHdrTypes` and
  `setAreUserDisabledHdrTypesAllowed(false)`. HDR10 leaves out Dolby Vision (1); SDR leaves out 1 to 4. It holds for every app and over a restart.
  The projector's menu then shows the modes for the kind of film that comes.
- **When:** never under a film. The choice waits until neither a video app nor a film is on screen; then video apps in the background are ended,
  because an app asks what the screen can do when it starts. With a second OK the viewer has the app on screen ended and opened again at once.
- **The way back:** what the setting was is noted in a file before the first change. "Dolby Vision", the main switch, switching the service off, and
  removing the app (within about 10 s, by the helper) put exactly that back. If the app is removed while no helper runs:
  `adb shell settings put global are_user_disabled_hdr_formats_allowed 1`, then restart.
- **To be measured:** what each app sends for SDR, and in what size. Nothing here can promise 4K: that is the app's choice for each title.

## Open questions

- Does another firmware keep the numbers? They belong to version 1.0 of the interface, so they should
  stay as long as that version does. Not proven.
- What the fifth number of call 259 means.
- Whether the bars of Dolby Vision and HDR films are always exactly 0. The search allows for bars up to
  a brightness of 8 (`GREYEST` in `core/EdgeFinder.kt`), tested only with simulated pictures.
- Whether a glide in Netflix is as smooth as elsewhere. The film was seen to zoom there, but the steps
  were timed only in YouTube, Prime Video, Disney+ and ZEE5.
- Why a point is sometimes answered with an empty text.
- Whether a normal app without the helper could reach the two services. Not tried.
