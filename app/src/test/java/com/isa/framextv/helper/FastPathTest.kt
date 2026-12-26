package com.isa.framextv.helper

import com.isa.framextv.engine.HelperCommands
import com.isa.framextv.engine.HelperWire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeoutException

class FastPathTest {
    private var dolby = 1
    private var signalDolby = 1
    private var mode = 0
    private var fast = 0

    /** What the second call says, when it still tells of the last stream. */
    private var real: Int? = null
    private var takes = true
    private val writes = ArrayList<List<Int>>()

    /** The state in which the projector leaves the path alone. */
    private var held = 0
    private val mark = object : ZoomMark {
        override var isSet = false
        override fun set() { isSet = true }
        override fun clear() { isSet = false }
    }

    private val path = FastPath(mark = mark) { call, arguments, _ ->
        when (call) {
            SignalReader.IS_DOLBY -> intArrayOf(0, dolby)
            SignalReader.SIGNAL_IS_DOLBY -> intArrayOf(0, signalDolby)
            FastPath.READ_MODE -> intArrayOf(0, mode)
            FastPath.IS_FAST -> intArrayOf(0, fast)
            FastPath.GET_ITEM -> {
                when (arguments.single()) {
                    FastPath.ITEM_FAST_PATH -> intArrayOf(0, real ?: fast)
                    FastPath.ITEM_HOLD -> intArrayOf(0, held)
                    else -> throw AssertionError("no other item may be read")
                }
            }
            FastPath.SET_ITEM -> {
                writes += arguments.toList()
                when (arguments[0]) {
                    FastPath.ITEM_FAST_PATH -> if (takes) {
                        fast = arguments[1]
                        real = null
                    }
                    FastPath.ITEM_HOLD -> {
                        held = arguments[1]
                        // Let go, the projector chooses by its mode again.
                        if (held == 0) fast = if (mode == FastPath.GAME) 1 else 0
                    }
                    else -> throw AssertionError("no other item may be written")
                }
                intArrayOf(0)
            }
            else -> throw AssertionError("call $call must not be made")
        }
    }

    @Test
    fun thePathIsHeldBeforeItIsTurnedOnAndLetGoAgain() {
        path.turn(true)
        path.turn(true)
        assertEquals(listOf(listOf(FastPath.ITEM_HOLD, 1), listOf(FastPath.ITEM_FAST_PATH, 1)), writes)
        assertTrue("the next helper has to know", mark.isSet)
        writes.clear()
        path.turn(false)
        assertEquals("the projector does the rest", listOf(listOf(FastPath.ITEM_HOLD, 0)), writes)
        assertEquals(0, fast)
        assertEquals(false, mark.isSet)
        assertEquals("the viewer's mode stays", 0, mode)
    }

    @Test
    fun atTheEndOfAFilmItIsLetGoAlsoByTheNextHelper() {
        path.turn(true)
        dolby = 0
        signalDolby = 0
        path.release()
        assertEquals(0, held)
        writes.clear()
        path.release()
        assertTrue("only once", writes.isEmpty())
    }

    @Test
    fun airPlaysOwnStateIsLeftAlone() {
        held = 1
        path.release()
        path.turn(true)
        path.release()
        assertEquals(1, held)
    }

    @Test
    fun aReportAboutTheLastStreamIsNotBelieved() {
        fast = 1
        real = 0
        assertEquals(false, path.isOn())
        path.turn(true)
        assertEquals(listOf(FastPath.ITEM_FAST_PATH, 1), writes.last())
        assertEquals(true, path.isOn())
    }

    @Test
    fun otherFilmsAreNeverTouched() {
        for ((one, other) in listOf(0 to 0, 1 to 0, 0 to 1)) {
            dolby = one
            signalDolby = other
            assertThrows(IllegalStateException::class.java) { path.turn(true) }
        }
        assertTrue(writes.isEmpty())
    }

    @Test
    fun aViewerWhoPickedGameKeepsIt() {
        mode = FastPath.GAME
        fast = 1
        path.turn(false)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun aChangeThatIsNotTakenIsAnError() {
        takes = false
        assertThrows(IllegalStateException::class.java) { path.turn(true) }
    }

    @Test
    fun aServiceThatHangsHoldsNobodyUp() {
        val never = CountDownLatch(1)
        val stuck = FastPath(limitMs = 50, mark = mark) { _, _, _ -> never.await(); intArrayOf(0, 0) }
        assertThrows(TimeoutException::class.java) { stuck.turn(true) }
        assertThrows(TimeoutException::class.java) { stuck.turn(true) }
        never.countDown()
    }

    @Test
    fun theWordsOfTheProtocol() {
        assertEquals(Command.Path(true), Command.parse(HelperCommands.fastPath(true)))
        assertEquals(Command.Path(false), Command.parse(HelperCommands.fastPath(false)))
        for (bad in listOf("PATH", "PATH 1", "PATH FAST FAST", "PATH fast")) {
            assertTrue(bad, Command.parse(bad) is Command.Invalid)
        }
        assertTrue("a zoom must not wait behind it", HelperWire.isTask(HelperCommands.fastPath(true)))
    }
}
