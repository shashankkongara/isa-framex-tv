package com.isa.framextv.core

import java.util.Locale
import kotlin.math.abs

/** How the picture is made to fill a screen of a different shape. */
enum class Shape(val key: String) {
    /** Same scale both ways. Shapes stay right; the sides (or top and bottom) are cut off. */
    CROP("crop"),

    /** Half way: a little cut off and a little stretched. */
    BALANCED("balanced"),

    /** Different scale each way. Nothing is cut off; shapes are stretched. */
    STRETCH("stretch");

    companion object {
        fun of(key: String?): Shape = values().firstOrNull { it.key == key } ?: CROP
    }
}

/** How a zoom is shaped once the picture's place in the frame is known. */
data class ZoomPrefs(
    val shape: Shape = Shape.CROP,
    /**
     * 0 = only as far as nothing is lost, 1 = until the screen is full. Choices stored by older
     * versions have it; the panel now leaves it at 1 and changes [extra] alone.
     */
    val fill: Float = 1f,
    /** The size compared to that: 1 = just that, 1.1 = a tenth bigger, 0.9 = a tenth smaller. */
    val extra: Float = 1f,
    /** Moves the view up (below 0) or down (above 0) within the room there is. -1 to 1. */
    val shiftY: Float = 0f,
    /** Keeps the strip under the picture on screen, for subtitles drawn in the lower bar. */
    val keepSubtitles: Boolean = false,
) {
    fun normalized(): ZoomPrefs = copy(
        fill = if (fill.isNaN()) 1f else fill.coerceIn(0f, 1f),
        extra = if (extra.isNaN()) 1f else extra.coerceIn(MIN_EXTRA, MAX_EXTRA),
        shiftY = if (shiftY.isNaN()) 0f else shiftY.coerceIn(-1f, 1f),
    )

    companion object {
        const val MIN_EXTRA = 0.5f
        const val MAX_EXTRA = 2f
    }
}

/** What the viewer asked for, for one film or one app. */
sealed class ZoomChoice {
    /** Leave the picture alone. */
    object Off : ZoomChoice() {
        override fun toString() = "Off"
    }

    /** Find the bars and remove them. */
    object Auto : ZoomChoice() {
        override fun toString() = "Auto"
    }

    /** The picture inside the frame has this shape (width / height), for example 2.39. */
    data class Aspect(val aspect: Float) : ZoomChoice()
}

/** A choice and how to shape it. This is what gets remembered. */
data class Profile(
    val choice: ZoomChoice = ZoomChoice.Auto,
    val prefs: ZoomPrefs = ZoomPrefs(),
    /** While [choice] is off: what was chosen before that, so switching on again brings it back. */
    val beforeOff: ZoomChoice? = null,
) {

    /** One line of text that [decode] turns back into this profile. */
    fun encode(): String {
        val p = prefs.normalized()
        val parts = listOf(
            "v1", textOf(choice), p.shape.key, p.fill, p.extra, p.shiftY, if (p.keepSubtitles) "1" else "0",
        )
        // Last, and only when there is one, so older texts and older versions still fit.
        val before = beforeOff?.takeIf { choice == ZoomChoice.Off }?.let { listOf(BEFORE + textOf(it)) } ?: emptyList()
        return (parts + before).joinToString(";")
    }

    companion object {
        private const val BEFORE = "before="

        private fun textOf(choice: ZoomChoice): String = when (choice) {
            ZoomChoice.Off -> "off"
            ZoomChoice.Auto -> "auto"
            is ZoomChoice.Aspect -> "aspect:${choice.aspect}"
        }

        private fun choiceOf(text: String): ZoomChoice? = when {
            text == "off" -> ZoomChoice.Off
            text == "auto" -> ZoomChoice.Auto
            text.startsWith("aspect:") ->
                text.substringAfter(':').toFloatOrNull()?.takeIf { it > 0.2f && it < 10f }?.let { ZoomChoice.Aspect(it) }
            else -> null
        }

        /** Returns null for text this version does not understand. */
        fun decode(text: String?): Profile? {
            val parts = text?.split(';') ?: return null
            if (parts.size < 7 || parts[0] != "v1") return null
            val choice = choiceOf(parts[1]) ?: return null
            val prefs = ZoomPrefs(
                shape = Shape.of(parts[2]),
                fill = parts[3].toFloatOrNull() ?: return null,
                extra = parts[4].toFloatOrNull() ?: return null,
                shiftY = parts[5].toFloatOrNull() ?: return null,
                keepSubtitles = parts[6] == "1",
            ).normalized()
            val before = parts.getOrNull(7)?.takeIf { choice == ZoomChoice.Off && it.startsWith(BEFORE) }
                ?.let { choiceOf(it.removePrefix(BEFORE)) }
            return Profile(choice, prefs, before)
        }
    }
}

/** Where a remembered profile applies. */
enum class RememberScope(val key: String) {
    /** Only the film or show that is playing. */
    TITLE("title"),

    /** Everything in this app that has no setting of its own. */
    APP("app"),

    /** Nowhere: forgotten when playback ends. */
    NONE("none");

    companion object {
        fun of(key: String?): RememberScope = values().firstOrNull { it.key == key } ?: TITLE
    }
}

/** The picture shapes offered as presets, narrowest first. */
object Presets {
    const val FOUR_THREE = 4f / 3f
    const val SIXTEEN_NINE = 16f / 9f

    /** The shape of most cinema films. */
    const val CINEMA = 2.39f

    val ASPECTS: List<Float> = listOf(FOUR_THREE, SIXTEEN_NINE, 1.85f, 2.0f, 2.2f, 2.35f, CINEMA, 2.76f)

    /** "2.39:1", "4:3", "16:9". */
    fun label(aspect: Float): String = when {
        abs(aspect - FOUR_THREE) < 0.01f -> "4:3"
        abs(aspect - SIXTEEN_NINE) < 0.01f -> "16:9"
        else -> String.format(Locale.US, "%.2f:1", aspect)
    }

    /** The preset closest to [aspect], or null if none is within [tolerance]. */
    fun nearest(aspect: Float, tolerance: Float = 0.04f): Float? =
        ASPECTS.minByOrNull { abs(it - aspect) }?.takeIf { abs(it - aspect) <= tolerance }
}

/** Makes film titles comparable: same film, same key, however the app spells the spaces and capitals. */
object Titles {
    fun normalize(raw: String?): String? {
        val t = raw?.trim()?.replace(Regex("\\s+"), " ")?.lowercase(Locale.ROOT) ?: return null
        return t.takeIf { it.length in 1..200 }
    }
}
