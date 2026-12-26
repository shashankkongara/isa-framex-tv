package com.isa.framextv.service

import com.isa.framextv.core.EvenDolby

/**
 * Carries out what [EvenDolby] says while Dolby Vision films play, through the helper. Main thread.
 *
 * A change of the mode on a paused film, or just before a pause, makes the projector flicker until
 * the film plays again (measured). So nothing is changed until the film has been playing, the zoom
 * has stood still and no button has been pressed for a while: a pause begins with a button.
 *
 * [turn] sends one order to turn to a mode. It answers with the mode that was on before, or null
 * when it was not carried out. A projector that does not take the orders, or goes back again and
 * again, is left alone: a shade is better than a picture that never rests.
 */
internal class DolbyKeeper(
    private val isOn: () -> Boolean,
    private val load: () -> Int?,
    private val save: (Int?) -> Unit,
    private val turn: (mode: Int, onDone: (Int?) -> Unit) -> Unit,
) {
    /** What is known about the film that plays. Times in milliseconds; null when there is none. */
    data class Moment(
        val nowMs: Long,
        /** The projector's mode now, or null when the helper did not say. */
        val mode: Int?,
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

    /** A Dolby Vision film plays now. */
    fun filmPlays(now: Moment) {
        if (waiting || failures >= MAX_FAILURES) return
        while (turns.isNotEmpty() && now.nowMs - turns.first() > TURNS_WITHIN_MS) turns.removeFirst()
        if (turns.size >= MAX_TURNS || turns.lastOrNull()?.let { now.nowMs - it < GAP_MS } == true) return
        val quiet = now.playingForMs >= QUIET_MS && (now.untouchedForMs == null || now.untouchedForMs >= QUIET_MS)
        val zoomed = now.zoomedForMs != null && now.zoomedForMs >= STILL_MS
        // To go back it does not matter whether the film is enlarged.
        val step = EvenDolby.next(isOn(), quiet && (zoomed || !isOn()), now.mode, load())
        val mode = when (step) {
            EvenDolby.Step.None -> return
            EvenDolby.Step.Apply -> EvenDolby.GAME
            is EvenDolby.Step.Undo -> step.mode
        }
        waiting = true
        turns += now.nowMs
        turn(mode) { found ->
            waiting = false
            if (found == null) {
                failures++
            } else {
                failures = 0
                save(EvenDolby.after(step, found, load()))
            }
        }
    }

    /** A setting was changed: worth trying again. */
    fun tryAgain() {
        failures = 0
        turns.clear()
    }

    fun describe(): String = "on=${isOn()}, before=${load()}, waiting=$waiting, failures=$failures, turns=${turns.size}"

    companion object {
        const val MAX_FAILURES = 3

        /** Longer than the slowest glide, so that the two do not meet. */
        const val STILL_MS = 2_000L

        /** How long a film must play, and the remote must rest. */
        const val QUIET_MS = 5_000L

        /** Between two orders, and how many there may be within [TURNS_WITHIN_MS]. */
        const val GAP_MS = 10_000L
        const val MAX_TURNS = 5
        const val TURNS_WITHIN_MS = 600_000L
    }
}
