package com.isa.framextv.ui

import com.isa.framextv.R

/**
 * Waits for the viewer to press the button they want to use. While it waits every button is
 * taken, Back and the arrows included, so there is no way to steer out of it: it gives up by
 * itself after a while, and when the screen is left.
 */
internal class CapturePage(host: PageHost, private val target: HotkeyTarget) : Page(host) {

    override val title: CharSequence get() = text(R.string.ui_capture_title)

    // Counts the seconds down.
    override val tickMs: Long get() = 1_000L

    override val endsWhenLeft: Boolean get() = true

    private lateinit var waitRow: Row
    private var secondsLeft = WAIT_SECONDS

    override fun onBuild() {
        rows.info(text(R.string.ui_capture_what), text(R.string.ui_capture_how), Mark.DOT)
        waitRow = rows.info(text(R.string.ui_capture_waiting), mark = Mark.DOT)
    }

    override fun onShow() = listen()

    override fun onHide() {
        host.captureKey(null)
    }

    override fun onTick() {
        secondsLeft--
        if (secondsLeft > 0) {
            showTime()
        } else {
            host.close()
            host.say(text(R.string.ui_capture_timeout))
        }
    }

    private fun listen() {
        secondsLeft = WAIT_SECONDS
        showTime()
        host.captureKey { keyCode -> caught(keyCode) }
    }

    private fun showTime() {
        waitRow.value = host.activity.resources.getQuantityString(R.plurals.ui_seconds_left, secondsLeft, secondsLeft)
    }

    private fun caught(keyCode: Int) {
        if (!isShowing) return
        if (HotkeyRules.usable(keyCode) && !HotkeyRules.steers(keyCode)) {
            host.replace(GesturePage(host, target, keyCode))
        } else {
            host.say(text(if (HotkeyRules.steers(keyCode)) R.string.ui_capture_steers else R.string.ui_capture_unusable))
            listen()
        }
    }

    private companion object {
        /** Long enough to find a button on the remote, short enough not to feel stuck. */
        const val WAIT_SECONDS = 20
    }
}
