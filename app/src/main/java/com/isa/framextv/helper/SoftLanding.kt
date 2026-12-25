package com.isa.framextv.helper

/**
 * The movement of a film that grows: it sets off at once and comes to rest softly. The same curve as
 * in the browser extension ISA FrameX, where it is written cubic-bezier(.22, .61, .36, 1).
 */
internal object SoftLanding {
    private const val X1 = 0.22f
    private const val Y1 = 0.61f
    private const val X2 = 0.36f
    private const val Y2 = 1f

    /** How much of the way is done when [time] (0 to 1) has passed. */
    fun at(time: Float): Float {
        if (time <= 0f) return 0f
        if (time >= 1f) return 1f
        // The curve gives time and way for a hidden third number; halving finds the one for this time.
        var low = 0f
        var high = 1f
        repeat(18) {
            val middle = (low + high) / 2f
            if (point(middle, X1, X2) < time) low = middle else high = middle
        }
        return point((low + high) / 2f, Y1, Y2).coerceIn(0f, 1f)
    }

    private fun point(s: Float, first: Float, second: Float): Float {
        val left = 1f - s
        return 3f * left * left * s * first + 3f * left * s * s * second + s * s * s
    }
}
