package com.isa.framextv.engine

import com.isa.framextv.helper.Protocol
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The connection to the helper, tried against a stand-in helper on a real socket of this machine.
 *
 * Nothing here depends on things being fast: where the test waits for something that must happen
 * it waits long, and only "this must not happen" is checked over a short quiet time.
 */
class HelperChannelTest {

    private data class Link(val up: Boolean, val info: String?)

    private class Reply(val text: String?)

    private val helpers = ArrayList<FakeHelper>()
    private val channels = ArrayList<HelperChannel>()
    private val others = ArrayList<Closeable>()

    /** Link changes reported by the primary channels made with [channel]. */
    private val links = LinkedBlockingQueue<Link>()

    @After
    fun tearDown() {
        channels.forEach { it.close() }
        helpers.forEach { it.close() }
        others.forEach { runCatching { it.close() } }
    }

    private fun helper(
        token: String = TOKEN,
        version: Int = Protocol.VERSION,
        answer: ((String) -> String?)? = null,
    ): FakeHelper {
        val made = if (answer == null) FakeHelper(token, version) else FakeHelper(token, version, answer)
        helpers.add(made)
        return made
    }

    private fun channel(
        primary: Boolean = true,
        timing: HelperChannel.Timing = HelperChannel.Timing(),
        usualPort: Int = NOBODYS_PORT,
        address: () -> HelperChannel.Address,
    ): HelperChannel {
        val made = HelperChannel(
            name = "test-lane-${channels.size}",
            primary = primary,
            timing = timing,
            usualPort = usualPort,
            address = address,
            onLink = { up, info -> links.put(Link(up, info)) },
        )
        channels.add(made)
        return made
    }

    private fun addressOf(helper: FakeHelper) = HelperChannel.Address(helper.port, helper.token)

    private fun HelperChannel.connectNow(): Boolean {
        val box = ArrayBlockingQueue<Boolean>(1)
        connect { box.put(it) }
        return box.poll(WAIT_MS, TimeUnit.MILLISECONDS) ?: throw AssertionError("connect never answered")
    }

    private fun HelperChannel.ask(line: String, timeoutMs: Long = WAIT_MS): String? {
        val box = ArrayBlockingQueue<Reply>(1)
        request(line, timeoutMs) { box.put(Reply(it)) }
        val reply = box.poll(timeoutMs + WAIT_MS, TimeUnit.MILLISECONDS) ?: throw AssertionError("\"$line\" never answered")
        return reply.text
    }

    private fun nextLink(): Link = links.poll(WAIT_MS, TimeUnit.MILLISECONDS) ?: throw AssertionError("no link change")

    private fun noLinkChange() = assertNull(links.poll(QUIET_MS, TimeUnit.MILLISECONDS))

    private fun FakeHelper.take(count: Int): List<String> = List(count) { index ->
        heard.poll(WAIT_MS, TimeUnit.MILLISECONDS) ?: throw AssertionError("the helper heard only $index of $count lines")
    }

    private fun FakeHelper.heardNothingMore() = assertNull(heard.poll(QUIET_MS, TimeUnit.MILLISECONDS))

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS)
        while (!condition()) {
            if (System.nanoTime() > deadline) throw AssertionError("never happened: $what")
            Thread.sleep(10)
        }
    }

    private fun echo(line: String): String = if (line == "INFO") "OK ${FakeHelper.DISPLAY}" else "OK $line"

    // Making the link

    @Test
    fun linksWithTheTokenAndLearnsAboutTheDisplay() {
        val helper = helper()
        val channel = channel { addressOf(helper) }
        assertTrue(channel.connectNow())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        assertEquals(listOf("HELLO ok", "INFO"), helper.take(2))
    }

    @Test
    fun connectingAgainKeepsTheOneLink() {
        val helper = helper()
        val channel = channel { addressOf(helper) }
        assertTrue(channel.connectNow())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        // This is also what happens when the helper already linked announces itself once more.
        assertTrue(channel.connectNow())
        assertTrue(channel.connectNow())
        noLinkChange()
        assertEquals(1, helper.connections.get())
    }

    @Test
    fun aCommandMakesTheLinkByItself() {
        val helper = helper()
        val channel = channel { addressOf(helper) }
        assertEquals("OK", channel.ask("PING"))
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        assertEquals(listOf("HELLO ok", "INFO", "PING"), helper.take(3))
    }

    @Test
    fun aHelperThatCannotDescribeTheDisplayIsStillLinked() {
        val helper = helper { line -> if (line == "INFO") "ERR NullPointerException: no window manager" else "OK" }
        val channel = channel { addressOf(helper) }
        assertTrue(channel.connectNow())
        assertEquals(Link(true, null), nextLink())
        assertEquals("OK", channel.ask("PING"))
    }

    @Test
    fun withNothingListeningItFailsAndStaysQuiet() {
        // A port that is taken but not listening: connecting is refused, as when the helper is
        // not running, and no other test on this machine can be given the same port meanwhile.
        val taken = Socket()
        others.add(taken)
        taken.bind(InetSocketAddress(Protocol.LOOPBACK, 0))
        val port = taken.localPort
        val channel = channel { HelperChannel.Address(port, TOKEN) }
        assertFalse(channel.connectNow())
        assertNull(channel.ask("PING"))
        noLinkChange()
    }

    @Test
    fun aHelperOfAnotherVersionIsNotLinked() {
        val helper = helper(version = Protocol.VERSION + 1)
        val channel = channel { addressOf(helper) }
        assertFalse(channel.connectNow())
        noLinkChange()
        // It knows our token, so there is nothing to announce: no WHO.
        assertEquals(listOf("HELLO ok"), helper.take(1))
        helper.heardNothingMore()
        await("the refused link is closed") { helper.openConnections() == 0 }
    }

    @Test
    fun somethingThatNeverAnswersHelloIsGivenUp() {
        // A port that takes the connection and then says nothing.
        val silent = ServerSocket(0, 4, Protocol.LOOPBACK)
        others.add(silent)
        val channel = channel(timing = HelperChannel.Timing(helloMs = 200)) { HelperChannel.Address(silent.localPort, TOKEN) }
        assertFalse(channel.connectNow())
        assertNull(channel.ask("PING"))
        noLinkChange()
    }

    // Tokens and announcements

    @Test
    fun anOldTokenGivesNoLinkAndAsksTheHelperToAnnounceItself() {
        val helper = helper()
        val channel = channel { HelperChannel.Address(helper.port, OTHER_TOKEN) }
        assertFalse(channel.connectNow())
        assertEquals(listOf("HELLO bad", "WHO"), helper.take(2))
        noLinkChange()
        await("nothing is left open") { helper.openConnections() == 0 }
    }

    @Test
    fun withNoTokenTheHelperIsAskedWhoItIs() {
        val helper = helper()
        val channel = channel { HelperChannel.Address(helper.port, null) }
        assertFalse(channel.connectNow())
        assertEquals(listOf("WHO"), helper.take(1))
        noLinkChange()
    }

    @Test
    fun aHelperBackOnTheUsualPortIsAskedWhoItIs() {
        // The last helper had to use another port. This one could use the usual port again, and
        // its announcement got lost.
        val helper = helper()
        val channel = channel(usualPort = helper.port) { HelperChannel.Address(NOBODYS_PORT, OTHER_TOKEN) }
        assertFalse(channel.connectNow())
        assertEquals(listOf("WHO"), helper.take(1))
        noLinkChange()
    }

    @Test
    fun theUsualPortIsAskedTooWhenSomethingElseAnswersOnTheOther() {
        val stranger = helper()
        val helper = helper()
        val channel = channel(usualPort = helper.port) { HelperChannel.Address(stranger.port, OTHER_TOKEN) }
        assertFalse(channel.connectNow())
        assertEquals(listOf("HELLO bad", "WHO"), stranger.take(2))
        assertEquals(listOf("WHO"), helper.take(1))
    }

    @Test
    fun whoIsNotAskedAgainRightAway() {
        val helper = helper()
        val channel = channel(timing = HelperChannel.Timing(whoGapMs = 600_000)) { HelperChannel.Address(helper.port, OTHER_TOKEN) }
        assertFalse(channel.connectNow())
        assertFalse(channel.connectNow())
        assertFalse(channel.connectNow())
        assertEquals(listOf("HELLO bad", "WHO", "HELLO bad", "HELLO bad"), helper.take(4))
        helper.heardNothingMore()
    }

    @Test
    fun whoIsAskedAgainOnceTheGapHasPassed() {
        val helper = helper()
        val channel = channel(timing = HelperChannel.Timing(whoGapMs = 1)) { HelperChannel.Address(helper.port, OTHER_TOKEN) }
        assertFalse(channel.connectNow())
        Thread.sleep(50)
        assertFalse(channel.connectNow())
        assertEquals(listOf("HELLO bad", "WHO", "HELLO bad", "WHO"), helper.take(4))
    }

    @Test
    fun theAnnouncedTokenIsUsedOnTheNextTry() {
        // In the app: WHO makes the helper announce, the receiver stores the token, and connect is called again.
        val helper = helper()
        val known = AtomicReference<String?>(null)
        val channel = channel { HelperChannel.Address(helper.port, known.get()) }
        assertFalse(channel.connectNow())
        known.set(helper.token)
        assertTrue(channel.connectNow())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
    }

    @Test
    fun aNewHelperWithANewTokenTakesOverTheLink() {
        val old = helper(token = TOKEN)
        val fresh = helper(token = OTHER_TOKEN) { line -> if (line == "INFO") "OK logical=1280x720 display=1" else "OK from the new one" }
        val address = AtomicReference(addressOf(old))
        val channel = channel { address.get() }
        assertTrue(channel.connectNow())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())

        address.set(addressOf(fresh))
        assertTrue(channel.connectNow())
        assertEquals(Link(false, null), nextLink())
        assertEquals(Link(true, "logical=1280x720 display=1"), nextLink())
        assertEquals("OK from the new one", channel.ask("PING"))
        await("the old helper is let go") { old.openConnections() == 0 }
    }

    // Losing the link

    @Test
    fun aHelperThatGoesAwayIsNoticedWithoutAnythingBeingSent() {
        val helper = helper()
        val channel = channel { addressOf(helper) }
        assertTrue(channel.connectNow())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        helper.cutConnections()
        assertEquals(Link(false, null), nextLink())
    }

    @Test
    fun afterTheHelperComesBackTheNextCommandGoesThrough() {
        val helper = helper()
        val channel = channel { addressOf(helper) }
        assertTrue(channel.connectNow())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        helper.cutConnections()
        assertEquals(Link(false, null), nextLink())
        assertEquals("OK", channel.ask("PING"))
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        assertEquals(2, helper.connections.get())
    }

    @Test
    fun aCommandThatHitsADeadLinkIsSentOnceMoreOnANewOne() {
        // The helper hangs up on the first RESET without answering: what a helper that was
        // restarted looks like to a link that has not noticed yet.
        val resets = AtomicInteger()
        val helper = helper { line ->
            when {
                line == "INFO" -> "OK ${FakeHelper.DISPLAY}"
                line == "RESET 0" && resets.incrementAndGet() == 1 -> FakeHelper.HANG_UP
                else -> "OK"
            }
        }
        val channel = channel { addressOf(helper) }
        assertTrue(channel.connectNow())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        assertEquals("OK", channel.ask("RESET 0"))
        assertEquals(listOf("HELLO ok", "INFO", "RESET 0", "HELLO ok", "INFO", "RESET 0"), helper.take(6))
        assertEquals(Link(false, null), nextLink())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
    }

    @Test
    fun aBrandNewLinkThatFailsAtOnceIsNotTriedAgain() {
        val helper = helper { line -> if (line == "INFO") "OK ${FakeHelper.DISPLAY}" else FakeHelper.HANG_UP }
        val channel = channel { addressOf(helper) }
        assertNull(channel.ask("PING"))
        assertEquals(listOf("HELLO ok", "INFO", "PING"), helper.take(3))
        helper.heardNothingMore()
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        assertEquals(Link(false, null), nextLink())
    }

    // Answers and commands must never get mixed up

    @Test
    fun everyCommandGetsItsOwnAnswerInTheOrderSent() {
        val helper = helper(answer = ::echo)
        val channel = channel { addressOf(helper) }
        val replies = LinkedBlockingQueue<String>()
        for (i in 1..200) channel.request("N $i", WAIT_MS) { replies.put(it ?: "nothing") }
        for (i in 1..200) assertEquals("OK N $i", replies.poll(WAIT_MS, TimeUnit.MILLISECONDS))
        assertEquals(1, helper.connections.get())
    }

    @Test
    fun aCommandWithNoAnswerInTimeFailsAndIsNotSentAgain() {
        val helper = helper { line -> if (line == "SLOW") null else echo(line) }
        val channel = channel { addressOf(helper) }
        assertTrue(channel.connectNow())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())

        assertNull(channel.ask("SLOW", timeoutMs = 300))
        // The link is given up, so that an answer coming later has nowhere to go.
        assertEquals(Link(false, null), nextLink())
        await("the socket is closed, not left behind") { helper.openConnections() == 0 }

        assertEquals("OK PING", channel.ask("PING"))
        // SLOW reached the helper once: a command that may still be running is never repeated.
        assertEquals(listOf("HELLO ok", "INFO", "SLOW", "HELLO ok", "INFO", "PING"), helper.take(6))
        helper.heardNothingMore()
    }

    @Test
    fun aLateAnswerIsNeverTakenForTheNextCommands() {
        val helper = helper { line ->
            if (line == "SLOW") {
                Thread.sleep(800)
                "OK late"
            } else {
                echo(line)
            }
        }
        val channel = channel { addressOf(helper) }
        assertNull(channel.ask("SLOW", timeoutMs = 200))
        assertEquals("OK NEXT", channel.ask("NEXT"))
        // Give the late answer time to be written, then make sure it still turns up nowhere.
        Thread.sleep(1_000)
        assertEquals("OK LAST", channel.ask("LAST"))
    }

    @Test
    fun aLineNobodyAskedForCostsTheLinkNotTheNextAnswer() {
        val helper = helper { line -> if (line == "A") "OK A\nEXTRA" else echo(line) }
        val channel = channel { addressOf(helper) }
        assertEquals("OK A", channel.ask("A"))
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        // Let the extra line arrive.
        Thread.sleep(500)
        assertEquals("OK B", channel.ask("B"))
        assertEquals(Link(false, null), nextLink())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        assertEquals(2, helper.connections.get())
    }

    @Test
    fun aFloodOfLinesIsCutOff() {
        val helper = helper { line -> if (line == "A") (0 until 500).joinToString("\n") { "LINE $it" } else echo(line) }
        val channel = channel { addressOf(helper) }
        assertEquals("LINE 0", channel.ask("A"))
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        // The listening side gives up as soon as its small queue is full, and tells the lane.
        assertEquals(Link(false, null), nextLink())
        assertEquals("OK B", channel.ask("B"))
    }

    // The second lane

    @Test
    fun theSecondLaneNeitherAsksAboutTheDisplayNorReports() {
        val helper = helper()
        val tasks = channel(primary = false) { addressOf(helper) }
        assertEquals("OK", tasks.ask("KEY 4"))
        assertEquals(listOf("HELLO ok", "KEY 4"), helper.take(2))
        helper.cutConnections()
        noLinkChange()
        assertEquals("OK", tasks.ask("KEY 4"))
    }

    @Test
    fun theSecondLaneLeavesAskingWhoToTheFirst() {
        val helper = helper()
        val tasks = channel(primary = false) { HelperChannel.Address(helper.port, OTHER_TOKEN) }
        assertNull(tasks.ask("KEY 4"))
        assertEquals(listOf("HELLO bad"), helper.take(1))
        helper.heardNothingMore()
        val unknown = channel(primary = false) { HelperChannel.Address(helper.port, null) }
        assertNull(unknown.ask("KEY 4"))
        helper.heardNothingMore()
    }

    @Test
    fun aSlowTaskOnOneLaneDoesNotHoldUpTheOther() {
        val taskMayFinish = CountDownLatch(1)
        val helper = helper { line ->
            if (line == "SH media") {
                taskMayFinish.await(WAIT_MS, TimeUnit.MILLISECONDS)
                "OK pkg=com.example state=3 title=Film"
            } else {
                echo(line)
            }
        }
        val zoom = channel { addressOf(helper) }
        val tasks = channel(primary = false) { addressOf(helper) }

        val taskReply = LinkedBlockingQueue<String>()
        tasks.request("SH media", WAIT_MS) { taskReply.put(it ?: "nothing") }
        assertEquals(listOf("HELLO ok", "SH media"), helper.take(2))

        // While the task is still running in the helper, zoom commands come and go.
        assertEquals("OK SET crop 1.3444 1.3444 0.5000 0.5000 300", zoom.ask("SET crop 1.3444 1.3444 0.5000 0.5000 300"))
        assertEquals("OK PING", zoom.ask("PING"))
        assertNull(taskReply.poll())

        taskMayFinish.countDown()
        assertEquals("OK pkg=com.example state=3 title=Film", taskReply.poll(WAIT_MS, TimeUnit.MILLISECONDS))
    }

    // Closing

    @Test
    fun closingCutsTheLink() {
        val helper = helper()
        val channel = channel { addressOf(helper) }
        assertTrue(channel.connectNow())
        assertEquals(Link(true, FakeHelper.DISPLAY), nextLink())
        channel.close()
        assertEquals(Link(false, null), nextLink())
        await("the helper sees the link end") { helper.openConnections() == 0 }
    }

    @Test
    fun afterClosingEveryCommandIsAnsweredWithNothing() {
        val helper = helper()
        val channel = channel { addressOf(helper) }
        assertTrue(channel.connectNow())
        channel.close()
        assertNull(channel.ask("PING"))
        assertFalse(channel.connectNow())
    }

    private companion object {
        const val TOKEN = "0123456789abcdef0123456789abcdef"
        /** A port nothing listens on: programs do not get this one by chance. */
        const val NOBODYS_PORT = 1

        const val OTHER_TOKEN = "fedcba9876543210fedcba9876543210"

        /** Long: for things that must happen. A slow machine only makes the test slower, never wrong. */
        const val WAIT_MS = 20_000L

        /** Short: how long to watch for something that must not happen. */
        const val QUIET_MS = 300L
    }
}
