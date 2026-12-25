package com.isa.framextv.ui

import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.isa.framextv.R

/** The small picture at the start of a row. */
internal enum class Mark(val icon: Int, val words: Int) {
    /** No picture; the text starts at the edge. */
    NONE(0, 0),

    /** Yes, it works. */
    TICK(R.drawable.ui_ic_tick, R.string.ui_mark_yes),

    /** No, it does not. */
    CROSS(R.drawable.ui_ic_cross, R.string.ui_mark_no),

    /** Neither: something to know. */
    DOT(R.drawable.ui_ic_dot, 0),

    /** The choice that is in use. */
    CHOSEN(R.drawable.ui_ic_radio_on, R.string.ui_mark_chosen),

    /** A choice that is not in use. */
    NOT_CHOSEN(R.drawable.ui_ic_radio_off, 0),
}

/**
 * One row of a page: a title, and when wanted a second line under it, a value at the end and a
 * mark at the start. Texts are only handed to Android when they changed, so a page can set all of
 * its rows again every second without anything being laid out or drawn for nothing.
 */
internal class Row(val view: View) {

    private val iconView: ImageView = view.findViewById(R.id.ui_row_icon)
    private val titleView: TextView = view.findViewById(R.id.ui_row_title)
    private val summaryView: TextView = view.findViewById(R.id.ui_row_summary)
    private val valueView: TextView = view.findViewById(R.id.ui_row_value)

    /** The mark at the start of the row. */
    var mark: Mark = Mark.NONE
        set(value) {
            if (field == value) return
            field = value
            if (value.icon == 0) {
                iconView.visibility = View.GONE
            } else {
                iconView.setImageResource(value.icon)
                iconView.visibility = View.VISIBLE
            }
            // A screen reader cannot see the picture: give it the word the picture stands for.
            val words = if (value.words == 0) null else view.context.getString(value.words)
            iconView.contentDescription = words
            iconView.importantForAccessibility =
                if (words == null) View.IMPORTANT_FOR_ACCESSIBILITY_NO else View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

    /** The row's main line. */
    var title: CharSequence?
        get() = titleView.text
        set(value) = put(titleView, value, alwaysShown = true)

    /** A quieter second line under the title; gone when null or empty. */
    var summary: CharSequence?
        get() = summaryView.text
        set(value) = put(summaryView, value, alwaysShown = false)

    /** What the row is set to, shown at its end; gone when null or empty. */
    var value: CharSequence?
        get() = valueView.text
        set(value) = put(valueView, value, alwaysShown = false)

    private fun put(target: TextView, text: CharSequence?, alwaysShown: Boolean) {
        val wanted = text ?: ""
        if (!TextUtils.equals(target.text, wanted)) target.text = wanted
        val visibility = if (alwaysShown || wanted.isNotEmpty()) View.VISIBLE else View.GONE
        if (target.visibility != visibility) target.visibility = visibility
    }
}

/**
 * The rows of one page, top to bottom. Every row takes focus, also the ones that only tell
 * something: that is how the remote scrolls a page that is longer than the screen.
 */
internal class RowList(private val host: PageHost, private val container: LinearLayout) {

    private val inflater: LayoutInflater = LayoutInflater.from(container.context)
    private val rows = ArrayList<Row>()

    /** How many rows there are, shown or not. Headings do not count. */
    val size: Int get() = rows.size

    /** A small title above a group of rows. It never takes focus. */
    fun heading(text: CharSequence): View {
        val view = inflater.inflate(R.layout.ui_heading, container, false) as TextView
        view.text = text
        if (container.childCount == 0) {
            // Nothing above it to keep a distance from.
            (view.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = 0
        }
        container.addView(view)
        return view
    }

    /** A row that only tells something. Pressing OK on it does nothing. */
    fun info(
        title: CharSequence,
        summary: CharSequence? = null,
        mark: Mark = Mark.NONE,
        value: CharSequence? = null,
    ): Row {
        val row = add(title, summary, value)
        // No card behind it, so it reads as text and not as a button.
        row.view.setBackgroundResource(R.drawable.ui_text_bg)
        row.mark = mark
        return row
    }

    /** A row that does something when OK is pressed on it. */
    fun action(
        title: CharSequence,
        summary: CharSequence? = null,
        value: CharSequence? = null,
        onClick: () -> Unit,
    ): Row {
        val row = add(title, summary, value)
        row.view.setOnClickListener { safely("do \"$title\"") { onClick() } }
        return row
    }

    private fun add(title: CharSequence, summary: CharSequence?, value: CharSequence?): Row {
        val row = Row(inflater.inflate(R.layout.ui_row, container, false))
        row.title = title
        row.summary = summary
        row.value = value
        rows.add(row)
        container.addView(row.view)
        return row
    }

    /**
     * Shows or hides [row]. A row that has focus hands it to a neighbour first: when a focused
     * view disappears, Android gives focus to the first thing on the whole screen, which here is
     * the top of the section list.
     */
    fun setVisible(row: Row, visible: Boolean) {
        val view = row.view
        if ((view.visibility == View.VISIBLE) == visible) return
        if (visible || !view.hasFocus()) {
            view.visibility = if (visible) View.VISIBLE else View.GONE
            return
        }
        host.quietly {
            val next = neighbour(row)
            if (next == null || !next.view.requestFocus()) host.focusSections()
            view.visibility = View.GONE
        }
    }

    /** The nearest row to [row] that is shown, looking up first. */
    private fun neighbour(row: Row): Row? {
        val at = rows.indexOf(row)
        for (i in at - 1 downTo 0) if (isShown(rows[i])) return rows[i]
        for (i in at + 1 until rows.size) if (isShown(rows[i])) return rows[i]
        return null
    }

    private fun isShown(row: Row): Boolean = row.view.visibility == View.VISIBLE

    /**
     * Takes every row and heading away. If one of them had focus, the focus is left on the
     * section list; the caller puts it on a new row once there is one.
     */
    fun clear() {
        host.quietly {
            rows.clear()
            container.removeAllViews()
        }
    }

    /** The first row that is shown, or null. */
    fun first(): Row? = rows.firstOrNull { isShown(it) }

    /** The row at [index], counting from the top and leaving out headings, or null. */
    fun rowAt(index: Int): Row? = rows.getOrNull(index)

    /** The position of the row that has focus, or -1 when the focus is somewhere else. */
    fun focusedIndex(): Int = rows.indexOfFirst { it.view.isFocused }
}
