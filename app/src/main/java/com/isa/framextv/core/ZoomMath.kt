package com.isa.framextv.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What sizes there are for the picture on screen. A size is a share of the one that fills the
 * screen, which is 1. At [whole] the picture is as big as it can be with nothing cut off: 0.744 for
 * a 2.39:1 film. [least] is the smallest one the zoom method in use can show.
 */
data class SizeRange(val whole: Float = 1f, val least: Float = 1f)

/** Turns "where the picture is" and "how the viewer likes it" into a zoom. */
object ZoomMath {

    /** How far down the frame subtitles may reach. Used by [ZoomPrefs.keepSubtitles]. */
    const val SUBTITLE_LINE = 0.95f

    /** How far a picture has to be scaled: [fit] to lose nothing, [x] and [y] to fill the screen in the shape the viewer likes. */
    private class Scales(val fit: Float, val x: Float, val y: Float, val top: Float, val bottom: Float)

    private fun scalesFor(picture: PictureRect, p: ZoomPrefs, uniformOnly: Boolean): Scales {
        val top = picture.top.coerceIn(0f, 1f)
        var bottom = picture.bottom.coerceIn(0f, 1f)
        if (p.keepSubtitles && bottom < SUBTITLE_LINE) bottom = SUBTITLE_LINE
        val w = (picture.right.coerceIn(0f, 1f) - picture.left.coerceIn(0f, 1f)).coerceAtLeast(PictureRect.MIN_SIDE)
        val h = (bottom - top).coerceAtLeast(PictureRect.MIN_SIDE)

        // fit: as big as it goes with nothing lost. fill: as big as it must be to leave no bars.
        val fit = min(1f / w, 1f / h)
        val fill = max(1f / w, 1f / h)
        return when (if (uniformOnly) Shape.CROP else p.shape) {
            Shape.CROP -> Scales(fit, fill, fill, top, bottom)
            Shape.STRETCH -> Scales(fit, 1f / w, 1f / h, top, bottom)
            Shape.BALANCED -> Scales(fit, sqrt(fill / w), sqrt(fill / h), top, bottom)
        }
    }

    /**
     * The zoom that shows [picture] the way [prefs] ask.
     * [uniformOnly] is for engines that cannot stretch: the shape is then always [Shape.CROP].
     * [canShrink] is for the one that can show a film smaller than it came; the others stop there.
     */
    fun zoomFor(picture: PictureRect, prefs: ZoomPrefs, uniformOnly: Boolean, canShrink: Boolean = false): ZoomSpec {
        if (!picture.isValid()) return ZoomSpec.IDENTITY
        val p = prefs.normalized()
        val to = scalesFor(picture, p, uniformOnly)
        val sx = (to.fit + (to.x - to.fit) * p.fill) * p.extra
        val sy = (to.fit + (to.y - to.fit) * p.fill) * p.extra
        // Below its own size on either axis, the film gets a smaller place on the screen instead.
        val least = min(sx, sy)
        val size = if (canShrink && least < 1f - ZoomSpec.EPSILON) least.coerceAtLeast(ZoomSpec.MIN_SIZE) else 1f

        val centred = ZoomSpec(
            sx / size, sy / size, (picture.left + picture.right) / 2f, (to.top + to.bottom) / 2f, size,
        ).clamped()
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
        canShrink: Boolean = false,
    ): ZoomSpec = when (val picture = pictureFor(choice, detected, frameAspect)) {
        null -> ZoomSpec.IDENTITY
        else -> zoomFor(picture, prefs, uniformOnly, canShrink)
    }

    /** The picture that a choice is about, or null when there is none to zoom. */
    private fun pictureFor(choice: ZoomChoice, detected: PictureRect?, frameAspect: Float): PictureRect? = when (choice) {
        ZoomChoice.Off -> null
        ZoomChoice.Auto -> when {
            detected == null || !detected.isValid() -> null
            // No bars worth removing. The size the viewer likes counts all the same.
            detected.isFull() -> PictureRect.FULL
            else -> detected
        }
        is ZoomChoice.Aspect -> PictureRect.forAspect(choice.aspect, frameAspect)
    }

    /** What the sizes mean for the picture on screen. See [SizeRange]. */
    fun sizesFor(
        choice: ZoomChoice,
        prefs: ZoomPrefs,
        detected: PictureRect?,
        frameAspect: Float,
        uniformOnly: Boolean,
        canShrink: Boolean,
    ): SizeRange {
        // With nothing to zoom, the size that is stored is told as it is.
        val picture = pictureFor(choice, detected, frameAspect) ?: return SizeRange(least = ZoomPrefs.MIN_EXTRA)
        val to = scalesFor(picture, prefs.normalized(), uniformOnly)
        val most = max(to.x, to.y)
        val uniform = uniformOnly || prefs.shape == Shape.CROP
        return SizeRange(
            whole = if (uniform) to.fit / most else 1f,
            least = if (canShrink) ZoomPrefs.MIN_EXTRA else (1f / most).coerceIn(ZoomPrefs.MIN_EXTRA, 1f),
        )
    }

    /** True when [zoom] is meant to leave a part of the bars both above and below [picture], as a size under 100 % does. */
    fun leavesBars(zoom: ZoomSpec, picture: PictureRect?): Boolean {
        if (picture == null || zoom.isIdentity) return false
        val shown = zoom.visible()
        return shown.top < picture.top - 0.005f && shown.bottom > picture.bottom + 0.005f
    }

    /** "134%" for a uniform zoom, "100% x 134%" when the two axes differ. */
    fun percentLabel(zoom: ZoomSpec): String {
        val x = Math.round(zoom.sx * zoom.size * 100f)
        val y = Math.round(zoom.sy * zoom.size * 100f)
        return if (x == y) "$x%" else "$x% x $y%"
    }
}
