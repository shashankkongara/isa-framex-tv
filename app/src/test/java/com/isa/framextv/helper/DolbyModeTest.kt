package com.isa.framextv.helper

import com.isa.framextv.core.EvenDolby
import com.isa.framextv.engine.HelperCommands
import com.isa.framextv.engine.HelperWire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeoutException

class DolbyModeTest {
    /** A projector: its light belongs to its mode, as on the real one. */
    private var dolby = 1
    private var signalDolby = 1
    private var mode = EvenDolby.BRIGHT
    private val light = hashMapOf(0 to 10, 1 to 8, 2 to 10, 4 to 7)
    private var takes = true
    private val writes = ArrayList<Pair<Int, Int>>()

    private fun projector(call: Int, arguments: IntArray): IntArray {
        if (arguments.isNotEmpty()) writes += call to arguments[0]
        return when (call) {
            SignalReader.IS_DOLBY -> intArrayOf(0, dolby)
            SignalReader.SIGNAL_IS_DOLBY -> intArrayOf(0, signalDolby)
            DolbyMode.READ_MODE -> intArrayOf(0, mode)
            DolbyMode.READ_LIGHT -> intArrayOf(0, light.getValue(mode))
            DolbyMode.SET_MODE -> intArrayOf(1).also { if (takes) mode = arguments[0] }
            DolbyMode.SET_LIGHT -> intArrayOf(0).also { light[mode] = arguments[0] }
            else -> throw AssertionError("call $call must not be made")
        }
    }

    private val switch = DolbyMode { call, arguments, _ -> projector(call, arguments) }

    @Test
    fun gameTakesOverTheLightOfTheModeBefore() {
        for (from in listOf(EvenDolby.DARK, EvenDolby.BRIGHT)) {
            mode = from
            assertEquals(from, switch.turnTo(EvenDolby.GAME))
            assertEquals(EvenDolby.GAME, mode)
            assertEquals(light[from], light[EvenDolby.GAME])
        }
        writes.clear()
        assertEquals(EvenDolby.GAME, switch.turnTo(EvenDolby.GAME))
        assertTrue("nothing to change", writes.isEmpty())
    }

    @Test
    fun otherFilmsAreNeverTouched() {
        for ((one, other) in listOf(0 to 0, 1 to 0, 0 to 1)) {
            dolby = one
            signalDolby = other
            assertThrows(IllegalStateException::class.java) { switch.turnTo(EvenDolby.GAME) }
        }
        assertTrue(writes.isEmpty())
    }

    @Test
    fun goingBackLeavesTheViewersOwnChoice() {
        mode = EvenDolby.CUSTOM
        assertEquals(EvenDolby.CUSTOM, switch.turnTo(EvenDolby.BRIGHT))
        assertTrue(writes.isEmpty())
        mode = EvenDolby.GAME
        switch.turnTo(EvenDolby.DARK)
        assertEquals(EvenDolby.DARK, mode)
        assertEquals("the light of the old mode stays", 8, light[EvenDolby.DARK])
    }

    @Test
    fun aModeThatIsNotTakenIsAnErrorAndTheLightStays() {
        takes = false
        assertThrows(IllegalStateException::class.java) { switch.turnTo(EvenDolby.GAME) }
        assertEquals(10, light[EvenDolby.BRIGHT])
        assertEquals(listOf(DolbyMode.SET_MODE to EvenDolby.GAME), writes)
    }

    @Test
    fun aServiceThatHangsHoldsNobodyUp() {
        val never = CountDownLatch(1)
        val stuck = DolbyMode(limitMs = 50) { _, _, _ -> never.await(); intArrayOf(0, 0) }
        assertThrows(TimeoutException::class.java) { stuck.turnTo(EvenDolby.GAME) }
        assertThrows(TimeoutException::class.java) { stuck.turnTo(EvenDolby.GAME) }
        never.countDown()
    }

    @Test
    fun theWordsOfTheProtocol() {
        assertEquals(Command.Dolby(EvenDolby.GAME), Command.parse(HelperCommands.dolby(EvenDolby.GAME)))
        for (bad in listOf("DOLBY", "DOLBY 3", "DOLBY 6", "DOLBY -1", "DOLBY 4 4", "DOLBY x")) {
            assertTrue(bad, Command.parse(bad) is Command.Invalid)
        }
        assertTrue("a zoom must not wait behind it", HelperWire.isTask(HelperCommands.dolby(EvenDolby.GAME)))
        assertEquals(1, HelperCommands.dolbyBefore("OK before=1"))
        assertNull(HelperCommands.dolbyBefore("ERR unknown command"))
        assertNull(HelperCommands.dolbyBefore(null))
    }
}
