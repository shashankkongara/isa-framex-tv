package com.isa.framextv.align

import com.isa.framextv.core.align.Corners
import com.isa.framextv.core.align.MarkPattern
import com.isa.framextv.core.align.PlaneMap
import com.isa.framextv.core.align.Pt
import com.isa.framextv.core.align.Reach
import com.isa.framextv.core.align.WallPhoto
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlignLogicTest {
    private val sent = ArrayList<Corners>()
    private var finished = 0
    private var photos = false
    private val logic = AlignLogic(object : AlignLogic.Host {
        override fun moveTo(corners: Corners) { sent.add(corners) }
        override fun finish() { finished++ }
        override fun photosWanted(wanted: Boolean) { photos = wanted }
    })
    private val start = Corners(Pt(18.0, 0.0), Pt(3801.0, 105.0), Pt(0.0, 2159.0), Pt(3794.0, 2159.0))

    private fun go(row: AlignLogic.Row) { while (logic.row != row) logic.key(AlignKey.DOWN) }
    private fun arrive() = logic.cornersAre(logic.target)

    @Test
    fun nothingMovesBeforeTheCornersAreKnown() {
        AlignKey.values().forEach(logic::key)
        assertTrue(sent.isEmpty() && finished == 0)
        logic.cornersAre(start)
        assertEquals(AlignLogic.Mode.MENU, logic.mode)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun aCornerMovesByTheChosenStepAndStopsAtItsEnd() {
        logic.cornersAre(start)
        go(AlignLogic.Row.STEP); logic.key(AlignKey.RIGHT); logic.key(AlignKey.RIGHT)
        go(AlignLogic.Row.HANDLE); logic.key(AlignKey.OK)
        logic.key(AlignKey.RIGHT)
        assertEquals(Pt(38.0, 0.0), sent.last().topLeft)
        logic.key(AlignKey.UP)
        assertEquals(AlignNote.AT_END, logic.note)
        assertEquals(1, sent.size)
    }

    @Test
    fun anEdgeTakesBothItsCornersAlongAndOnlyItsOwnWay() {
        logic.cornersAre(start)
        go(AlignLogic.Row.HANDLE); logic.key(AlignKey.RIGHT)
        assertEquals(Handle.TOP, logic.handle)
        logic.key(AlignKey.OK); logic.key(AlignKey.LEFT); logic.key(AlignKey.DOWN)
        assertEquals(listOf(start.copy(topLeft = Pt(18.0, 1.0), topRight = Pt(3801.0, 106.0))), sent)
    }

    @Test
    fun undoGoesBackWholeStretches() {
        logic.cornersAre(start)
        go(AlignLogic.Row.HANDLE); logic.key(AlignKey.OK)
        repeat(5) { logic.key(AlignKey.DOWN) }
        logic.key(AlignKey.BACK)
        go(AlignLogic.Row.PLAIN); logic.key(AlignKey.OK)
        assertEquals(Reach.HOME, sent.last())
        go(AlignLogic.Row.UNDO); logic.key(AlignKey.OK)
        assertEquals(Pt(18.0, 5.0), sent.last().topLeft)
        logic.key(AlignKey.OK)
        assertEquals(start, sent.last())
        assertFalse(logic.canUndo)
    }

    @Test
    fun theSizeGoesDownAndUpToTheSamePicture() {
        logic.cornersAre(start)
        go(AlignLogic.Row.SIZE)
        logic.key(AlignKey.LEFT)
        val first = sent.last()
        logic.key(AlignKey.LEFT); logic.key(AlignKey.RIGHT)
        assertEquals(first, sent.last())
        repeat(40) { logic.key(AlignKey.RIGHT) }
        assertEquals(1.0, logic.size!!, 1e-9)
        assertEquals(AlignNote.AT_END, logic.note)
    }

    @Test
    fun backSavesAndLeaves() {
        logic.cornersAre(start)
        logic.key(AlignKey.BACK)
        logic.key(AlignKey.BACK)
        assertEquals(1, finished)
    }

    @Test
    fun threePhotosAlignThePictureThroughACorrectionThatIsAlreadyOn() {
        logic.cornersAre(start)
        go(AlignLogic.Row.AUTO); logic.key(AlignKey.OK)
        assertTrue(photos)
        val wall = PlaneMap.fit(Reach.HOME.all, listOf(Pt(-1.31, -0.77), Pt(1.31, -0.74), Pt(-1.30, 0.73), Pt(1.29, 0.72)))!!
        val shown = wall * PlaneMap.fit(Reach.HOME.all, start.all)!!
        assertEquals(AlignNote.PHOTO_NO_MARKS, logic.photo(PhotoReader.Result.NoMarks))
        assertEquals(AlignNote.PHOTO_GOOD, logic.photo(shot(shown, -1.3, 0.0)))
        assertEquals(AlignNote.PHOTO_GOOD, logic.photo(shot(shown, 1.3, 0.1)))
        assertEquals(AlignNote.ALIGNED, logic.photo(shot(shown, 0.1, 0.7)))
        assertFalse(photos)
        val c = sent.single().all.map { wall.map(it)!! }
        fun len(a: Int, b: Int) = hypot(c[a].x - c[b].x, c[a].y - c[b].y)
        assertEquals(len(0, 1), len(2, 3), 0.002)
        assertEquals(len(0, 2), len(1, 3), 0.002)
        assertEquals(len(0, 3), len(1, 2), 0.002)
        assertTrue(logic.size!! in 0.949..1.0)
        assertTrue(logic.moving)
        arrive()
        assertFalse(logic.moving)
    }

    private fun shot(shown: PlaneMap, x: Double, y: Double): PhotoReader.Result {
        val marks = MarkPattern.marks(Reach.RIGHT, Reach.BOTTOM)
        val yaw = Math.atan2(-x, 2.8)
        val seen = marks.map { m ->
            val q = shown.map(m)!!
            val dx = q.x - x; val c = Math.cos(yaw); val s = Math.sin(yaw)
            val z = dx * s + 2.8 * c
            Pt(1400 * (dx * c - 2.8 * s) / z, 1400 * (q.y - y) / z)
        }
        return PhotoReader.Result.Ok(WallPhoto(marks, seen, 1400.0))
    }
}
