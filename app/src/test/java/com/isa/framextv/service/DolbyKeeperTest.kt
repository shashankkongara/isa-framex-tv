package com.isa.framextv.service

import com.isa.framextv.core.EvenDolby
import org.junit.Assert.assertEquals
import org.junit.Test

class DolbyKeeperTest {
    private var on = true
    private var before: Int? = null
    private val orders = ArrayList<Int>()
    private var answer: ((Int?) -> Unit)? = null
    private val keeper = DolbyKeeper({ on }, { before }, { before = it }) { mode, onDone ->
        orders += mode
        answer = onDone
    }

    /** A film that has been playing enlarged and untouched for a while. */
    private fun at(nowMs: Long, mode: Int? = EvenDolby.BRIGHT) =
        DolbyKeeper.Moment(nowMs, mode, zoomedForMs = 60_000, playingForMs = 60_000, untouchedForMs = null)

    @Test
    fun anyModeIsReplacedAlsoOnePickedLater() {
        keeper.filmPlays(at(0))
        keeper.filmPlays(at(2_500))
        assertEquals("one order at a time", listOf(EvenDolby.GAME), orders)
        answer!!(EvenDolby.BRIGHT)
        keeper.filmPlays(at(20_000, EvenDolby.GAME))
        assertEquals(1, orders.size)
        keeper.filmPlays(at(40_000, EvenDolby.DARK))
        answer!!(EvenDolby.DARK)
        assertEquals(listOf(EvenDolby.GAME, EvenDolby.GAME), orders)
        assertEquals(EvenDolby.DARK, before)
    }

    @Test
    fun neverJustAfterAPauseOrAButton() {
        val quiet = DolbyKeeper.QUIET_MS
        keeper.filmPlays(at(0).copy(playingForMs = quiet - 1))
        keeper.filmPlays(at(0).copy(untouchedForMs = quiet - 1))
        keeper.filmPlays(at(0).copy(zoomedForMs = DolbyKeeper.STILL_MS - 1))
        keeper.filmPlays(at(0).copy(zoomedForMs = null))
        assertEquals(emptyList<Int>(), orders)
        keeper.filmPlays(at(0).copy(playingForMs = quiet, untouchedForMs = quiet, zoomedForMs = DolbyKeeper.STILL_MS))
        assertEquals(listOf(EvenDolby.GAME), orders)
    }

    @Test
    fun goingBackKeepsTheSameRulesButNeedsNoZoom() {
        on = false
        before = EvenDolby.DARK
        keeper.filmPlays(at(0, EvenDolby.GAME).copy(untouchedForMs = 100, zoomedForMs = null))
        assertEquals(emptyList<Int>(), orders)
        keeper.filmPlays(at(0, EvenDolby.GAME).copy(zoomedForMs = null))
        assertEquals(listOf(EvenDolby.DARK), orders)
        answer!!(EvenDolby.GAME)
        assertEquals(null, before)
    }

    @Test
    fun aProjectorThatKeepsGoingBackIsLeftAlone() {
        var now = 0L
        repeat(30) {
            keeper.filmPlays(at(now))
            answer!!(EvenDolby.BRIGHT)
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
        answer!!(EvenDolby.BRIGHT)
        keeper.filmPlays(at(DolbyKeeper.GAP_MS - 1))
        assertEquals(1, orders.size)
    }

    @Test
    fun aRefusalIsNotRememberedAndNotRepeatedForEver() {
        repeat(9) {
            keeper.filmPlays(at(it * 200_000L))
            answer!!(null)
        }
        assertEquals(DolbyKeeper.MAX_FAILURES, orders.size)
        assertEquals(null, before)
        keeper.tryAgain()
        keeper.filmPlays(at(9 * 200_000L))
        assertEquals(DolbyKeeper.MAX_FAILURES + 1, orders.size)
    }
}
