package com.isa.framextv.service

/**
 * Keeps enlarged Dolby Vision films on the projector's fast picture path, through the helper, because
 * on the usual one a shade stays where the black bars were. The viewer's picture mode is not touched.
 * The helper turns the path on when a film begins (EarlyPath). The projector leaves it when the
 * picture mode is changed, and now and then when a stream begins anew; this puts it back. Main thread.
 *
 * A change on a paused film, or just before a pause, makes the projector flicker until the film
 * plays again (measured). So nothing is changed until the film has been playing, the zoom has stood
 * still and no button has been pressed for a while: a pause begins with a button.
 *
 * [turn] sends one order and answers whether it was carried out. A projector that does not take the
 * orders, or leaves the path again and again, is left alone: a shade is better than a picture that
 * never rests.
 */
internal class DolbyKeeper(
    private val isOn: () -> Boolean,
    private val turn: (fast: Boolean, onDone: (Boolean) -> Unit) -> Unit,
) {
    /** What is known about the film that plays. Times in milliseconds. */
    data class Moment(
        val nowMs: Long,
        /** Whether the fast path is on, or null when the helper did not say. */
        val fast: Boolean?,
        /** How long ago the zoom last changed, or null when the film is not enlarged. */
        val zoomedForMs: Long?,
        /** How long the film has been playing without a pause. */
        val playingForMs: Long,
        /** How long ago a button was last pressed, or null when none was. */
        val untouchedForMs: Long?,
    )

    private var waiting = false
    private var failures = 0
    private val turns = ArrayDeque<Long>()

    /** The path was on while this was wanted. Only then is it turned off again; the helper leaves a viewer's own Game alone. */
    private var ours = false

    /** A Dolby Vision film plays now. */
    fun filmPlays(now: Moment) {
        if (isOn() && now.fast == true) ours = true
        if (waiting || failures >= MAX_FAILURES) return
        while (turns.isNotEmpty() && now.nowMs - turns.first() > TURNS_WITHIN_MS) turns.removeFirst()
        if (turns.size >= MAX_TURNS || turns.lastOrNull()?.let { now.nowMs - it < GAP_MS } == true) return
        val quiet = now.playingForMs >= QUIET_MS && (now.untouchedForMs == null || now.untouchedForMs >= QUIET_MS)
        if (!quiet) return
        val zoomed = now.zoomedForMs != null && now.zoomedForMs >= STILL_MS
        val fast = when {
            isOn() && zoomed && now.fast == false -> true
            !isOn() && ours && now.fast == true -> false
            else -> return
        }
        waiting = true
        turns += now.nowMs
        turn(fast) { done ->
            waiting = false
            if (done) {
                failures = 0
                ours = fast
            } else {
                failures++
            }
        }
    }

    /** A setting was changed: worth trying again. */
    fun tryAgain() {
        failures = 0
        turns.clear()
    }

    fun describe(): String = "on=${isOn()}, set from here=$ours, waiting=$waiting, failures=$failures, turns=${turns.size}"

    companion object {
        const val MAX_FAILURES = 3

        /** Longer than the slowest glide, so that the two do not meet. */
        const val STILL_MS = 2_000L

        /** How long a film must play, and the remote must rest. */
        const val QUIET_MS = 5_000L

        /** Between two orders, and how many there may be within [TURNS_WITHIN_MS]. */
        const val GAP_MS = 10_000L
        const val MAX_TURNS = 10
        const val TURNS_WITHIN_MS = 600_000L
    }
}
