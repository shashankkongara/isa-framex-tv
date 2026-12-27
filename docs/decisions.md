# Design decisions

Why the app is built the way it is, and what was rejected. How it works is in
[architecture.md](architecture.md). Read the matching entry here before you change something that looks
too complicated: often the simple way was tried.

Each entry says what the reason rests on:

| Mark | Meaning |
|---|---|
| **Measured** | Seen on the tested projector (Hisense `SmartLaser 4K`, Android TV 12) or on an emulator, as named |
| **Read** | Read in Android's source, in documentation or in this code, not tried on a device |
| **Judgement** | A choice between good reasons. Somebody else could decide differently |

## Overview

| No. | Decision | Main reason |
|---|---|---|
| [1](#1-zoom-below-the-apps-not-inside-them) | Zoom below the apps, not inside them | One solution for every app, no copy protection touched |
| [2](#2-a-helper-with-shell-rights-no-root) | A helper with shell rights, no root | A normal app may not change the display or ask the maker's services |
| [3](#3-the-app-has-its-own-adb-client) | The app has its own ADB client | The helper must come back after a restart without a computer |
| [4](#4-supervisor-and-worker-are-two-processes) | Supervisor and worker are two processes | A crash must not leave the picture enlarged |
| [5](#5-a-loopback-socket-with-a-token-and-fixed-commands) | Loopback socket, token, fixed commands | Simple to test, closed to other apps |
| [6](#6-everything-falls-back-to-the-normal-picture) | Everything falls back to the normal picture | A stuck zoom is the worst failure |
| [7](#7-the-video-chip-comes-first-for-films) | The video chip comes first for films | The only way that works for Netflix here, and menus stay whole |
| [8](#8-the-method-follows-the-film-not-a-list-of-apps) | The method follows the film, not a list of apps | The same app can show films in different ways |
| [9](#9-a-smaller-film-window-needs-crop) | A smaller film window needs crop | The chip cannot make the window larger |
| [10](#10-the-general-methods-stay-in-the-app) | The general methods stay in the app | Other makes and other cases |
| [24](#24-one-size-for-every-film-100--is-a-full-screen) | One size for every film, 100 % is a full screen | The same number means the same for every film |
| [11](#11-a-light-meter-instead-of-pictures) | A light meter instead of pictures | Works in protected apps, does not disturb the film |
| [12](#12-no-screenshots-while-the-light-meter-works) | No screenshots while the light meter works | Each one stalled the 4K film |
| [13](#13-late-is-better-than-wrong) | Late is better than wrong | A wrong zoom cuts into the film |
| [14](#14-with-the-chip-the-zoom-stays-on-pause-and-button-presses) | With the chip the zoom stays on pause and button presses | No menu is cut off |
| [15](#15-a-slow-soft-glide-in-a-jump-when-putting-back) | A slow, soft glide in; a jump when putting back | Hardly noticed, no repeated movement |
| [16](#16-a-sharper-picture-is-not-a-new-film) | A sharper picture is not a new film | Otherwise the zoom goes off and on |
| [17](#17-choices-belong-to-the-film-and-untitled-ones-to-the-visit) | Choices belong to the film, untitled ones to the visit | Tonight's choice must not cut tomorrow's film |
| [18](#18-hold-back-opens-the-panel) | Hold Back opens the panel | Every remote has Back, and a short press still works |
| [19](#19-the-panel-never-takes-the-focus) | The panel never takes the focus | The film goes on |
| [20](#20-quality-is-shown-not-promised) | Quality is shown, not promised | Nothing on the device can raise it |
| [21](#21-no-zoom-is-stored-in-the-system) | No zoom is stored in the system | A restart is always a way out |
| [22](#22-rules-without-android-in-them) | Rules without Android in them | They can be tested in seconds |
| [23](#23-no-libraries) | No libraries | Small, builds offline, nothing to keep up to date |

## The foundation

### 1. Zoom below the apps, not inside them

**Decision.** The app changes how a finished picture reaches the display panel. The streaming apps are not touched.

**Why.** It works for every app in the same way, also for apps that will be installed later. No film is read, copied or
decrypted.

**Rejected**

| Alternative | Why not | Rests on |
|---|---|---|
| Other clients with a zoom of their own | They exist for YouTube, not for the protected services | Read |
| Show the app again on a virtual display and enlarge that | Protected video is black there | Read |
| The maker's own picture size setting | The projector's software locks it for streaming apps. Its log says `lock aspect ratio due to network app source`. Other makers do the same | Measured; other makers: read |
| `wm size`, `wm overscan` | `wm size` reaches the display chip by the same way as the oversize method, stays on after a restart and makes apps build their screens anew. `wm overscan` is gone since Android 11 | Read |
| An external box or a computer on HDMI | Costs money, and the projector's own apps would not be used any more | Judgement |

### 2. A helper with shell rights, no root

**Decision.** A small process runs as the ADB shell user (ID 2000). The accessibility service decides, the helper carries out.

**Why.** Changing the display's projection needs `ACCESS_SURFACE_FLINGER`. The shell holds it, a normal app cannot get it
(read, and measured on both emulators and the projector). The maker's services answer the shell user (measured). Android's block on
hidden classes does not apply to a program started with `app_process` (read, and it works on Android 12 and 17).

**Rejected**

- *Root or a changed system.* Not needed, risky, and it can cost the certification that Netflix needs for 4K.
- *Only the magnifier.* It needs no helper. But on Android TV 12 it draws an orange frame around the picture (measured on the
  emulator), it cannot stretch, and it leaves Netflix's film as it is (measured on the projector). It stays as the last resort.
- *A helper in a file of its own.* It is in the same APK. So app and helper always have the same version, and nothing has to be copied.

**Price.** Debugging has to stay switched on, and the helper dies with the debug bridge (see [6](#6-everything-falls-back-to-the-normal-picture)).

### 3. The app has its own ADB client

**Decision.** The app starts the helper by connecting to the projector's own debug bridge over `127.0.0.1`.

**Why.** After a restart the helper is gone. Without this, a computer would be needed each time. The owner says yes once on the
projector's screen, and from then on nobody is needed. **Measured:** app and helper came back by themselves after the projector was
switched off and on.

**Details with a reason**

- `trap '' HUP` and `sleep 1` in the launch command: without them 8 of 40 starts were lost on a busy emulator, with them none (measured).
- Port 5555 first, then wireless debugging: many Android TV versions open 5555 with USB debugging, some with Android 14 do not (read).
- Wireless debugging is switched on unseen only once. Android may answer with a question on the screen, and that would come in
  the middle of a film (read).
- One failed start is not the end. The app asks again, with growing pauses. An earlier version had only one try after a restart; a
  review found that.

**Rejected.** *Depending on an app such as Shizuku*, which starts helpers in a similar way: one more thing to install and to keep running.
*Reading the pairing code from Android's settings page* with the accessibility service: possible (read), but fragile. Where a projector
only offers wireless debugging, `tools/open-debugging.sh` is run once from a computer instead.

### 4. Supervisor and worker are two processes

**Decision.** The worker does everything. The supervisor only starts it, waits, and starts it again.

**Why.** A process that has crashed cannot tidy up. A second one with almost no code in it can. The new worker begins by taking every
zoom off. **Measured** on both emulators: the worker is killed, a new one comes, and the zoom is back.

**Rejected.** *One process that catches all errors.* It cannot catch being killed, or a crash in system code.
*Leaving the restart to the app.* It takes longer and does not work while the app itself is in trouble.

**Limits built in.** Five failures within a minute and the supervisor gives up, so that a broken helper does not start for ever.

### 5. A loopback socket with a token and fixed commands

**Decision.** Text lines over `127.0.0.1`, a new random token at every start, and a fixed list of commands. The app cannot send a shell
command; it can only name one of three built-in tasks.

**Why.** The helper has more rights than any app. So another app on the projector must not be able to use it. The token travels in a broadcast
that only this app receives and only the shell may send. Text lines can be read in a log and tried by hand, and the tests use a real socket.

**Rejected.** *Binder*, Android's own way between processes: the app would have to receive the helper's binder in a roundabout way, and it is harder to test
on a computer (judgement). *A fixed secret in the APK:* anybody could read it there.

**Detail.** Always the IPv4 address `127.0.0.1`. Android's "loopback address" is IPv6 on some versions, and then the two ends do not find each other.

### 6. Everything falls back to the normal picture

**Decision.** A zoom has to be asked for again and again. If nobody does, it goes away. Every way in which app or helper can end takes the zoom off, with one gap (see the price below).

**Why.** An app that has crashed cannot send "zoom off". So silence has to mean "off". The list of cases is in
[architecture.md](architecture.md#what-guarantees-that-the-normal-picture-comes-back).

**Details with a reason**

- *8 seconds of silence, a heartbeat every 2.* Several heartbeats may be late on a busy projector without a flicker (judgement).
- *The mark file for an enlarged film.* The chip can only be asked while a film is there. A killed helper leaves the mark, and
  the next one knows that it owes the film its full size.
- *"No zoom" is written once more after a second.* Leaving a film can change the resolution at the same moment. Then the first "no zoom" is for
  the old resolution and enlarges the picture on the new one.
- *The magnifier waits when the helper is lost.* When the debug bridge stops, Android kills the helper with its zoom on (read). An earlier version
  let the magnifier take over after ten seconds, so it could enlarge an already enlarged picture. Now it waits for a new helper, and the app says that the picture may be stuck.

**Price.** If the debug bridge stops during a zoom and cannot be started again, the picture stays enlarged until `tools/reset-zoom.sh` or a restart.

## The zoom

### 7. The video chip comes first for films

**Decision.** If the maker's service answers and the film runs through the chip, the chip shows a part of the film larger.

**Why.** All **measured** on the projector:

- Netflix's film is tunneled. Crop, oversize and the magnifier leave it as it is, and for oversize the chip reports an error
  (`Invaild window rect`, spelled like that).
- The chip's own zoom works there, and in the other apps whose film fills the screen.
- Only the film grows. Menus and subtitles keep their size, so nothing has to be switched back for them.
- The zoom is centred to about three pixels in 3840.

**How it is called.** By call number through Android's `HwBinder` classes, with reflection. The numbers come from the maker's library, version 1.0 of
the interface.

**Rejected**

- *Loading the maker's client library into the helper.* It loads, but it wants every client to register first.
- *The maker's internal message bus.* The system's security rules (SELinux) refuse it to the shell user.
- *Letting the chip find the bars.* Its detector for black edges only finds those on the left and right (read, not tried).

**Price.** It depends on one maker's software. A system update could change it. So it is asked in a careful way first: a chip that does not answer the
*reading* call as expected is never written to. After each write without a glide the value is read back. Every question has a time limit, because the
service can hang while it lives.

### 8. The method follows the film, not a list of apps

**Decision.** At every decision the app looks at the film's layer: is it tunneled, does it run through the chip, does it fill the screen?

**Why.** What matters is how the film reaches the display panel. One app can do it differently from film to film, and after an update. A list of apps would be wrong
sooner or later. The list in `core/VideoApps.kt` has another job: it names apps that count as video apps even when they do not say that they are playing.

**Details with a reason**

- *A paused film may look like "no film" to the chip.* The app keeps the last answer while nothing plays, so the method does not change in a pause.
- *The zoom goes off before the method changes away from the chip.* Otherwise the home screen would jump to 134 % when the viewer leaves Netflix. A review proved
  this with a test before it was fixed.
- *"The chip did not answer" is not "no film".* One slow answer once meant a change of method in the middle of a film (found in a review).

### 9. A smaller film window needs crop

**Decision.** If the film's own window is smaller than the screen, the whole screen is enlarged with crop.

**Why.** The chip cuts into the film. If the bars are empty screen around the window, it would cut off a part of the film and leave the bars. **Measured:** Apple TV
showed a 2.2:1 film in a smaller window, and crop filled the screen.

**Rejected.** *Changing the output window* with other calls of the chip (331 and 332). It was not tried. It would be the next thing to look at, because menus would
then stay whole there too.

**Price.** In that case menus are enlarged as well, so the zoom goes off when a button is pressed.

### 10. The general methods stay in the app

**Decision.** Crop, oversize and the magnifier stay, although the chip does the work on the tested projector.

**Why.** Crop is needed for smaller windows. On other makes there is no known chip service, so these three are all there is. None of them has been tried on a real
device of another make. See [other-devices.md](other-devices.md).

**The order is crop, oversize, magnifier.** Crop gives the display chip only positions inside the panel, which is what it expects (read). Oversize goes past the
edges, and each chip decides for itself what to do with that. There are two exceptions where oversize comes first: tunneled films without a
chip service, and devices where screenshots under crop show only the enlarged part. There the app could no longer see that a film opens up.

### 24. One size for every film, 100 % is a full screen

**Decision.** The Size row is a share of the size that fills the screen. It has one stop where nothing of the film is cut off. Below that the
film itself gets smaller.

**Why.** The owner wanted to set the size freely, smaller and bigger. The scale before went from "nothing lost" to "full" in tenths, so
the same number meant another size for each shape, and it did nothing for films without bars.

**Detail.** The share that fills the bars (`fill`) is still read from choices stored earlier, and is turned into a size at the first press.
While a film is smaller, the light meter's points are moved inwards with it, so bars that are left are still noticed.

**Not the same** as Size under Align picture: that one makes the whole projected picture smaller through the maker's correction page,
menus included, and takes many seconds.

## Finding the bars

The method itself is described in [bar-detection.md](bar-detection.md).

### 11. A light meter instead of pictures

**Decision.** On the projector the app asks for the brightness of a few points of the projected picture.

**Why.** Screenshots of protected films are black. The points are not: they come from the finished picture. One point per frame is enough to find a bar, and far too little to copy
a picture. That is wanted: the app never captures or decrypts a film.

**Rejected** (measured on the projector unless noted)

| Alternative | Result |
|---|---|
| The size and shape of the stream | Say nothing about bars inside the picture |
| The chip's histogram (`getHistogram`) | Works, but covers only the middle three quarters of the height. It just misses the bars |
| The chip's colour histogram (`getWindowHSLHist`) | Always empty |
| Average brightness of the film | One number for the whole film, whatever part is shown |
| The viewer picks the shape by hand | Worked and is still there, but it is not "by itself" |
| A list of films and their shapes | Needs the internet and titles, which some apps do not give (judgement) |

### 12. No screenshots while the light meter works

**Decision.** Where the brightness of points can be measured, the app takes no screenshots.

**Why.** An extra safety check once took screenshots of YouTube while the film was enlarged. Each one stopped the 4K picture for 0.6 to 0.9 seconds: 14 stalls in 12
seconds, seen as flicker. Without it: 0 stalls in 29 seconds (**measured**).

**Price.** A film that opens from a wide shape to the full screen while it is enlarged is not noticed. The check was there for exactly that. Flicker is worse.

**What is left.** This is a rule about the light meter, not a switch for this projector. If the helper is not linked, or if the meter fails three times in a row (then for one minute),
the app falls back to screenshots, on this projector too. The debug command `shot` also takes one. This was read in the code; it has not been seen on the projector.

### 13. Late is better than wrong

**Decision.** In doubt there is no zoom. The edges must be seen on two opposite sides at the same distance, with a clear step in brightness, and again a moment later.

**Why.** A dark scene can look like a film with bars. A wrong zoom cuts off a part of the film; a late one only shows the bars a little longer.

**Details with a reason.** All of these came out of reviews with simulated films:

- Bars that turn up in a film without any have to stay for a while, because an old clip in a documentary has bars too.
- Before a zoom is given up because of "bars that are left", an edge has to be proven. A scene that is dark at the top and bottom has none.
- A size under 100 % leaves bars on purpose. They are no reason to measure again.

**Price.** Films with a dark or full-screen opening are zoomed later.

## While a film plays

### 14. With the chip the zoom stays on pause and button presses

**Decision.** When only the film is enlarged, the zoom stays on during a pause and while buttons are pressed. When the whole screen is enlarged, it goes off for both.

**Why.** The zoom goes off so that menus are whole. With the chip no menu is cut off. Every change that is not needed only disturbs.

### 15. A slow, soft glide in; a jump when putting back

**Decision.** A film grows for 0.9 seconds, quick at first and soft at the end. The way back takes 0.3 seconds, or none when another app comes to the front. A zoom that the system dropped is put back at once.

**Why.** The owner wanted it to grow slowly. The curve is the one of the owner's browser extension ISA FrameX, where it takes 0.42 seconds. When a zoom is lost for a moment, a second glide would make a
short flash into a long movement.

**Measured before it was built:** the chip takes a new size every 16 ms, 56 steps in 0.93 s, while a 4K film runs without a gap. Steps of 33 ms worked too, but are only half as smooth.
In the app: 50 to 54 steps in five of six glides.

**Rejected.** *A jump*, which was the first version with the chip. *One command with a duration:* the chip has no such call that is known.

### 16. A sharper picture is not a new film

**Decision.** When the stream begins anew, the helper puts the zoom back at once. The app then finds out whether it is still the same film.

**Why.** Streams start small and get sharper, some of them several times in the first minute. Each time the system shows the whole film. An app that measured again each time would switch the zoom off and on.
But the next film looks just the same to the chip.

**How it tells the two apart.** By the title. Without one, by the identity of the video layer, which stays when only the quality changes. **Measured** with Disney+ as its picture got sharper: the layer stayed the same, and so did the zoom.

**Limits built in.** At most two checks in a row that find nothing new, then a pause of five minutes. An earlier version had two checks for the whole evening, and the next film could stay cut.

### 17. Choices belong to the film, and untitled ones to the visit

**Decision.** A choice is remembered for the film. If the title is not known, it lasts until the viewer leaves the app or nothing has been on for ten minutes.

**Why.** Filed under the app, a choice for one film would cut a part of every other film there, for good. That only happens when the viewer asks for it.

**Rejected.** *One setting for everything* and *one setting per app* as the default: films in one app have different shapes.

## Using it

### 18. Hold Back opens the panel

**Decision.** Holding Back for about half a second opens the panel. A short press still goes to the app.

**Why.** Every remote has Back, and few apps use it held (judgement). Arrows and OK are needed held or pressed quickly, so they cannot be chosen.

**Price.** Back has to be held back until it is clear what was meant, so a short press reaches the app when the button is let go, not when it goes down. The press has to be long enough: on the projector, presses of 0.19 seconds
did not open the panel, one of 1.8 seconds did (**measured**). The owner tried it and kept Back.

### 19. The panel never takes the focus

**Decision.** The panel is an accessibility overlay without focus. The service hands it the buttons.

**Why.** Some players pause or leave when they lose the focus (judgement). The viewer should see the effect of a choice on the running film.

**Detail.** When the whole screen is enlarged, the panel would be enlarged and cut off too. So it is drawn smaller by the same factor.

### 20. Quality is shown, not promised

**Decision.** The app shows how good the picture is. It does not try to change it, apart from keeping the Wi-Fi radio awake while a film plays.

**Why.** The apps reach 4K on the projector when the title has it, and nothing on the device can force more (**measured**). What helped was moving the projector to 5 GHz Wi-Fi. See
[streaming-quality.md](streaming-quality.md).

**Rejected.** *Pretending to be another device* or changing certified values: it can break the certification, and it would not make a better film.

### 21. No zoom is stored in the system

**Decision.** The app uses no display setting that survives a restart.

**Why.** Then switching the projector off and on is a way out that anybody can use.

**The exceptions are not about the picture:** the accessibility service, two permissions, the notification listener, `adb_allowed_connection_time`, and wireless debugging where the app had to switch it on. A mark file remains if the helper was killed while a film was enlarged.
It makes the next helper put the film back.

## The code

### 22. Rules without Android in them

**Decision.** Every rule that decides something is in a class without Android: time comes in as a number, the device comes in through an interface. The classes that touch Android only pass things on.

**Why.** Most mistakes in this app are mistakes of order and time: an answer that comes too late, two events at once. Such cases cannot be produced reliably on a device, but they can in a test. 1499 unit tests pass.
98 checks on two emulators cover what only Android can show.

**Price.** More and smaller classes. `ZoomController` is still long, because it connects them all.

**What tests cannot show:** the video chip. The emulators have none. A stand-in is used in the unit tests, and the real thing needs the projector and a person who looks at the wall.

### 23. No libraries

**Decision.** Only Android and Kotlin's standard library. JUnit for the tests.

**Why.** The app is small, builds without the network, and there is nothing that has to be updated. The helper starts without loading anything it does not need (judgement).

**Price.** The ADB client, with its keys, certificates and encryption, is the app's own code and has to be maintained. A ready library for it was looked at (`libadb-android`).

**Related.** The release build is not shortened or renamed (`isMinifyEnabled = false`), because the helper finds its classes by name.

## Open questions

- Do the calls 331 and 332 move the film's window? Then Apple TV's menus could stay whole too.
- Can a film that opens up while it is enlarged be noticed without a screenshot?
- Should the fallback to screenshots be switched off on devices where they stall the film?
- Do other Hisense devices have the same services, with the same numbers? Nobody has tried.
- Do Sony, TCL and others offer something similar? See [other-devices.md](other-devices.md).
