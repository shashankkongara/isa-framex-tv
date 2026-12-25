package com.isa.framextv.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Asking again for a video chip that was not there when the link came up. */
class FilmCheckTest {

    private val clock = FakeScheduler()
    private val none = "${FakeHelper.DISPLAY} video=0"
    private val chip = "${FakeHelper.DISPLAY} video=1 spots=1"

    /** The questions sent and not answered yet. */
    private val open = ArrayList<(String?) -> Unit>()
    private val found = ArrayList<String>()
    private val check = FilmCheck(clock, ask = { open.add(it) }, onFound = { found.add(it) })

    private fun answer(reply: String?) = open.removeAt(0).invoke(reply)

    @Test
    fun aChipThatComesLateIsFound() {
        check.linked(none)
        assertTrue("not at once", open.isEmpty())
        clock.advance(FilmCheck.FIRST_MS)
        answer("OK $none")
        assertTrue(found.isEmpty())
        clock.advance(2 * FilmCheck.FIRST_MS)
        answer("OK $chip")
        assertEquals(listOf(chip), found)
        // The client takes this in as news of the link.
        check.linked(chip)
        assertEquals("nothing left to ask", 0, clock.waiting)
    }

    @Test
    fun aChipThatCannotMeasureYetIsUsedAndAskedAgain() {
        val halfWay = "${FakeHelper.DISPLAY} video=1 spots=0"
        check.linked(none)
        clock.advance(FilmCheck.FIRST_MS)
        answer("OK $halfWay")
        assertEquals("films can be zoomed from here on", listOf(halfWay), found)
        check.linked(halfWay)
        clock.advance(FilmCheck.FIRST_MS)
        answer("OK $halfWay")
        assertEquals("the same again is no news", listOf(halfWay), found)
        clock.advance(2 * FilmCheck.FIRST_MS)
        answer("OK $chip")
        assertEquals(listOf(halfWay, chip), found)
    }

    @Test
    fun aHelperThatFoundTheChipIsNotAskedAgain() {
        check.linked(chip)
        assertEquals(0, clock.waiting)
    }

    @Test
    fun aDeviceWithoutTheChipIsLeftAloneAfterAWhile() {
        check.linked(none)
        var asked = 0
        repeat(24 * 60) {
            clock.advance(60_000)
            while (open.isNotEmpty()) {
                asked++
                // No answer and a refusal count like a no.
                answer(listOf("OK $none", null, "ERR busy")[asked % 3])
            }
        }
        assertEquals(FilmCheck.TIMES, asked)
        assertEquals(0, clock.waiting)
        assertTrue(found.isEmpty())
    }

    @Test
    fun anAnswerFromBeforeTheLinkBrokeIsNotListenedTo() {
        check.linked(none)
        clock.advance(FilmCheck.FIRST_MS)
        check.unlinked()
        answer("OK $chip")
        assertTrue(found.isEmpty())
        assertEquals("nobody is asked while the link is down", 0, clock.waiting)
        // The next link starts from the beginning, with one row of questions and not two.
        check.linked(none)
        clock.advance(FilmCheck.FIRST_MS)
        check.linked(none)
        answer("OK $none")
        assertEquals(1, clock.waiting)
        clock.advance(FilmCheck.FIRST_MS)
        answer("OK $chip")
        assertEquals(listOf(chip), found)
    }
}
