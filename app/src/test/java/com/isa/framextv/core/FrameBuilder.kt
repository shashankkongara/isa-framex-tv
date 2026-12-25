package com.isa.framextv.core

import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Paints stand-in screenshots for the detector tests.
 *
 * Everything is drawn [detail] times larger than the frame and then averaged down, the way a real
 * screenshot is scaled before the detector sees it. Edges that fall between two lines therefore
 * come out as one half-bright line, and text comes out as a grey smear, as on the device.
 *
 * Places are given as fractions of the frame (0 to 1), like [PictureRect].
 */
internal class FrameBuilder(val width: Int, val height: Int, seed: Long = 1L, private val detail: Int = 4) {

    private val w = width * detail
    private val h = height * detail
    private val big = FloatArray(w * h)
    private val random = Random(seed)
    private var grain = 0

    /** The whole frame in one brightness. */
    fun fill(level: Int): FrameBuilder = box(PictureRect.FULL, level)

    /** A plain rectangle. */
    fun box(rect: PictureRect, level: Int): FrameBuilder {
        paint(Area(rect)) { _, _ -> level.toFloat() }
        return this
    }

    /**
     * A busy, film-like picture: soft shapes of every brightness between [low] and [high].
     * [look] picks a different picture.
     */
    fun film(rect: PictureRect, low: Int = 40, high: Int = 230, look: Int = 0): FrameBuilder {
        val area = Area(rect)
        val waves = Waves(area, 4, 1000L + look, slowest = 0.6f, range = 5f)
        val weight = floatArrayOf(0.34f, 0.28f, 0.22f, 0.16f)
        paint(area) { x, y ->
            var v = 0f
            for (k in 0 until 4) v += weight[k] * waves.at(k, x, y)
            // Sums of waves crowd around the middle; stretch them so the whole range is used.
            val spread = (0.5f + v * 0.85f).coerceIn(0f, 1f)
            low + (high - low) * spread
        }
        return this
    }

    /** An even slope of brightness, from [from] in the top left corner of [rect] to [to] in the bottom right one. */
    fun slope(rect: PictureRect, from: Int, to: Int): FrameBuilder {
        val area = Area(rect)
        val across = (area.x1 - area.x0).toFloat()
        val down = (area.y1 - area.y0).toFloat()
        val length = across * across + down * down
        paint(area) { x, y ->
            // How far along the diagonal this pixel lies, 0 to 1.
            val along = ((x - area.x0) * across + (y - area.y0) * down) / length
            from + (to - from) * along
        }
        return this
    }

    /**
     * A night scene: black with soft lights. [share] is roughly how much of [rect] ends up brighter
     * than black.
     */
    fun night(rect: PictureRect, share: Float, look: Int = 0): FrameBuilder {
        val area = Area(rect)
        val waves = Waves(area, 3, 2000L + look, slowest = 0.5f, range = 3f)
        paint(area) { x, y ->
            var v = 0f
            for (k in 0 until 3) v += waves.at(k, x, y) / 3f
            // v lies between -1 and 1 and is mostly near 0; only its highest part is lit.
            val cut = 0.75f - share * 1.5f
            if (v > cut) min(255f, 30f + (v - cut) * 600f) else 4f
        }
        return this
    }

    /**
     * Lines of text, like subtitles or a title: [lines] rows of letters inside [rect], drawn as the
     * strokes letters are made of. About four pixels in ten are lit where there is text.
     */
    fun text(rect: PictureRect, lines: Int = 1, level: Int = 235): FrameBuilder {
        val x0 = (rect.left * w).roundToInt()
        val x1 = (rect.right * w).roundToInt()
        val y0 = (rect.top * h).roundToInt()
        val y1 = (rect.bottom * h).roundToInt()
        val pitch = (y1 - y0).toFloat() / lines
        val tall = (pitch * 0.7f).roundToInt().coerceAtLeast(2)
        val wide = max(2, (tall * 0.55f).roundToInt())
        val stroke = max(1, (wide * 0.2f).roundToInt())
        for (line in 0 until lines) {
            val ly = y0 + (line * pitch).roundToInt()
            var x = x0
            while (x + wide <= x1) {
                if (random.nextFloat() > 0.15f) {
                    // Two uprights and one cross stroke make a believable letter.
                    fillBig(x + stroke, ly, x + 2 * stroke, ly + tall, level)
                    fillBig(x + wide - 2 * stroke, ly, x + wide - stroke, ly + tall, level)
                    val bar = ly + random.nextInt(3) * (tall - stroke) / 2
                    fillBig(x + stroke, bar, x + wide - stroke, bar + stroke, level)
                }
                x += wide + stroke
            }
        }
        return this
    }

    /** Random noise of up to plus or minus [amount] on every pixel of the finished frame. */
    fun grain(amount: Int): FrameBuilder {
        grain = amount
        return this
    }

    /** The finished frame: one brightness byte per pixel, row by row, as the detector takes it. */
    fun build(): ByteArray {
        val out = ByteArray(width * height)
        val area = (detail * detail).toFloat()
        for (y in 0 until height) {
            for (x in 0 until width) {
                var sum = 0f
                for (dy in 0 until detail) {
                    val row = (y * detail + dy) * w + x * detail
                    for (dx in 0 until detail) sum += big[row + dx]
                }
                var v = (sum / area).roundToInt()
                if (grain > 0) v += random.nextInt(2 * grain + 1) - grain
                out[y * width + x] = v.coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    private inline fun paint(area: Area, level: (Int, Int) -> Float) {
        for (y in area.y0 until area.y1) {
            for (x in area.x0 until area.x1) big[y * w + x] = level(x, y)
        }
    }

    private fun fillBig(x0: Int, y0: Int, x1: Int, y1: Int, level: Int) {
        for (y in max(0, y0) until min(h, y1)) {
            for (x in max(0, x0) until min(w, x1)) big[y * w + x] = level.toFloat()
        }
    }

    /** The part of the canvas that [rect] covers, in canvas pixels; the end ones are not included. */
    private inner class Area(rect: PictureRect) {
        val x0 = (rect.left * w).roundToInt().coerceIn(0, w)
        val x1 = (rect.right * w).roundToInt().coerceIn(0, w)
        val y0 = (rect.top * h).roundToInt().coerceIn(0, h)
        val y1 = (rect.bottom * h).roundToInt().coerceIn(0, h)
    }

    /**
     * A few slanted waves, each between -1 and 1, for the pixels of [area]. [seed] picks how many
     * times each one swings across the whole frame ([slowest] to [slowest] + [range]) and where it
     * starts. The sine of "across plus down" is put together from one short table for each, which
     * is far quicker than working out a sine for every pixel.
     */
    private inner class Waves(private val area: Area, count: Int, seed: Long, slowest: Float, range: Float) {
        private val sinX: Array<FloatArray>
        private val cosX: Array<FloatArray>
        private val sinY: Array<FloatArray>
        private val cosY: Array<FloatArray>

        init {
            val pick = Random(seed)
            val fx = FloatArray(count) { slowest + pick.nextFloat() * range }
            val fy = FloatArray(count) { slowest + pick.nextFloat() * range }
            val phase = FloatArray(count) { pick.nextFloat() * 2f * PI.toFloat() }
            val across = area.x1 - area.x0
            val down = area.y1 - area.y0
            sinX = Array(count) { k -> FloatArray(across) { i -> sin(2.0 * PI * fx[k] * (area.x0 + i) / w + phase[k]).toFloat() } }
            cosX = Array(count) { k -> FloatArray(across) { i -> cos(2.0 * PI * fx[k] * (area.x0 + i) / w + phase[k]).toFloat() } }
            sinY = Array(count) { k -> FloatArray(down) { i -> sin(2.0 * PI * fy[k] * (area.y0 + i) / h).toFloat() } }
            cosY = Array(count) { k -> FloatArray(down) { i -> cos(2.0 * PI * fy[k] * (area.y0 + i) / h).toFloat() } }
        }

        /** Wave [k] at canvas pixel ([x], [y]), which must lie inside the area. */
        fun at(k: Int, x: Int, y: Int): Float {
            val i = x - area.x0
            val j = y - area.y0
            return sinX[k][i] * cosY[k][j] + cosX[k][i] * sinY[k][j]
        }
    }

    companion object {
        /** The usual test frame: what a 1920 x 1080 screenshot is scaled down to. */
        fun tv(seed: Long = 1L): FrameBuilder = FrameBuilder(320, 180, seed)
    }
}
