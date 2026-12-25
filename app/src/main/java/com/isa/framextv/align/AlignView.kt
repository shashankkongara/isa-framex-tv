package com.isa.framextv.align

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import com.isa.framextv.R
import com.isa.framextv.core.align.MarkPattern
import com.isa.framextv.core.align.QrCode

/** Draws the test picture with the menu, or the pattern for the phone photos. It fills the whole screen. */
class AlignView(context: Context, private val logic: AlignLogic) : View(context) {

    /** The code with the address for the phone, or null while there is none. */
    var code: QrCode? = null
        set(value) {
            field = value
            invalidate()
        }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)

    /** One unit is a 1080th of the height. */
    private val u get() = height / 1080f

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        if (logic.mode == AlignLogic.Mode.PHOTOS) drawPhotos(canvas) else drawChart(canvas)
    }

    /** Lines, circles and a frame: a crooked picture shows at once. */
    private fun drawChart(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        line.strokeWidth = 1.5f * u
        line.color = GRID
        for (i in 1..15) canvas.drawLine(w * i / 16, 0f, w * i / 16, h, line)
        for (i in 1..8) canvas.drawLine(0f, h * i / 9, w, h * i / 9, line)
        line.color = SOFT
        canvas.drawCircle(w / 2, h / 2, h * 0.47f, line)
        for (x in listOf(1f, 15f)) for (y in listOf(1f, 8f)) canvas.drawCircle(w * x / 16, h * y / 9, h / 9, line)
        line.color = Color.WHITE
        line.strokeWidth = 6 * u
        canvas.drawRect(3 * u, 3 * u, w - 3 * u, h - 3 * u, line)
        if (logic.row == AlignLogic.Row.HANDLE || logic.mode == AlignLogic.Mode.HANDLE) drawHandle(canvas)
        drawMenu(canvas)
    }

    private fun drawHandle(canvas: Canvas) {
        val active = logic.mode == AlignLogic.Mode.HANDLE
        fill.color = if (active) ACCENT else SOFT
        val w = width.toFloat()
        val h = height.toFloat()
        val size = (if (active) 26 else 18) * u
        val points = logic.handle.corners.map { (if (it % 2 == 0) 0f else w) to (if (it < 2) 0f else h) }
        for ((x, y) in points) canvas.drawCircle(x, y, size * 2, fill)
        if (points.size == 2) {
            line.color = fill.color
            line.strokeWidth = size
            canvas.drawLine(points[0].first, points[0].second, points[1].first, points[1].second, line)
        }
    }

    private fun drawMenu(canvas: Canvas) {
        val rows = AlignLogic.Row.values()
        val wide = 860 * u
        val rowHigh = 58 * u
        val pad = 32 * u
        val menu = logic.mode == AlignLogic.Mode.MENU
        val high = pad * 2 + 64 * u + (if (menu) rows.size * rowHigh else 0f) + 96 * u
        val left = (width - wide) / 2
        var y = (height - high) / 2
        fill.color = CARD
        canvas.drawRoundRect(RectF(left, y, left + wide, y + high), 24 * u, 24 * u, fill)
        y += pad
        write(canvas, title(), left + pad, y, wide - 2 * pad, 38f, Color.WHITE)
        y += 64 * u
        if (menu) for (r in rows) {
            val chosen = r == logic.row
            if (chosen) {
                fill.color = ACCENT
                canvas.drawRoundRect(RectF(left + pad / 2, y, left + wide - pad / 2, y + rowHigh), 12 * u, 12 * u, fill)
            }
            val dim = r == AlignLogic.Row.UNDO && !logic.canUndo
            val colour = if (chosen) Color.BLACK else if (dim) SOFT else Color.WHITE
            write(canvas, name(r), left + pad, y + 11 * u, wide, 29f, colour)
            write(canvas, value(r), left + pad, y + 11 * u, wide - 2 * pad, 29f, colour, Layout.Alignment.ALIGN_OPPOSITE)
            y += rowHigh
        }
        write(canvas, foot(), left + pad, y + 18 * u, wide - 2 * pad, 25f, if (logic.note == AlignNote.NONE) LABEL else ACCENT)
    }

    private fun title(): String = when (logic.mode) {
        AlignLogic.Mode.OPENING -> string(R.string.align_opening)
        AlignLogic.Mode.CLOSING -> string(R.string.align_closing)
        AlignLogic.Mode.HANDLE -> string(handleName(logic.handle))
        else -> string(R.string.align_title)
    }

    private fun foot(): String = when {
        logic.mode == AlignLogic.Mode.FAILED -> string(R.string.align_failed)
        logic.mode == AlignLogic.Mode.OPENING || logic.mode == AlignLogic.Mode.CLOSING -> ""
        logic.note != AlignNote.NONE -> string(words(logic.note))
        logic.moving -> string(R.string.align_moving)
        logic.mode == AlignLogic.Mode.HANDLE -> string(R.string.align_hint_handle)
        else -> string(R.string.align_hint_menu)
    }

    private fun name(row: AlignLogic.Row) = string(
        when (row) {
            AlignLogic.Row.AUTO -> R.string.align_row_auto
            AlignLogic.Row.SIZE -> R.string.align_row_size
            AlignLogic.Row.HANDLE -> R.string.align_row_handle
            AlignLogic.Row.STEP -> R.string.align_row_step
            AlignLogic.Row.UNDO -> R.string.align_row_undo
            AlignLogic.Row.PLAIN -> R.string.align_row_plain
            AlignLogic.Row.DONE -> R.string.align_row_done
        },
    )

    private fun value(row: AlignLogic.Row): String = when (row) {
        AlignLogic.Row.SIZE -> logic.size?.let { context.getString(R.string.align_size, Math.round(it * 100).toInt()) } ?: string(R.string.align_size_none)
        AlignLogic.Row.HANDLE -> context.getString(R.string.align_choice, string(handleName(logic.handle)))
        AlignLogic.Row.STEP -> context.getString(R.string.align_step, logic.step)
        else -> ""
    }

    /** The dots stand where [MarkPattern] says. Between them, small and dim: the code and what to do. */
    private fun drawPhotos(canvas: Canvas) {
        fill.color = Color.WHITE
        val r = (MarkPattern.RADIUS * width).toFloat()
        for (p in MarkPattern.marks(width.toDouble(), height.toDouble())) canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), r, fill)
        val middle = width / 2f
        val c = code
        if (c == null) {
            write(canvas, string(R.string.align_photo_no_network), middle - 400 * u, height * 0.29f, 800 * u, 30f, Color.WHITE, Layout.Alignment.ALIGN_CENTER)
        } else {
            val cell = Math.floor(236.0 * u / (c.size + 8)).toFloat().coerceAtLeast(1f)
            val side = cell * (c.size + 8)
            val left = Math.round(middle - side / 2).toFloat()
            val top = Math.round(height * 0.31f - side / 2).toFloat()
            fill.color = Color.WHITE
            canvas.drawRect(left, top, left + side, top + side, fill)
            fill.color = Color.BLACK
            fill.isAntiAlias = false
            for (y in 0 until c.size) for (x in 0 until c.size) if (c.dark(x, y)) {
                canvas.drawRect(left + (x + 4) * cell, top + (y + 4) * cell, left + (x + 5) * cell, top + (y + 5) * cell, fill)
            }
            fill.isAntiAlias = true
        }
        val said = if (logic.note == AlignNote.NONE) string(R.string.align_photo_scan) else string(words(logic.note))
        val count = context.getString(R.string.align_photo_count, logic.photos.size, maxOf(AlignLogic.NEEDED, logic.photos.size + if (logic.note == AlignNote.PHOTO_MOVE_ON) 1 else 0))
        write(canvas, "$said\n$count · ${string(R.string.align_photo_back)}", middle - 620 * u, height * 0.625f, 1240 * u, 28f, LABEL, Layout.Alignment.ALIGN_CENTER)
    }

    private fun write(canvas: Canvas, words: String, x: Float, y: Float, wide: Float, size: Float, colour: Int, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL) {
        if (words.isEmpty()) return
        text.textSize = size * u
        text.color = colour
        canvas.save()
        canvas.translate(x, y)
        StaticLayout.Builder.obtain(words, 0, words.length, text, wide.toInt().coerceAtLeast(1)).setAlignment(align).build().draw(canvas)
        canvas.restore()
    }

    private fun string(id: Int): String = context.getString(id)

    companion object {
        private const val GRID = 0xFF4A5560.toInt()
        private const val SOFT = 0xFF8A97A3.toInt()
        private const val LABEL = 0xFFC4CDD5.toInt()
        private const val ACCENT = 0xFFFFC44D.toInt()
        private const val CARD = 0xF0161B20.toInt()

        fun handleName(handle: Handle): Int = when (handle) {
            Handle.TOP_LEFT -> R.string.align_top_left
            Handle.TOP -> R.string.align_top
            Handle.TOP_RIGHT -> R.string.align_top_right
            Handle.RIGHT -> R.string.align_right
            Handle.BOTTOM_RIGHT -> R.string.align_bottom_right
            Handle.BOTTOM -> R.string.align_bottom
            Handle.BOTTOM_LEFT -> R.string.align_bottom_left
            Handle.LEFT -> R.string.align_left
        }

        fun words(note: AlignNote): Int = when (note) {
            AlignNote.NONE, AlignNote.PHOTO_GOOD -> R.string.align_note_photo_good
            AlignNote.PHOTO_MOVE_ON -> R.string.align_note_photo_move_on
            AlignNote.PHOTO_NO_MARKS -> R.string.align_note_photo_no_marks
            AlignNote.PHOTO_NO_LENS -> R.string.align_note_photo_no_lens
            AlignNote.PHOTO_UNREADABLE -> R.string.align_note_photo_unreadable
            AlignNote.PHOTO_WAIT -> R.string.align_note_photo_wait
            AlignNote.ALIGNED -> R.string.align_note_aligned
            AlignNote.TOO_CROOKED -> R.string.align_note_too_crooked
            AlignNote.PHOTOS_DISAGREE -> R.string.align_note_photos_disagree
            AlignNote.AT_END -> R.string.align_note_at_end
        }
    }
}
