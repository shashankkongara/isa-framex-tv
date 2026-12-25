package com.isa.framextv.ui

import com.isa.framextv.ui.KeyCatcher.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyCatcherTest {
    private val ok = 23
    private val menu = 82

    private fun KeyCatcher.down(key: Int, repeat: Int = 0, at: Long = 1_000L) = offer(true, key, repeat, at)
    private fun KeyCatcher.up(key: Int, at: Long = 1_000L) = offer(false, key, 0, at)

    @Test
    fun nothingIsTouchedWhileNotWaiting() {
        val catcher = KeyCatcher()
        assertFalse(catcher.isWaiting)
        assertEquals(Verdict.PASS, catcher.down(ok))
        assertEquals(Verdict.PASS, catcher.down(ok, repeat = 3))
        assertEquals(Verdict.PASS, catcher.up(ok))
    }

    @Test
    fun theNextPressIsCaughtAndTheRestOfItSwallowed() {
        val catcher = KeyCatcher()
        catcher.arm()
        assertTrue(catcher.isWaiting)
        assertEquals(Verdict.CAUGHT, catcher.down(menu))
        assertFalse(catcher.isWaiting)
        // Still held: repeats and the release must not do the button's usual job.
        assertEquals(Verdict.SWALLOW, catcher.down(menu, repeat = 1))
        assertEquals(Verdict.SWALLOW, catcher.down(menu, repeat = 2))
        assertEquals(Verdict.SWALLOW, catcher.up(menu))
        // The press is over: the button works as usual again.
        assertEquals(Verdict.PASS, catcher.down(menu, at = 2_000L))
        assertEquals(Verdict.PASS, catcher.up(menu, at = 2_000L))
    }

    @Test
    fun onlyOnePressIsCaught() {
        val catcher = KeyCatcher()
        catcher.arm()
        assertEquals(Verdict.CAUGHT, catcher.down(menu))
        assertEquals(Verdict.PASS, catcher.down(ok, at = 1_100L))
        assertEquals(Verdict.PASS, catcher.up(ok, at = 1_100L))
        assertEquals(Verdict.SWALLOW, catcher.up(menu))
    }

    @Test
    fun theTailOfAnEarlierPressIsNotTakenForTheNextOne() {
        val catcher = KeyCatcher()
        // OK went down before the wait began (it is the press that started it).
        catcher.arm()
        assertEquals(Verdict.SWALLOW, catcher.down(ok, repeat = 4, at = 500L))
        assertEquals(Verdict.SWALLOW, catcher.up(ok, at = 500L))
        assertTrue(catcher.isWaiting)
        assertEquals(Verdict.CAUGHT, catcher.down(ok))
        assertEquals(Verdict.SWALLOW, catcher.up(ok))
    }

    @Test
    fun stoppingTheWaitLetsButtonsThroughAgain() {
        val catcher = KeyCatcher()
        catcher.arm()
        catcher.disarm()
        assertFalse(catcher.isWaiting)
        assertEquals(Verdict.PASS, catcher.down(menu))
        assertEquals(Verdict.PASS, catcher.up(menu))
    }

    @Test
    fun stoppingAfterACatchStillSwallowsThatRelease() {
        val catcher = KeyCatcher()
        catcher.arm()
        assertEquals(Verdict.CAUGHT, catcher.down(menu))
        catcher.disarm()
        assertEquals(Verdict.SWALLOW, catcher.up(menu))
        assertEquals(Verdict.PASS, catcher.down(menu, at = 2_000L))
    }

    @Test
    fun aReleaseThatNeverCameDoesNotEatTheNextPress() {
        val catcher = KeyCatcher()
        catcher.arm()
        assertEquals(Verdict.CAUGHT, catcher.down(menu))
        // The release went missing (the screen lost the remote for a moment). A fresh press of
        // the same button must work normally, whatever time the remote gives it.
        assertEquals(Verdict.PASS, catcher.down(menu))
        assertEquals(Verdict.PASS, catcher.up(menu))
    }

    @Test
    fun aFreshPressOfTheHeldButtonCanBeCaughtAgain() {
        val catcher = KeyCatcher()
        catcher.arm()
        assertEquals(Verdict.CAUGHT, catcher.down(menu))
        catcher.arm()
        assertEquals(Verdict.CAUGHT, catcher.down(menu, at = 2_000L))
        assertEquals(Verdict.SWALLOW, catcher.up(menu, at = 2_000L))
    }

    @Test
    fun aPressTheServiceTookIsSwallowedWhenItArrivesHereToo() {
        val catcher = KeyCatcher()
        catcher.taken(menu, 1_000L)
        assertEquals(Verdict.SWALLOW, catcher.down(menu))
        assertEquals(Verdict.SWALLOW, catcher.down(menu, repeat = 1))
        assertEquals(Verdict.SWALLOW, catcher.up(menu))
        assertEquals(Verdict.PASS, catcher.down(menu, at = 2_000L))
        assertEquals(Verdict.PASS, catcher.up(menu, at = 2_000L))
    }

    @Test
    fun whenTheServiceKeptThePressToItselfTheNextOneWorks() {
        val catcher = KeyCatcher()
        catcher.taken(menu, 1_000L)
        assertEquals(Verdict.PASS, catcher.down(menu, at = 2_000L))
        assertEquals(Verdict.PASS, catcher.up(menu, at = 2_000L))
    }

    @Test
    fun onlyTheReleaseOfATakenPressArrives() {
        val catcher = KeyCatcher()
        catcher.taken(menu, 1_000L)
        assertEquals(Verdict.SWALLOW, catcher.up(menu))
        assertEquals(Verdict.PASS, catcher.down(menu, at = 2_000L))
    }

    @Test
    fun otherButtonsAreLeftAloneWhileOneIsHeld() {
        val catcher = KeyCatcher()
        catcher.taken(menu, 1_000L)
        assertEquals(Verdict.PASS, catcher.down(ok, at = 1_050L))
        assertEquals(Verdict.PASS, catcher.up(ok, at = 1_050L))
        assertEquals(Verdict.SWALLOW, catcher.up(menu))
    }

    @Test
    fun aRemoteThatGivesEveryPressTheSameTimeIsNotLockedOut() {
        val catcher = KeyCatcher()
        catcher.taken(menu, 0L)
        // The press the service took, seen here once.
        assertEquals(Verdict.SWALLOW, catcher.down(menu, at = 0L))
        // Its release went missing. The next press carries the same time and must still work.
        assertEquals(Verdict.PASS, catcher.down(menu, at = 0L))
        assertEquals(Verdict.PASS, catcher.up(menu, at = 0L))
    }

    @Test
    fun aTakenPressCanBeFollowedByAWaitForTheNextOne() {
        val catcher = KeyCatcher()
        catcher.taken(menu, 1_000L)
        catcher.arm()
        // The rest of the taken press is not mistaken for the press that is waited for.
        assertEquals(Verdict.SWALLOW, catcher.down(menu))
        assertEquals(Verdict.SWALLOW, catcher.up(menu))
        assertTrue(catcher.isWaiting)
        assertEquals(Verdict.CAUGHT, catcher.down(ok, at = 2_000L))
    }
}
