# Timeline: how it was found, and what went wrong

This is the story of one night, 24 to 25 December 2026, in order. It is written for the next person
who works on this app, so that nobody walks into the same walls. Times are the projector's local
time. "The owner" is the person who sat in front of the wall and said what was really to be seen.

For the results without the story, read [hisense-projector.md](hisense-projector.md) and
[bar-detection.md](bar-detection.md). For the reasons behind the design, read
[decisions.md](decisions.md).

## In one picture

```mermaid
flowchart TD
    A[Problem: black bars in every app] --> B[Three general Android zoom methods, built and tested on emulators]
    B --> C{First film on the projector: Netflix}
    C -->|menus grow, film does not| D[Read the maker's own programs]
    D --> E[Video chip call 329 enlarges only the film]
    E --> F{How to find the bars? Screenshots are black}
    F -->|histogram| G[Just misses the bars]
    F -->|single point call| H[Works: a light meter for a few points]
    H --> I[Zooms by itself in all seven apps]
    I --> J[Zoom drops at each quality step]
    J --> K[Tell the same film from the next one]
    I --> L[A safety check takes screenshots and stalls the film]
    L --> M[No screenshots where the chip can be asked]
    K --> N[Soft glide, restart test passed]
    M --> N
```

## The lessons, short

| No. | Lesson | Learned at |
|---|---|---|
| 1 | An emulator cannot show what a real video chip does. Get a real film on the real device early | 00:38 |
| 2 | "The system accepted the zoom" is not "the film is larger". Ask the chip, and ask a person who looks at the wall | 00:39 |
| 3 | If Android has no way, look for the device's own way. The factory menu knows the call names | 00:41 |
| 4 | Do heavy searches on the computer, not on a device that is playing a film | 00:43 |
| 5 | Check which part of the picture a measurement covers before building on it | 01:27 |
| 6 | An answer can belong to the question before it | 01:30 |
| 7 | A stream that starts anew is often the same film in better quality | 02:07 |
| 8 | A safety check can do more harm than the fault it guards against. Measure its cost on the device | 02:36 |
| 9 | Make sure the film is still playing before you compare anything | 02:36 |
| 10 | Read what the remote really sends before you blame the panel or the owner | 02:32 |
| 11 | To test the best quality, play a title that is surely 4K | 02:05 |

## 1. The problem (24 December, 20:43)

Films are wider than the screen, so apps show them with black bars above and below. The projector
has no setting for that. The wish: fill the screen in YouTube, Netflix, Prime Video, Disney+ and
Hulu, by whatever way works.

The difficulty was clear from the start. These apps protect their films. In a screenshot the film is
black, so an app cannot look at the picture to find the bars. And a normal app may not change how
another app's picture is shown.

## 2. Research and building without the projector (21:00 to 00:30)

The projector was off, so all this was done from sources and on emulators.

- **The idea:** a helper process with the rights of the ADB shell (user 2000) changes the projection
  of Android's display. It has two forms, *crop* and *oversize*. Android's own magnifier is the third
  method, for when the helper is not running. See [architecture.md](architecture.md).
- **Android 12 was needed, not only the newest Android.** The first emulator ran Android 17. Google's
  Android TV 12 image showed real differences: under crop a screenshot shows the zoomed picture, under
  oversize the whole one, and the magnifier draws a thin orange frame.
- **The open question was written down early:** nobody had published whether a TV's video chip
  follows such a zoom for protected films. That is why three methods were built. All three failed in
  Netflix later. But the design had room for a fourth, and that saved the night.

### Mistakes found on the emulators

| What happened | Cause | What to remember |
|---|---|---|
| Remote buttons seemed not to work in tests | `adb shell input` skips the key filter of accessibility services | Test keys with a virtual remote (`uinput`), as `tools/dev/emu.py` does |
| After a restart the app's ADB key was not accepted | The app read its saved key as the wrong Java type. On top of that, the Android 12 emulator deletes allowed keys at each start | Two faults can hide each other. The restart was proven on Android 17 |
| The helper sometimes died right after it was started | The shell's end sends a hangup signal, and the helper was not yet detached. In a test of 40 starts, 8 were lost on one emulator and 1 on the other | `trap '' HUP; ... & sleep 1` in the launch command: 0 of 40 lost on both |
| A first test of that fix showed "0 of 40" for both forms | The test itself was broken | When both sides of a comparison fail, suspect the measurement |
| "Force stop" did not stop the app: it came back within a second | The part that keeps the service switched on did not know the owner's wish | A second review of the *fixes* found this and ten more faults |

At 00:24 all 94 emulator checks passed. It looked finished. It was not.

## 3. The first zoom, which Netflix ignored (00:34 to 00:40)

The app went onto the projector at 00:34. Its own test film was measured and enlarged after about
4 seconds. Then the owner played a film in Netflix and wrote: "I don't see anything."

All three methods were shown one after the other:

| Method | What Android said | What the wall showed |
|---|---|---|
| Oversize | Zoom is on | Nothing. The chip had refused it: `Invaild window rect` (the chip's own spelling) |
| Crop | Zoom is on | Film unchanged. Only Netflix's own menu layer grows |
| Magnifier | Zoom is on | Film unchanged |

**Why:** Netflix plays *tunneled*. The film goes from the decoder straight to the video chip.
Android only keeps an empty place for it, a layer called SIDEBAND. What Android does to its own
picture does not reach that film.

**What was learned:** the app had reported success for a zoom that did not exist. Since then the
helper reads the shown part back from the chip and does not only trust its own order.

## 4. The chip call (00:41 to 01:05)

If Android could not do it, perhaps the maker could. The path to the answer:

1. The projector's log showed that the maker's picture code speaks of source and output regions.
2. The factory menu app on the projector contains hundreds of call names, among them
   `testSetSourceRegion`.
3. A first search ran on the projector itself. It was slow and took power from the film that was
   playing. It was stopped, and the files were copied to the computer instead.
4. The maker's own message bus loaded, but refused the shell user. A dead end, and it cost about four
   minutes.
5. The same functions also exist in an ordinary Android service interface (HIDL). Its library gave
   the numbers: 329 sets the shown part of the film, 330 reads it.
6. At 00:48 a small probe set the region for 2.39:1. The chip accepted it.

The first test lasted 15 seconds and the owner missed it. A longer one followed, and then a loop:
15 seconds enlarged, 10 seconds normal. At 00:56 came "right now it is zoomed in", and a moment later
"now the black bars have come". Only that was the proof.

By 01:05 it was a fourth method in the app, *video*. It is better than the others: only the film
grows, menus and subtitles keep their size. So the zoom may stay on when a button is pressed.

**What was learned:** a test for a human eye must be long and must switch back and forth.

## 5. Finding the bars: the histogram that just missed (01:16 to 01:28)

The zoom now worked in Netflix, Prime Video and Disney+, but only by hand. The owner had to choose
the shape in the panel. The next question was how to find the bars in a film nobody may look at.

These ways failed:

| Tried | Result |
|---|---|
| Screenshot | Black for protected films |
| Average brightness (call 318) | Covers the whole film, whatever part is shown. It cannot tell where the dark is |
| Window histogram (call 471) | Always empty |
| Size, crop and aspect of the stream | Say nothing about bars that are part of the picture |
| The chip's black-boundary detector | Finds only left and right |
| Picture histogram (`IPq.getHistogram`, call 73) | Works, with real numbers. But see below |

The histogram looked like the answer. It counts how many points of the picture have each brightness.
A 2.39:1 film has 25.6 % pure black in its bars, so the black share should never fall below that.
On a real film it fell to zero.

The totals explained it. The chip counted 3840 x 1621 points, not 3840 x 2160. That is the middle
three quarters of the height. So 12.5 % is left out above and below. The bars of a 2.39:1 film are
12.8 % each. **The histogram ends almost exactly where the bars begin.**

**What was learned:** look at the total before you look at the values. Half a minute of real data
ended an idea that had looked right on paper.

## 6. The single point call (01:29 to 01:46)

In the maker's libraries there was another item, `pixel_report`: the colour of one point of the
projected picture. At 01:29 it answered with real values under a protected film.

The first scan made no sense. The picture's edges seemed to wander. The cause: **each answer belongs
to the point asked for in the call before**, and it changes only once per projected picture. With
that known, the edge of the film appeared within a few pixels of where it had to be. Bars read
exactly 0, 0, 0.

Two more facts were checked before anything was built. Menus and the app's own notes count in this
picture, so they can be mistaken for film. The scale was assumed to be 0 to 4095. A known colour in the app's
own panel showed that it is 0 to 255.

`core/EdgeFinder.kt` then turned a few lines of points into a shape. It was tested with thousands of
simulated scenes: dark scenes, logos, subtitles in the bars, soft fades. At 01:43 the app zoomed a
film to 2.39:1 by itself for the first time. How it works today is in
[bar-detection.md](bar-detection.md).

This is a light meter for a few points. It is not a way to copy a picture, and it must stay that way.

## 7. App by app (01:46 to 01:57)

The owner opened one app after the other and left the remote alone.

| App | Shape found | Zoom | About how long it took |
|---|---|---|---|
| Netflix | 2.36:1 | 133 % | 4 s |
| ZEE5 | 2.39:1 | 135 % | 7 s |
| Apple TV | 2.2:1 | 124 % | 12 s |
| Disney+ with Hulu | 2.39:1 | 135 % | 11 s |
| Prime Video | 2.38:1 | 134 % | 15 s |
| YouTube | 2.39:1 | 134 % | Not noted |

Aha had already worked at 01:43 and 01:45 (2.39:1, 134 %). A full-screen video was correctly left alone. Apple
TV shows such a film in a smaller window of its own, so there the crop method is used and menus grow
too.

The long waits had two causes. A dark opening gives no certain answer. And after a full-screen logo
the app looked again too seldom. Now it looks more often during the first minute and a half, and it
believes new bars only when they stay for 5 seconds.

A review at the same time reported eleven weaknesses in the new code, for example one short clip with
bars that would have switched the zoom on for good. A second reader confirmed ten of them. One of the
fixes caused the trouble in part 10.

## 8. Quality: a wrong guess, and 5 GHz (01:58 to 02:23)

The owner asked for the best quality in every app. Netflix and Prime Video had shown only 1080p. The
web research first named the subscription as the most likely reason. Then one test film that is
surely 4K was played. It came in 4K, 60 frames per second and Dolby Vision. The guess was wrong: the
first films were simply not available in more.

At 02:22 the projector moved from 2.4 GHz to 5 GHz Wi-Fi. The numbers are in
[streaming-quality.md](streaming-quality.md).

**What was learned:** a known good title answers in one minute what an hour of reading cannot.

## 9. The zoom that dropped at each quality step (01:17 to 02:49)

Streams start small and get sharper. At each new size the chip forgets the zoom and shows the whole
film again. This had three layers, and each fix uncovered the next one:

1. **The chip drops the zoom.** The helper now looks every 0.2 s during the first two minutes of a
   zoom, then every second, and puts it back. In the log this takes about 0.1 to 0.2 s.
2. **The app then made it worse.** "The stream began anew" could also mean that the *next film* had
   started, so the app took the zoom off to measure again. At 02:07 in Prime Video the helper had
   already put the zoom back after the step to 4K. Three seconds later the app removed it for
   1.8 seconds. The bars flashed up for nothing.
3. **How to tell the same film from the next one.** The obvious number, the `#` at the end of the
   layer's name, is no help: Android 12 gives a new layer the lowest free number, so the next film
   often gets the same name. MediaTek's own list in the same report has numbers that only go up.
   `sense/LayerIdentity.kt` reads them and `service/SameStream.kt` decides. In any doubt the bars are
   measured again.

At 02:48 a film in Disney+ went from 480p to 1080p to 4K, and the zoom stayed on through both steps.

## 10. The screenshots that made the picture stall (02:06 to 02:38)

This was the worst mistake of the night, and it came from an attempt to be careful.

A reviewer had noted a real gap: if a YouTube video opens up from wide to full screen, the zoom
keeps cutting it, because the bars are no longer there to be measured. YouTube's picture is not
protected, so a check was added. While such a film was zoomed, the app took a screenshot again and
again and compared. All unit tests and all emulator checks passed. It was installed at 02:06.

Two things followed:

- **02:31:** the zoom went off for 4 seconds, just after a button press. The check had taken
  YouTube's menu, which lay over the bars, for picture. The first idea was to make the check smarter.
- **Then the owner reported flicker.** That was not the zoom. The film itself stood still for moments.

The first comparison, with and without the check, was worthless: the video had ended and YouTube was
showing something else. The second one started the same video again and waited for the zoom:

| Same video, zoomed | Stalls (gaps over 75 ms between frames) |
|---|---|
| With the check | 14 in 12 s. Eleven lasted 0.6 to 0.9 s, three about 0.1 s |
| After the check was removed | 0 in 29 s |

Each screenshot stopped the 4K film for more than half a second. The check was removed, not improved.
While the chip can be asked, the app takes no screenshots to find bars. It still does when the helper is
not linked, and for a minute after three failed measurements (read in the code).

**What it costs:** if a video opens up from wide to full screen in the middle, the app does not
notice. The viewer can set Zoom to Off. This is a known limit and was accepted.

**What was learned:**

- Never take screenshots while a film plays on this projector. This also applies to test scripts.
- The emulators have no such video chip, so they could not show the damage. For everything that runs
  *while a film plays*, count the frames on the real device before you call it done:
  `tools/dev/frames.py`.
- Two complaints at the same time can have one cause. Here the zoom drop and the stalls did.

## 11. The remote button (02:31 to 02:33)

A line with the real quality had been added to the panel. The owner did not see it. The line was
fine. The panel had never opened.

The log showed why. The presses of Back had lasted 0.19 seconds. The panel needs 0.45 seconds
(`LONG_PRESS_MS` in `service/KeyGesture.kt`), because a short press must still go to the app in
front. The next question was whether this remote can send a long press of Back at all, as some remotes
cannot. The owner held the button for longer, and the projector received 1.8 seconds. The panel
opened, and Back stayed the button.

**What was learned:** "hold Back" is not clear enough. Say how long: about one second. And read the
length of the press in the log before you change the button.

## 12. The soft glide (02:41 to 02:55)

The owner wanted the picture to grow slowly and not jump. The question was whether the chip can take
sixty new sizes per second without a stall. A probe tried it on a 4K film first: 56 steps in 0.93 s,
0 stalls. Only then was it built into the helper.

- It takes 0.9 s, three times the "Medium" setting of 0.3 s. The curve is that of the owner's browser
  extension, `cubic-bezier(.22,.61,.36,1)`: quick at first, gentle at the end.
- Measured in YouTube, Prime Video and Disney+: 50 to 54 steps. One run in YouTube had a single gap of
  81 ms, just above the 75 ms limit of the tool.
- The log also holds two glides in ZEE5: 52 steps, and 33 steps with a longest pause of 63 ms. Why the
  second had fewer is not known. Whether the film stalled could not be measured there.
- A reviewer found three gaps before the final version, for example a thin line left at the edge if
  the very last step fails.
- The glide was not timed in Netflix, Aha or Apple TV.

## 13. The restart (about 03:00)

The last test needed no computer. The projector was switched off and on again. The app and its helper
were back within seconds, and the owner wrote that it worked.

State at the end: 1298 unit tests pass, and 98 emulator checks, 49 on each of the two emulators.

## What was never tried

- Any other brand or model. See [other-devices.md](other-devices.md).
- A network cable.
- A whole film from start to end under measurement.
- The HDR10+ and HDR words of the quality line.
- Timing the glide in Netflix, Aha and Apple TV, and counting stalls during it in ZEE5.

How to build, test and measure is in [development.md](development.md).
