package com.isa.framextv.core.align

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One phone photo of the pattern: where its marks are in the projected picture ([panel]) and in the
 * photo ([photo], measured from the middle of the photo). [focal] is the lens's focal length in pixels.
 */
class WallPhoto(val panel: List<Pt>, val photo: List<Pt>, val focal: Double)

/**
 * Finds the true shape of the picture on a bare wall from three or more photos taken from different spots.
 *
 * One photo cannot tell a crooked picture from a crooked view. But all photos show the same flat
 * wall: only one tilt of the wall makes the picture on it look the same from every spot. That tilt
 * is searched for. With two photos there are always two such tilts, so a third is needed. Nothing on the wall is needed, no frame and no edge.
 */
object WallFinder {

    sealed class Result {
        /** [wall] maps the projected picture to the wall in true proportions. [misfit] is how badly the photos disagree (0 is perfect). */
        class Found(val wall: PlaneMap, val misfit: Double) : Result()

        /** Two different walls would explain these photos. One more photo from another spot settles it. */
        data object Unclear : Result()

        /** The photos do not fit together, or cannot be used. */
        data object Failed : Result()
    }

    /** Above this the photos contradict each other: a mark was mistaken, or the projector was moved. */
    const val WORST_MISFIT = 0.02

    /** How far a mark may be from where the others say it is, as a part of the focal length (about 12 pixels in a usual photo). */
    private const val WORST_STRAY = 0.004

    private const val STEEPEST = 2.0
    private const val STEP = 0.2

    /** A wall tilted by this much more (about 6 degrees) must fit clearly worse. */
    private const val NEARBY = 0.1

    fun find(photos: List<WallPhoto>): Result {
        if (photos.size < 3 || photos.any { !(it.focal > 0) }) return Result.Failed
        val maps = photos.map { p ->
            val seen = p.photo.map { Pt(it.x / p.focal, it.y / p.focal) }
            val map = PlaneMap.fit(p.panel, seen) ?: return Result.Failed
            // On a flat wall all marks fit one view. A mark far from its place was mistaken for another.
            val stray = p.panel.indices.maxOf { i -> map.map(p.panel[i])?.let { hypot(it.x - seen[i].x, it.y - seen[i].y) } ?: 1.0 }
            if (stray > WORST_STRAY) return Result.Failed
            map
        }
        val back = maps.map { it.inverse() ?: return Result.Failed }
        fun cost(v: DoubleArray): Double {
            val tilt = Tilt.of(v[0], v[1])
            // Wall to first photo to picture to each other photo.
            val toPicture = back[0] * PlaneMap(tilt)
            var sum = 0.0
            for (i in 1 until maps.size) sum += skew((maps[i] * toPicture).m)
            return sum / (maps.size - 1)
        }
        val starts = ArrayList<Pair<DoubleArray, Double>>()
        val steps = (STEEPEST / STEP).toInt()
        for (i in -steps..steps) for (j in -steps..steps) {
            val v = doubleArrayOf(i * STEP, j * STEP)
            starts.add(v to cost(v))
        }
        starts.sortBy { it.second }
        val ends = ArrayList<Pair<DoubleArray, Double>>()
        for ((v, _) in starts.take(24)) {
            val end = descend(v, ::cost)
            if (ends.none { hypot(it.first[0] - end.first[0], it.first[1] - end.first[1]) < 0.03 }) ends.add(end)
        }
        ends.sortBy { it.second }
        val best = ends.first()
        val misfit = sqrt(best.second)
        if (!(misfit < WORST_MISFIT)) return Result.Failed
        val rival = ends.getOrNull(1)
        if (rival != null && sqrt(rival.second) < misfit * 2 + 0.002) return Result.Unclear
        // Photos from one spot fit every tilt equally well, so their answer would be made up of measuring errors.
        val near = (0 until 8).minOf { k ->
            val turn = k * Math.PI / 4
            cost(doubleArrayOf(best.first[0] + NEARBY * cos(turn), best.first[1] + NEARBY * sin(turn)))
        }
        if (sqrt(near) < misfit * 4 + 0.004) return Result.Unclear
        val toPicture = back[0] * PlaneMap(Tilt.of(best.first[0], best.first[1]))
        val wall = toPicture.inverse() ?: return Result.Failed
        return Result.Found(upright(wall, photos[0].panel) ?: return Result.Failed, misfit)
    }

    /**
     * How far a view of the wall is from a real one: seen through a real lens, two directions that are
     * square and equally long on the wall stay so in space. 0 when they do.
     */
    private fun skew(m: DoubleArray): Double {
        val aa = m[0] * m[0] + m[3] * m[3] + m[6] * m[6]
        val bb = m[1] * m[1] + m[4] * m[4] + m[7] * m[7]
        val ab = m[0] * m[1] + m[3] * m[4] + m[6] * m[7]
        val size = aa + bb
        val stretch = (aa - bb) / size
        val shear = 2 * ab / size
        return stretch * stretch + shear * shear
    }

    /** A small downhill walk that needs no slopes: tries steps in eight directions and halves them when none helps. */
    private fun descend(from: DoubleArray, cost: (DoubleArray) -> Double): Pair<DoubleArray, Double> {
        var at = from
        var low = cost(at)
        var step = STEP / 2
        while (step > 1e-7) {
            var better = false
            for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) {
                val v = doubleArrayOf(at[0] + dx * step, at[1] + dy * step)
                val c = cost(v)
                if (c < low) {
                    at = v; low = c; better = true
                }
            }
            if (!better) step /= 2
        }
        return at to low
    }

    /**
     * Turns [wall] so that the picture's middle line runs straight up. That is right when the
     * projector stands level, however it is turned towards the wall. A mirrored wall is flipped back.
     */
    private fun upright(wall: PlaneMap, panel: List<Pt>): PlaneMap? {
        val cx = (panel.minOf { it.x } + panel.maxOf { it.x }) / 2
        val top = wall.map(Pt(cx, panel.minOf { it.y })) ?: return null
        val bottom = wall.map(Pt(cx, panel.maxOf { it.y })) ?: return null
        val long = hypot(bottom.x - top.x, bottom.y - top.y)
        if (!(long > 0)) return null
        val c = (bottom.y - top.y) / long / long
        val s = (bottom.x - top.x) / long / long
        return PlaneMap(doubleArrayOf(c, -s, 0.0, s, c, 0.0, 0.0, 0.0, 1.0)) * wall
    }

    /** The view of a tilted wall from a lens, [m] columns being two square directions on the wall and its place. */
    private object Tilt {
        fun of(p: Double, q: Double): DoubleArray {
            // The wall is z = 1 + p x + q y. Two directions in it, made square to each other.
            val a = sqrt(1 + p * p)
            val ux = 1 / a; val uz = p / a
            // v = n x u, with n = (p, q, -1) scaled to one, turned so that v points down like the photo does.
            val n = sqrt(1 + p * p + q * q)
            val nx = -p / n; val ny = -q / n; val nz = 1 / n
            val vx = ny * uz
            val vy = nz * ux - nx * uz
            val vz = -ny * ux
            return doubleArrayOf(ux, vx, 0.0, 0.0, vy, 0.0, uz, vz, 1.0)
        }
    }

    /** The focal length in pixels from the "35 mm" value that phones write into a photo. */
    fun focalPixels(mm35: Double, width: Int, height: Int): Double =
        mm35 * hypot(width.toDouble(), height.toDouble()) / hypot(36.0, 24.0)
}
