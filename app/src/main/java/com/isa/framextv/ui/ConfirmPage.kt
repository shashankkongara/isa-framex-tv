package com.isa.framextv.ui

import android.view.View

/**
 * Asks before something is thrown away: a line that says what, and two rows, one that does it and
 * one that does not. Back also leaves things as they are.
 */
internal class ConfirmPage(
    host: PageHost,
    override val title: CharSequence,
    /** What is about to go. */
    private val what: CharSequence,
    /** More about it, or null. */
    private val detail: CharSequence?,
    /** The words on the row that does it. */
    private val yes: CharSequence,
    /** The words on the row that does not. */
    private val no: CharSequence,
    /** True to put the row that does not first, where the focus lands: for things that cannot be undone. */
    private val safeFirst: Boolean,
    /** Does it. Returns a line to show on the page underneath afterwards, or null. */
    private val onYes: () -> CharSequence?,
) : Page(host) {

    private var firstChoice: Row? = null

    override fun onBuild() {
        rows.info(what, detail, Mark.DOT)
        firstChoice = if (safeFirst) {
            val keep = addNo()
            addYes()
            keep
        } else {
            val go = addYes()
            addNo()
            go
        }
    }

    override fun preferredFocus(): View? = firstChoice?.view ?: super.preferredFocus()

    private fun addYes(): Row = rows.action(yes) { confirm() }

    private fun addNo(): Row = rows.action(no) { host.close() }

    private fun confirm() {
        // Do it before the page underneath comes back, so that it shows the new state.
        val answer = onYes()
        host.close()
        host.say(answer)
    }
}
