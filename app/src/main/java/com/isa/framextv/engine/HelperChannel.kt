package com.isa.framextv.engine

import android.util.Log
import com.isa.framextv.helper.Protocol
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * One conversation with the helper: a socket, the one thread that sends on it, and a thread that
 * listens on it.
 *
 * Commands go out in the order they were given, one at a time, and each waits for its own answer.
 * The listening thread is what makes the link honest: it notices the moment the helper goes away,
 * also when nothing is being sent, and it lets a command give up waiting without leaving an answer
 * behind. A command that gets no answer in time takes the socket down with it, so a late answer
 * can never be handed to the next command.
 *
 * Nothing here needs Android (the log calls aside), so it is tested with a stand-in helper on a
 * real socket.
 *
 * @param name used for thread names and in the log.
 * @param primary the link whose state the app shows: it asks for the display details when it
 *   connects, reports through [onLink], and asks a helper it cannot talk to to announce itself.
 * @param usualPort where a helper listens unless that port is taken. Asked too when there is no
 *   helper of ours at [address]: the announcement of one that is back on the usual port may have
 *   been lost.
 * @param address where the helper listens and the token it expects, read again at every connect.
 * @param onLink called on this channel's own thread when the primary link comes up (with what the
 *   helper said about the display) or goes down.
 */
internal class HelperChannel(
    private val name: String,
    private val primary: Boolean,
    private val timing: Timing = Timing(),
    private val usualPort: Int = Protocol.DEFAULT_PORT,
    private val address: () -> Address,
    private val onLink: (up: Boolean, displayInfo: String?) -> Unit = { _, _ -> },
) {

    /** Where the helper listens, and the token it announced (null when it never announced one). */
    data class Address(val port: Int, val token: String?)

    /** How long each step may take. Only tests use other values. */
    data class Timing(
        /** Reaching the port. Nothing listening is refused at once; this only covers a busy device. */
        val connectMs: Int = 500,
        /** The helper's answer to HELLO. */
        val helloMs: Long = 3_000L,
        /** The answer to INFO. The first one after the helper starts can be slow: it loads system code. */
        val infoMs: Long = 8_000L,
        /** The helper's answer to WHO. */
        val whoMs: Int = 2_000,
        /** The least time between two WHOs. The helper itself announces at most every two seconds. */
        val whoGapMs: Long = 3_000L,
    )

    /** What the listening thread hands to the sending thread. */
    private sealed class Arrival {
        class Line(val text: String) : Arrival()

        /** The socket ended. Always the last thing in the queue. */
        object End : Arrival()
    }

    /** How one command fared. */
    private sealed class Answer {
        class Line(val text: String) : Answer()

        /** The helper went away (or the link cannot be trusted any more). Nothing is running there for us. */
        object Gone : Answer()

        /** No answer in time. The helper may still be working on the command. */
        object Late : Answer()
    }

    private class Connection(val socket: Socket, val port: Int, val token: String) {
        /** Small on purpose: the helper sends one line per command, so more than a few waiting means it is not our helper. */
        val inbox = LinkedBlockingQueue<Arrival>(INBOX_ROOM)

        fun close() {
            try {
                socket.close()
            } catch (e: IOException) {
                // Already gone.
            }
        }
    }

    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, name).apply { isDaemon = true } }

    /** The connection in use. Only touched on the worker thread. */
    private var live: Connection? = null

    /** When WHO was last sent, on the [clockMs] clock. Only touched on the worker thread. */
    private var lastWhoAt = NEVER

    /**
     * Makes sure the link is up, connecting if it is not. [onDone] is called on this channel's
     * thread with the result (on the caller's thread if the channel has been closed).
     */
    fun connect(onDone: (Boolean) -> Unit) {
        val queued = onLane {
            val ok = try {
                ensure() != null
            } catch (t: Throwable) {
                Log.w(TAG, "$name: connect failed", t)
                false
            }
            onDone(ok)
        }
        if (!queued) onDone(false)
    }

    /**
     * Sends [line] and waits up to [timeoutMs] for its answer. [onReply] is called on this
     * channel's thread with the answer, or null when there was none (on the caller's thread if the
     * channel has been closed).
     */
    fun request(line: String, timeoutMs: Long, onReply: (String?) -> Unit) {
        val queued = onLane {
            val reply = try {
                exchange(line, timeoutMs)
            } catch (t: Throwable) {
                Log.w(TAG, "$name: request failed", t)
                null
            }
            onReply(reply)
        }
        if (!queued) onReply(null)
    }

    /** Ends the conversation for good. Commands already waiting are still sent first. */
    fun close() {
        onLane { live?.let { drop(it) } }
        worker.shutdown()
    }

    /** Runs [task] on the worker thread. Returns false when the channel has been closed. */
    private fun onLane(task: () -> Unit): Boolean {
        return try {
            worker.execute {
                try {
                    task()
                } catch (t: Throwable) {
                    // A caller's callback threw. The lane must keep going for everyone else.
                    Log.w(TAG, "$name: task failed", t)
                }
            }
            true
        } catch (e: RejectedExecutionException) {
            false
        }
    }

    private fun exchange(line: String, timeoutMs: Long): String? {
        val had = live
        var c = ensure() ?: return null
        when (val answer = ask(c, line, timeoutMs)) {
            is Answer.Line -> return answer.text
            Answer.Late -> {
                // Not sent again: the helper may still act on it, and some commands (a key press)
                // must not happen twice.
                drop(c)
                return null
            }
            Answer.Gone -> {
                drop(c)
                // A link that was just made and fails at once will not do better a second time.
                if (c !== had) return null
            }
        }
        // The old link had died without our knowing (the helper was restarted). Nothing ran, so
        // the command goes to the new helper once.
        c = open(address()) ?: return null
        return when (val answer = ask(c, line, timeoutMs)) {
            is Answer.Line -> answer.text
            else -> {
                drop(c)
                null
            }
        }
    }

    /** The link to use, making one if needed. */
    private fun ensure(): Connection? {
        val to = address()
        live?.let { c ->
            // Still good only if nothing arrived unasked and the helper has not announced a new
            // token or port since (which means the one we are joined to has been replaced).
            if (c.inbox.peek() == null && c.port == to.port && c.token == to.token) return c
            drop(c)
        }
        return open(to)
    }

    private fun open(to: Address): Connection? {
        val token = to.token
        if (token == null) {
            // Never told where the helper is. If one is running, it can say so again.
            if (primary) askWho(to.port)
            return null
        }
        val socket = dial(to.port)
        if (socket == null) {
            if (primary && to.port != usualPort) askWho(usualPort)
            return null
        }
        val c = Connection(socket, to.port, token)
        listen(c)
        when (val hello = ask(c, "HELLO $token", timing.helloMs)) {
            is Answer.Line -> {
                val version = HelperWire.helloVersion(hello.text)
                if (version == null) {
                    // Our token is old: this helper was started after the one we knew.
                    c.close()
                    if (primary) askWho(to.port)
                    return null
                }
                if (version != Protocol.VERSION) {
                    Log.w(TAG, "$name: the helper speaks version $version, this app version ${Protocol.VERSION}")
                    c.close()
                    return null
                }
            }
            Answer.Gone -> {
                // Shut out without a word (the helper does that when it has too many clients).
                c.close()
                if (primary) askWho(to.port)
                return null
            }
            Answer.Late -> {
                c.close()
                return null
            }
        }
        var displayInfo: String? = null
        if (primary) {
            when (val info = ask(c, "INFO", timing.infoMs)) {
                is Answer.Line -> displayInfo = HelperWire.details(info.text)
                else -> {
                    c.close()
                    return null
                }
            }
        }
        live = c
        if (primary) {
            Log.i(TAG, "$name: linked to the helper on port ${to.port}")
            onLink(true, displayInfo)
        }
        return c
    }

    /** Sends one line on [c] and waits for the line that answers it. */
    private fun ask(c: Connection, line: String, timeoutMs: Long): Answer {
        // Anything already waiting was not asked for: the socket ended, or the other end spoke out
        // of turn. Either way the next line could not be trusted to belong to this command.
        if (c.inbox.peek() != null) return Answer.Gone
        try {
            val out = c.socket.getOutputStream()
            out.write((line + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
        } catch (e: IOException) {
            return Answer.Gone
        }
        val arrival = try {
            c.inbox.poll(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return Answer.Gone
        }
        return when (arrival) {
            null -> Answer.Late
            is Arrival.Line -> Answer.Line(arrival.text)
            Arrival.End -> Answer.Gone
        }
    }

    /** Starts the thread that reads what the helper sends on [c] until the socket ends. */
    private fun listen(c: Connection) {
        val reader = Thread({
            try {
                val input = BufferedInputStream(c.socket.getInputStream(), READ_BUFFER)
                while (true) {
                    val line = HelperWire.readLine(input, HelperWire.MAX_REPLY_BYTES) ?: break
                    // No room means lines nobody asked for are piling up: not our helper.
                    if (!c.inbox.offer(Arrival.Line(line))) break
                }
            } catch (e: IOException) {
                // Closed from our side, or the helper went away. The same thing to the lane.
            } catch (t: Throwable) {
                Log.w(TAG, "$name: listening stopped", t)
            } finally {
                c.close()
                // If the queue is full the sender finds lines it did not ask for and gives the link up anyway.
                c.inbox.offer(Arrival.End)
                // Tell the lane, so a link that dies while idle is noticed without anything being sent.
                onLane { if (live === c) drop(c) }
            }
        }, "$name-reader")
        reader.isDaemon = true
        reader.start()
    }

    private fun drop(c: Connection) {
        c.close()
        if (live === c) {
            live = null
            if (primary) {
                Log.i(TAG, "$name: the link to the helper is down")
                onLink(false, null)
            }
        }
    }

    private fun dial(port: Int): Socket? {
        val socket = Socket()
        return try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(Protocol.LOOPBACK, port), timing.connectMs)
            socket
        } catch (e: Exception) {
            // Nobody is listening (the usual case: the helper is not running), or the port makes no sense.
            try {
                socket.close()
            } catch (ignored: IOException) {
                // Nothing was open.
            }
            null
        }
    }

    /**
     * Asks whatever helper is listening on [port] (or on the usual port) to announce itself again. The announcement is a
     * broadcast only this app can receive; it brings the token, and the app then connects.
     */
    private fun askWho(port: Int) {
        val now = clockMs()
        if (lastWhoAt != NEVER && now - lastWhoAt < timing.whoGapMs) return
        lastWhoAt = now
        sendWho(port)
        if (port != usualPort) sendWho(usualPort)
    }

    private fun sendWho(port: Int) {
        val socket = dial(port) ?: return
        try {
            socket.soTimeout = timing.whoMs
            val out = socket.getOutputStream()
            out.write("WHO\n".toByteArray(Charsets.UTF_8))
            out.flush()
            // The helper answers once it has started announcing; the answer itself says nothing.
            HelperWire.readLine(socket.getInputStream(), WHO_REPLY_BYTES)
        } catch (e: IOException) {
            // It did not answer. The next try will ask again.
        } finally {
            try {
                socket.close()
            } catch (ignored: IOException) {
                // Already gone.
            }
        }
    }

    /** A clock that never jumps, for spacing the WHOs. */
    private fun clockMs(): Long = System.nanoTime() / 1_000_000L

    private companion object {
        const val TAG = "FrameX"
        const val NEVER = Long.MIN_VALUE
        const val INBOX_ROOM = 4
        const val READ_BUFFER = 4_096
        const val WHO_REPLY_BYTES = 64
    }
}
