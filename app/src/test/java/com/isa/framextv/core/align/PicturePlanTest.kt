package com.isa.framextv.core.align

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PicturePlanTest {
    private val w = 3840.0
    private val h = 2160.0
    private val reach = Reach(220.0, 180.0)
    private val straight = PlaneMap(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))
    private val crooked = PlaneMap.fit(
        listOf(Pt(0.0, 0.0), Pt(w, 0.0), Pt(0.0, h), Pt(w, h)),
        listOf(Pt(-1.32, -0.76), Pt(1.31, -0.73), Pt(-1.30, 0.73), Pt(1.29, 0.72)),
    )!!

    private fun sides(c: Corners, wall: PlaneMap): List<Pt> = c.all.map { wall.map(it)!! }

    private fun assertRectangle(p: List<Pt>) {
        val width = p[1].x - p[0].x
        assertEquals(p[0].y, p[1].y, width * 1e-6)
        assertEquals(p[2].y, p[3].y, width * 1e-6)
        assertEquals(p[0].x, p[2].x, width * 1e-6)
        assertEquals(p[1].x, p[3].x, width * 1e-6)
        assertEquals(w / h, width / (p[2].y - p[0].y), 1e-6)
    }

    @Test
    fun aStraightPictureStaysFullSize() {
        val c = PicturePlan(straight, w, h, reach).corners(1.0)!!
        assertTrue("$c", hypot(c.topLeft.x, c.topLeft.y) < 5 && hypot(c.bottomRight.x - w, c.bottomRight.y - h) < 5)
    }

    @Test
    fun theSmallestStraightSizeIsWhatTheReachAllows() {
        val s = PicturePlan(straight, w, h, reach).smallest!!
        assertEquals((w - 440) / w, s, 0.01)
    }

    @Test
    fun everySizeIsARectangleOnTheWallWithTheSameMiddle() {
        val plan = PicturePlan(crooked, w, h, reach)
        var size = plan.smallest!!
        assertTrue("$size", size < 0.98)
        val middle = sides(plan.corners(1.0)!!, crooked).let { Pt(it.sumOf { p -> p.x } / 4, it.sumOf { p -> p.y } / 4) }
        val full = sides(plan.corners(1.0)!!, crooked).let { it[1].x - it[0].x }
        while (size <= 1.0) {
            val p = sides(plan.corners(size)!!, crooked)
            assertRectangle(p)
            assertEquals(full * size, p[1].x - p[0].x, 1e-6)
            assertEquals(middle.x, p.sumOf { it.x } / 4, 1e-6)
            assertEquals(middle.y, p.sumOf { it.y } / 4, 1e-6)
            size += 0.01
        }
    }

    @Test
    fun noCornerEverLeavesItsReach() {
        val plan = PicturePlan(crooked, w, h, reach)
        for (s in listOf(plan.smallest!!, 1.0)) for (p in plan.corners(s)!!.all) {
            assertTrue(p.x > -1 && p.x < w + 1 && p.y > -1 && p.y < h + 1)
            assertTrue(minOf(abs(p.x), abs(p.x - w)) <= 221 && minOf(abs(p.y), abs(p.y - h)) <= 181)
        }
        assertNull(plan.corners(1.1))
        assertNull(plan.corners(0.5))
    }

    @Test
    fun aWallTooCrookedIsSaidToBeSo() {
        val steep = PlaneMap.fit(
            listOf(Pt(0.0, 0.0), Pt(w, 0.0), Pt(0.0, h), Pt(w, h)),
            listOf(Pt(-2.0, -1.2), Pt(1.2, -0.5), Pt(-1.8, 0.9), Pt(1.2, 0.5)),
        )!!
        assertNull(PicturePlan(steep, w, h, reach).corners(1.0))
        assertNull(PicturePlan(steep, w, h, reach).smallest)
    }

    @Test
    fun afterAlignmentByHandTheSizeKeepsTheShape() {
        val byHand = PicturePlan(crooked, w, h, reach).corners(0.97)!!
        val plan = PicturePlan.fromHand(byHand, w, h, reach)
        assertNotNull(plan)
        assertRectangle(sides(plan!!.corners(1.0)!!, crooked))
        assertRectangle(sides(plan.corners(0.97)!!, crooked))
    }
}
