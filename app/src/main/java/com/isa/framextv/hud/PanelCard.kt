package com.isa.framextv.hud

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.isa.framextv.R
import kotlin.math.ceil

/**
 * The quick panel's card: at the top a small drawing of the film on the screen with the facts beside
 * it, then the rows in three groups, then the last line. It only draws a [PanelText]; where it sits
 * on screen is [CornerOverlay]'s business, and buttons and the host are [QuickPanel]'s.
 */
internal class PanelCard(context: Context) {

    /** The card, ready to be put on screen. */
    val view = LinearLayout(context)

    private val res = context.resources

    /** How wide the card is, in pixels. */
    val width: Int = px(R.dimen.hud_card_width)

    private val ink = context.getColor(R.color.hud_text)
    private val softInk = context.getColor(R.color.hud_text_soft)
    private val inkOnRow = context.getColor(R.color.hud_text_on_row)
    private val strong = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private val sketch = FilmSketch(context)
    private val heading = hudLine(context, R.dimen.hud_text_heading, R.color.hud_text)
    private val appName = hudLine(context, R.dimen.hud_text_small, R.color.hud_text_soft)
    private val zoom = hudLine(context, R.dimen.hud_text_small, R.color.hud_text)
    private val qualityBadge = hudLine(context, R.dimen.hud_text_small, R.color.hud_badge_text)
    private val qualityNumbers = hudLine(context, R.dimen.hud_text_small, R.color.hud_text_soft)
    private val qualityNote = hudLine(context, R.dimen.hud_text_small, R.color.hud_text_soft)
    private val dividers = HashMap<PanelRow, View>()
    private val rows = PanelRow.entries.map { RowViews(context, isScale = it in SCALES) }
    private val footer = hudLine(context, R.dimen.hud_text_small, R.color.hud_text_soft)

    private var drawn: PanelText? = null

    init {
        val inset = px(R.dimen.hud_text_inset)
        val lineGap = px(R.dimen.hud_line_gap)
        val headerGap = px(R.dimen.hud_header_gap)
        val padX = px(R.dimen.hud_card_pad_x)

        view.orientation = LinearLayout.VERTICAL
        view.setBackgroundResource(R.drawable.hud_card)
        view.setPadding(padX, px(R.dimen.hud_card_pad_top), padX, px(R.dimen.hud_card_pad_bottom))

        heading.typeface = strong
        val names = LinearLayout(context)
        names.isBaselineAligned = true
        names.addView(heading, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val afterHeading = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        afterHeading.leftMargin = headerGap
        names.addView(appName, afterHeading)
        view.addView(names, line(inset, 0))

        qualityBadge.typeface = strong
        qualityBadge.setBackgroundResource(R.drawable.hud_badge)
        padAsBadge(qualityBadge)
        val facts = LinearLayout(context)
        facts.orientation = LinearLayout.VERTICAL
        facts.addView(zoom, line(0, 0))
        val badge = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        badge.topMargin = lineGap
        facts.addView(qualityBadge, badge)
        facts.addView(qualityNumbers, line(0, lineGap))

        val picture = LinearLayout(context)
        picture.gravity = Gravity.CENTER_VERTICAL
        picture.addView(sketch, LinearLayout.LayoutParams(px(R.dimen.hud_sketch_width), px(R.dimen.hud_sketch_height)))
        val beside = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        beside.leftMargin = px(R.dimen.hud_sketch_gap)
        picture.addView(facts, beside)
        view.addView(picture, line(inset, headerGap))

        qualityNote.maxLines = 2
        view.addView(qualityNote, line(inset, lineGap))

        addDivider(context, headerGap)
        for ((row, views) in PanelRow.entries.zip(rows)) {
            if (row in STARTS_A_GROUP) dividers[row] = addDivider(context, px(R.dimen.hud_divider_gap))
            view.addView(views.box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        // A notice from the host may need a second line; the panel's own hints never do.
        footer.maxLines = 2
        view.addView(footer, line(inset, headerGap))
    }

    /** Shows [text]. Views whose words did not change are left alone. */
    fun draw(text: PanelText) {
        if (text == drawn) return
        drawn = text
        sketch.show(text.film)
        // The film is what the viewer knows this by. Many apps do not tell its name.
        show(heading, text.title ?: text.appName)
        show(appName, text.appName.takeIf { text.title != null })
        // One line for the two, so the card keeps its height while the viewer compares.
        show(zoom, text.detection ?: text.zoom)
        val parts = text.quality?.let { qualityParts(it) }
        show(qualityBadge, parts?.first)
        show(qualityNumbers, parts?.second)
        show(qualityNote, text.qualityNote)
        // One page at a time: the rows of the other take up no room.
        val shown = text.rows.associateBy { it.row }
        for ((row, views) in PanelRow.entries.zip(rows)) {
            val line = shown[row]
            views.box.visibility = if (line == null) View.GONE else View.VISIBLE
            dividers[row]?.visibility = views.box.visibility
            line?.let(views::draw)
        }
        show(footer, text.footer)
        footer.setTextColor(if (text.footerIsNotice) ink else softInk)
    }

    /** Sets [view]'s words; a line with nothing to say takes up no room. */
    private fun show(view: TextView, words: String?) {
        view.visibility = if (words == null) View.GONE else View.VISIBLE
        if (words != null && view.text.toString() != words) view.text = words
    }

    private fun px(dimen: Int): Int = res.getDimensionPixelSize(dimen)

    private fun padAsBadge(view: TextView) {
        val x = px(R.dimen.hud_badge_pad_x)
        val y = px(R.dimen.hud_badge_pad_y)
        view.setPadding(x, y, x, y)
    }

    private fun addDivider(context: Context, gapAbove: Int): View {
        val divider = View(context)
        divider.setBackgroundColor(context.getColor(R.color.hud_divider))
        val spot = LinearLayout.LayoutParams(MATCH_PARENT, px(R.dimen.hud_hairline))
        val inset = px(R.dimen.hud_text_inset)
        spot.setMargins(inset, gapAbove, inset, px(R.dimen.hud_divider_gap))
        view.addView(divider, spot)
        return divider
    }

    private fun line(inset: Int, gapAbove: Int): LinearLayout.LayoutParams {
        val spot = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        spot.setMargins(inset, gapAbove, inset, 0)
        return spot
    }

    /**
     * One row: its name on the left, and on the right its value between two arrows. On a row that
     * [isScale] the arrows are at the ends of the scale, and the value stands after it.
     */
    private inner class RowViews(context: Context, isScale: Boolean) {
        val box = LinearLayout(context)
        private val label = hudLine(context, R.dimen.hud_text_row, R.color.hud_text)
        private val gauge = GaugeView(context)
        private val left = ImageView(context)
        private val value = hudLine(context, R.dimen.hud_text_row, R.color.hud_text_soft)
        private val right = ImageView(context)
        private val okKey = hudLine(context, R.dimen.hud_text_small, R.color.hud_text)

        init {
            val inset = px(R.dimen.hud_text_inset)
            box.gravity = Gravity.CENTER_VERTICAL
            box.minimumHeight = px(R.dimen.hud_row_height)
            box.setPadding(inset, 0, inset, 0)

            left.setImageResource(R.drawable.hud_ic_left)
            right.setImageResource(R.drawable.hud_ic_right)
            value.gravity = Gravity.RIGHT
            // Figures of one width: a number that counts up under the thumb does not tremble.
            value.fontFeatureSettings = "tnum"
            okKey.setText(R.string.hud_key_ok)
            okKey.typeface = strong
            okKey.setBackgroundResource(R.drawable.hud_key)
            padAsBadge(okKey)

            // The name gives way when the two do not fit side by side; the value is what changes
            // under the viewer's thumb and must stay whole.
            box.addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val gaugeSpot = LinearLayout.LayoutParams(px(R.dimen.hud_gauge_width), px(R.dimen.hud_row_height))
            val valueSpot = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            val arrow = px(R.dimen.hud_arrow_size)
            val gap = px(R.dimen.hud_arrow_gap)
            val leftSpot = LinearLayout.LayoutParams(arrow, arrow)
            leftSpot.setMargins(gap, 0, gap, 0)
            val rightSpot = LinearLayout.LayoutParams(arrow, arrow)
            if (isScale) {
                // As wide as the widest value, so the scale stands still while its number changes.
                value.minWidth = ceil(value.paint.measureText(context.getString(R.string.hud_move_down, 100))).toInt()
                rightSpot.setMargins(gap, 0, gap, 0)
                // Ends where the values of the other rows do, which leave room for an arrow.
                valueSpot.rightMargin = arrow + gap - inset / 2
                box.addView(left, leftSpot)
                box.addView(gauge, gaugeSpot)
                box.addView(right, rightSpot)
                box.addView(value, valueSpot)
            } else {
                // The arrow's own empty edge goes into the row's.
                rightSpot.setMargins(gap, 0, -inset / 2, 0)
                box.addView(gauge, gaugeSpot)
                box.addView(left, leftSpot)
                box.addView(value, valueSpot)
                box.addView(right, rightSpot)
            }
            val okSpot = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            okSpot.leftMargin = px(R.dimen.hud_key_gap)
            box.addView(okKey, okSpot)
        }

        fun draw(row: RowText) {
            // The window cannot take focus, so the row the viewer is on is marked here by hand.
            box.setBackgroundResource(if (row.selected) R.drawable.hud_row_selected else 0)
            label.setTextColor(if (row.selected) inkOnRow else ink)
            value.setTextColor(if (row.selected) inkOnRow else softInk)
            label.typeface = if (row.selected) strong else Typeface.DEFAULT

            val fade = if (row.available) 1f else UNAVAILABLE_ALPHA
            label.alpha = fade
            value.alpha = fade

            if (label.text.toString() != row.label) label.text = row.label
            val shown = row.value.orEmpty()
            if (value.text.toString() != shown) value.text = shown

            gauge.visibility = if (row.gauge == null) View.GONE else View.VISIBLE
            gauge.show(row.gauge, row.selected)

            // Hidden arrows keep their room, so a value does not jump sideways when its row is chosen.
            left.visibility = if (row.selected && row.canGoLeft) View.VISIBLE else View.INVISIBLE
            right.visibility = when {
                row.selected && row.takesOk -> View.GONE
                row.selected && row.canGoRight -> View.VISIBLE
                else -> View.INVISIBLE
            }
            okKey.visibility = if (row.selected && row.takesOk) View.VISIBLE else View.GONE
        }
    }

    private companion object {
        /** How faded a row is that cannot be used right now. */
        const val UNAVAILABLE_ALPHA = 0.4f

        /** The rows whose value is a place on a scale. */
        val SCALES = setOf(PanelRow.SIZE, PanelRow.MOVE) + PanelRow.entries.filter { it.setting != null }

        /** The rows with a line above them: first the picture, then what is kept, then what OK does. */
        val STARTS_A_GROUP = setOf(PanelRow.SUBTITLES, PanelRow.PICTURE, PanelRow.COLOUR)
    }
}
