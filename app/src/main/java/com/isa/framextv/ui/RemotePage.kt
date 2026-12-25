package com.isa.framextv.ui

import com.isa.framextv.R
import com.isa.framextv.data.Hotkey

/** Which of the two remote buttons is being chosen. */
internal enum class HotkeyTarget {
    /** The button that opens the panel. */
    PANEL,

    /** The optional button that switches the zoom on and off. */
    TOGGLE,
}

/**
 * Remote button: which button opens the panel, and whether a second one switches the zoom on and
 * off. Choosing one takes two more pages: [CapturePage] waits for the button, [GesturePage] asks
 * how it is to be pressed.
 */
internal class RemotePage(host: PageHost) : Page(host) {

    override val title: CharSequence get() = text(R.string.ui_nav_remote)

    private lateinit var panelRow: Row
    private lateinit var toggleRow: Row
    private lateinit var chooseRow: Row
    private lateinit var removeRow: Row

    override fun onBuild() {
        rows.heading(text(R.string.ui_remote_panel_heading))
        panelRow = rows.info(text(R.string.ui_remote_panel_now), text(R.string.ui_remote_panel_summary))
        rows.action(text(R.string.ui_remote_change), text(R.string.ui_remote_change_summary)) {
            host.open(CapturePage(host, HotkeyTarget.PANEL))
        }
        rows.action(text(R.string.ui_remote_default), host.words.hotkey(Hotkey.DEFAULT)) { backToDefault() }

        rows.heading(text(R.string.ui_remote_toggle_heading))
        toggleRow = rows.info(text(R.string.ui_remote_toggle_now), text(R.string.ui_remote_toggle_summary))
        chooseRow = rows.action("", text(R.string.ui_remote_change_summary)) {
            host.open(CapturePage(host, HotkeyTarget.TOGGLE))
        }
        removeRow = rows.action(text(R.string.ui_remote_toggle_remove)) { remove() }
        render()
    }

    override fun onShow() = render()

    private fun render() {
        val settings = host.settings
        panelRow.value = host.words.hotkey(settings.hotkey)
        val toggle = settings.toggleKey
        toggleRow.value = if (toggle == null) text(R.string.ui_remote_none) else host.words.hotkey(toggle)
        chooseRow.title = text(if (toggle == null) R.string.ui_remote_toggle_choose else R.string.ui_remote_change)
        rows.setVisible(removeRow, toggle != null)
    }

    private fun backToDefault() {
        val settings = host.settings
        if (HotkeyRules.clashes(Hotkey.DEFAULT, settings.toggleKey)) {
            // One button cannot do both jobs, however it is pressed.
            host.say(text(R.string.ui_remote_default_clash, host.words.key(Hotkey.DEFAULT.keyCode)))
            return
        }
        settings.hotkey = Hotkey.DEFAULT
        host.settingsChanged()
        render()
        host.say(text(R.string.ui_remote_saved_panel, host.words.hotkeyInSentence(Hotkey.DEFAULT)))
    }

    private fun remove() {
        host.settings.toggleKey = null
        host.settingsChanged()
        render()
        host.say(text(R.string.ui_remote_toggle_removed))
    }
}
