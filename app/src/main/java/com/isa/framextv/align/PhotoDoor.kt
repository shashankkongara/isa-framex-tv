package com.isa.framextv.align

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * A tiny web page for the phone, open only while the viewer is taking the photos. The phone gets
 * the page, takes a photo and sends it back over the home network.
 *
 * Only devices in the same network are answered, and only when they know [secret], which is shown
 * on the wall as a QR code. A photo is handed to [onPhoto] and never stored.
 */
class PhotoDoor(
    private val secret: String,
    /** The page, as HTML. */
    private val page: () -> String,
    /** Gets each photo, one at a time, on a thread of its own. The answer is shown on the phone. */
    private val onPhoto: (ByteArray) -> String,
) {
    private var server: ServerSocket? = null

    // Few threads and no queue: whoever comes when all are busy is turned away.
    private val workers = ThreadPoolExecutor(0, MAX_VISITORS, 5, TimeUnit.SECONDS, SynchronousQueue())
    private val one = Any()

    /** Opens the door at [address] and returns the port, or null when that is not possible. */
    @Synchronized
    fun open(address: InetAddress): Int? {
        if (server != null) return null
        val socket = ServerSocket()
        return try {
            socket.bind(InetSocketAddress(address, 0), MAX_VISITORS)
            server = socket
            Thread({ welcome(socket) }, "photo-door").apply { isDaemon = true }.start()
            socket.localPort
        } catch (e: Exception) {
            socket.close()
            null
        }
    }

    @Synchronized
    fun close() {
        runCatching { server?.close() }
        workers.shutdownNow()
    }

    private fun welcome(socket: ServerSocket) {
        while (!socket.isClosed) {
            val visitor = try {
                socket.accept()
            } catch (e: Exception) {
                if (socket.isClosed) return
                Thread.sleep(200)
                continue
            }
            try {
                workers.execute { visitor.use { runCatching { serve(it) } } }
            } catch (e: Exception) {
                runCatching { visitor.close() }
            }
        }
    }

    private fun serve(visitor: Socket) {
        visitor.soTimeout = QUIET_MS
        val from = visitor.inetAddress
        if (!(from.isSiteLocalAddress || from.isLoopbackAddress || from.isLinkLocalAddress)) return
        val input = visitor.getInputStream().buffered()
        val request = line(input)?.split(' ') ?: return
        if (request.size != 3) return
        var length = -1L
        for (i in 0..MAX_HEADERS) {
            val header = line(input) ?: return
            if (header.isEmpty()) break
            if (i == MAX_HEADERS) return
            if (header.startsWith("content-length:", ignoreCase = true)) length = header.substringAfter(':').trim().toLongOrNull() ?: -1
        }
        val (method, path) = request
        val known = path.removePrefix("/").removeSuffix("/photo")
        if (!MessageDigest.isEqual(known.toByteArray(), secret.toByteArray())) return answer(visitor, "404 Not Found", "text/plain", "Not found")
        when {
            method == "GET" && path == "/$secret" -> answer(visitor, "200 OK", "text/html", page())
            method == "POST" && path == "/$secret/photo" -> {
                if (length !in 1..MAX_PHOTO) return answer(visitor, "413 Payload Too Large", "text/plain", "Too large")
                // One photo at a time: a second one waits here, so that two never fill the memory.
                val reply = synchronized(one) {
                    val photo = ByteArray(length.toInt())
                    var got = 0
                    while (got < photo.size) {
                        val n = input.read(photo, got, photo.size - got)
                        if (n < 0) return
                        got += n
                    }
                    onPhoto(photo)
                }
                answer(visitor, "200 OK", "text/plain", reply)
            }
            else -> answer(visitor, "405 Method Not Allowed", "text/plain", "Not allowed")
        }
    }

    private fun answer(visitor: Socket, status: String, type: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        visitor.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII))
            write(bytes)
            flush()
        }
    }

    private fun line(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (out.size() < MAX_LINE) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return out.toString("ISO-8859-1").trimEnd('\r')
            out.write(b)
        }
        return null
    }

    companion object {
        /** Large enough for a 50 megapixel photo. */
        const val MAX_PHOTO = 40L * 1024 * 1024
        private const val MAX_VISITORS = 4
        private const val MAX_HEADERS = 60
        private const val MAX_LINE = 4096
        private const val QUIET_MS = 15_000
    }
}
