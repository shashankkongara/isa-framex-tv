package com.isa.framextv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarTrackerTest {
    private val wide = 16f / 9f
    private val scope = PictureRect.forAspect(2.39f, wide)
    private val flat = PictureRect.forAspect(1.85f, wide)
    private val two = PictureRect.forAspect(2.0f, wide)
    private val pillar = PictureRect.forAspect(4f / 3f, wide)
    private val window = PictureRect(0.125f, 0.1f, 0.875f, 0.9f)
    private val lopsided = PictureRect(0f, 0.05f, 1f, 0.8f)
    private val full = PictureRect.FULL

    private val dark = FrameReading(picture = null, confidence = 0f, dark = true)
    private val nothing = FrameReading(picture = null, confidence = 0f, dark = false)

    private fun saw(picture: PictureRect, confidence: Float = 1f) = FrameReading(picture, confidence, dark = false)

    /** Offers [reading] at each of [times] and returns what each call answered. */
    private fun BarTracker.offerAt(reading: FrameReading, vararg times: Long): List<Boolean> = times.map { offer(reading, it) }

    /** A tracker that has settled on [picture] by the time [atMs]. */
    private fun settledOn(picture: PictureRect, atMs: Long = 2_000L): BarTracker {
        val tracker = BarTracker()
        tracker.offer(saw(picture), atMs - 2_000L)
        tracker.offer(saw(picture), atMs - 1_000L)
        tracker.offer(saw(picture), atMs)
        assertSame(picture, tracker.steady)
        return tracker
    }

    private fun assertSame(expected: PictureRect, actual: PictureRect?, tolerance: Float = 0.0005f) {
        assertNotNull("no steady answer, expected $expected", actual)
        assertTrue("expected $expected, got $actual", actual!!.closeTo(expected, tolerance))
    }

    // Slow in

    @Test
    fun startsWithoutAnAnswer() {
        val tracker = BarTracker()
        assertNull(tracker.steady)
        assertFalse(tracker.blind)
    }

    @Test
    fun letterboxTakesThreeLooksOverTwoSeconds() {
        val tracker = BarTracker()
        assertFalse(tracker.offer(saw(scope), 0L))
        assertNull(tracker.steady)
        assertFalse(tracker.offer(saw(scope), 1_000L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(saw(scope), 2_000L))
        assertSame(scope, tracker.steady)
        assertFalse("the same answer again is no change", tracker.offer(saw(scope), 3_000L))
        assertSame(scope, tracker.steady)
    }

    @Test
    fun threeLooksInLessThanTwoSecondsAreNotEnough() {
        val tracker = BarTracker()
        assertEquals(listOf(false, false, false, false), tracker.offerAt(saw(scope), 0L, 500L, 1_000L, 1_999L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(saw(scope), 2_000L))
    }

    @Test
    fun twoLooksAreNotEnoughHoweverFarApart() {
        val tracker = BarTracker()
        assertEquals(listOf(false, false), tracker.offerAt(saw(scope), 0L, 5_000L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(saw(scope), 5_100L))
    }

    @Test
    fun pillarboxIsAsQuickAsLetterbox() {
        val tracker = BarTracker()
        assertEquals(listOf(false, false, true), tracker.offerAt(saw(pillar), 100L, 1_100L, 2_100L))
        assertSame(pillar, tracker.steady)
    }

    @Test
    fun noBarsAsAFirstAnswerTakesTwoLooksASecondApart() {
        val tracker = BarTracker()
        assertEquals(listOf(false, false, true), tracker.offerAt(saw(full, 0.9f), 0L, 999L, 1_000L))
        assertEquals(full, tracker.steady)

        val other = BarTracker()
        assertEquals(listOf(false, true), other.offerAt(saw(full, 0.63f), 7_000L, 8_000L))
        assertEquals(full, other.steady)
    }

    @Test
    fun lopsidedBarsTakeFiveLooksOverSixSeconds() {
        val tracker = BarTracker()
        val look = saw(lopsided, 0.45f)
        assertEquals(listOf(false, false, false, false, false, false), tracker.offerAt(look, 0L, 1_000L, 2_000L, 3_000L, 4_000L, 5_999L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(look, 6_000L))
        assertSame(lopsided, tracker.steady)
    }

    @Test
    fun lopsidedBarsNeedFiveLooksEvenOverALongTime() {
        val tracker = BarTracker()
        val look = saw(lopsided, 0.45f)
        assertEquals(listOf(false, false, false, false), tracker.offerAt(look, 0L, 3_000L, 6_000L, 9_000L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(look, 9_100L))
    }

    @Test
    fun lopsidedBarsStaySlowHoweverSureTheLookIs() {
        val tracker = BarTracker()
        assertEquals(listOf(false, false, false, false), tracker.offerAt(saw(lopsided, 1f), 0L, 1_000L, 2_000L, 3_000L))
        assertNull(tracker.steady)
        // A bar on one side only is lopsided too.
        val oneSide = PictureRect(0f, 0f, 1f, 0.85f)
        val other = BarTracker()
        assertEquals(listOf(false, false, false, false), other.offerAt(saw(oneSide, 1f), 0L, 1_000L, 2_000L, 3_000L))
        assertEquals(listOf(false, false, true), other.offerAt(saw(oneSide, 1f), 4_000L, 5_000L, 6_000L))
    }

    @Test
    fun windowboxTakesTheLongWayToo() {
        val tracker = BarTracker()
        assertEquals(listOf(false, false, false, false, false), tracker.offerAt(saw(window), 0L, 1_000L, 2_000L, 3_000L, 4_500L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(saw(window), 6_000L))
        assertSame(window, tracker.steady)
    }

    @Test
    fun unsureLooksAtALetterboxTakeTheLongWay() {
        val tracker = BarTracker()
        val unsure = saw(scope, 0.3f)
        assertEquals(listOf(false, false, false, false, false, false), tracker.offerAt(unsure, 0L, 1_000L, 2_000L, 3_000L, 4_000L, 5_000L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(unsure, 6_000L))
        assertSame(scope, tracker.steady)
    }

    @Test
    fun onlySureLooksCountTowardsTheQuickRule() {
        val tracker = BarTracker()
        assertFalse(tracker.offer(saw(scope, 0.3f), 0L))
        assertFalse(tracker.offer(saw(scope, 0.9f), 1_000L))
        assertFalse(tracker.offer(saw(scope, 0.9f), 2_000L))
        assertNull("two sure looks and an unsure one", tracker.steady)
        assertFalse("three sure looks, but only over a second and a half", tracker.offer(saw(scope, 0.5f), 2_500L))
        assertFalse("an unsure look does not stretch the time either", tracker.offer(saw(scope, 0.3f), 2_900L))
        assertTrue(tracker.offer(saw(scope, 0.9f), 3_000L))
        assertSame(scope, tracker.steady)
    }

    @Test
    fun edgesWithinTwoPercentAreTheSamePicture() {
        val tracker = BarTracker()
        assertFalse(tracker.offer(saw(PictureRect(0f, 0.12f, 1f, 0.88f)), 0L))
        assertFalse(tracker.offer(saw(PictureRect(0f, 0.135f, 1f, 0.865f)), 1_000L))
        assertTrue(tracker.offer(saw(PictureRect(0f, 0.129f, 1f, 0.871f)), 2_000L))
        // The answer is what was measured (the middle of the three), not a known film shape.
        assertSame(PictureRect(0f, 0.129f, 1f, 0.871f), tracker.steady, tolerance = 0.0001f)
    }

    @Test
    fun barsThatKeepChangingSettleOnTheThinnestSeenAgainAndAgain() {
        // Dark scenes make the bars look thicker for a frame, never thinner.
        val tracker = BarTracker()
        var t = 0L
        var changes = 0
        for (n in 0 until 30) {
            val bar = 0.06f + (n % 5) * 0.03f
            if (tracker.offer(saw(PictureRect(0f, bar, 1f, 1f - bar)), t)) changes++
            t += 700L
        }
        assertEquals(1, changes)
        assertSame(PictureRect(0f, 0.06f, 1f, 0.94f), tracker.steady)
    }

    @Test
    fun barsThatNeverRepeatGiveNoAnswer() {
        val tracker = BarTracker()
        var t = 0L
        for (n in 0 until 12) {
            val bar = 0.4f - n * 0.03f
            assertFalse(tracker.offer(saw(PictureRect(0f, bar, 1f, 1f - bar)), t))
            t += 700L
        }
        assertNull(tracker.steady)
    }

    @Test
    fun aBiggerLookInBetweenStartsTheCountAgain() {
        val tracker = BarTracker()
        tracker.offerAt(saw(scope), 0L, 1_000L)
        // Picture seen where the bars would be: the two looks before it were a dark part of a scene.
        assertFalse(tracker.offer(saw(full, 0.9f), 1_500L))
        assertEquals(listOf(false, false), tracker.offerAt(saw(scope), 2_000L, 3_000L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(saw(scope), 4_000L))
        assertSame(scope, tracker.steady)
    }

    @Test
    fun aSmallerLookInBetweenProvesNothing() {
        val tracker = BarTracker()
        assertFalse(tracker.offer(saw(full, 0.9f), 0L))
        // A scene with a dark top and bottom looks like a letterbox for one frame.
        assertFalse(tracker.offer(saw(scope), 500L))
        assertTrue(tracker.offer(saw(full, 0.9f), 1_000L))
        assertEquals(full, tracker.steady)
    }

    @Test
    fun looksOlderThanHalfAMinuteNoLongerCount() {
        val tracker = BarTracker()
        tracker.offerAt(saw(scope), 0L, 1_000L)
        assertEquals(listOf(false, false), tracker.offerAt(saw(scope), 40_000L, 41_000L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(saw(scope), 42_000L))
    }

    @Test
    fun aClockThatStartsAgainDoesNotCountOldLooks() {
        val tracker = BarTracker()
        tracker.offerAt(saw(scope), 50_000L, 51_000L)
        assertEquals(listOf(false, false), tracker.offerAt(saw(scope), 100L, 1_100L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(saw(scope), 2_100L))
    }

    // Fast out

    @Test
    fun aBiggerPictureTakesTwoLooksInARow() {
        val tracker = settledOn(scope)
        assertFalse(tracker.offer(saw(full, 0.9f), 2_300L))
        assertSame(scope, tracker.steady)
        assertTrue(tracker.offer(saw(full, 0.9f), 2_600L))
        assertEquals(full, tracker.steady)
    }

    @Test
    fun aSlightlyBiggerPictureIsFollowedTheSameWay() {
        val tracker = settledOn(scope)
        assertEquals(listOf(false, true), tracker.offerAt(saw(flat), 2_100L, 2_200L))
        assertSame(flat, tracker.steady)
    }

    @Test
    fun oneBiggerLookChangesNothing() {
        val tracker = settledOn(scope)
        assertFalse(tracker.offer(saw(full, 0.9f), 3_000L))
        assertFalse(tracker.offer(saw(scope), 4_000L))
        // Not in a row: the look in between showed the bars again.
        assertFalse(tracker.offer(saw(full, 0.9f), 5_000L))
        assertFalse(tracker.offer(saw(scope), 6_000L))
        assertSame(scope, tracker.steady)
    }

    @Test
    fun twoBiggerLooksMustAgree() {
        val tracker = settledOn(scope)
        assertFalse(tracker.offer(saw(full, 0.9f), 3_000L))
        assertFalse(tracker.offer(saw(two), 3_500L))
        assertSame(scope, tracker.steady)
        assertTrue(tracker.offer(saw(two), 4_000L))
        assertSame(two, tracker.steady)
    }

    @Test
    fun looksThatShowNothingDoNotBreakTheRow() {
        val tracker = settledOn(scope)
        assertFalse(tracker.offer(saw(full, 0.9f), 3_000L))
        assertFalse(tracker.offer(dark, 3_500L))
        assertFalse(tracker.offer(nothing, 4_000L))
        assertTrue(tracker.offer(saw(full, 0.9f), 4_500L))
        assertEquals(full, tracker.steady)
    }

    @Test
    fun biggerLooksOffAndOnStillWinInTheEnd() {
        val tracker = settledOn(scope)
        var t = 3_000L
        var changed = false
        // Never twice in a row, but three times within a few seconds.
        for (n in 0 until 3) {
            changed = tracker.offer(saw(flat), t)
            t += 1_000L
            if (changed) break
            assertFalse(tracker.offer(saw(scope), t))
            t += 1_000L
        }
        assertTrue(changed)
        assertSame(flat, tracker.steady)
    }

    @Test
    fun backToASmallerPictureIsSlowAgain() {
        val tracker = settledOn(scope)
        tracker.offerAt(saw(full, 0.9f), 3_000L, 3_500L)
        assertEquals(full, tracker.steady)
        assertEquals(listOf(false, false, false), tracker.offerAt(saw(scope), 4_000L, 4_500L, 5_999L))
        assertEquals(full, tracker.steady)
        assertTrue(tracker.offer(saw(scope), 6_000L))
        assertSame(scope, tracker.steady)
    }

    @Test
    fun aPictureThatMovedGetsItsRoomAtOnce() {
        val tracker = settledOn(scope)
        // The new picture reaches higher up and ends earlier at the bottom.
        val moved = PictureRect(0f, 0.05f, 1f, 0.8f)
        assertFalse(tracker.offer(saw(moved, 0.45f), 3_000L))
        assertTrue(tracker.offer(saw(moved, 0.45f), 4_000L))
        // Nothing of the old picture is given up yet, nothing of the new one is cut.
        assertSame(PictureRect(0f, 0.05f, 1f, scope.bottom), tracker.steady)
        // Cutting the bottom takes the long rule: five looks over six seconds.
        assertEquals(listOf(false, false), tracker.offerAt(saw(moved, 0.45f), 5_000L, 6_000L))
        assertFalse(tracker.offer(saw(moved, 0.45f), 8_999L))
        assertTrue(tracker.offer(saw(moved, 0.45f), 9_000L))
        assertSame(moved, tracker.steady)
    }

    @Test
    fun letterboxToPillarboxGoesThroughNoBars() {
        val tracker = settledOn(scope)
        assertFalse(tracker.offer(saw(pillar), 10_000L))
        assertTrue(tracker.offer(saw(pillar), 11_000L))
        assertEquals(full, tracker.steady)
        assertTrue(tracker.offer(saw(pillar), 12_000L))
        assertSame(pillar, tracker.steady)
    }

    // Looks that show nothing

    @Test
    fun darkLooksKeepTheAnswer() {
        val tracker = settledOn(scope)
        var t = 3_000L
        repeat(40) {
            assertFalse(tracker.offer(dark, t))
            t += 1_000L
        }
        assertSame(scope, tracker.steady)
        assertFalse("there is an answer, so the tracker is not blind", tracker.blind)
    }

    @Test
    fun looksWithoutAPictureKeepTheAnswer() {
        val tracker = settledOn(scope)
        var t = 3_000L
        repeat(40) {
            assertFalse(tracker.offer(nothing, t))
            t += 1_000L
        }
        assertSame(scope, tracker.steady)
        assertFalse(tracker.blind)
    }

    @Test
    fun looksThatShowNothingDoNotBreakTheCount() {
        val tracker = BarTracker()
        assertFalse(tracker.offer(saw(scope), 0L))
        assertFalse(tracker.offer(dark, 400L))
        assertFalse(tracker.offer(saw(scope), 1_000L))
        assertFalse(tracker.offer(nothing, 1_500L))
        assertFalse(tracker.offer(dark, 1_800L))
        assertTrue(tracker.offer(saw(scope), 2_000L))
        assertSame(scope, tracker.steady)
    }

    @Test
    fun aPictureThatCannotBeIsIgnored() {
        val tracker = BarTracker()
        val sliver = PictureRect(0.5f, 0.5f, 0.52f, 0.52f)
        val insideOut = PictureRect(0.8f, 0f, 0.2f, 1f)
        val beyond = PictureRect(-0.2f, 0f, 1.2f, 1f)
        for (bad in listOf(sliver, insideOut, beyond)) {
            assertEquals(listOf(false, false, false, false), tracker.offerAt(saw(bad), 0L, 1_000L, 2_000L, 7_000L))
        }
        assertNull(tracker.steady)
        val settled = settledOn(scope)
        assertEquals(listOf(false, false), settled.offerAt(saw(beyond), 3_000L, 4_000L))
        assertSame(scope, settled.steady)
    }

    // Blind

    @Test
    fun blindAfterThreeDarkLooksOverTwoSeconds() {
        val tracker = BarTracker()
        assertFalse(tracker.offer(dark, 0L))
        assertFalse(tracker.blind)
        assertFalse(tracker.offer(dark, 1_000L))
        assertFalse(tracker.blind)
        assertFalse(tracker.offer(dark, 2_000L))
        assertTrue(tracker.blind)
        assertNull(tracker.steady)
        assertFalse(tracker.offer(dark, 3_000L))
        assertTrue("more dark looks keep it blind", tracker.blind)
    }

    @Test
    fun threeDarkLooksInLessThanTwoSecondsAreNotBlindYet() {
        val tracker = BarTracker()
        tracker.offerAt(dark, 0L, 300L, 600L, 1_999L)
        assertFalse(tracker.blind)
        tracker.offer(dark, 2_000L)
        assertTrue(tracker.blind)
    }

    @Test
    fun twoDarkLooksAreNotBlindHoweverFarApart() {
        val tracker = BarTracker()
        tracker.offerAt(dark, 0L, 60_000L)
        assertFalse(tracker.blind)
    }

    @Test
    fun blindEndsWithTheFirstLookThatShowsAnything() {
        val tracker = BarTracker()
        tracker.offerAt(dark, 0L, 1_000L, 2_000L)
        assertTrue(tracker.blind)
        // A menu or a dark scene: no picture found, but the screen is not black.
        assertFalse(tracker.offer(nothing, 2_500L))
        assertFalse(tracker.blind)
        // And being blind again takes three dark looks over two seconds again.
        tracker.offerAt(dark, 3_000L, 4_000L)
        assertFalse(tracker.blind)
        tracker.offer(dark, 5_000L)
        assertTrue(tracker.blind)
        assertFalse(tracker.offer(saw(scope), 5_500L))
        assertFalse(tracker.blind)
    }

    @Test
    fun neverBlindWhileThereIsAnAnswer() {
        val tracker = settledOn(scope)
        tracker.offerAt(dark, 3_000L, 4_000L, 5_000L, 6_000L, 20_000L)
        assertFalse(tracker.blind)
        assertSame(scope, tracker.steady)
    }

    @Test
    fun noBarsSeenBeforeALongBlackStretchIsGivenUp() {
        // A loading picture that fills the screen, then a protected film: black in every look.
        val tracker = settledOn(full)
        assertEquals(listOf(false, false, false), tracker.offerAt(dark, 3_000L, 8_000L, 12_900L))
        assertEquals(full, tracker.steady)
        assertFalse(tracker.blind)
        assertTrue(tracker.offer(dark, 13_000L))
        assertNull(tracker.steady)
        assertTrue(tracker.blind)
        assertFalse(tracker.offer(dark, 14_000L))
        assertTrue(tracker.blind)
        // A film that can be seen after all is measured as at the start.
        assertEquals(listOf(false, true), tracker.offerAt(saw(full), 15_000L, 16_000L))
        assertFalse(tracker.blind)
    }

    @Test
    fun twoBlackLooksFarApartDoNotEndNoBars() {
        val tracker = settledOn(full)
        assertEquals(listOf(false, false), tracker.offerAt(dark, 3_000L, 20_000L))
        assertEquals(full, tracker.steady)
    }

    @Test
    fun darkLooksBetweenPicturesAreNotBlind() {
        val tracker = BarTracker()
        var t = 0L
        // A film with a black frame at every cut: dark, picture, dark, picture ...
        repeat(6) {
            tracker.offer(dark, t)
            assertFalse(tracker.blind)
            tracker.offer(saw(scope), t + 500L)
            assertFalse(tracker.blind)
            t += 1_000L
        }
        assertSame(scope, tracker.steady)
    }

    // Reset

    @Test
    fun resetForgetsTheAnswerAndTheLooks() {
        val tracker = settledOn(scope)
        tracker.reset()
        assertNull(tracker.steady)
        assertFalse(tracker.blind)
        // The looks from before the reset are gone as well.
        assertEquals(listOf(false, false), tracker.offerAt(saw(scope), 2_100L, 3_100L))
        assertNull(tracker.steady)
        assertTrue(tracker.offer(saw(scope), 4_100L))
    }

    @Test
    fun resetForgetsLooksThatHadNotSettledYet() {
        val tracker = BarTracker()
        tracker.offerAt(saw(scope), 0L, 1_000L)
        tracker.reset()
        assertFalse(tracker.offer(saw(scope), 2_000L))
        assertNull(tracker.steady)
        // "Twice in a row" does not reach back over a reset either.
        val settled = settledOn(scope)
        settled.offer(saw(full, 0.9f), 3_000L)
        settled.reset()
        assertFalse(settled.offer(saw(full, 0.9f), 3_100L))
        assertNull(settled.steady)
    }

    @Test
    fun resetEndsBlindnessAndItsCount() {
        val tracker = BarTracker()
        tracker.offerAt(dark, 0L, 1_000L, 2_000L)
        assertTrue(tracker.blind)
        tracker.reset()
        assertFalse(tracker.blind)
        tracker.offerAt(dark, 2_100L, 3_100L)
        assertFalse("the dark looks from before the reset do not count", tracker.blind)
        tracker.offer(dark, 4_100L)
        assertTrue(tracker.blind)
    }

    // Detector and tracker together

    @Test
    fun aFilmWithDarkScenesAndSubtitlesSettlesOnItsLetterbox() {
        val tracker = BarTracker()
        var t = 0L
        var changes = 0
        for (n in 0 until 24) {
            val frame = FrameBuilder.tv(n.toLong()).fill(0)
            when (n % 4) {
                0 -> frame.film(scope, look = n)
                1 -> frame.film(scope, look = n).text(PictureRect(0.25f, 0.895f, 0.75f, 0.945f))
                2 -> frame.night(scope, 0.3f, look = n)
                else -> frame.film(scope, low = 5, high = 12, look = n)
            }
            if (tracker.offer(BarDetector.analyze(frame.build(), frame.width, frame.height), t)) changes++
            t += 500L
        }
        assertEquals("the answer came once and never moved", 1, changes)
        val steady = tracker.steady!!
        assertTrue("top $steady", steady.top >= scope.top && steady.top <= scope.top + 2f / 180f)
        assertTrue("bottom $steady", steady.bottom <= scope.bottom && steady.bottom >= scope.bottom - 2f / 180f)
        assertEquals(0f, steady.left, 0f)
        assertEquals(1f, steady.right, 0f)
    }

    @Test
    fun protectedVideoWithSubtitlesTurnsBlindAndGivesNoAnswer() {
        val tracker = BarTracker()
        var t = 0L
        for (n in 0 until 10) {
            val frame = FrameBuilder.tv(n.toLong()).fill(0)
            if (n % 2 == 0) frame.text(PictureRect(0.2f, 0.82f, 0.8f, 0.92f), lines = 2)
            assertFalse(tracker.offer(BarDetector.analyze(frame.build(), frame.width, frame.height), t))
            t += 700L
        }
        assertNull(tracker.steady)
        assertTrue(tracker.blind)
    }

    @Test
    fun aMenuAfterAFilmTakesTheZoomAwayOrLeavesIt() {
        // Whatever a page of cards reads as, it must not move the answer to another crop.
        val tracker = settledOn(scope)
        var t = 3_000L
        for (n in 0 until 12) {
            val page = FrameBuilder.tv(n.toLong()).fill(if (n % 2 == 0) 0 else 18)
            for (row in 0 until 3) {
                for (card in 0 until 4) {
                    val x = 0.08f + card * 0.23f
                    val y = 0.12f + row * 0.3f
                    page.film(PictureRect(x, y, x + 0.2f, y + 0.2f), look = n * 12 + row * 4 + card)
                }
            }
            tracker.offer(BarDetector.analyze(page.build(), page.width, page.height), t)
            val steady = tracker.steady!!
            assertTrue("answer after a menu: $steady", steady.closeTo(scope, 0.0005f) || steady == full)
            t += 500L
        }
    }

    // Small corrections

    private fun bars(aspect: Float) = FrameReading(PictureRect.forAspect(aspect, 16f / 9f), confidence = 0.9f, dark = false)

    @Test
    fun oneOddLookAmongTheFirstDoesNotSkewTheAnswer() {
        val tracker = BarTracker()
        val film = PictureRect.forAspect(2.35f, 16f / 9f)
        tracker.offer(bars(2.42f), 0)
        tracker.offer(bars(2.35f), 1_200)
        assertTrue(tracker.offer(bars(2.35f), 2_400))
        assertTrue("the answer is ${tracker.steady}", tracker.steady!!.closeTo(film, 0.0005f))
    }

    @Test
    fun fourAgreeingLooksCorrectASmallError() {
        val tracker = BarTracker()
        for (i in 0 until 3) tracker.offer(bars(2.35f), i * 1_200L)
        val before = tracker.steady!!
        // The film turns out to be a little wider: 0.6 % of the height at each edge.
        var changedAt = -1
        for (i in 0 until 6) if (tracker.offer(bars(2.39f), 5_000L + i * 1_200L)) changedAt = i
        assertEquals("the fourth look in a row", 3, changedAt)
        assertTrue(tracker.steady!!.closeTo(PictureRect.forAspect(2.39f, 16f / 9f), 0.0005f))
        assertFalse(tracker.steady!!.closeTo(before, 0.004f))
    }

    @Test
    fun looksThatWobbleByALineNeverMoveTheAnswer() {
        val tracker = BarTracker()
        val film = PictureRect.forAspect(2.39f, 16f / 9f)
        val line = 1f / 540f
        fun wobble(i: Int) = FrameReading(film.copy(top = film.top + (i % 2) * line, bottom = film.bottom - (i % 3 % 2) * line), 0.9f, false)
        for (i in 0 until 3) tracker.offer(wobble(i), i * 1_200L)
        val answer = tracker.steady
        for (i in 3 until 60) assertFalse("look $i moved the answer", tracker.offer(wobble(i), i * 1_200L))
        assertEquals(answer, tracker.steady)
    }

    @Test
    fun unsureLooksDoNotCorrectAnything() {
        val tracker = BarTracker()
        for (i in 0 until 3) tracker.offer(bars(2.35f), i * 1_200L)
        for (i in 0 until 8) assertFalse(tracker.offer(bars(2.39f).copy(confidence = 0.3f), 5_000L + i * 1_200L))
    }
}
