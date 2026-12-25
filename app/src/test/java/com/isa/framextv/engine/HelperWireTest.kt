package com.isa.framextv.engine

import com.isa.framextv.helper.Protocol
import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HelperWireTest {

    private fun stream(text: String) = ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))

    @Test
    fun readsOneLineAtATime() {
        val input = stream("OK 1 sdk=34 uid=2000\nOK logical=1920x1080\n")
        assertEquals("OK 1 sdk=34 uid=2000", HelperWire.readLine(input, 100))
        assertEquals("OK logical=1920x1080", HelperWire.readLine(input, 100))
        assertNull(HelperWire.readLine(input, 100))
    }

    @Test
    fun anEmptyLineIsALine() {
        val input = stream("\nOK\n")
        assertEquals("", HelperWire.readLine(input, 100))
        assertEquals("OK", HelperWire.readLine(input, 100))
    }

    @Test
    fun halfALineIsNoAnswer() {
        // The helper went away in the middle of answering.
        assertNull(HelperWire.readLine(stream("OK logical=19"), 100))
        assertNull(HelperWire.readLine(stream(""), 100))
    }

    @Test
    fun aCarriageReturnBeforeTheLineBreakIsDropped() {
        assertEquals("OK", HelperWire.readLine(stream("OK\r\n"), 100))
    }

    @Test
    fun lettersOfSeveralBytesSurvive() {
        val title = "OK pkg=com.example state=3 title=సినిమా - ఎపిసోడ్ 4 – 映画"
        assertEquals(title, HelperWire.readLine(stream(title + "\n"), 200))
    }

    @Test
    fun aLineOfExactlyTheLimitIsRead() {
        val line = "x".repeat(64)
        assertEquals(line, HelperWire.readLine(stream(line + "\n"), 64))
    }

    @Test
    fun aLineOverTheLimitIsAnError() {
        try {
            HelperWire.readLine(stream("x".repeat(65) + "\n"), 64)
            fail("an over-long line was accepted")
        } catch (expected: IOException) {
            // A stream of bytes with no end must not fill the memory.
        }
    }

    @Test
    fun theLongestAnswerTheHelperSendsFits() {
        // "OK " and 4,000 characters of shell output that take three bytes each.
        val longest = "OK " + "語".repeat(4_000)
        assertTrue(longest.toByteArray(Charsets.UTF_8).size <= HelperWire.MAX_REPLY_BYTES)
        assertEquals(longest, HelperWire.readLine(stream(longest + "\n"), HelperWire.MAX_REPLY_BYTES))
    }

    @Test
    fun aCommandMustBeOneLine() {
        assertNull(HelperWire.problemWith("PING"))
        assertNull(HelperWire.problemWith("SET crop 1.3444 1.3444 0.5000 0.5000 300"))
        assertNull(HelperWire.problemWith(""))
        // Two lines would bring back two answers, and the second would be taken for the next command's.
        assertNotNull(HelperWire.problemWith("PING\nPING"))
        assertNotNull(HelperWire.problemWith("PING\n"))
        assertNotNull(HelperWire.problemWith("KEY 4\rQUIT"))
    }

    @Test
    fun aCommandMustFitTheHelpersLineLimit() {
        assertNull(HelperWire.problemWith("x".repeat(HelperWire.MAX_REQUEST_BYTES)))
        assertNotNull(HelperWire.problemWith("x".repeat(HelperWire.MAX_REQUEST_BYTES + 1)))
        // The limit is in bytes, not letters.
        assertNotNull(HelperWire.problemWith("語".repeat(HelperWire.MAX_REQUEST_BYTES / 3 + 1)))
    }

    @Test
    fun shellTasksAndKeyPressesAreTheSlowOnes() {
        assertTrue(HelperWire.isTask("SH media"))
        assertTrue(HelperWire.isTask("SH grant-secure-settings"))
        assertTrue(HelperWire.isTask("KEY 4"))
        assertTrue(HelperWire.isTask("  KEY 4"))
        assertFalse(HelperWire.isTask("SET crop 1.3 1.3 0.5 0.5 300"))
        assertFalse(HelperWire.isTask("RESET 0"))
        assertFalse(HelperWire.isTask("PING"))
        assertFalse(HelperWire.isTask("INFO"))
        assertFalse(HelperWire.isTask("QUIT"))
        assertFalse(HelperWire.isTask("SHOUT"))
        assertFalse(HelperWire.isTask("KEYS"))
        assertFalse(HelperWire.isTask(""))
    }

    @Test
    fun slowCommandsMayTakeLongerThanTheHelpersOwnLimit() {
        // The helper gives a shell task ten seconds. The app must not give up before that.
        assertTrue(HelperWire.replyTimeoutMs("SH media") > 10_000L)
        assertTrue(HelperWire.replyTimeoutMs("KEY 4") > 10_000L)
    }

    @Test
    fun zoomCommandsGiveUpWellBeforeTheWatchdog() {
        // A stuck zoom command must fail, and the link be made again, before the helper's
        // watchdog would take the zoom off.
        for (line in listOf("SET crop 1.3 1.3 0.5 0.5 300", "RESET 0", "PING", "INFO", "QUIT", "anything")) {
            assertTrue(line, HelperWire.replyTimeoutMs(line) <= Protocol.WATCHDOG_MS / 2)
        }
    }

    @Test
    fun okIsOkOnlyAsAWholeWord() {
        assertTrue(HelperWire.isOk("OK"))
        assertTrue(HelperWire.isOk("OK 1 sdk=34 uid=2000"))
        assertFalse(HelperWire.isOk("OKAY"))
        assertFalse(HelperWire.isOk("ERR bad token"))
        assertFalse(HelperWire.isOk(""))
        assertFalse(HelperWire.isOk(null))
    }

    @Test
    fun theVersionIsReadFromTheAnswerToHello() {
        assertEquals(1, HelperWire.helloVersion("OK 1 sdk=34 uid=2000"))
        assertEquals(7, HelperWire.helloVersion("OK 7"))
        assertNull(HelperWire.helloVersion("ERR bad token"))
        assertNull(HelperWire.helloVersion("OK"))
        assertNull(HelperWire.helloVersion("OK sdk=34"))
        assertNull(HelperWire.helloVersion(null))
    }

    @Test
    fun theDetailsAreWhatFollowsOk() {
        assertEquals(
            "logical=1920x1080 physical=3840x2160 rotation=0 display=1",
            HelperWire.details("OK logical=1920x1080 physical=3840x2160 rotation=0 display=1"),
        )
        assertNull(HelperWire.details("OK"))
        assertNull(HelperWire.details("ERR NullPointerException: x"))
        assertNull(HelperWire.details(null))
    }
}
