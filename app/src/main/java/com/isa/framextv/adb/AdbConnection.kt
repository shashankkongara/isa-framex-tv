package com.isa.framextv.adb

import com.isa.framextv.adb.AdbException.Kind
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import javax.net.ssl.SSLException

/**
 * One connection to Android's debug bridge, speaking the protocol the adb program on a computer
 * speaks. It does the one thing this app needs: say hello, prove who it is, and run shell commands.
 *
 * Saying hello goes one of two ways, and the bridge picks which:
 *  - classic: the bridge sends 20 random bytes, this app signs them with its [AdbKey]. If the
 *    bridge does not know the key it asks again; this app then sends the public key and Android
 *    asks the viewer on screen whether to allow it.
 *  - secure (Android 11 and later, "wireless debugging"): the bridge asks for TLS, and lets this
 *    app in when the certificate it shows is for a key the viewer has allowed before.
 *
 * Use: [connect], then [handshake], then [shell] as often as needed, then [close], all from one
 * thread. Only [cancel] may come from another thread. Every failure is an [AdbException].
 */
internal class AdbConnection(
    private val key: AdbKey,
    private val timing: Timing = Timing(),
    /** False where a secure connection cannot be made (TLS 1.3 needs Android 10). */
    private val tlsAllowed: Boolean = true,
) : Closeable {

    /** How long each wait may last, in milliseconds. */
    class Timing(
        /** For the connection to open. Short, because the bridge is on this very device. */
        val connectMs: Int = 1_500,
        /** For each answer from the bridge while saying hello. */
        val replyMs: Long = 10_000,
        /** For the viewer to answer Android's question. */
        val allowMs: Long = 60_000,
    )

    @Volatile
    private var cancelled = false

    /** The socket as opened. Kept apart from [link] so that [cancel] always has something safe to close. */
    @Volatile
    private var plain: Socket? = null

    /** What is read from and written to: [plain] at first, the TLS socket around it after the switch. */
    private var link: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    private var tls: AdbTls? = null

    /** Android is showing its question to the viewer. */
    private var asking = false
    private var online = false

    /** Set by any failure that leaves the two ends out of step. */
    private var unusable = false
    private var nextStream = 1

    /** True once the bridge has asked for TLS, which then carries everything that follows. */
    val secure: Boolean get() = tls != null

    /** What the bridge said about itself in its hello ("device::ro.product.name=..."); empty before that. */
    var banner: String = ""
        private set

    /** Opens the connection to the bridge at [address] and [port]. */
    fun connect(address: InetAddress, port: Int) {
        try {
            val socket = Socket()
            // Published before connecting, so that cancel() can cut the attempt short.
            plain = socket
            if (cancelled) throw AdbException(Kind.CANCELLED, "stopped")
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(address, port), timing.connectMs)
            } catch (e: IOException) {
                throw if (cancelled) e else AdbException(Kind.UNREACHABLE, "nothing answers on port $port", e)
            }
            link = socket
            input = socket.getInputStream()
            output = socket.getOutputStream()
        } catch (e: IOException) {
            throw failed(e)
        }
    }

    /**
     * Says hello and proves who this app is. When the bridge does not know the key, [mayAsk] decides
     * whether Android may put its "Allow debugging?" question to the viewer; if so, [onAsking] is
     * called once the question is on its way, and this waits for the answer.
     */
    fun handshake(mayAsk: () -> Boolean, onAsking: () -> Unit) {
        try {
            if (unusable || link == null) throw AdbException(Kind.BROKEN, "not connected")
            send(AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, HELLO))
            var signed = false
            var deadline = deadlineIn(timing.replyMs)
            while (!online) {
                val message = read(deadline)
                when (message.command) {
                    AdbMessage.CNXN -> {
                        banner = String(message.payload, Charsets.UTF_8).trimEnd('\u0000')
                        asking = false
                        online = true
                    }

                    AdbMessage.STLS -> {
                        startTls()
                        deadline = deadlineIn(timing.replyMs)
                    }

                    AdbMessage.AUTH -> {
                        // Over TLS the certificate has already said who this is, and the bridge sends no challenge.
                        if (tls != null || message.arg0 != AdbMessage.AUTH_TOKEN) continue
                        if (message.payload.size != AdbKey.TOKEN_SIZE) {
                            throw AdbException(Kind.PROTOCOL, "challenge of ${message.payload.size} bytes")
                        }
                        if (!signed) {
                            signed = true
                            val signature = key.signToken(message.payload)
                            send(AdbMessage(AdbMessage.AUTH, AdbMessage.AUTH_SIGNATURE, 0, signature))
                            deadline = deadlineIn(timing.replyMs)
                        } else if (!asking) {
                            // A second challenge is the bridge's way of saying it does not know the key.
                            if (!mayAsk()) throw AdbException(Kind.KEY_REFUSED, KEY_UNKNOWN)
                            // The bridge reads the key as text that ends with a zero byte.
                            val publicKey = (key.adbPublicKey() + "\u0000").toByteArray(Charsets.US_ASCII)
                            send(AdbMessage(AdbMessage.AUTH, AdbMessage.AUTH_RSAPUBLICKEY, 0, publicKey))
                            asking = true
                            onAsking()
                            deadline = deadlineIn(timing.allowMs)
                        }
                        // Any further challenge changes nothing: the question is on screen and the viewer has the word.
                    }
                }
            }
        } catch (e: IOException) {
            throw failed(e)
        }
    }

    /**
     * Runs [command] in a shell on the device, as the shell user, and returns everything it printed
     * (output and errors together, at most [MAX_OUTPUT] bytes) once it has finished. [timeoutMs]
     * limits the whole run.
     */
    fun shell(command: String, timeoutMs: Long): String {
        try {
            if (unusable || !online) throw AdbException(Kind.BROKEN, "not connected")
            // Each stream gets a number of its own, so a late message about an old one cannot be mistaken.
            val local = nextStream++
            val deadline = deadlineIn(timeoutMs)
            val printed = ByteArrayOutputStream()
            var remote = 0
            // The bridge reads the service name as text that ends with a zero byte.
            send(AdbMessage(AdbMessage.OPEN, local, 0, "shell:$command\u0000".toByteArray(Charsets.UTF_8)))
            while (true) {
                val message = read(deadline)
                // Every message about a stream carries the sender's number first and ours second.
                if (message.arg1 != local) continue
                when (message.command) {
                    AdbMessage.OKAY -> if (remote == 0) remote = message.arg0

                    AdbMessage.WRTE -> {
                        if (remote == 0 || message.arg0 != remote) {
                            throw AdbException(Kind.PROTOCOL, "data for a stream that is not open")
                        }
                        val room = MAX_OUTPUT - printed.size()
                        if (room > 0) printed.write(message.payload, 0, minOf(room, message.payload.size))
                        // The bridge holds the next piece back until this one has been acknowledged.
                        send(AdbMessage(AdbMessage.OKAY, local, remote))
                    }

                    AdbMessage.CLSE -> {
                        // Closed before it was ever opened: the bridge would not start the service.
                        if (remote == 0) {
                            throw AdbException(Kind.SERVICE_REFUSED, "the debug bridge would not run the command")
                        }
                        return String(printed.toByteArray(), Charsets.UTF_8)
                    }
                }
            }
        } catch (e: IOException) {
            throw failed(e)
        }
    }

    /**
     * Gives up whatever is in progress. Safe from any thread: it only marks the connection and
     * closes the plain socket, which makes a blocked read or write on the owning thread fail.
     */
    fun cancel() {
        cancelled = true
        closeQuietly(plain)
    }

    /** Closes the connection. The bridge needs no goodbye. */
    override fun close() {
        unusable = true
        closeQuietly(link)
        closeQuietly(plain)
    }

    private fun startTls() {
        if (tls != null) throw AdbException(Kind.PROTOCOL, "asked for a secure connection twice")
        if (!tlsAllowed) throw AdbException(Kind.TLS_UNAVAILABLE, "the debug bridge wants a secure connection")
        val socket = plain ?: throw AdbException(Kind.BROKEN, "not connected")
        // Agree by echoing the request; the TLS greeting then starts on the same socket.
        send(AdbMessage(AdbMessage.STLS, AdbMessage.STLS_VERSION, 0))
        val session = AdbTls(key)
        tls = session
        val secured = try {
            session.secure(socket, timing.replyMs.toInt())
        } catch (e: GeneralSecurityException) {
            throw AdbException(Kind.TLS_UNAVAILABLE, "no TLS 1.3 on this device", e)
        }
        link = secured
        input = secured.inputStream
        output = secured.outputStream
    }

    /**
     * True while a failure may be the bridge turning this app's certificate down. With TLS 1.3 this
     * side can be done before the bridge has looked at the certificate, so a key the bridge does not
     * know shows as an error while the secure connection is still being set up, or only on the
     * first read after that, depending on who is quicker.
     */
    private fun awaitingVerdict(): Boolean = tls?.certificateShown == true && !online

    private fun send(message: AdbMessage) {
        val stream = output ?: throw AdbException(Kind.BROKEN, "not connected")
        stream.write(message.encode())
        stream.flush()
    }

    private fun read(deadline: Long): AdbMessage {
        val header = ByteArray(AdbMessage.HEADER_SIZE)
        readFully(header, deadline)
        val start = AdbMessage.header(header)
        val payload = ByteArray(start.length)
        readFully(payload, deadline)
        return start.with(payload)
    }

    private fun readFully(target: ByteArray, deadline: Long) {
        val socket = link ?: throw AdbException(Kind.BROKEN, "not connected")
        val stream = input ?: throw AdbException(Kind.BROKEN, "not connected")
        var done = 0
        while (done < target.size) {
            val leftMs = (deadline - System.nanoTime()) / NANOS_PER_MS
            if (leftMs <= 0) throw SocketTimeoutException("no answer in time")
            socket.soTimeout = leftMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val count = stream.read(target, done, target.size - done)
            if (count < 0) throw EOFException("the debug bridge closed the connection")
            done += count
        }
    }

    /** Turns any failure into the [AdbException] that says what it means for the caller. */
    private fun failed(e: IOException): AdbException {
        val result = when {
            cancelled ->
                if (e is AdbException && e.kind == Kind.CANCELLED) e else AdbException(Kind.CANCELLED, "stopped", e)
            e is AdbException -> e
            e is SocketTimeoutException ->
                if (asking) {
                    AdbException(Kind.NOT_ALLOWED, "nobody allowed debugging in time", e)
                } else {
                    AdbException(Kind.TIMEOUT, "the debug bridge did not answer in time", e)
                }
            awaitingVerdict() && tls?.keyListed != true ->
                // The bridge gives no reason: it sends a TLS alert or just drops the connection.
                AdbException(Kind.TLS_REFUSED, KEY_UNKNOWN, e)
            e is SSLException -> AdbException(Kind.TLS_FAILED, "the secure connection broke", e)
            else -> AdbException(Kind.BROKEN, "the connection to the debug bridge broke", e)
        }
        // A command the bridge would not run leaves the connection in step; everything else does not.
        if (result.kind != Kind.SERVICE_REFUSED) unusable = true
        return result
    }

    private fun deadlineIn(ms: Long): Long = System.nanoTime() + ms * NANOS_PER_MS

    private fun closeQuietly(socket: Socket?) {
        try {
            socket?.close()
        } catch (e: IOException) {
            // Closing is the goal; a socket that is already gone has reached it.
        }
    }

    companion object {
        /** The most output [shell] keeps from one command, in bytes. More is read and dropped. */
        const val MAX_OUTPUT = 64 * 1024

        private const val NANOS_PER_MS = 1_000_000L
        private const val KEY_UNKNOWN = "the debug bridge does not know this app's key"

        /**
         * Who is speaking: a "host" (the computer's role), with no optional features asked for,
         * because the plain shell service needs none. Ends with a zero byte, which the oldest
         * bridges this app supports rely on.
         */
        private val HELLO = "host::\u0000".toByteArray(Charsets.US_ASCII)
    }
}
