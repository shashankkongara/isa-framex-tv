package com.isa.framextv.service

import com.isa.framextv.core.BarTracker
import com.isa.framextv.core.EdgeFinder
import com.isa.framextv.core.FrameReading
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.data.Settings
import com.isa.framextv.engine.EngineId
import com.isa.framextv.engine.HelperCommands
import kotlin.math.abs

/** What a look at the screen can be trusted for, given the zoom that was on when it was taken. */
enum class Look {
    /** No zoom has been on screen for a moment: the look shows things as the app drew them. */
    CLEAN,

    /** A zoom is on and has stopped moving. */
    ZOOMED,

    /** The zoom is changing, or has only just stopped: the look is worth nothing. */
    MOVING,
}

/** Follows the zoom on screen so that every look can be labelled [Look]. */
class ScreenWatch {

    /** The zoom last seen on screen. */
    var zoom: ZoomSpec = ZoomSpec.IDENTITY
        private set

    private var changedAt = LONG_AGO
    private var glideMs = 0L

    /** Takes the zoom the engine holds at [nowMs]. Returns true when it differs from the last one. */
    fun observe(current: ZoomSpec, nowMs: Long, glideMs: Long): Boolean {
        if (current.closeTo(zoom)) return false
        zoom = current
        changedAt = nowMs
        this.glideMs = glideMs
        return true
    }

    /** When the zoom last seen will have stopped moving. */
    val quietAtMs: Long get() = changedAt + glideMs + QUIET_MS

    /** What a look taken at [nowMs] is worth. */
    fun look(nowMs: Long): Look = when {
        nowMs < quietAtMs -> Look.MOVING
        zoom.isIdentity -> Look.CLEAN
        else -> Look.ZOOMED
    }

    companion object {
        /** How long after a zoom has stopped moving the screen is given to catch up. */
        const val QUIET_MS = 400L
        private const val LONG_AGO = Long.MIN_VALUE / 4
    }
}

/**
 * Says when the compositor's layer table may be read. Reading it is costly on older Android, so
 * there it is read when something happened and otherwise seldom.
 */
class ProbePacer(private val everyMs: Long) {

    private var lastAt = LONG_AGO
    private var asked = true
    private var flyingSince = NOT_FLYING

    /** How many reads in a row found nothing new. */
    private var quietReads = 0

    /** Something happened that may have moved the video: read at the next chance. */
    fun event() {
        asked = true
        quietReads = 0
    }

    /** True when a read should start at [nowMs]. */
    fun due(nowMs: Long): Boolean {
        if (flyingSince != NOT_FLYING && nowMs - flyingSince < LOST_MS) return false
        if (nowMs - lastAt < MIN_GAP_MS) return false
        val every = if (quietReads >= QUIET_READS) everyMs * QUIET_STRETCH_PERCENT / 100 else everyMs
        return asked || nowMs - lastAt >= every
    }

    /** A read was started at [nowMs]. */
    fun started(nowMs: Long) {
        asked = false
        lastAt = nowMs
        flyingSince = nowMs
    }

    /** The read came back. */
    fun finished() {
        flyingSince = NOT_FLYING
    }

    /**
     * What the last read was good for: [quiet] when it was made with no zoom on and found nothing
     * new. After a row of those, reads get rarer until the next [event]. Reads under a zoom never
     * count as quiet: there a video that shrinks into a menu has to be noticed soon.
     */
    fun result(quiet: Boolean) {
        if (quiet) quietReads++ else quietReads = 0
    }

    companion object {
        private const val LONG_AGO = Long.MIN_VALUE / 4
        private const val NOT_FLYING = -1L
        private const val MIN_GAP_MS = 1_000L
        private const val QUIET_READS = 10
        private const val QUIET_STRETCH_PERCENT = 250

        /** A read with no answer after this long is given up. */
        const val LOST_MS = 10_000L

        /** How often to read with nothing having happened, on Android API level [sdk]. */
        fun intervalFor(sdk: Int): Long = if (sdk >= 34) 2_000L else 6_000L
    }
}

/**
 * Says when the next screenshot is worth its cost. Each one copies the whole screen, and most
 * films never change shape, so once nothing new has been seen for a while they get rarer. Any news
 * brings the quick pace back. The caller looks about once a second and asks [due] each time.
 */
class ShotPacer {

    private var lastAt = LONG_AGO
    private var quietShots = 0
    private var quietSince = 0L

    /** Something happened that may have changed the picture: take the next ones quickly again. */
    fun event() {
        quietShots = 0
        lastAt = LONG_AGO
    }

    /** True when a screenshot should be taken at [nowMs]. [zoomed]: a zoom is on, so a wrong answer cuts the film. */
    fun due(nowMs: Long, zoomed: Boolean): Boolean {
        val gap = when {
            quietShots < QUIET_SHOTS -> 0L
            zoomed || nowMs - quietSince < LONG_QUIET_MS -> SLOW_MS
            else -> SLOWEST_MS
        }
        return nowMs - lastAt >= gap
    }

    /** A screenshot was asked for at [nowMs]. */
    fun taken(nowMs: Long) {
        lastAt = nowMs
    }

    /** What the screenshot of [nowMs] was good for. [news]: it changed or contradicts what is known, or nothing is known yet. */
    fun result(nowMs: Long, news: Boolean) {
        if (news) {
            quietShots = 0
        } else if (quietShots++ == 0) {
            quietSince = nowMs
        }
    }

    companion object {
        private const val LONG_AGO = Long.MIN_VALUE / 4

        /** So many screenshots without news before they get rarer. */
        const val QUIET_SHOTS = 10

        /** The gap then, and the one after [LONG_QUIET_MS] without news. A little under 5 and 10 seconds, to fit the caller's pace. */
        const val SLOW_MS = 4_500L
        const val SLOWEST_MS = 9_300L
        const val LONG_QUIET_MS = 5 * 60_000L
    }
}

/** Where the picture is, and how that was found. */
data class Detected(
    /** The picture's place as fractions of the un-zoomed screen. */
    val rect: PictureRect,
    /** The kind of evidence [rect] rests on. */
    val source: Source,
) {
    /** The kinds of evidence. */
    enum class Source {
        /** Black bars measured on the projected picture itself. */
        MEASURED,

        /** Black bars seen in the screen's pixels. */
        PIXELS,

        /** The place of the video surface, without looking at pixels. */
        GEOMETRY,
    }
}

/** The rules that turn the two kinds of evidence into one answer. */
object PictureRule {

    /**
     * [measured] is what the projector itself was asked, where it can be: the surest there is.
     * [steady] and [blind] are the pixel detector's answer, [geometry] the video surface's place.
     * Pixels win when they say anything, a full frame included: something drawn where the bars
     * would be is a menu or an overlay. Geometry is used when the pixels are black or undecided.
     */
    fun combine(
        steady: PictureRect?,
        blind: Boolean,
        geometry: PictureRect?,
        measured: PictureRect? = null,
    ): Detected? = when {
        measured != null -> Detected(measured, Detected.Source.MEASURED)
        steady != null && !blind -> Detected(steady, Detected.Source.PIXELS)
        geometry != null -> Detected(geometry, Detected.Source.GEOMETRY)
        else -> null
    }

    /**
     * True when the video surface is a preview inside a menu, not a film: it is small, or it is not
     * placed the way a film is. A film fills the screen in one direction and sits in the middle in
     * the other; a large trailer in the corner of a menu does neither.
     */
    fun isPreview(geometry: PictureRect?): Boolean {
        if (geometry == null) return false
        if (geometry.width < PREVIEW_SIDE || geometry.height < PREVIEW_SIDE) return true
        val fillsWidth = geometry.left <= EDGE && geometry.right >= 1f - EDGE
        val fillsHeight = geometry.top <= EDGE && geometry.bottom >= 1f - EDGE
        if (!fillsWidth && !fillsHeight) return true
        return abs(geometry.centerX - 0.5f) > OFF_CENTRE || abs(geometry.centerY - 0.5f) > OFF_CENTRE
    }

    /** A video surface narrower or lower than this part of the screen is a preview. */
    const val PREVIEW_SIDE = 0.5f

    /** How far from the screen's edge a surface may end and still count as reaching it. */
    private const val EDGE = 0.02f

    /** A film's surface is in the middle to within this. */
    private const val OFF_CENTRE = 0.03f
}

/** Picks the zoom method for what is on screen, where the viewer left that to the app. */
object MethodRule {

    /**
     * The method to prefer: an [EngineId] key, or [Settings.ENGINE_AUTO] for the usual order.
     *
     * [chosen] is what the viewer set; anything but automatic is final. The oversize form is
     * preferred in two cases where the crop form, otherwise the first choice, falls short:
     *
     * - [sideband]: tunneled video does not go through the buffers the crop form cuts. The menus
     *   would grow and the film would keep its bars.
     * - the zoom follows bars seen on screen ([followsPixels]), and screenshots show only the
     *   zoomed part under crop ([cropWhole] is not true) but are not known to do so under oversize
     *   ([oversizeWhole] is not false). Under crop nothing could then notice a film that opens up
     *   to the full screen, and half of it would stay cut off to its end.
     *
     * [followsPixels] is null while nothing has been found; the method [now] in use then stays, so
     * that it does not change just as the zoom is coming off.
     *
     * Where the projector's video chip can be asked ([videoReady]) and the film runs through it
     * ([onChip], always so for tunneled video), the chip does it best: it enlarges the film and
     * leaves the menus alone. It only cuts into the film, though. A film whose bars are empty
     * screen around a smaller surface ([fillsScreen] is false) needs the crop form, which makes
     * the surface itself larger. The oversize form is then never right: such chips turn down a
     * picture that is larger than the panel.
     */
    fun prefer(
        chosen: String,
        now: String?,
        sideband: Boolean,
        videoReady: Boolean,
        onChip: Boolean,
        fillsScreen: Boolean,
        followsPixels: Boolean?,
        cropWhole: Boolean?,
        oversizeWhole: Boolean?,
    ): String {
        if (chosen != Settings.ENGINE_AUTO) return chosen
        val oversize = EngineId.DISPLAY_OVERSIZE.key
        if (videoReady && (sideband || onChip)) {
            return if (sideband || fillsScreen) EngineId.VIDEO.key else EngineId.DISPLAY_CROP.key
        }
        if (sideband) return oversize
        val blindUnderCrop = cropWhole != true && oversizeWhole != false
        return when (followsPixels) {
            true -> if (blindUnderCrop) oversize else Settings.ENGINE_AUTO
            false -> Settings.ENGINE_AUTO
            null -> if (now == oversize) oversize else Settings.ENGINE_AUTO
        }
    }

    /**
     * True when the video chip is to be counted on: its engine is [ready], or the link to the
     * helper is down ([linked] is false) and the helper last said in [displayInfo] that it has one.
     * When the link comes back the engines send the zoom again before anything is decided anew, so
     * the method must not have changed in the meantime.
     */
    fun isChipThere(ready: Boolean, linked: Boolean, displayInfo: String?): Boolean =
        ready || (!linked && HelperCommands.canZoomFilm(displayInfo))

    /**
     * True when the zoom has to come off before the method changes from [active] to [next]. A zoom
     * made for the film alone must not be handed on to a method that enlarges the whole screen:
     * the viewer who leaves the film would see the home screen jump.
     */
    fun isOffFirst(active: EngineId?, next: String): Boolean =
        active == EngineId.VIDEO && next != EngineId.VIDEO.key

    /**
     * True when the bars that were found can be zoomed away. The video chip ([zoomsEverything] is
     * false) only cuts into the film. Where the film's own surface does not fill the screen
     * ([fillsScreen]), the bars around it would stay and a part of the film would be lost as well.
     */
    fun canRemoveBars(zoomsEverything: Boolean, fillsScreen: Boolean): Boolean = zoomsEverything || fillsScreen
}

/**
 * Says when a stream that began anew is worth taking the zoom off for, to check the bars. It may
 * be the same film in another quality, which happens a few times in its first minute, or the next
 * film. So after a few checks for nothing there are no more, but not for the rest of the evening.
 */
class StreamChecks {
    /** How many checks in a row found nothing new. */
    var idle = 0
        private set
    private var lastAt = 0L

    /** The stream began anew at [nowMs]. True when the bars are to be checked now. */
    fun isDue(nowMs: Long): Boolean {
        if (idle >= MOST && nowMs - lastAt < AGAIN_MS) return false
        idle++
        lastAt = nowMs
        return true
    }

    /** Another film may be on: it has all its checks. */
    fun reset() {
        idle = 0
    }

    companion object {
        /** So often in a row a stream that begins anew is worth a check that finds nothing new. */
        const val MOST = 2

        /** So long after the last check there is always another one. */
        const val AGAIN_MS = 5 * 60_000L
    }
}

/** What a new piece of evidence did to what is remembered. */
enum class Outcome {
    /** Nothing new. */
    SAME,

    /** The answer changed. */
    CHANGED,

    /** The video moved in a way that cannot be measured while zoomed: forget and measure again. */
    FORGET,
}

/**
 * Remembers where the video surface is, from the compositor's layer table (best) and from the
 * accessibility tree. Each look is used according to the zoom that was on and the zoom method,
 * because a zoom changes what the two sources report in different ways.
 */
class GeometryMemory {

    private data class CropBase(val frame: PictureRect, val sourceWidth: Float, val sourceHeight: Float)

    private var layerRect: PictureRect? = null
    private var treeRect: PictureRect? = null
    private var cropBase: CropBase? = null
    private var misses = 0
    private var treeMoves = 0
    private var layerSeen = false
    private var layerGone = false

    /**
     * The video is tunneled past the compositor's buffers. Kept through [reset] until the next look
     * at a layer: a new film in the same app is most likely played the same way.
     */
    var isSideband = false
        private set

    /** The last looks at the un-zoomed screen answered the question where the video layer is, if anywhere. */
    var isLayerSettled = false
        private set

    /** The last look found no video layer. One such look proves nothing; the next one should come soon. */
    val isLayerInDoubt: Boolean get() = misses in 1 until MISSES_NEEDED

    /**
     * True when the app is showing its menus: it had a video layer before, and the looks at the
     * un-zoomed screen agree that there is none now. An app whose video never showed up as a layer
     * (it may draw it some other way) is given the benefit of the doubt.
     */
    val noVideo: Boolean get() = layerSeen && layerGone && treeRect == null

    /** The video surface's place as fractions of the un-zoomed screen, or null when not known. */
    val rect: PictureRect? get() = layerRect ?: treeRect

    /** Forget where the video is. What is known about how the app shows its video stays. */
    fun reset() {
        layerRect = null
        treeRect = null
        cropBase = null
        misses = 0
        treeMoves = 0
        layerGone = false
        isLayerSettled = false
    }

    /** Another app is in front: forget everything. */
    fun appChanged() {
        reset()
        layerSeen = false
        isSideband = false
    }

    /** The zoom on screen changed, so looks taken under the old one no longer compare. */
    fun zoomMoved() {
        cropBase = null
        treeMoves = 0
    }

    /**
     * What the accessibility tree says. It is not touched by a display zoom, and what the
     * magnifier does to its numbers has been taken out before they get here (SurfaceFinder).
     *
     * Under the crop zoom and the magnifier the layer table cannot be read for the video's place,
     * and a video that changes shape while still filling the zoomed screen does not show in it at
     * all. The tree does show it, so when the tree's rectangle moves there by more than 2 % while a
     * rectangle from the layer table is being trusted, that one is stale: forget and measure again.
     */
    fun onTree(seen: PictureRect?, look: Look, engine: EngineId?): Outcome {
        val usable = look == Look.CLEAN || (look == Look.ZOOMED && engine != null)
        if (!usable) return Outcome.SAME
        val next = seen?.let { tidy(it) }
        val before = treeRect
        val layerIsBlind = isCutOff(look, engine) && layerRect != null
        if (layerIsBlind && before != null && next != null && !before.closeTo(next, CHANGE)) {
            // One odd look at the tree is not the video moving.
            return if (++treeMoves < MOVES_NEEDED) Outcome.SAME else Outcome.FORGET
        }
        treeMoves = 0
        if (alike(treeRect, next)) return Outcome.SAME
        treeRect = next
        return Outcome.CHANGED
    }

    /**
     * What the layer table says: the video layer's [frame] on the panel and the size of the part
     * of the video being shown, or a null [frame] when no video layer was found.
     *
     * The table describes the panel after the zoom. A clean look is used as it is. Under the
     * oversize zoom the frame maps back exactly through the part of the screen the zoom shows.
     * Under the crop zoom and the magnifier the frame is cut off at the panel's edges, so it only
     * serves to notice that something changed since the first look under this zoom (the frame, or
     * the shape of the part of the video being shown, by more than 2 %).
     *
     * [sideband] is true for tunneled video.
     */
    fun onLayer(
        frame: PictureRect?,
        sourceWidth: Float,
        sourceHeight: Float,
        look: Look,
        engine: EngineId?,
        zoom: ZoomSpec,
        sideband: Boolean = false,
    ): Outcome {
        if (look == Look.MOVING) return Outcome.SAME
        val cutOff = isCutOff(look, engine)
        val mappable = look == Look.CLEAN || (look == Look.ZOOMED && engine == EngineId.DISPLAY_OVERSIZE)
        if (frame == null) {
            // One failed read is not the video going away.
            if (++misses < MISSES_NEEDED) return Outcome.SAME
            return when {
                // With no look under this zoom to compare with, it still counts that the app had a
                // video layer, unless a clean look has already said that it is gone.
                cutOff -> if (cropBase != null || (layerSeen && !layerGone)) Outcome.FORGET else Outcome.SAME
                mappable -> {
                    val before = noVideo
                    layerGone = true
                    isLayerSettled = true
                    if (setLayer(null) == Outcome.CHANGED || noVideo != before) Outcome.CHANGED else Outcome.SAME
                }
                else -> Outcome.SAME
            }
        }
        misses = 0
        val returned = noVideo
        val otherKind = sideband != isSideband
        layerSeen = true
        layerGone = false
        isSideband = sideband
        val outcome = place(frame, sourceWidth, sourceHeight, look, engine, zoom)
        return if (outcome == Outcome.SAME && (returned || otherKind)) Outcome.CHANGED else outcome
    }

    private fun place(
        frame: PictureRect,
        sourceWidth: Float,
        sourceHeight: Float,
        look: Look,
        engine: EngineId?,
        zoom: ZoomSpec,
    ): Outcome {
        val cutOff = isCutOff(look, engine)
        if (!cutOff) isLayerSettled = true
        return when {
            look == Look.CLEAN -> setLayer(tidy(frame))
            look == Look.ZOOMED && engine == EngineId.DISPLAY_OVERSIZE -> setLayer(tidy(frame.within(zoom.visible())))
            cutOff -> {
                val now = CropBase(frame, sourceWidth, sourceHeight)
                val base = cropBase
                when {
                    base == null -> {
                        cropBase = now
                        Outcome.SAME
                    }
                    differs(base, now) -> Outcome.FORGET
                    else -> Outcome.SAME
                }
            }
            else -> Outcome.SAME
        }
    }

    /** True for a look under a zoom that cuts the layer table's frames off at the panel's edges. */
    private fun isCutOff(look: Look, engine: EngineId?): Boolean =
        look == Look.ZOOMED && (engine == EngineId.DISPLAY_CROP || engine == EngineId.MAGNIFY)

    private fun setLayer(next: PictureRect?): Outcome {
        if (alike(layerRect, next)) return Outcome.SAME
        layerRect = next
        return Outcome.CHANGED
    }

    /**
     * True when the video layer is laid out differently. The source counts by its shape, not its
     * size: a stream that switches to a sharper or coarser picture changes width and height by the
     * same factor, and that is no reason to take the zoom off and measure again.
     */
    private fun differs(a: CropBase, b: CropBase): Boolean {
        if (!a.frame.closeTo(b.frame, CHANGE)) return true
        val known = a.sourceWidth > 0f && a.sourceHeight > 0f
        val knownNow = b.sourceWidth > 0f && b.sourceHeight > 0f
        if (!known || !knownNow) return known != knownNow
        val shape = a.sourceWidth / a.sourceHeight
        val shapeNow = b.sourceWidth / b.sourceHeight
        return abs(shape - shapeNow) / shape > CHANGE
    }

    private fun alike(a: PictureRect?, b: PictureRect?): Boolean =
        if (a == null || b == null) a == b else a.closeTo(b, JITTER)

    /** Pulls edges that are a hair outside the screen back in; null when it is no picture at all. */
    private fun tidy(r: PictureRect): PictureRect? {
        val t = PictureRect(snap(r.left), snap(r.top), snap(r.right), snap(r.bottom))
        return t.takeIf { it.isValid() }
    }

    private fun snap(v: Float): Float = if (v > -SLACK && v < 1f + SLACK) v.coerceIn(0f, 1f) else v

    private companion object {
        const val MISSES_NEEDED = 2
        const val MOVES_NEEDED = 2
        const val CHANGE = 0.02f
        const val JITTER = 0.005f
        const val SLACK = 0.02f
    }
}

/**
 * Keeps the zoom off for a moment, until a look with no zoom on has measured the picture: after
 * the video moved under a zoom that hides how ([Outcome.FORGET]), and when another film or app
 * comes on.
 *
 * Without this only the automatic choice would un-zoom (it has nothing to go by any more); a
 * shape the viewer picked would stay on over whatever the app shows now, a small preview in a
 * menu included, because nothing would ever look at the un-zoomed screen.
 */
class Remeasure {

    private var since = NOT_WAITING

    /** The picture is not known any more at [nowMs]: wait for a clean measurement. */
    fun begin(nowMs: Long) {
        since = nowMs
    }

    /**
     * The panel opened, and with it the viewer's shape comes on, also where nothing has played yet.
     * If the video layer was not looked at so far ([settled] is false) nobody knows how the film is
     * shown: the zoom would first go to the wrong method and enlarge the whole screen. So it waits
     * for a look, provided one is possible ([canLook]) and no zoom is on that would go off for it
     * ([zoomed]). Returns true when it waits.
     */
    fun beginForPanel(nowMs: Long, zoomed: Boolean, canLook: Boolean, settled: Boolean): Boolean {
        if (zoomed || !canLook || settled) return false
        begin(nowMs)
        return true
    }

    /** A clean measurement came in, or there is nothing to wait for any more. */
    fun done() {
        since = NOT_WAITING
    }

    /** True while the zoom must stay off at [nowMs]. Gives up after [MAX_WAIT_MS], so a lost answer cannot keep the zoom off. */
    fun waiting(nowMs: Long): Boolean = leftMs(nowMs) > 0

    /** How long until the wait gives up by itself, or 0 when not waiting. */
    fun leftMs(nowMs: Long): Long =
        if (since == NOT_WAITING) 0L else (MAX_WAIT_MS - (nowMs - since)).coerceIn(0L, MAX_WAIT_MS)

    companion object {
        private const val NOT_WAITING = -1L

        /** The longest the zoom is kept off for a measurement that does not come. */
        const val MAX_WAIT_MS = 4_000L
    }
}

/** The pixel detector's memory, as [Detection] needs it. A seam so tests can stand in for it. */
interface PixelMemory {
    /** Where the pixels say the picture is, once enough looks agree. */
    val steady: PictureRect?

    /** The last looks were all black: the pixels cannot say anything. */
    val blind: Boolean

    /** Takes one look. Returns true when [steady] changed. */
    fun offer(reading: FrameReading, nowMs: Long): Boolean

    /** Forget everything. */
    fun reset()
}

/** [PixelMemory] kept by the real [BarTracker]. */
class TrackerMemory : PixelMemory {
    private val tracker = BarTracker()
    override val steady: PictureRect? get() = tracker.steady
    override val blind: Boolean get() = tracker.blind
    override fun offer(reading: FrameReading, nowMs: Long): Boolean = tracker.offer(reading, nowMs)
    override fun reset() = tracker.reset()
}

/**
 * Everything known about where the picture is: the pixel answer, the video surface's place, and
 * whether screenshots can be trusted while a zoom is on.
 */
class Detection(private val pixels: PixelMemory) {

    /** What a screenshot did. */
    data class PixelOutcome(
        /** The pixel answer changed. */
        val changed: Boolean,
        /** Non-null when this look settled whether screenshots stay whole under the zoom in use. */
        val learnedWhole: Boolean?,
    )

    /** The video surface's place. */
    val geometry = GeometryMemory()

    /** The picture's edges as the projector itself measures them. */
    val edges = EdgeFinder()

    /** The projector can measure them. Screenshots are then not needed. */
    var canMeasure = false

    private val calibrator = ShotCalibrator()

    /** Where the pixels say the picture is. */
    val steady: PictureRect? get() = pixels.steady

    /** The pixels are black. */
    val blind: Boolean get() = pixels.blind

    /** The combined answer, or null when nothing is known. */
    fun detected(): Detected? = PictureRule.combine(pixels.steady, pixels.blind, geometry.rect, edges.found)

    /** The video is only a preview inside a menu. */
    val isPreview: Boolean get() = PictureRule.isPreview(geometry.rect)

    /** The bars cannot be seen: the pixels are black and the video surface's place says nothing either. */
    val isUnseen: Boolean get() = blind && surfaceSaysNothing && !canMeasure

    /**
     * The same, or it will be: tunneled video is never in a screenshot. That is known within a
     * second, while it takes several dark looks to be sure of a black screen.
     */
    val cannotBeSeen: Boolean get() = (blind || geometry.isSideband) && surfaceSaysNothing && !canMeasure

    /** The projector is still measuring where the picture ends. */
    val isMeasuring: Boolean get() = canMeasure && edges.found == null

    private val surfaceSaysNothing: Boolean get() = geometry.rect?.isFull() != false

    /**
     * True when [reading] says something else than what is known, or nothing is known yet, so the
     * next look should not wait. A black screen on which nothing can be seen is no news either.
     */
    fun isNews(reading: FrameReading): Boolean {
        val known = pixels.steady ?: return !pixels.blind
        val seen = reading.picture ?: return false
        return !seen.closeTo(known, DIFFERENT)
    }

    /** Forget everything measured (new film, new app). What was learned about screenshots is kept by the caller. */
    fun reset() {
        pixels.reset()
        geometry.reset()
        calibrator.reset()
        edges.reset()
        filmAway = false
    }

    /** The film was not on screen at the last look: the app shows its menus, with or without a trailer in them. */
    private var filmAway = false

    /** Call after each look at the layers. Forgets the film's bars when it has just left the screen, and then returns true. */
    fun forgetIfFilmLeft(): Boolean {
        val away = isPreview || geometry.noVideo
        val left = away && !filmAway
        filmAway = away
        if (left) filmGone()
        return left
    }

    /** The film left the screen, and its bars with it. The next one must not be zoomed for them. */
    fun filmGone() {
        pixels.reset()
        calibrator.reset()
        edges.reset()
    }

    /** The zoom on screen changed. */
    fun zoomMoved() {
        geometry.zoomMoved()
        calibrator.newZoom()
    }

    /**
     * True when a screenshot taken now would be of use. [shotsWhole] is what is known about
     * screenshots under the zoom method in use: true, false, or null for "not learned yet".
     */
    fun wantsPixels(look: Look, zoom: ZoomSpec, shotsWhole: Boolean?): Boolean = when (look) {
        Look.CLEAN -> true
        Look.MOVING -> false
        Look.ZOOMED -> when (shotsWhole) {
            true -> true
            false -> false
            null -> calibrator.canTry && ShotCalibrator.canJudge(pixels.steady, zoom)
        }
    }

    /**
     * Takes one screenshot's reading. A clean look always counts. A look taken while zoomed counts
     * only when screenshots are known to stay whole; while that is unknown it is used to find out
     * and never changes the measurement.
     */
    fun onPixels(reading: FrameReading, nowMs: Long, look: Look, zoom: ZoomSpec, shotsWhole: Boolean?): PixelOutcome {
        when (look) {
            Look.MOVING -> return NOTHING
            Look.CLEAN -> {
                val known = pixels.steady
                if (known != null && reading.picture?.closeTo(known, DIFFERENT) == true) calibrator.barsSeenAgain()
                return PixelOutcome(pixels.offer(reading, nowMs), null)
            }
            Look.ZOOMED -> {
                if (shotsWhole == true) return PixelOutcome(pixels.offer(reading, nowMs), null)
                if (shotsWhole == false) return NOTHING
                val clean = pixels.steady
                if (clean == null || !calibrator.canTry || !ShotCalibrator.canJudge(clean, zoom)) return NOTHING
                return PixelOutcome(false, calibrator.offer(clean, zoom, reading))
            }
        }
    }

    private companion object {
        val NOTHING = PixelOutcome(changed = false, learnedWhole = null)

        /** The tracker's own limit for "the same picture". */
        const val DIFFERENT = 0.02f
    }
}
