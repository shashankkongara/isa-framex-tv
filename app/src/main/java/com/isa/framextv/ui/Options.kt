package com.isa.framextv.ui

import kotlin.math.abs

/**
 * The fixed lists the zoom settings offer for times, and the small sums around them.
 *
 * Pure logic, no Android.
 */
internal object Options {

    /** How long the zoom stays off after the last button press, in milliseconds. */
    val PEEK_MS: List<Long> = listOf(2_000L, 3_000L, 5_000L, 8_000L, 12_000L)

    /** How long a film must have been playing before the zoom goes on, in milliseconds. */
    val SETTLE_MS: List<Long> = listOf(500L, 1_200L, 2_000L, 4_000L)

    /** How long the zoom takes to glide in or out, in milliseconds. 0 means it jumps. */
    val GLIDE_MS: List<Long> = listOf(0L, 150L, 300L, 600L)

    /** The sizes films may start with, in percent of a full screen, the biggest first. */
    val SIZE_PERCENT: List<Long> = listOf(120L, 115L, 110L, 105L, 100L, 95L, 90L, 85L, 80L, 75L, 70L, 60L, 50L)

    /**
     * The position in [values] of the entry closest to [value]; the earlier one when two are
     * equally close. A setting that was stored with a value not on the list is shown as its
     * nearest neighbour this way.
     */
    fun nearest(values: List<Long>, value: Long): Int {
        var best = 0
        for (i in values.indices) {
            if (abs(values[i] - value) < abs(values[best] - value)) best = i
        }
        return best
    }

    /** [ms] in seconds with no more digits than it needs: "0.5", "1.2", "0.15", "12". */
    fun seconds(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val whole = safe / 1_000L
        val rest = (safe % 1_000L).toInt()
        if (rest == 0) return whole.toString()
        val digits = rest.toString().padStart(3, '0').trimEnd('0')
        return "$whole.$digits"
    }
}

/** Where the zoom service stands, as far as this screen can tell. */
internal enum class ServiceState {
    /** Connected and working. */
    ON,

    /** Switched on in Android's settings, but it has not connected (it is starting, or it got stuck). */
    STUCK,

    /** Switched off. */
    OFF;

    companion object {
        /**
         * [connected] is what the service itself reports; [listed] is whether Android's settings
         * have it switched on.
         */
        fun of(connected: Boolean, listed: Boolean): ServiceState = when {
            connected -> ON
            listed -> STUCK
            else -> OFF
        }
    }
}
