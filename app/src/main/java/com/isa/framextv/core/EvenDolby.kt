package com.isa.framextv.core

/**
 * When to change the projector's picture mode for Dolby Vision, so that an enlarged film is as bright
 * at the top and the bottom as in the middle.
 *
 * The projector darkens the place where the black bars of a Dolby Vision film were, also after the
 * film has been enlarged. Only its mode "Game" does not. That mode is lost when the projector is
 * restarted. So it is set once after each restart, and then left alone: whoever picks another mode
 * by hand keeps it until the next restart. The viewer can switch all of this off.
 */
object EvenDolby {

    /** The projector's numbers for its modes while a Dolby Vision film runs. */
    const val BRIGHT = 0
    const val DARK = 1
    const val CUSTOM = 2
    const val GAME = 4

    /** The modes a film can be put back to. */
    val OTHERS = setOf(BRIGHT, DARK, CUSTOM)

    /** What the app keeps between two films. */
    data class Memory(
        /** The start of the device (counted by Android) in which the mode was last set, or null. */
        val doneInBoot: Int? = null,
        /** The mode to go back to when this is switched off, or null when there is nothing to undo. */
        val before: Int? = null,
    )

    sealed class Step {
        data object None : Step()

        /** Set the mode Game, with full light. */
        data object Apply : Step()

        /** Go back to mode [mode], if Game is still on. */
        data class Undo(val mode: Int) : Step()
    }

    /** What to do now, while a Dolby Vision film plays. [zoomed]: it is enlarged, and no longer moving. */
    fun next(on: Boolean, zoomed: Boolean, boot: Int, memory: Memory): Step = when {
        on -> if (zoomed && memory.doneInBoot != boot) Step.Apply else Step.None
        memory.before != null -> Step.Undo(memory.before)
        else -> Step.None
    }

    /** What to remember after [step] went well. [found] is the mode that was on before it. */
    fun after(step: Step, found: Int, boot: Int, memory: Memory): Memory = when (step) {
        Step.None -> memory
        // If Game was on already, the older memory knows better what came before it.
        Step.Apply -> Memory(boot, if (found in OTHERS) found else memory.before ?: BRIGHT)
        is Step.Undo -> Memory()
    }
}
