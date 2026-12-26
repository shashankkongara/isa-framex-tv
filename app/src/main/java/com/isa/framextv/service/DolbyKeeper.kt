package com.isa.framextv.service

import com.isa.framextv.core.EvenDolby

/**
 * Carries out what [EvenDolby] says while Dolby Vision films play, through the helper. Main thread.
 *
 * [turn] sends one order to turn to a mode. It answers with the mode that was on before, or null
 * when it was not carried out. An order that fails is tried again with a later film picture, but
 * only [MAX_FAILURES] times in a row: a projector that does not take it is left alone.
 */
internal class DolbyKeeper(
    private val isOn: () -> Boolean,
    private val load: () -> EvenDolby.Memory,
    private val save: (EvenDolby.Memory) -> Unit,
    private val boot: () -> Int?,
    private val turn: (mode: Int, onDone: (Int?) -> Unit) -> Unit,
) {
    private var waiting = false
    private var failures = 0

    /**
     * A Dolby Vision film plays now. [zoomedForMs]: how long ago its zoom last changed, or null
     * when it is not enlarged. Not told by a look at the screen: the video chip enlarges only the
     * film, and then the screen looks as if there were no zoom.
     */
    fun filmPlays(zoomedForMs: Long?) {
        val zoomed = zoomedForMs != null && zoomedForMs >= STILL_MS
        if (waiting || failures >= MAX_FAILURES) return
        // Without a count of the restarts it would be set again and again, over the viewer's own choice.
        val boot = boot() ?: return
        val step = EvenDolby.next(isOn(), zoomed, boot, load())
        val mode = when (step) {
            EvenDolby.Step.None -> return
            EvenDolby.Step.Apply -> EvenDolby.GAME
            is EvenDolby.Step.Undo -> step.mode
        }
        waiting = true
        turn(mode) { found ->
            waiting = false
            if (found == null) {
                failures++
            } else {
                failures = 0
                save(EvenDolby.after(step, found, boot, load()))
            }
        }
    }

    /** The helper is linked anew, or a setting was changed: worth trying again. */
    fun tryAgain() {
        failures = 0
    }

    fun describe(): String = "on=${isOn()}, boot=${boot()}, ${load()}, waiting=$waiting, failures=$failures"

    companion object {
        const val MAX_FAILURES = 3

        /** Longer than the slowest glide, so that the two do not meet. */
        const val STILL_MS = 2_000L
    }
}
