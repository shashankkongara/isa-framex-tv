package com.isa.framextv.adb

import com.isa.framextv.adb.AdbException.Kind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** The connection against a stand-in bridge that follows the protocol's rules and notes every breach. */
class AdbConnectionTest {

    private val key = TestKeys.app
    private val quick = AdbConnection.Timing(connectMs = 1_000, replyMs = 3_000, allowMs = 3_000)
    private val open = ArrayList<AutoCloseable>()

    @After
    fun closeEverything() {
        open.forEach { it.close() }
    }

    private fun bridge(
        secure: Boolean = false,
        checksums: Boolean = false,
        sendKeyList: Boolean = true,
        knowsApp: Boolean = true,
    ): FakeAdbd {
        val fake = FakeAdbd(secure, checksums, sendKeyList)
        if (knowsApp) fake.allowed.add(TestKeys.stored(key))
        open.add(fake)
        return fake
    }

    private fun connectionTo(
        fake: FakeAdbd,
        timing: AdbConnection.Timing = quick,
        tlsAllowed: Boolean = true,
    ): AdbConnection {
        val connection = AdbConnection(key, timing, tlsAllowed)
        open.add(connection)
        connection.connect(FakeAdbd.LOOPBACK, fake.port)
        return connection
    }

    private fun AdbConnection.hello(mayAsk: Boolean = false, onAsking: () -> Unit = {}) =
        handshake({ mayAsk }, onAsking)

    private fun failure(block: () -> Unit): Kind {
        try {
            block()
        } catch (e: AdbException) {
            return e.kind
        }
        fail("expected a failure")
        throw AssertionError()
    }

    private fun lines(vararg pieces: String): List<ByteArray> = pieces.map { it.toByteArray() }

    @Test
    fun aKnownKeyIsLetInWithOneSignature() {
        val fake = bridge()
        val connection = connectionTo(fake)
        connection.hello()
        assertFalse(connection.secure)
        assertEquals(FakeAdbd.BANNER, connection.banner)
        assertEquals("CNXN version=01000001 max=262144 banner=host::\\0", fake.events[0])
        assertEquals("signature accepted", fake.events[1])
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun anOlderBridgeThatChecksChecksumsIsUnderstood() {
        val fake = bridge(checksums = true)
        fake.shell = { lines("one\n") }
        val connection = connectionTo(fake)
        connection.hello()
        assertEquals("one\n", connection.shell("echo one", 2_000))
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun aDamagedMessageEndsTheConnection() {
        val fake = bridge()
        fake.damageChallenge = true
        val connection = connectionTo(fake)
        assertEquals(Kind.PROTOCOL, failure { connection.hello() })
        assertEquals(Kind.BROKEN, failure { connection.shell("id", 1_000) })
    }

    @Test
    fun anUnknownKeyIsShownToTheViewerWhenThatIsAllowed() {
        val fake = bridge(knowsApp = false)
        fake.viewer = { 150L }
        val connection = connectionTo(fake)
        val asked = AtomicInteger()
        connection.hello(mayAsk = true) { asked.incrementAndGet() }
        assertEquals(1, asked.get())
        assertEquals(
            listOf("signature refused", "public key framex@projector", "viewer allowed"),
            fake.events.subList(1, 4),
        )
        assertTrue(TestKeys.stored(key) in fake.allowed)
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun anUnknownKeyIsNotShownWhenTheViewerMayNotBeAsked() {
        val fake = bridge(knowsApp = false)
        fake.allowed.add(TestKeys.stored(TestKeys.stranger))
        val connection = connectionTo(fake)
        assertEquals(Kind.KEY_REFUSED, failure { connection.hello(mayAsk = false) { fail("must not ask") } })
        connection.close()
        Thread.sleep(100)
        assertFalse(fake.events.any { it.startsWith("public key") })
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun aViewerWhoDoesNotAnswerEndsTheWait() {
        val fake = bridge(knowsApp = false)
        val connection = connectionTo(fake, AdbConnection.Timing(connectMs = 1_000, replyMs = 3_000, allowMs = 300))
        val started = System.nanoTime()
        assertEquals(Kind.NOT_ALLOWED, failure { connection.hello(mayAsk = true) })
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $tookMs ms", tookMs in 250..2_000)
    }

    @Test
    fun shellCollectsEverythingUntilTheStreamCloses() {
        val fake = bridge()
        fake.shell = { command -> if (command == "id") lines("uid=2000", "(shell) ", "gid=2000(shell)\n") else lines() }
        val connection = connectionTo(fake)
        connection.hello()
        assertEquals("uid=2000(shell) gid=2000(shell)\n", connection.shell("id", 2_000))
        assertEquals("", connection.shell("true", 2_000))
        assertEquals(listOf("OPEN shell:id", "OPEN shell:true"), fake.events.filter { it.startsWith("OPEN") })
        // Every piece was acknowledged with the right pair of stream numbers, or the stand-in would have objected.
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun shellKeepsNoMoreThanItsLimit() {
        val fake = bridge()
        val piece = ByteArray(40_000) { 'x'.code.toByte() }
        fake.shell = { listOf(piece, piece, piece) }
        val connection = connectionTo(fake)
        connection.hello()
        val printed = connection.shell("yes", 5_000)
        assertEquals(AdbConnection.MAX_OUTPUT, printed.length)
        // The rest was still read and acknowledged, so the connection is in step for the next command.
        fake.shell = { lines("ok") }
        assertEquals("ok", connection.shell("echo ok", 2_000))
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun aRefusedCommandLeavesTheConnectionUsable() {
        val fake = bridge()
        fake.shell = { command -> if (command == "forbidden") null else lines("fine") }
        val connection = connectionTo(fake)
        connection.hello()
        assertEquals(Kind.SERVICE_REFUSED, failure { connection.shell("forbidden", 2_000) })
        assertEquals("fine", connection.shell("allowed", 2_000))
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun nothingListeningIsToldApartFromEverythingElse() {
        val connection = AdbConnection(key, quick)
        open.add(connection)
        assertEquals(Kind.UNREACHABLE, failure { connection.connect(FakeAdbd.LOOPBACK, FakeAdbd.closedPort()) })
        assertEquals(Kind.BROKEN, failure { connection.hello() })
    }

    @Test
    fun aBridgeThatSaysNothingTimesOut() {
        val fake = bridge()
        fake.answering = false
        val connection = connectionTo(fake, AdbConnection.Timing(connectMs = 1_000, replyMs = 300, allowMs = 3_000))
        val started = System.nanoTime()
        assertEquals(Kind.TIMEOUT, failure { connection.hello() })
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $tookMs ms", tookMs in 250..2_000)
        assertEquals(Kind.BROKEN, failure { connection.shell("id", 1_000) })
    }

    @Test
    fun aCommandThatNeverEndsTimesOut() {
        val fake = bridge()
        fake.shell = {
            Thread.sleep(2_000)
            lines("late")
        }
        val connection = connectionTo(fake)
        connection.hello()
        assertEquals(Kind.TIMEOUT, failure { connection.shell("sleep 2", 300) })
        assertEquals(Kind.BROKEN, failure { connection.shell("id", 1_000) })
    }

    @Test
    fun somethingThatIsNotABridgeIsRecognised() {
        val fake = bridge()
        fake.garbage = "HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()
        val connection = connectionTo(fake)
        assertEquals(Kind.PROTOCOL, failure { connection.hello() })
    }

    @Test
    fun cancelFromAnotherThreadEndsTheWaitAtOnce() {
        val fake = bridge(knowsApp = false)
        val connection = connectionTo(fake, AdbConnection.Timing(connectMs = 1_000, replyMs = 3_000, allowMs = 30_000))
        val started = System.nanoTime()
        val kind = failure {
            connection.hello(mayAsk = true) {
                Thread {
                    Thread.sleep(200)
                    connection.cancel()
                }.start()
            }
        }
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(Kind.CANCELLED, kind)
        assertTrue("took $tookMs ms", tookMs < 5_000)
        // Once called off, it stays called off.
        assertEquals(Kind.CANCELLED, failure { connection.shell("id", 1_000) })
    }

    @Test
    fun cancelBeforeConnectingStopsTheConnection() {
        val fake = bridge()
        val connection = AdbConnection(key, quick)
        open.add(connection)
        connection.cancel()
        assertEquals(Kind.CANCELLED, failure { connection.connect(FakeAdbd.LOOPBACK, fake.port) })
    }

    @Test
    fun wirelessDebuggingLetsAKnownKeyInOverTls() {
        val fake = bridge(secure = true)
        fake.shell = { lines("uid=2000(shell)\n") }
        val connection = connectionTo(fake)
        connection.hello { fail("the secure way never asks the viewer") }
        assertTrue(connection.secure)
        assertEquals(FakeAdbd.BANNER, connection.banner)
        assertEquals("uid=2000(shell)\n", connection.shell("id", 2_000))
        assertEquals("TLS TLSv1.3", fake.events[1])
        assertEquals(emptyList<String>(), fake.violations)
    }

    @Test
    fun wirelessDebuggingTurnsAnUnknownKeyDown() {
        val fake = bridge(secure = true, knowsApp = false)
        fake.allowed.add(TestKeys.stored(TestKeys.stranger))
        val connection = connectionTo(fake)
        val kind = failure { connection.hello(mayAsk = true) { fail("the secure way never asks the viewer") } }
        assertEquals(Kind.TLS_REFUSED, kind)
        assertTrue(connection.secure)
        assertEquals(Kind.BROKEN, failure { connection.shell("id", 1_000) })
    }

    @Test
    fun wirelessDebuggingWorksWithoutTheListOfKeys() {
        // Some Android versions leave the list out; the key is then offered unseen.
        val known = bridge(secure = true, sendKeyList = false)
        val connection = connectionTo(known)
        connection.hello()
        assertTrue(connection.secure)

        val unknown = bridge(secure = true, sendKeyList = false, knowsApp = false)
        assertEquals(Kind.TLS_REFUSED, failure { connectionTo(unknown).hello() })
    }

    @Test
    fun aRequestForTlsIsAnErrorWhereTlsCannotBeDone() {
        val fake = bridge(secure = true)
        val connection = connectionTo(fake, tlsAllowed = false)
        assertEquals(Kind.TLS_UNAVAILABLE, failure { connection.hello() })
    }

    @Test
    fun closingTwiceIsHarmless() {
        val fake = bridge()
        val connection = connectionTo(fake)
        connection.hello()
        connection.close()
        connection.close()
        assertEquals(Kind.BROKEN, failure { connection.shell("id", 1_000) })
        connection.cancel()
        connection.close()
    }
}
