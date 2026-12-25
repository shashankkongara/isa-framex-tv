package com.isa.framextv.engine

import com.isa.framextv.core.ZoomSpec
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The magnifier engine, run against a stand-in for Android's magnifier and a made-up clock. */
class MagnificationEngineTest {

    /** Behaves like the system's magnifier as far as the engine can tell, and writes down what it was asked. */
    private class FakeMagnifier : Magnifier {
        override var isThere = true
        override var scale = 1f
        override var centerX = 960f
        override var centerY = 540f

        var size = Magnifier.Size(1920, 1080)

        /** The system turns every request down: nothing changes, and it says so. */
        var refuses = false

        /** The system will not switch the magnifier off. */
        var staysOn = false

        /** The service is not connected: asking throws. */
        var broken = false

        /** When set, the system keeps the centre here whatever is asked for. */
        var keepsCenterAt: Pair<Float, Float>? = null

        val calls = ArrayList<String>()
        private var listener: ((Float, Float, Float) -> Unit)? = null

        override fun show(view: MagnifierMath.View, animate: Boolean): Boolean {
            calls.add(
                String.format(
                    Locale.US, "show %.2f at %.0f,%.0f %s",
                    view.scale, view.centerX, view.centerY, if (animate) "glide" else "jump",
                ),
            )
            if (broken) throw IllegalStateException("the service is not connected")
            if (refuses) return false
            return change(view.scale, keepsCenterAt?.first ?: view.centerX, keepsCenterAt?.second ?: view.centerY)
        }

        override fun switchOff(animate: Boolean): Boolean {
            calls.add(if (animate) "off glide" else "off jump")
            if (staysOn) return false
            change(1f, centerX, centerY)
            return true
        }

        override fun watch(onChange: (scale: Float, centerX: Float, centerY: Float) -> Unit) {
            calls.add("watch")
            listener = onChange
        }

        override fun unwatch() {
            calls.add("unwatch")
            listener = null
        }

        override fun displaySize(): Magnifier.Size = size

        /** The system changes the magnifier by itself and tells its listeners, as when the app in front changes. */
        fun systemSets(newScale: Float) {
            change(newScale, centerX, centerY)
        }

        /** The same, without a word to anyone. */
        fun systemSetsQuietly(newScale: Float) {
            scale = newScale
        }

        /** Like the system: a change is reported to listeners whoever asked for it, and "no change" is answered with false. */
        private fun change(newScale: Float, x: Float, y: Float): Boolean {
            val changed = newScale != scale || x != centerX || y != centerY
            scale = newScale
            centerX = x
            centerY = y
            if (changed) listener?.invoke(scale, centerX, centerY)
            return changed
        }
    }

    private val clock = FakeScheduler()
    private val magnifier = FakeMagnifier()
    private val engine = MagnificationEngine(magnifier, clock) { REFUSED }
    private val zoom = ZoomSpec(1.3444f, 1.3444f)

    private var readyChanges = 0

    /** Collects what the engine says when it is done; "accepted" stands for null. */
    private val done = ArrayList<String>()
    private val onDone: (String?) -> Unit = { done.add(it ?: "accepted") }

    private fun shows(): Int = magnifier.calls.count { it.startsWith("show") }

    @Before
    fun listen() {
        engine.onReadyChanged = { readyChanges++ }
    }

    // Asking for a zoom

    @Test
    fun aZoomSwitchesTheMagnifierOnAndIsAnsweredAtOnce() {
        engine.apply(zoom, 300, onDone)
        assertEquals(listOf("accepted"), done)
        assertEquals(listOf("watch", "show 1.34 at 960,540 glide"), magnifier.calls)
        assertEquals(ZoomSpec(1.3444f, 1.3444f, 0.5f, 0.5f), engine.current)
        assertTrue(engine.isReady)
        // Its own change coming back through the listener is not taken for the system's.
        assertEquals(0, clock.waiting)
    }

    @Test
    fun shortGlidesAreShownAsAJump() {
        engine.apply(zoom, 149)
        engine.apply(ZoomSpec(1.5f, 1.5f), 150)
        assertEquals(listOf("watch", "show 1.34 at 960,540 jump", "show 1.50 at 960,540 glide"), magnifier.calls)
    }

    @Test
    fun aStretchGetsTheLargerScaleBothWays() {
        engine.apply(ZoomSpec(1f, 1.5f), 0)
        assertEquals("show 1.50 at 960,540 jump", magnifier.calls.last())
        assertEquals(ZoomSpec(1.5f, 1.5f, 0.5f, 0.5f), engine.current)
        assertFalse(engine.canStretch)
    }

    @Test
    fun theCentreIsCountedInPixelsOfTheWholeDisplay() {
        magnifier.size = Magnifier.Size(3840, 2160)
        engine.apply(ZoomSpec(2f, 2f, 0.3f, 0.6f), 0)
        assertEquals("show 2.00 at 1152,1296 jump", magnifier.calls.last())
    }

    @Test
    fun theSameZoomAgainIsFine() {
        engine.apply(zoom, 300)
        // The system answers "nothing changed", which is also what it says when it refuses.
        engine.apply(zoom, 300, onDone)
        assertEquals(listOf("accepted"), done)
        assertTrue(engine.isReady)
        assertEquals(zoom, engine.current)
    }

    // Taking it off

    @Test
    fun noZoomWhenNothingIsOnTouchesNothing() {
        engine.apply(ZoomSpec.IDENTITY, 300, onDone)
        assertEquals(listOf("accepted"), done)
        // A magnification somebody else switched on is not this engine's to take off.
        assertTrue(magnifier.calls.isEmpty())
    }

    @Test
    fun takingTheZoomOffResetsTheMagnifier() {
        engine.apply(zoom, 300)
        engine.apply(ZoomSpec.IDENTITY, 300, onDone)
        assertEquals("off glide", magnifier.calls.last())
        assertEquals(listOf("accepted"), done)
        assertEquals(ZoomSpec.IDENTITY, engine.current)
        assertEquals(1f, magnifier.scale, 0f)
        // Once it is off there is nothing more to switch off.
        val calls = magnifier.calls.size
        engine.apply(ZoomSpec.IDENTITY, 0)
        assertEquals(calls, magnifier.calls.size)
        assertEquals(0, clock.waiting)
    }

    @Test
    fun aMagnifierThatWillNotSwitchOffIsReportedAndStillCleanedUpLater() {
        engine.apply(zoom, 300)
        magnifier.staysOn = true
        engine.apply(ZoomSpec.IDENTITY, 0, onDone)
        assertEquals(listOf(REFUSED), done)
        assertFalse(engine.isReady)
        magnifier.staysOn = false
        engine.release()
        assertEquals(1f, magnifier.scale, 0f)
    }

    // Being turned down, and getting over it

    @Test
    fun aRequestTheSystemTurnsDownIsReported() {
        magnifier.refuses = true
        engine.apply(zoom, 300, onDone)
        assertEquals(listOf(REFUSED), done)
        assertFalse(engine.isReady)
        assertEquals(1, readyChanges)
        assertEquals(ZoomSpec.IDENTITY, engine.current)
    }

    @Test
    fun aLaterRequestThatWorksMakesItReadyAgain() {
        magnifier.refuses = true
        engine.apply(zoom, 300, onDone)
        magnifier.refuses = false
        engine.apply(zoom, 300, onDone)
        assertEquals(listOf(REFUSED, "accepted"), done)
        assertTrue(engine.isReady)
        assertEquals(2, readyChanges)
        assertEquals(zoom, engine.current)
    }

    @Test
    fun readinessIsOnlyReportedWhenItChanges() {
        engine.apply(zoom, 300)
        engine.apply(ZoomSpec(1.5f, 1.5f), 300)
        engine.apply(ZoomSpec.IDENTITY, 300)
        assertEquals(0, readyChanges)
    }

    @Test
    fun withoutAMagnifierNothingIsReady() {
        magnifier.isThere = false
        assertFalse(engine.isReady)
        engine.apply(zoom, 0, onDone)
        assertEquals(listOf(REFUSED), done)
        assertTrue(magnifier.calls.isEmpty())
    }

    @Test
    fun aMagnifierThatThrowsIsARefusalNotACrash() {
        magnifier.broken = true
        engine.apply(zoom, 0, onDone)
        assertEquals(listOf(REFUSED), done)
        assertFalse(engine.isReady)
        engine.keepAlive()
        engine.release()
    }

    @Test
    fun aCallerThatThrowsDoesNotBreakTheEngine() {
        engine.apply(zoom, 0) { throw IllegalStateException("the caller's own trouble") }
        assertEquals(zoom, engine.current)
        assertTrue(engine.isReady)
    }

    @Test
    fun whenTheSystemKeepsTheCentreElsewhereThatIsTakenAsItIs() {
        // The system will not show beyond the area it magnifies, so it moves the centre in.
        magnifier.keepsCenterAt = 520f to 540f
        engine.apply(ZoomSpec(2f, 2f, 0.25f, 0.5f), 0, onDone)
        assertEquals(listOf("accepted"), done)
        // Tried once more a moment later, found to be as near as it gets, and then left alone.
        clock.advance(MagnificationEngine.REAPPLY_AFTER_MS)
        assertEquals(listOf("watch", "show 2.00 at 480,540 jump", "show 2.00 at 480,540 glide"), magnifier.calls)
        repeat(10) {
            clock.advance(2_000)
            engine.keepAlive()
        }
        assertEquals(2, shows())
        assertTrue(engine.isReady)
        assertEquals(520f / 1920f, engine.current.cx, 0.0001f)
        assertEquals(2f, engine.current.sx, 0f)
    }

    // The system undoing the zoom

    @Test
    fun aZoomTheSystemUndidIsPutBackAMomentLater() {
        engine.apply(zoom, 0)
        magnifier.systemSets(1f)
        clock.advance(MagnificationEngine.REAPPLY_AFTER_MS - 1)
        assertEquals(1, shows())
        clock.advance(1)
        assertEquals("show 1.34 at 960,540 glide", magnifier.calls.last())
        assertEquals(1.3444f, magnifier.scale, 0f)
        assertEquals(zoom, engine.current)
    }

    @Test
    fun thePutBackWaitsUntilTheSystemHasStoppedChangingThings() {
        engine.apply(zoom, 0)
        magnifier.systemSets(1f)
        clock.advance(300)
        magnifier.systemSets(1.1f)
        clock.advance(MagnificationEngine.REAPPLY_AFTER_MS - 1)
        assertEquals(1, shows())
        clock.advance(1)
        assertEquals(2, shows())
    }

    @Test
    fun aZoomThatKeepsBeingUndoneIsNotPutBackForEver() {
        engine.apply(zoom, 0)
        repeat(3) {
            magnifier.systemSets(1f)
            clock.advance(MagnificationEngine.REAPPLY_AFTER_MS)
        }
        assertEquals(4, shows())
        // The fourth time within ten seconds it is left off.
        magnifier.systemSets(1f)
        clock.advance(MagnificationEngine.REAPPLY_AFTER_MS)
        clock.advance(2_000)
        engine.keepAlive()
        clock.advance(MagnificationEngine.REAPPLY_AFTER_MS)
        assertEquals(4, shows())
        // The heartbeat keeps looking, and once the ten seconds are over it is put back again.
        clock.advance(10_000)
        engine.keepAlive()
        clock.advance(MagnificationEngine.REAPPLY_AFTER_MS)
        assertEquals(5, shows())
        assertEquals(1.3444f, magnifier.scale, 0f)
        assertTrue(engine.isReady)
    }

    @Test
    fun keepAliveNoticesAZoomTakenOffWithoutAWord() {
        engine.apply(zoom, 0)
        magnifier.systemSetsQuietly(1f)
        engine.keepAlive()
        assertEquals(1, shows())
        clock.advance(MagnificationEngine.REAPPLY_AFTER_MS)
        assertEquals("show 1.34 at 960,540 glide", magnifier.calls.last())
    }

    @Test
    fun keepAliveLeavesAZoomThatIsInPlaceAlone() {
        engine.keepAlive()
        engine.apply(zoom, 0)
        repeat(5) {
            clock.advance(2_000)
            engine.keepAlive()
        }
        assertEquals(1, shows())
        assertEquals(0, clock.waiting)
    }

    @Test
    fun thePutBackUsesTheDisplayAsItIsThen() {
        engine.apply(zoom, 0)
        // A change of resolution is one of the reasons the system undoes a zoom.
        magnifier.size = Magnifier.Size(3840, 2160)
        magnifier.systemSets(1f)
        clock.advance(MagnificationEngine.REAPPLY_AFTER_MS)
        assertEquals("show 1.34 at 1920,1080 glide", magnifier.calls.last())
    }

    @Test
    fun aPutBackTheSystemTurnsDownMakesTheEngineNotReady() {
        engine.apply(zoom, 0)
        magnifier.refuses = true
        magnifier.systemSets(1f)
        clock.advance(MagnificationEngine.REAPPLY_AFTER_MS)
        assertFalse(engine.isReady)
        assertEquals(1, readyChanges)
        assertEquals(ZoomSpec.IDENTITY, engine.current)
        // It no longer tries by itself: the manager decides what happens next.
        val calls = magnifier.calls.size
        clock.advance(2_000)
        engine.keepAlive()
        clock.advance(10_000)
        assertEquals(calls, magnifier.calls.size)
    }

    @Test
    fun aNewRequestCancelsAPutBackThatWasWaiting() {
        engine.apply(zoom, 0)
        magnifier.systemSets(1f)
        engine.apply(ZoomSpec.IDENTITY, 0)
        clock.advance(10_000)
        assertEquals(listOf("watch", "show 1.34 at 960,540 jump", "off jump"), magnifier.calls)
    }

    @Test
    fun withNoZoomWantedTheSystemsChangesAreLeftAlone() {
        engine.apply(zoom, 0)
        engine.apply(ZoomSpec.IDENTITY, 0)
        magnifier.systemSets(2f)
        clock.advance(10_000)
        engine.keepAlive()
        clock.advance(10_000)
        assertEquals(1, shows())
    }

    // Letting go

    @Test
    fun releaseSwitchesOffAtOnceAndStopsListening() {
        engine.apply(zoom, 300)
        magnifier.systemSets(1f)
        engine.release()
        assertEquals(listOf("watch", "show 1.34 at 960,540 glide", "off jump", "unwatch"), magnifier.calls)
        assertEquals(ZoomSpec.IDENTITY, engine.current)
        assertEquals(0, clock.waiting)
        clock.advance(10_000)
        assertEquals(1, shows())
    }

    @Test
    fun releaseWithNothingOnTouchesNothing() {
        engine.release()
        assertTrue(magnifier.calls.isEmpty())
    }

    @Test
    fun afterReleaseTheEngineCanBeUsedAgain() {
        engine.apply(zoom, 0)
        engine.release()
        engine.apply(zoom, 0, onDone)
        assertEquals(listOf("accepted"), done)
        assertEquals(listOf("watch", "show 1.34 at 960,540 jump", "off jump", "unwatch", "watch", "show 1.34 at 960,540 jump"), magnifier.calls)
    }

    @Test
    fun whatItIs() {
        assertEquals(EngineId.MAGNIFY, engine.id)
        assertFalse(engine.canStretch)
        assertFalse(engine.screenshotsStayWhole)
    }

    private companion object {
        const val REFUSED = "The magnifier is not available"
    }
}
