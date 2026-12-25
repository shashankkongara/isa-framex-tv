# ISA FrameX TV

Removes the black bars from films in streaming apps on an Android TV projector. It measures the bars
of each video anew and enlarges the picture from its centre by just as much as that video needs. A
video without bars stays as it is.

On the tested Hisense projector the video chip enlarges only the film: menus and subtitles keep their
size. In apps that show the film in a smaller window (Apple TV), and on devices without that service,
the whole screen is enlarged; it goes back to normal when you pause, press a button or leave the film.

> **Tested on one device only: a Hisense laser projector, model `SmartLaser 4K`** (device
> `hengshan`, MediaTek MT5896, Android TV 12). The automatic zoom in Netflix, Prime Video, Disney+
> and other protected apps uses services that Hisense built into that projector. Other Hisense
> devices may have them too. On Sony, TCL and all other brands nothing has been tried: there the app
> falls back to general Android methods, which did not move Netflix's film on the tested projector.
> See [docs/other-devices.md](docs/other-devices.md).

On that projector it works by itself in Netflix, Prime Video, Disney+ with Hulu, Apple TV, YouTube,
Aha and ZEE5. It never records, copies or decrypts a film. It asks the video chip to show a part of
it larger, and measures the brightness of a few single points to find the bars.

## Setting it up (once, about ten minutes)

**1. On the projector: switch on debugging**

1. Open Settings > System > About.
2. Go down to "Android TV OS build" and press OK seven times, until it says you are a developer.
3. Go back to System > Developer options and switch on **USB debugging**.
4. Look up the projector's address: Settings > Network & Internet > your Wi-Fi. It looks like `192.168.1.50`.

**2. On the Mac: install the app**

The Mac and the projector must be on the same Wi-Fi. In Terminal, in this folder:

```bash
tools/install.sh 192.168.1.50:5555
```

The projector asks "Allow USB debugging?". Tick **Always allow from this computer**, move to
**Allow** and press OK. (Cancel may be highlighted first: press Left.) If the script stopped
meanwhile, run it again.

**3. On the projector: let the app look after itself**

1. Open **ISA FrameX TV** and go to **Set up**.
2. Choose **Let the app start the helper after a restart**.
3. The same question comes once more, this time from the app. Tick **Always allow**, choose **Allow**.

From now on nothing needs the Mac any more, also after the projector was switched off.

*If the projector only offers "Wireless debugging"* (some with Android TV 14): switch that on,
choose "Pair device with pairing code", and on the Mac run `adb pair <address:port shown>` and type
the code. Then install with the address shown on the Wireless debugging page, run
`tools/open-debugging.sh` once, and go on with step 3.

## Using it

- **Just play a film.** The bars go away by themselves, usually 3 to 15 seconds after the film
  starts. A dark or full-screen opening takes longer: the app waits until it is sure.
- **Hold Back** during a film to open the panel. Up and down choose a row, left and right change it,
  Back closes it. In the Zoom row, one press of Right after Auto gives 2.39:1, the shape of most
  cinema films; Off switches the zoom off for this film.
- **The sides are the price.** Filling the screen with a 2.39:1 film cuts about 13 % off the left and
  right. A lower **Size** in the panel shows more of the sides and leaves thin bars.
- **On other projectors** some apps hide their picture (Netflix, Prime Video, Disney+). If the bars
  cannot be measured there, a short note says "Hold Back to zoom", and you pick the shape yourself.
  Where an app does not tell which film is playing, the choice lasts until you leave the app; set
  **Remember** to "This app" to keep it for good.
- **One button for on and off** can be set under ISA FrameX TV > Remote button. Where the bars
  cannot be found it switches between off and the shape you last picked in that app, or 2.39:1 if
  you have not picked one yet.
- **Fill by** decides how: *Crop* keeps everything in shape and cuts the sides, *Stretch* cuts
  nothing but makes people taller, *Balanced* is in between.
- **Keep subtitles** makes room for subtitles that sit in the lower bar.
- **How good the picture is** that an app sends stands at the top of the panel, for example
  "4K Dolby Vision · 24 fps · 18 Mbit/s". Films start small and get sharper in the first minute. The
  Mbit/s are what the whole projector received over the last half minute.

## The best picture quality

No app can be forced above what it has for a title. Measured on the Hisense SmartLaser 4K:

| App | Best seen | Remarks |
|---|---|---|
| Netflix | 4K, 60 frames, Dolby Vision | Depends on the title: two films tried came only in 1080p |
| Prime Video | 4K | Only titles with the **UHD** badge on their page |
| Disney+ with Hulu | 4K, Dolby Vision | Starts at 480p or 720p; 4K after about 15 to 30 seconds |
| Apple TV | 4K, Dolby Vision | After about 6 seconds |
| YouTube | 4K, 60 frames | "Auto" already picks the best |
| ZEE5, Aha | 4K | After 10 to 20 seconds |

How this was measured, and what decides it: [docs/streaming-quality.md](docs/streaming-quality.md).

What helps: titles with a 4K or UHD badge, the projector on 5 GHz Wi-Fi or a network cable, and no
big downloads during a film.

## On a projector of another make

Which zoom method works best depends on the video chip, and only a real film shows it. Start a film
with black bars, set Zoom to 2.39:1 and look: is the picture enlarged, with no black screen and no
stutter? If only the menus and subtitles grow and the film does not, try the other methods under
ISA FrameX TV > Zoom settings > Zoom method.

To record what the projector does while a film plays, for finding out why something looks wrong:

```bash
tools/diagnose.sh 192.168.1.50:5555
```

## If something goes wrong

| What you see | What to do |
|---|---|
| The picture stays enlarged | `tools/reset-zoom.sh`, or switch the projector off and on at the plug |
| An orange frame around the picture | The helper is not running: ISA FrameX TV > Set up > Start the helper |
| No zoom at all | ISA FrameX TV > Status shows what is missing |
| You want it gone | `tools/uninstall.sh` |

A restart of the projector always brings the normal picture back: the zoom is never stored.

## For whoever works on the code

`./build.sh` builds the app (`app/build/outputs/apk/release/app-release.apk`), offline once Gradle's
cache is filled. `./build.sh :app:testDebugUnitTest` runs the tests. The app is signed with this Mac's
debug key; later versions need the same key to install over it.

The zoom itself is done by a small helper process that runs with the rights of the ADB shell
(`helper/`). It changes the display's projection or, where Hisense's own video service is there, asks
that service to show only a part of the film (`VideoZoom.kt`). Another service of Hisense tells how
bright a single point of the picture is; from a few lines of points `core/EdgeFinder.kt` works out
where the bars end, also in films that are black in every screenshot. The app talks to the helper over
the projector's own loopback address, with a secret made afresh for every start.
`tools/try.sh crop|oversize|stretch|video|reset` tries the zoom without the app.

## Documentation

| File | What is in it |
|---|---|
| [docs/architecture.md](docs/architecture.md) | How the app works: parts, processes, helper, zoom methods |
| [docs/bar-detection.md](docs/bar-detection.md) | How the black bars are found, step by step, with all numbers |
| [docs/hisense-projector.md](docs/hisense-projector.md) | What was learned about the projector: services, calls, dead ends |
| [docs/other-devices.md](docs/other-devices.md) | What to expect on other brands, and how to investigate one |
| [docs/streaming-quality.md](docs/streaming-quality.md) | What each app really delivers, and what can and cannot be pushed |
| [docs/development.md](docs/development.md) | Building, testing, debugging, releasing |
| [docs/decisions.md](docs/decisions.md) | Why things are the way they are |
| [docs/timeline.md](docs/timeline.md) | The story, with the mistakes and what they taught |
| [tools/dev/README.md](tools/dev/README.md) | Test tools and probes |
| [docs/claude-project-instructions.md](docs/claude-project-instructions.md) | Instructions to paste into a Claude Project |

An unofficial, personal project. It has no connection to Hisense, MediaTek, Netflix or any other
company named here.
