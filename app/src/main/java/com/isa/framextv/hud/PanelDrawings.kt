package com.isa.framextv.hud

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import com.isa.framextv.R
import com.isa.framextv.core.PictureRect

// The two small drawings of the quick panel. Both draw only when what they show has changed.

/** The screen as an outline with the film on it: bars show as gaps, and what is cut off hangs over the edge, faded. */
internal class FilmSketch(context: Context) : View(context) {

    private val screenWidth = resources.getDimension(R.dimen.hud_sketch_screen_width)
    private val lineWidth = resources.getDimension(R.dimen.hud_sketch_line)
    private val corner = resources.getDimension(R.dimen.hud_sketch_corner)

    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = lineWidth
        color = context.getColor(R.color.hud_text)
    }
    private val inside = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.hud_film_cut) }

    private val screen = RectF()
    private val whole = RectF()

    private var film: PictureRect? = null

    /** Shows [film], given as in [PanelText.film]; null leaves the screen empty. */
    fun show(film: PictureRect?) {
        if (film == this.film) return
        this.film = film
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val screenHeight = screenWidth * 9f / 16f
        screen.set(0f, 0f, screenWidth, screenHeight)
        screen.offset((w - screenWidth) / 2f, (h - screenHeight) / 2f)
        inside.shader = LinearGradient(
            screen.left, 0f, screen.right, 0f,
            context.getColor(R.color.hud_film_from), context.getColor(R.color.hud_film_to), Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        film?.let {
            whole.set(
                screen.left + it.left * screen.width(), screen.top + it.top * screen.height(),
                screen.left + it.right * screen.width(), screen.top + it.bottom * screen.height(),
            )
            canvas.drawRoundRect(whole, corner, corner, cut)
            canvas.save()
            canvas.clipRect(screen)
            canvas.drawRect(whole, inside)
            canvas.restore()
        }
        canvas.drawRoundRect(screen, corner, corner, outline)
    }
}

/** Draws a row's [Gauge]. */
internal class GaugeView(context: Context) : View(context) {

    private val line = resources.getDimension(R.dimen.hud_gauge_line)
    private val knob = resources.getDimension(R.dimen.hud_gauge_knob)
    private val switchWidth = resources.getDimension(R.dimen.hud_switch_width)
    private val switchHeight = resources.getDimension(R.dimen.hud_switch_height)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var gauge: Gauge? = null
    private var onRow = false

    /** Shows [gauge]; [onRow] is true on the light bar of the row the viewer is on. */
    fun show(gauge: Gauge?, onRow: Boolean) {
        if (gauge == this.gauge && onRow == this.onRow) return
        this.gauge = gauge
        this.onRow = onRow
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        when (val shown = gauge) {
            is Gauge.Scale -> scale(canvas, shown)
            is Gauge.Switch -> switch(canvas, shown.on)
            null -> Unit
        }
    }

    /** A line with a mark where nothing is changed, filled from there to the knob. */
    private fun scale(canvas: Canvas, scale: Gauge.Scale) {
        val middle = height / 2f
        val room = width - knob
        val at = knob / 2f + scale.at.coerceIn(0f, 1f) * room
        val home = knob / 2f + scale.home.coerceIn(0f, 1f) * room
        paint.color = rest()
        canvas.drawRoundRect(0f, middle - line / 2f, width.toFloat(), middle + line / 2f, line, line, paint)
        canvas.drawRoundRect(home - line / 4f, middle - knob / 2f, home + line / 4f, middle + knob / 2f, line, line, paint)
        paint.color = lit()
        canvas.drawRect(minOf(at, home), middle - line / 2f, maxOf(at, home), middle + line / 2f, paint)
        canvas.drawCircle(at, middle, knob / 2f, paint)
    }

    /** At the right end of its room, next to the word it goes with. */
    private fun switch(canvas: Canvas, on: Boolean) {
        val top = (height - switchHeight) / 2f
        val left = width - switchWidth
        val round = switchHeight / 2f
        paint.color = if (on) lit() else rest()
        canvas.drawRoundRect(left, top, width.toFloat(), top + switchHeight, round, round, paint)
        paint.color = context.getColor(if (on && !onRow) R.color.hud_text_on_row else R.color.hud_text)
        canvas.drawCircle(if (on) width - round else left + round, top + round, round * KNOB_SHARE, paint)
    }

    private fun lit() = context.getColor(if (onRow) R.color.hud_gauge_on_row else R.color.hud_gauge)
    private fun rest() = context.getColor(if (onRow) R.color.hud_gauge_rest_on_row else R.color.hud_gauge_rest)

    private companion object {
        /** How much of the switch its knob fills. */
        const val KNOB_SHARE = 0.72f
    }
}
