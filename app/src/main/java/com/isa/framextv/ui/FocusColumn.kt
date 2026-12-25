package com.isa.framextv.ui

import android.content.Context
import android.util.AttributeSet
import android.util.Log
import android.view.FocusFinder
import android.view.View
import android.widget.LinearLayout

/**
 * A column that keeps the remote's arrows to itself.
 *
 * Android normally looks across the whole window for the next view to give focus to, by where
 * things are on screen. With a list of sections on the left and a page of rows on the right, that
 * makes Up and Down jump from one side to the other when a column runs out, and it makes Left
 * from a page land on whichever section happens to be level with the row. Here the search stays
 * inside the column: at its end the focus simply stays where it is, and going from one column to
 * the other is done on purpose by [Screen].
 */
class FocusColumn @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    /** The next view to focus from [focused] in [direction], looked for inside this column only. */
    override fun focusSearch(focused: View?, direction: Int): View? =
        try {
            FocusFinder.getInstance().findNextFocus(this, focused, direction)
        } catch (e: RuntimeException) {
            // Android calls this while it handles a button. Staying put is always a safe answer.
            Log.e(TAG, "Screens: could not look for the next row", e)
            null
        }
}
