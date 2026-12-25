package com.isa.framextv.ui

import com.isa.framextv.R
import com.isa.framextv.data.Hotkey

/**
 * Asks how the button that was just pressed is to be used: held, pressed twice or pressed once.
 * A single press is refused for buttons the viewer cannot do without, and the page says why.
 */
internal class GesturePage(
    host: PageHost,
    private val target: HotkeyTarget,
    private val keyCode: Int,
) : Page(host) {

    override val title: CharSequence get() = text(R.string.ui_gesture_title, host.words.key(keyCode))

    override fun onBuild() {
        // Holding comes first: it is the way that takes the least away from apps.
        rows.action(text(R.string.ui_gesture_hold), text(R.string.ui_gesture_hold_summary)) {
            pick(Hotkey.Gesture.LONG)
        }
        rows.action(text(R.string.ui_gesture_twice), text(R.string.ui_gesture_twice_summary)) {
            pick(Hotkey.Gesture.DOUBLE)
        }
        val once = when (HotkeyRules.needOf(keyCode)) {
            HotkeyRules.Need.MOVING -> R.string.ui_gesture_once_moving
            HotkeyRules.Need.SOUND -> R.string.ui_gesture_once_sound
            null -> R.string.ui_gesture_once_summary
        }
        rows.action(text(R.string.ui_gesture_once), text(once)) { pick(Hotkey.Gesture.SINGLE) }
        rows.action(text(R.string.ui_gesture_other), text(R.string.ui_gesture_other_summary)) {
            host.replace(CapturePage(host, target))
        }
    }

    private fun pick(gesture: Hotkey.Gesture) {
        if (!HotkeyRules.allows(keyCode, gesture)) {
            val why = if (HotkeyRules.needOf(keyCode) == HotkeyRules.Need.SOUND) {
                R.string.ui_gesture_refuse_sound
            } else {
                R.string.ui_gesture_refuse_moving
            }
            host.say(text(why, host.words.key(keyCode)))
            return
        }
        val hotkey = Hotkey(keyCode, gesture)
        val settings = host.settings
        val forPanel = target == HotkeyTarget.PANEL
        if (HotkeyRules.clashes(hotkey, if (forPanel) settings.toggleKey else settings.hotkey)) {
            host.say(text(if (forPanel) R.string.ui_gesture_clash_toggle else R.string.ui_gesture_clash_panel))
            return
        }
        if (forPanel) settings.hotkey = hotkey else settings.toggleKey = hotkey
        host.settingsChanged()
        host.close()
        host.say(
            text(
                if (forPanel) R.string.ui_remote_saved_panel else R.string.ui_remote_saved_toggle,
                host.words.hotkeyInSentence(hotkey),
            ),
        )
    }
}
