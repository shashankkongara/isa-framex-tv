package com.isa.framextv.engine

import com.isa.framextv.helper.Protocol
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A stand-in for the helper process, for tests: it listens on a real socket on this machine and
 * speaks the helper's protocol (WHO, HELLO with a token, then one answer line per command).
 *
 * @param token the token it accepts in HELLO.
 * @param version the protocol version it reports.
 * @param answer what to say to each command after HELLO. Null means say nothing; the text may hold
 *   a line break to send more than one line; [HANG_UP] closes the connection without answering.
 */
internal class FakeHelper(
    val token: String,
    private val version: Int = Protocol.VERSION,
    private val answer: (String) -> String? = { line -> if (line == "INFO") "OK $DISPLAY" else "OK" },
) : Closeable {

    private val server = ServerSocket(0, 16, Protocol.LOOPBACK)
    private val open = CopyOnWriteArrayList<Socket>()

    /** The port it listens on, chosen by the system so that tests running side by side never collide. */
    val port: Int get() = server.localPort

    /** Every command received, in order. A HELLO shows as "HELLO ok" or "HELLO bad" so tokens stay out of failure messages. */
    val heard = LinkedBlockingQueue<String>()

    /** How many connections were accepted so far. */
    val connections = AtomicInteger()

    init {
        thread(isDaemon = true, name = "fake-helper") {
            while (true) {
                val socket = try {
                    server.accept()
                } catch (e: IOException) {
                    break
                }
                connections.incrementAndGet()
                open.add(socket)
                thread(isDaemon = true, name = "fake-helper-client") {
                    try {
                        serve(socket)
                    } catch (e: IOException) {
                        // The client hung up.
                    } finally {
                        runCatching { socket.close() }
                        open.remove(socket)
                    }
                }
            }
        }
    }

    private fun serve(socket: Socket) {
        val input = BufferedInputStream(socket.getInputStream())
        val output = socket.getOutputStream()
        fun say(text: String) {
            output.write((text + "\n").toByteArray(Charsets.UTF_8))
            output.flush()
        }

        val first = HelperWire.readLine(input, 512) ?: return
        if (first == "WHO") {
            heard.put("WHO")
            say("OK")
            return
        }
        if (first != "HELLO $token") {
            heard.put("HELLO bad")
            say("ERR bad token")
            return
        }
        heard.put("HELLO ok")
        say("OK $version sdk=34 uid=2000")
        while (true) {
            val line = HelperWire.readLine(input, 512) ?: return
            heard.put(line)
            val reply = answer(line) ?: continue
            if (reply == HANG_UP) return
            say(reply)
        }
    }

    /** Cuts every open connection, as when the helper process is killed. It keeps listening, like a helper started again. */
    fun cutConnections() {
        for (socket in open) runCatching { socket.close() }
    }

    /** How many connections are open right now. */
    fun openConnections(): Int = open.size

    /** Stops listening and cuts every connection. */
    override fun close() {
        runCatching { server.close() }
        cutConnections()
    }

    companion object {
        const val DISPLAY = "logical=1920x1080 physical=3840x2160 rotation=0 display=1"
        const val HANG_UP = "<hang up>"
    }
}
