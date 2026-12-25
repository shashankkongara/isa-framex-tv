package com.isa.framextv.core.align

import kotlin.math.abs

/** A point of the projected picture, of a photo or of the wall. */
data class Pt(val x: Double, val y: Double)

/**
 * How one flat surface is seen on another (a homography): it maps straight lines to straight lines.
 * [m] holds the nine numbers row by row.
 */
class PlaneMap(val m: DoubleArray) {
    init {
        require(m.size == 9)
    }

    /** Where [p] lands. Null when it lies on or behind the horizon of this map. */
    fun map(p: Pt): Pt? {
        val w = m[6] * p.x + m[7] * p.y + m[8]
        if (!(w > 1e-12)) return null
        return Pt((m[0] * p.x + m[1] * p.y + m[2]) / w, (m[3] * p.x + m[4] * p.y + m[5]) / w)
    }

    /** First [other], then this. */
    operator fun times(other: PlaneMap) = PlaneMap(
        DoubleArray(9) { i -> (0..2).sumOf { k -> m[i / 3 * 3 + k] * other.m[k * 3 + i % 3] } },
    )

    /** The way back. Null when this map squeezes the surface flat. */
    fun inverse(): PlaneMap? {
        val a = m
        val c0 = a[4] * a[8] - a[5] * a[7]
        val c1 = a[5] * a[6] - a[3] * a[8]
        val c2 = a[3] * a[7] - a[4] * a[6]
        val det = a[0] * c0 + a[1] * c1 + a[2] * c2
        val size = a.maxOf { abs(it) }
        if (!det.isFinite() || abs(det) <= 1e-14 * size * size * size) return null
        return PlaneMap(
            doubleArrayOf(
                c0, a[2] * a[7] - a[1] * a[8], a[1] * a[5] - a[2] * a[4],
                c1, a[0] * a[8] - a[2] * a[6], a[2] * a[3] - a[0] * a[5],
                c2, a[1] * a[6] - a[0] * a[7], a[0] * a[4] - a[1] * a[3],
            ).also { for (i in it.indices) it[i] /= det },
        )
    }

    companion object {
        /** The map that takes each point of [from] to its partner in [to], as well as it can. Null with fewer than four, or all in a line. */
        fun fit(from: List<Pt>, to: List<Pt>): PlaneMap? {
            if (from.size != to.size || from.size < 4) return null
            val a = Scale.of(from) ?: return null
            val b = Scale.of(to) ?: return null
            // Eight unknowns (the ninth is set to 1, which is safe near the middle of the points), least squares.
            val n = Array(8) { DoubleArray(9) }
            val row = DoubleArray(9)
            fun add() {
                for (i in 0 until 8) for (j in 0..8) n[i][j] += row[i] * row[j]
            }
            for (i in from.indices) {
                val p = a.to(from[i])
                val q = b.to(to[i])
                row.fill(0.0)
                row[0] = p.x; row[1] = p.y; row[2] = 1.0
                row[6] = -p.x * q.x; row[7] = -p.y * q.x; row[8] = q.x
                add()
                row.fill(0.0)
                row[3] = p.x; row[4] = p.y; row[5] = 1.0
                row[6] = -p.x * q.y; row[7] = -p.y * q.y; row[8] = q.y
                add()
            }
            val h = solve(n) ?: return null
            val map = b.back() * PlaneMap(h + 1.0) * a.there()
            return map.takeIf { f -> f.inverse() != null && from.all { f.map(it) != null } }
        }

        /** Solves the equations in [n] (each row ends with its right-hand side), or null when they do not settle it. */
        private fun solve(n: Array<DoubleArray>): DoubleArray? {
            val size = n.size
            for (c in 0 until size) {
                val best = (c until size).maxByOrNull { abs(n[it][c]) } ?: return null
                if (abs(n[best][c]) < 1e-11) return null
                val swap = n[c]; n[c] = n[best]; n[best] = swap
                for (r in 0 until size) if (r != c) {
                    val f = n[r][c] / n[c][c]
                    for (k in c..size) n[r][k] -= f * n[c][k]
                }
            }
            return DoubleArray(size) { n[it][size] / n[it][it] }
        }
    }

    /** Moves points to around zero with a size of about one, which keeps the sums exact. */
    private class Scale(val cx: Double, val cy: Double, val s: Double) {
        fun to(p: Pt) = Pt((p.x - cx) * s, (p.y - cy) * s)
        fun there() = PlaneMap(doubleArrayOf(s, 0.0, -cx * s, 0.0, s, -cy * s, 0.0, 0.0, 1.0))
        fun back() = PlaneMap(doubleArrayOf(1 / s, 0.0, cx, 0.0, 1 / s, cy, 0.0, 0.0, 1.0))

        companion object {
            fun of(points: List<Pt>): Scale? {
                val cx = points.sumOf { it.x } / points.size
                val cy = points.sumOf { it.y } / points.size
                val spread = points.sumOf { abs(it.x - cx) + abs(it.y - cy) } / points.size
                return if (spread.isFinite() && spread > 1e-9) Scale(cx, cy, 1 / spread) else null
            }
        }
    }
}
