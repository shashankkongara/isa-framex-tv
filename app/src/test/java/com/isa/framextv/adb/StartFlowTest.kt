package com.isa.framextv.adb

import com.isa.framextv.adb.StartFlow.Outcome
import com.isa.framextv.adb.StartFlow.Phase
import com.isa.framextv.helper.Protocol
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** The whole attempt, from finding the bridge to hearing from the helper, against stand-ins for both. */
class StartFlowTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val quick = AdbConnection.Timing(connectMs = 1_000, replyMs = 3_000, allowMs = 3_000)
    private val open = ArrayList<AutoCloseable>()
    private val phases = CopyOnWriteArrayList<Phase>()

    @After
    fun closeEverything() {
        open.forEach { it.close() }
    }

    private fun bridge(secure: Boolean = false, knowsApp: Boolean = true): FakeAdbd {
        val fake = FakeAdbd(secure)
        if (knowsApp) fake.allowed.add(TestKeys.stored(TestKeys.app))
        fake.shell = FakeAdbd.QUIET_SHELL
        open.add(fake)
        return fake
    }

    /** A key file holding the app's test key, so the stand-in bridge can be told about it beforehand. */
    private fun storedKey(): AdbKeyStore {
        val file = File(folder.root, "adbkey")
        file.writeBytes(TestKeys.app.pkcs8())
        return AdbKeyStore(file)
    }

    private fun flow(
        device: FakeDevice,
        classicPort: Int,
        mayAsk: Boolean = true,
        keys: AdbKeyStore = storedKey(),
        timing: AdbConnection.Timing = quick,
    ) = StartFlow(device, keys, { mayAsk }, { phases.add(it) }, classicPort, timing, saveMs = 900)

    private fun commandsSeenBy(fake: FakeAdbd): List<String> =
        fake.events.filter { it.startsWith("OPEN ") }.map { it.removePrefix("OPEN shell:") }

    private fun expectedCommands(device: FakeDevice): List<String> =
        Protocol.SETUP_COMMANDS.map { "$it; echo framex-status=\$?" } +
            Protocol.launchCommand(device.apkPath)

    @Test
    fun nothingIsDoneWhenTheHelperAnswersAlready() {
        val fake = bridge()
        val device = FakeDevice().apply {
            helperUp = true
            paired = true
        }
        assertEquals(Outcome.DONE, flow(device, fake.port).run())
        assertEquals(listOf(Phase.CONNECTING), phases)
        assertEquals(listOf("helperReachable"), device.calls)
        assertTrue(fake.events.isEmpty())
        assertFalse(File(folder.root, "adbkey.new").exists())
    }

    @Test
    fun aKnownKeyGoesStraightToStartingTheHelper() {
        val fake = bridge()
        val device = FakeDevice()
        assertEquals(Outcome.DONE, flow(device, fake.port, mayAsk = false).run())
        assertEquals(listOf(Phase.CONNECTING, Phase.STARTING), phases)
        assertEquals(expectedCommands(device), commandsSeenBy(fake))
        assertEquals(listOf("helperReachable", "awaitHelper"), device.calls)
        assertTrue(device.paired)
        // A start without trouble leaves one line for the log: which way in it took.
        val wayIn = "the debug bridge on port ${fake.port} let this app in the classic way: ${FakeAdbd.BANNER}"
        assertEquals(listOf(wayIn), device.notes)
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun theConnectionIsClosedAfterwards() {
        val fake = bridge()
        assertEquals(Outcome.DONE, flow(FakeDevice(), fake.port).run())
        val deadline = System.nanoTime() + 3_000_000_000L
        while ("closed" !in fake.events && System.nanoTime() < deadline) Thread.sleep(20)
        assertEquals("closed", fake.events.last())
    }

    @Test
    fun anUnknownKeyWaitsForTheViewerAndIsRemembered() {
        val fake = bridge(knowsApp = false)
        fake.viewer = { 150L }
        val device = FakeDevice()
        assertEquals(Outcome.DONE, flow(device, fake.port).run())
        assertEquals(listOf(Phase.CONNECTING, Phase.WAITING_FOR_ALLOW, Phase.STARTING), phases)
        assertTrue(device.paired)
        assertEquals(expectedCommands(device), commandsSeenBy(fake))
    }

    @Test
    fun aHelperStartedFromAComputerStillGetsTheKeyAllowed() {
        val fake = bridge(knowsApp = false)
        fake.viewer = { 50L }
        val device = FakeDevice().apply { helperUp = true }
        assertEquals(Outcome.DONE, flow(device, fake.port).run())
        assertTrue(device.paired)
        assertEquals(listOf(Phase.CONNECTING, Phase.WAITING_FOR_ALLOW), phases)
        // The helper that runs is not replaced by a new one.
        assertEquals(emptyList<String>(), commandsSeenBy(fake))
    }

    @Test
    fun aRunningHelperIsEnoughWhenNobodyIsWatching() {
        val fake = bridge(knowsApp = false)
        val device = FakeDevice().apply { helperUp = true }
        assertEquals(Outcome.DONE, flow(device, fake.port, mayAsk = false).run())
        assertFalse(device.paired)
        assertTrue(fake.events.isEmpty())
    }

    @Test
    fun aRunningHelperWhoseKeyCannotBeAllowedIsToldApart() {
        val noBridge = FakeDevice(sdk = 29).apply { helperUp = true }
        assertEquals(Outcome.RUNNING_WITHOUT_KEY, flow(noBridge, FakeAdbd.closedPort()).run())

        val wireless = bridge(secure = true, knowsApp = false)
        wireless.allowed.add(TestKeys.stored(TestKeys.stranger))
        val unknown = FakeDevice().apply {
            helperUp = true
            ports = listOf(wireless.port)
        }
        assertEquals(Outcome.RUNNING_WITHOUT_KEY, flow(unknown, FakeAdbd.closedPort()).run())
        assertFalse(unknown.paired)
        assertTrue(Outcome.RUNNING_WITHOUT_KEY.worked)
    }

    @Test
    fun aKeyAllowedForNowOnlyIsNotTakenForAllowedForAlways() {
        val fake = bridge(knowsApp = false)
        fake.viewer = { 50L }
        fake.always = false
        val device = FakeDevice()
        assertEquals(Outcome.ALLOWED_ONCE, flow(device, fake.port).run())
        assertFalse(device.paired)
        assertEquals("the viewer is asked once, not again by the check", 1, fake.events.count { it.startsWith("public key") })
        assertEquals(expectedCommands(device), commandsSeenBy(fake))

        // Pressing Start again, with the helper running by now, asks again, and the tick then counts.
        fake.always = true
        device.helperUp = true
        assertEquals(Outcome.DONE, flow(device, fake.port).run())
        assertTrue(device.paired)
    }

    @Test
    fun aKeyThatAndroidWritesDownAMomentLaterCountsAsAllowed() {
        val fake = bridge(knowsApp = false)
        fake.viewer = { 0L }
        fake.savesAfterMs = 400
        val device = FakeDevice()
        assertEquals(Outcome.DONE, flow(device, fake.port).run())
        assertTrue(device.paired)
    }

    @Test
    fun aStrangerOnTheClassicPortDoesNotBlockWirelessDebugging() {
        val stranger = bridge(knowsApp = false)
        val real = bridge(secure = true)
        val device = FakeDevice().apply {
            paired = true
            cameInWireless = true
            ports = listOf(real.port)
        }
        assertEquals(Outcome.DONE, flow(device, stranger.port, mayAsk = false).run())
        assertTrue(device.paired)
        assertEquals(expectedCommands(device), commandsSeenBy(real))
    }

    @Test
    fun whatAStrangerSaysAboutTheKeyIsNotBelieved() {
        val stranger = bridge(knowsApp = false)
        val device = FakeDevice().apply {
            paired = true
            cameInWireless = true
        }
        // Wireless debugging does not turn up this time. That is no reason never to try again.
        assertEquals(Outcome.WIRELESS_SILENT, flow(device, stranger.port, mayAsk = false).run())
        assertTrue(device.paired)
        assertEquals(1, device.searchesInVain)
    }

    @Test
    fun theWayInIsRemembered() {
        val device = FakeDevice().apply { ports = listOf(bridge(secure = true).port) }
        flow(device, FakeAdbd.closedPort()).run()
        assertTrue(device.cameInWireless)
        flow(device, bridge().port).run()
        assertFalse(device.cameInWireless)
    }

    @Test
    fun aViewerIsToldOfTheQuestionAboutTheNetwork() {
        val fake = bridge(secure = true)
        val device = FakeDevice().apply {
            wirelessWasOff = true
            ports = listOf(fake.port)
        }
        assertEquals(Outcome.DONE, flow(device, FakeAdbd.closedPort()).run())
        assertEquals(listOf(Phase.CONNECTING, Phase.WAITING_FOR_WIRELESS, Phase.STARTING), phases)

        // With nobody watching there is nobody to tell.
        phases.clear()
        assertEquals(Outcome.DONE, flow(device, FakeAdbd.closedPort(), mayAsk = false).run())
        assertEquals(listOf(Phase.CONNECTING, Phase.STARTING), phases)
    }

    @Test
    fun aKeyAndroidNoLongerAcceptsIsForgottenWhenNobodyCanBeAsked() {
        val fake = bridge(knowsApp = false)
        val device = FakeDevice().apply { paired = true }
        assertEquals(Outcome.KEY_REFUSED, flow(device, fake.port, mayAsk = false).run())
        assertFalse(device.paired)
        assertEquals(listOf(Phase.CONNECTING), phases)
        assertFalse(fake.events.any { it.startsWith("public key") })
        // The classic port answered, so wireless debugging is left alone.
        assertEquals(listOf("helperReachable"), device.calls)
    }

    @Test
    fun aViewerWhoDoesNotAnswerIsReported() {
        val fake = bridge(knowsApp = false)
        val device = FakeDevice()
        val timing = AdbConnection.Timing(connectMs = 1_000, replyMs = 3_000, allowMs = 300)
        assertEquals(Outcome.NOT_ALLOWED, flow(device, fake.port, timing = timing).run())
        assertFalse(device.paired)
        assertEquals(listOf(Phase.CONNECTING, Phase.WAITING_FOR_ALLOW), phases)
    }

    @Test
    fun aNewKeyMeansAndroidHasToBeAskedAgain() {
        val fake = bridge(knowsApp = false)
        fake.viewer = { 0L }
        val device = FakeDevice().apply { paired = true }
        val file = File(folder.root, "fresh/adbkey")
        val wasPaired = AtomicReference<Boolean>()
        val keys = AdbKeyStore(file)
        val onPhase = { phase: Phase -> if (phase == Phase.WAITING_FOR_ALLOW) wasPaired.set(device.paired) }
        val flow = StartFlow(device, keys, { true }, onPhase, fake.port, quick)
        assertEquals(Outcome.DONE, flow.run())
        // What was remembered about the lost key was dropped before the new one was shown.
        assertEquals(false, wasPaired.get())
        assertTrue(device.paired)
        assertTrue(file.isFile)
        assertNotEquals(TestKeys.stored(TestKeys.app), fake.allowed.single())
    }

    @Test
    fun withoutABridgeOlderAndroidHasNoOtherWay() {
        val device = FakeDevice(sdk = 29)
        assertEquals(Outcome.NO_BRIDGE, flow(device, FakeAdbd.closedPort()).run())
        assertEquals(listOf("helperReachable"), device.calls)
        assertEquals(listOf(Phase.CONNECTING), phases)
    }

    @Test
    fun wirelessDebuggingIsTheSecondWayIn() {
        val fake = bridge(secure = true)
        val device = FakeDevice().apply { ports = listOf(fake.port) }
        assertEquals(Outcome.DONE, flow(device, FakeAdbd.closedPort(), mayAsk = false).run())
        assertEquals(
            listOf("helperReachable", "wirelessDebugging", "search", "search closed", "awaitHelper"),
            device.calls,
        )
        assertEquals(listOf(Phase.CONNECTING, Phase.STARTING), phases)
        assertEquals("TLS TLSv1.3", fake.events[1])
        assertEquals(expectedCommands(device), commandsSeenBy(fake))
        assertTrue(device.paired)
        assertTrue(device.notes.single(), device.notes.single().contains("port ${fake.port} let this app in over TLS"))
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun aPortThatNoLongerAnswersIsSkipped() {
        val fake = bridge(secure = true)
        val device = FakeDevice().apply { ports = listOf(FakeAdbd.closedPort(), fake.port) }
        assertEquals(Outcome.DONE, flow(device, FakeAdbd.closedPort()).run())
        assertEquals(expectedCommands(device), commandsSeenBy(fake))
    }

    @Test
    fun wirelessDebuggingThatStaysOffEndsTheSearchBeforeItStarts() {
        val device = FakeDevice().apply { wirelessOn = false }
        assertEquals(Outcome.NO_BRIDGE, flow(device, FakeAdbd.closedPort()).run())
        assertEquals(listOf("helperReachable", "wirelessDebugging"), device.calls)
    }

    @Test
    fun wirelessDebuggingThatIsOnButNowhereToBeFoundIsToldApart() {
        val device = FakeDevice()
        assertEquals(Outcome.WIRELESS_SILENT, flow(device, FakeAdbd.closedPort()).run())
        assertEquals(1, device.searchesInVain)
        assertEquals(listOf("helperReachable", "wirelessDebugging", "search", "search closed"), device.calls)
        assertEquals(listOf(Phase.CONNECTING), phases)
    }

    @Test
    fun onlyPortsThatNoLongerAnswerCountAsNotFound() {
        val device = FakeDevice().apply { ports = listOf(FakeAdbd.closedPort(), FakeAdbd.closedPort()) }
        assertEquals(Outcome.WIRELESS_SILENT, flow(device, FakeAdbd.closedPort()).run())
        assertTrue("search closed" in device.calls)
    }

    @Test
    fun wirelessDebuggingCannotAskTheViewer() {
        val fake = bridge(secure = true, knowsApp = false)
        fake.allowed.add(TestKeys.stored(TestKeys.stranger))
        val device = FakeDevice().apply {
            ports = listOf(fake.port)
            paired = true
        }
        assertEquals(Outcome.WIRELESS_KEY_UNKNOWN, flow(device, FakeAdbd.closedPort(), mayAsk = true).run())
        assertFalse(device.paired)
        assertEquals(listOf(Phase.CONNECTING), phases)
        assertTrue("search closed" in device.calls)
    }

    @Test
    fun aHelperThatNeverAnswersIsReported() {
        val fake = bridge()
        val device = FakeDevice().apply { helperComesUp = false }
        assertEquals(Outcome.HELPER_SILENT, flow(device, fake.port).run())
        assertEquals(expectedCommands(device), commandsSeenBy(fake))
        // Android did accept the key, whatever became of the helper.
        assertTrue(device.paired)
    }

    @Test
    fun aSetUpStepThatFailsIsNotedAndTheRestGoOn() {
        val fake = bridge()
        fake.shell = { command ->
            when {
                command.startsWith("pm grant") && command.contains("DUMP") ->
                    listOf("Exception occurred while executing 'grant'\n", "framex-status=255\n")
                        .map { it.toByteArray() }
                command.startsWith("cmd notification") -> null
                command.endsWith("echo framex-status=\$?") -> listOf("framex-status=0\n".toByteArray())
                else -> emptyList()
            }
        }
        val device = FakeDevice()
        assertEquals(Outcome.DONE, flow(device, fake.port).run())
        assertEquals(expectedCommands(device), commandsSeenBy(fake))
        // After the line about the way in, one line for each step that went wrong.
        val trouble = device.notes.drop(1)
        assertEquals(2, trouble.size)
        assertTrue(trouble[0], trouble[0].contains("status 255"))
        assertTrue(trouble[0], trouble[0].contains("android.permission.DUMP"))
        assertTrue(trouble[0], trouble[0].contains("Exception occurred"))
        assertTrue(trouble[1], trouble[1].contains("cmd notification"))
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun aStartCommandTheBridgeWillNotRunCountsAsNoHelper() {
        val fake = bridge()
        fake.shell = { command -> if (command.contains("app_process")) null else FakeAdbd.QUIET_SHELL(command) }
        val device = FakeDevice()
        assertEquals(Outcome.HELPER_SILENT, flow(device, fake.port).run())
        assertFalse("awaitHelper" in device.calls)
    }

    @Test
    fun aBridgeThatStopsAnsweringIsReported() {
        val fake = bridge()
        fake.answering = false
        val timing = AdbConnection.Timing(connectMs = 1_000, replyMs = 300, allowMs = 3_000)
        val device = FakeDevice()
        assertEquals(Outcome.BRIDGE_FAILED, flow(device, fake.port, timing = timing).run())
        // Something did listen on the classic port, so the other way in is not tried.
        assertEquals(listOf("helperReachable"), device.calls)
        assertEquals(1, device.notes.size)
    }

    @Test
    fun aBridgeThatWantsTlsOnAnAndroidWithoutItIsReported() {
        val fake = bridge(secure = true)
        assertEquals(Outcome.BRIDGE_FAILED, flow(FakeDevice(sdk = 28), fake.port).run())
    }

    @Test
    fun cancelWhileTheViewerIsAskedStopsAtOnce() {
        val fake = bridge(knowsApp = false)
        val device = FakeDevice()
        val asking = CountDownLatch(1)
        val timing = AdbConnection.Timing(connectMs = 1_000, replyMs = 3_000, allowMs = 30_000)
        val onPhase = { phase: Phase -> if (phase == Phase.WAITING_FOR_ALLOW) asking.countDown() }
        val flow = StartFlow(device, storedKey(), { true }, onPhase, fake.port, timing)
        val outcome = AtomicReference<Outcome>()
        val runner = Thread { outcome.set(flow.run()) }
        runner.start()
        assertTrue(asking.await(5, TimeUnit.SECONDS))
        flow.cancel()
        runner.join(5_000)
        assertEquals(Outcome.STOPPED, outcome.get())
        assertFalse(device.paired)
        assertEquals(emptyList<String>(), device.notes)
    }

    @Test
    fun cancelWhileSearchingForThePortStopsAtOnce() {
        val device = FakeDevice().apply { searchBlocks = true }
        val flow = flow(device, FakeAdbd.closedPort())
        val outcome = AtomicReference<Outcome>()
        val runner = Thread { outcome.set(flow.run()) }
        runner.start()
        assertTrue(device.searching.await(5, TimeUnit.SECONDS))
        val started = System.nanoTime()
        flow.cancel()
        runner.join(5_000)
        assertEquals(Outcome.STOPPED, outcome.get())
        assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000)
        assertTrue("search closed" in device.calls)
    }

    @Test
    fun cancelBeforeTheStartStopsAtTheFirstStep() {
        val fake = bridge()
        val device = FakeDevice()
        val flow = flow(device, fake.port)
        flow.cancel()
        assertEquals(Outcome.STOPPED, flow.run())
        assertFalse(fake.events.any { it.startsWith("OPEN") })
    }

    @Test
    fun theStatusLineIsAddedAndTakenOffAgain() {
        assertEquals("pm grant a b; echo framex-status=\$?", ShellResult.withStatus("pm grant a b"))
        val fine = ShellResult.parse("framex-status=0\n")
        assertTrue(fine.ok)
        assertEquals("", fine.output)
        val failed = ShellResult.parse("Bad argument\nframex-status=255\n")
        assertFalse(failed.ok)
        assertEquals(255, failed.status)
        assertEquals("Bad argument", failed.output)
        val cut = ShellResult.parse("something else\n")
        assertFalse(cut.ok)
        assertEquals(null, cut.status)
        assertEquals("something else", cut.output)
    }
}
