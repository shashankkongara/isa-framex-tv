package com.isa.framextv.adb

import com.isa.framextv.adb.AdbException.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * The connection against a real debug bridge: the one inside a running Android emulator.
 *
 * Skipped unless the environment says FRAMEX_ADB_IT=1, because it needs an emulator and leaves a
 * mark on it: a throwaway key stays in the emulator's list of allowed keys. Wireless debugging is
 * switched on for the second half and put back as it was.
 *
 *     FRAMEX_ADB_IT=1 ./build.sh :app:testDebugUnitTest --tests '*AdbEmulatorTest*' --rerun
 *
 * FRAMEX_ADB_SERIAL names the emulator (emulator-5580 if not set) and FRAMEX_ADB_BIN the adb
 * program on this computer (the one in the Android SDK if not set). The adb program only builds
 * the tunnels and plays the viewer who taps "Allow"; everything under test goes through
 * [AdbConnection]. Host ports 47710 and 47711 are used and released.
 *
 * To find Android's questions on screen the test reads the screen with "uiautomator dump". While
 * such a reading runs, Android sets accessibility services aside, this app's own included if it is
 * installed and switched on in the emulator; they come back by themselves a moment later.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AdbEmulatorTest {

    private val serial = System.getenv("FRAMEX_ADB_SERIAL") ?: "emulator-5580"
    private val adbProgram = System.getenv("FRAMEX_ADB_BIN") ?: defaultAdbProgram()
    private val timing = AdbConnection.Timing(connectMs = 3_000, replyMs = 15_000, allowMs = 45_000)

    /** What the last question answered had written on its tick box and on its yes button. */
    @Volatile
    private var wording: List<String> = emptyList()

    @Before
    fun onlyWhenAskedFor() {
        assumeTrue("set FRAMEX_ADB_IT=1 to run against an emulator", System.getenv("FRAMEX_ADB_IT") == "1")
        assertTrue("no adb program at $adbProgram", File(adbProgram).canExecute())
        assertEquals("$serial is not running", "device", adb("get-state").trim())
    }

    @Test
    fun classicPortAsksTheViewerOnceAndThenKnowsTheKey() {
        val insistsOnKeys = adb("shell", "getprop", "ro.adb.secure").trim()
        assertEquals("the emulator must insist on keys for this to mean anything", "1", insistsOnKeys)
        adb("forward", "tcp:$CLASSIC_PORT", "tcp:5555")
        try {
            // First contact. Android puts its question on screen; the test plays the viewer.
            var asked = 0
            var viewer: Thread? = null
            connection().use { bridge ->
                bridge.connect(LOOPBACK, CLASSIC_PORT)
                bridge.handshake({ true }) {
                    asked++
                    viewer = Thread({ answerQuestion("USB debugging", always = true) }, "viewer").apply { start() }
                }
                viewer?.join(60_000)
                assertEquals("Android should have had to ask about a key it has never seen", 1, asked)
                // The app tells the viewer to look for exactly these words (see strings_adb.xml).
                assertEquals("Always allow from this computer", wording.first())
                assertTrue(wording.last(), wording.last().lowercase() in setOf("allow", "ok"))
                assertFalse(bridge.secure)
                assertTrue(bridge.banner, bridge.banner.startsWith("device::"))
                assertEquals("hello\n", bridge.shell("echo hello", 10_000))
                val id = bridge.shell("id", 10_000)
                assertTrue(id, id.startsWith("uid=2000(shell)"))
                // Several pieces of output, so the acknowledgements get their turn against the real thing.
                val numbers = bridge.shell("seq 1 9000", 20_000)
                assertEquals((1..9000).joinToString("\n", postfix = "\n"), numbers)
                assertEquals("framex-status=3\n", bridge.shell(ShellResult.withStatus("(exit 3)"), 10_000))
            }
            keyAllowed = true

            // What the app leaves running must outlive the terminal the bridge ran the command on.
            // The same shape as the real start command, with a sleep of an unusual length for the helper.
            connection().use { bridge ->
                bridge.connect(LOOPBACK, CLASSIC_PORT)
                bridge.handshake({ false }) { fail("asked about a key that was allowed for always") }
                repeat(10) {
                    bridge.shell(
                        "trap '' HUP; CLASSPATH='x' setsid nohup sleep 4711 </dev/null >/dev/null 2>&1 &",
                        10_000,
                    )
                }
                Thread.sleep(2_000)
                val left = bridge.shell("pgrep -f 'sleep 471[1]' | wc -l; pkill -f 'sleep 471[1]'", 10_000)
                assertEquals("10", left.trim())
            }

            // Second contact: the key is known now, and nobody is asked.
            connection().use { bridge ->
                bridge.connect(LOOPBACK, CLASSIC_PORT)
                bridge.handshake({ false }) { fail("asked about a key that was allowed for always") }
                assertTrue(bridge.shell("id", 10_000).startsWith("uid=2000(shell)"))
            }

            // A key Android has never seen is turned away when the viewer may not be asked.
            AdbConnection(AdbKey.generate(), timing).use { bridge ->
                bridge.connect(LOOPBACK, CLASSIC_PORT)
                assertEquals(Kind.KEY_REFUSED, failure { bridge.handshake({ false }) { fail("must not ask") } })
            }
        } finally {
            dismissQuestionIfLeft("USB debugging")
            adb("forward", "--remove", "tcp:$CLASSIC_PORT")
        }
    }

    @Test
    fun wirelessDebuggingLetsTheSameKeyInOverTls() {
        assumeTrue("the classic half has to get the key allowed first", keyAllowed)
        val before = adb("shell", "settings", "get", "global", "adb_wifi_enabled").trim()
        var forwarded = false
        try {
            adb("shell", "settings", "put", "global", "adb_wifi_enabled", "1")
            val port = awaitWirelessPort()
            assumeTrue(
                "wireless debugging did not come on in this emulator: adb_wifi_enabled was $before, is now " +
                    adb("shell", "settings", "get", "global", "adb_wifi_enabled").trim() +
                    ", and no port was announced",
                port != null,
            )
            adb("forward", "tcp:$SECURE_PORT", "tcp:$port")
            forwarded = true

            connection().use { bridge ->
                bridge.connect(LOOPBACK, SECURE_PORT)
                bridge.handshake({ false }) { fail("the secure way has no question to ask") }
                assertTrue("the bridge behind wireless debugging should have asked for TLS", bridge.secure)
                assertTrue(bridge.banner, bridge.banner.startsWith("device::"))
                val id = bridge.shell("id", 10_000)
                assertTrue(id, id.startsWith("uid=2000(shell)"))
                assertEquals("hello\n", bridge.shell("echo hello", 10_000))
            }

            // A key the emulator does not know gets nowhere, and no question appears.
            AdbConnection(AdbKey.generate(), timing).use { bridge ->
                bridge.connect(LOOPBACK, SECURE_PORT)
                val kind = failure { bridge.handshake({ true }) { fail("the secure way has no question to ask") } }
                assertEquals(Kind.TLS_REFUSED, kind)
            }
        } finally {
            if (forwarded) adb("forward", "--remove", "tcp:$SECURE_PORT")
            dismissQuestionIfLeft("wireless debugging")
            if (before == "null") {
                adb("shell", "settings", "delete", "global", "adb_wifi_enabled")
            } else {
                adb("shell", "settings", "put", "global", "adb_wifi_enabled", before)
            }
        }
    }

    private fun connection() = AdbConnection(key, timing)

    private fun failure(block: () -> Unit): Kind {
        try {
            block()
        } catch (e: AdbException) {
            return e.kind
        }
        fail("expected a failure")
        throw AssertionError()
    }

    /**
     * Waits for the port wireless debugging listens on. Android may first ask whether to allow
     * wireless debugging on this Wi-Fi network; the test says yes, for this once.
     */
    private fun awaitWirelessPort(): Int? {
        val deadline = System.nanoTime() + 30_000_000_000L
        var answered = false
        while (System.nanoTime() < deadline) {
            wirelessPort()?.let { return it }
            if (!answered && question("wireless debugging") != null) {
                answerQuestion("wireless debugging", always = false)
                answered = true
                // The words the app's advice for this case goes by (see strings_adb.xml).
                assertEquals("Always allow on this network", wording.first())
                assertEquals("allow", wording.last().lowercase())
            }
            Thread.sleep(500)
        }
        return null
    }

    /** The port wireless debugging listens on, or null while it is not up. */
    private fun wirelessPort(): Int? {
        // Where the bridge writes it down; newer Android versions keep that from the shell user.
        val property = adb("shell", "getprop", "service.adb.tls.port").trim().toIntOrNull()
        if (property != null && property > 0) return property
        // What the system says about itself.
        val reported = Regex("tls_port=(\\d+)").find(adb("shell", "dumpsys", "adb"))?.groupValues?.get(1)?.toIntOrNull()
        return reported?.takeIf { it > 0 }
    }

    /** One of Android's yes-or-no questions, as far as it can be seen on screen. */
    private class Question(val alwaysBox: Node?, val yes: Node, val no: Node?)

    private class Node(val text: String, val checked: Boolean, val x: Int, val y: Int)

    /** The question whose title contains [about], or null when it is not on screen. */
    private fun question(about: String): Question? {
        val screen = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        if (!screen.contains(about, ignoreCase = true)) return null
        val yes = node(screen, "android:id/button1") ?: return null
        return Question(node(screen, "android:id/alwaysUse"), yes, node(screen, "android:id/button2"))
    }

    private fun node(screen: String, id: String): Node? {
        val tag = Regex("<node[^>]*resource-id=\"${Regex.escape(id)}\"[^>]*>").find(screen)?.value ?: return null
        val bounds = Regex("bounds=\"\\[(\\d+),(\\d+)]\\[(\\d+),(\\d+)]\"").find(tag) ?: return null
        val (left, top, right, bottom) = bounds.destructured.toList().map { it.toInt() }
        val text = Regex(" text=\"([^\"]*)\"").find(tag)?.groupValues?.get(1).orEmpty()
        return Node(text, tag.contains("checked=\"true\""), (left + right) / 2, (top + bottom) / 2)
    }

    /**
     * Plays the viewer: waits for the question, ticks "Always allow" if wanted, and chooses "Allow".
     * The words on the two controls are kept in [wording].
     */
    private fun answerQuestion(about: String, always: Boolean) {
        val deadline = System.nanoTime() + 40_000_000_000L
        while (System.nanoTime() < deadline) {
            val asked = question(about)
            if (asked == null) {
                Thread.sleep(300)
                continue
            }
            wording = listOfNotNull(asked.alwaysBox?.text, asked.yes.text)
            if (always && asked.alwaysBox != null && !asked.alwaysBox.checked) {
                tap(asked.alwaysBox)
                // Look again: the tick has to be there before the answer is given.
                continue
            }
            tap(asked.yes)
            return
        }
    }

    /** Takes a question off the screen that a failed run would otherwise leave there. */
    private fun dismissQuestionIfLeft(about: String) {
        val left = runCatching { question(about) }.getOrNull() ?: return
        tap(left.no ?: return)
    }

    private fun tap(node: Node) {
        adb("shell", "input", "tap", node.x.toString(), node.y.toString())
        Thread.sleep(300)
    }

    /** Runs the adb program of this computer against the emulator and returns what it printed. */
    private fun adb(vararg arguments: String): String {
        val printed = File.createTempFile("framex-adb", ".txt")
        try {
            val process = ProcessBuilder(listOf(adbProgram, "-s", serial) + arguments)
                .redirectErrorStream(true)
                .redirectOutput(printed)
                .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .start()
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                fail("adb ${arguments.joinToString(" ")} did not finish")
            }
            return printed.readText()
        } finally {
            printed.delete()
        }
    }

    private fun defaultAdbProgram(): String {
        val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
            ?: "${System.getProperty("user.home")}/Library/Android/sdk"
        return "$sdk/platform-tools/adb"
    }

    private companion object {
        const val CLASSIC_PORT = 47710
        const val SECURE_PORT = 47711
        val LOOPBACK: InetAddress = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))

        /** One key for both halves: the second half is about a key the first half got allowed. */
        val key: AdbKey by lazy { AdbKey.generate() }

        @Volatile
        var keyAllowed = false
    }
}
