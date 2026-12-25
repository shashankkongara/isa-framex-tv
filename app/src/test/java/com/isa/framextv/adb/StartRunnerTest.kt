package com.isa.framextv.adb

import com.isa.framextv.adb.AdbStarter.Progress
import com.isa.framextv.adb.AdbStarter.Step
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Who hears what, and when a start may begin: the bookkeeping around the steps. The steps
 * themselves are real ([StartFlow] against [FakeDevice] and [FakeAdbd]); the main thread is a
 * queue the test works off, so every order of events can be set up on purpose.
 */
class StartRunnerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val open = ArrayList<AutoCloseable>()

    @After
    fun closeEverything() {
        open.forEach { it.close() }
    }

    /** Everything around the runner: a device, a port for the bridge, a clock and a main thread. */
    private inner class World(
        val device: FakeDevice = FakeDevice(sdk = 29),
        private val bridgePort: Int = FakeAdbd.closedPort(),
    ) : StartRunner.Env {
        @Volatile
        var clock = 1_000_000L

        @Volatile
        var linked = false
        val main = LinkedBlockingQueue<() -> Unit>()
        val log = CopyOnWriteArrayList<String>()
        val flows = AtomicInteger()
        private val keyFile = File(folder.root, "adbkey").also { it.writeBytes(TestKeys.app.pkcs8()) }

        override fun now() = clock

        override fun onMain(task: () -> Unit) {
            main.add(task)
        }

        /** What waits for its time to come; the test decides when that is. */
        val laterTasks = CopyOnWriteArrayList<() -> Unit>()

        override fun later(ms: Long, task: () -> Unit) {
            laterTasks.add(task)
        }

        override fun inBackground(task: () -> Unit) {
            Thread(task, "start").start()
        }

        override fun helperLinked() = linked

        override fun paired() = device.paired

        override fun newFlow(mayAsk: () -> Boolean, onPhase: (StartFlow.Phase) -> Unit): StartFlow {
            flows.incrementAndGet()
            val timing = AdbConnection.Timing(connectMs = 1_000, replyMs = 3_000, allowMs = 3_000)
            return StartFlow(device, AdbKeyStore(keyFile), mayAsk, onPhase, bridgePort, timing)
        }

        override fun words(phase: StartFlow.Phase) = "at ${phase.name}"

        override fun words(outcome: StartFlow.Outcome) = "ended ${outcome.name}"

        override fun log(message: String) {
            log.add(message)
        }

        /** Plays the main thread until [done] holds. */
        fun workUntil(done: () -> Boolean) {
            while (!done()) {
                val task = main.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("nothing more is happening")
                task()
            }
        }

        /** Plays the main thread until nothing is left to do and nothing is running. */
        fun workToTheEnd(runner: StartRunner) {
            workUntil { !runner.isRunning && main.isEmpty() }
        }
    }

    /** Somebody watching a start. */
    private class Viewer {
        val heard = CopyOnWriteArrayList<Progress>()
        val steps: List<Step> get() = heard.map { it.step }
        val over: Boolean get() = heard.lastOrNull()?.step.let { it == Step.DONE || it == Step.FAILED }
        val listener: (Progress) -> Unit = { heard.add(it) }
    }

    private fun bridge(knowsApp: Boolean = true): FakeAdbd {
        val fake = FakeAdbd()
        if (knowsApp) fake.allowed.add(TestKeys.stored(TestKeys.app))
        fake.shell = FakeAdbd.QUIET_SHELL
        open.add(fake)
        return fake
    }

    @Test
    fun aStartTellsEveryStepAndEndsWithDone() {
        val fake = bridge()
        val world = World(bridgePort = fake.port)
        val runner = StartRunner(world)
        val viewer = Viewer()
        runner.start(viewer.listener)
        assertTrue(runner.isRunning)
        assertTrue(runner.viewerPresent)
        world.workToTheEnd(runner)
        assertEquals(
            listOf(
                Progress(Step.CONNECTING, "at CONNECTING"),
                Progress(Step.STARTING, "at STARTING"),
                Progress(Step.DONE, "ended DONE"),
            ),
            viewer.heard.toList(),
        )
        assertFalse(runner.isRunning)
        assertFalse(runner.viewerPresent)
        assertNull(runner.lastFailure)
        assertTrue(world.device.paired)
    }

    @Test
    fun aStartThatFailsEndsWithFailedAndIsRemembered() {
        val world = World()
        val runner = StartRunner(world)
        val viewer = Viewer()
        runner.start(viewer.listener)
        world.workToTheEnd(runner)
        assertEquals(listOf(Step.CONNECTING, Step.FAILED), viewer.steps)
        assertEquals("ended NO_BRIDGE", viewer.heard.last().message)
        assertEquals("ended NO_BRIDGE", runner.lastFailure)

        // The next one that works wipes the slate.
        world.device.helperUp = true
        runner.start(Viewer().listener)
        world.workToTheEnd(runner)
        assertNull(runner.lastFailure)
    }

    @Test
    fun nothingIsHeardBeforeTheMainThreadGetsToIt() {
        val world = World(FakeDevice().apply { helperUp = true; paired = true })
        val runner = StartRunner(world)
        val viewer = Viewer()
        runner.start(viewer.listener)
        world.device.reached.await(5, TimeUnit.SECONDS)
        assertTrue(viewer.heard.isEmpty())
        world.workToTheEnd(runner)
        assertEquals(listOf(Step.CONNECTING, Step.DONE), viewer.steps)
    }

    @Test
    fun aSecondStartOnlyJoinsTheOneInProgress() {
        val hold = CountDownLatch(1)
        val world = World(FakeDevice().apply { this.hold = hold; helperUp = true; paired = true })
        val runner = StartRunner(world)
        val first = Viewer()
        val second = Viewer()
        runner.start(first.listener)
        world.workUntil { first.steps == listOf(Step.CONNECTING) }

        runner.start(second.listener)
        // The latecomer hears where things stand, and the first is not told the same thing twice.
        world.workUntil { second.steps == listOf(Step.CONNECTING) }
        assertEquals(listOf(Step.CONNECTING), first.steps)

        hold.countDown()
        world.workToTheEnd(runner)
        assertEquals(listOf(Step.CONNECTING, Step.DONE), first.steps)
        assertEquals(listOf(Step.CONNECTING, Step.DONE), second.steps)
        assertEquals(1, world.flows.get())
    }

    @Test
    fun aLatecomerIsNotToldTheSameStepTwice() {
        val hold = CountDownLatch(1)
        val world = World(FakeDevice().apply { this.hold = hold; helperUp = true; paired = true })
        val runner = StartRunner(world)
        val first = Viewer()
        val second = Viewer()
        runner.start(first.listener)
        world.device.reached.await(5, TimeUnit.SECONDS)
        // The first step is still waiting for the main thread when the second viewer joins.
        runner.start(second.listener)
        world.workUntil { world.main.isEmpty() }
        assertEquals(listOf(Step.CONNECTING), first.steps)
        assertEquals(listOf(Step.CONNECTING), second.steps)
        hold.countDown()
        world.workToTheEnd(runner)
        assertEquals(listOf(Step.CONNECTING, Step.DONE), second.steps)
    }

    @Test
    fun whoJoinsAfterTheLastStepWasSentStillHearsTheEnd() {
        val world = World(FakeDevice().apply { helperUp = true; paired = true })
        val runner = StartRunner(world)
        val first = Viewer()
        val second = Viewer()
        runner.start(first.listener)
        // Let the start run to its end in the background, with the news still queued for the main thread.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (world.main.size < 2 && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue(runner.isRunning)
        runner.start(second.listener)
        world.workToTheEnd(runner)
        assertEquals(listOf(Step.CONNECTING, Step.DONE), first.steps)
        assertEquals(listOf(Step.CONNECTING, Step.DONE), second.steps)
        assertEquals(1, world.flows.get())
    }

    @Test
    fun aListenerMayStartAgainFromItsLastCallback() {
        val world = World()
        val runner = StartRunner(world)
        val second = Viewer()
        var again = 0
        runner.start { progress ->
            if (progress.step == Step.FAILED && again++ == 0) {
                assertFalse("the old start must be out of the way by now", runner.isRunning)
                world.device.helperUp = true
                runner.start(second.listener)
            }
        }
        world.workUntil { second.over }
        assertEquals(listOf(Step.CONNECTING, Step.DONE), second.steps)
        assertEquals(2, world.flows.get())
        assertEquals(1, again)
    }

    @Test
    fun aListenerThatThrowsDoesNotKeepTheNewsFromTheOthers() {
        val world = World(FakeDevice().apply { helperUp = true; paired = true })
        val runner = StartRunner(world)
        val viewer = Viewer()
        runner.start { throw IllegalStateException("listener trouble") }
        runner.start(viewer.listener)
        world.workToTheEnd(runner)
        assertEquals(listOf(Step.CONNECTING, Step.DONE), viewer.steps)
        assertTrue(world.log.any { it.contains("listener trouble") })
    }

    @Test
    fun ensureDoesNothingBeforeAndroidKnowsTheKey() {
        val world = World(FakeDevice().apply { helperUp = true })
        val runner = StartRunner(world)
        runner.ensure("test", null)
        assertFalse(runner.isRunning)
        assertEquals(0, world.flows.get())

        world.device.paired = true
        runner.ensure("test", null)
        assertTrue(runner.isRunning)
        assertFalse("nobody is watching, so Android must not ask anybody", runner.viewerPresent)
        world.workToTheEnd(runner)
        assertEquals(1, world.flows.get())
        assertTrue(world.log.first().contains("(test)"))
    }

    @Test
    fun ensureDoesNothingWhileTheHelperAnswers() {
        val world = World(FakeDevice().apply { paired = true })
        world.linked = true
        val runner = StartRunner(world)
        runner.ensure("test", null)
        assertFalse(runner.isRunning)
        assertEquals(0, world.flows.get())
    }

    @Test
    fun ensureDoesNothingWhileAStartIsInProgress() {
        val hold = CountDownLatch(1)
        val world = World(FakeDevice().apply { this.hold = hold; helperUp = true; paired = true })
        val runner = StartRunner(world)
        val viewer = Viewer()
        runner.start(viewer.listener)
        runner.ensure("test", null)
        assertTrue("the viewer of the start in progress still counts", runner.viewerPresent)
        hold.countDown()
        world.workToTheEnd(runner)
        assertEquals(1, world.flows.get())
    }

    @Test
    fun ensureWaitsLongerAfterEveryFailure() {
        val world = World(FakeDevice(sdk = 29).apply { paired = true })
        val runner = StartRunner(world)
        val second = 1_000L
        val waits = listOf(30, 60, 120, 240, 480, 600, 600).map { it * second }
        runner.ensure("first", null)
        world.workToTheEnd(runner)
        assertEquals(1, world.flows.get())
        for ((index, wait) in waits.withIndex()) {
            world.clock += wait - 1
            runner.ensure("too soon", null)
            assertFalse("a try $wait ms after failure ${index + 1} came a moment too soon", runner.isRunning)
            world.clock += 1
            runner.ensure("in time", null)
            assertTrue(runner.isRunning)
            world.workToTheEnd(runner)
            assertEquals(index + 2, world.flows.get())
        }
        assertEquals("ended NO_BRIDGE", runner.lastFailure)
    }

    @Test
    fun aStartSomebodyAskedForIsNeverPutOff() {
        val world = World(FakeDevice(sdk = 29).apply { paired = true })
        val runner = StartRunner(world)
        repeat(3) {
            val viewer = Viewer()
            runner.start(viewer.listener)
            world.workToTheEnd(runner)
            assertEquals(listOf(Step.CONNECTING, Step.FAILED), viewer.steps)
        }
        assertEquals(3, world.flows.get())
        // The failures count all the same for the tries nobody asked for.
        runner.ensure("too soon", null)
        assertFalse(runner.isRunning)
    }

    @Test
    fun aSuccessLetsEnsureTryAgainAfterTheShortWait() {
        val world = World(FakeDevice(sdk = 29).apply { paired = true })
        val runner = StartRunner(world)
        repeat(3) {
            runner.start(Viewer().listener)
            world.workToTheEnd(runner)
        }
        world.device.helperUp = true
        runner.start(Viewer().listener)
        world.workToTheEnd(runner)
        world.clock += 29_999
        runner.ensure("too soon", null)
        assertFalse(runner.isRunning)
        world.clock += 1
        runner.ensure("in time", null)
        assertTrue(runner.isRunning)
        world.workToTheEnd(runner)
    }

    @Test
    fun withNobodyWatchingAnUnknownKeyIsNotShownToAndroid() {
        val fake = bridge(knowsApp = false)
        val world = World(FakeDevice().apply { paired = true }, fake.port)
        val runner = StartRunner(world)
        runner.ensure("test", null)
        world.workToTheEnd(runner)
        assertEquals("ended KEY_REFUSED", runner.lastFailure)
        assertFalse(world.device.paired)
        assertFalse(fake.events.any { it.startsWith("public key") })
        // And with that, nothing more is tried until somebody starts it by hand.
        world.clock += 3_600_000
        runner.ensure("later", null)
        assertFalse(runner.isRunning)
    }

    @Test
    fun aViewerWhoJoinsAQuietStartCanBeAskedByAndroid() {
        val fake = bridge(knowsApp = false)
        fake.viewer = { 50L }
        val hold = CountDownLatch(1)
        val world = World(FakeDevice().apply { this.hold = hold; paired = true }, fake.port)
        val runner = StartRunner(world)
        runner.ensure("test", null)
        world.device.reached.await(5, TimeUnit.SECONDS)
        assertFalse(runner.viewerPresent)

        val viewer = Viewer()
        runner.start(viewer.listener)
        assertTrue(runner.viewerPresent)
        hold.countDown()
        world.workToTheEnd(runner)
        assertEquals(listOf(Step.CONNECTING, Step.WAITING_FOR_ALLOW, Step.STARTING, Step.DONE), viewer.steps)
        assertTrue(world.device.paired)
        assertEquals(1, world.flows.get())
    }

    @Test
    fun whoAsksToBeToldTheEndIsToldOnceEachWay() {
        val hold = CountDownLatch(1)
        val world = World(FakeDevice().apply { this.hold = hold; helperUp = true })
        val runner = StartRunner(world)
        val told = AtomicInteger()

        // Nothing to start: told straight away, but through the main thread like everything else.
        runner.ensure("nothing to do") { told.incrementAndGet() }
        assertEquals(0, told.get())
        world.workUntil { world.main.isEmpty() }
        assertEquals(1, told.get())

        // A start begun by this call, and a second call that finds it in progress.
        world.device.paired = true
        runner.ensure("begins") { told.incrementAndGet() }
        runner.ensure("joins") { told.incrementAndGet() }
        world.device.reached.await(5, TimeUnit.SECONDS)
        world.workUntil { world.main.isEmpty() }
        assertEquals(1, told.get())
        hold.countDown()
        world.workToTheEnd(runner)
        assertEquals(3, told.get())
        assertEquals(1, world.flows.get())
    }

    @Test
    fun cancelEndsTheStartWithoutCountingItAsAFailure() {
        val hold = CountDownLatch(1)
        val world = World(FakeDevice().apply { this.hold = hold; paired = true })
        val runner = StartRunner(world)
        val viewer = Viewer()
        runner.start(viewer.listener)
        world.workUntil { viewer.steps == listOf(Step.CONNECTING) }
        runner.cancel()
        world.workToTheEnd(runner)
        assertEquals(listOf(Step.CONNECTING, Step.FAILED), viewer.steps)
        assertEquals("ended STOPPED", viewer.heard.last().message)
        assertNull(runner.lastFailure)
        // Being stopped is a try, so the short wait applies, but not a failure that would lengthen it.
        world.device.hold = null
        world.clock += 29_999
        runner.ensure("too soon", null)
        assertFalse(runner.isRunning)
        world.clock += 1
        runner.ensure("in time", null)
        assertTrue(runner.isRunning)
        world.workToTheEnd(runner)
    }

    @Test
    fun cancelWithNothingInProgressIsHarmless() {
        val world = World()
        val runner = StartRunner(world)
        runner.cancel()
        assertFalse(runner.isRunning)
        assertTrue(world.main.isEmpty())
        assertNull(runner.lastFailure)
    }

    /** A start that waits for the viewer's answer to Android's question, which never comes. */
    private fun startThatAsks(viewer: Viewer): Pair<World, StartRunner> {
        val world = World(FakeDevice(), bridge(knowsApp = false).port)
        val runner = StartRunner(world)
        runner.start(viewer.listener)
        world.workUntil { viewer.steps.lastOrNull() == Step.WAITING_FOR_ALLOW }
        return world to runner
    }

    @Test
    fun aQuestionClosedWithoutAYesEndsTheStart() {
        val viewer = Viewer()
        val (world, runner) = startThatAsks(viewer)
        runner.screenFocus(false)
        assertTrue(world.laterTasks.isEmpty())
        runner.screenFocus(true)
        world.laterTasks.single()()
        world.workToTheEnd(runner)
        assertEquals("ended NOT_ALLOWED", viewer.heard.last().message)
    }

    @Test
    fun aSecondQuestionRightBehindTheFirstIsWaitedFor() {
        val viewer = Viewer()
        val (world, runner) = startThatAsks(viewer)
        runner.screenFocus(true)
        // The next question comes up before the time is over.
        runner.screenFocus(false)
        world.laterTasks.single()()
        assertTrue(runner.isRunning)
        assertEquals(Step.WAITING_FOR_ALLOW, viewer.steps.last())
        runner.cancel()
        world.workToTheEnd(runner)
        assertEquals("ended STOPPED", viewer.heard.last().message)
    }

    @Test
    fun theScreenComingBackMeansNothingWhenAndroidIsNotAsking() {
        val hold = CountDownLatch(1)
        val world = World(FakeDevice().apply { this.hold = hold; helperUp = true; paired = true })
        val runner = StartRunner(world)
        runner.screenFocus(true)
        runner.start(Viewer().listener)
        world.device.reached.await(5, TimeUnit.SECONDS)
        runner.screenFocus(true)
        assertTrue(world.laterTasks.isEmpty())
        hold.countDown()
        world.workToTheEnd(runner)
        assertNull(runner.lastFailure)
    }

    @Test
    fun aHelperThatComesUpLateMakesTheFailureHistory() {
        val world = World()
        val runner = StartRunner(world)
        runner.start(Viewer().listener)
        world.workToTheEnd(runner)
        assertEquals("ended NO_BRIDGE", runner.lastFailure)
        world.linked = true
        assertNull(runner.lastFailure)
        world.linked = false
        assertNull(runner.lastFailure)
    }
}
