package com.isa.framextv.hud

import com.isa.framextv.core.PictureKind

// The rules of the small box beside the projector's picture menu. Plain logic, for the unit tests.

/** What the box has to show. */
internal data class KindState(
    /** What the viewer chose. */
    val chosen: PictureKind,
    /** What the apps are asked for now, or null when it is not known. */
    val active: PictureKind?,
    /** The video app on screen that has to start again before a new choice counts, by its visible name. */
    val app: String?,
    /** The last change did not work. */
    val failed: Boolean = false,
)

/** What a button in the box leads to. */
internal sealed class KindAction {
    data class Choose(val kind: PictureKind) : KindAction()

    /** End the video app on screen and open it again. */
    object Restart : KindAction()
}

/** The line under the choices. */
internal enum class KindHint { ENTER, PICK, HD, RESTART, LATER, IN_USE, FAILED }

/**
 * Where the viewer is in the box. The projector's menu lies to the left of it and has the remote until
 * the viewer steps over with Right. Left or Back leads back into the menu.
 */
internal class KindSession {
    /** The remote's arrows belong to the box. */
    var inside = false
        private set
    var selected = PictureKind.DOLBY_VISION
        private set

    fun reset() {
        inside = false
    }

    /** True for a button that the box takes from the menu. */
    fun wants(button: PanelButton?): Boolean = if (inside) button != null else button == PanelButton.RIGHT

    fun press(button: PanelButton, state: KindState): KindAction? {
        if (!inside) {
            if (button == PanelButton.RIGHT) {
                inside = true
                selected = state.chosen
            }
            return null
        }
        when (button) {
            PanelButton.UP -> step(-1)
            PanelButton.DOWN -> step(1)
            PanelButton.LEFT, PanelButton.BACK -> inside = false
            PanelButton.RIGHT -> Unit
            PanelButton.OK -> return when {
                selected != state.chosen || state.failed -> KindAction.Choose(selected)
                state.active != state.chosen && state.app != null -> KindAction.Restart
                else -> null
            }
        }
        return null
    }

    fun hint(state: KindState): KindHint = when {
        !inside -> KindHint.ENTER
        state.failed -> KindHint.FAILED
        selected != state.chosen -> if (selected == PictureKind.SDR) KindHint.HD else KindHint.PICK
        state.active == state.chosen -> KindHint.IN_USE
        state.app != null -> KindHint.RESTART
        else -> KindHint.LATER
    }

    private fun step(by: Int) {
        val all = PictureKind.entries
        selected = all[(selected.ordinal + by).coerceIn(0, all.lastIndex)]
    }
}
