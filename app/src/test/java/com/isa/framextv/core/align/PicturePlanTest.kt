package com.isa.framextv.core.align

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PicturePlanTest {
    private val w = Reach.RIGHT
    private val h = Reach.BOTTOM
    private val reach = Reach.HISENSE
    private val flat = PlaneMap(doubleArrayOf(1 / w, 0.0, 0.0, 0.0, 0.5625 / h, 0.0, 0.0, 0.0, 1.0))
    private fun wall(vararg p: Pt) = PlaneMap.fit(Reach.HOME.all, p.toList())!!
    private val crooked = wall(Pt(-1.31, -0.77), Pt(1.31, -0.74), Pt(-1.30, 0.73), Pt(1.29, 0.72))

    private fun seen(c: Corners, wall: PlaneMap) = c.all.map { wall.map(it)!! }

    private fun assertRectangle(p: List<Pt>) {
        val width = p[1].x - p[0].x
        assertEquals(p[0].y, p[1].y, width * 1e-6)
        assertEquals(p[2].y, p[3].y, width * 1e-6)
        assertEquals(p[0].x, p[2].x, width * 1e-6)
        assertEquals(p[1].x, p[3].x, width * 1e-6)
        assertEquals(16.0 / 9, width / (p[2].y - p[0].y), 1e-6)
    }

    @Test
    fun aStraightPictureStaysFullSizeAndCanShrinkByATenth() {
        val plan = PicturePlan(flat, reach)
        assertTrue(PicturePlan.near(plan.corners(1.0)!!, Reach.HOME, 3.0))
        assertEquals(0.887, plan.smallest!!, 0.006)
    }

    @Test
    fun everySizeIsARectangleAndNothingDrifts() {
        val plan = PicturePlan(crooked, reach)
        val full = seen(plan.corners(1.0)!!, crooked)
        var size = plan.smallest!!
        assertTrue("$size", size < 0.97)
        fun spot(p: List<Pt>) = Pt((p[0].x + p[1].x) / 2, p[0].y + (p[2].y - p[0].y) * PicturePlan.LOW)
        while (size <= 1.0) {
            val c = plan.corners(size)!!
            assertTrue(reach.allows(c))
            val p = seen(c, crooked)
            assertRectangle(p)
            assertEquals((full[1].x - full[0].x) * size, p[1].x - p[0].x, 1e-6)
            assertEquals(spot(full).x, spot(p).x, 1e-6)
            assertEquals(spot(full).y, spot(p).y, 1e-6)
            size += 0.01
        }
        assertNull(plan.corners(1.05))
        assertNull(plan.corners(0.5))
    }

    @Test
    fun aWallTooCrookedIsSaidToBeSo() {
        val steep = wall(Pt(-2.0, -1.2), Pt(1.2, -0.5), Pt(-1.8, 0.9), Pt(1.2, 0.5))
        assertNull(PicturePlan(steep, reach).corners(1.0))
        assertNull(PicturePlan(steep, reach).smallest)
    }

    @Test
    fun afterAlignmentByHandTheSizeKeepsTheShapeAndStartsWhereThePictureIs() {
        val byHand = PicturePlan(crooked, reach).corners(0.96)!!
        val (plan, size) = PicturePlan.fromHand(byHand, reach)!!
        assertTrue(PicturePlan.near(plan.corners(size)!!, byHand, 1.0))
        assertRectangle(seen(plan.corners((size + 1) / 2)!!, crooked))
    }

    /** Corners as somebody might leave them, two of them at the end of their range. */
    @Test
    fun aPictureWithCornersAtTheirEndsStillGetsAPlan() {
        val now = Corners(Pt(18.0, 0.0), Pt(3801.0, 105.0), Pt(0.0, 2159.0), Pt(3794.0, 2159.0))
        val (plan, size) = PicturePlan.fromHand(now, reach)!!
        assertTrue(PicturePlan.near(plan.corners(size)!!, now, 1.0))
        assertTrue("${plan.smallest} $size", plan.smallest!! < size - 0.02)
    }

    @Test
    fun aCorrectionThatWasOnDuringThePhotosIsTakenIntoAccount() {
        val now = Corners(Pt(100.0, 20.0), Pt(3800.0, 60.0), Pt(30.0, 2120.0), Pt(3700.0, 2159.0))
        // The pattern's points go through the correction and then to the wall.
        val seen = crooked * PlaneMap.fit(Reach.HOME.all, now.all)!!
        val found = PicturePlan.behind(seen, now)
        assertNotNull(found)
        assertRectangle(seen(PicturePlan(found!!, reach).corners(1.0)!!, crooked))
    }

    @Test
    fun cornersAreBroughtBackIntoReach() {
        val c = reach.within(Corners(Pt(-5.0, 300.0), Pt(3000.0, -1.0), Pt(500.0, 1000.0), Pt(3839.0, 2159.0)))
        assertEquals(Corners(Pt(0.0, 180.0), Pt(3619.0, 0.0), Pt(220.0, 2089.0), Pt(3839.0, 2159.0)), c)
    }
}
