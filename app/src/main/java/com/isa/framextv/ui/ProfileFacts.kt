package com.isa.framextv.ui

import com.isa.framextv.core.Presets
import com.isa.framextv.core.Profile
import com.isa.framextv.core.Shape
import com.isa.framextv.core.ZoomChoice
import kotlin.math.roundToInt

/**
 * What there is to say about a remembered zoom, worked out before it is put into words: only the
 * things that differ from the ordinary are kept, so the line the viewer reads stays short.
 *
 * Pure logic, no Android. [Words.profile] turns it into text.
 */
internal data class ProfileFacts(
    val kind: Kind,
    /** The picture shape the viewer fixed, as "2.39:1" or "16:9". Only for [Kind.ASPECT]. */
    val aspect: String?,
    /** How the picture is made to fit. Null when the zoom is off, because nothing is shaped then. */
    val shape: Shape?,
    /** How far towards a full screen the zoom goes, in percent. Null when it goes all the way. */
    val fillPercent: Int?,
    /** Extra zoom on top, in percent; below 0 when the picture is made smaller. Null when there is none. */
    val extraPercent: Int?,
    val shift: Shift,
    /** Room is kept under the picture for subtitles. */
    val keepSubtitles: Boolean,
) {
    /** What the viewer chose. */
    enum class Kind {
        /** Leave the picture alone. */
        OFF,

        /** Find the bars and remove them. */
        AUTO,

        /** The picture has a shape the viewer picked. */
        ASPECT,
    }

    /** Whether the view was moved away from the middle. */
    enum class Shift { NONE, UP, DOWN }

    companion object {
        /** A shift smaller than this cannot be seen and is not mentioned. */
        private const val SHIFT_WORTH_SAYING = 0.02f

        /** The facts worth telling about [profile]. */
        fun of(profile: Profile): ProfileFacts {
            val choice = profile.choice
            if (choice == ZoomChoice.Off) {
                return ProfileFacts(Kind.OFF, null, null, null, null, Shift.NONE, keepSubtitles = false)
            }
            val prefs = profile.prefs.normalized()
            val fill = (prefs.fill * 100f).roundToInt()
            val extra = ((prefs.extra - 1f) * 100f).roundToInt()
            return ProfileFacts(
                kind = if (choice is ZoomChoice.Aspect) Kind.ASPECT else Kind.AUTO,
                aspect = (choice as? ZoomChoice.Aspect)?.let { Presets.label(it.aspect) },
                shape = prefs.shape,
                fillPercent = fill.takeIf { it < 100 },
                extraPercent = extra.takeIf { it != 0 },
                shift = when {
                    prefs.shiftY < -SHIFT_WORTH_SAYING -> Shift.UP
                    prefs.shiftY > SHIFT_WORTH_SAYING -> Shift.DOWN
                    else -> Shift.NONE
                },
                keepSubtitles = prefs.keepSubtitles,
            )
        }
    }
}
