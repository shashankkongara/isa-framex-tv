package com.isa.framextv.adb

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Why talking to Android's debug bridge did not work. The [kind] decides what the app does next. */
internal class AdbException(val kind: Kind, message: String, cause: Throwable? = null) : IOException(message, cause) {

    /** The ways it can go wrong. */
    enum class Kind {
        /** Nothing is listening at that address. */
        UNREACHABLE,

        /** No answer came in time. */
        TIMEOUT,

        /** Android asked the viewer whether to allow debugging and got no yes in time. */
        NOT_ALLOWED,

        /** Android does not know this app's key, and the viewer may not be asked now. */
        KEY_REFUSED,

        /** The secure way in turned this app's key down: it is not in Android's list of allowed keys. */
        TLS_REFUSED,

        /** The secure connection broke although Android lists this app's key. */
        TLS_FAILED,

        /** Android wants a secure connection and this device or app cannot make one. */
        TLS_UNAVAILABLE,

        /** The other end sent something that is not the debug bridge's language. */
        PROTOCOL,

        /** The bridge would not run the one command asked for; the connection itself is fine. */
        SERVICE_REFUSED,

        /** The connection dropped. */
        BROKEN,

        /** Somebody called cancel. */
        CANCELLED,
    }
}

/**
 * One message of the debug bridge's protocol: a header of six little-endian 32-bit numbers
 * (command, two arguments, payload length, payload checksum, and the command with every bit
 * flipped as a sanity check), followed by the payload.
 */
internal class AdbMessage(
    /** One of the command constants below. */
    val command: Int,
    /** First argument; its meaning depends on the command. */
    val arg0: Int,
    /** Second argument. */
    val arg1: Int,
    /** The bytes that follow the header; may be empty. */
    val payload: ByteArray = NO_PAYLOAD,
) {

    /** The message as it goes over the wire. */
    fun encode(): ByteArray {
        val out = ByteBuffer.allocate(HEADER_SIZE + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(command)
        out.putInt(arg0)
        out.putInt(arg1)
        out.putInt(payload.size)
        // Newer bridges ignore the checksum, older ones insist on it; a correct one suits both.
        out.putInt(checksum(payload))
        out.putInt(command.inv())
        out.put(payload)
        return out.array()
    }

    /** The header of a message that is arriving, read before its payload. */
    class Header(
        /** The command. */
        val command: Int,
        /** First argument. */
        val arg0: Int,
        /** Second argument. */
        val arg1: Int,
        /** How many payload bytes follow. */
        val length: Int,
        private val check: Int,
    ) {
        /** The whole message, once [payload] has been read. Throws if the payload does not fit the header. */
        fun with(payload: ByteArray): AdbMessage {
            if (payload.size != length) throw AdbException(AdbException.Kind.PROTOCOL, "payload cut short")
            // A bridge that skips checksums (Android 9 and later) sends zero in their place.
            if (check != 0 && check != checksum(payload)) {
                throw AdbException(AdbException.Kind.PROTOCOL, "damaged ${name(command)} message")
            }
            return AdbMessage(command, arg0, arg1, payload)
        }
    }

    companion object {
        /** Size of the header in bytes. */
        const val HEADER_SIZE = 24

        /** "Hello": protocol version, largest payload accepted, and a line about who is speaking. */
        const val CNXN = 0x4e584e43

        /** Proof of identity: a challenge, a signature or a public key, told apart by the first argument. */
        const val AUTH = 0x48545541

        /** "Switch to a secure (TLS) connection now." */
        const val STLS = 0x534c5453

        /** Open a stream to the service named in the payload. */
        const val OPEN = 0x4e45504f

        /** "Ready": the stream is open, or the last piece of data has been taken. */
        const val OKAY = 0x59414b4f

        /** A piece of data for a stream. */
        const val WRTE = 0x45545257

        /** The stream is closed. */
        const val CLSE = 0x45534c43

        /** The protocol version this app speaks. */
        const val VERSION = 0x01000001

        /** The version number that goes with [STLS]. */
        const val STLS_VERSION = 0x01000000

        /** The largest payload this app accepts, which it also tells the bridge. */
        const val MAX_PAYLOAD = 256 * 1024

        /** [AUTH] first argument: the payload is a challenge to sign. */
        const val AUTH_TOKEN = 1

        /** [AUTH] first argument: the payload is the signed challenge. */
        const val AUTH_SIGNATURE = 2

        /** [AUTH] first argument: the payload is a public key the viewer is to be asked about. */
        const val AUTH_RSAPUBLICKEY = 3

        private val NO_PAYLOAD = ByteArray(0)

        /** The protocol's checksum: all payload bytes added up as unsigned numbers. */
        fun checksum(payload: ByteArray): Int = payload.sumOf { it.toInt() and 0xff }

        /**
         * Reads the [HEADER_SIZE] bytes of a header. Throws when they cannot be the start of a
         * message, or announce a payload larger than [maxPayload].
         */
        fun header(bytes: ByteArray, maxPayload: Int = MAX_PAYLOAD): Header {
            if (bytes.size != HEADER_SIZE) throw AdbException(AdbException.Kind.PROTOCOL, "header cut short")
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val command = buffer.int
            val arg0 = buffer.int
            val arg1 = buffer.int
            val length = buffer.int
            val check = buffer.int
            val magic = buffer.int
            if (magic != command.inv()) throw AdbException(AdbException.Kind.PROTOCOL, "not a debug bridge message")
            if (length < 0 || length > maxPayload) {
                throw AdbException(AdbException.Kind.PROTOCOL, "${name(command)} message too large")
            }
            return Header(command, arg0, arg1, length, check)
        }

        /** The four letters a command number spells, for the log. */
        fun name(command: Int): String {
            val letters = CharArray(4) { i -> (command ushr (8 * i) and 0xff).toChar() }
            return if (letters.all { it in 'A'..'Z' }) String(letters) else "0x" + Integer.toHexString(command)
        }
    }
}
