package com.isa.framextv.helper

import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.Hdr
import com.isa.framextv.engine.HelperCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class FilmFactsTest {

    /** What the maker's service answers to each call. A call that is not here fails. */
    private val answers = HashMap<Int, IntArray>()
    private var fast: () -> Boolean? = { null }
    private val reader = SignalReader({ fast() }) { call, _ -> answers[call] ?: throw IllegalStateException("no such call") }

    private fun kinds(dolby: Int, signalDolby: Int, hdr: Int, plus: Int) {
        answers[SignalReader.IS_DOLBY] = intArrayOf(0, dolby)
        answers[SignalReader.SIGNAL_IS_DOLBY] = intArrayOf(0, signalDolby)
        answers[SignalReader.IS_HDR] = intArrayOf(0, hdr)
        answers[SignalReader.IS_HDR10_PLUS] = intArrayOf(0, plus)
    }

    private fun format(vararg numbers: Int) {
        answers[SignalReader.VIDEO_FORMAT] = numbers
    }

    @Test
    fun theSizeAndTheKindAreRead() {
        format(0, 3840, 2160, 24, 1)
        kinds(0, 0, 0, 0)
        assertEquals(FilmPicture(3840, 2160, 24, Hdr.SDR), reader.picture())
        kinds(0, 0, 1, 0)
        assertEquals(Hdr.HDR, reader.picture()!!.hdr)
        kinds(0, 0, 1, 1)
        assertEquals(Hdr.HDR10_PLUS, reader.picture()!!.hdr)
        kinds(1, 1, 1, 0)
        assertEquals(Hdr.DOLBY_VISION, reader.picture()!!.hdr)
    }

    @Test
    fun thePathIsOnlyAskedForWithDolbyVision() {
        format(0, 3840, 2160, 24, 1)
        fast = { true }
        kinds(1, 1, 1, 0)
        assertEquals(true, reader.picture()!!.fastPath)
        kinds(0, 0, 1, 0)
        assertNull(reader.picture()!!.fastPath)
        kinds(1, 1, 1, 0)
        fast = { error("busy") }
        assertNull(reader.picture()!!.fastPath)
    }

    @Test
    fun dolbyVisionIsOnlyNamedWhenItIsSure() {
        format(0, 3840, 2160, 24, 1)
        kinds(1, 0, 0, 0)
        assertEquals(Hdr.HDR, reader.picture()!!.hdr)
        kinds(1, 1, 0, 0)
        answers.remove(SignalReader.IS_DOLBY)
        assertEquals(Hdr.HDR, reader.picture()!!.hdr)
    }

    @Test
    fun aKindThatCannotBeToldLeavesTheSize() {
        format(0, 1920, 1080, 25, 1)
        assertEquals(FilmPicture(1920, 1080, 25, Hdr.UNKNOWN), reader.picture())
        kinds(0, 0, 0, 0)
        answers[SignalReader.IS_HDR] = intArrayOf(-1, 1)
        assertEquals("an answer that says it failed", Hdr.UNKNOWN, reader.picture()!!.hdr)
        answers[SignalReader.IS_HDR] = intArrayOf(0, 7)
        assertEquals("neither yes nor no", Hdr.UNKNOWN, reader.picture()!!.hdr)
    }

    @Test
    fun beforeAFilmThereIsNoPicture() {
        format(0, 0, 0, 0, 0)
        assertNull(reader.picture())
        format(-1, 3840, 2160, 24, 1)
        assertNull(reader.picture())
        assertNull("the service is not known yet", SignalReader { _, _ -> null }.picture())
    }

    @Test
    fun aFailedQuestionIsNoAnswerAndIsNotRepeatedAtOnce() {
        var now = 0L
        var asked = 0
        var broken = true
        val patient = PatientSignal({ asked++; if (broken) error("gone") else FilmPicture(1920, 1080) }, 5_000) { now }
        assertNull(patient.picture())
        broken = false
        assertNull(patient.picture())
        assertEquals(1, asked)
        now += PatientSignal.REST_MS
        assertEquals(FilmPicture(1920, 1080), patient.picture())
    }

    @Test
    fun aServiceThatHangsHoldsUpNobody() {
        val awake = CountDownLatch(1)
        var now = 0L
        val patient = PatientSignal({ awake.await(); null }, limitMs = 20) { now }
        val from = System.nanoTime()
        repeat(100) {
            assertNull(patient.picture())
            now += PatientSignal.REST_MS
        }
        // Only the first question was waited for.
        assertTrue((System.nanoTime() - from) / 1_000_000 < 1_500)
        awake.countDown()
    }

    @Test
    fun whatTheHelperWritesTheAppReads() {
        for (picture in listOf(
            FilmPicture(3840, 2160, 24, Hdr.DOLBY_VISION),
            FilmPicture(3840, 2160, 24, Hdr.DOLBY_VISION, fastPath = true),
            FilmPicture(1920, 800, 0, Hdr.HDR10_PLUS),
            FilmPicture(1280, 720, 60, Hdr.UNKNOWN),
        )) {
            assertEquals(picture, HelperCommands.film("OK film=1 lost=2" + FilmFacts.write(picture))!!.picture)
        }
        assertEquals(" size=3840x2160 fps=24 hdr=dolby", FilmFacts.write(FilmPicture(3840, 2160, 24, Hdr.DOLBY_VISION)))
        assertEquals("", FilmFacts.write(null))
    }
}
