package com.isa.framextv.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Turns "where the picture is" and "how the viewer likes it" into a zoom. */
object ZoomMath {

    /** How far down the frame subtitles may reach. Used by [ZoomPrefs.keepSubtitles]. */
    const val SUBTITLE_LINE = 0.95f

    /**
     * The zoom that shows [picture] the way [prefs] ask.
     * [uniformOnly] is for engines that cannot stretch: the shape is then always [Shape.CROP].
     */
    fun zoomFor(picture: PictureRect, prefs: ZoomPrefs, uniformOnly: Boolean): ZoomSpec {
        if (!picture.isValid()) return ZoomSpec.IDENTITY
        val p = prefs.normalized()
        val top = picture.top.coerceIn(0f, 1f)
        var bottom = picture.bottom.coerceIn(0f, 1f)
        if (p.keepSubtitles && bottom < SUBTITLE_LINE) bottom = SUBTITLE_LINE
        val w = (picture.right.coerceIn(0f, 1f) - picture.left.coerceIn(0f, 1f)).coerceAtLeast(PictureRect.MIN_SIDE)
        val h = (bottom - top).coerceAtLeast(PictureRect.MIN_SIDE)

        // fit: as big as it goes with nothing lost. fill: as big as it must be to leave no bars.
        val fit = min(1f / w, 1f / h)
        val fill = max(1f / w, 1f / h)
        val targetX: Float
        val targetY: Float
        when (if (uniformOnly) Shape.CROP else p.shape) {
            Shape.CROP -> {
                targetX = fill
                targetY = fill
            }
            Shape.STRETCH -> {
                targetX = 1f / w
                targetY = 1f / h
            }
            Shape.BALANCED -> {
                targetX = sqrt(fill / w)
                targetY = sqrt(fill / h)
            }
        }
        val sx = (fit + (targetX - fit) * p.fill) * p.extra
        val sy = (fit + (targetY - fit) * p.fill) * p.extra

        val centred = ZoomSpec(sx, sy, (picture.left + picture.right) / 2f, (top + bottom) / 2f).clamped()
        // Room the centre has to move up or down before an edge of the frame would show.
        val room = 0.5f - 0.5f / centred.sy
        val cy = (centred.cy + p.shiftY * room).coerceIn(0.5f - room, 0.5f + room)
        return centred.copy(cy = cy)
    }

    /**
     * The zoom for what the viewer chose. [detected] is where the picture was found on screen, or
     * null if nothing was found. [frameAspect] is the screen's width divided by its height.
     */
    fun zoomFor(
        choice: ZoomChoice,
        prefs: ZoomPrefs,
        detected: PictureRect?,
        frameAspect: Float,
        uniformOnly: Boolean,
    ): ZoomSpec = when (choice) {
        ZoomChoice.Off -> ZoomSpec.IDENTITY
        ZoomChoice.Auto ->
            if (detected == null || !detected.isValid() || detected.isFull()) ZoomSpec.IDENTITY
            else zoomFor(detected, prefs, uniformOnly)
        is ZoomChoice.Aspect -> zoomFor(PictureRect.forAspect(choice.aspect, frameAspect), prefs, uniformOnly)
    }

    /** True when [zoom] is meant to leave a part of the bars both above and below [picture], as a size under 100 % does. */
    fun leavesBars(zoom: ZoomSpec, picture: PictureRect?): Boolean {
        if (picture == null || zoom.isIdentity) return false
        val shown = zoom.visible()
        return shown.top < picture.top - 0.005f && shown.bottom > picture.bottom + 0.005f
    }

    /** "134%" for a uniform zoom, "100% x 134%" when the two axes differ. */
    fun percentLabel(zoom: ZoomSpec): String {
        val x = Math.round(zoom.sx * 100f)
        val y = Math.round(zoom.sy * 100f)
        return if (x == y) "$x%" else "$x% x $y%"
    }
}
