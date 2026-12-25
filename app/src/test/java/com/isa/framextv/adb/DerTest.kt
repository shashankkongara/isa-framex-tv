package com.isa.framextv.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger

class DerTest {

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun lengthsUseTheShortestForm() {
        assertArrayEquals(bytes(0x04, 0x00), Der.octets(ByteArray(0)))
        assertArrayEquals(bytes(0x04, 0x7f), Der.octets(ByteArray(127)).copyOfRange(0, 2))
        assertArrayEquals(bytes(0x04, 0x81, 0x80), Der.octets(ByteArray(128)).copyOfRange(0, 3))
        assertArrayEquals(bytes(0x04, 0x81, 0xff), Der.octets(ByteArray(255)).copyOfRange(0, 3))
        assertArrayEquals(bytes(0x04, 0x82, 0x01, 0x00), Der.octets(ByteArray(256)).copyOfRange(0, 4))
        assertArrayEquals(bytes(0x04, 0x83, 0x01, 0x00, 0x00), Der.octets(ByteArray(65536)).copyOfRange(0, 5))
        assertEquals(65536 + 5, Der.octets(ByteArray(65536)).size)
    }

    @Test
    fun integersAreSignedAndMinimal() {
        assertArrayEquals(bytes(0x02, 0x01, 0x00), Der.integer(BigInteger.ZERO))
        assertArrayEquals(bytes(0x02, 0x01, 0x7f), Der.integer(BigInteger.valueOf(127)))
        // A leading zero keeps a number with its top bit set from reading as negative.
        assertArrayEquals(bytes(0x02, 0x02, 0x00, 0x80), Der.integer(BigInteger.valueOf(128)))
        assertArrayEquals(bytes(0x02, 0x03, 0x01, 0x00, 0x01), Der.integer(BigInteger.valueOf(65537)))
    }

    @Test
    fun objectIdentifiers() {
        assertArrayEquals(bytes(0x06, 0x03, 0x55, 0x04, 0x03), Der.oid("2.5.4.3"))
        assertArrayEquals(bytes(0x06, 0x03, 0x55, 0x1d, 0x13), Der.oid("2.5.29.19"))
        // sha256WithRSAEncryption: 840 and 113549 need more than one byte each.
        assertArrayEquals(
            bytes(0x06, 0x09, 0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01, 0x0b),
            Der.oid("1.2.840.113549.1.1.11"),
        )
    }

    @Test
    fun theOtherElements() {
        assertArrayEquals(bytes(0x05, 0x00), Der.nothing())
        assertArrayEquals(bytes(0x01, 0x01, 0xff), Der.boolean(true))
        assertArrayEquals(bytes(0x01, 0x01, 0x00), Der.boolean(false))
        assertArrayEquals(bytes(0x03, 0x02, 0x01, 0x86), Der.bits(bytes(0x86), unused = 1))
        assertArrayEquals(bytes(0x03, 0x03, 0x00, 0x0a, 0x0b), Der.bits(bytes(0x0a, 0x0b)))
        assertArrayEquals(bytes(0x13, 0x02, 0x55, 0x53), Der.printable("US"))
        assertArrayEquals(bytes(0x0c, 0x03, 0x41, 0x64, 0x62), Der.utf8("Adb"))
        assertArrayEquals(bytes(0x17, 0x0d), Der.utcTime("700101000000Z").copyOfRange(0, 2))
        assertArrayEquals(bytes(0x18, 0x0f), Der.generalizedTime("99991231235959Z").copyOfRange(0, 2))
        assertArrayEquals(bytes(0xa3, 0x02, 0x05, 0x00), Der.tagged(3, Der.nothing()))
        assertArrayEquals(bytes(0x31, 0x02, 0x05, 0x00), Der.setOf(Der.nothing()))
        assertArrayEquals(
            bytes(0x30, 0x05, 0x05, 0x00, 0x01, 0x01, 0xff),
            Der.sequence(Der.nothing(), Der.boolean(true)),
        )
    }
}
