package com.isa.framextv.adb

import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Keys shared by the tests; making a 2048-bit RSA key takes a noticeable moment. */
internal object TestKeys {
    /** The app's key. */
    val app: AdbKey by lazy { AdbKey.generate() }

    /** Some other key, which the stand-in bridge may know instead. */
    val stranger: AdbKey by lazy { AdbKey.generate() }

    /** The key the stand-in bridge uses for its own end of a TLS connection. */
    val bridge: AdbKey by lazy { AdbKey.generate() }

    /** The base64 part of the line [AdbKey.adbPublicKey] returns, which is how the bridge keeps keys. */
    fun stored(key: AdbKey): String = key.adbPublicKey().substringBefore(' ')
}

/**
 * A stand-in for Android's debug bridge (adbd), written from the protocol's description and
 * independent of the code under test: it frames and reads messages itself, takes public keys apart
 * the way adbd does, and checks signatures with the key it took apart.
 *
 * It listens on a free loopback port and behaves like the bridge on the classic port, or, with
 * [secure], like the one behind wireless debugging.
 */
internal class FakeAdbd(
    private val secure: Boolean = false,
    /** Send real checksums, like the bridges before Android 9, instead of zero. */
    private val checksums: Boolean = false,
    /** Send the list of allowed keys before a TLS connection, as adbd normally does. */
    private val sendKeyList: Boolean = true,
) : Closeable {

    private val server = ServerSocket(0, 8, LOOPBACK)
    private val random = SecureRandom()

    /** The port to connect to. */
    val port: Int get() = server.localPort

    /** The keys the "viewer" has allowed, as adbd keeps them: the base64 text without the name. */
    val allowed: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet<String>())

    /** What happened, in order. */
    val events = CopyOnWriteArrayList<String>()

    /**
     * The viewer in front of Android's question. Gets the key line that arrived and says after how
     * many milliseconds they allow it, or null for never.
     */
    @Volatile
    var viewer: (String) -> Long? = { null }

    /** The viewer ticks "Always allow". When false, the key is let in this once and not remembered. */
    @Volatile
    var always = true

    /** How long it takes until a key allowed for always is on the list. */
    @Volatile
    var savesAfterMs = 0L

    /** What a shell command prints, in the pieces it arrives in; null when the service is refused. */
    @Volatile
    var shell: (String) -> List<ByteArray>? = { emptyList() }

    /** When false, the bridge accepts connections and then says nothing at all. */
    @Volatile
    var answering = true

    /** When set, sent instead of a proper first answer. */
    @Volatile
    var garbage: ByteArray? = null

    /** When true, the first AUTH message carries a wrong checksum. */
    @Volatile
    var damageChallenge = false

    init {
        Thread({
            while (true) {
                val socket = try {
                    server.accept()
                } catch (e: IOException) {
                    break
                }
                Thread({
                    try {
                        socket.soTimeout = SOCKET_TIMEOUT_MS
                        serve(socket)
                    } catch (e: IOException) {
                        events.add("connection ended: ${e.javaClass.simpleName}")
                    } catch (e: IllegalStateException) {
                        events.add("VIOLATION ${e.message}")
                    } finally {
                        runCatching { socket.close() }
                    }
                }, "fake-adbd-client").apply { isDaemon = true }.start()
            }
        }, "fake-adbd").apply { isDaemon = true }.start()
    }

    override fun close() {
        runCatching { server.close() }
    }

    /** The rules of the protocol the client broke; empty when it behaved. */
    val violations: List<String> get() = events.filter { it.startsWith("VIOLATION") }

    private class Message(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    private inner class Wire(private val input: InputStream, private val output: OutputStream) {
        fun send(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0), damaged: Boolean = false) {
            val sum = payload.sumOf { it.toInt() and 0xff }
            val check = when {
                damaged -> sum + 1
                checksums -> sum
                else -> 0
            }
            val frame = ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            frame.putInt(command).putInt(arg0).putInt(arg1).putInt(payload.size).putInt(check).putInt(command xor -1)
            frame.put(payload)
            output.write(frame.array())
            output.flush()
        }

        fun read(): Message {
            val data = DataInputStream(input)
            val header = ByteArray(24)
            data.readFully(header)
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val command = buffer.int
            val arg0 = buffer.int
            val arg1 = buffer.int
            val length = buffer.int
            val check = buffer.int
            val magic = buffer.int
            check(magic == command xor -1) { "bad magic" }
            check(length in 0..MAX_PAYLOAD) { "payload of $length bytes" }
            val payload = ByteArray(length)
            data.readFully(payload)
            // Bridges before Android 9 insist on the checksum, so a client must always send a true one.
            check(check == payload.sumOf { it.toInt() and 0xff }) { "bad checksum" }
            return Message(command, arg0, arg1, payload)
        }
    }

    private fun serve(socket: Socket) {
        var wire = Wire(socket.getInputStream(), socket.getOutputStream())
        val hello = wire.read()
        check(hello.command == CNXN) { "first message is not CNXN" }
        events.add("CNXN version=%08x max=%d banner=%s".format(hello.arg0, hello.arg1, printable(hello.payload)))
        garbage?.let {
            socket.getOutputStream().write(it)
            socket.getOutputStream().flush()
            waitForEnd(socket)
            return
        }
        if (!answering) {
            waitForEnd(socket)
            return
        }
        if (secure) {
            wire.send(STLS, STLS_VERSION, 0)
            val reply = wire.read()
            check(reply.command == STLS && reply.arg0 == STLS_VERSION) { "no STLS in answer to STLS" }
            val tls = serverContext().socketFactory.createSocket(socket, null, socket.port, true) as SSLSocket
            tls.useClientMode = false
            tls.needClientAuth = true
            tls.enabledProtocols = arrayOf("TLSv1.3")
            try {
                tls.startHandshake()
            } catch (e: IOException) {
                events.add("TLS refused")
                runCatching { tls.close() }
                return
            }
            events.add("TLS ${tls.session.protocol}")
            wire = Wire(tls.inputStream, tls.outputStream)
        } else if (!classicAuth(wire, socket)) {
            return
        }
        wire.send(CNXN, VERSION, MAX_PAYLOAD, BANNER.toByteArray())
        var nextId = 100
        while (true) {
            val message = try {
                wire.read()
            } catch (e: EOFException) {
                events.add("closed")
                return
            }
            when (message.command) {
                OPEN -> {
                    check(message.arg0 != 0 && message.arg1 == 0) { "OPEN with ids ${message.arg0}, ${message.arg1}" }
                    check(message.payload.lastOrNull() == 0.toByte()) { "service name without its zero byte" }
                    val service = String(message.payload, 0, message.payload.size - 1, Charsets.UTF_8)
                    events.add("OPEN $service")
                    val printed = if (service.startsWith("shell:")) shell(service.removePrefix("shell:")) else null
                    if (printed == null) {
                        wire.send(CLSE, 0, message.arg0)
                        continue
                    }
                    val id = nextId++
                    wire.send(OKAY, id, message.arg0)
                    for (piece in printed) {
                        wire.send(WRTE, id, message.arg0, piece)
                        // adbd sends nothing more on a stream until the last piece has been acknowledged.
                        val ack = wire.read()
                        check(ack.command == OKAY && ack.arg0 == message.arg0 && ack.arg1 == id) {
                            val got = "${ack.command.toString(16)}(${ack.arg0}, ${ack.arg1})"
                            "expected OKAY(${message.arg0}, $id), got $got"
                        }
                    }
                    wire.send(CLSE, id, message.arg0)
                }

                CLSE -> events.add("CLSE(${message.arg0}, ${message.arg1})")
                else -> error("unexpected message ${message.command.toString(16)}")
            }
        }
    }

    /** The classic exchange: challenge, signature, and if need be the public key and the viewer. */
    private fun classicAuth(wire: Wire, socket: Socket): Boolean {
        var token = ByteArray(TOKEN_SIZE).also { random.nextBytes(it) }
        wire.send(AUTH, AUTH_TOKEN, 0, token, damaged = damageChallenge)
        while (true) {
            val message = try {
                wire.read()
            } catch (e: EOFException) {
                events.add("closed during AUTH")
                return false
            }
            check(message.command == AUTH) { "expected AUTH" }
            when (message.arg0) {
                AUTH_SIGNATURE -> {
                    if (synchronized(allowed) { allowed.any { signed(it, token, message.payload) } }) {
                        events.add("signature accepted")
                        return true
                    }
                    events.add("signature refused")
                    token = ByteArray(TOKEN_SIZE).also { random.nextBytes(it) }
                    wire.send(AUTH, AUTH_TOKEN, 0, token)
                }

                AUTH_RSAPUBLICKEY -> {
                    check(message.payload.lastOrNull() == 0.toByte()) { "public key without its zero byte" }
                    val line = String(message.payload, 0, message.payload.size - 1, Charsets.US_ASCII)
                    events.add("public key ${line.substringAfter(' ')}")
                    val keySize = Base64.getDecoder().decode(line.substringBefore(' ')).size
                    check(keySize == ANDROID_KEY_SIZE) { "public key of $keySize bytes" }
                    val wait = viewer(line)
                    if (wait == null) {
                        waitForEnd(socket)
                        return false
                    }
                    Thread.sleep(wait)
                    if (always) {
                        val key = line.substringBefore(' ')
                        if (savesAfterMs == 0L) {
                            allowed.add(key)
                        } else {
                            Thread {
                                Thread.sleep(savesAfterMs)
                                allowed.add(key)
                            }.apply { isDaemon = true }.start()
                        }
                    }
                    events.add("viewer allowed")
                    return true
                }

                else -> error("AUTH of kind ${message.arg0}")
            }
        }
    }

    /** Reads until the client goes away. */
    private fun waitForEnd(socket: Socket) {
        socket.soTimeout = 0
        try {
            while (socket.getInputStream().read() >= 0) Unit
        } catch (e: IOException) {
            // Gone.
        }
        events.add("closed")
    }

    /** What adbd's RSA_verify(NID_sha1, token, signature, key) decides. */
    private fun signed(storedKey: String, token: ByteArray, signature: ByteArray): Boolean {
        return try {
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.DECRYPT_MODE, decode(storedKey))
            cipher.doFinal(signature).contentEquals(SHA1_DIGEST_INFO + token)
        } catch (e: Exception) {
            false
        }
    }

    private fun serverContext(): SSLContext {
        val bridge = TestKeys.bridge
        val store = KeyStore.getInstance("PKCS12")
        store.load(null, null)
        store.setKeyEntry("bridge", bridge.privateKey, PASSWORD, arrayOf(bridge.certificate))
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keys.init(store, PASSWORD)
        val context = SSLContext.getInstance("TLSv1.3")
        context.init(keys.keyManagers, arrayOf(KeyList()), null)
        return context
    }

    /** Lets a client in when its certificate is for an allowed key, as adbd's adbd_tls_verify_cert does. */
    private inner class KeyList : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?) {
            val shown = Base64.getEncoder().encodeToString(AdbKey.androidPublicKey(chain[0].publicKey as RSAPublicKey))
            if (shown !in allowed) throw CertificateException("unknown key")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?) {
            throw CertificateException("not a client")
        }

        /** One made-up issuer per allowed key, named after the key's fingerprint, as adbd makes them. */
        override fun getAcceptedIssuers(): Array<X509Certificate> {
            if (!sendKeyList) return emptyArray()
            val bridge = TestKeys.bridge
            return synchronized(allowed) { allowed.toList() }.map { stored ->
                val info = AdbCertificate.publicKeyInfo(decode(stored))
                val fingerprint = java.security.MessageDigest.getInstance("SHA-256").digest(info)
                    .joinToString("") { "%02X".format(it.toInt() and 0xff) }
                val name = AdbCertificate.name(organization = "AdbKey-0", commonName = fingerprint)
                AdbCertificate.selfSigned(bridge.privateKey, bridge.publicKey, name)
            }.toTypedArray()
        }
    }

    companion object {
        val LOOPBACK: InetAddress = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))

        const val BANNER = "device::ro.product.name=fake;ro.product.model=Fake;features=shell_v2,cmd"

        /** What a real shell prints for commands that print nothing themselves: the status line, if asked for. */
        val QUIET_SHELL: (String) -> List<ByteArray>? = { command ->
            if (command.endsWith("echo framex-status=\$?")) listOf("framex-status=0\n".toByteArray()) else emptyList()
        }

        private const val CNXN = 0x4e584e43
        private const val AUTH = 0x48545541
        private const val STLS = 0x534c5453
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val WRTE = 0x45545257
        private const val CLSE = 0x45534c43
        private const val VERSION = 0x01000001
        private const val STLS_VERSION = 0x01000000
        private const val MAX_PAYLOAD = 1024 * 1024
        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_RSAPUBLICKEY = 3
        private const val TOKEN_SIZE = 20
        private const val ANDROID_KEY_SIZE = 524
        private const val SOCKET_TIMEOUT_MS = 10_000
        private val PASSWORD = "fake".toCharArray()
        private val SHA1_DIGEST_INFO = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        )

        /**
         * Takes a stored key apart the way adbd's android_pubkey_decode does: the modulus is the
         * 256 little-endian bytes after the first two words, the exponent the last word.
         */
        fun decode(stored: String): RSAPublicKey {
            val bytes = Base64.getDecoder().decode(stored)
            require(bytes.size == ANDROID_KEY_SIZE)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(buffer.getInt(0) == 64)
            val modulus = BigInteger(1, bytes.copyOfRange(8, 264).reversedArray())
            val exponent = BigInteger.valueOf(buffer.getInt(520).toLong() and 0xffffffffL)
            return KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent)) as RSAPublicKey
        }

        /** A port on which nothing listens. */
        fun closedPort(): Int = ServerSocket(0, 1, LOOPBACK).use { it.localPort }

        private fun printable(bytes: ByteArray): String =
            String(bytes, Charsets.US_ASCII).replace("\u0000", "\\0")
    }
}
