package com.isa.framextv.hud

import com.isa.framextv.core.ZoomSpec
import kotlin.math.max
import kotlin.math.min

/**
 * Where an overlay view sits in the frame as apps drew it, so that once the whole screen is zoomed
 * it hangs in the top right corner of what the viewer sees, at its normal size and shape.
 *
 * [right] and [top] are where the view's top right corner goes, in pixels of the un-zoomed frame.
 * [scaleX] and [scaleY] shrink the view around that corner; the screen zoom then blows it up again.
 */
internal data class Placement(val right: Float, val top: Float, val scaleX: Float, val scaleY: Float)

/** Works out a [Placement]. Pure numbers, so it can be checked without a device. */
internal object OverlayPlacement {

    /** The gap between the view and the edge of the picture, as a share of what the viewer sees. */
    const val MARGIN = 0.05f

    /**
     * The placement for a view of [viewWidth] x [viewHeight] pixels on a frame of [frameWidth] x
     * [frameHeight] pixels that is zoomed by [zoom].
     *
     * A view too big to fit between the margins is made smaller, the same amount both ways, so it
     * is never cut off.
     */
    fun topRight(zoom: ZoomSpec, frameWidth: Int, frameHeight: Int, viewWidth: Int, viewHeight: Int): Placement {
        val z = zoom.clamped()
        val visible = z.visible()
        // On the wall the visible part fills the whole frame, so the room there is the frame less
        // a margin on each side, whatever the zoom.
        val roomX = frameWidth * (1f - 2f * MARGIN)
        val roomY = frameHeight * (1f - 2f * MARGIN)
        var fit = 1f
        if (viewWidth > roomX && roomX > 0f) fit = min(fit, roomX / viewWidth)
        if (viewHeight > roomY && roomY > 0f) fit = min(fit, roomY / viewHeight)
        return Placement(
            right = (visible.right - MARGIN * visible.width) * frameWidth,
            top = (visible.top + MARGIN * visible.height) * frameHeight,
            scaleX = fit / z.sx,
            scaleY = fit / z.sy,
        )
    }
}

/**
 * Follows the screen zoom while it glides from one zoom to the next.
 *
 * The zoom engine moves every number of the zoom (both scales and the centre) from old to new along
 * the same ease-in, ease-out curve. This does the same sum, so an overlay placed from [at] stays
 * still on the wall while the picture under it zooms.
 */
internal class ZoomGlide {

    private var from = ZoomSpec.IDENTITY
    private var to = ZoomSpec.IDENTITY
    private var startMs = 0L
    private var durationMs = 0L

    /** True when [zoom] is where the screen is, or where it is gliding to. */
    fun headsFor(zoom: ZoomSpec): Boolean = zoom.clamped().closeTo(to)

    /** The screen is at [zoom] now; nothing is moving. */
    fun jumpTo(zoom: ZoomSpec) {
        from = zoom.clamped()
        to = from
        durationMs = 0L
    }

    /**
     * The screen starts gliding to [zoom] at [nowMs] and takes [overMs]. Returns false, and changes
     * nothing, when that is where it is heading already.
     */
    fun glideTo(zoom: ZoomSpec, nowMs: Long, overMs: Long): Boolean {
        if (headsFor(zoom)) return false
        from = at(nowMs)
        to = zoom.clamped()
        startMs = nowMs
        durationMs = max(0L, overMs)
        return true
    }

    /** True while the zoom is still on its way at [nowMs]. */
    fun isMoving(nowMs: Long): Boolean = durationMs > 0L && nowMs - startMs < durationMs

    /** The zoom on screen at [nowMs]. */
    fun at(nowMs: Long): ZoomSpec {
        if (!isMoving(nowMs)) return to
        val t = ((nowMs - startMs).toFloat() / durationMs).coerceIn(0f, 1f)
        val eased = t * t * (3f - 2f * t)
        return ZoomSpec(
            sx = from.sx + (to.sx - from.sx) * eased,
            sy = from.sy + (to.sy - from.sy) * eased,
            cx = from.cx + (to.cx - from.cx) * eased,
            cy = from.cy + (to.cy - from.cy) * eased,
        )
    }
}

/**
 * What the quick panel and the status note know between them about the screen zoom.
 *
 * Word of the zoom comes two ways. The service announces a change as it makes it (through the
 * panel, or with a note): that says where the screen is going and when it set off. The host's
 * panel state only says which zoom is on screen, not since when. Pooling both means a note that
 * appears while the screen is gliding knows where the glide began, also when only the panel was
 * told about it.
 *
 * [clock] gives the time in milliseconds. It is handed in so that tests can bring their own.
 */
internal class ScreenZoom(private val clock: () -> Long) {

    private val glide = ZoomGlide()

    /** True when the glide on record is one the service announced, not one worked out from a state. */
    private var announced = false

    /** Whoever has something on screen that must move when the zoom does. */
    private val watchers = ArrayList<() -> Unit>()

    /** The zoom on screen at this moment. */
    fun now(): ZoomSpec = glide.at(clock())

    /** True while the screen is still gliding. */
    fun isMoving(): Boolean = glide.isMoving(clock())

    /** The service says the screen starts gliding to [zoom] now, taking [overMs]. */
    fun glidesTo(zoom: ZoomSpec, overMs: Long) {
        if (!glide.glideTo(zoom, clock(), overMs)) return
        announced = true
        tellWatchers()
    }

    /**
     * The host's state says [zoom] is on screen, with no word on since when.
     *
     * If that is no news, nothing happens. Nor while a glide the service announced is still
     * running: that word is fresher than a state that may not have caught up with it. Otherwise,
     * if something of ours is on screen, it glides over in [overMs] so it does not jump. With
     * nothing on screen the zoom is taken as reached: whatever appears next then shows up in its
     * final place instead of making a move the screen may not be making.
     */
    fun isAt(zoom: ZoomSpec, overMs: Long) {
        if (glide.headsFor(zoom)) return
        val now = clock()
        if (announced && glide.isMoving(now)) return
        announced = false
        if (watchers.isEmpty()) {
            glide.jumpTo(zoom)
        } else if (glide.glideTo(zoom, now, overMs)) {
            tellWatchers()
        }
    }

    /** [watcher] is called whenever the zoom starts to change, until [unwatch]. */
    fun watch(watcher: () -> Unit) {
        watchers.add(watcher)
    }

    /** Stops the calls to [watcher]. */
    fun unwatch(watcher: () -> Unit) {
        watchers.remove(watcher)
    }

    private fun tellWatchers() {
        // From a copy, so a watcher may leave while the others are still being told.
        for (watcher in watchers.toList()) watcher()
    }
}

/**
 * How see-through a status note is over its life: it fades in, stays, fades out, and is over
 * [durationMs] after [startMs].
 *
 * [startAlpha] is how visible the note already is at the start (0 for a new one). A note that
 * replaces one still on screen carries on from there, so it does not blink.
 */
internal class PillTimeline(private val startMs: Long, durationMs: Long, startAlpha: Float) {

    private val lifeMs = max(1L, durationMs)
    private val fadeMs = min(FADE_MS, lifeMs / 2L)
    private val firstAlpha = if (startAlpha.isNaN()) 0f else startAlpha.coerceIn(0f, 1f)
    private val endMs = startMs + lifeMs

    /** When the note has faded all the way in. */
    private val fadedInMs = startMs + ((1f - firstAlpha) * fadeMs).toLong()

    /** When the note starts to fade out. */
    val fadeOutStartMs: Long = endMs - fadeMs

    /** True once the note should be gone. */
    fun isOver(nowMs: Long): Boolean = nowMs >= endMs

    /** True while the note's look changes from one frame to the next. */
    fun isFading(nowMs: Long): Boolean = nowMs < fadedInMs || nowMs >= fadeOutStartMs

    /** 0 (invisible) to 1 (solid) at [nowMs]. */
    fun alphaAt(nowMs: Long): Float {
        if (nowMs >= endMs) return 0f
        val fadeIn = when {
            nowMs >= fadedInMs -> 1f
            nowMs <= startMs -> firstAlpha
            else -> firstAlpha + (1f - firstAlpha) * (nowMs - startMs).toFloat() / (fadedInMs - startMs)
        }
        val fadeOut = if (nowMs < fadeOutStartMs) 1f else (endMs - nowMs).toFloat() / fadeMs
        return min(fadeIn, fadeOut).coerceIn(0f, 1f)
    }

    companion object {
        /** How long a note takes to fade in, and to fade out. */
        const val FADE_MS = 150L
    }
}
