package com.isa.framextv.service

import com.isa.framextv.core.FrameReading
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.ZoomSpec

/**
 * Learns whether a screenshot taken while a zoom is on shows the whole frame as apps drew it, or
 * only the zoomed part. That differs between zoom methods and Android versions, so it is measured:
 * a look taken while zoomed is compared with where the picture was before the zoom came on.
 *
 * The two answers are not equally safe. Bars that are still there can only mean "whole". Bars that
 * are gone can also mean that the film itself opened up at that moment, and what is learned here
 * is kept for good. So "zoomed" has to be seen twice, with a look at the un-zoomed screen in
 * between that still shows the bars (without them there is no second zoom to look at).
 */
class ShotCalibrator {

    /** What one zoomed look says. */
    enum class Verdict {
        /** The bars are where they were: the screenshot shows the whole frame. */
        WHOLE,

        /** The bars are gone or moved as the zoom predicts: the screenshot shows the zoomed picture. */
        ZOOMED,

        /** This look does not tell. */
        UNSURE,
    }

    private var last = Verdict.UNSURE
    private var agreeing = 0
    private var tries = 0

    /** How many times "zoomed" was seen, with the bars seen un-zoomed between each two of them. */
    private var roundsZoomed = 0

    /** "Zoomed" was seen since the bars were last seen un-zoomed, so more looks now would prove nothing. */
    private var roundOver = false

    /** False once this zoom has been looked at often enough. */
    val canTry: Boolean get() = !roundOver && tries < MAX_TRIES

    /**
     * Takes one look made while [zoom] was on. [clean] is where the picture was measured with no
     * zoom on. Returns true (screenshots stay whole) once two looks agree on it, false (they show
     * the zoom) once two looks have agreed on that before and after an un-zoomed one, and null
     * until then.
     */
    fun offer(clean: PictureRect, zoom: ZoomSpec, reading: FrameReading): Boolean? {
        tries++
        val verdict = judge(clean, zoom, reading)
        if (verdict == Verdict.UNSURE) return null
        agreeing = if (verdict == last) agreeing + 1 else 1
        last = verdict
        if (agreeing < NEEDED) return null
        if (verdict == Verdict.WHOLE) return true
        roundOver = true
        return if (++roundsZoomed >= ROUNDS_NEEDED) false else null
    }

    /** A look with no zoom on still shows the bars, so the film has not opened up. */
    fun barsSeenAgain() {
        last = Verdict.UNSURE
        agreeing = 0
        roundOver = false
    }

    /** A new zoom is on screen: it may be looked at afresh. */
    fun newZoom() {
        tries = 0
    }

    /** Forget everything. */
    fun reset() {
        last = Verdict.UNSURE
        agreeing = 0
        tries = 0
        roundsZoomed = 0
        roundOver = false
    }

    companion object {
        /** A zoom smaller than this moves the bars too little to tell the two cases apart. */
        const val MIN_SCALE = 1.08f
        private const val TOLERANCE = 0.025f
        private const val NEEDED = 2
        private const val ROUNDS_NEEDED = 2
        private const val MAX_TRIES = 6

        /** True when [zoom] is big enough, and [clean] has bars, for a look to be worth taking. */
        fun canJudge(clean: PictureRect?, zoom: ZoomSpec): Boolean =
            clean != null && clean.isValid() && !clean.isFull() && maxOf(zoom.sx, zoom.sy) >= MIN_SCALE

        /** Where a picture at [clean] shows up in a screenshot of only the part [zoom] leaves visible. */
        fun predicted(clean: PictureRect, zoom: ZoomSpec): PictureRect {
            val window = zoom.visible()
            return PictureRect(
                ((clean.left - window.left) / window.width).coerceIn(0f, 1f),
                ((clean.top - window.top) / window.height).coerceIn(0f, 1f),
                ((clean.right - window.left) / window.width).coerceIn(0f, 1f),
                ((clean.bottom - window.top) / window.height).coerceIn(0f, 1f),
            )
        }

        /** What a single look says. Pure, for testing. */
        fun judge(clean: PictureRect, zoom: ZoomSpec, reading: FrameReading): Verdict {
            val seen = reading.picture
            if (seen == null || reading.dark || !canJudge(clean, zoom)) return Verdict.UNSURE
            val zoomed = predicted(clean, zoom)
            // When the two answers would look alike, no look can tell them apart.
            if (clean.closeTo(zoomed, 2 * TOLERANCE)) return Verdict.UNSURE
            val likeClean = seen.closeTo(clean, TOLERANCE)
            val likeZoomed = seen.closeTo(zoomed, TOLERANCE)
            return when {
                likeClean && !likeZoomed -> Verdict.WHOLE
                likeZoomed && !likeClean -> Verdict.ZOOMED
                else -> Verdict.UNSURE
            }
        }
    }
}
