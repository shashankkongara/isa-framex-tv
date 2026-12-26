package com.isa.framextv.hud

import com.isa.framextv.core.Presets
import com.isa.framextv.core.Profile
import com.isa.framextv.core.Shape
import com.isa.framextv.core.SizeRange
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomMath
import com.isa.framextv.core.ZoomPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SizeStepsTest {

    /** A 2.39:1 film where a film can be made smaller, and where it cannot; and a film without bars. */
    private val film = SizeRange(whole = 0.744f, least = 0.5f)
    private val fixed = SizeRange(whole = 0.744f, least = 0.744f)
    private val noBars = SizeRange(whole = 1f, least = 0.5f)

    @Test
    fun onePressIsOnePercent() {
        assertEquals(ZoomPrefs(extra = 1.01f), SizeSteps.more(ZoomPrefs(), film))
        assertEquals(ZoomPrefs(extra = 0.99f), SizeSteps.less(ZoomPrefs(), film))
        assertEquals(ZoomPrefs(), SizeSteps.less(ZoomPrefs(extra = 1.01f), film))
        assertEquals(ZoomPrefs(), SizeSteps.more(ZoomPrefs(extra = 0.99f), noBars))
    }

    @Test
    fun itStopsWhereNothingIsCutOff() {
        val above = ZoomPrefs(extra = 0.75f)
        val whole = SizeSteps.less(above, film)
        assertEquals(0.744f, whole.extra, 0f)
        assertTrue(SizeSteps.isWhole(whole, film))
        assertFalse(SizeSteps.isWhole(above, film))
        assertEquals(0.73f, SizeSteps.less(whole, film).extra, 0f)
        assertEquals(whole, SizeSteps.more(ZoomPrefs(extra = 0.73f), film))
        assertEquals(above, SizeSteps.more(whole, film))
        // A film without bars is whole at 100 %, which goes without saying.
        assertFalse(SizeSteps.isWhole(ZoomPrefs(), noBars))
    }

    @Test
    fun aWholeSweepMeetsEveryPercentOnce() {
        for ((range, first) in listOf(film to 50, noBars to 50, fixed to 74)) {
            var prefs = ZoomPrefs(extra = range.least)
            val seen = arrayListOf(SizeSteps.percent(prefs, range))
            assertFalse(SizeSteps.canLess(prefs, range))
            assertEquals(prefs, SizeSteps.less(prefs, range))
            while (SizeSteps.canMore(prefs, range)) {
                prefs = SizeSteps.more(prefs, range)
                seen.add(SizeSteps.percent(prefs, range))
            }
            assertEquals((first..200).toList(), seen)
            assertEquals(prefs, SizeSteps.more(prefs, range))
            val back = arrayListOf(SizeSteps.percent(prefs, range))
            while (SizeSteps.canLess(prefs, range)) {
                prefs = SizeSteps.less(prefs, range)
                back.add(SizeSteps.percent(prefs, range))
            }
            assertEquals(seen.reversed(), back)
        }
    }

    @Test
    fun aFilledShareFromAnOlderVersionGoesOnFromWhereItIs() {
        val old = ZoomPrefs(Shape.CROP, fill = 0.5f, shiftY = -0.3f, keepSubtitles = true)
        assertEquals(87, SizeSteps.percent(old, film))
        assertEquals(old.copy(fill = 1f, extra = 0.88f), SizeSteps.more(old, film))
        assertEquals(old.copy(fill = 1f, extra = 0.87f), SizeSteps.less(old, film))
        assertTrue(SizeSteps.isWhole(ZoomPrefs(fill = 0f), film))
    }

    @Test
    fun aStoredSizeThatCannotBeShownCountsAsTheSmallest() {
        val small = ZoomPrefs(extra = 0.6f)
        assertEquals(74, SizeSteps.percent(small, fixed))
        assertFalse(SizeSteps.canLess(small, fixed))
        assertEquals(small, SizeSteps.less(small, fixed))
        assertEquals(0.75f, SizeSteps.more(small, fixed).extra, 0f)
    }

    @Test
    fun nonsenseIsMadeSafeFirst() {
        assertEquals(ZoomPrefs(extra = 1.01f), SizeSteps.more(ZoomPrefs(fill = Float.NaN, extra = Float.NaN), film))
        assertEquals(ZoomPrefs(extra = 1.99f), SizeSteps.less(ZoomPrefs(fill = 7f, extra = 9f), film))
    }

    @Test
    fun everyStepIsBiggerOnTheScreen() {
        val range = ZoomMath.sizesFor(ZoomChoice.Auto, ZoomPrefs(), SCOPE, FRAME, uniformOnly = false, canShrink = true)
        var prefs = ZoomPrefs(extra = 0.5f)
        var scale = 0f
        while (true) {
            val zoom = ZoomMath.zoomFor(SCOPE, prefs, uniformOnly = false, canShrink = true)
            val next = zoom.sx * zoom.size
            assertTrue("from $scale to $next at ${SizeSteps.percent(prefs, range)} %", next > scale)
            if (SizeSteps.isWhole(prefs, range)) assertTrue("the film as it came", zoom.isIdentity)
            scale = next
            if (!SizeSteps.canMore(prefs, range)) break
            prefs = SizeSteps.more(prefs, range)
        }
    }
}

class MoveStepsTest {

    @Test
    fun stepsATenthAtATimeFromTheCentre() {
        assertEquals(0.1f, MoveSteps.up(ZoomPrefs()).shiftY, 0f)
        assertEquals(-0.1f, MoveSteps.down(ZoomPrefs()).shiftY, 0f)
        assertEquals(0f, MoveSteps.down(MoveSteps.up(ZoomPrefs())).shiftY, 0f)
        assertEquals(ZoomPrefs(), MoveSteps.up(MoveSteps.down(ZoomPrefs())))
    }

    @Test
    fun stopsAtBothEnds() {
        val top = ZoomPrefs(shiftY = 1f)
        val bottom = ZoomPrefs(shiftY = -1f)
        assertEquals(top, MoveSteps.up(top))
        assertEquals(bottom, MoveSteps.down(bottom))
        assertFalse(MoveSteps.canUp(top))
        assertTrue(MoveSteps.canDown(top))
        assertTrue(MoveSteps.canUp(bottom))
        assertFalse(MoveSteps.canDown(bottom))
        assertEquals(1f, MoveSteps.up(ZoomPrefs(shiftY = 0.9f)).shiftY, 0f)
        assertEquals(-1f, MoveSteps.down(ZoomPrefs(shiftY = -0.9f)).shiftY, 0f)
    }

    @Test
    fun aValueBetweenStepsGoesToTheNextStep() {
        assertEquals(-0.2f, MoveSteps.up(ZoomPrefs(shiftY = -0.25f)).shiftY, 0f)
        assertEquals(-0.3f, MoveSteps.down(ZoomPrefs(shiftY = -0.25f)).shiftY, 0f)
        assertEquals(0.3f, MoveSteps.up(ZoomPrefs(shiftY = 0.25f)).shiftY, 0f)
        assertEquals(0.2f, MoveSteps.down(ZoomPrefs(shiftY = 0.25f)).shiftY, 0f)
    }

    @Test
    fun aWholeSweepLandsOnCleanValuesEveryStep() {
        var prefs = ZoomPrefs(shiftY = -1f)
        val seen = ArrayList<Int>()
        seen.add(MoveSteps.percent(prefs))
        while (MoveSteps.canUp(prefs)) {
            prefs = MoveSteps.up(prefs)
            seen.add(MoveSteps.percent(prefs))
        }
        assertEquals((-100..100 step 10).toList(), seen)
        assertEquals(ZoomPrefs(shiftY = 1f), prefs)
        while (MoveSteps.canDown(prefs)) prefs = MoveSteps.down(prefs)
        assertEquals(ZoomPrefs(shiftY = -1f), prefs)
    }

    @Test
    fun onlyThePositionChanges() {
        val prefs = ZoomPrefs(Shape.STRETCH, 0.7f, 1f, 0f, true)
        assertEquals(prefs.copy(shiftY = 0.1f), MoveSteps.up(prefs))
    }

    @Test
    fun upReallyMovesThePictureUpOnTheWall() {
        // A point of the frame is higher on the wall when the part of the frame being shown
        // starts further down. That is what "up" must do to the zoom the rest of the app works out.
        val centred = ZoomMath.zoomFor(SCOPE, ZoomPrefs(), uniformOnly = false).visible()
        val up = ZoomMath.zoomFor(SCOPE, MoveSteps.up(ZoomPrefs()), uniformOnly = false).visible()
        val down = ZoomMath.zoomFor(SCOPE, MoveSteps.down(ZoomPrefs()), uniformOnly = false).visible()
        assertTrue(up.top > centred.top)
        assertTrue(down.top < centred.top)
        assertTrue(MoveSteps.percent(MoveSteps.up(ZoomPrefs())) > 0)
        assertTrue(MoveSteps.percent(MoveSteps.down(ZoomPrefs())) < 0)
    }
}

class ZoomChoicesTest {

    @Test
    fun theRowStartsWithWhatIsNeededMost() {
        val shapes = listOf(2.39f, 2.0f, 1.85f, 2.2f, 2.35f, 2.76f, Presets.FOUR_THREE, Presets.SIXTEEN_NINE)
        assertEquals(
            listOf<ZoomChoice>(ZoomChoice.Off, ZoomChoice.Auto) + shapes.map { ZoomChoice.Aspect(it) },
            ZoomChoices.ALL,
        )
        assertEquals(ZoomChoice.Aspect(2.39f), ZoomChoices.next(ZoomChoice.Auto))
    }

    @Test
    fun everyPresetIsInTheRowOnce() {
        val shapes = ZoomChoices.ALL.filterIsInstance<ZoomChoice.Aspect>().map { it.aspect }
        assertEquals(Presets.ASPECTS, shapes.sorted())
    }

    @Test
    fun rightGoesThroughThemAllAndStartsAgain() {
        val seen = ArrayList<ZoomChoice>()
        var choice: ZoomChoice = ZoomChoice.Off
        repeat(ZoomChoices.ALL.size) {
            seen.add(choice)
            choice = ZoomChoices.next(choice)
        }
        assertEquals(ZoomChoices.ALL, seen)
        assertEquals(ZoomChoice.Off, choice)
    }

    @Test
    fun leftGoesThroughThemAllTheOtherWay() {
        val seen = ArrayList<ZoomChoice>()
        var choice: ZoomChoice = ZoomChoice.Off
        repeat(ZoomChoices.ALL.size) {
            choice = ZoomChoices.previous(choice)
            seen.add(choice)
        }
        assertEquals(ZoomChoices.ALL.reversed(), seen)
        assertEquals(ZoomChoice.Aspect(Presets.SIXTEEN_NINE), ZoomChoices.previous(ZoomChoice.Off))
        assertEquals(ZoomChoice.Off, ZoomChoices.previous(ZoomChoice.Auto))
    }

    @Test
    fun aShapeBetweenPresetsStepsToItsNeighboursInWidth() {
        assertEquals(ZoomChoice.Aspect(2.2f), ZoomChoices.next(ZoomChoice.Aspect(2.1f)))
        assertEquals(ZoomChoice.Aspect(2.0f), ZoomChoices.previous(ZoomChoice.Aspect(2.1f)))
        assertEquals(ZoomChoice.Aspect(2.39f), ZoomChoices.next(ZoomChoice.Aspect(2.37f)))
        assertEquals(ZoomChoice.Aspect(2.35f), ZoomChoices.previous(ZoomChoice.Aspect(2.37f)))
        // Narrower than every preset: Auto is what comes before the presets.
        assertEquals(ZoomChoice.Aspect(Presets.FOUR_THREE), ZoomChoices.next(ZoomChoice.Aspect(1f)))
        assertEquals(ZoomChoice.Auto, ZoomChoices.previous(ZoomChoice.Aspect(1f)))
        // Wider than every preset: after the presets it starts again at Off.
        assertEquals(ZoomChoice.Off, ZoomChoices.next(ZoomChoice.Aspect(3f)))
        assertEquals(ZoomChoice.Aspect(2.76f), ZoomChoices.previous(ZoomChoice.Aspect(3f)))
    }

    @Test
    fun aPresetThatWasStoredAndReadBackIsStillThatPreset() {
        for (aspect in Presets.ASPECTS) {
            val stored = Profile.decode(Profile(ZoomChoice.Aspect(aspect)).encode())!!.choice
            assertEquals(ZoomChoices.next(ZoomChoice.Aspect(aspect)), ZoomChoices.next(stored))
        }
        // The same shape written with fewer digits is still the 4:3 preset.
        assertEquals(ZoomChoice.Aspect(Presets.SIXTEEN_NINE), ZoomChoices.next(ZoomChoice.Aspect(1.333f)))
        assertEquals(ZoomChoice.Aspect(2.76f), ZoomChoices.previous(ZoomChoice.Aspect(1.333f)))
    }

    @Test
    fun nonsenseStillLeadsSomewhere() {
        assertEquals(ZoomChoice.Off, ZoomChoices.next(ZoomChoice.Aspect(Float.NaN)))
        assertEquals(ZoomChoice.Auto, ZoomChoices.previous(ZoomChoice.Aspect(Float.NaN)))
    }
}
