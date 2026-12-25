package com.isa.framextv.adb

/**
 * Decides how soon the app may try again, by itself, to start the helper. Tries are at least
 * [baseMs] apart. When they keep failing, the wait doubles with every failure after the first,
 * up to [maxMs] (30 s, 30 s, 1 min, 2 min, 4 min, 8 min, 10 min, ...); one success puts it back.
 *
 * Times are in milliseconds on any clock that only moves forward. Not thread-safe.
 */
internal class RetryGate(
    private val baseMs: Long = 30_000,
    private val maxMs: Long = 600_000,
) {
    private var failuresInARow = 0
    private var lastEndMs: Long? = null

    /** How long must pass after the end of the last try before the next one. */
    val waitMs: Long
        get() {
            // The first failure costs nothing extra: just after a restart "not ready yet" is likely,
            // and soon over.
            val doublings = (failuresInARow - 1).coerceIn(0, MAX_DOUBLINGS)
            return (baseMs shl doublings).coerceAtMost(maxMs)
        }

    /** True when enough time has passed at [nowMs] for another try. */
    fun mayTry(nowMs: Long): Boolean {
        val last = lastEndMs ?: return true
        return nowMs - last >= waitMs
    }

    /** Notes that a try ended at [nowMs], and how. */
    fun onEnd(nowMs: Long, result: Result) {
        lastEndMs = nowMs
        when (result) {
            Result.WORKED -> failuresInARow = 0
            Result.FAILED -> failuresInARow++
            // Being called off says nothing about whether the next try will work.
            Result.STOPPED -> Unit
        }
    }

    /** How a try ended. */
    enum class Result {
        /** The helper is running. */
        WORKED,

        /** It did not work. */
        FAILED,

        /** Somebody called it off. */
        STOPPED,
    }

    private companion object {
        /** More than it takes to reach any sensible [maxMs], and few enough that the shift cannot overflow. */
        const val MAX_DOUBLINGS = 20
    }
}
