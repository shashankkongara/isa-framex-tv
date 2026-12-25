package com.isa.framextv.helper

import com.isa.framextv.core.align.Corners
import com.isa.framextv.core.align.Pt
import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CornerDriverTest {
    private val start = Corners(Pt(18.0, 0.0), Pt(3801.0, 105.0), Pt(0.0, 2159.0), Pt(3794.0, 2159.0))

    /** Acts like the maker's page did on the projector on 25 December 2026. */
    private inner class FakePage : CornerPage {
        var corners = start.all.toMutableList()
        var clock = 0L
        var screen = 0 // 0 nothing, 1 welcome, 2 points
        var focus = 0
        var dialog = false
        var stored: List<Pt>? = null
        var resets = 0
        var presses = 0
        var stuck = false
        var stranger = false
        var onPress: () -> Unit = {}
        private var repeats = 0
        private val out = ArrayDeque<CornerNote>()

        private fun tell() {
            out.add(CornerNote.Point(CornerDriver.NUMBERS[focus]))
            out.add(CornerNote.X(corners[focus].x.toInt()))
            out.add(CornerNote.Y(corners[focus].y.toInt()))
        }

        private fun move(code: Int, by: Int) {
            tell()
            val p = corners[focus]
            val x = if (focus % 2 == 0) 0.0..220.0 else 3619.0..3839.0
            val y = if (focus < 2) 0.0..180.0 else 2089.0..2159.0
            if (!stuck) corners[focus] = when (code) {
                CornerDriver.UP -> Pt(p.x, (p.y - by).coerceIn(y))
                CornerDriver.DOWN -> Pt(p.x, (p.y + by).coerceIn(y))
                CornerDriver.LEFT -> Pt((p.x - by).coerceIn(x), p.y)
                else -> Pt((p.x + by).coerceIn(x), p.y)
            }
            clock += 265
            tell()
        }

        override fun open(): Boolean { screen = 1; focus = 0; out.add(CornerNote.Welcome); return true }
        override fun inFront() = !stranger
        override fun clearMenu() = Unit

        override fun key(code: Int, down: Boolean, repeat: Int, downTime: Long): Boolean {
            presses++
            onPress()
            if (dialog) {
                if (code == CornerDriver.BACK) { if (!down) dialog = false; return true }
                if (code !in 19..22) return true
                if (down) {
                    if (repeat > 0 && repeat % 4 == 0) move(code, 5)
                    repeats = repeat
                } else if (repeats == 0) move(code, 1)
                return true
            }
            if (!down) return true
            when (screen) {
                1 -> if (code == CornerDriver.OK) { screen = 2; out.add(CornerNote.Ready) }
                2 -> when (code) {
                    CornerDriver.LEFT -> focus = focus / 2 * 2
                    CornerDriver.RIGHT -> focus = focus / 2 * 2 + 1
                    CornerDriver.UP -> focus %= 2
                    CornerDriver.DOWN -> if (focus >= 2) resets++ else focus += 2
                    CornerDriver.OK -> { dialog = true; tell() }
                    CornerDriver.BACK -> { stored = corners.toList(); screen = 0; out.add(CornerNote.Gone); out.add(CornerNote.Stored) }
                }
            }
            return true
        }

        override fun note(timeoutMs: Long): CornerNote? = out.poll().also { if (it == null) clock += timeoutMs }
        override fun forgetNotes() = out.clear()
        override fun now() = clock
        override fun sleep(ms: Long) { clock += ms }
    }

    private fun session(page: FakePage, target: Corners?, wanted: () -> Boolean = { page.clock < 600_000 }) = CornerDriver(page).also {
        target?.let(it::moveTo)
        it.close()
        it.run(wanted)
    }

    @Test
    fun withoutATargetNothingIsMoved() {
        val page = FakePage()
        val d = session(page, null)
        assertNull(d.problem)
        assertEquals(start, d.at)
        assertEquals(start.all, page.stored)
    }

    @Test
    fun allCornersArriveExactlyAndAreSaved() {
        val page = FakePage()
        val goal = Corners(Pt(203.0, 177.0), Pt(3620.0, 3.0), Pt(119.0, 2093.0), Pt(3839.0, 2100.0))
        val d = session(page, goal)
        assertNull(d.problem)
        assertEquals(goal.all, page.stored)
        assertEquals(0, page.resets)
        println("far move: ${page.clock} ms, ${page.presses} events")
        assertTrue(page.clock < 90_000)
    }

    @Test
    fun aGoalOutOfReachIsBroughtBackFirst() {
        val page = FakePage()
        session(page, Corners(Pt(-50.0, 500.0), start.topRight, start.bottomLeft, start.bottomRight))
        assertEquals(Pt(0.0, 180.0), page.stored!![0])
    }

    @Test
    fun aNewGoalOnTheWayIsFollowed() {
        val page = FakePage()
        val driver = CornerDriver(page)
        val last = start.copy(topLeft = Pt(30.0, 7.0))
        driver.moveTo(start.copy(topLeft = Pt(200.0, 0.0)))
        page.onPress = { if (page.corners[0].x > 60) { driver.moveTo(last); driver.close() } }
        driver.run { page.clock < 600_000 }
        assertNull(driver.problem)
        assertEquals(last.all, page.stored)
    }

    @Test
    fun aCornerThatDoesNotMoveStopsEverything() {
        val page = FakePage().apply { stuck = true }
        val d = session(page, start.copy(topLeft = Pt(50.0, 0.0)))
        assertEquals(CornerDriver.State.FAILED, d.state)
        assertTrue(page.presses < 40)
    }

    @Test
    fun anotherScreenOnTopStopsThePresses() {
        val page = FakePage().apply { stranger = true }
        val d = session(page, start.copy(topLeft = Pt(50.0, 0.0)))
        assertEquals(CornerDriver.State.FAILED, d.state)
        assertFalse(page.dialog)
    }

    @Test
    fun withoutTheAppNothingMorePressed() {
        val page = FakePage()
        val d = session(page, start.copy(topLeft = Pt(200.0, 0.0))) { page.corners[0].x < 100 }
        assertEquals("the app has gone", d.problem)
        assertTrue(page.corners[0].x < 110)
    }

    @Test
    fun theRealLinesOfTheLogAreRead() {
        fun read(s: String) = CornerNote.read(s)
        assertEquals(CornerNote.Welcome, read("BeginFragment: onResume()   "))
        assertEquals(CornerNote.Ready, read("ScreenFragment: onResume()"))
        assertEquals(CornerNote.Point(8), read("ScreenAdjustDialogUSB: getData()  mPoint:8 direction: no use value--1"))
        assertEquals(CornerNote.X(3794), read("ScreenAdjustDialogUSB: data 0= 3794"))
        assertEquals(CornerNote.Y(2159), read("ScreenAdjustDialogUSB: data 1= 2159"))
        assertEquals(CornerNote.Stored, read("SeriesUtils:   storeCorrectionValue()  result:0"))
        assertNull(read("SeriesUtils:   storeCorrectionValue()  start"))
        assertNull(read("ScreenAdjustDialogUSB: setDataForACBPoint() 1--top;2--down;3--left;4--right  direction:3  x:18   y:2   point:0   limitValue:0     value:18"))
        assertNull(read("ScreenFragment: onClick mLeftTopIBtn A"))
    }
}

class AlignWireTest {
    @Test
    fun commandsAreReadAndNonsenseIsRefused() {
        assertEquals(Command.AlignOpen, Command.parse("ALIGN OPEN"))
        assertEquals(
            Command.AlignMove(Corners(Pt(1.0, 2.0), Pt(3800.0, 0.0), Pt(0.0, 2159.0), Pt(3839.0, 2100.0))),
            Command.parse("ALIGN MOVE 1,2 3800,0 0,2159 3839,2100"),
        )
        for (bad in listOf("ALIGN", "ALIGN MOVE 1,2 3,4 5,6", "ALIGN MOVE 1,2 3,4 5,6 7", "ALIGN MOVE -1,2 3,4 5,6 7,8", "ALIGN MOVE 1,2 3,4 5,6 9999,1", "ALIGN RESET")) {
            assertTrue(bad, Command.parse(bad) is Command.Invalid)
        }
    }
}
