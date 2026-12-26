# Architecture

This file describes the whole app: its parts, its processes, how they talk to each other, and what
happens from the start of a film to its end. Read it first. The reasons behind the design are in
[decisions.md](decisions.md).

| You want to know | Read |
|---|---|
| Why it was built this way | [decisions.md](decisions.md) |
| How the black bars are found | [bar-detection.md](bar-detection.md) |
| What the Hisense projector offers and how to call it | [hisense-projector.md](hisense-projector.md) |
| What to expect on other makes | [other-devices.md](other-devices.md) |
| What decides the picture quality | [streaming-quality.md](streaming-quality.md) |
| How to build, test and debug | [development.md](development.md) |
| How it came about, mistakes included | [timeline.md](timeline.md) |

**What the statements rest on.** Everything here was read in the code as it was on 25 December 2026,
unless it says otherwise. "Measured" means it was seen on a real or emulated device. The app has run on
one real device, a Hisense laser projector that calls itself `SmartLaser 4K` (Android TV 12), and on
two emulators (Android TV 12 and Android 17). The emulators have no such video chip.

## Words used here

| Word | Meaning |
|---|---|
| Film | Any video that an app plays: a film, a series, a music video |
| Bars | The black areas above and below, or left and right of the picture |
| Compositor | Android's SurfaceFlinger. It puts the windows of all apps together into one picture |
| Layer | One window or video surface, as the compositor sees it |
| Tunneled video | A film that goes from the decoder straight to the video chip. The compositor lists it as a `SIDEBAND` layer, but never has its pixels |
| Video chip | The part of the projector that puts the film on the panel |
| Helper | A small process of this app that runs with the rights of the ADB shell (user ID 2000) |
| Zoom method | One of four ways to enlarge. In the code: "engine" |
| Panel | The small menu over the film, opened by holding Back. The physical display panel is called "display panel" here |

## The idea in five sentences

1. An accessibility service sees which app is in front and whether a film plays.
2. It finds out where the picture ends and the bars begin.
3. It works out the zoom that makes the picture fill the screen, from the centre.
4. A helper process carries the zoom out, because a normal app may not do that.
5. When the film ends, or when anything goes wrong, the normal picture comes back.

## Processes

```mermaid
flowchart LR
    subgraph app["App process (normal app rights)"]
        svc["FrameXService<br/>accessibility service"]
        ctl["ZoomController<br/>decides"]
        eng["EngineManager<br/>picks the zoom method"]
        cli["HelperClient<br/>two connections"]
        adbc["AdbStarter<br/>own ADB client"]
        ui["MainActivity<br/>settings pages"]
    end
    subgraph shell["Helper (user ID 2000)"]
        sup["Supervisor<br/>Main daemon"]
        wrk["Worker<br/>Main worker"]
    end
    subgraph sys["System"]
        sf["Compositor and<br/>window service"]
        chip["Maker's video services<br/>(Hisense only)"]
        adbd["Debug bridge<br/>adbd"]
    end
    svc --> ctl --> eng --> cli
    ui -. "status, settings" .- svc
    cli -- "127.0.0.1, text lines" --> wrk
    adbc -- "ADB over 127.0.0.1" --> adbd
    adbd -- "starts" --> sup
    sup -- "starts, watches" --> wrk
    wrk -- "display projection" --> sf
    wrk -- "part of the film to show,<br/>brightness of single points" --> chip
    wrk -. "broadcast with port and token" .-> cli
```

| Process | Name in the process list | Task |
|---|---|---|
| App | `com.isa.framextv` | Accessibility service, all decisions, panel, settings pages |
| Helper supervisor | `app_process / com.isa.framextv.helper.Main daemon` | Starts the worker and starts it again when it dies. Does not touch the network. Touches the display only as a last resort, when it gives up |
| Helper worker | `app_process / com.isa.framextv.helper.Main worker 47611` | Holds the zoom, listens on the loopback address, talks to the video chip |

### Why the helper is needed

A normal app may not do any of these things. The ADB shell user may:

| Task | What it needs | Class |
|---|---|---|
| Change how the whole screen is mapped onto the display panel | `ACCESS_SURFACE_FLINGER` and hidden Android classes | `helper/DisplayHack.kt`, `helper/Projector.kt` |
| Tell the video chip which part of a film to show | The maker's HIDL service, which answers the shell user | `helper/VideoZoom.kt` |
| Measure the brightness of a point of the projected picture | The maker's AIDL service, which answers the shell user | `helper/SpotMeter.kt` |
| Press a remote button for an app | `INJECT_EVENTS` | `helper/KeyInjector.kt` |
| Give the app its special permissions | `pm grant` and similar shell commands | `helper/Exec.kt` |

No root is used. The helper's code is in the same APK as the app. It is started with
`app_process`, Android's own launcher for Java programs, and `CLASSPATH` points at the installed APK.
Hidden Android classes can be used there by reflection, because Android's block on them applies to app
processes, not to programs started from the shell.

## Packages

All under `app/src/main/java/com/isa/framextv/`. No third-party library is used; the only
dependency is JUnit, for the tests.

| Package | Task | Files to start with |
|---|---|---|
| `service` | The accessibility service, all rules for when to zoom, remote buttons | `FrameXService.kt`, `ZoomController.kt`, `Detection.kt`, `KeyFlow.kt` |
| `core` | Rules and sums without Android: zoom, profiles, bar finders, picture quality | `ZoomMath.kt`, `EdgeFinder.kt`, `BarDetector.kt`, `AutoPilot.kt`, `FilmQuality.kt` |
| `engine` | The four zoom methods and the app's side of the link to the helper | `EngineManager.kt`, `EngineConductor.kt`, `EngineRules.kt`, `HelperChannel.kt` |
| `helper` | Everything that runs as the shell user | `Main.kt`, `Supervisor.kt`, `Daemon.kt`, `VideoZoom.kt`, `Protocol.kt` |
| `sense` | Looks at the system: playback, layers, windows, screenshots | `PlaybackSensor.kt`, `LayerProbe.kt`, `SurfaceFinder.kt`, `FrameSampler.kt` |
| `adb` | The app's own ADB client, which starts the helper | `StartFlow.kt`, `StartRunner.kt`, `AdbConnection.kt`, `WirelessSwitch.kt` |
| `boot` | Brings the service and the helper back after a restart | `BootReceiver.kt`, `ServiceKeeper.kt` |
| `hud` | What is drawn over a film: the panel and the short note | `QuickPanel.kt`, `PanelLogic.kt`, `PanelCard.kt`, `StatusPill.kt`, `Overlay.kt` |
| `ui` | The app's own pages and a test film with bars | `Screen.kt`, `SetupPage.kt`, `TestPatternActivity.kt` |
| `data` | Settings and remembered choices | `Settings.kt`, `ProfileStore.kt` |

`ZoomController` gathers inputs, keeps the timers and passes results on. The rules themselves are in
small classes without Android in them (`WatchTracker`, `Detection`, `ProfileKeeper`, `MethodRule`,
`SameStream` and others), so they are tested on a computer.

### What Android lets the app do

| Right | How it gets it | What for |
|---|---|---|
| Accessibility service | `tools/install.sh`, the app's Status or Set up page, or Android's settings | Window events, remote buttons, overlays, magnifier, screenshots |
| `WRITE_SECURE_SETTINGS` | `pm grant` over ADB | Switch its own service back on, switch wireless debugging on |
| `DUMP` | `pm grant` over ADB | Read the compositor's layer table. No pixels are in it |
| Notification listener | `cmd notification allow_listener` over ADB | Read media sessions: title, playing, paused. It does nothing with notifications |
| `INTERNET` | Manifest | Sockets on the device itself, and listening for the wireless debugging port |
| `WAKE_LOCK` | Manifest | Android asks for it before Wi-Fi may be kept at full speed. The app does not keep the projector awake |

The four shell commands behind this are `Protocol.SETUP_COMMANDS`. The fourth one sets
`adb_allowed_connection_time` to 0, so that Android does not forget the app's ADB key after a week
without use. `tools/uninstall.sh` leaves that setting as it is and says how to undo it.

## How the helper is started

There are two ways. Both run the same command (`Protocol.launchCommand`):

```sh
trap '' HUP; CLASSPATH='<path of the APK>' setsid nohup app_process / \
  com.isa.framextv.helper.Main daemon </dev/null >/dev/null 2>&1 & sleep 1
```

`trap '' HUP` and `sleep 1` matter. Android sends a hang-up signal to everything a shell started as soon
as the shell ends. On a busy device this can come before `setsid` has moved the helper out of
reach. Measured on the emulators under load: 8 of 40 launches were lost on one of them without the
`trap`, 1 of 40 on the other, none with it.

### 1. From a computer

`tools/install.sh <address:5555>` installs the APK, runs the setup commands, switches the
accessibility service on and starts the helper. `tools/start-helper.sh` only starts the helper.

### 2. From the app itself

The app has its own ADB client (`adb/`). It connects to the projector's debug bridge over
`127.0.0.1`, the way a computer would over the network.

1. **Is the helper there already?** Then there is nothing to start. One exception: a computer started it, Android does not
   know the app's key yet, and somebody is watching. Then the app goes on, only to get its key allowed.
2. **Find the bridge.** First TCP port 5555. If nothing listens there and Android is 11 or later:
   wireless debugging, whose port changes and is found through its announcement on the network (mDNS).
3. **Prove who the app is** with its own RSA key (`files/adbkey` in the app's private storage).
   The first time, Android asks on the screen "Allow USB debugging?". This is only possible on
   port 5555, and only while somebody is watching (a start from the Set up page).
4. **Run the setup commands and the launch command**, then wait up to 20 seconds for the helper.
5. **If Android had to ask:** check whether "Always allow" was ticked, by knocking once more. If it
   was not, the page says so, because the app could not start the helper after the next restart.

The classic way over port 5555 and the encrypted way (TLS) were both tried against the real debug bridge of an
emulator. On the projector the app's key was allowed once, and the helper came back by itself after a
restart.

### After a restart

```mermaid
flowchart TD
    boot["Projector starts"] --> a["Android connects the<br/>accessibility service"]
    boot --> b["BootReceiver:<br/>BOOT_COMPLETED"]
    boot --> c["MediaListenerService<br/>is connected"]
    b --> keep["ServiceKeeper: is the service missing<br/>from Android's list although it is wanted?<br/>Then put it back"]
    c --> keep
    b --> start["AdbStarter.ensure"]
    a -- "after 4 s without a helper,<br/>then every 30 s" --> start
    start --> gate{"Key allowed before,<br/>no start running,<br/>last try long enough ago?"}
    gate -- yes --> run["Start through 127.0.0.1"]
    gate -- no --> wait["Nothing. Asked again later"]
    run --> ann["Helper announces itself,<br/>app connects"]
```

- After failures the app waits longer each time before it tries again: 30 s, 30 s, 1 min, 2 min, up to
  10 min (`RetryGate`).
- The setting "Start the helper after a restart" switches the automatic start off. If the helper was
  linked since the service started and is then lost, the app starts it again whatever the setting says.
- `ServiceKeeper` leaves a service off that somebody switched off, or that was stopped with "Force stop".
  It compares Android's count of restarts to tell the two cases from a projector that dropped the service.
- With nobody watching, the app switches wireless debugging on only on Wi-Fi, and only once.
  Android may answer with a question on the screen, and that must not come in the middle of a film.

Measured on 25 December 2026: the projector was switched off and on. The first look came about four
minutes later. By their running times, the app's process and both helper processes had started within
seconds of each other, right after the restart, without the computer. The video chip and the light meter were found.

## The line protocol between app and helper

The contract is in `helper/Protocol.kt`; the parser is `Command.parse` in `helper/Wire.kt`.

- TCP on `127.0.0.1`, port 47611. If another app has that port, the helper takes a free one.
- Text lines in UTF-8, one command per line, one answer per command. Lines have at most 512 bytes.
- An answer starts with `OK` or `ERR`. `ERR` is followed by the reason.

| Command | Answer | Meaning |
|---|---|---|
| `HELLO <token>` | `OK <version> sdk=<n> uid=<n>` | Must be the first line. A wrong token gets `ERR bad token` and the connection is closed |
| `WHO` | `OK` | As the first line, instead of `HELLO`: "announce yourself again". Then the connection is closed |
| `INFO` | `OK logical=WxH physical=WxH rotation=R display=0\|1 video=0\|1 smaller=0\|1 spots=0\|1` | What the helper found. `video=1`: the chip can zoom a film. `smaller=1`: it can also show it smaller than the screen. `spots=1`: brightness can be measured |
| `SET <crop\|oversize\|video> <sx> <sy> <cx> <cy> [ms [size]]` | `OK` | Zoom: scale on each axis (1 to 4), the point that goes to the middle (0 to 1), and how long the glide takes (at most 2,000 ms). `size` (0.5 to 1, only for `video`) is the share of the screen the film is shown on. A glide goes on after the answer |
| `RESET [ms]` | `OK` | No zoom |
| `PING` | `OK` | "The zoom is still wanted." Also puts a zoom back that the system dropped |
| `FILM` | `OK film=0\|1 lost=<n>`, with a film also `size=WxH fps=<n> hdr=<kind>`, and for Dolby Vision `fast=<0\|1>` | Does a film run through the video chip? How often did its zoom have to be put back? What kind of picture is it? `hdr` is `sdr`, `hdr`, `hdr10plus` or `dolby`. Unknown facts are left out |
| `PATH FAST [<sx> <sy> <cx> <cy> [size]]`, `PATH USUAL` | `OK` | The projector's fast picture path on or off, only while a Dolby Vision film runs, and never on for a film below 1280 by 720. With the four numbers of a zoom the helper enlarges the film itself the moment the path is on. The answer comes when the picture is back to stay (about half a second). See [hisense-projector.md](hisense-projector.md#dolby-vision-a-shade-where-the-bars-were) |
| `PATH NEWS <0\|1>` | `OK opening=<0\|1>` | Whether a Dolby Vision film is opening just now. The answer waits until that is other than the number given, at most 8 s. It has a connection to itself. |
| `KIND` | `OK kind=<dolby\|hdr10\|sdr\|other>` | Which kind of picture the apps are asked for. See [hisense-projector.md](hisense-projector.md#picture-type-dolby-vision-hdr10-or-sdr) |
| `KIND <DOLBY\|HDR10\|SDR> [package]` | `OK` | Ask for that kind, and end the known video app named, so that it notices |
| `PATH WATCH <0\|1>` | `OK` | 1: the helper follows the projector's log, holds the choice of the path, and turns the path on by itself at the start of a film that goes straight to the chip. 0, or the end of the connection: not for the next film; the one that runs keeps what it has |
| `SPOTS x,y x,y ...` | `OK b b ...` | Brightness (0 to 255) of up to 40 points. `x` and `y` are ten-thousandths of the screen |
| `KEY <code>` | `OK` | Press a remote button for the app in front |
| `SH <task>` | `OK [text]` | One of three fixed tasks: `setup`, `grant-secure-settings`, `media`. No text from the app ever reaches a shell |
| `QUIT` | `OK` | Take the zoom off, then stop |

The app uses `HELLO`, `WHO`, `INFO`, `SET`, `RESET`, `PING`, `FILM`, `SPOTS`, `KEY` and `SH setup`.
`QUIT`, `SH media` and `SH grant-secure-settings` are not sent by the app today. They can be sent by hand
with the debug command `helper` (see [development.md](development.md)).

`Main` also has one-shot commands that need no running helper: `info`, `crop`, `oversize`, `stretch`,
`video`, `reset`, `stop`, `media` and `setup`. The scripts in `tools/` use them. A one-shot zoom stays
until `reset`: nothing watches over it.

### Two connections

`HelperClient` keeps two connections. `SPOTS`, `KEY` and `SH` can take long, so they have a connection of their
own. A zoom or a heartbeat never waits behind them. On each connection one command is out at a
time. If an answer does not come in time (4 s for zoom commands, 15 s for the others), the
connection is closed, so that a late answer cannot be taken for the answer to the next command.

### The token

- The worker makes a new random token (128 bits) each time it starts.
- It sends port and token to the app in a broadcast that names the app's receiver. The receiver
  only accepts senders that hold the `DUMP` permission: the shell has it, ordinary apps do not.
- The app keeps both in its private storage. If the token turns out to be old, it sends `WHO`, and the helper
  broadcasts again, at most every two seconds.
- The helper listens on the loopback address only. Nothing outside the projector can reach it. Other apps
  on the projector can connect, but without the token they get no further than `WHO`. At most three
  connections may be waiting to show a token; the oldest is dropped, so a stranger cannot keep the app out.

## What guarantees that the normal picture comes back

This is the most important promise of the app. A zoom that is stuck would cut off menus and the home screen.

**While all is well**

- The app sends a `PING` every 2 seconds while a zoom is wanted (`Protocol.HEARTBEAT_MS`).
- The worker's *watchdog* looks once a second. If it holds a zoom and has heard nothing for 8 seconds
  (`WATCHDOG_MS`), it takes the zoom off.

**When something breaks**

| What happens | What brings the picture back | Checked how |
|---|---|---|
| The app crashes or hangs | The watchdog, after 8 to 9 seconds | Emulator scenario `crash` |
| The worker crashes or is killed | The supervisor starts a new one after 1 s (then 2 s, 5 s). A new worker first takes every zoom off. The app then sends its zoom again | Emulator scenario `crash` |
| An error in the worker, or its normal end | It takes the zoom off before it ends (error handler, shutdown hook, `finish`) | Read in code |
| The worker keeps crashing, 5 times in a minute | The supervisor gives up and takes the zoom off itself | Unit test |
| The supervisor is gone | The worker notices within a second, takes the zoom off and ends | Read in code |
| The app is updated or removed | The worker looks every 10 s whether its APK is still there. If not, it takes the zoom off and ends | Read in code; an update was tried on an emulator |
| A second helper is started | It stops the old one, found through the PID file, and starts from a clean picture | Unit test for the choice of processes; the rest read in code |
| The screen goes off (standby) | The app takes the zoom off at once | Emulator scenario `standby` |
| The app that played changes the display's resolution at the wrong moment | "No zoom" is written once more a second later (`Projector.confirmReset`) | Unit test |
| The maker's service hangs | Every question to it has a time limit (1.5 s for the zoom), so the watchdog and the end of the helper are never blocked | Unit test |

**The mark of an enlarged film.** The display zoom can always be undone by writing "no zoom". For a film in the
video chip that is only possible while a film is there. So the worker creates an empty file,
`/data/local/tmp/isa-framex-tv-video.zoomed`, before it enlarges a film, and deletes it once the
chip has confirmed that the film is whole. If the helper was killed in between, the next one sees
the mark and puts the film back. If no film runs at that moment, it keeps trying: ten times at one-second
steps, then every 10 seconds.

**The one gap.** The helper belongs to Android's debug bridge. When the bridge stops (USB debugging is
switched off, or `adb tcpip` restarts it), Android kills supervisor and worker at once. Neither can
take the zoom off. Then:

- The app does not zoom with Android's magnifier, because the two zooms might add up (`HelperHoldOff`).
- It keeps looking for the helper and starts a new one if it can. A new helper begins by taking the old zoom off.
- After 10 seconds the app's panel and Status page say that the picture may be stuck, and what to do.
- `tools/reset-zoom.sh` puts it right from a computer. So does switching the projector off and on: the display
  zoom is never stored anywhere. (That Android does not store it was read in Android's source.)

## The four zoom methods

| Name in the app | Key | How it works | What grows | Can stretch | Needs |
|---|---|---|---|---|---|
| Video chip | `video` | The maker's service is told which part of the film to show | Only the film. Menus and subtitles keep their size | Yes | Helper, a Hisense chip that answers, a film that runs through it |
| Display | `crop` | The compositor shows only the middle part of the screen on the whole display panel | Everything | Yes | Helper |
| Display (oversize) | `oversize` | The compositor draws the whole screen larger than the display panel | Everything | Yes | Helper |
| Magnifier | `magnify` | Android's screen magnifier, through the accessibility service | Everything | No | Nothing. May draw an orange frame (seen on the Android TV 12 emulator) |

On the tested projector, crop, oversize and the magnifier leave Netflix's film as it is, because that film is
tunneled. The chip refuses oversize for a film.

### Which one is used

`MethodRule.prefer` in `service/Detection.kt` answers this anew at every decision. A method that the viewer
chose under Zoom settings is final. For "Automatic" the first line that fits counts:

| Situation | Method |
|---|---|
| The video chip can be asked, and the film is tunneled | `video` |
| The chip can be asked, a film runs through it, and its layer fills the screen | `video` |
| The chip can be asked, a film runs through it, but its layer is smaller than the screen | `crop` |
| No such chip, and the film is tunneled | `oversize` |
| Bars were seen in screenshots, and screenshots are not known to show the whole frame under crop (nor known to fail under oversize) | `oversize` |
| Anything else | The first that is ready: `crop`, `oversize`, `magnify` |

Three facts feed this rule:

- **Tunneled or not, and where the layer is:** the compositor's layer table, read with `dumpsys SurfaceFlinger`
  (`LayerProbe`).
- **Runs through the chip:** the helper's answer to `FILM`, asked at the first look that comes 2.5 seconds or more after the
  last question. Looks are 1.2 seconds apart, so that makes about 3.6 seconds.
- **What screenshots show under a zoom:** learned on each device (`ShotCalibrator`), and learned again after a
  system update.

Why a smaller layer needs `crop`: the chip can only cut into the film. If the bars are empty screen *around* the film's
own window, the window itself has to grow. Apple TV was such a case on the tested projector, with a 2.2:1 film.
A tunneled film in a smaller window cannot be helped by either method. For that case the app does not zoom in "Auto"
(`MethodRule.canRemoveBars`).

If the chosen method is not ready, the next one in the order crop, oversize, magnify is used
(`EngineChoice.pick`). `EngineConductor` makes sure that two zooms never add up: the old method lets go
first, then the new one starts, without a glide.

### How a zoom is worked out

`ZoomMath.zoomFor` takes the picture's place on the screen and the viewer's preferences. For a 2.39:1 film on a
16:9 screen, the scale is 2.39 / 1.778 = 1.344. That cuts about 13 % off the left and off the right. Zooms under
1.03 are not shown at all: they are not worth the movement.

- **Fill by:** *Crop* scales both axes the same. *Stretch* scales only the short one. *Balanced* is in between.
- **Size:** 100 % fills the screen, for every film. It goes from 50 % to 200 % in steps of one percent. Below 100 % thin bars stay and
  more of the sides is seen, down to the size at which nothing is cut off (74 % for a 2.39:1 film; the last line of the panel then says "All of the film, nothing cut off"). Below that the film
  gets a smaller place in the middle of the screen, with black all around (`ZoomSpec.size`). Only the video chip can do that; the other
  methods stop at the film's own size. A film without bars has a size too, once it is known that it has none. Films without a choice of
  their own start with the size in the zoom settings (`Settings.defaultSize`).
- **Move picture:** moves the view up or down within the room there is.
- **Keep subtitles:** leaves room down to 95 % of the screen's height for subtitles in the lower bar. It has no effect
  with the video chip, because subtitles are not enlarged there.

### The glide

A film grows over 0.9 seconds. That is three times the setting "Glide" (300 ms by default); everything else, such as
the way back and changes in the panel, takes the plain 300 ms. Two things happen at once, without a glide: every zoom goes off when the
screen goes off, and the video chip's zoom goes off when another app comes to the front.

With the video chip, the helper sends a new size every 16 ms, along the curve
`cubic-bezier(.22, .61, .36, 1)`: quick at first, soft at the end (`SoftLanding`). Measured on the projector:
50 to 54 steps in 0.9 s in five of six glides, with no stall of a 4K film over 0.1 s (details in
[development.md](development.md#the-glide)). The two display methods use another soft curve
(smoothstep). The magnifier uses Android's own animation, which takes half a second.

A new command takes over from where the film is at that moment. On every fourth step the helper asks the chip where the
film is, to notice a stream that began anew on the way.

### Keeping the zoom in place

The system shows a film whole again whenever its stream begins anew, for example when it gets sharper. So the worker looks
at an enlarged film every 200 ms during the first two minutes after the zoom came on or was put back, and
every second after that. A lost zoom is put back at once, without a glide. Seen on the projector: put back about 0.15 s
after the change.

For the display methods, every `PING` writes the zoom again.

## The life of a film

```mermaid
sequenceDiagram
    participant V as Viewer
    participant A as Streaming app
    participant C as ZoomController
    participant H as Helper worker
    participant P as Maker's video services
    V->>A: starts a film
    A-->>C: media session or sound says playing
    C->>C: new film, so forget old measurements and wait for a look without zoom
    C->>C: read the layer table (where is the film, is it tunneled)
    C->>H: FILM
    H-->>C: OK film=1 lost=0 size=3840x2160 fps=24
    loop until the edges are certain
        C->>H: SPOTS with a few points
        H->>P: brightness of each point
        H-->>C: OK 0 0 0 87 91
    end
    C->>C: picture found, zoom is 1.344
    C->>H: SET video 1.3440 1.3440 0.5000 0.5000 900
    H->>P: larger and larger, every 16 ms for 0.9 s
    loop while the zoom is wanted
        C->>H: PING every 2 s
        H->>P: is the film still enlarged? If not, put it back
        C->>H: SPOTS now and then (are bars left?)
    end
    V->>A: leaves the film
    A-->>C: another window, or playback stopped
    C->>H: RESET 300, or RESET 0 when another app is in front
    H->>P: back to the whole film
```

### 1. Noticing it

A film counts as being watched when all of this is true (`WatchTracker`, `VideoAppRule`, `PlayingRule`):

- The app in front may be zoomed: it is on the list in `core/VideoApps.kt`, has a media session, or the viewer has made a
  choice for it. The home screen, system screens and this app's own pages are never zoomed.
- It plays. Its media session says so. An app without a session counts as playing while sound comes out, unless another app
  says that the sound is its own.
- The zoom is switched on, and the screen is on.

### 2. Measuring

For a new film, everything measured before is forgotten, and no zoom comes on until the layer table was read
without a zoom on (at most 4 seconds, `Remeasure`). This way a small preview in a menu is not taken for a film.

Then the app finds the edges of the picture. There are three sources, in this order (`PictureRule`):

1. **Measured:** brightness of single points, on projectors that can do that.
2. **Pixels:** screenshots, on devices without such a light meter. Not used while the light meter works.
3. **Geometry:** a video window that is smaller than the screen. This needs no pixels.

How this works, and why it takes 3 to 15 seconds after some starts, is in [bar-detection.md](bar-detection.md).

### 3. Deciding

`ZoomController.decide` runs after every event and every 2 seconds. `AutoPilot` then says "zoom" or "rest". It rests:

- during the first 1.2 seconds of playback,
- while the viewer compares with the original in the panel,
- for 5 seconds after a button press, but only when the whole screen is enlarged (this is called *peek*: menus are whole
  while they are used).

With the video chip there is no peek, and the zoom stays on while the film is paused, because no menu is cut off.

### 4. While it plays

- **The same film gets sharper.** The zoom drops for a moment and is put back. If the film has no title, the app has to find out
  whether it is the next film. It looks at the identity of the video layer. The same layer and shape: the zoom stays
  (`SameStream`). Any doubt: the bars are checked again, at most twice in a row without news, then again after five minutes at the earliest.
- **The next film.** With a title this is clear. Without one, a new layer, a restart of the sound or of playback says so.
- **Bars that are left** although the film is enlarged are looked for every 5 seconds or more rarely. Three finds in a row, and an
  edge that can be proven, are needed before the film is measured again.
- **Known limit:** when a film opens from a wide shape to the full screen *while it is enlarged*, the app does not notice it on
  the projector. Top and bottom stay cut until the next film. Zoom "Off" in the panel helps.

### 5. The end

The zoom comes off when the viewer leaves the app, when playback stops, when the video layer is gone (the app shows its
menus), when another title starts, when the screen goes off, or when the zoom is switched off. With the methods that enlarge the whole
screen, also on a pause (can be switched off) and on a button press.

## Choices: per film, per app, per visit

A *profile* is what the viewer wants: a choice (Off, Auto or a fixed shape such as 2.39:1) and the preferences
(fill by, size, move, keep subtitles). New films start with the defaults from the settings, normally Auto.

| Remember | Key | What it applies to |
|---|---|---|
| This film | `title` | The film with this title in this app. The default. At most 400 films are kept; the oldest go first |
| This app | `app` | Everything in the app that has no choice of its own |
| Not at all | `none` | This visit to the app |

- A choice for the film wins over one for the app.
- **Films without a title.** Some apps do not tell what they play; on the projector, Netflix and Prime Video give no title. A choice for "this film" then lasts for the
  visit: until the viewer goes to another app, or until nothing has been on for 10 minutes (`ProfileKeeper`). System
  screens on top, such as the volume, do not end a visit. The panel says when a choice will not be kept.
- **The last shape picked in each app** is kept apart from that, for the on/off button.
- Everything is in the app's private storage, in `SharedPreferences`. "Saved films" in the app lists it and can delete it.
- The measured edges are kept in memory only, for up to 60 films and apps. The next time they are just a first guess that is checked.

## The panel, the note and the remote button

**Panel** (`hud/QuickPanel.kt`). Hold Back to open it. It is an accessibility overlay that never takes the focus, so the film
goes on. The service passes the remote's buttons to it.

- At the top: title and app, and a small drawing of the screen with the film on it, made from the zoom that is on. What is cut off
  hangs over its edge, bars show as gaps. Beside it: zoom or bars found, and the picture quality.
- Size and Move picture have a scale with a mark at the untouched value, Keep subtitles has a switch. Rows that OK works show an "OK" key.
- Rows: Zoom, Size, Fill by, Move picture, Keep subtitles, Remember, Picture settings, Compare, Reset to default, Open ISA FrameX TV.
- "Picture settings" opens a second page: Picture type (Dolby Vision or HDR10), Colour, Contrast, Sharpness, Laser light. These are the projector's own
  settings of the picture mode that is on (`TUNE`, calls 45, 41, 47 and 10; the reading call is the next number). Back returns to the first page.
- "Reset to default" forgets what was changed for this film and its app. What the zoom settings say for new films stays.
- Up and down choose a row, left and right change it, Back closes it. After 15 seconds without a button it closes by itself.
- While it is open, a choice is shown at once, also in a paused film.
- When the whole screen is enlarged, the panel would be too. So it is drawn smaller by the same factor and follows the glide.

**Note** (`hud/StatusPill.kt`). A short line such as "2.39:1 · 134%" when a zoom is new for a film. Where the bars cannot be
found, it says once per film how to open the panel.

**Buttons** (`KeyFlow`, `GestureMachine`). A button can be pressed once, held for at least 450 ms, or pressed twice within 350 ms.

- The default is *hold Back* for the panel. A second button for on and off is optional. Arrows and OK cannot be used.
- A held button has to be kept from the app in front until it is clear what was meant. If it was a short press after all, the app presses it again:
  Back and Home through Android, others through the helper's `KEY`.
- A button event that arrives 400 ms late or more is let through, because after 500 ms Android gives it to the app anyway.

## Settings

Stored in `SharedPreferences` "settings" (`data/Settings.kt`). The service reacts to a change at once.

| Setting in the app | Key | Default | Choices |
|---|---|---|---|
| Zoom | `enabled` | on | on, off |
| Find black bars by itself | `autoDetect` | on | on, off. Off: new films start with "Off" |
| Zoom method | `engine` | `auto` | `auto`, `crop`, `oversize`, `video`, `magnify` |
| Show menus whole while buttons are pressed | `peek` | on | on, off |
| Zoom again after | `peekMs` | 5 s | 2, 3, 5, 8, 12 s |
| Wait before zooming | `settleMs` | 1.2 s | 0.5, 1.2, 2, 4 s |
| Glide | `glideMs` | 300 ms | 0, 150, 300, 600 ms. A film grows three times slower |
| Take the zoom off while paused | `unzoomWhenPaused` | on | on, off. No effect with the video chip |
| Show a note when the zoom changes | `showPill` | on | on, off |
| Fill by (new films) | `defaultShape` | `crop` | `crop`, `balanced`, `stretch` |
| Keep subtitles (new films) | `defaultKeepSubtitles` | off | on, off |
| Remember choices for | `defaultRemember` | `title` | `title`, `app`, `none` |
| Start the helper after a restart | `startHelperAtBoot` | on | on, off |
| Button for the panel | `hotkey` | hold Back | see above |
| Button for on and off | `toggleKey` | none | see above |

What the app has learned about the device is kept in the same place: `x.shotsWhole.<method>` (what screenshots show under a zoom),
`t.shotsWhole.build` (for which system version that is true) and `t.lastShape.<app>` (the shape last picked there). So are
`x.service_wanted` and `t.service_boot`, by which `ServiceKeeper` knows whether to bring the service back.

`ProfileStore` can also hold a zoom method for one app. The controller reads it, but no page of the app sets it yet.

## The quality line

The panel and the Status page show, for example, "4K Dolby Vision · 24 fps · 18 Mbit/s". It is only information. It never changes
the zoom, and the app cannot make a film better (see [streaming-quality.md](streaming-quality.md)).

| Part | Source |
|---|---|
| Size, frames per second, HDR kind | The helper's answer to `FILM`, from the maker's service. "Dolby Vision" is only said when two of its calls agree |
| Mbit/s | Android's count of received bytes for the *whole device*, over the last 30 seconds. Shown after at least 10 seconds |
| "This is what the app gives for this title or connection" | Shown when the picture has been below 4K for a minute without getting better (`QualityWatch`) |

On a device without the Hisense service there is no quality line, because nothing tells the size.

While a film plays, the app also holds a Wi-Fi lock that switches off the radio's power saving (`WifiHold`). Its effect was not
measured by itself.

## Timers at a glance

| What | How often | Where |
|---|---|---|
| Decision without an event | 2 s | `ZoomController.TICK_MS` |
| Look at the screen while a film plays | 1.2 s | `LOOK_MS` |
| Read the layer table | 6 s, from Android 14 on 2 s. Sooner after an event, more rarely when nothing changes | `ProbePacer` |
| `FILM` | At a look, 2.5 s or more after the last one: about 3.6 s | `CHIP_EVERY_MS` |
| `PING` | 2 s | `Protocol.HEARTBEAT_MS` |
| Watchdog looks / fires | 1 s / after 8 s of silence | `Daemon`, `Protocol.WATCHDOG_MS` |
| Worker looks at an enlarged film | 200 ms for two minutes, then 1 s | `VideoZoom.paceMs` |
| App tries to reach a lost helper | after 0.5 s, then every 15 s | `EngineConductor` |
| App tries to start a lost helper | after 6 s, then every 30 s, slowed down by `RetryGate` | `FrameXService` |

## Files on the device

| Path | Content |
|---|---|
| `/data/local/tmp/isa-framex-tv-helper.pid` | Process IDs of supervisor and worker |
| `/data/local/tmp/isa-framex-tv-video.zoomed` | The mark: a film may still be enlarged |
| App's private storage | Settings, profiles, port and token of the helper, the ADB key |
| App's folder on shared storage | Only what debug commands write: `state.txt`, `layers.txt`, pictures of the screen |
