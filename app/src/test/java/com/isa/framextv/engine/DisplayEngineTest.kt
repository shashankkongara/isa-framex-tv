package com.isa.framextv.engine

import com.isa.framextv.R
import com.isa.framextv.core.ZoomSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HelperZoomLedgerTest {

    @Test
    fun nothingIsHeldBeforeAZoomIsSent() {
        val ledger = HelperZoomLedger()
        assertFalse(ledger.mayHoldZoom)
        ledger.sending(zooms = false)
        assertFalse(ledger.mayHoldZoom)
    }

    @Test
    fun aZoomCountsFromTheMomentItIsSent() {
        val ledger = HelperZoomLedger()
        ledger.sending(zooms = true)
        // Not answered yet, but it may already be on the display.
        assertTrue(ledger.mayHoldZoom)
    }

    @Test
    fun onlyAnAcceptedResetClearsIt() {
        val ledger = HelperZoomLedger()
        ledger.sending(zooms = true)
        val reset = ledger.sending(zooms = false)
        // Sent is not done: the link may have gone before the helper read it.
        assertTrue(ledger.mayHoldZoom)
        ledger.resetDone(reset)
        assertFalse(ledger.mayHoldZoom)
    }

    @Test
    fun aResetAnsweredAfterANewerZoomWasSentClearsNothing() {
        // One engine is released and the other zooms right away: the reset's answer comes back
        // when the new zoom is already on its way.
        val ledger = HelperZoomLedger()
        ledger.sending(zooms = true)
        val reset = ledger.sending(zooms = false)
        ledger.sending(zooms = true)
        ledger.resetDone(reset)
        assertTrue(ledger.mayHoldZoom)
        ledger.resetDone(ledger.sending(zooms = false))
        assertFalse(ledger.mayHoldZoom)
    }

    @Test
    fun beforeTheHelperHasAnsweredAnythingAPingIsNotEnough() {
        assertTrue(HelperZoomLedger().watchdogMayHaveFired(nowMs = 500_000))
    }

    @Test
    fun aPingIsEnoughWhileTheHelperHeardTheAppInTime() {
        val ledger = HelperZoomLedger()
        ledger.heard(sentAtMs = 10_000)
        // Heartbeats two seconds apart: the watchdog (eight seconds) is far away.
        assertFalse(ledger.watchdogMayHaveFired(nowMs = 12_000))
        assertFalse(ledger.watchdogMayHaveFired(nowMs = 16_000))
    }

    @Test
    fun afterALongSilenceTheZoomHasToBeSaidAgain() {
        val ledger = HelperZoomLedger()
        ledger.heard(sentAtMs = 10_000)
        assertEquals(6_000L, HelperZoomLedger.SILENCE_LIMIT_MS)
        assertTrue(ledger.watchdogMayHaveFired(nowMs = 16_001))
        assertTrue(ledger.watchdogMayHaveFired(nowMs = 60_000))
    }

    @Test
    fun anAnswerToAnOlderCommandDoesNotTurnTheClockBack() {
        val ledger = HelperZoomLedger()
        ledger.heard(sentAtMs = 20_000)
        ledger.heard(sentAtMs = 12_000)
        assertFalse(ledger.watchdogMayHaveFired(nowMs = 25_000))
    }
}

class DisplayEngineTest {

    /** The helper connection as a display engine sees it, answered by hand. */
    private class FakeLink : HelperLink {
        override var isConnected = true
        override var displayInfo: String? = "logical=1920x1080 physical=3840x2160 rotation=0 display=1"
        override val zoomLedger = HelperZoomLedger()

        var now = 50_000L
        val sent = ArrayList<String>()
        private val waiting = ArrayDeque<(String?) -> Unit>()

        override fun request(line: String, onReply: (String?) -> Unit) {
            sent.add(line)
            waiting.addLast(onReply)
        }

        override fun nowMs(): Long = now

        override fun text(id: Int): String = when (id) {
            R.string.engine_helper_failed -> FAILED
            R.string.engine_helper_not_running -> NOT_RUNNING
            else -> "?"
        }

        /** The helper's answer to the oldest command still waiting; null for no answer. */
        fun answer(reply: String?) = waiting.removeFirst().invoke(reply)
    }

    private val link = FakeLink()
    private val crop = DisplayEngine(EngineId.DISPLAY_CROP, link)
    private val oversize = DisplayEngine(EngineId.DISPLAY_OVERSIZE, link)
    private val zoom = ZoomSpec(1.3444f, 1.3444f)

    /** Collects what an engine says when it is done; "accepted" stands for null. */
    private val done = ArrayList<String>()
    private val onDone: (String?) -> Unit = { done.add(it ?: "accepted") }

    @Test
    fun aZoomIsSentInTheEnginesOwnForm() {
        crop.apply(zoom, 300)
        oversize.apply(ZoomSpec(1f, 1.25f, 0.5f, 0.45f), 0)
        assertEquals(
            listOf("SET crop 1.3444 1.3444 0.5000 0.5000 300", "SET oversize 1.0000 1.2500 0.5000 0.4500 0"),
            link.sent,
        )
    }

    @Test
    fun currentChangesWhenTheCommandIsSentNotWhenItIsAnswered() {
        assertEquals(ZoomSpec.IDENTITY, crop.current)
        crop.apply(zoom, 300, onDone)
        assertEquals(zoom, crop.current)
        assertTrue(done.isEmpty())
    }

    @Test
    fun currentIsTheZoomMadeSafe() {
        crop.apply(ZoomSpec(9f, 2f, 0f, 0.1f), 0)
        assertEquals(ZoomSpec(4f, 2f, 0.125f, 0.25f), crop.current)
    }

    @Test
    fun okMeansAccepted() {
        crop.apply(zoom, 300, onDone)
        link.answer("OK")
        assertEquals(listOf("accepted"), done)
    }

    @Test
    fun aRefusalIsPassedOnInTheHelpersOwnWords() {
        crop.apply(zoom, 300, onDone)
        link.answer("ERR no display token: getInternalDisplayToken")
        assertEquals(listOf("no display token: getInternalDisplayToken"), done)
    }

    @Test
    fun aRefusalWithoutWordsGetsAShortMessage() {
        crop.apply(zoom, 300, onDone)
        link.answer("ERR")
        crop.apply(zoom, 300, onDone)
        link.answer("what")
        assertEquals(listOf(FAILED, FAILED), done)
    }

    @Test
    fun noAnswerMeansTheHelperIsNotRunning() {
        crop.apply(zoom, 300, onDone)
        link.answer(null)
        assertEquals(listOf(NOT_RUNNING), done)
    }

    @Test
    fun noZoomIsSentAsAReset() {
        crop.apply(zoom, 300)
        crop.apply(ZoomSpec.IDENTITY, 250, onDone)
        assertEquals("RESET 250", link.sent.last())
        assertEquals(ZoomSpec.IDENTITY, crop.current)
        link.answer("OK")
        link.answer("OK")
        assertEquals(listOf("accepted"), done)
    }

    @Test
    fun aZoomTooSmallToSeeIsAResetToo() {
        crop.apply(ZoomSpec(1.0002f, 1.0003f, 0.3f, 0.7f), 0)
        assertEquals(listOf("RESET 0"), link.sent)
        assertEquals(ZoomSpec.IDENTITY, crop.current)
    }

    @Test
    fun releaseResetsAtOnce() {
        crop.apply(zoom, 300)
        crop.release()
        assertEquals("RESET 0", link.sent.last())
        assertEquals(ZoomSpec.IDENTITY, crop.current)
    }

    @Test
    fun releaseIsSentEvenWhenTheLinkLooksDown() {
        // The request itself tries to connect; a helper that can be reached after all gets the reset.
        link.isConnected = false
        crop.release()
        assertEquals(listOf("RESET 0"), link.sent)
    }

    @Test
    fun whileZoomedKeepAliveSendsAPing() {
        crop.apply(zoom, 300)
        link.answer("OK")
        link.now += 2_000
        crop.keepAlive()
        assertEquals("PING", link.sent.last())
        link.answer("OK")
        link.now += 2_000
        crop.keepAlive()
        link.answer("OK")
        assertEquals(listOf("SET crop 1.3444 1.3444 0.5000 0.5000 300", "PING", "PING"), link.sent)
    }

    @Test
    fun withoutAZoomKeepAliveSendsNothing() {
        crop.keepAlive()
        crop.apply(zoom, 300)
        link.answer("OK")
        crop.apply(ZoomSpec.IDENTITY, 0)
        link.answer("OK")
        crop.keepAlive()
        crop.release()
        link.answer("OK")
        crop.keepAlive()
        assertFalse("PING" in link.sent)
    }

    @Test
    fun withoutTheLinkKeepAliveSendsNothing() {
        crop.apply(zoom, 300)
        link.answer("OK")
        link.isConnected = false
        link.now += 2_000
        crop.keepAlive()
        assertEquals(1, link.sent.size)
    }

    @Test
    fun afterALongSilenceTheZoomIsSaidAgainInsteadOfAPing() {
        crop.apply(zoom, 300)
        link.answer("OK")
        // The app was held up: more than six seconds since the helper last heard from it.
        link.now += 6_001
        crop.keepAlive()
        assertEquals("SET crop 1.3444 1.3444 0.5000 0.5000 0", link.sent.last())
        // Once that is answered, pings are enough again.
        link.answer("OK")
        link.now += 2_000
        crop.keepAlive()
        assertEquals("PING", link.sent.last())
    }

    @Test
    fun aZoomThatWasNeverAnsweredIsSaidAgain() {
        crop.apply(zoom, 300)
        link.now += 2_000
        crop.keepAlive()
        assertEquals("SET crop 1.3444 1.3444 0.5000 0.5000 0", link.sent.last())
    }

    @Test
    fun aPingAnsweredTooLateIsFollowedByTheZoom() {
        crop.apply(zoom, 300)
        link.answer("OK")
        link.now += 5_000
        crop.keepAlive()
        assertEquals("PING", link.sent.last())
        // The helper was slow to read it. By then its watchdog may have taken the zoom off, and
        // its OK to the ping says nothing about that.
        link.now += 3_500
        link.answer("OK")
        assertEquals("SET crop 1.3444 1.3444 0.5000 0.5000 0", link.sent.last())
    }

    @Test
    fun aPingAnsweredInTimeIsEnough() {
        crop.apply(zoom, 300)
        link.answer("OK")
        link.now += 5_000
        crop.keepAlive()
        link.now += 500
        link.answer("OK")
        assertEquals("PING", link.sent.last())
    }

    @Test
    fun aPingThatGotNoAnswerChangesNothing() {
        crop.apply(zoom, 300)
        link.answer("OK")
        link.now += 2_000
        crop.keepAlive()
        link.answer(null)
        assertEquals("PING", link.sent.last())
        // The helper did not hear that ping, so the silence is counted from the zoom.
        link.now += 4_001
        crop.keepAlive()
        assertEquals("SET crop 1.3444 1.3444 0.5000 0.5000 0", link.sent.last())
    }

    @Test
    fun readyOnlyWithALinkAndADisplay() {
        assertTrue(crop.isReady)
        link.isConnected = false
        assertFalse(crop.isReady)
        link.isConnected = true
        link.displayInfo = "logical=0x0 physical=0x0 rotation=0 display=0"
        assertFalse(crop.isReady)
        assertFalse(oversize.isReady)
        // A helper that said nothing about the display is given the benefit of the doubt.
        link.displayInfo = null
        assertTrue(crop.isReady)
    }

    @Test
    fun theTwoEnginesShareWhatIsKnownAboutTheHelper() {
        val ledger = link.zoomLedger
        crop.apply(zoom, 300)
        link.answer("OK")
        assertTrue(ledger.mayHoldZoom)
        // The manager moves the zoom to the other form: release one, zoom the other.
        crop.release()
        oversize.apply(zoom, 0)
        link.answer("OK")
        link.answer("OK")
        assertTrue(ledger.mayHoldZoom)
        oversize.apply(ZoomSpec.IDENTITY, 0)
        link.answer("OK")
        assertFalse(ledger.mayHoldZoom)
    }

    @Test
    fun aResetThatWasNotAcceptedLeavesTheZoomInDoubt() {
        crop.apply(zoom, 300)
        link.answer("OK")
        crop.release()
        link.answer(null)
        assertTrue(link.zoomLedger.mayHoldZoom)
        crop.release()
        link.answer("ERR IllegalStateException: no display")
        assertTrue(link.zoomLedger.mayHoldZoom)
        crop.release()
        link.answer("OK")
        assertFalse(link.zoomLedger.mayHoldZoom)
    }

    @Test
    fun bothFormsCanStretch() {
        assertTrue(crop.canStretch)
        assertTrue(oversize.canStretch)
    }

    @Test
    fun withTheOversizeFormScreenshotsStayWhole() {
        assertTrue(oversize.screenshotsStayWhole)
    }

    @Test
    fun theMagnifierIsNotADisplayEngine() {
        try {
            DisplayEngine(EngineId.MAGNIFY, link)
            fail("a display engine was made for the magnifier")
        } catch (expected: IllegalArgumentException) {
            // The helper has no "magnify" form to send.
        }
    }

    private companion object {
        const val FAILED = "The helper could not zoom"
        const val NOT_RUNNING = "The helper is not running"
    }
}
