package com.isa.framextv.service

import org.junit.Assert.assertEquals
import org.junit.Test

class DolbyKeeperTest {
    private var on = true
    private val orders = ArrayList<Boolean>()
    private var answer: ((Boolean) -> Unit)? = null
    private val keeper = DolbyKeeper({ on }) { fast, onDone ->
        orders += fast
        answer = onDone
    }

    /** A film that has been playing enlarged and untouched for a while. */
    private fun at(nowMs: Long, fast: Boolean? = false) =
        DolbyKeeper.Moment(nowMs, fast, zoomedForMs = 60_000, playingForMs = 60_000, untouchedForMs = null)

    @Test
    fun thePathIsTurnedOnAndPutBackWhenItIsLost() {
        keeper.filmPlays(at(0))
        keeper.filmPlays(at(2_500))
        assertEquals("one order at a time", listOf(true), orders)
        answer!!(true)
        keeper.filmPlays(at(20_000, fast = true))
        assertEquals(1, orders.size)
        keeper.filmPlays(at(40_000))
        assertEquals("a new stream, or another picture mode", listOf(true, true), orders)
    }

    @Test
    fun neverJustAfterAPauseOrAButton() {
        val quiet = DolbyKeeper.QUIET_MS
        keeper.filmPlays(at(0).copy(playingForMs = quiet - 1))
        keeper.filmPlays(at(0).copy(untouchedForMs = quiet - 1))
        keeper.filmPlays(at(0).copy(zoomedForMs = DolbyKeeper.STILL_MS - 1))
        keeper.filmPlays(at(0).copy(zoomedForMs = null))
        keeper.filmPlays(at(0, fast = null))
        assertEquals(emptyList<Boolean>(), orders)
        keeper.filmPlays(at(0).copy(playingForMs = quiet, untouchedForMs = quiet, zoomedForMs = DolbyKeeper.STILL_MS))
        assertEquals(listOf(true), orders)
    }

    @Test
    fun switchedOffThePathGoesOnlyWhenItWasTurnedOnFromHere() {
        on = false
        keeper.filmPlays(at(0, fast = true))
        assertEquals("the viewer's own mode Game", emptyList<Boolean>(), orders)
        on = true
        keeper.filmPlays(at(10_000, fast = true))
        on = false
        keeper.filmPlays(at(12_000, fast = true))
        assertEquals("turned on by the helper", listOf(false), orders)
        answer!!(true)
        orders.clear()
        on = true
        keeper.filmPlays(at(30_000))
        answer!!(true)
        on = false
        keeper.filmPlays(at(50_000, fast = true).copy(zoomedForMs = null))
        answer!!(true)
        keeper.filmPlays(at(70_000, fast = true))
        assertEquals(listOf(true, false), orders)
    }

    @Test
    fun aProjectorThatKeepsLeavingThePathIsLeftAlone() {
        var now = 0L
        repeat(40) {
            keeper.filmPlays(at(now))
            answer!!(true)
            now += DolbyKeeper.GAP_MS
        }
        assertEquals(DolbyKeeper.MAX_TURNS, orders.size)
        now += DolbyKeeper.TURNS_WITHIN_MS
        keeper.filmPlays(at(now))
        assertEquals(DolbyKeeper.MAX_TURNS + 1, orders.size)
    }

    @Test
    fun twoOrdersAreNeverCloseTogether() {
        keeper.filmPlays(at(0))
        answer!!(true)
        keeper.filmPlays(at(DolbyKeeper.GAP_MS - 1))
        assertEquals(1, orders.size)
    }

    @Test
    fun aRefusalIsNotRepeatedForEver() {
        repeat(9) {
            keeper.filmPlays(at(it * 200_000L))
            answer!!(false)
        }
        assertEquals(DolbyKeeper.MAX_FAILURES, orders.size)
        keeper.tryAgain()
        keeper.filmPlays(at(9 * 200_000L))
        assertEquals(DolbyKeeper.MAX_FAILURES + 1, orders.size)
    }
}
