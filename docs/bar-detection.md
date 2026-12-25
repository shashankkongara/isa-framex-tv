# How the black bars are found

This file explains how the app finds out where the picture ends and the black bars begin. It covers
the three sources of knowledge, the measuring step by step with every number, what happens when the
stream or the film changes, the known limits, the tests, and how to change the code without breaking it.

Other files: [architecture.md](architecture.md) for the parts of the app and the zoom methods,
[hisense-projector.md](hisense-projector.md) for the maker's services,
[other-devices.md](other-devices.md) for other brands.

How sure a statement is:

| Word | Meaning |
|---|---|
| **Measured** | Seen on the Hisense "SmartLaser 4K" projector, the only real device tried |
| **Simulated** | The real detection code ran against made-up films on a computer |
| **From the code** | Read in the code or calculated from it, not seen on a device |
| **Guess** | Said so where it stands |

## Contents

1. [Words and units](#1-words-and-units)
2. [The three sources and their order](#2-the-three-sources-and-their-order)
3. [Measuring points](#3-measuring-points)
4. [EdgePass: one attempt](#4-edgepass-one-attempt)
5. [EdgeFinder: the memory and the pace](#5-edgefinder-the-memory-and-the-pace)
6. [When the stream or the film changes](#6-when-the-stream-or-the-film-changes)
7. [The screenshot path](#7-the-screenshot-path)
8. [Known limits](#8-known-limits)
9. [How it was tested](#9-how-it-was-tested)
10. [How to change it safely](#10-how-to-change-it-safely)

## 1. Words and units

| Word | Meaning here |
|---|---|
| Unit | One ten-thousandth of the screen's height or width. The maker's service uses the same measure. On a 4K panel 10 units are 2.16 lines in height, or 3.84 pixels in width |
| Row, column | A row of points runs across the screen and finds bars above and below. A column runs from top to bottom and finds bars at the sides |
| Edge | How far in from the side of the screen the picture begins. The same distance is used on both sides |
| Full | The picture fills the screen, there are no bars (`PictureRect.FULL`) |
| Spot | One point of the projected picture whose brightness is asked for |
| Tunneled | The film goes from the decoder straight to the video chip. Android's compositor (the part that puts all windows together, SurfaceFlinger) never sees its pixels. The layer table calls it `SIDEBAND` |
| Layer | One surface in the compositor's list. A film normally has a layer of its own |

The usual shapes, for a 16:9 screen:

| Shape | Bar on each side, in units | Zoom that fills the screen |
|---|---:|---:|
| 1.85:1 | 195 | 104 % |
| 2.00:1 | 556 | 113 % |
| 2.20:1 | 960 | 124 % |
| 2.39:1 | 1,281 | 134 % |
| 2.76:1 | 1,779 | 155 % |
| 4:3 | 1,250 (left and right) | 133 % |

## 2. The three sources and their order

| Order | Source | What it does | Works for protected films | Code |
|---|---|---|---|---|
| 1 | Measured points | Asks the projector how bright a few points of the projected picture are | Yes | [EdgeFinder.kt](../app/src/main/java/com/isa/framextv/core/EdgeFinder.kt), [SpotMeter.kt](../app/src/main/java/com/isa/framextv/helper/SpotMeter.kt) |
| 2 | Screenshots | Looks for black bars in a small copy of the screen | No, the film is black there | [BarDetector.kt](../app/src/main/java/com/isa/framextv/core/BarDetector.kt), [FrameSampler.kt](../app/src/main/java/com/isa/framextv/sense/FrameSampler.kt) |
| 3 | Place of the video surface | Reads where the app has put its video: from the compositor's layer table, else from the accessibility tree | Yes, but only if the app makes the surface smaller | [LayerProbe.kt](../app/src/main/java/com/isa/framextv/sense/LayerProbe.kt), [SurfaceFinder.kt](../app/src/main/java/com/isa/framextv/sense/SurfaceFinder.kt), `GeometryMemory` in [Detection.kt](../app/src/main/java/com/isa/framextv/service/Detection.kt) |

`PictureRule.combine` in [Detection.kt](../app/src/main/java/com/isa/framextv/service/Detection.kt)
turns them into one answer:

```mermaid
flowchart TD
    A{Is there a measured picture?} -- yes --> M[MEASURED]
    A -- no --> B{Do screenshots give a steady answer, and is the screen not black?}
    B -- yes --> P[PIXELS]
    B -- no --> C{Is the place of the video surface known?}
    C -- yes --> G[GEOMETRY]
    C -- no --> N[Nothing known, so no zoom]
```

Why this order:

- **Measured points win.** They describe what is really on the wall, in every app.
- **Screenshots beat the surface.** Most apps use a surface that fills the screen and send the bars
  as part of the picture. The surface then says "full" although there are bars.
- **The surface is the last resort.** It needs no pixels. While nothing has been measured yet it is
  the only answer, so an app that uses a smaller surface can be zoomed by it.

**No screenshots where points can be measured.** `ZoomController.look` asks for screenshots only
while `detection.canMeasure` is false. This matters: on the projector each screenshot stalled a 4K
film for 0.6 to 0.9 s (measured). The story is in [timeline.md](timeline.md).

`canMeasure` is true when the helper is connected, it answered `spots=1`, and measuring has not just
been given up. After 3 failed questions in a row the projector is not asked for 60 s
(`MAX_EDGE_FAILURES`, `NO_EDGES_MS`). In that minute, and whenever the helper is not connected,
**screenshots are taken again**, with the stall they bring on this projector (from the code).

The surface has a second job, whatever the source: it tells a film from a **preview in a menu**.
`PictureRule.isPreview` says "preview" when the surface is under half the screen in width or height,
reaches neither both sides nor both ends (within 2 %), or is more than 3 % off centre. A preview is
never measured and never zoomed.

Nothing is measured unless a film plays, the choice is Auto (or the panel is open), and the video is
neither a preview nor gone (`ZoomController.wantsEdges`).

## 3. Measuring points

### The question

The maker's service answers `pixel_report` with the red, green and blue of one point, each 0 to 255.
The brightness used here is **the strongest of the three** (`HisenseSpots.brightness`), so a dark blue
sky still counts as picture. Only a few points are asked for. A picture could not be copied this way.

Three facts shape the code (all measured):

| Fact | Consequence |
|---|---|
| The answer belongs to the point named **before**, as it was in the last frame | `SpotMeter.measure` names the next point in the same call that reads the current one |
| A new answer appears about 9 to 17 ms after a point is named | It waits 20 ms between two calls (`FRAME_MS`), a little more than one frame at 60 Hz |
| One call takes about 2.8 ms | One point costs about 22.5 ms, 28 points about 0.63 s |

The first test scan did not wait. Every value showed up several times, under the wrong points. If a
new probe gives such smeared rows, this is the reason.

The points describe the picture **after** the chip's zoom, with menus and subtitles in it. So while a
film is enlarged its real edges cannot be seen. This one fact explains most of
[section 5](#5-edgefinder-the-memory-and-the-pace).

### The way of a question

```mermaid
sequenceDiagram
    participant F as EdgeFinder (app)
    participant C as ZoomController (app)
    participant H as SpotMeter (helper)
    participant S as Maker's service
    C->>F: begin(now, zoomed)
    F-->>C: up to 28 points
    C->>H: SPOTS x,y x,y ...
    loop each point, 20 ms apart
        H->>S: getItem: read the last point, name the next
    end
    H-->>C: OK b b b ...
    C->>F: offer(brightness, now)
    F-->>C: more points, or null when done
```

Time limits, from the inside out:

| Limit | Value | Where |
|---|---|---|
| Test whether the device can measure at all | 1.5 s | `SpotMeter.probeMs` |
| One question to the service | 3 s, and no second question while one is open | `SpotMeter.LIMIT_MS` |
| The app gives up an answer | 5 s | `EdgeFinder.LOST_MS` |
| Points in one question | 28 used, 40 accepted by the helper | `EdgePass.MOST_POINTS`, `MAX_SPOTS` in `Wire.kt` |

The 3 s limit guards against a service that lives but does not answer. That was never seen for this
call. A test with a service that hangs showed that without the limit the zoom's own connection would
be cut as well.

## 4. EdgePass: one attempt

`EdgePass` is one attempt to find the edges. It asks for a few points, looks at the answer, and asks
for the next ones. It ends with one of three results:

| Result | Meaning |
|---|---|
| `picture` = full | No bars |
| `picture` = a smaller rectangle | Bars, seen and confirmed |
| `picture` = null | This moment does not tell. Never a guess. `suspect` may hold a place that was seen once but not confirmed |

The idea: a bar is black from end to end, and the line right beside it is picture from end to end.
A dark scene does not look like that at the same distance from both sides, and still look like it a
moment later.

### Points on a line

A full line has 7 points, at 700, 1,900, 3,100, 5,000, 6,900, 8,100 and 9,300 units (`PLACES`):

```
 left                          middle                          right
  |     o       o       o         o         o       o       o     |
       700    1900    3100      5000      6900    8100    9300
       \_____ends_____/                             \____ends____/
        (700 and 1900)                              (8100 and 9300)
```

The two outer points on each side are the "ends" (`ENDS`). Subtitles do not reach there. In the search
for the edge a shorter line of 5 points is used (`FEWER_PLACES`, without 1,900 and 8,100).

### What a line can be

| Name | Rule | Why |
|---|---|---|
| Lit point | Brightness 3 or more (`LIT`) | Bars read 0. Only right at an edge one colour reached 3 and 4. A coarse stream might lift bars by 1 (simulated) |
| Clear point | Brightness 6 or more (`CLEAR`) | Beside a bar the brightness jumps. A soft fade into the dark must not pass |
| Picture | More than half of the points are lit | Used in the search |
| Filled | At least 5 of 7 points are clear | Used to confirm an edge. Two dark spots are allowed |
| Bar | At most 1 point is lit, **or** all four end points are dark | One lit point may be a logo or an age rating. Lit points in the middle may be subtitles |

A line can be neither filled nor bar. Then the attempt usually ends without an answer.

### Bars that are not quite black

`blackOf` looks at the 14 points where bars should be. If at least two thirds of them are at most 8
(`GREYEST`), and the brightest of that group is less than 3 above the darkest point of all, the bars
count as evenly grey. Then `LIT` and `CLEAR` go up: for bars of 4 a point is lit from 5 on.

This was built for HDR films. Such grey bars were **only simulated**, never seen on the projector.
The correction is taken from rows only. Grey bars at the left and right are taken for picture
([known limits](#8-known-limits)).

### The steps

```mermaid
flowchart TD
    S[Start] --> G{Is there a guess where the edge is?}
    G -- yes --> K[Look at the guess: 28 points]
    K -- wrong --> B
    K -- right, and trusted --> OK[Edge found]
    K -- right, not trusted --> K2[Look again, further out: 28 points]
    K2 -- right --> OK
    K2 -- wrong --> B
    G -- no --> B[Both border lines: 14 points]
    B -- both are picture --> F[No bars in this direction]
    B -- not both bar --> X[Cannot tell]
    B -- both are bar --> D[Line at 2,500: 5 points]
    D -- not picture --> X
    D -- picture --> H[Halve the distance: 8 times 5 points]
    H --> C1[Confirm close to the edge: 28 points]
    C1 -- wrong --> X
    C1 -- right --> C2[Confirm half way into the bar: 28 points]
    C2 -- wrong --> X
    C2 -- right --> OK
```

First this runs for rows, then for columns.

**1. Border lines.** One line 120 units from the top and one 120 from the bottom (`BORDER`, 26 lines
of a 4K picture). Thinner bars are treated as none. Both lines are asked together: both picture means
no bars, both bar means go on, anything else means "cannot tell".

**2. The deepest place.** One line at 2,500 units (`DEEPEST`). It must be picture. That is the bar of a
picture 3.56 times as wide as high; wider ones are not looked for.

**3. Bisection.** The edge lies between 120 (bar) and 2,500 (picture). The middle is asked, and one
half falls away. After 8 rounds 10 units are left or less (`EXACT`, about two lines of 4K). Only the
top (or left) side is searched, because the confirmation checks both.

**4. The blur.** 8 units are added (`BLUR`), so the edge is set a little inside the picture. The first
lines beside a bar are dimmed by it: in one 2.39:1 film the picture was black at 1,270, dim at 1,290
to 1,310 and normal from 1,350 on (measured). Without the 8 units a dim line could stay.

**5. First confirmation**, close to the edge. Four full lines at once:

```
 screen edge ---------------------------------- 0
     bar          line at edge - 24   must be bar
 ============== edge ==========================
     picture      line at edge + 24   must be filled
        ...
     picture      line at 10,000 - edge - 24   must be filled
 ============== 10,000 - edge ==================
     bar          line at 10,000 - edge + 24   must be bar
```

24 units (`MARGIN`, about 5 lines of 4K) is clear of the blur that enlarging a small stream leaves.

**6. Second confirmation**, about 0.6 s later: again the two lines inside, but now the lines half way
into the bar. A dark scene would have to look right twice, on both sides. If this step fails, the
place is kept as `suspect` and is the guess for the next attempt.

**7. Columns.** The same for left and right, with lines that run only between the rows found. Two
shortcuts, because bars on all four sides are rare:

- If bars above and below are certain, sides that cannot be told count as picture.
- If the film is known, has bars above and below and none at the sides, the sides are not asked about.

### What it costs

From the current code, with bright test pictures and 22.5 ms for each point:

| Case | Points | Time |
|---|---:|---:|
| Full, nothing known before | 28 | 0.6 s |
| Bars, nothing known before | 129 | 2.9 s |
| Bars, the guess is right but not trusted | 70 | 1.6 s |
| Bars, the guess is right and trusted | 28 | 0.6 s |
| Trusted guess, but there are no bars now | 56 | 1.3 s |
| Trusted guess, but another shape now | 143 | 3.2 s |
| Bars on all four sides, nothing known | 230 | 5.2 s |

### How exact it is

The pass was run on every bar from 121 to 2,490 units (simulated, sharp edges, bright picture). It found
all of them. The answer lay 8 to 17 units inside the picture, 12 on average. That is 2 to 4 lines of
4K on each side. For a 2.39:1 film it means at most half a percent more zoom than needed. The error is
always on the picture's side, so no line of the bar stays.

Both bars must be equal. In the same run bars that differed by up to 15 units were accepted, and from
20 units on there was no answer.

A last rule sits in `ZoomController`: a zoom under 103 % is not switched on (`MIN_ZOOM`). So bars of
120 to about 145 units are found but left alone.

## 5. EdgeFinder: the memory and the pace

`EdgeFinder` keeps the result (`found`), decides when to measure next, and protects against wrong
moments. It has no clock and no Android in it: the caller passes the time.

### The states

```mermaid
stateDiagram-v2
    [*] --> Searching
    Searching --> Searching: cannot tell
    Searching --> Full: no bars
    Searching --> Bars: bars confirmed
    Full --> Full: still no bars
    Full --> Rival: bars turn up
    Rival --> Full: gone again
    Rival --> Bars: they stayed long enough
    Bars --> Zoomed: the zoom goes on
    Zoomed --> Zoomed: nothing left over
    Zoomed --> Searching: bars left, three times and proven
    Bars --> Searching: doubt() or reset()
    Zoomed --> Searching: doubt() or reset()
    Full --> Searching: doubt() or reset()
```

The names are for reading only. The code keeps them in `found`, `guess`, `trusted`, `rival`,
`checking` and `proving`.

### The pace

| Situation | Next attempt after | Constant |
|---|---|---|
| Cannot tell | 0.4 s | `RETRY_MS` |
| Cannot tell, more than 80 times in a row | 2 s | `QUICK_RETRIES`, `SLOW_RETRY_MS` |
| Found for the first time, no zoom on | 1 s | `FIRST_PAUSE_MS` |
| The same again | 2, 4, then 8 s | `LONGEST_PAUSE` |
| The same again, in the opening | never more than 2 s | `LONGEST_PAUSE_AT_FIRST` |
| Bars in a film that had none | 1 s in the opening, else 2 s | `RIVAL_PAUSE_MS` |
| Zoom on, nothing left over | 5 s | `CHECK_PAUSE_MS` |
| Zoom on, bars seen | 2 s | `STRIKE_PAUSE_MS` |
| Zoom on, after false alarms | 10, 20, 40, 80, at most 160 s | `LONGEST_CHECK_PAUSE` |

The slow pace after 80 failures exists because some pictures never tell, such as a menu left open over
one bar. A simulated hour of this cost about 75,000 points before and about 23,000 now. A film without
bars costs about 12,000 points an hour, an enlarged one about 14,000. Every question also makes the
maker's service write to the system log.

After any change of the zoom, measuring waits until the picture stands still: the length of the glide
plus 0.25 s when the chip zooms the film, plus 0.4 s for the other methods.

### Small differences

A new measurement within 0.4 % of the screen (`SAME`, 40 units) counts as the same, and the **first**
one stays. So the zoom does not follow every hair's breadth.

### The opening: the first 90 seconds

Logos, warnings and trailers in every shape come before a film (`OPENING_MS`). The 90 s begin with the
first look at a new film, and begin again after a doubt. In this time the app looks at least every 2 s.

It was added after a film in Prime Video. Its full-screen logo was measured first, the pauses had
already grown, and the zoom came about 15 s after the start (measured).

### Logos of 5 seconds, clips of a minute

Once the film is enlarged, the app cannot see that the bars are gone, because the picture then fills
the screen either way. So it must not zoom for bars that belong to a short clip. The rule
(`isOnlyAClip`):

> Bars that turn up in a film without bars must stay as long as the full picture was seen before them,
> but at most 5 s if they first appeared in the opening (`LONGEST_LOGO_MS`), and at most 60 s later on
> (`LONGEST_CLIP_MS`).

What counts is when the bars **first appeared**. A film that starts at the very end of the opening
would otherwise wait a full minute. A test found this fault.

Time from the first frame with bars to the decision (simulated, bright picture):

| Full picture before the bars | Bars believed after |
|---|---|
| 1 to 5 s | 3 to 9 s |
| 8 to 85 s | 10 to 12 s |
| 95 s and more | 63 to 69 s |

If the very first answer for a film is "bars", it is believed at once. There was no full picture
before it, so the rule does not apply.

### Bars left over under the zoom

A film may become wider after the zoom went on, for example from 2.00:1 to 2.39:1. Then thin bars are
left. `EdgePass.leftovers` looks at three full lines, 21 points: both borders and the middle. Bars are
left when both borders are bar and the middle is filled.

One such look proves nothing, because a night scene looks the same. So:

1. Three looks in a row must say it (`STRIKES`), 2 s apart.
2. **Proving:** at the third, a whole `EdgePass` runs on the enlarged picture. It must find bars above
   and below with a real edge. A dark scene has none.
3. Only then `doubt()` is called: the zoom goes off and the film is measured again.
4. If proving fails, the zoom stays, and the next look comes 2 s later.

In one simulated run the doubt came about 13 s after the film had become wider, and the new shape was
known 3 s later. If the new measurement gives the old shape, it was a false alarm, and the looks get
rarer.

Without the proving step, night scenes of 20 s took the zoom off in 50 of 50 simulated films. With it,
in none.

Two things are left out on purpose:

- Side bars are not looked for under a zoom.
- If the viewer chose a **Size** under 100 %, thin bars are meant to stay. `ZoomMath.leavesBars` then
  stops all looks. Without it the zoom went off 86 times in 10 simulated minutes.

### Doubt, reset, cancel

| Call | When | What stays |
|---|---|---|
| `cancel` | The zoom changed, or no answer came | Everything found. Next attempt in 0.4 s |
| `doubt` | Something hints at another picture | The old place, as a **trusted** guess: one look confirms it |
| `reset` | A new film or another app | Nothing, except a place handed in as a guess that is **not trusted** |

After `doubt` and `reset` the result is empty, so the zoom comes off until there is an answer.

`ZoomController` remembers the last place for each title and each app (`lastEdges`, up to 60 entries,
in memory only). It is the guess after a `reset`. The next episode is then measured with 70 points
instead of 129.

## 6. When the stream or the film changes

Two events look alike to the video chip:

- the stream gets **sharper or coarser**: the same film goes on, and the zoom must stay;
- the **next film** starts: the old zoom may cut into it, and the bars must be checked.

In both cases the system shows the film whole again. The helper notices this and puts the zoom back.
It looks every 0.2 s for the first two minutes of a zoom and again after each loss, else every second.
It also counts these losses. The app asks for the count about every 3.6 s (`lost=` in the answer to `FILM`).
When it went up, "the stream began anew".

If the app in front tells the title, nothing else is needed: a new title is a new film
(`measureFirst`), and the same title is the same film. The rest of this section is about **apps that
tell no title**.

### SameStream: the same film or the next one?

[SameStream.kt](../app/src/main/java/com/isa/framextv/service/SameStream.kt) decides with two facts:

- A change of quality leaves the film's **layer** in place and does not interrupt playback.
- The next film gets a **new layer**, or playback starts anew.

```mermaid
flowchart TD
    N[The stream began anew] --> P{Does it play, with sound, and did playback start 15 s ago or more?}
    P -- no --> C[Check the bars]
    P -- yes --> O{Is the layer known on which the bars were measured?}
    O -- no --> C
    O -- yes --> L[Read the layer table again]
    L --> W{What does it show?}
    W -- another layer --> C
    W -- same layer, other shape --> C
    W -- nothing, for 5 s --> C
    W -- same layer, same shape --> Z[The zoom stays]
```

| Detail | Value | Why |
|---|---|---|
| Playback started shortly before | 15 s (`START_MS`) | The next film may use the same layer. YouTube did this (measured); only the stop in the sound gave it away |
| Longest wait for the layer table | 5 s (`LONGEST_WAIT_MS`) | So long the zoom may be the wrong one |
| The same shape | Within 2 % (`SAME_SHAPE`) | A sharper picture keeps its shape. A trailer and its film often do not |
| Look from before the news | Does not count | It may still show the last film's layer |
| Another layer within 15 s after "the same" | Check after all | For a moment both films have a layer |
| Sound comes back after silence | Counts as a start of playback | Some apps say "playing" while they load the next film |

**Measured:** before `SameStream`, a step to 4K in Prime Video took the zoom off for 1.8 s. With it,
Disney+ went through two such steps and the log said each time:
`the stream began anew in the same layer; the zoom stays`. Prime Video was not seen going through
such a step again.

### LayerIdentity: which layer is it?

The name of a layer is not enough. Up to Android 12 a new layer gets the lowest free number, so the
next film's layer is often again called `...#0`. Netflix even showed two layers of the same name at
once. [LayerIdentity.kt](../app/src/main/java/com/isa/framextv/sense/LayerIdentity.kt) solves it like this:

| System | Identity |
|---|---|
| Android 13 and newer | The layer's name. Its number is counted up for the whole system |
| Older, with MediaTek's composer | The number in the chip's own list in the same dump, for example `HWC Layer :40`. It only goes up, and stays when the stream changes its size, for tunneled video too (measured) |
| Anything else | None. Then every new stream is checked |

The two lists must agree in number, order, kind and place of the layers. If not, no layer gets an
identity.

### StreamChecks: not too often

A check takes the zoom off, measures, and puts it on again. From the settings that is about 2 s:
0.3 s glide out, 0.25 s pause, 0.6 s measuring, 0.9 s glide in. `StreamChecks` limits this to **2
checks in a row** that find nothing new (`MOST`). After that there is one only if the last was 5
minutes ago or more (`AGAIN_MS`). A new film, a fresh start of playback, or another shape brings all
checks back.

The check runs only without a title, with the choice Auto, and while a zoom is on
(`ZoomController.checkBars`).

### SurfaceMoves: the video changes its place

With **no zoom on**, a video that moves is most likely another one: the film after the trailer in a
menu. [SurfaceMoves.kt](../app/src/main/java/com/isa/framextv/service/SurfaceMoves.kt) then asks for a
new measurement.

- A move is more than 0.5 % of the screen, or a change between tunneled and not tunneled.
- After a move there is a pause: 3 s, doubled each time, at most 96 s. Otherwise a video that wobbles
  between two sizes would be measured without end.
- A move that comes in the pause is not forgotten, only put off.
- A place that is unknown for a moment is no move.
- A new start of playback clears the pause.

Under a zoom the place alone says nothing, so the app only remembers it.

### When everything is forgotten

| Event | What happens |
|---|---|
| Another app in front, or a new title | `measureFirst`: forget, keep the zoom off until the layers have been read (at most 4 s), measure |
| Playback starts in an app without a title | The same, unless the film was only paused and the zoom stayed on through it |
| The film leaves the screen or shrinks into a preview | `Detection.forgetIfFilmLeft`: its bars are forgotten |
| The surface moves under a zoom that hides how | `measureAgain`: zoom off, measure |
| Playback goes on, no title, picture was full | `doubt`. It costs nothing, because no zoom is on. Kept, "full" would hold the next film's bars back for up to a minute |

## 7. The screenshot path

This path is used where points cannot be measured: on other brands and on the emulators, from
Android 11 on. It is the older half of the detection and works on its own.

**One picture** ([BarDetector.kt](../app/src/main/java/com/isa/framextv/core/BarDetector.kt)):

1. The screenshot is shrunk to at most 480 x 540. It is finer in height, because most bars are above
   and below.
2. A pixel is black up to a brightness of 24.
3. If at most 12 % of the frame is brighter, the frame is "dark" and says nothing.
4. A bar line may hold 5 % brighter pixels. In a picture line beside it at least 65 % of the pixels
   must be brighter than black. Subtitles do not reach that.
5. A bar must be at least 1.5 % of the frame.
6. An unclear side is settled by the side across from it, never by a guess.
7. Pages with cards, and dialogs of one grey, are turned down.

**Many pictures** (`BarTracker` in the same file):

| Change | Needed |
|---|---|
| First answer "no bars" | 2 looks over 1 s |
| Equal bars on two opposite sides | 3 clear looks over 2 s |
| Any other shape | 5 looks over 6 s |
| The picture is larger than thought | 2 looks in a row. This gives something back, so it may be quick |
| The screen counts as black ("blind") | 3 dark looks over 2 s |
| "No bars" is given up | After 10 s of black |

**The pace** (`ShotPacer`): about every 1.2 s at first, after 10 looks without news about every 5 s,
and without a zoom after 5 more minutes about every 10 s.

**Under a zoom** a screenshot may show the whole frame or only the enlarged part. That depends on the
zoom method and the Android version. [ShotCalibrator.kt](../app/src/main/java/com/isa/framextv/service/ShotCalibrator.kt)
finds out by comparing, and the app remembers the answer until the next system update.

## 8. Known limits

| Limit | What the viewer sees | Status |
|---|---|---|
| **A film that opens up under the zoom** (from 2.39:1 to full screen, or a wide trailer before a full-screen film) | The picture stays cut until a new title, a new stream or another app | Not solved. Simulated: 293 of 300 films with a wide opening and a full-screen rest stayed too large, 97 % of the time |
| A film that changes shape again and again | Zoomed for its widest part, so the other parts lose a little at the edges. Simulated for 1.90:1 with 2.39:1 parts: too large 52 % of the time | Same cause |
| A dark film | The zoom comes late. Simulated for dark 2.39:1 films: 16 s in the middle case, 73 s in the slow 5 % | On purpose: a wrong zoom is worse than a late one |
| A long full-screen opening | The zoom comes when the wide picture has stayed 5 s. One video on YouTube took about 28 s (measured) | On purpose |
| Bars of different size above and below, or on one side only | No answer from measuring, so no zoom | On purpose |
| Bars at the sides that are grey instead of black | Taken for picture, so the bars stay | Simulated only. Rows have the correction, columns do not |
| Bars brighter than 8 | Taken for picture | Simulated only |
| A film with a hard, straight, equal dark band above and below | Taken for bars | Cannot be told apart |
| A clip with bars longer than a minute in a film without bars | It is zoomed, and the full picture after it stays cut | Follows from the 60 s rule and the first limit |
| A menu, a list or a note over the film | It is part of what is measured. Usually "cannot tell" | Harmless in the tests |
| Bars under 1.2 % on each side | Not found | On purpose. Under about 1.45 % they are found but not zoomed |
| Points cannot be measured for a while | Screenshots are used, and they stall a 4K film on this projector | From the code |

The first limit is the most important one. A rule that compared screenshots with the measured picture
(`OpenedUp`) was in the app for about half an hour on 25 December 2026. In one evening's log it took
the zoom off three times, at least twice for nothing, and its screenshots made the 4K film stall. It
was removed. **Do not bring it back on this device.** A better idea needs another signal. Two guesses,
not tried: take the zoom off for a moment at a long black pause, or find out whether the service can
read a point before the chip's zoom.

## 9. How it was tested

### On the projector (measured)

What the app found by itself on 25 December 2026, in normal use:

| App | Edge in units | Shape | Zoom |
|---|---:|---:|---:|
| Netflix | 1,233 | 2.36:1 | 133 % |
| Aha | 1,272 to 1,280 | 2.38 to 2.39:1 | 134 % |
| ZEE5 | 1,289 | 2.39:1 | 135 % |
| Disney+ with Hulu | 1,270 to 1,289 | 2.38 to 2.39:1 | 134 to 135 % |
| Prime Video | 1,261 to 1,289 | 2.38 to 2.39:1 | 134 to 135 % |
| YouTube | 1,280 to 1,289 | 2.39:1 | 134 to 135 % |
| Apple TV (its own smaller window) | 972 | 2.21:1 | 124 % |

Films without bars were left alone in several of these apps. The zoom depends on the video, not on
the app. These are single films, not a statistic.

### Unit tests

| Test | Tests | What it covers |
|---|---:|---|
| [EdgeFinderTest](../app/src/test/java/com/isa/framextv/core/EdgeFinderTest.kt) | 32 | Shapes, dark scenes, logos, subtitles, menus, pace, clips, leftovers |
| [SpotMeterTest](../app/src/test/java/com/isa/framextv/helper/SpotMeterTest.kt) | 5 | A chip that answers one frame late, one that hangs, one that is slow |
| [SameStreamTest](../app/src/test/java/com/isa/framextv/service/SameStreamTest.kt) | 13 | Every order of news, looks, sound and silence |
| [LayerIdentityTest](../app/src/test/java/com/isa/framextv/sense/LayerIdentityTest.kt) | 6 | Real layer tables of the projector |
| [SurfaceMovesTest](../app/src/test/java/com/isa/framextv/service/SurfaceMovesTest.kt) | 7 | Moves, wobbling videos |
| [DetectionTest](../app/src/test/java/com/isa/framextv/service/DetectionTest.kt) | 57 | Order of the sources, previews, `StreamChecks`, the other small rules |
| [BarDetectorTest](../app/src/test/java/com/isa/framextv/core/BarDetectorTest.kt), [BarTrackerTest](../app/src/test/java/com/isa/framextv/core/BarTrackerTest.kt), [ShotCalibratorTest](../app/src/test/java/com/isa/framextv/service/ShotCalibratorTest.kt) | 56, 50, 10 | The screenshot path |

The most important test is `whateverTheSceneTheAnswerIsNeverWrong`: 6,000 scenes of random light and
dark blocks that keep changing. "Cannot tell" is allowed. A wrong size is not.

Two tests use random numbers without a fixed seed: `barsThatAreNotQuiteBlackAreFound` and
`aCoarseStreamMayLiftTheBarsByOne`. An earlier form of the first failed about once in ten runs. The
present form asks for 10 good answers in 40, and did not fail in 2,000 repeats.

### Simulated films

A simulator played whole films of 25 minutes to the real `EdgeFinder`: scenes of random length, fades,
night scenes, flat animation, dark corners, credits. The table is from the current code, with 300
films of each kind. The simulator was a throwaway test and is **not in this project**. It knows
nothing of titles, layers and new streams, so section 6 is not part of it.

| Kind of film | Zoom right after: middle case | slow 5 % | Time too large | Time too small |
|---|---:|---:|---:|---:|
| Ordinary, 2.39:1 | 3.3 s | 17.5 s | 0 % | 0.4 % |
| Dark, 2.39:1 | 16.4 s | 73 s | 0 % | 1.6 % |
| Flat animation, 2.39:1 | 3.3 s | 23 s | 0 % | 0.5 % |
| Ordinary, 1.85:1 | 3.3 s | 21 s | 0 % | 0.5 % |
| Dark, 4:3 | 31 s | 147 s | 0 % | 3.1 % |
| Bars of 3 to 4 instead of 0 | 3.3 s | 25 s | 0 % | 0.6 % |
| Age rating, logo and progress line over it | 10.5 s | 29 s | 0 % | 0.9 % |
| Full-screen opening of 8 to 40 s, then 2.39:1 | - | - | 0 % | 1.0 % |
| No bars, with clips in other shapes | - | - | 0 % | 0 % |
| Wide opening, then full screen | - | - | **97 %** | 0 % |
| 1.90:1 with parts in 2.39:1 | 3.3 s | 19.5 s | **52 %** | 2.6 % |

"Too large" means the picture is cut more than needed. "Too small" means bars can be seen. The two bold
numbers are the first limit in section 8. What the simulator found, and what changed because of it:

| Fault found | Before | After |
|---|---|---|
| A clip with bars switched the zoom on for good | 85 % of the time too large | 0 % |
| Dark top and bottom took the zoom off, in animation | About 5 times an hour | 0.03 times |
| Bars of 3 to 4 were taken for picture | Never zoomed | Zoomed after 3.3 s in the middle case |

The emulators have no such service. They test the screenshot path and the surface, not the points. How
to run everything: [development.md](development.md).

## 10. How to change it safely

### Rules that must stay true

1. **"Cannot tell" is a good answer.** A missing answer costs seconds. A wrong one cuts the film, and
   under the zoom nothing notices it.
2. **Never answer from one side or one moment.** Both sides, and two looks for a place that is new.
3. **`MARGIN` must be larger than `EXACT + BLUR`** (24 against 18). Otherwise the outer line of the
   first confirmation may lie in the picture, and good edges are turned down.
4. **`CLEAR` must be larger than `LIT`.** The gap keeps soft fades out.
5. **At most 28 points in one step.** The question must fit on one line of 512 bytes and be answered in
   under 3 s. `EdgeFinderTest` checks the number and `HelperCommandsTest` the length. No test checks
   the time.
6. **The limits must stay in order:** time for 28 points < `SpotMeter.LIMIT_MS` (3 s) <
   `EdgeFinder.LOST_MS` (5 s).
7. **`PLACES` and `ENDS` belong together.** `ENDS` holds numbers of places. The rule "all but two
   points" in `isFilled` was made for 7.
8. **Keep `EdgeFinder`, `EdgePass`, `SameStream`, `SurfaceMoves` and `StreamChecks` free of Android and
   clocks.** That is why they can be tested.
9. **No screenshots where points can be measured.**
10. **Raise `edgeRound` in `ZoomController` whenever a running measurement becomes useless.** Late
    answers are dropped by it.

### What each number trades

| If you want | Change | Price |
|---|---|---|
| A faster zoom after a full-screen opening | `LONGEST_LOGO_MS` down | A short logo with bars may zoom a film that has none, and it stays cut |
| To follow a change of shape sooner | `LONGEST_CLIP_MS` down | Clips in a documentary are zoomed |
| Fewer calls to the service | The pauses up | Everything comes later |
| A closer edge | `EXACT` or `BLUR` down | One more round of 5 points, or a dim line that stays |
| Answers in darker scenes | `CLEAR` down, or fewer filled points | Dark scenes pass for edges |

### Steps

1. Write the failing case first, as a `Scene` in `EdgeFinderTest`: bars, light, and things drawn over it.
2. Change the code.
3. Run the tests for this part, then all of them:

   ```bash
   ./build.sh :app:testDebugUnitTest --tests '*EdgeFinderTest*'
   ./build.sh :app:testDebugUnitTest
   ```

4. For a change of a threshold or a pause, unit tests are not enough. Play many random films to the
   finder and compare before and after: time too large, time too small, and how often the zoom goes
   off. The model is easy to write again: points at 22.5 ms, the picture enlarged by the present
   zoom, 0.4 s of rest after each change.
5. Try it on the projector with a bright film with bars, a dark one, one without bars, and one app
   without titles. Do not take screenshots meanwhile.

### Looking at a running device

The state dump ([development.md](development.md)) has four lines for this part:

| Line | Shows |
|---|---|
| `edges:` | The place found, whether points can be measured, time to the next look, failures, new streams, checks for nothing |
| `stream:` | The layer the bars were measured on |
| `video surface:` | The surface's place, preview, tunneled, gone |
| `detected:` | The final answer and its source |

In the log (tag `FrameX`) these lines tell the story: `measured picture: ...`, `zoom ... -> ... (edges)`,
`the stream began anew in the same layer; the zoom stays`, `the picture cannot be measured: ...`.

To read points by hand there is the probe [Points.java](../tools/dev/probes/Points.java): `lag` shows how
long an answer takes to follow, `paced` reads points one by one with a pause, `at` repeats one point.
`scan` does not wait between points. Its answers trail behind unless each point is repeated.
