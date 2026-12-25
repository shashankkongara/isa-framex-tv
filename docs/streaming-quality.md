# Streaming quality: what each app delivers

The wish was: make every app play the best quality that exists. The answer, measured on 25 December 2026:

- **Every app tried already reaches 4K when the title has it.** Nothing on the projector holds it back.
- **Nothing on the device can force more.** Size and data rate are chosen by the app and the service.
- **The network was the one useful lever.** After the move from 2.4 GHz to 5 GHz Wi-Fi, three apps
  started directly in 4K that had climbed to it before.
- The app shows what is really playing, on one line in its panel. That line changes nothing. It is
  there to end the guessing.

All measurements come from one device, the Hisense projector `SmartLaser 4K`. See
[hisense-projector.md](hisense-projector.md) for the device and [other-devices.md](other-devices.md)
for all others. Most values are single runs. In this file, "measured" means read on that projector,
"read" means found in a source or in code, and "guess" means nobody checked.

## Words used here

| Word | Meaning |
|---|---|
| Size | Width and height of the film's picture as it reaches the video chip, for example 3840x2160 |
| Adaptive streaming | The service keeps each film in several sizes and data rates. The app switches between them while the film plays |
| Climb | The time from the first small picture to the largest one |
| Data rate | How many megabits per second arrive. During the first minute the app also fills its buffer, so this is **not** the data rate of the film itself |
| SDR, HDR, Dolby Vision | Ways of storing bright and dark parts. SDR is the ordinary one |

## What decides the quality

```mermaid
flowchart LR
    T[Does the title exist in 4K?] --> P[Does the plan include 4K?]
    P --> D[Does the service allow 4K on this device?]
    D --> S[Is a data limit set in the app or account?]
    S --> N[Is the connection fast and steady enough?]
    N --> R[Size that is playing]
```

The weakest link wins. A faster network cannot help a title that exists only in 1080p.

| App | What decides, in order of weight | How to see what is offered |
|---|---|---|
| Netflix | Title; plan (only Premium has 4K and HDR) [1]; Netflix's approval of the device; "Data usage per screen" in the profile (High or Auto allow 4K) [2] | Label on the title's page [2] |
| Prime Video | Title (UHD badge); in the US, 4K needs the add-on Prime Video Ultra since 10 April 2026 [3]; connection | UHD badge on the title's page |
| Disney+ (with Hulu) | Title; data usage setting of the app; connection. The plan matters in some countries [4] | "Details" tab of the title |
| Apple TV | Title; two "limit to SD" switches in the app's settings [5]; connection | Badges on the title's page |
| YouTube | What was uploaded; the quality menu of the player; connection | Quality menu of the player |
| ZEE5 | Title; a plan with 4K; connection [6] | "4K" tag |
| Aha | Title (a selection is in 4K); the Gold plan [7]; connection | "4K UHD" badge |

A badge says that a version exists. It does not prove that this version is playing. Only the size at
the video chip proves that.

## What was measured

App versions: Netflix 13.2.5, Prime Video 6.24.15, Disney+ 26.23, Apple TV 17.0.5, YouTube 8.03,
ZEE5 5.93, Aha 6.0.9.

| App | Best seen | Time to 4K on 2.4 GHz | Time to 4K on 5 GHz |
|---|---|---|---|
| Netflix | 3840x2160, 60 fps, Dolby Vision (test film "Meridian") | From the first picture | From the first picture |
| Prime Video | 3840x2160, SDR | About 12 s after the film's first 1080p picture | From the first picture |
| Disney+ with Hulu | 3840x2160, HEVC and Dolby Vision | 14 to 29 s after the first picture | 24 s after the first picture, 28 s after pressing play |
| Apple TV | 3840x1746, Dolby Vision (a 2.2:1 film) | About 6 s | Not measured again |
| YouTube | 3840x2160, 60 fps ("Big Buck Bunny") | About 4 s, or at once | About 4 s, or at once |
| ZEE5 | 3840x2160, HEVC | About 11 s | From the first picture |
| Aha | 3840x2160, HEVC | See the note below | From the first picture |

Notes on the table:

- **Not every title is 4K.** Two Netflix films and two Prime Video films stayed at 1920x1080. Of two
  Prime Video titles whose pages were checked, only the one with the UHD badge played in 4K. For the
  two Netflix films the likely reason is that no 4K version exists. Their labels were not checked.
- **Prime Video on 2.4 GHz** first showed a 4K picture for about 6 s, then the film in 1080p, then 4K.
  The first part was probably an opening clip. During the evening "about 14 s" was noted; the log
  gives 12 s from the first 1080p picture and 18 s from the start.
- **Disney+** began at 848x480 or 1280x720. Its climb hardly changed with 5 GHz: two runs directly
  before the change took 26 and 29 s, the run after it 24 s. Earlier runs took 14 to 27 s. One run
  touched 4K after 5 s and fell back. Other apps climbed faster on the same Wi-Fi, so this is most
  likely Disney's own careful start. No source from Disney was found that says so.
- **Aha on 2.4 GHz** was noted as "about 20 s". That counts from opening the app. In the log 4K came
  9 s after the first 720p picture and 5 s after the first picture of 864x486. Which of these
  belonged to the film and which to a trailer is not known.
- **Apple TV's 3840x1746 is full 4K.** The film is wide and was sent without bars. Judge by width
  first. The app counts a picture as 4K when the width is at least 3840 *or* the height at least 2160.
- **YouTube** lost 0 of 3,299 frames at 4K and 60 fps, by its own statistics.
- **The before and after are single runs.** ZEE5 and Aha were not checked to be the same title both
  times. The change of network is the most likely reason for the faster starts, not a proven one.

### Before and after the move to 5 GHz

| | 2.4 GHz | 5 GHz |
|---|---|---|
| Link speed that Android reports | 229 Mbit/s | 1200 Mbit/s |
| Fastest short bursts while streaming | 41 Mbit/s (over 0.6 s) to 46 Mbit/s (over about 5 s) | 108 Mbit/s (over 0.6 s) |
| Netflix, "Meridian" | 36 Mbit/s (average over 24 s, starting about 45 s into the film) | About 68 Mbit/s (average over 27 s, from the start) |
| Prime Video, highest reading over about 5 s | 43 Mbit/s | About 74 Mbit/s |

**A correction.** The first notes said "67 to 83 Mbit/s" for Netflix and "up to 94" for Prime Video.
The upper figures are too high. The test script of that night divided by a fixed 4.7 s, but its
samples were 5 to 6 s apart. (`tools/dev/playtest.sh` now uses the real times.) Taken over the real
27 s, the Netflix samples give 68 Mbit/s. The app's own meter, which uses real times, said 67.

**These figures are loading speeds.** The two Netflix values also come from different moments of the
film. They show that the connection stopped being tight. They do not show that the film itself got
more data per second. How much of it was the film and how much was the buffer was not measured.

## What cannot be forced, and why

| Wish | Why it does not work |
|---|---|
| A larger size than the title has | There is no such file. This was the most common reason for 1080p |
| A higher data rate | No app offers a choice on the TV. In YouTube a viewer can choose a size, but not a data rate |
| A quality menu in Netflix or Prime Video | Netflix says the resolution cannot be chosen [2]. No such menu was found in Prime Video's TV app |
| A sharp first second in Disney+ | The app chooses its first size by itself. A faster network changed little |
| 4K by pretending to be another device | Not wanted. This project does not fake a device's identity, does not go round copy protection and does not change the streaming apps |

An idea for Disney+ was never tried: let the title reach 4K, then start it again without closing the
app. The app may remember the speed. This is a guess.

## What helps

1. **Choose titles with a 4K or UHD badge.** This makes the biggest difference.
2. **Use 5 GHz Wi-Fi or a cable.** The services ask for 15 to 25 Mbit/s for 4K: Netflix 15 [8],
   Disney+ 25 [9], Apple 25 [10], ZEE5 25 [6]. A cable was not tried on this projector.
3. **Have a plan with 4K.** Check with one title that is known to be 4K *before* paying for more.
4. **Leave the quality on Auto** in YouTube, ZEE5 and Aha. Auto reached 4K in all three. A fixed
   "1080p" would be worse.
5. **Check the limits once:** "Data usage per screen" in Netflix, data usage in Disney+, both SD
   switches in Apple TV. This prevents a loss. It brings nothing if 4K already plays.
6. **No large downloads during a film.** This is general advice; no such case was measured.

The app does one small thing itself. While a film plays it holds a Wi-Fi lock, which switches off the
power saving of the radio (`service/WifiHold.kt`). It was seen to go on with a film and off afterwards.
**No gain was measured**, and it is probably small: a busy stream keeps the radio awake anyway.
Android's documentation says that from Android 14 this kind of lock is treated as a low-latency lock,
which works only for the app in front [11]. So on newer systems it may do nothing.

## The quality line in the panel

Hold Back while a film plays. The panel shows, for example:

```text
4K Dolby Vision · 60 fps · 67 Mbit/s
```

```mermaid
flowchart LR
    C[Maker's video service] -- calls 259, 266, 285, 289, 290 --> F[FilmFacts.kt, helper process]
    F -- reply to FILM: size, fps, hdr --> Z[ZoomController.kt, app]
    B[Android's count of received bytes] --> Z
    Z --> Q[QualityWatch in core/FilmQuality.kt]
    Q --> W[QualityWriter.kt]
    W --> P[Panel and Status page]
```

| Part | Where it comes from | Rule in the code |
|---|---|---|
| Size | Call 259: result, width, height, frame rate, and a fifth number of unknown meaning | 4K, 1440p, Full HD, HD or SD. Either width or height is enough |
| Dolby Vision, HDR10+, HDR | Calls 285 and 266 (Dolby), 290 (HDR10+), 289 (HDR) | "Dolby Vision" only when both Dolby calls say yes. If only one does, "HDR". SDR and "not known" are left out |
| Frame rate | Call 259 | Left out unless it is between 1 and 240 |
| Mbit/s | Android's `TrafficStats.getTotalRxBytes()` | Average of the last 30 s. Shown after 10 s. It counts the **whole projector**, not only this app |

How it behaves:

- The app asks at most every 2.5 s. The helper asks on a thread of its own, waits at most 100 ms, and
  rests for 15 s after a failure. So the line can never hold up the zoom.
- An answer counts for 25 s. After that the line disappears instead of showing something old.
- Nothing is shown while the film is paused, or for a small preview in a menu or an advert in a window.
- Below 4K the app waits a minute before it judges. If no larger picture came, a second line says
  "This is what the app gives for this title or connection". It never calls that a fault.
- The Status page keeps the line of the last film.
- Without the Hisense service there is no line. On other brands it stays empty.

What is confirmed: size and frame rate match the chip's own log at 848x480, 1920x1080 and 3840x2160.
"Dolby Vision" was seen with "Meridian". The meter's 67 Mbit/s fits the count of the Wi-Fi interface,
so nothing was counted twice there. **Never seen:** a "yes" from the HDR10+ and HDR calls. For SDR
films they answered "no"; their numbers were read from the maker's library.

## How to measure

Do not judge in the first minute. Use the same title, the same scene and several runs. Do not take
screenshots while a film plays: on this projector each one stops the picture. See
[timeline.md](timeline.md).

**1. Size and frame rate at the chip.** The probe is `tools/dev/probes/VideoApi.java`. How to build
and copy it is described in [development.md](development.md). Then:

```bash
adb -s 192.168.1.50:5555 shell \
  'CLASSPATH=/data/local/tmp/videoapi.dex app_process / VideoApi format'
```

```text
video format: ret=0 3840 2160 24 1
```

This means: no error, 3840x2160, 24 frames per second. With no film the numbers are 0.

**2. The app's own view.** The state dump has a line `quality:` with the size now, the best size, the
verdict, the time below 4K and the data rate. [development.md](development.md) shows how to ask for it.

**3. When the size changed.** The projector's log has one short line for each change. Its time stamps
are the most exact way to measure the climb:

```text
receive resolution:W 3840,H 2160
```

**4. Received bytes.** Read the counter twice and divide by the time that *really* passed. If the
projector is on a cable, the name is not `wlan0`.

```bash
adb -s 192.168.1.50:5555 shell 'grep wlan0 /proc/net/dev; sleep 30; grep wlan0 /proc/net/dev'
```

The first number after `wlan0:` is the received bytes. Megabits per second = difference x 8 / seconds
/ 1,000,000. `tools/dev/playtest.sh` does this together with the size at the chip. Apps load in bursts with pauses between them. To learn about the film's own data rate,
start a few minutes into the film and measure for several minutes. This was not done yet.

For one app alone, `dumpsys netstats --poll detail` lists bytes per app. The word `--poll` matters,
because without it the figures can be old. This was read in Android's source and never tried here.

**5. YouTube's own statistics.** While a video plays: gear > Stats for nerds [12]. "Current / Optimal
Res" is the size, "Codecs" the encoding, "dropped frames" the losses. "Connection Speed" is the speed
of the download, not the data rate of the video. Switch it off afterwards, or it stays on the screen.

**6. Stalls.** `tools/dev/frames.py` lists gaps between the frames of a film. It can only see films
that are not tunneled, so not Netflix. For ZEE5 it found no times either.

## Advice that does nothing here

| Advice | Why not |
|---|---|
| "The interface is 1080p, so the films are 1080p" | The film has its own layer. 3840x2160 was measured under a 1920x1080 interface |
| "Android says 30 Mbit/s, so the connection is slow" | 30,000 kbit/s is a built-in starting value of Android 12 for strong 2.4 GHz Wi-Fi [13]. Real bursts were faster. The value for 5 GHz is 60,000 and proves just as little |
| Buy a better HDMI cable | The apps run inside the projector. Their picture uses no cable |
| Buy faster internet for a title that stays at 1080p | It cannot change title, plan or device support |
| Change the DNS server | Same reason |
| Set Netflix from Auto to High | Both allow 4K [2]. It helps only if it was on Low or Medium |
| Buy a gigabit USB network adapter | The services ask for 15 to 25 Mbit/s |
| Clean the memory or clear the cache | 4K Dolby Vision played with about 370 MB free. Clearing data also signs you out |
| Choose 2160p instead of Auto in YouTube | It can skip the climb. It should be the same stream afterwards |
| Pay for YouTube's "1080p Premium" to improve 4K videos | It is a better 1080p. It does nothing for a video that exists in 4K |
| "Match content frame rate" | The projector offers Android only one mode, 60 Hz |
| Change developer options such as the background process limit | No source shows a gain. It can stop this app's service |
| Compare apps by Mbit/s | Encodings differ. In one listing the same 4K video had 5.5 Mbit/s in AV1 and 12.7 in VP9 [14] |
| Raise sharpness or motion smoothing | They change what the projector does with the picture, not what arrives |

## What the research got wrong

Before the known 4K titles were played, a web search with a second check tried to explain why two
apps had shown only 1080p. Measurements then refuted parts of it. They are listed so that nobody
starts from them again.

| Claim | What was measured |
|---|---|
| "Netflix stays at 1080p, most likely because the plan is not Premium" | Wrong. "Meridian" played in 4K Dolby Vision minutes later. The first two films were the limit |
| "Netflix may not allow 4K on this projector": its projector page does not list Hisense [15] | It plays 4K here. That page is not a complete list |
| "Prime Video may be limited to HD by the plan" | A title with the UHD badge played in 4K |

The second check had already called the first and third claim unproven. It also doubted that 5 GHz would
shorten the climb. In single runs it did for Prime Video, ZEE5 and Aha, and hardly for Disney+.

The lesson: play one title that is certainly 4K before thinking about plans and prices.

## Sources

All pages were looked up on 25 December 2026, some of them only as extracts in search results. "Undated" means that the page shows no date. Prices and
plans change, so read the page again before you rely on it.

| No. | Source | Date of the page |
|---|---|---|
| 1 | Netflix, plans: <https://help.netflix.com/en/node/24926> | Undated |
| 2 | Netflix, 4K, HDR, labels and test titles: <https://help.netflix.com/en/node/13444> | Undated |
| 3 | Amazon, Prime Video Ultra: <https://www.aboutamazon.com/news/entertainment/prime-video-ultra-ad-free-streaming-subscription> | 13 March 2026, updated 10 April 2026 |
| 4 | Disney+ Australia, plans: <https://www.disneyplus.com/en-au/explore/what-is-disneyplus>; video quality and Details tab: <https://help.disneyplus.com/article/disneyplus-video-quality> | 21 April 2026; 1 December 2026 |
| 5 | Apple, settings of the TV app: <https://support.apple.com/guide/tvapp/change-general-settings-atvb0e31b417/web> | 2026, no exact date |
| 6 | ZEE5, 4K: <https://helpcenter.zee5.com/portal/en/kb/articles/how-to-watch-zee5-in-4k-dolby-atmos> | Undated |
| 7 | Aha, Gold plan: <https://www.aha.video/gold-subscribed.html> | Undated |
| 8 | Netflix, connection speeds: <https://help.netflix.com/en/node/306> | Undated |
| 9 | Disney+, connection speeds: <https://help.disneyplus.com/article/disneyplus-recommended-speeds> | 1 December 2026 |
| 10 | Apple, 4K and HDR: <https://support.apple.com/en-us/119599> | 27 February 2025 |
| 11 | Android, `WifiManager` and its locks: <https://developer.android.com/reference/android/net/wifi/WifiManager> | Undated |
| 12 | YouTube, Stats for nerds: <https://support.google.com/youtube/answer/7519898>; choosing the quality: <https://support.google.com/youtube/answer/91449> | Undated |
| 13 | Android 12 source, `LINK_BANDWIDTH_INIT_KBPS` in `WifiScoreCard.java`: <https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/tags/android-12.0.0_r1/service/java/com/android/server/wifi/WifiScoreCard.java> | Tag android-12.0.0_r1 |
| 14 | List of YouTube formats of one video: <https://github.com/yt-dlp/yt-dlp/issues/11785> | 10 December 2024 |
| 15 | Netflix on projectors: <https://help.netflix.com/en/node/360036298050660>; Netflix on Hisense TVs: <https://help.netflix.com/en/node/23904> | Undated |

## See also

- [hisense-projector.md](hisense-projector.md): all calls of the maker's service
- [architecture.md](architecture.md): how helper and app talk to each other
- [decisions.md](decisions.md): why the app shows quality and does not press menus
- [timeline.md](timeline.md): how all this was found, with the mistakes
