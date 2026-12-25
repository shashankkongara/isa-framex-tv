package com.isa.framextv.ui

import android.view.View

/**
 * A short list to pick one thing from, opened on top of the page that asked. The one in use is
 * marked and has the focus; OK on any of them picks it and returns.
 */
internal class ChoicePage(
    host: PageHost,
    override val title: CharSequence,
    private val options: List<Option>,
    /** The position in [options] of the one in use, or -1 when none of them is. */
    private val chosen: Int,
    /** Called with the position of the option the viewer picked, before the page closes. */
    private val onPick: (Int) -> Unit,
) : Page(host) {

    /** One thing to pick: its name, and when it helps a line that says what it does. */
    class Option(val label: CharSequence, val summary: CharSequence? = null)

    private var chosenRow: Row? = null

    override fun onBuild() {
        for ((index, option) in options.withIndex()) {
            val row = rows.action(option.label, option.summary) {
                onPick(index)
                host.close()
            }
            row.mark = if (index == chosen) Mark.CHOSEN else Mark.NOT_CHOSEN
            if (index == chosen) chosenRow = row
        }
    }

    override fun preferredFocus(): View? = chosenRow?.view ?: super.preferredFocus()
}
