package com.isa.framextv.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PathSwitchTest {
    private var now = 0L
    private val zoom = Projector.Zoom(1.125f, 1.125f, 0.5f, 0.5f)

    /** What happened, in order. */
    private val done = ArrayList<String>()

    /** What the projector does while the order for the path is under way. */
    private var duringTurn: () -> Unit = {}
    private var refuses = false
    private var followed = true
    private var gone = false

    /** For how long the picture has been shown, look by look; the last one stays. Null is dark. */
    private var shown = ArrayDeque<Long?>(listOf(1_000L))
    private var looks = 0

    private val switch = PathSwitch(
        turn = { fast ->
            done += if (fast) "order: fast" else "order: usual"
            duringTurn()
            if (refuses) error("the picture path was not taken")
            done += "order done"
        },
        enlarge = { done += "enlarged"; null },
        shrink = { done += "normal size" },
        brim = { done += if (it) "hair off" else "hair back" },
        shownFor = {
            looks++
            if (shown.size > 1) shown.removeFirst() else shown.first()
        },
        isFollowed = { followed },
        isGone = { gone },
        nowMs = { now },
        nap = { now += it },
        aside = { it() },
    )

    @Test
    fun theFilmIsEnlargedTheMomentTheLogSaysThatThePathIsOn() {
        // The order takes its time to return, and the log is quicker.
        duringTurn = { switch.note(StreamNote.DARK); switch.note(StreamNote.FAST) }
        switch.change(true, zoom)
        assertEquals(listOf("order: fast", "enlarged", "order done", "hair off"), done)
    }

    @Test
    fun withoutAWordOfTheLogItIsEnlargedRightAfterTheOrder() {
        switch.change(true, zoom)
        assertEquals("never before the path is on", listOf("order: fast", "order done", "enlarged", "hair off"), done)
        // What the log says later is about nothing that waits.
        switch.note(StreamNote.FAST)
        assertEquals(1, done.count { it == "enlarged" })
    }

    @Test
    fun aPathThatIsNotToBeHadLeavesTheFilmAsItIs() {
        refuses = true
        assertThrows(IllegalStateException::class.java) { switch.change(true, zoom) }
        assertEquals(listOf("order: fast"), done)
        // And the zoom waits no longer for a word of the log.
        switch.note(StreamNote.FAST)
        assertEquals(listOf("order: fast"), done)
    }

    @Test
    fun aFilmEnlargedForAPathThatWasRefusedGoesBackToItsSize() {
        refuses = true
        duringTurn = { switch.note(StreamNote.FAST) }
        assertThrows(IllegalStateException::class.java) { switch.change(true, zoom) }
        assertEquals("no zoom on the usual path", listOf("order: fast", "enlarged", "normal size"), done)
    }

    @Test
    fun itAnswersOnlyWhenThePictureHasComeToStay() {
        duringTurn = { switch.note(StreamNote.FAST) }
        // Dark, back for a moment, dark once more (the region came late), back to stay.
        shown = ArrayDeque(listOf(null, null, 0L, 40L, null, null, 20L, 80L, PathSwitch.STEADY_MS, 500L))
        val before = now
        switch.change(true, zoom)
        assertEquals("looked until it stayed, and no longer", 9, looks)
        assertTrue(now - before >= PathSwitch.BEGIN_MS + 8 * PathSwitch.PACE_MS)
    }

    @Test
    fun aPictureThatNeverComesHoldsNobodyUpForEver() {
        shown = ArrayDeque(listOf<Long?>(null))
        val before = now
        switch.change(true, zoom)
        assertTrue(now - before <= PathSwitch.PICTURE_LIMIT_MS + PathSwitch.BEGIN_MS + PathSwitch.PACE_MS)
    }

    @Test
    fun aFilmThatEndedIsNotWaitedFor() {
        shown = ArrayDeque(listOf<Long?>(null))
        gone = true
        val before = now
        switch.change(true, zoom)
        assertEquals("only the moment in which a dark moment would begin", PathSwitch.BEGIN_MS, now - before)
    }

    @Test
    fun theLogTellsWhenTheStreamHasEnded() {
        val truth = PathTruth { 0L }
        assertEquals(false, truth.isGone)
        truth.note(StreamNote.GONE)
        assertEquals(true, truth.isGone)
        truth.note(StreamNote.COARSE)
        assertEquals("the next one has begun", false, truth.isGone)
        truth.note(StreamNote.GONE)
        truth.note(StreamNote.LAYER)
        assertEquals(false, truth.isGone)
    }

    @Test
    fun withoutTheLogItWaitsAFixedWhile() {
        followed = false
        val before = now
        switch.change(true, zoom)
        assertEquals(PathSwitch.BLIND_MS, now - before)
        assertEquals("nothing to look at", 0, looks)
    }

    @Test
    fun turningThePathOffEnlargesNothing() {
        duringTurn = { switch.note(StreamNote.USUAL) }
        switch.change(false, zoom)
        assertEquals(listOf("order: usual", "order done", "hair back"), done)
    }

    @Test
    fun thePathAloneLeavesTheFilmAtItsSize() {
        duringTurn = { switch.note(StreamNote.FAST) }
        switch.change(true, null)
        assertEquals("the hair goes in the dark", listOf("order: fast", "hair off", "order done"), done.take(3))
        switch.change(true, Projector.Zoom.IDENTITY)
        assertEquals(0, done.count { it == "enlarged" })
    }

    @Test
    fun theLogTellsWhetherThePictureIsShown() {
        var clock = 0L
        val truth = PathTruth { clock }
        clock = 5_000
        assertEquals("nothing said: it is there", 5_000L, truth.shownFor())
        truth.note(StreamNote.DARK)
        clock += 300
        assertEquals(null, truth.shownFor())
        truth.note(StreamNote.FAST)
        assertEquals(null, truth.shownFor())
        truth.note(StreamNote.PICTURE)
        clock += 70
        assertEquals(70L, truth.shownFor())
        truth.note(StreamNote.DARK)
        truth.forget()
        assertEquals("nobody reads the log: nothing is known to be dark", 70L, truth.shownFor())
    }
}
