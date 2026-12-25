package com.isa.framextv.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class AdbMessageTest {

    private fun bytes(hex: String): ByteArray =
        hex.filterNot { it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun protocolError(block: () -> Unit) {
        try {
            block()
            fail("expected a protocol error")
        } catch (e: AdbException) {
            assertEquals(AdbException.Kind.PROTOCOL, e.kind)
        }
    }

    @Test
    fun helloMatchesTheBytesAdbSends() {
        // The opening message of the classic protocol, as every description of it shows it:
        // CNXN, version 0x01000000, 4096 bytes at most, "host::" and a zero byte.
        val message = AdbMessage(AdbMessage.CNXN, 0x01000000, 4096, "host::\u0000".toByteArray())
        val expected = bytes(
            """
            43 4e 58 4e   00 00 00 01   00 10 00 00
            07 00 00 00   32 02 00 00   bc b1 a7 b1
            68 6f 73 74 3a 3a 00
            """,
        )
        assertArrayEquals(expected, message.encode())
    }

    @Test
    fun commandsSpellTheirNamesOnTheWire() {
        val names = mapOf(
            AdbMessage.CNXN to "CNXN", AdbMessage.AUTH to "AUTH", AdbMessage.STLS to "STLS", AdbMessage.OPEN to "OPEN",
            AdbMessage.OKAY to "OKAY", AdbMessage.WRTE to "WRTE", AdbMessage.CLSE to "CLSE",
        )
        for ((command, name) in names) {
            assertEquals(name, String(AdbMessage(command, 0, 0).encode(), 0, 4, Charsets.US_ASCII))
            assertEquals(name, AdbMessage.name(command))
        }
        assertEquals("0x1020304", AdbMessage.name(0x01020304))
    }

    @Test
    fun headerIsSixLittleEndianWords() {
        val encoded = AdbMessage(AdbMessage.WRTE, 0x11223344, -2, byteArrayOf(1, 2, -1)).encode()
        assertEquals(AdbMessage.HEADER_SIZE + 3, encoded.size)
        assertArrayEquals(bytes("57 52 54 45"), encoded.copyOfRange(0, 4))
        assertArrayEquals(bytes("44 33 22 11"), encoded.copyOfRange(4, 8))
        assertArrayEquals(bytes("fe ff ff ff"), encoded.copyOfRange(8, 12))
        assertArrayEquals(bytes("03 00 00 00"), encoded.copyOfRange(12, 16))
        // 1 + 2 + 255: bytes count as unsigned.
        assertArrayEquals(bytes("02 01 00 00"), encoded.copyOfRange(16, 20))
        // The command with every bit flipped.
        assertArrayEquals(bytes("a8 ad ab ba"), encoded.copyOfRange(20, 24))
        assertArrayEquals(byteArrayOf(1, 2, -1), encoded.copyOfRange(24, 27))
    }

    @Test
    fun checksumAddsUpUnsignedBytes() {
        assertEquals(0, AdbMessage.checksum(ByteArray(0)))
        assertEquals(0x232, AdbMessage.checksum("host::\u0000".toByteArray()))
        assertEquals(4 * 255, AdbMessage.checksum(byteArrayOf(-1, -1, -1, -1)))
    }

    @Test
    fun whatIsEncodedCanBeReadBack() {
        val payload = ByteArray(1000) { (it * 7).toByte() }
        val encoded = AdbMessage(AdbMessage.OPEN, 7, 0, payload).encode()
        val header = AdbMessage.header(encoded.copyOfRange(0, AdbMessage.HEADER_SIZE))
        assertEquals(AdbMessage.OPEN, header.command)
        assertEquals(7, header.arg0)
        assertEquals(0, header.arg1)
        assertEquals(1000, header.length)
        val message = header.with(encoded.copyOfRange(AdbMessage.HEADER_SIZE, encoded.size))
        assertArrayEquals(payload, message.payload)
    }

    @Test
    fun aHeaderWithTheWrongMagicIsRefused() {
        val encoded = AdbMessage(AdbMessage.OKAY, 1, 2).encode()
        encoded[20] = (encoded[20] + 1).toByte()
        protocolError { AdbMessage.header(encoded) }
        protocolError { AdbMessage.header(ByteArray(AdbMessage.HEADER_SIZE)) }
        protocolError { AdbMessage.header(ByteArray(AdbMessage.HEADER_SIZE - 1)) }
    }

    @Test
    fun aPayloadLargerThanAgreedIsRefused() {
        val header = AdbMessage(AdbMessage.WRTE, 1, 2, ByteArray(101)).encode().copyOfRange(0, AdbMessage.HEADER_SIZE)
        assertEquals(101, AdbMessage.header(header, maxPayload = 101).length)
        protocolError { AdbMessage.header(header, maxPayload = 100) }
        // A length with the top bit set would be negative as a number.
        header[15] = 0x80.toByte()
        protocolError { AdbMessage.header(header) }
    }

    @Test
    fun aZeroChecksumMeansNotChecked() {
        // Android 9 and later send zero where the checksum used to be.
        val encoded = AdbMessage(AdbMessage.WRTE, 1, 2, byteArrayOf(5, 6)).encode()
        for (i in 16 until 20) encoded[i] = 0
        val header = AdbMessage.header(encoded.copyOfRange(0, AdbMessage.HEADER_SIZE))
        assertArrayEquals(byteArrayOf(5, 6), header.with(byteArrayOf(5, 6)).payload)
    }

    @Test
    fun aWrongChecksumIsRefused() {
        val encoded = AdbMessage(AdbMessage.WRTE, 1, 2, byteArrayOf(5, 6)).encode()
        val header = AdbMessage.header(encoded.copyOfRange(0, AdbMessage.HEADER_SIZE))
        protocolError { header.with(byteArrayOf(5, 7)) }
        protocolError { header.with(byteArrayOf(5)) }
    }
}
