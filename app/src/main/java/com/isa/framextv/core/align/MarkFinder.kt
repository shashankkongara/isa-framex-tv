package com.isa.framextv.core.align

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The pattern for the phone photos: fifteen white discs on black, five across and three down. Places are parts of the picture. */
object MarkPattern {
    const val COLUMNS = 5
    const val ROWS = 3

    /** Radius of a disc as a part of the picture's width. */
    const val RADIUS = 0.032

    /** The middles of the discs, row by row, for a picture of [width] by [height]. */
    fun marks(width: Double, height: Double): List<Pt> = List(COLUMNS * ROWS) { i ->
        Pt(width * (0.1 + 0.2 * (i % COLUMNS)), height * (0.12 + 0.38 * (i / COLUMNS)))
    }
}

/** Finds the discs of [MarkPattern] in a photo that is the right way up. Lamps, windows and furniture may be in it too. */
object MarkFinder {

    private class Blob(val x: Double, val y: Double, val area: Double)

    /**
     * The middles of the discs in the order of [MarkPattern.marks], in pixels, or null when they are
     * not all found beyond doubt. [grey] holds the brightness (0 to 255) of [width] by [height] pixels, row by row.
     */
    fun find(grey: ByteArray, width: Int, height: Int): List<Pt>? {
        if (width < 100 || height < 100 || grey.size < width * height) return null
        val blobs = blobs(bright(grey, width, height), width, height).sortedByDescending { it.area }
        val need = MarkPattern.COLUMNS * MarkPattern.ROWS
        // The discs are of similar size, so they stand next to each other in a list sorted by size.
        for (extra in 0..MAX_EXTRA) for (from in 0..blobs.size - need - extra) {
            val group = blobs.subList(from, from + need + extra)
            if (group.first().area > group.last().area * MAX_SPREAD) continue
            val points = group.map { Pt(it.x, it.y) }
            // A lamp of the size of a disc may stand among them, so each way of leaving out the extra ones is tried.
            without(points, extra, 0) { order(it) }?.let { return it }
        }
        return null
    }

    private fun without(points: List<Pt>, count: Int, from: Int, test: (List<Pt>) -> List<Pt>?): List<Pt>? {
        if (count == 0) return test(points)
        for (i in from..points.size - count) without(points.filterIndexed { k, _ -> k != i }, count - 1, i, test)?.let { return it }
        return null
    }

    /** Marks each pixel that is clearly brighter than the area around it. */
    private fun bright(grey: ByteArray, w: Int, h: Int): BooleanArray {
        val sums = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) {
                row += grey[y * w + x].toInt() and 255
                sums[(y + 1) * (w + 1) + x + 1] = sums[y * (w + 1) + x + 1] + row
            }
        }
        val r = max(w, h) / 14
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - r); val y1 = min(h, y + r + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - r); val x1 = min(w, x + r + 1)
                val sum = sums[y1 * (w + 1) + x1] - sums[y0 * (w + 1) + x1] - sums[y1 * (w + 1) + x0] + sums[y0 * (w + 1) + x0]
                val mean = sum.toDouble() / ((y1 - y0) * (x1 - x0))
                out[y * w + x] = (grey[y * w + x].toInt() and 255) > mean * 1.2 + 6
            }
        }
        return out
    }

    /** The connected bright spots that have the shape of a disc seen at an angle. */
    private fun blobs(on: BooleanArray, w: Int, h: Int): List<Blob> {
        val found = ArrayList<Blob>()
        val stack = IntArray(w * h)
        val least = max(30.0, w.toDouble() * h * 0.00004)
        for (start in on.indices) if (on[start]) {
            var top = 0
            stack[top++] = start
            on[start] = false
            var n = 0L; var sx = 0.0; var sy = 0.0; var xx = 0.0; var yy = 0.0; var xy = 0.0
            var edge = false
            while (top > 0) {
                val i = stack[--top]
                val x = i % w; val y = i / w
                n++; sx += x; sy += y
                xx += x.toDouble() * x; yy += y.toDouble() * y; xy += x.toDouble() * y
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) { edge = true }
                if (x > 0 && on[i - 1]) { on[i - 1] = false; stack[top++] = i - 1 }
                if (x < w - 1 && on[i + 1]) { on[i + 1] = false; stack[top++] = i + 1 }
                if (y > 0 && on[i - w]) { on[i - w] = false; stack[top++] = i - w }
                if (y < h - 1 && on[i + w]) { on[i + w] = false; stack[top++] = i + w }
            }
            if (edge || n < least) continue
            val cx = sx / n; val cy = sy / n
            val a = xx / n - cx * cx; val b = yy / n - cy * cy; val c = xy / n - cx * cy
            // A filled ellipse covers 4 pi times the root of this number; other shapes cover less.
            val det = a * b - c * c
            if (det <= 0) continue
            val fill = n / (4 * PI * sqrt(det))
            val spread = sqrt((a - b) * (a - b) + 4 * c * c)
            val long = sqrt((a + b + spread) / 2); val short = sqrt(max(1e-9, (a + b - spread) / 2))
            if (fill > 0.94 && long / short < 3) found.add(Blob(cx, cy, n.toDouble()))
        }
        return found
    }

    /** Puts [points] into the order of the pattern, or null when they do not form it. Points that do not belong are left out. */
    private fun order(points: List<Pt>): List<Pt>? {
        val ideal = MarkPattern.marks(16.0, 9.0)
        val last = ideal.size - 1
        val corner = listOf(0, MarkPattern.COLUMNS - 1, last - MarkPattern.COLUMNS + 1, last)
        val seen = listOf(
            points.minByOrNull { it.x + it.y }!!, points.maxByOrNull { it.x - it.y }!!,
            points.minByOrNull { it.x - it.y }!!, points.maxByOrNull { it.x + it.y }!!,
        )
        if (seen.toSet().size < 4) return null
        val rough = PlaneMap.fit(corner.map { ideal[it] }, seen) ?: return null
        val size = hypot(seen[1].x - seen[0].x, seen[1].y - seen[0].y)
        fun match(map: PlaneMap, slack: Double): List<Pt>? {
            val hits = ideal.map { p ->
                val at = map.map(p) ?: return null
                points.minByOrNull { hypot(it.x - at.x, it.y - at.y) }!!.takeIf { hypot(it.x - at.x, it.y - at.y) < slack } ?: return null
            }
            return hits.takeIf { it.toSet().size == ideal.size }
        }
        val first = match(rough, size * 0.05) ?: return null
        return match(PlaneMap.fit(ideal, first) ?: return null, size * 0.008)
    }

    private const val MAX_EXTRA = 3
    private const val MAX_SPREAD = 6.0
}
