package com.isa.framextv.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class WireTest {

    private fun reader(text: String, maxBytes: Int = Wire.MAX_LINE) =
        LineReader(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)), maxBytes)

    private fun text(value: String) = LineReader.Line.Text(value)

    @Test
    fun replyIsAlwaysOneLine() {
        assertEquals("OK", Reply.fit("OK"))
        assertEquals("ERR first second", Reply.fit("ERR first\nsecond"))
        assertEquals("a  b c d", Reply.fit("a\r\nb\tc\u0000d"))
        assertEquals("ERR x", Reply.fit("ERR x\n\n  "))
        assertEquals("", Reply.fit(""))
        assertEquals("", Reply.fit("\n"))
        assertEquals("a b", Reply.fit("a\u007fb"))
    }

    @Test
    fun replyStaysUnderTheLineLimit() {
        val long = Reply.fit("ERR " + "x".repeat(5000))
        assertEquals(Wire.MAX_LINE - 1, long.length)
        // With its line break a reply is at most one full line.
        assertTrue((long + "\n").toByteArray(Charsets.UTF_8).size <= Wire.MAX_LINE)
        assertEquals("abc", Reply.fit("abcdef", 3))
    }

    @Test
    fun replyIsNeverCutInsideACharacter() {
        // Two bytes each.
        val accents = Reply.fit("é".repeat(400))
        assertEquals(255, accents.length)
        assertEquals(510, accents.toByteArray(Charsets.UTF_8).size)
        // Three bytes each.
        assertEquals("日本", Reply.fit("日本語", 8))
        // Four bytes each, two Kotlin chars each.
        val faces = Reply.fit("\uD83D\uDE00".repeat(200))
        assertEquals(127 * 2, faces.length)
        assertEquals(508, faces.toByteArray(Charsets.UTF_8).size)
        assertEquals("\uD83D\uDE00", Reply.fit("\uD83D\uDE00\uD83D\uDE00", 7))
    }

    @Test
    fun readsLineByLine() {
        val lines = reader("PING\nSET crop 1.3 1.3 0.5 0.5 0\n\nINFO\n")
        assertEquals(text("PING"), lines.next())
        assertEquals(text("SET crop 1.3 1.3 0.5 0.5 0"), lines.next())
        assertEquals(text(""), lines.next())
        assertEquals(text("INFO"), lines.next())
        assertEquals(LineReader.Line.End, lines.next())
        assertEquals(LineReader.Line.End, lines.next())
    }

    @Test
    fun windowsLineEndingsAreTakenOff() {
        val lines = reader("PING\r\nINFO\r\n")
        assertEquals(text("PING"), lines.next())
        assertEquals(text("INFO"), lines.next())
    }

    @Test
    fun aLineCutOffBeforeItsEndIsNotActedOn() {
        val lines = reader("PING\nQUI")
        assertEquals(text("PING"), lines.next())
        assertEquals(LineReader.Line.End, lines.next())
    }

    @Test
    fun aLineOfExactlyTheLimitIsRead() {
        val full = "x".repeat(Wire.MAX_LINE)
        val lines = reader("$full\nPING\n")
        assertEquals(text(full), lines.next())
        assertEquals(text("PING"), lines.next())
    }

    @Test
    fun aLineOverTheLimitIsSkippedWhole() {
        val lines = reader("x".repeat(Wire.MAX_LINE + 1) + "\nPING\n" + "y".repeat(3000) + "\nINFO\n")
        assertEquals(LineReader.Line.TooLong, lines.next())
        assertEquals(text("PING"), lines.next())
        assertEquals(LineReader.Line.TooLong, lines.next())
        assertEquals(text("INFO"), lines.next())
        assertEquals(LineReader.Line.End, lines.next())
    }

    @Test
    fun textWithoutEndGivesUpOnTheSender() {
        // Far more than a line and still no line break: stop reading instead of going on for ever.
        val lines = reader("x".repeat(Wire.MAX_LINE * 20) + "\nPING\n")
        assertEquals(LineReader.Line.End, lines.next())
    }

    @Test
    fun smallLimit() {
        val lines = reader("abcd\nabcde\nab\n", maxBytes = 4)
        assertEquals(text("abcd"), lines.next())
        assertEquals(LineReader.Line.TooLong, lines.next())
        assertEquals(text("ab"), lines.next())
    }

    @Test
    fun bytesThatAreNotTextDoNotBreakTheReader() {
        val bytes = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x00, 'P'.code.toByte(), '\n'.code.toByte()) + "PING\n".toByteArray()
        val lines = LineReader(ByteArrayInputStream(bytes))
        assertTrue(lines.next() is LineReader.Line.Text)
        assertEquals(text("PING"), lines.next())
    }

    @Test
    fun aBrokenConnectionIsTheEnd() {
        val broken = object : InputStream() {
            private var sent = 0
            override fun read(): Int = if (sent < 2) "PI"[sent++].code else throw IOException("reset")
        }
        assertEquals(LineReader.Line.End, LineReader(broken).next())
    }

    @Test
    fun taskReplyLines() {
        assertEquals("OK", TaskReply(true, "").line())
        assertEquals("OK none", TaskReply(true, "none").line())
        assertEquals("ERR pm grant x: no", TaskReply(false, "pm grant x: no").line())
        assertEquals("ERR", TaskReply(false, "").line())
    }
}
