package com.isa.framextv.core

/**
 * When to change the projector's picture mode for Dolby Vision, so that an enlarged film is as bright
 * at the top and the bottom as in the middle.
 *
 * The projector darkens the place where the black bars of a Dolby Vision film were, also after the
 * film has been enlarged. Only its mode "Game" does not. So Game is on while such a film is
 * enlarged, whatever mode the viewer or a restart has set. The light of that other mode is kept.
 * The viewer can switch all of this off, and then the other mode comes back.
 */
object EvenDolby {

    /** The projector's numbers for its modes while a Dolby Vision film runs. */
    const val BRIGHT = 0
    const val DARK = 1
    const val CUSTOM = 2
    const val GAME = 4

    /** The modes that have the shade, and that a film can be put back to. */
    val OTHERS = setOf(BRIGHT, DARK, CUSTOM)

    sealed class Step {
        data object None : Step()

        /** Set the mode Game, with the light of the mode that is on. */
        data object Apply : Step()

        /** Go back to mode [mode], if Game is still on. */
        data class Undo(val mode: Int) : Step()
    }

    /**
     * What to do now, while a Dolby Vision film plays in [mode]. [calm]: the film is enlarged, and
     * neither the zoom nor the viewer is busy. [before]: the mode to go back to when this is
     * switched off, or null when there is nothing to undo.
     */
    fun next(on: Boolean, calm: Boolean, mode: Int?, before: Int?): Step = when {
        !calm -> Step.None
        on -> if (mode in OTHERS) Step.Apply else Step.None
        before != null -> Step.Undo(before)
        else -> Step.None
    }

    /** The mode to remember after [step] went well. [found] is the mode that was on before it. */
    fun after(step: Step, found: Int, before: Int?): Int? = when (step) {
        Step.None -> before
        Step.Apply -> if (found in OTHERS) found else before
        is Step.Undo -> null
    }
}
