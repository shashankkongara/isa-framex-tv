package com.isa.framextv.helper

import com.isa.framextv.core.ZoomSpec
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

    /** The film's size, and which path the projector's log says it is on (null: the log is not followed). */
    private var width = 3840
    private var height = 2160
    private var logSays: Boolean? = null

    /** The film is set up anew this many looks after an order, as the log then tells. */
    private var followsAfter = -1
    private var naps = 0
    private val mark = object : ZoomMark {
        override var isSet = false
        override fun set() { isSet = true }
        override fun clear() { isSet = false }
    }

    /** What the path was told to believe when the log's word did not come. */
    private val believed = ArrayList<Boolean>()

    private val path = FastPath(
        mark = mark,
        truth = { logSays },
        believe = { believed += it; logSays = it },
        nap = { if (++naps == followsAfter) logSays = fast == 1 },
    ) { call, arguments, _ ->
        when (call) {
            SignalReader.VIDEO_FORMAT -> intArrayOf(0, width, height, 24, 1)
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
    fun aCoarseFilmDoesNotGetThePath() {
        // Disney+ begins every film like this, and on the fast path such a film flickers.
        width = 960
        height = 540
        val refusal = assertThrows(IllegalStateException::class.java) { path.turn(true) }
        assertEquals(FastPath.COARSE, refusal.message)
        assertTrue("nothing was asked of the projector", writes.isEmpty())
        assertEquals(true, FastPath.isCoarse(960, 540))
        assertEquals(false, FastPath.isCoarse(1280, 720))
        assertEquals("a fine film sent without its bars", false, FastPath.isCoarse(1280, 528))
        assertEquals(false, FastPath.isCoarse(3840, 2160))
        // Turning it off is always allowed.
        fast = 1
        held = 1
        mark.isSet = true
        path.turn(false)
        assertEquals(0, fast)
    }

    @Test
    fun anOrderCountsOnlyOnceTheLogSaysThatTheFilmWasSetUpAnew() {
        logSays = false
        followsAfter = 4
        path.turn(true)
        assertEquals(true, path.isOn())
        assertTrue("it waited for the log", naps >= 4)
        assertTrue("the log was enough", believed.isEmpty())
        // Neither the log nor the service says so: the order was not taken.
        logSays = false
        fast = 0
        takes = false
        naps = 0
        followsAfter = -1
        assertThrows(IllegalStateException::class.java) { path.turn(true) }
        assertTrue(believed.isEmpty())
    }

    @Test
    fun whenTheLogsWordIsLostTheServiceIsBelievedAfterAWhile() {
        logSays = false
        path.turn(true)
        assertEquals(listOf(true), believed)
        assertTrue("not at once: the log is quicker when it speaks", naps >= FastPath.BELIEVE_AFTER)
        assertEquals(true, path.isOn())
    }

    @Test
    fun aServiceThatBelievesThePathIsOnIsToldTwice() {
        // Its order went to the film before: it says "on", and the log says that this film is on the usual path.
        fast = 1
        logSays = false
        followsAfter = 1
        assertEquals("the log is believed", false, path.isOn())
        path.turn(true)
        assertEquals(
            "off first, which changes nothing in the film, then on",
            listOf(listOf(FastPath.ITEM_FAST_PATH, 0), listOf(FastPath.ITEM_FAST_PATH, 1)),
            writes.filter { it[0] == FastPath.ITEM_FAST_PATH },
        )
        assertEquals(true, path.isOn())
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
        assertEquals("no zoom is none", Command.Path(true), Command.parse(HelperCommands.fastPath(true, ZoomSpec.IDENTITY)))
        assertEquals(
            Command.Path(true, Projector.Zoom(1.125f, 1.125f, 0.5f, 0.5f)),
            Command.parse(HelperCommands.fastPath(true, ZoomSpec(1.125f, 1.125f, 0.5f, 0.5f))),
        )
        assertEquals("turning it off enlarges nothing", Command.Path(false), Command.parse(HelperCommands.fastPath(false, ZoomSpec(1.125f, 1.125f, 0.5f, 0.5f))))
        for (bad in listOf("PATH", "PATH 1", "PATH FAST FAST", "PATH fast", "PATH FAST 1.1 1.1 0.5", "PATH FAST 0 1.1 0.5 0.5", "PATH USUAL 1.1 1.1 0.5 0.5")) {
            assertTrue(bad, Command.parse(bad) is Command.Invalid)
        }
        assertEquals(
            "a film shown smaller keeps its size",
            Command.Path(true, Projector.Zoom(1.2f, 1.2f, 0.5f, 0.5f, 0.9f)),
            Command.parse(HelperCommands.fastPath(true, ZoomSpec(1.2f, 1.2f, 0.5f, 0.5f, size = 0.9f))),
        )
        assertTrue("a zoom must not wait behind it", HelperWire.isTask(HelperCommands.fastPath(true)))
    }
}
