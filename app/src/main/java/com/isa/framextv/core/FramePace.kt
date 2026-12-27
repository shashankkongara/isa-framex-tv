package com.isa.framextv.core

import kotlin.math.abs

/** What the spacing of recently presented video frames says about playback smoothness. */
data class FramePace(val steady: Boolean)

/** Reads the table that `dumpsys SurfaceFlinger --latency <layer>` prints. No pixels are read. */
internal object FramePaceReader {
    fun read(text: String?): FramePace? {
        if (text == null) return null
        // The first line is the display period. Each later line is a frame's timestamps in ns;
        // the first column is when it reached the display.
        val stamps = text.lineSequence().drop(1).mapNotNull { line ->
            line.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()?.takeIf { it > 0L }
        }.toList().takeLast(121)
        if (stamps.size < 20) return null
        val gaps = stamps.zipWithNext { a, b -> (b - a) / 1_000_000.0 }
            .filter { it in 5.0..250.0 }
        if (gaps.size < 15) return null
        val median = gaps.sorted()[gaps.size / 2]
        val tolerance = maxOf(3.0, median * 0.12)
        val onTime = gaps.count { abs(it - median) <= tolerance }
        // A regular 60 Hz signal is "steady"; 3:2 pulldown (33, 33, 50 ms) is recorded as uneven.
        return FramePace(steady = onTime * 5 >= gaps.size * 4)
    }
}
