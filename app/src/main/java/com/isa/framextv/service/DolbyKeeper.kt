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

    /** A Dolby Vision film plays now. [zoomed]: it is enlarged and stands still. */
    fun filmPlays(zoomed: Boolean) {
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
    }
}
