package com.isa.framextv.core

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeFinderTest {

    /** A projected picture: bars of [top] and [left] ten-thousandths, and [light] inside them (x, y, how many points were asked before). */
    private class Scene(
        val top: Int = 0,
        val left: Int = 0,
        val over: (Int, Int) -> Int? = { _, _ -> null },
        val light: (Int, Int, Int) -> Int = { _, _, _ -> 120 },
    ) {
        var asked = 0
        fun at(spot: Spot): Int {
            asked++
            over(spot.x, spot.y)?.let { return it }
            val bar = spot.y < top || spot.y > 10_000 - top || spot.x < left || spot.x > 10_000 - left
            return if (bar) 0 else light(spot.x, spot.y, asked)
        }
    }

    private fun look(scene: Scene, pass: EdgePass = EdgePass()): PictureRect? {
        var spots = pass.first()
        while (spots != null) {
            assertTrue("one step asks for too much", spots.size <= EdgePass.MOST_POINTS)
            assertTrue(spots.all { it.x in 0..10_000 && it.y in 0..10_000 })
            spots = pass.next(spots.map(scene::at))
        }
        return pass.picture
    }

    private fun barsOf(aspect: Double) = Math.round((1 - (16.0 / 9.0) / aspect) / 2 * 10_000).toInt()

    private fun assertBars(top: Int, seen: PictureRect?, what: String) {
        assertNotNull(what, seen)
        assertTrue("$what: $seen", abs(seen!!.top * 10_000 - top) <= 20 && abs((1 - seen.bottom) * 10_000 - top) <= 20)
        assertTrue("$what: no line of the bar may stay, $seen", seen.top * 10_000 >= top - 0.01f)
        assertEquals(what, 0f, seen.left, 0f)
        assertEquals(what, 1f, seen.right, 0f)
    }

    @Test
    fun theUsualShapesAreFoundToAFewLines() {
        for (aspect in listOf(1.85, 1.90, 2.00, 2.20, 2.35, 2.39, 2.40, 2.55, 2.76, 3.20)) {
            val scene = Scene(top = barsOf(aspect))
            assertBars(barsOf(aspect), look(scene), "$aspect")
            assertTrue("$aspect took ${scene.asked} points", scene.asked <= 135)
        }
    }

    @Test
    fun theFilmMeasuredOnTheProjectorIsTwoPointThreeNine() {
        // Aha, 25 December: black at 1270, picture at 1290 and 8710, black at 8730.
        val seen = look(Scene(top = 1_280, light = { x, y, _ -> if (y < 1_290) 9 else 40 + x / 100 }))
        assertBars(1_280, seen, "the measured film")
        assertEquals(2.39f, seen!!.aspect(16f / 9f), 0.01f)
    }

    @Test
    fun aFilmThatFillsTheScreenHasNoBars() {
        val scene = Scene()
        assertEquals(PictureRect.FULL, look(scene))
        assertEquals(28, scene.asked)
    }

    @Test
    fun barsTooThinToMatterAreNone() {
        assertEquals(PictureRect.FULL, look(Scene(top = 90)))
    }

    @Test
    fun anOldFilmHasItsBarsAtTheSides() {
        val seen = look(Scene(left = 1_250))!!
        assertEquals(0.125f, seen.left, 0.002f)
        assertEquals(0.875f, seen.right, 0.002f)
        assertEquals(0f, seen.top, 0f)
        assertEquals(1f, seen.bottom, 0f)
    }

    @Test
    fun barsOnAllFourSidesAreFound() {
        val seen = look(Scene(top = 1_000, left = 1_500))!!
        assertEquals(0.10f, seen.top, 0.002f)
        assertEquals(0.15f, seen.left, 0.002f)
        assertEquals(0.85f, seen.right, 0.002f)
    }

    @Test
    fun aBlackOrDarkSceneSaysNothing() {
        assertNull("black", look(Scene(light = { _, _, _ -> 0 })))
        assertNull("a light in the middle", look(Scene(light = { x, y, _ -> if (abs(x - 5_000) < 1_500 && abs(y - 5_000) < 1_500) 90 else 0 })))
        assertNull("a black sky above a city", look(Scene(light = { _, y, _ -> if (y < 3_000) 0 else 60 })))
        assertNull("the same in a wide film", look(Scene(top = 1_281, light = { _, y, _ -> if (y < 3_000) 0 else 60 })))
        assertNull("words on black", look(Scene(light = { x, y, _ -> if (abs(y - 5_000) < 400 && x in 2_000..8_000) 235 else 0 })))
    }

    @Test
    fun theSidesOfAWideFilmMayBeDark() {
        // The light ends at another place in every line, as it does in a dark room.
        val room = Scene(top = 1_281, light = { x, y, _ -> if (minOf(x, 10_000 - x) < 300 + y % 1_300) 0 else 70 })
        val seen = look(room)
        assertTrue("$seen", seen == null || (seen.left == 0f && abs(seen.top * 10_000 - 1_281) <= 20))
        assertBars(1_281, look(Scene(top = 1_281, light = { x, _, _ -> minOf(x, 10_000 - x) / 60 })), "sides that fade out")
    }

    @Test
    fun aLogoOrAnAgeRatingInTheBarDoesNotMatter() {
        val logo = { x: Int, y: Int -> if (x in 9_078..9_562 && y in 750..1_194) 48 else null }
        assertBars(1_281, look(Scene(top = 1_281, over = logo)), "logo")
    }

    @Test
    fun subtitlesInTheLowerBarDoNotMatter() {
        val words = { x: Int, y: Int -> if (x in 2_600..7_400 && y in 8_700..9_300) 220 else null }
        assertBars(1_281, look(Scene(top = 1_281, over = words)), "subtitles")
    }

    @Test
    fun aCoarseStreamMayLiftTheBarsByOne() {
        val grain = { _: Int, y: Int -> if (y < 1_281 || y > 8_719) Random.nextInt(2) else null }
        assertBars(1_281, look(Scene(top = 1_281, over = grain)), "grain")
    }

    @Test
    fun aMenuOverTheFilmGivesNoWrongAnswer() {
        val menu = { x: Int, _: Int -> if (x < 3_500) 35 else null }
        val seen = look(Scene(top = 1_281, over = menu))
        assertTrue("$seen", seen == null || abs(seen.top * 10_000 - 1_281) <= 20)
        val everywhere = Scene(top = 1_281, over = { _, _ -> 25 })
        assertEquals("a menu that covers everything has no bars", PictureRect.FULL, look(everywhere))
    }

    @Test
    fun whateverTheSceneTheAnswerIsNeverWrong() {
        // Blocks of light and dark that change all the time, some scenes nearly black.
        val random = Random(20_261_225)
        var answers = 0
        repeat(6_000) { round ->
            val top = listOf(0, 0, 195, 556, 960, 1_217, 1_281, 1_296, 1_778)[round % 9]
            val dark = random.nextDouble(0.0, 0.9)
            val cells = random.nextInt(3, 40)
            val hold = random.nextInt(5, 200)
            val seed = random.nextInt()
            val scene = Scene(top = top, light = { x, y, asked ->
                val cell = Random(seed + asked / hold * 7_919 + (x * cells / 10_001) * 131 + (y * cells / 10_001) * 31_337)
                if (cell.nextDouble() < dark) 0 else cell.nextInt(3, 256)
            })
            val seen = look(scene) ?: return@repeat
            answers++
            assertTrue("round $round, bars $top, dark $dark: $seen", abs(seen.top * 10_000 - top) <= 25 && abs((1 - seen.bottom) * 10_000 - top) <= 25)
        }
        assertTrue("it has to find something, too: $answers", answers > 1_200)
    }

    @Test
    fun aKnownFilmIsCheckedWithOneLook() {
        val known = look(Scene(top = 1_281))!!
        val same = Scene(top = 1_281)
        assertBars(1_281, look(same, EdgePass(known, trusted = true)), "same")
        assertEquals(28, same.asked)
        assertBars(556, look(Scene(top = 556), EdgePass(known, trusted = true)), "another shape")
        assertEquals(PictureRect.FULL, look(Scene(), EdgePass(known, trusted = true)))
        val guessed = Scene(top = 1_281)
        assertBars(1_281, look(guessed, EdgePass(known)), "only a guess")
        assertTrue("a guess is looked at twice: ${guessed.asked}", guessed.asked in 57..75)
    }

    // -- the memory over several attempts --

    private var now = 1_000L
    private val finder = EdgeFinder()

    /** Measures once, if something is due. Returns how many points that took. */
    private fun measure(scene: Scene, zoomed: Boolean = false): Int {
        val before = scene.asked
        var spots = finder.begin(now, zoomed) ?: return 0
        while (true) {
            now += spots.size * 23L
            spots = finder.offer(spots.map(scene::at), now) ?: return scene.asked - before
        }
    }

    private fun skipToNext() {
        now += finder.dueInMs(now)
    }

    @Test
    fun aFilmWithoutBarsIsLookedAtLessAndLessOften() {
        val pauses = ArrayList<Long>()
        while (now < 125_000) {
            measure(Scene())
            pauses.add(finder.dueInMs(now))
            skipToNext()
        }
        assertEquals(PictureRect.FULL, finder.found)
        assertEquals(1_000L, pauses.first())
        assertEquals("the film may be about to begin", 2_000L, pauses[10])
        assertEquals("it has long begun", 8_000L, pauses.last())
    }

    @Test
    fun barsThatComeAfterTheOpeningAreFoundWithinSeconds() {
        for (logos in listOf(1_000, 12_000, 40_000, 80_000)) {
            finder.reset()
            val begins = now + logos
            while (now < begins) {
                measure(Scene())
                skipToNext()
            }
            val filmBegins = now
            while (finder.found == PictureRect.FULL && now < filmBegins + 60_000) {
                measure(Scene(top = 1_281))
                if (finder.found == PictureRect.FULL) skipToNext()
            }
            assertBars(1_281, finder.found, "the film after $logos ms of logos")
            assertTrue("it took ${now - filmBegins} ms", now - filmBegins < 11_000)
        }
    }

    @Test
    fun aMakersLogoWithBarsDoesNotZoomASeriesWithoutAny() {
        repeat(5) {
            measure(Scene())
            skipToNext()
        }
        val logoEnds = now + 4_500
        while (now < logoEnds) {
            measure(Scene(top = 1_281))
            assertEquals(PictureRect.FULL, finder.found)
            skipToNext()
        }
        measure(Scene())
        assertEquals(PictureRect.FULL, finder.found)
    }

    @Test
    fun barsSeenOnlyOnceInTheOpeningAreNotBelieved() {
        repeat(5) {
            measure(Scene())
            skipToNext()
        }
        measure(Scene(top = 1_281))
        assertEquals(PictureRect.FULL, finder.found)
        skipToNext()
        measure(Scene())
        skipToNext()
        measure(Scene(top = 1_281))
        assertEquals(PictureRect.FULL, finder.found)
    }

    @Test
    fun aDarkSceneChangesNothingAndIsTriedAgainSoon() {
        measure(Scene(top = 1_281))
        val found = finder.found
        skipToNext()
        measure(Scene(light = { _, _, _ -> 0 }))
        assertEquals(found, finder.found)
        assertEquals(EdgeFinder.RETRY_MS, finder.dueInMs(now))
    }

    @Test
    fun aHairsBreadthIsNoNews() {
        measure(Scene(top = 1_281))
        val found = finder.found
        repeat(4) {
            skipToNext()
            measure(Scene(top = 1_281 + it * 3))
            assertEquals(found, finder.found)
        }
    }

    @Test
    fun whileOneQuestionIsOutNoOtherIsAsked() {
        assertNotNull(finder.begin(now, false))
        assertNull(finder.begin(now + 100, false))
        assertTrue(finder.dueInMs(now + 100) > 0)
        assertNotNull("an answer that never comes is given up", finder.begin(now + finder.dueInMs(now), false))
    }

    @Test
    fun aMeasurementThatWasCutShortStartsAgain() {
        finder.begin(now, false)
        finder.cancel(now)
        assertNull("the late answer is not used", finder.offer(List(14) { 100 }, now))
        assertNull(finder.found)
        assertEquals(0, measure(Scene(top = 1_281)))
        skipToNext()
        measure(Scene(top = 1_281))
        assertBars(1_281, finder.found, "after the break")
    }

    @Test
    fun anotherFilmStartsFromNothingButTheGuessHelps() {
        measure(Scene(top = 1_281))
        val last = finder.found
        finder.reset(last)
        assertNull(finder.found)
        val next = Scene(top = 1_281)
        assertTrue("${measure(next)} points", next.asked in 57..75)
        assertBars(1_281, finder.found, "the next episode")
        finder.reset(last)
        measure(Scene(top = 556))
        assertBars(556, finder.found, "a film of another shape")
    }

    @Test
    fun aDoubtIsSettledQuickly() {
        measure(Scene(top = 1_281))
        val found = finder.found
        finder.doubt()
        assertNull(finder.found)
        assertEquals(28, measure(Scene(top = 1_281)))
        assertEquals(found, finder.found)
        finder.doubt()
        measure(Scene())
        assertEquals("the next film has no bars", PictureRect.FULL, finder.found)
    }

    @Test
    fun barsLeftUnderTheZoomLeadToANewMeasurement() {
        measure(Scene(top = 556))
        // Enlarged for 2:1, and then the film goes on in 2.76:1.
        finder.cancel(now)
        val left = Scene(top = 1_400)
        repeat(2) {
            skipToNext()
            assertEquals(21, measure(left, zoomed = true))
            assertNotNull("not at once: it may be a dark scene", finder.found)
        }
        skipToNext()
        measure(left, zoomed = true)
        assertNull(finder.found)
        assertEquals("and right away", 0L, finder.dueInMs(now))
        measure(Scene(top = 1_778))
        assertBars(1_778, finder.found, "wider")
    }

    @Test
    fun aFilmThatFillsTheScreenUnderItsZoomIsLeftAlone() {
        measure(Scene(top = 1_281))
        finder.cancel(now)
        repeat(20) {
            skipToNext()
            measure(if (it % 3 == 0) Scene(light = { _, _, _ -> 0 }) else Scene(), zoomed = true)
            assertNotNull(finder.found)
        }
        assertEquals(5_000L, finder.dueInMs(now))
    }

    @Test
    fun falseAlarmsGetRarer() {
        measure(Scene(top = 1_281))
        val pauses = (1..4).map {
            finder.cancel(now)
            while (finder.found != null) {
                skipToNext()
                measure(Scene(top = 400), zoomed = true)
            }
            measure(Scene(top = 1_281))
            finder.cancel(now)
            skipToNext()
            measure(Scene(), zoomed = true)
            finder.dueInMs(now)
        }
        assertEquals(listOf(10_000L, 20_000L, 40_000L, 80_000L), pauses)
        assertFalse(finder.found == PictureRect.FULL)
    }

    @Test
    fun anOldClipInADocumentaryIsNotZoomed() {
        while (now < 125_000) {
            measure(Scene())
            skipToNext()
        }
        val clipEnds = now + 25_000
        while (now < clipEnds) {
            measure(Scene(left = 1_250))
            assertEquals("a clip", PictureRect.FULL, finder.found)
            skipToNext()
        }
        measure(Scene())
        assertEquals(PictureRect.FULL, finder.found)
        // Bars that stay are the film's own.
        val filmBegins = now
        while (finder.found == PictureRect.FULL && now < filmBegins + 90_000) {
            skipToNext()
            measure(Scene(top = 1_281))
        }
        assertBars(1_281, finder.found, "bars that stay")
    }

    @Test
    fun aDarkFrameAroundABrightMiddleDoesNotEndTheZoom() {
        measure(Scene(top = 1_281))
        val found = finder.found
        finder.cancel(now)
        // Black at the top and bottom, and brighter little by little: no bar ends like that.
        val room = Scene(light = { _, y, _ -> (minOf(y, 10_000 - y) - 300).coerceAtLeast(0) / 40 })
        repeat(8) {
            skipToNext()
            measure(room, zoomed = true)
            assertEquals(found, finder.found)
        }
    }

    @Test
    fun barsThatAreNotQuiteBlackAreFound() {
        val grey = { _: Int, y: Int -> if (y < 1_281 || y > 8_719) 3 + Random.nextInt(2) else null }
        // Now and then the bars look too uneven to tell. That attempt says nothing, and the next one does.
        val seen = List(40) { look(Scene(top = 1_281, over = grey)) }.filterNotNull()
        assertTrue("${seen.size} of 40", seen.size >= 10)
        for (each in seen) assertBars(1_281, each, "grey bars")
    }

    @Test
    fun aPictureThatNeverSaysIsAskedLessOften() {
        val half = Scene(light = { _, y, _ -> if (y > 5_000) 60 else 0 })
        repeat(80) {
            measure(half)
            assertEquals(EdgeFinder.RETRY_MS, finder.dueInMs(now))
            skipToNext()
        }
        measure(half)
        assertNull(finder.found)
        assertEquals(2_000L, finder.dueInMs(now))
        skipToNext()
        measure(Scene(top = 1_281))
        assertBars(1_281, finder.found, "once it can be told")
        skipToNext()
        measure(half)
        assertEquals("it counts from the start again", EdgeFinder.RETRY_MS, finder.dueInMs(now))
        repeat(90) {
            skipToNext()
            measure(half)
        }
        finder.reset()
        measure(half)
        assertEquals("another film starts at the quick pace", EdgeFinder.RETRY_MS, finder.dueInMs(now))
    }

    @Test
    fun theQuickPaceOfTheOpeningEnds() {
        // Bars that stay for some seconds, seen for the first time long after the film began, are still a clip.
        while (now < 100_000) {
            measure(Scene())
            skipToNext()
        }
        val clipEnds = now + 20_000
        var points = 0
        while (now < clipEnds) {
            points += measure(Scene(top = 1_281))
            skipToNext()
            assertEquals(PictureRect.FULL, finder.found)
        }
        assertTrue("$points points in 20 s", points < 400)
    }
}
