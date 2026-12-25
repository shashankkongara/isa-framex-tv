package com.isa.framextv.adb

import java.io.ByteArrayOutputStream
import java.math.BigInteger

/**
 * Writes the few kinds of ASN.1 DER element that an X.509 certificate is made of. Every function
 * returns one whole element: its tag, its length and its content.
 */
internal object Der {

    /** A SEQUENCE holding [items] in the order given. */
    fun sequence(vararg items: ByteArray): ByteArray = element(0x30, join(items))

    /** A SET with the single member [item] (a set of one needs no sorting). */
    fun setOf(item: ByteArray): ByteArray = element(0x31, item)

    /** An INTEGER. */
    fun integer(value: BigInteger): ByteArray = element(0x02, value.toByteArray())

    /** A BOOLEAN. */
    fun boolean(value: Boolean): ByteArray = element(0x01, byteArrayOf(if (value) 0xff.toByte() else 0))

    /** The NULL element. */
    fun nothing(): ByteArray = element(0x05, ByteArray(0))

    /** An OCTET STRING. */
    fun octets(content: ByteArray): ByteArray = element(0x04, content)

    /** A BIT STRING whose last byte has [unused] spare bits at its low end. */
    fun bits(content: ByteArray, unused: Int = 0): ByteArray = element(0x03, byteArrayOf(unused.toByte()) + content)

    /** A UTF8String. */
    fun utf8(text: String): ByteArray = element(0x0c, text.toByteArray(Charsets.UTF_8))

    /** A PrintableString. [text] must stay within that type's small alphabet (letters, digits, a few signs). */
    fun printable(text: String): ByteArray = element(0x13, text.toByteArray(Charsets.US_ASCII))

    /** A UTCTime, for dates before 2050. [text] is YYMMDDHHMMSSZ. */
    fun utcTime(text: String): ByteArray = element(0x17, text.toByteArray(Charsets.US_ASCII))

    /** A GeneralizedTime, for dates from 2050 on. [text] is YYYYMMDDHHMMSSZ. */
    fun generalizedTime(text: String): ByteArray = element(0x18, text.toByteArray(Charsets.US_ASCII))

    /** [content] wrapped in the explicit context tag [number], as in "[0] EXPLICIT". */
    fun tagged(number: Int, content: ByteArray): ByteArray = element(0xa0 or number, content)

    /** An OBJECT IDENTIFIER written the usual way, for example "2.5.4.3". */
    fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        // The first two numbers share one value; every value is then written seven bits at a time.
        writeBase128(out, arcs[0] * 40 + arcs[1])
        for (arc in arcs.drop(2)) writeBase128(out, arc)
        return element(0x06, out.toByteArray())
    }

    /** One element with the given [tag] byte around [content]. */
    fun element(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        val length = content.size
        if (length < 0x80) {
            out.write(length)
        } else {
            // Long form: first how many bytes the length takes, then the length itself.
            val lengthBytes = (32 - Integer.numberOfLeadingZeros(length) + 7) / 8
            out.write(0x80 or lengthBytes)
            for (i in lengthBytes - 1 downTo 0) out.write(length ushr (8 * i) and 0xff)
        }
        out.write(content, 0, content.size)
        return out.toByteArray()
    }

    private fun writeBase128(out: ByteArrayOutputStream, value: Long) {
        val groups = ArrayList<Int>()
        var rest = value
        do {
            groups.add((rest and 0x7f).toInt())
            rest = rest ushr 7
        } while (rest != 0L)
        // Most significant group first; every group but the last has its top bit set.
        for (i in groups.indices.reversed()) out.write(if (i == 0) groups[i] else groups[i] or 0x80)
    }

    private fun join(items: Array<out ByteArray>): ByteArray {
        val out = ByteArrayOutputStream(items.sumOf { it.size })
        for (item in items) out.write(item, 0, item.size)
        return out.toByteArray()
    }
}
