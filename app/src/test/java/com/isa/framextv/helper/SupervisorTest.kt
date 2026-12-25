package com.isa.framextv.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SupervisorTest {

    private val second = 1_000L

    @Test
    fun waitsLongerEachTimeThenGivesUp() {
        val policy = RestartPolicy()
        assertEquals(1_000L, policy.afterFailure(0))
        assertEquals(2_000L, policy.afterFailure(2 * second))
        assertEquals(5_000L, policy.afterFailure(5 * second))
        assertEquals(5_000L, policy.afterFailure(11 * second))
        // The fifth failure inside one minute.
        assertNull(policy.afterFailure(17 * second))
    }

    @Test
    fun aWorkerThatDiesNowAndThenIsAlwaysStartedAgain() {
        val policy = RestartPolicy()
        for (hour in 0L..50L) assertEquals(1_000L, policy.afterFailure(hour * 3_600 * second))
    }

    @Test
    fun onlyFailuresOfTheLastMinuteCount() {
        val policy = RestartPolicy()
        assertEquals(1_000L, policy.afterFailure(0))
        assertEquals(2_000L, policy.afterFailure(10 * second))
        assertEquals(5_000L, policy.afterFailure(20 * second))
        assertEquals(5_000L, policy.afterFailure(30 * second))
        // The first failure is a minute old by now and no longer counts: four in the last minute.
        assertEquals(5_000L, policy.afterFailure(60 * second))
        // Five in the last minute.
        assertNull(policy.afterFailure(62 * second))
    }

    @Test
    fun fourFailuresAMinuteGoOnForEver() {
        val policy = RestartPolicy()
        var now = 0L
        repeat(200) {
            assertTrue(policy.afterFailure(now) != null)
            now += 15 * second
        }
    }

    @Test
    fun rulesCanBeChanged() {
        val policy = RestartPolicy(delaysMs = listOf(10L), maxFailures = 2, windowMs = 100L)
        assertEquals(10L, policy.afterFailure(0))
        assertNull(policy.afterFailure(50))
        assertEquals(10L, RestartPolicy(listOf(10L), 2, 100L).afterFailure(1_000))
    }

    @Test
    fun whichEndingsAreOnPurpose() {
        // QUIT, the app's APK gone, a newer helper: the supervisor stops too.
        for (code in listOf(Exit.OK, Exit.APK_GONE, Exit.REPLACED)) assertTrue("$code", Exit.isOnPurpose(code))
        // Everything else is a worker that should be running: start it again.
        for (code in listOf(Exit.ERROR, Exit.PORT_BUSY, Exit.ORPHANED, Exit.GAVE_UP, 128 + 9, 128 + 11, 255)) {
            assertFalse("$code", Exit.isOnPurpose(code))
        }
    }

    @Test
    fun exitCodesAreAllDifferent() {
        val codes = listOf(Exit.OK, Exit.ERROR, Exit.PORT_BUSY, Exit.APK_GONE, Exit.REPLACED, Exit.ORPHANED, Exit.GAVE_UP)
        assertEquals(codes.size, codes.toSet().size)
        // Codes above 128 are how the system reports a process killed by a signal.
        assertTrue(codes.all { it in 0..127 })
    }

    @Test
    fun exitCodesInWords() {
        assertEquals("asked to stop", Exit.describe(Exit.OK))
        assertEquals("port taken", Exit.describe(Exit.PORT_BUSY))
        assertEquals("app updated or removed", Exit.describe(Exit.APK_GONE))
        assertEquals("another helper took over", Exit.describe(Exit.REPLACED))
        assertEquals("supervisor gone", Exit.describe(Exit.ORPHANED))
        assertEquals("gave up", Exit.describe(Exit.GAVE_UP))
        assertEquals("killed by signal 9", Exit.describe(137))
        assertEquals("error 1", Exit.describe(Exit.ERROR))
        assertEquals("error 77", Exit.describe(77))
    }

    @Test
    fun apkGone() {
        val apk = File.createTempFile("framex", ".apk")
        try {
            assertFalse(Apk.isGone(apk.path))
            assertTrue(apk.delete())
            assertTrue(Apk.isGone(apk.path))
        } finally {
            apk.delete()
        }
        // A helper started without an APK on its class path cannot tell, so it stays.
        assertFalse(Apk.isGone(null))
    }
}

/** The supervisor's loop, with workers that end the way the test says. */
class WorkerCareTest {

    private var resets = 0
    private var apkGone = false
    private var pauses = 0

    /** Runs workers that end with [ends], in that order. [onPause] says whether the supervisor may go on after a pause. */
    private fun run(vararg ends: Int?, onPause: () -> Boolean = { true }): Int {
        val left = ArrayDeque(ends.toList())
        return WorkerCare(
            apkIsGone = { apkGone },
            runWorker = { left.removeFirst() },
            takeZoomOff = { resets++ },
            nowMs = { 0L },
            pause = {
                pauses++
                onPause()
            },
        ).run()
    }

    @Test
    fun anAppThatGoesAwayAfterACrashLeavesNoZoomBehind() {
        val code = run(137, onPause = {
            apkGone = true
            true
        })
        assertEquals(Exit.APK_GONE, code)
        assertEquals(1, resets)
    }

    @Test
    fun aSupervisorToldToStopAfterACrashLeavesNoZoomBehind() {
        assertEquals(Exit.ERROR, run(137, onPause = { false }))
        assertEquals(1, resets)
    }

    @Test
    fun givingUpTakesTheZoomOffToo() {
        assertEquals(Exit.GAVE_UP, run(137, 137, 137, 137, 137))
        assertEquals(1, resets)
        assertEquals(4, pauses)
    }

    @Test
    fun aWorkerThatNeverTouchedTheDisplayLeavesNothingToTakeOff() {
        assertEquals(Exit.GAVE_UP, run(Exit.PORT_BUSY, null, Exit.PORT_BUSY, null, Exit.PORT_BUSY))
        assertEquals(0, resets)
    }

    @Test
    fun aWorkerThatStopsOnPurposeHasPutTheDisplayRightItself() {
        assertEquals(Exit.OK, run(Exit.OK))
        // Also when an earlier one crashed. After REPLACED the display belongs to the new helper.
        assertEquals(Exit.REPLACED, run(137, Exit.REPLACED))
        assertEquals(0, resets)
    }

    @Test
    fun withTheAppGoneFromTheStartNothingIsRun() {
        apkGone = true
        assertEquals(Exit.APK_GONE, run())
        assertEquals(0, resets)
    }
}
