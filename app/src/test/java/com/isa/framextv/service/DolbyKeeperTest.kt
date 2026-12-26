package com.isa.framextv.service

import com.isa.framextv.core.EvenDolby
import org.junit.Assert.assertEquals
import org.junit.Test

class DolbyKeeperTest {
    private var on = true
    private var boot: Int? = 3
    private var memory = EvenDolby.Memory()
    private val orders = ArrayList<Int>()
    private var answer: ((Int?) -> Unit)? = null
    private val keeper = DolbyKeeper({ on }, { memory }, { memory = it }, { boot }) { mode, onDone ->
        orders += mode
        answer = onDone
    }

    @Test
    fun oneOrderAtATimeAndOnePerRestart() {
        keeper.filmPlays(zoomed = false)
        assertEquals(emptyList<Int>(), orders)
        keeper.filmPlays(zoomed = true)
        keeper.filmPlays(zoomed = true)
        assertEquals(listOf(EvenDolby.GAME), orders)
        answer!!(EvenDolby.BRIGHT)
        keeper.filmPlays(zoomed = true)
        assertEquals(1, orders.size)
        boot = 4
        keeper.filmPlays(zoomed = true)
        assertEquals(2, orders.size)
    }

    @Test
    fun aRefusalIsNotRememberedAndNotRepeatedForEver() {
        repeat(9) {
            keeper.filmPlays(zoomed = true)
            answer!!(null)
        }
        assertEquals(DolbyKeeper.MAX_FAILURES, orders.size)
        assertEquals(EvenDolby.Memory(), memory)
        keeper.tryAgain()
        keeper.filmPlays(zoomed = true)
        assertEquals(DolbyKeeper.MAX_FAILURES + 1, orders.size)
    }

    @Test
    fun switchedOffPutsTheOldModeBack() {
        keeper.filmPlays(zoomed = true)
        answer!!(EvenDolby.DARK)
        on = false
        keeper.filmPlays(zoomed = false)
        assertEquals(listOf(EvenDolby.GAME, EvenDolby.DARK), orders)
        answer!!(EvenDolby.GAME)
        assertEquals(EvenDolby.Memory(), memory)
    }

    @Test
    fun withoutACountOfRestartsNothingIsTouched() {
        boot = null
        keeper.filmPlays(zoomed = true)
        assertEquals(emptyList<Int>(), orders)
    }
}
