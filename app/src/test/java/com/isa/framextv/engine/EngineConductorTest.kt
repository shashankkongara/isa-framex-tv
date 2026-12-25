package com.isa.framextv.engine

import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.engine.EnginePlan.Trouble
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The manager's working part, run against three stand-in engines, a stand-in helper and a made-up
 * clock. Everything the engines are asked is written to one list, so the order can be checked.
 */
class EngineConductorTest {

    private class FakePort : HelperPort {
        override var isConnected = false
        override var mayHoldZoom = false
        var connects = 0

        override fun connect() {
            connects++
        }
    }

    /**
     * Writes down what it is asked. Like the real ones, the magnifier answers at once and the
     * display engines when the helper does (here: when the test calls [answer]).
     */
    private inner class FakeEngine(override val id: EngineId) : ZoomEngine {
        override var isReady = false
        override val canStretch: Boolean get() = id != EngineId.MAGNIFY
        override val screenshotsStayWhole: Boolean get() = false
        override var current = ZoomSpec.IDENTITY

        /** What the magnifier answers; null means accepted. */
        var refusal: String? = null

        /** Makes apply() throw, which no engine should ever do. */
        var broken = false

        private val waiting = ArrayDeque<Pair<Boolean, ((String?) -> Unit)?>>()

        override fun apply(zoom: ZoomSpec, durationMs: Long, onDone: ((String?) -> Unit)?) {
            val text = if (zoom.isIdentity) "off" else String.format(Locale.US, "%.2fx%.2f", zoom.sx, zoom.sy)
            log.add("${id.key} $text in $durationMs")
            if (broken) throw IllegalStateException("a broken engine")
            current = zoom
            if (id == EngineId.MAGNIFY) {
                // A request that works makes the real magnifier engine ready again, one that fails not ready.
                isReady = refusal == null
                onDone?.invoke(refusal)
            } else {
                if (!zoom.isIdentity) port.mayHoldZoom = true
                waiting.addLast(zoom.isIdentity to onDone)
            }
        }

        override fun keepAlive() {
            log.add("${id.key} keepAlive")
        }

        override fun release() {
            current = ZoomSpec.IDENTITY
            log.add("${id.key} release")
            if (id != EngineId.MAGNIFY && port.isConnected) port.mayHoldZoom = false
        }

        /** The helper's answer to this engine's oldest request still waiting; null means OK. */
        fun answer(error: String? = null) {
            val (wasReset, onDone) = waiting.removeFirst()
            if (wasReset && error == null) port.mayHoldZoom = false
            onDone?.invoke(error)
        }
    }

    private val clock = FakeScheduler()
    private val port = FakePort()
    private val log = ArrayList<String>()
    private val crop = FakeEngine(EngineId.DISPLAY_CROP)
    private val oversize = FakeEngine(EngineId.DISPLAY_OVERSIZE)
    private val video = FakeEngine(EngineId.VIDEO)
    private val magnify = FakeEngine(EngineId.MAGNIFY)

    private var changes = 0
    private var onChange: () -> Unit = {}

    private val conductor = EngineConductor(
        engine = { id ->
            when (id) {
                EngineId.DISPLAY_CROP -> crop
                EngineId.DISPLAY_OVERSIZE -> oversize
                EngineId.VIDEO -> video
                EngineId.MAGNIFY -> magnify
            }
        },
        helper = port,
        clock = clock,
        words = {
            when (it) {
                Trouble.NONE_READY -> NONE_READY
                Trouble.HELPER_STOPPED -> HELPER_STOPPED
                Trouble.ZOOM_STUCK -> ZOOM_STUCK
            }
        },
        onChange = {
            changes++
            onChange()
        },
    )

    private val zoom = ZoomSpec(1.33f, 1.33f)

    private fun setLink(up: Boolean) {
        port.isConnected = up
        crop.isReady = up
        oversize.isReady = up
    }

    /** Starts with the helper already linked, and forgets what starting itself sent. */
    private fun startLinked() {
        setLink(true)
        conductor.start()
        clock.runDue()
        log.clear()
        changes = 0
    }

    /** Starts with no helper in reach. */
    private fun startUnlinked() {
        conductor.start()
        clock.runDue()
        log.clear()
        changes = 0
    }

    private fun linkUp() {
        setLink(true)
        conductor.onHelperLink(true)
        clock.runDue()
    }

    private fun linkDown() {
        setLink(false)
        conductor.onHelperLink(false)
        clock.runDue()
    }

    /** A zoom on the crop engine, accepted by the helper, with the magnifier standing by. */
    private fun zoomedWithCrop() {
        magnify.isReady = true
        startLinked()
        conductor.apply(zoom, 300)
        crop.answer()
        clock.runDue()
        log.clear()
        changes = 0
    }

    private fun logWithoutBeats(): List<String> = log.filterNot { it.endsWith("keepAlive") }

    // Which engine, and what is sent

    @Test
    fun aZoomGoesToTheFirstReadyEngine() {
        magnify.isReady = true
        startLinked()
        conductor.apply(zoom, 300)
        assertEquals(listOf("crop 1.33x1.33 in 300"), log)
        assertSame(crop, conductor.active)
        assertEquals(zoom, conductor.wanted)
        assertEquals(zoom, conductor.current)
        crop.answer()
        assertNull(conductor.lastError)
    }

    @Test
    fun withoutAHelperTheMagnifierIsUsed() {
        magnify.isReady = true
        startUnlinked()
        conductor.apply(zoom, 300)
        assertEquals(listOf("magnify 1.33x1.33 in 300"), log)
        assertSame(magnify, conductor.active)
        assertNull(conductor.lastError)
    }

    @Test
    fun thePreferredEngineIsUsedWhenItIsReady() {
        magnify.isReady = true
        startLinked()
        conductor.preferred = "oversize"
        conductor.apply(zoom, 300)
        assertEquals(listOf("oversize 1.33x1.33 in 300"), log)
        assertSame(oversize, conductor.active)
    }

    @Test
    fun aPreferredEngineThatIsNotReadyGivesWayToTheOrder() {
        startLinked()
        conductor.preferred = "magnify"
        conductor.apply(zoom, 300)
        assertEquals(listOf("crop 1.33x1.33 in 300"), log)
    }

    @Test
    fun theSameZoomAgainSendsNothing() {
        startLinked()
        conductor.apply(zoom, 300)
        conductor.apply(zoom, 300)
        // Too little of a difference to see.
        conductor.apply(ZoomSpec(1.3305f, 1.3295f), 0)
        assertEquals(1, log.size)
        crop.answer()
        conductor.apply(zoom, 300)
        assertEquals(1, log.size)
    }

    @Test
    fun aDifferentZoomIsSentToTheSameEngine() {
        startLinked()
        conductor.apply(zoom, 300)
        conductor.apply(ZoomSpec(1.5f, 1.2f), 250)
        assertEquals(listOf("crop 1.33x1.33 in 300", "crop 1.50x1.20 in 250"), log)
    }

    @Test
    fun noZoomWhenNothingIsZoomedSendsNothing() {
        startLinked()
        conductor.apply(ZoomSpec.IDENTITY, 300)
        conductor.apply(ZoomSpec(1.0002f, 1.0001f), 0)
        conductor.apply(ZoomSpec(0.5f, 0.5f), 0)
        assertTrue(log.isEmpty())
        // No heartbeat either.
        assertEquals(0, clock.waiting)
    }

    @Test
    fun takingTheZoomOffAsksTheEngineThatZoomed() {
        magnify.isReady = true
        startLinked()
        conductor.apply(zoom, 300)
        crop.answer()
        conductor.apply(ZoomSpec.IDENTITY, 250)
        conductor.apply(ZoomSpec.IDENTITY, 250)
        crop.answer()
        // Crop has confirmed, so the next zoom can go anywhere without a release first.
        conductor.preferred = "magnify"
        conductor.apply(zoom, 0)
        assertEquals(listOf("crop 1.33x1.33 in 300", "crop off in 250", "magnify 1.33x1.33 in 0"), log)
    }

    @Test
    fun anEngineThatHasNotConfirmedTakingItsZoomOffIsReleasedBeforeAnotherZooms() {
        magnify.isReady = true
        startLinked()
        conductor.apply(zoom, 300)
        crop.answer()
        conductor.apply(ZoomSpec.IDENTITY, 250)
        conductor.preferred = "magnify"
        conductor.apply(zoom, 0)
        assertEquals(
            listOf("crop 1.33x1.33 in 300", "crop off in 250", "crop release", "magnify 1.33x1.33 in 0"),
            log,
        )
    }

    @Test
    fun whenTheEngineInUseChangesTheOldOneIsReleasedFirstAndTheNewOneJumps() {
        zoomedWithCrop()
        conductor.preferred = "magnify"
        assertEquals(listOf("crop release", "magnify 1.33x1.33 in 0"), log)
        log.clear()
        conductor.preferred = "oversize"
        assertEquals(listOf("magnify release", "oversize 1.33x1.33 in 0"), log)
        log.clear()
        conductor.preferred = null
        assertEquals(listOf("oversize release", "crop 1.33x1.33 in 0"), log)
        // Setting the same thing again changes nothing.
        log.clear()
        conductor.preferred = null
        assertTrue(log.isEmpty())
    }

    @Test
    fun anEngineThatStopsBeingReadyIsLeftForTheNextOne() {
        magnify.isReady = true
        startLinked()
        conductor.preferred = "magnify"
        conductor.apply(zoom, 300)
        log.clear()
        // The real magnifier engine tells the manager when the system turns it down.
        magnify.isReady = false
        conductor.reviewSoon()
        conductor.reviewSoon()
        clock.runDue()
        assertEquals(listOf("magnify release", "crop 1.33x1.33 in 0"), log)
    }

    @Test
    fun theHeartbeatAlsoNoticesAnEngineThatStoppedBeingReady() {
        magnify.isReady = true
        startLinked()
        conductor.preferred = "magnify"
        conductor.apply(zoom, 300)
        log.clear()
        magnify.isReady = false
        clock.advance(2_000)
        assertEquals(listOf("magnify release", "crop 1.33x1.33 in 0"), log)
    }

    // Errors

    @Test
    fun withNoEngineReadyTheViewerIsTold() {
        startUnlinked()
        conductor.apply(zoom, 300)
        assertEquals(NONE_READY, conductor.lastError)
        assertNull(conductor.active)
        assertEquals(ZoomSpec.IDENTITY, conductor.current)
        assertTrue(log.isEmpty())
        clock.runDue()
        assertEquals(1, changes)
        // An engine that turns up is used without being asked again.
        magnify.isReady = true
        conductor.reviewSoon()
        clock.runDue()
        assertEquals(listOf("magnify 1.33x1.33 in 300"), log)
        assertNull(conductor.lastError)
        assertEquals(2, changes)
    }

    @Test
    fun givingUpTheZoomClearsTheError() {
        startUnlinked()
        conductor.apply(zoom, 300)
        assertEquals(NONE_READY, conductor.lastError)
        conductor.apply(ZoomSpec.IDENTITY, 0)
        assertNull(conductor.lastError)
    }

    @Test
    fun anEnginesRefusalIsTheErrorUntilTheZoomWorks() {
        startLinked()
        conductor.apply(zoom, 300)
        crop.answer("scale out of range")
        assertEquals("scale out of range", conductor.lastError)
        clock.runDue()
        assertEquals(1, changes)
        // Asked again at the next beat.
        log.clear()
        clock.advance(2_000)
        assertEquals(listOf("crop 1.33x1.33 in 300"), log)
        crop.answer()
        assertNull(conductor.lastError)
        clock.advance(2_000)
        assertEquals("crop keepAlive", log.last())
        assertEquals(2, changes)
    }

    @Test
    fun onlyTheNewestRequestsAnswerCounts() {
        startLinked()
        conductor.apply(zoom, 300)
        conductor.apply(ZoomSpec(1.5f, 1.5f), 300)
        crop.answer("too late to matter")
        assertNull(conductor.lastError)
        crop.answer("bad scale")
        assertEquals("bad scale", conductor.lastError)
    }

    @Test
    fun aBrokenEngineIsAskedAgainAndNothingEscapes() {
        startLinked()
        crop.broken = true
        conductor.apply(zoom, 0)
        crop.broken = false
        clock.advance(2_000)
        assertEquals(listOf("crop 1.33x1.33 in 0", "crop 1.33x1.33 in 0"), log)
    }

    @Test
    fun aMagnifierThatRefusedGetsAnotherTryEveryFifteenSeconds() {
        magnify.refusal = "The magnifier is not available"
        startUnlinked()
        conductor.apply(zoom, 0)
        assertEquals(NONE_READY, conductor.lastError)
        assertTrue(log.isEmpty())

        clock.advance(2_000)
        assertEquals(listOf("magnify 1.33x1.33 in 0"), log)
        assertEquals(NONE_READY, conductor.lastError)
        // It said no again: let go of it, and leave it alone for a while.
        clock.advance(2_000)
        assertEquals(listOf("magnify 1.33x1.33 in 0", "magnify release"), log)
        clock.advance(12_000)
        assertEquals(2, log.size)

        magnify.refusal = null
        clock.advance(2_000)
        assertEquals("magnify 1.33x1.33 in 0", log.last())
        assertNull(conductor.lastError)
        assertSame(magnify, conductor.active)
        clock.advance(2_000)
        assertEquals("magnify keepAlive", log.last())
    }

    // The helper going away and coming back

    @Test
    fun theMagnifierNeverZoomsOnTopOfADisplayZoomThatNobodyTookOff() {
        // Android stopped its debug bridge and killed the helper with it: no watchdog ran, so the
        // crop is still on the panel, and the ledger still says so.
        zoomedWithCrop()
        linkDown()
        assertEquals(HELPER_STOPPED, conductor.lastError)
        assertNull(conductor.active)
        assertEquals(1, changes)

        clock.advance(HelperHoldOff.STUCK_AFTER_MS - 1)
        assertEquals(HELPER_STOPPED, conductor.lastError)
        clock.advance(1)
        assertEquals(ZOOM_STUCK, conductor.lastError)
        assertEquals(2, changes)

        clock.advance(3_600_000)
        assertTrue(logWithoutBeats().isEmpty())
        assertNull(conductor.active)
        assertEquals(ZOOM_STUCK, conductor.lastError)
        assertEquals(2, changes)
    }

    @Test
    fun aStuckZoomIsStillReportedWhenTheFilmIsOver() {
        zoomedWithCrop()
        linkDown()
        conductor.apply(ZoomSpec.IDENTITY, 0)
        crop.answer("The helper is not running")
        assertEquals("The helper is not running", conductor.lastError)
        // No zoom is wanted and no heart beats, but the home screen is cut off.
        clock.advance(HelperHoldOff.STUCK_AFTER_MS)
        assertEquals(ZOOM_STUCK, conductor.lastError)
        crop.answer("The helper is not running")
        assertEquals(ZOOM_STUCK, conductor.lastError)
        // A new helper starts with a whole picture.
        linkUp()
        crop.answer()
        assertNull(conductor.lastError)
        clock.advance(60_000)
        assertNull(conductor.lastError)
    }

    @Test
    fun aZoomThatMayBeStuckIsNotForgottenByStoppingAndStarting() {
        zoomedWithCrop()
        linkDown()
        conductor.stop()
        log.clear()
        conductor.start()
        conductor.apply(zoom, 300)
        assertTrue(log.isEmpty())
        assertEquals(HELPER_STOPPED, conductor.lastError)
        clock.advance(HelperHoldOff.STUCK_AFTER_MS)
        assertEquals(ZOOM_STUCK, conductor.lastError)
        assertTrue(log.isEmpty())
    }

    @Test
    fun onceTheDisplayIsKnownToBeWholeTheMagnifierTakesOver() {
        zoomedWithCrop()
        linkDown()
        clock.advance(HelperHoldOff.STUCK_AFTER_MS)
        assertEquals(ZOOM_STUCK, conductor.lastError)
        // A script on the computer stopped the helper, took its zoom off and told the app so.
        port.mayHoldZoom = false
        conductor.onHelperLink(false)
        assertSame(magnify, conductor.active)
        assertNull(conductor.lastError)
        assertEquals("magnify 1.33x1.33 in 0", logWithoutBeats().last())
    }

    @Test
    fun aHelperThatReturnsInTimeGetsTheZoomAgainAndTheMagnifierIsNeverUsed() {
        zoomedWithCrop()
        linkDown()
        clock.advance(3_000)
        log.clear()
        linkUp()
        assertEquals(listOf("crop 1.33x1.33 in 300"), log)
        assertNull(conductor.lastError)
        assertSame(crop, conductor.active)
        crop.answer()
        clock.advance(60_000)
        assertFalse(log.any { it.startsWith("magnify") })
    }

    @Test
    fun aHelperThatReturnsLateGetsTheZoomAgainToo() {
        zoomedWithCrop()
        linkDown()
        clock.advance(600_000)
        log.clear()
        linkUp()
        assertEquals(listOf("crop 1.33x1.33 in 300"), log)
        assertNull(conductor.lastError)
        assertSame(crop, conductor.active)
    }

    @Test
    fun whenAHelperTurnsUpTheZoomMovesToItFromTheMagnifier() {
        magnify.isReady = true
        startUnlinked()
        conductor.apply(zoom, 300)
        log.clear()
        linkUp()
        assertEquals(listOf("magnify release", "crop 1.33x1.33 in 0"), log)
    }

    @Test
    fun aHelperThatTurnsUpWhileTheMagnifierIsPreferredIsToldToShowNothing() {
        magnify.isReady = true
        startUnlinked()
        conductor.preferred = "magnify"
        conductor.apply(zoom, 300)
        log.clear()
        linkUp()
        // The magnifier keeps the zoom; whatever the helper may still show is taken off.
        assertEquals(listOf("crop release"), log)
    }

    @Test
    fun aLinkThatComesUpWithNothingZoomedClearsTheHelper() {
        startUnlinked()
        linkUp()
        assertEquals(listOf("crop release"), log)
    }

    @Test
    fun withoutADisplayZoomTheMagnifierCarriesOnWhenTheHelperGoes() {
        magnify.isReady = true
        startLinked()
        conductor.preferred = "magnify"
        conductor.apply(zoom, 300)
        log.clear()
        linkDown()
        assertTrue(log.isEmpty())
        assertNull(conductor.lastError)
        assertSame(magnify, conductor.active)
    }

    @Test
    fun withNothingZoomedALostHelperDoesNotHoldTheMagnifierBack() {
        magnify.isReady = true
        startLinked()
        linkDown()
        assertNull(conductor.lastError)
        conductor.apply(zoom, 300)
        assertEquals(listOf("magnify 1.33x1.33 in 300"), log)
    }

    @Test
    fun aZoomAskedForDuringTheHoldOffWaitsForTheHelper() {
        zoomedWithCrop()
        linkDown()
        conductor.apply(ZoomSpec(1.5f, 1.5f), 300)
        clock.advance(HelperHoldOff.STUCK_AFTER_MS)
        assertTrue(logWithoutBeats().isEmpty())
        log.clear()
        linkUp()
        assertEquals(listOf("crop 1.50x1.50 in 300"), log)
    }

    @Test
    fun aMagnifierZoomIsTakenOffWhenAHelperThatMayStillZoomGoesAway() {
        // The magnifier holds the zoom, but the helper was never seen to take its own off.
        magnify.isReady = true
        startLinked()
        conductor.preferred = "magnify"
        conductor.apply(zoom, 300)
        port.mayHoldZoom = true
        log.clear()
        linkDown()
        assertEquals(listOf("magnify release"), logWithoutBeats())
        assertEquals(HELPER_STOPPED, conductor.lastError)
        clock.advance(60_000)
        assertEquals(listOf("magnify release"), logWithoutBeats())
        assertEquals(ZOOM_STUCK, conductor.lastError)
    }

    @Test
    fun aFailedUnzoomIsAskedAgainWhenTheHelperReturns() {
        startLinked()
        conductor.apply(zoom, 300)
        crop.answer()
        linkDown()
        log.clear()
        conductor.apply(ZoomSpec.IDENTITY, 0)
        crop.answer("The helper is not running")
        assertEquals("The helper is not running", conductor.lastError)
        linkUp()
        crop.answer()
        assertEquals(listOf("crop off in 0", "crop off in 0"), log)
        assertNull(conductor.lastError)
        // Confirmed now: the next zoom needs no release first.
        conductor.apply(zoom, 300)
        assertEquals("crop 1.33x1.33 in 300", log.last())
        assertEquals(3, log.size)
    }

    @Test
    fun anAnswerFromBeforeTheLinkChangedIsIgnored() {
        startLinked()
        conductor.apply(zoom, 300)
        linkDown()
        // The request went down with the link. That is the hold-off's business, not a refusal.
        crop.answer("The helper is not running")
        assertEquals(HELPER_STOPPED, conductor.lastError)
        linkUp()
        assertEquals("crop 1.33x1.33 in 300", log.last())
    }

    // Timers

    @Test
    fun theHeartBeatsEveryTwoSecondsWhileAZoomIsWanted() {
        startLinked()
        conductor.apply(zoom, 300)
        crop.answer()
        log.clear()
        clock.advance(1_999)
        assertTrue(log.isEmpty())
        clock.advance(1)
        assertEquals(listOf("crop keepAlive"), log)
        clock.advance(4_000)
        assertEquals(listOf("crop keepAlive", "crop keepAlive", "crop keepAlive"), log)

        conductor.apply(ZoomSpec.IDENTITY, 0)
        crop.answer()
        log.clear()
        clock.advance(60_000)
        assertTrue(log.isEmpty())
        assertEquals(0, clock.waiting)
    }

    @Test
    fun keepAliveCanAlsoBeCalledFromOutside() {
        conductor.keepAlive()
        startLinked()
        conductor.keepAlive()
        assertTrue(log.isEmpty())
        conductor.apply(zoom, 300)
        crop.answer()
        conductor.keepAlive()
        assertEquals("crop keepAlive", log.last())
    }

    @Test
    fun startLooksForTheHelperAtOnceAndThenEveryFifteenSeconds() {
        conductor.start()
        clock.runDue()
        assertEquals(1, port.connects)
        clock.advance(EngineConductor.RECONNECT_MS - 1)
        assertEquals(1, port.connects)
        clock.advance(1)
        assertEquals(2, port.connects)
        clock.advance(EngineConductor.RECONNECT_MS)
        assertEquals(3, port.connects)
        linkUp()
        clock.advance(120_000)
        assertEquals(3, port.connects)
    }

    @Test
    fun withTheHelperAlreadyLinkedStartDoesNotLookForIt() {
        setLink(true)
        conductor.start()
        clock.advance(120_000)
        assertEquals(0, port.connects)
        // It does make sure the helper shows nothing left over from an earlier run.
        assertEquals(listOf("crop release"), log)
    }

    @Test
    fun afterALossTheHelperIsTriedOnceQuicklyAndThenAtTheUsualPace() {
        startLinked()
        linkDown()
        clock.advance(EngineConductor.RETRY_SOON_MS - 1)
        assertEquals(0, port.connects)
        clock.advance(1)
        assertEquals(1, port.connects)
        clock.advance(EngineConductor.RECONNECT_MS - 1)
        assertEquals(1, port.connects)
        clock.advance(1)
        assertEquals(2, port.connects)
    }

    @Test
    fun aLinkThatKeepsBreakingIsNotTriedQuicklyEveryTime() {
        startLinked()
        linkDown()
        clock.advance(EngineConductor.RETRY_SOON_MS)
        assertEquals(1, port.connects)
        linkUp()
        clock.advance(1_000)
        linkDown()
        clock.advance(EngineConductor.RECONNECT_MS - 1)
        assertEquals(1, port.connects)
        clock.advance(1)
        assertEquals(2, port.connects)
    }

    // Starting and stopping

    @Test
    fun aZoomAskedForBeforeStartIsShownAtStart() {
        conductor.apply(zoom, 300)
        assertTrue(log.isEmpty())
        assertEquals(zoom, conductor.wanted)
        assertEquals(0, clock.waiting)
        setLink(true)
        conductor.start()
        assertEquals(listOf("crop 1.33x1.33 in 300"), log)
    }

    @Test
    fun beforeStartNothingIsActedOn() {
        setLink(true)
        conductor.onHelperLink(true)
        conductor.reviewSoon()
        conductor.keepAlive()
        conductor.preferred = "oversize"
        assertTrue(log.isEmpty())
        assertEquals(0, clock.waiting)
        assertFalse(conductor.isStarted)
    }

    @Test
    fun startingTwiceIsStartingOnce() {
        conductor.start()
        conductor.start()
        clock.runDue()
        assertEquals(1, port.connects)
        clock.advance(EngineConductor.RECONNECT_MS)
        assertEquals(2, port.connects)
    }

    @Test
    fun stopReleasesEveryEngineAndStopsEverything() {
        zoomedWithCrop()
        conductor.stop()
        assertEquals(listOf("crop release", "oversize release", "video release", "magnify release"), log)
        assertEquals(0, clock.waiting)
        assertEquals(ZoomSpec.IDENTITY, conductor.wanted)
        assertNull(conductor.lastError)
        assertFalse(conductor.isStarted)

        clock.advance(120_000)
        conductor.stop()
        conductor.onHelperLink(false)
        assertEquals(4, log.size)
        assertEquals(0, changes)
        assertEquals(0, port.connects)
    }

    @Test
    fun stoppingWhileTheHelperIsAwayStopsLookingForIt() {
        startUnlinked()
        conductor.apply(zoom, 300)
        val before = port.connects
        conductor.stop()
        clock.advance(120_000)
        assertEquals(before, port.connects)
        assertEquals(0, clock.waiting)
    }

    @Test
    fun anAnswerThatArrivesAfterStopIsIgnored() {
        startLinked()
        conductor.apply(zoom, 300)
        conductor.stop()
        crop.answer("too late")
        assertNull(conductor.lastError)
        clock.runDue()
        assertEquals(0, changes)
    }

    @Test
    fun itCanBeStartedAgainAfterStop() {
        zoomedWithCrop()
        conductor.stop()
        log.clear()
        // Nothing is left of the old zoom.
        conductor.start()
        clock.runDue()
        assertEquals(listOf("crop release"), log)
        conductor.apply(zoom, 300)
        assertEquals("crop 1.33x1.33 in 300", log.last())
        clock.advance(2_000)
        assertEquals("crop keepAlive", log.last())
    }

    // Telling the service

    @Test
    fun onChangeComesAMomentLaterAndOnceForARoundOfChanges() {
        // A magnifier that accepted its next try would be news of its own.
        magnify.refusal = "refused"
        startUnlinked()
        conductor.apply(zoom, 0)
        conductor.apply(ZoomSpec.IDENTITY, 0)
        conductor.apply(zoom, 0)
        assertEquals(0, changes)
        clock.runDue()
        assertEquals(1, changes)
        // Nothing new: nothing said.
        conductor.apply(zoom, 0)
        clock.advance(10_000)
        assertEquals(1, changes)
    }

    @Test
    fun onChangeIsCalledWhenAnEngineBecomesReady() {
        startUnlinked()
        linkUp()
        assertEquals(1, changes)
        assertSame(crop, conductor.active)
        linkDown()
        assertEquals(2, changes)
        assertNull(conductor.active)
    }

    @Test
    fun theListenerMayAskForAZoomRightAway() {
        magnify.isReady = true
        startUnlinked()
        onChange = { conductor.apply(if (conductor.active == null) ZoomSpec.IDENTITY else zoom, 0) }
        linkUp()
        assertEquals(listOf("crop release", "crop 1.33x1.33 in 0"), log)
        crop.answer()
        assertNull(conductor.lastError)
    }

    private companion object {
        const val NONE_READY = "No zoom method is ready"
        const val HELPER_STOPPED = "The helper stopped"
        const val ZOOM_STUCK = "The picture may be stuck enlarged"
    }
}
