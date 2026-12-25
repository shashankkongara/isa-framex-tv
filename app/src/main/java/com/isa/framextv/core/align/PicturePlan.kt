package com.isa.framextv.core.align

import kotlin.math.abs

/** The four corners of the picture, in points of the projector's own picture. */
data class Corners(val topLeft: Pt, val topRight: Pt, val bottomLeft: Pt, val bottomRight: Pt) {
    /** Top left, top right, bottom left, bottom right. */
    val all get() = listOf(topLeft, topRight, bottomLeft, bottomRight)

    /** The corners with [change] applied to each; it gets the corner's place in [all]. */
    fun edit(change: (Int, Pt) -> Pt): Corners = of(all.mapIndexed(change))

    /** On whole points, as the projector takes them. */
    fun whole() = edit { _, p -> Pt(Math.round(p.x).toDouble(), Math.round(p.y).toDouble()) }

    companion object {
        fun of(points: List<Pt>) = Corners(points[0], points[1], points[2], points[3])
    }
}

/** How far each corner may go: [x] and [y] hold the lowest and highest value for each corner, in the order of [Corners.all]. */
class Reach(val x: List<ClosedFloatingPointRange<Double>>, val y: List<ClosedFloatingPointRange<Double>>) {

    fun allows(corner: Int, p: Pt, slack: Double = SLACK): Boolean =
        p.x >= x[corner].start - slack && p.x <= x[corner].endInclusive + slack &&
            p.y >= y[corner].start - slack && p.y <= y[corner].endInclusive + slack

    fun allows(c: Corners): Boolean = c.all.withIndex().all { (i, p) -> allows(i, p) }

    /** [c] with every corner brought back to where it may be. */
    fun within(c: Corners): Corners = c.edit { i, p -> Pt(p.x.coerceIn(x[i]), p.y.coerceIn(y[i])) }

    companion object {
        private const val SLACK = 0.5

        /** The last point of a row and of a column. */
        const val RIGHT = 3839.0
        const val BOTTOM = 2159.0

        /** The uncorrected picture. */
        val HOME = Corners(Pt(0.0, 0.0), Pt(RIGHT, 0.0), Pt(0.0, BOTTOM), Pt(RIGHT, BOTTOM))

        /** What the maker's correction page allows on the Hisense projector: 220 points sideways, 180 down from the top, 70 up from the bottom. */
        val HISENSE = Reach(
            listOf(0.0..220.0, 3619.0..RIGHT, 0.0..220.0, 3619.0..RIGHT),
            listOf(0.0..180.0, 0.0..180.0, 2089.0..BOTTOM, 2089.0..BOTTOM),
        )
    }
}

/**
 * Works out where the corners go so that the picture on the wall is a true rectangle, at any size.
 *
 * [wall] maps the projector's points to the wall in true proportions. The picture grows and shrinks
 * evenly on the wall around one spot of it: [holdX] and [holdY] say which (0 is left or top, 1 right
 * or bottom). [pinned] fixes where on the wall that spot is; without it, the place that allows the
 * largest picture is taken.
 */
class PicturePlan(
    private val wall: PlaneMap,
    private val reach: Reach,
    private val holdX: Double = 0.5,
    private val holdY: Double = LOW,
    pinned: Pt? = null,
) {
    private val back = wall.inverse()

    /** The spot on the wall that stays, and the width of the picture around it. */
    private data class Box(val x: Double, val y: Double, val width: Double)

    private val largest: Box?

    /** The smallest size that is within reach, as a part of the largest. Null when no straight picture is. */
    val smallest: Double?

    init {
        val c = Reach.HOME.all.mapNotNull { wall.map(it) }
        largest = when {
            back == null || c.size < 4 -> null
            pinned != null -> widest(pinned.x, pinned.y, c.maxOf { it.x } - c.minOf { it.x })?.let { Box(pinned.x, pinned.y, it) }
            else -> search(c)
        }
        smallest = largest?.let { big ->
            var s = 1.0
            while (s > 0.5 && corners(big, s - STEP) != null) s -= STEP
            s
        }
    }

    /** The corners for a picture of [size] (1 is the largest), or null when one would have to go further than it can. */
    fun corners(size: Double): Corners? = largest?.let { corners(it, size) }

    /** Which size a picture that is [width] wide on the wall has. */
    fun sizeOf(width: Double): Double? = largest?.let { width / it.width }

    private fun corners(box: Box, size: Double): Corners? {
        val w = box.width * size
        val h = w * SHAPE
        val points = List(4) { i ->
            val x = box.x + w * ((if (i % 2 == 0) 0.0 else 1.0) - holdX)
            val y = box.y + h * ((if (i < 2) 0.0 else 1.0) - holdY)
            back?.map(Pt(x, y)) ?: return null
        }
        return Corners.of(points).takeIf { reach.allows(it) }
    }

    /** Tries places on a net that gets finer. */
    private fun search(c: List<Pt>): Box? {
        val left = c.minOf { it.x }; val right = c.maxOf { it.x }
        val top = c.minOf { it.y }; val bottom = c.maxOf { it.y }
        var best: Box? = null
        var cx = left + (right - left) * holdX; var cy = top + (bottom - top) * holdY
        var dx = (right - left) / 8; var dy = (bottom - top) / 8
        repeat(ROUNDS) {
            for (i in -NET..NET) for (j in -NET..NET) {
                val x = cx + i * dx / NET; val y = cy + j * dy / NET
                val width = widest(x, y, right - left)
                if (width != null && width > (best?.width ?: 0.0)) best = Box(x, y, width)
            }
            best?.let { cx = it.x; cy = it.y }
            dx /= 2; dy /= 2
        }
        return best
    }

    /** The largest width around this spot. Sizes within reach form one stretch: larger ones leave the picture, smaller ones go too far in. */
    private fun widest(x: Double, y: Double, span: Double): Double? {
        fun fits(w: Double) = corners(Box(x, y, w), 1.0) != null
        val first = (TRIES downTo TRIES / 2).firstOrNull { fits(span * 1.05 * it / TRIES) } ?: return null
        var ok = span * 1.05 * first / TRIES
        var no = span * 1.05 * (first + 1) / TRIES
        repeat(24) {
            val mid = (ok + no) / 2
            if (fits(mid)) ok = mid else no = mid
        }
        return ok
    }

    companion object {
        /** The spot that lets the picture shrink most: the top may come down further than the bottom may go up. */
        const val LOW = 0.72

        private const val SHAPE = 9.0 / 16.0
        private const val STEP = 0.005
        private const val NET = 4
        private const val ROUNDS = 9
        private const val TRIES = 120

        /**
         * The plan for a picture that was straightened by hand, and its size in that plan: what is on
         * the wall between [corners] now counts as a true rectangle, and every other size follows from it.
         */
        fun fromHand(corners: Corners, reach: Reach): Pair<PicturePlan, Double>? {
            val w = 16.0
            val h = 9.0
            val wall = PlaneMap.fit(corners.all, listOf(Pt(0.0, 0.0), Pt(w, 0.0), Pt(0.0, h), Pt(w, h))) ?: return null
            // The spot that stays may have to be another one when a corner is already at its end.
            for (hold in listOf(LOW, 0.5, 1.0, 0.0)) {
                val plan = PicturePlan(wall, reach, 0.5, hold, Pt(w / 2, h * hold))
                val size = plan.sizeOf(w) ?: continue
                if (size in 0.5..1.001) return plan to size.coerceAtMost(1.0)
            }
            return null
        }

        /**
         * The true shape of the wall for the projector's points, from [seen], which was found while the
         * picture was already corrected to [now]: the pattern went through that correction too.
         */
        fun behind(seen: PlaneMap, now: Corners): PlaneMap? =
            PlaneMap.fit(now.all, Reach.HOME.all)?.let { seen * it }

        /** True when [a] and [b] are less than [by] points apart everywhere. */
        fun near(a: Corners, b: Corners, by: Double) = a.all.zip(b.all).all { (p, q) -> abs(p.x - q.x) < by && abs(p.y - q.y) < by }
    }
}
