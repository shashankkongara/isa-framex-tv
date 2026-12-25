package com.isa.framextv.ui

/**
 * Reads the line the helper reports about the display ("logical=1920x1080 physical=3840x2160
 * rotation=0 display=1") and keeps the two sizes a viewer can make sense of.
 *
 * Pure text handling, no Android.
 */
internal object DisplayLine {

    /** Sizes as "1920 × 1080". Either may be missing when the helper did not tell it. */
    data class Sizes(
        /** The size Android draws the screen at. */
        val drawn: String?,
        /** The size of the panel that shows it. */
        val panel: String?,
    )

    private const val TIMES = '\u00D7'

    /** The sizes in [line], or null when it holds neither of them. */
    fun read(line: String?): Sizes? {
        var drawn: String? = null
        var panel: String? = null
        for (piece in line.orEmpty().split(' ', '\t', '\n').filter { it.isNotEmpty() }) {
            val cut = piece.indexOf('=')
            if (cut <= 0) continue
            val size = size(piece.substring(cut + 1)) ?: continue
            when (piece.substring(0, cut)) {
                "logical" -> drawn = size
                "physical" -> panel = size
            }
        }
        return if (drawn == null && panel == null) null else Sizes(drawn, panel)
    }

    /** "1920x1080" as "1920 × 1080"; null for anything that is not two whole numbers above zero. */
    private fun size(text: String): String? {
        val parts = text.split('x', 'X')
        if (parts.size != 2) return null
        val width = parts[0].toIntOrNull() ?: return null
        val height = parts[1].toIntOrNull() ?: return null
        if (width <= 0 || height <= 0) return null
        return "$width $TIMES $height"
    }
}
