package com.isa.framextv.core.align

import kotlin.math.abs
import kotlin.math.roundToInt

/** The four corners of the picture, in points of the projector's own picture. */
data class Corners(val topLeft: Pt, val topRight: Pt, val bottomLeft: Pt, val bottomRight: Pt) {
    val all get() = listOf(topLeft, topRight, bottomLeft, bottomRight)
}

/** How far each corner may be moved from its own place, as the projector allows. */
data class Reach(val x: Double, val y: Double, val outward: Boolean = false)

/**
 * Works out where the corners go so that the picture on the wall is a true rectangle, at any size.
 * [wall] maps the projected picture (of [width] by [height] points) to the wall in true proportions.
 */
class PicturePlan(private val wall: PlaneMap, private val width: Double, private val height: Double, private val reach: Reach) {

    private val back = wall.inverse()
    private val home = Corners(Pt(0.0, 0.0), Pt(width, 0.0), Pt(0.0, height), Pt(width, height))

    /** A rectangle on the wall: its middle and half its width. The shape is that of the projected picture. */
    private data class Box(val x: Double, val y: Double, val half: Double)

    /** Sizes that work, as a part of the largest straight picture. Null when no straight picture is within reach. */
    val smallest: Double?

    private val largest: Box?

    init {
        val corners = home.all.map { wall.map(it) }
        if (back == null || corners.any { it == null }) {
            largest = null
            smallest = null
        } else {
            val c = corners.filterNotNull()
            largest = largest(c)
            smallest = largest?.let { big ->
                // Going down from full size, the first size that is out of reach ends the range.
                var s = 1.0
                while (s - STEP > 0.3 && corners(big, s - STEP) != null) s -= STEP
                s
            }
        }
    }

    /**
     * The corners for a picture of [size] (1 is the largest). It grows and shrinks evenly on the wall,
     * around the middle of the largest one. Null when a corner would have to go further than it can.
     */
    fun corners(size: Double): Corners? = largest?.let { corners(it, size) }

    private fun corners(box: Box, size: Double): Corners? {
        val w = box.half * size
        val h = w * height / width
        val at = listOf(Pt(-w, -h), Pt(w, -h), Pt(-w, h), Pt(w, h)).map { back?.map(Pt(box.x + it.x, box.y + it.y)) ?: return null }
        val fits = at.zip(home.all).all { (p, q) -> within(p, q) }
        return if (fits) Corners(at[0], at[1], at[2], at[3]) else null
    }

    private fun within(p: Pt, q: Pt): Boolean {
        if (abs(p.x - q.x) > reach.x + SLACK || abs(p.y - q.y) > reach.y + SLACK) return false
        return reach.outward || (p.x in -SLACK..width + SLACK && p.y in -SLACK..height + SLACK)
    }

    /** The largest rectangle whose corners are all within reach, found by trying middles on a net that gets finer. */
    private fun largest(c: List<Pt>): Box? {
        val left = c.minOf { it.x }; val right = c.maxOf { it.x }
        val top = c.minOf { it.y }; val bottom = c.maxOf { it.y }
        var best: Box? = null
        var cx = (left + right) / 2; var cy = (top + bottom) / 2
        var dx = (right - left) / 8; var dy = (bottom - top) / 8
        repeat(ROUNDS) {
            for (i in -NET..NET) for (j in -NET..NET) {
                val x = cx + i * dx / NET; val y = cy + j * dy / NET
                val half = widest(x, y, right - left)
                if (half != null && half > (best?.half ?: 0.0)) best = Box(x, y, half)
            }
            best?.let { cx = it.x; cy = it.y }
            dx /= 2; dy /= 2
        }
        return best
    }

    private fun widest(x: Double, y: Double, span: Double): Double? {
        // Sizes within reach form one stretch: too large leaves the picture, too small is too far in.
        val coarse = 60
        val first = (coarse downTo coarse / 4).firstOrNull { corners(Box(x, y, span * it / coarse / 2 * 1.05), 1.0) != null } ?: return null
        var ok = span * first / coarse / 2 * 1.05
        var no = span * (first + 1) / coarse / 2 * 1.05
        repeat(24) {
            val mid = (ok + no) / 2
            if (corners(Box(x, y, mid), 1.0) != null) ok = mid else no = mid
        }
        return ok
    }

    companion object {
        private const val SLACK = 0.5
        private const val STEP = 0.005
        private const val NET = 4
        private const val ROUNDS = 10

        /**
         * The plan for a picture that was straightened by hand: what is on the wall between
         * [corners] now counts as a true rectangle, and every other size follows from that.
         */
        fun fromHand(corners: Corners, width: Double, height: Double, reach: Reach): PicturePlan? {
            val onWall = listOf(Pt(0.0, 0.0), Pt(width, 0.0), Pt(0.0, height), Pt(width, height))
            val wall = PlaneMap.fit(corners.all, onWall) ?: return null
            return PicturePlan(wall, width, height, reach)
        }

        fun percent(size: Double) = (size * 100).roundToInt()
    }
}
