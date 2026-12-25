package com.isa.framextv.core.align

import java.util.Random
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Draws photos of the pattern on a wall, then goes the whole way from the pixels to the corners. */
class MarkFinderTest {
    private val w = 3840.0
    private val h = 2160.0
    private val pw = 2000
    private val ph = 1500
    private val focal = 1390.0
    private val marks = MarkPattern.marks(w, h)
    private val truth = PlaneMap.fit(
        listOf(Pt(0.0, 0.0), Pt(w, 0.0), Pt(0.0, h), Pt(w, h)),
        listOf(Pt(-1.32, -0.77), Pt(1.29, -0.72), Pt(-1.30, 0.73), Pt(1.27, 0.71)),
    )!!

    private class Shot(val x: Double, val y: Double, val z: Double, val roll: Double)

    private val spots = listOf(Shot(-1.2, -0.1, 2.9, 0.05), Shot(1.3, 0.1, 2.8, -0.06), Shot(0.1, 0.8, 3.0, 0.02))

    /** What is seen in the photo at each pixel: the pattern, the wall around it in room light, a lamp and a window. */
    private fun draw(s: Shot, light: Double, clutter: Boolean, random: Random, hide: Int = -1): ByteArray {
        val yaw = Math.atan2(-s.x, s.z); val pitch = Math.atan2(-s.y, hypot(s.x, s.z))
        val back = truth.inverse()!!
        val r = MarkPattern.RADIUS * w
        val out = ByteArray(pw * ph)
        for (v in 0 until ph) for (u in 0 until pw) {
            var sum = 0.0
            for (k in 0..3) {
                val x3 = (u + (k % 2) * 0.5 - 0.25 - pw / 2) / focal; val y3 = (v + (k / 2) * 0.5 - 0.25 - ph / 2) / focal
                val x1 = x3 * cos(s.roll) + y3 * sin(s.roll); val y2 = -x3 * sin(s.roll) + y3 * cos(s.roll)
                val y1 = y2 * cos(pitch) + sin(pitch); val z1 = -y2 * sin(pitch) + cos(pitch)
                val dx = x1 * cos(yaw) + z1 * sin(yaw); val dz = -x1 * sin(yaw) + z1 * cos(yaw)
                val t = s.z / dz
                val q = Pt(s.x + dx * t, s.y + y1 * t)
                val p = back.map(q)
                var b = light * (1 + 0.3 * q.x)
                if (p != null && p.x in 0.0..w && p.y in 0.0..h) {
                    b += 6
                    if (marks.withIndex().any { (i, m) -> i != hide && hypot(p.x - m.x, p.y - m.y) < r }) b += 150
                }
                if (clutter && hypot(q.x - 1.7, q.y + 0.3) < 0.09) b += 200
                if (clutter && q.x in -2.2..-1.7 && q.y in -0.9..-0.2) b += 170
                sum += b
            }
            out[v * pw + u] = (sum / 4 + random.nextGaussian() * 4).coerceIn(0.0, 255.0).toInt().toByte()
        }
        return out
    }

    private fun wholeWay(light: Double, clutter: Boolean): Double {
        val random = Random(7)
        val photos = spots.map { s ->
            val found = MarkFinder.find(draw(s, light, clutter, random), pw, ph)
            assertNotNull("marks at light $light", found)
            WallPhoto(marks, found!!.map { Pt(it.x - pw / 2, it.y - ph / 2) }, focal)
        }
        val r = WallFinder.find(photos)
        assertTrue("$r", r is WallFinder.Result.Found)
        val c = PicturePlan((r as WallFinder.Result.Found).wall, w, h, Reach(220.0, 180.0)).corners(1.0)!!.all.map { truth.map(it)!! }
        // On the true wall: opposite sides equally long, and both diagonals too.
        fun len(a: Int, b: Int) = hypot(c[a].x - c[b].x, c[a].y - c[b].y)
        return maxOf(Math.abs(len(0, 1) - len(2, 3)), Math.abs(len(0, 2) - len(1, 3)), Math.abs(len(0, 3) - len(1, 2)))
    }

    @Test
    fun aDarkRoomGivesAStraightPicture() {
        val e = wholeWay(5.0, false)
        println("dark room: sides differ by ${e * 1000} mm")
        assertTrue("$e", e < 0.008)
    }

    @Test
    fun aLitRoomWithALampAndAWindowWorksToo() {
        val e = wholeWay(60.0, true)
        println("lit room: sides differ by ${e * 1000} mm")
        assertTrue("$e", e < 0.008)
    }

    @Test
    fun aHiddenMarkIsNotMadeUp() = assertNull(MarkFinder.find(draw(spots[2], 20.0, true, Random(1), hide = 7), pw, ph))

    @Test
    fun aPhotoWithoutThePatternGivesNothing() {
        val random = Random(2)
        assertNull(MarkFinder.find(ByteArray(pw * ph) { random.nextInt(256).toByte() }, pw, ph))
        assertNull(MarkFinder.find(ByteArray(pw * ph) { 120 }, pw, ph))
    }
}
