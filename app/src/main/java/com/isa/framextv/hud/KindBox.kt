package com.isa.framextv.hud

import android.accessibilityservice.AccessibilityService
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.isa.framextv.R
import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.ZoomSpec

/**
 * The small box beside the projector's picture menu: Dolby Vision, HDR10 or SDR. That menu belongs to
 * the maker and takes no entries of other apps. Like the quick panel this never takes focus; the
 * service passes it the buttons. Main thread only.
 */
internal class KindBox(
    private val service: AccessibilityService,
    private val state: () -> KindState,
    private val onAction: (KindAction) -> Unit,
) {
    private class RowViews(val box: LinearLayout, val mark: ImageView, val label: TextView)

    private val overlay = CornerOverlay(service, "FrameX picture type")
    private val session = KindSession()
    private val gate = KeyGate()
    private var card: LinearLayout? = null
    private var rows: Map<PictureKind, RowViews> = emptyMap()
    private var footer: TextView? = null

    val isShowing: Boolean get() = card != null

    fun show(zoom: ZoomSpec) = guarded("picture type show") {
        overlay.screenIsAt(zoom)
        if (card == null) {
            session.reset()
            gate.reset()
            val fresh = build()
            if (!overlay.put(fresh, px(R.dimen.hud_card_width))) return@guarded
            card = fresh
        }
        draw()
    }

    fun hide() = guarded("picture type hide") {
        if (card == null) return@guarded
        card = null
        rows = emptyMap()
        footer = null
        session.reset()
        overlay.take()
    }

    fun refresh() = guarded("picture type refresh") { if (card != null) draw() }

    /** One button event. True when it is the box's, and must be kept from the menu. Safe to call when hidden. */
    fun onKey(event: KeyEvent): Boolean {
        val button = PanelButton.of(event.keyCode)
        val verdict = guarded("picture type key", KeyGate.PASS) {
            gate.judge(
                event.action, event.keyCode, event.repeatCount, event.downTime, event.eventTime,
                showing = card != null && session.wants(button),
            )
        }
        guarded("picture type press") {
            verdict.press?.let { pressed ->
                val action = session.press(pressed, state())
                if (action != null) onAction(action)
                if (card != null) draw()
            }
        }
        return verdict.consumed
    }

    private fun draw() {
        val now = state()
        for ((kind, row) in rows) {
            val here = session.inside && kind == session.selected
            row.box.setBackgroundResource(if (here) R.drawable.hud_row_selected else 0)
            val ink = service.getColor(if (here) R.color.hud_text_on_row else R.color.hud_text)
            row.label.setTextColor(ink)
            row.mark.setImageResource(if (kind == now.chosen) R.drawable.ui_ic_radio_on else R.drawable.ui_ic_radio_off)
            row.mark.setColorFilter(ink)
        }
        footer?.text = when (session.hint(now)) {
            KindHint.ENTER -> service.getString(R.string.kind_hint_enter)
            KindHint.PICK -> service.getString(R.string.kind_hint_pick)
            KindHint.HD -> service.getString(R.string.kind_hint_hd)
            KindHint.RESTART -> service.getString(R.string.kind_hint_restart, now.app)
            KindHint.LATER -> service.getString(R.string.kind_hint_later)
            KindHint.IN_USE -> service.getString(R.string.kind_hint_in_use)
            KindHint.FAILED -> service.getString(R.string.kind_hint_failed)
        }
    }

    private fun build(): LinearLayout {
        val inset = px(R.dimen.hud_text_inset)
        val fresh = LinearLayout(service)
        fresh.orientation = LinearLayout.VERTICAL
        fresh.setBackgroundResource(R.drawable.hud_card)
        fresh.setPadding(px(R.dimen.hud_card_pad_x), px(R.dimen.hud_card_pad_top), px(R.dimen.hud_card_pad_x), px(R.dimen.hud_card_pad_bottom))
        val heading = hudLine(service, R.dimen.hud_text_heading, R.color.hud_text)
        heading.setText(R.string.kind_title)
        fresh.addView(heading, line(inset, 0))
        rows = PictureKind.entries.associateWith { kind ->
            val box = LinearLayout(service)
            box.gravity = Gravity.CENTER_VERTICAL
            box.minimumHeight = px(R.dimen.hud_row_height)
            box.setPadding(inset, 0, inset, 0)
            val mark = ImageView(service)
            val size = px(R.dimen.hud_text_heading)
            box.addView(mark, LinearLayout.LayoutParams(size, size).apply { marginEnd = inset })
            val label = hudLine(service, R.dimen.hud_text_row, R.color.hud_text)
            label.setText(
                when (kind) {
                    PictureKind.DOLBY_VISION -> R.string.kind_dolby
                    PictureKind.HDR10 -> R.string.kind_hdr10
                    PictureKind.SDR -> R.string.kind_sdr
                },
            )
            box.addView(label)
            fresh.addView(box, line(0, if (kind.ordinal == 0) px(R.dimen.hud_divider_gap) else 0))
            RowViews(box, mark, label)
        }
        val last = hudLine(service, R.dimen.hud_text_small, R.color.hud_text_soft)
        // Always this many lines, so that the box does not jump when the words change.
        last.setLines(HINT_LINES)
        fresh.addView(last, line(inset, px(R.dimen.hud_divider_gap)))
        footer = last
        return fresh
    }

    private fun line(inset: Int, above: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(inset, above, inset, 0) }

    private fun px(id: Int) = service.resources.getDimensionPixelSize(id)

    private companion object {
        const val HINT_LINES = 3
    }
}
