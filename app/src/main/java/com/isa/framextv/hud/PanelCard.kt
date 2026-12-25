package com.isa.framextv.hud

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.isa.framextv.R

/**
 * The quick panel's card: the header lines, the rows and the last line. It only draws a
 * [PanelText]; where it sits on screen is [CornerOverlay]'s business, and buttons and the host are
 * [QuickPanel]'s.
 */
internal class PanelCard(context: Context) {

    /** The card, ready to be put on screen. */
    val view = LinearLayout(context)

    /** How wide the card is, in pixels. */
    val width: Int = context.resources.getDimensionPixelSize(R.dimen.hud_card_width)

    private val ink = context.getColor(R.color.hud_text)
    private val softInk = context.getColor(R.color.hud_text_soft)
    private val inkOnRow = context.getColor(R.color.hud_text_on_row)

    private val appName = hudLine(context, R.dimen.hud_text_heading, R.color.hud_text)
    private val title = hudLine(context, R.dimen.hud_text_small, R.color.hud_text_soft)
    private val zoom = hudLine(context, R.dimen.hud_text_small, R.color.hud_text)
    private val detection = hudLine(context, R.dimen.hud_text_small, R.color.hud_text_soft)
    private val quality = hudLine(context, R.dimen.hud_text_small, R.color.hud_text_soft)
    private val qualityNote = hudLine(context, R.dimen.hud_text_small, R.color.hud_text_soft)
    private val rows = PanelRow.entries.map { RowViews(context) }
    private val footer = hudLine(context, R.dimen.hud_text_small, R.color.hud_text_soft)

    private var drawn: PanelText? = null

    init {
        val res = context.resources
        val inset = res.getDimensionPixelSize(R.dimen.hud_text_inset)
        val lineGap = res.getDimensionPixelSize(R.dimen.hud_line_gap)
        val dividerGap = res.getDimensionPixelSize(R.dimen.hud_divider_gap)
        val padX = res.getDimensionPixelSize(R.dimen.hud_card_pad_x)

        view.orientation = LinearLayout.VERTICAL
        view.setBackgroundResource(R.drawable.hud_card)
        view.setPadding(
            padX, res.getDimensionPixelSize(R.dimen.hud_card_pad_top),
            padX, res.getDimensionPixelSize(R.dimen.hud_card_pad_bottom),
        )

        appName.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        view.addView(appName, line(inset, 0))
        view.addView(title, line(inset, lineGap))
        view.addView(zoom, line(inset, lineGap))
        view.addView(detection, line(inset, lineGap))
        view.addView(quality, line(inset, lineGap))
        qualityNote.maxLines = 2
        view.addView(qualityNote, line(inset, lineGap))

        val divider = View(context)
        divider.setBackgroundColor(context.getColor(R.color.hud_edge))
        val dividerSpot = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, res.getDimensionPixelSize(R.dimen.hud_hairline),
        )
        // Less room below the line than above it: the first row brings its own space.
        dividerSpot.setMargins(inset, dividerGap, inset, dividerGap / 2)
        view.addView(divider, dividerSpot)

        for (row in rows) {
            view.addView(
                row.box,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        // A notice from the host may need a second line; the panel's own hints never do.
        footer.maxLines = 2
        view.addView(footer, line(inset, dividerGap))
    }

    /** Shows [text]. Views whose words did not change are left alone. */
    fun draw(text: PanelText) {
        if (text == drawn) return
        drawn = text
        show(appName, text.appName)
        show(title, text.title)
        show(zoom, text.zoom)
        show(detection, text.detection)
        show(quality, text.quality)
        show(qualityNote, text.qualityNote)
        for ((index, row) in text.rows.withIndex()) rows.getOrNull(index)?.draw(row)
        show(footer, text.footer)
        footer.setTextColor(if (text.footerIsNotice) ink else softInk)
    }

    /** Sets [view]'s words; a line with nothing to say takes up no room. */
    private fun show(view: TextView, words: String?) {
        view.visibility = if (words == null) View.GONE else View.VISIBLE
        if (words != null && view.text.toString() != words) view.text = words
    }

    private fun line(inset: Int, gapAbove: Int): LinearLayout.LayoutParams {
        val spot = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        spot.setMargins(inset, gapAbove, inset, 0)
        return spot
    }

    /** One row: its name on the left; on the right its value between two arrows. */
    private inner class RowViews(context: Context) {
        val box = LinearLayout(context)
        private val label = hudLine(context, R.dimen.hud_text_row, R.color.hud_text)
        private val left = hudLine(context, R.dimen.hud_text_row, R.color.hud_text)
        private val value = hudLine(context, R.dimen.hud_text_row, R.color.hud_text_soft)
        private val right = hudLine(context, R.dimen.hud_text_row, R.color.hud_text)

        init {
            val res = context.resources
            val inset = res.getDimensionPixelSize(R.dimen.hud_text_inset)
            val arrowGap = res.getDimensionPixelSize(R.dimen.hud_arrow_gap)
            box.orientation = LinearLayout.HORIZONTAL
            box.gravity = Gravity.CENTER_VERTICAL
            box.minimumHeight = res.getDimensionPixelSize(R.dimen.hud_row_height)
            box.setPadding(inset, 0, inset, 0)

            left.setText(R.string.hud_arrow_left)
            right.setText(R.string.hud_arrow_right)
            left.setPadding(arrowGap, 0, arrowGap, 0)
            right.setPadding(arrowGap, 0, 0, 0)

            // The name gives way when the two do not fit side by side; the value is what changes
            // under the viewer's thumb and must stay whole.
            box.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            box.addView(left, LinearLayout.LayoutParams(wrap, wrap))
            box.addView(value, LinearLayout.LayoutParams(wrap, wrap))
            box.addView(right, LinearLayout.LayoutParams(wrap, wrap))
        }

        fun draw(row: RowText) {
            // The window cannot take focus, so the row the viewer is on is marked here by hand.
            box.setBackgroundResource(if (row.selected) R.drawable.hud_row_selected else 0)
            val labelInk = if (row.selected) inkOnRow else ink
            val valueInk = if (row.selected) inkOnRow else softInk
            label.setTextColor(labelInk)
            value.setTextColor(valueInk)
            left.setTextColor(labelInk)
            right.setTextColor(labelInk)

            val fade = if (row.available) 1f else UNAVAILABLE_ALPHA
            label.alpha = fade
            value.alpha = fade

            if (label.text.toString() != row.label) label.text = row.label
            val shown = row.value.orEmpty()
            if (value.text.toString() != shown) value.text = shown
            // Hidden arrows keep their room, so a value does not jump sideways when its row is chosen.
            left.visibility = if (row.selected && row.canGoLeft) View.VISIBLE else View.INVISIBLE
            right.visibility = if (row.selected && row.canGoRight) View.VISIBLE else View.INVISIBLE
        }
    }

    private companion object {
        /** How faded a row is that cannot be used right now. */
        const val UNAVAILABLE_ALPHA = 0.4f
    }
}
