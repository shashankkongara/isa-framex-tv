package com.isa.framextv.hud

import com.isa.framextv.core.Presets
import com.isa.framextv.core.Profile
import com.isa.framextv.core.Shape
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomMath
import com.isa.framextv.core.ZoomPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SizeStepsTest {

    @Test
    fun fromFullFillMoreAddsExtraAndLessTakesFillAway() {
        val full = ZoomPrefs()
        assertEquals(ZoomPrefs(fill = 1f, extra = 1.02f), SizeSteps.more(full))
        assertEquals(ZoomPrefs(fill = 0.9f, extra = 1f), SizeSteps.less(full))
    }

    @Test
    fun lessTakesExtraOffBeforeFill() {
        assertEquals(ZoomPrefs(fill = 1f, extra = 1.08f), SizeSteps.less(ZoomPrefs(fill = 1f, extra = 1.1f)))
        assertEquals(ZoomPrefs(fill = 1f, extra = 1f), SizeSteps.less(ZoomPrefs(fill = 1f, extra = 1.02f)))
        // Both set at once (not reachable from the panel, but a stored profile may have it).
        assertEquals(ZoomPrefs(fill = 0.5f, extra = 1.08f), SizeSteps.less(ZoomPrefs(fill = 0.5f, extra = 1.1f)))
    }

    @Test
    fun moreFillsUpBeforeAddingExtra() {
        assertEquals(ZoomPrefs(fill = 0.6f, extra = 1f), SizeSteps.more(ZoomPrefs(fill = 0.5f)))
        assertEquals(ZoomPrefs(fill = 1f, extra = 1f), SizeSteps.more(ZoomPrefs(fill = 0.9f)))
        assertEquals(ZoomPrefs(fill = 0.6f, extra = 1.1f), SizeSteps.more(ZoomPrefs(fill = 0.5f, extra = 1.1f)))
    }

    @Test
    fun stopsAtBothEnds() {
        val least = ZoomPrefs(fill = 0f, extra = 1f)
        val most = ZoomPrefs(fill = 1f, extra = ZoomPrefs.MAX_EXTRA)
        assertEquals(least, SizeSteps.less(least))
        assertEquals(most, SizeSteps.more(most))
        assertFalse(SizeSteps.canLess(least))
        assertTrue(SizeSteps.canMore(least))
        assertTrue(SizeSteps.canLess(most))
        assertFalse(SizeSteps.canMore(most))
        assertEquals(ZoomPrefs(fill = 1f, extra = 2f), SizeSteps.more(ZoomPrefs(fill = 1f, extra = 1.98f)))
        assertEquals(ZoomPrefs(fill = 0f, extra = 1f), SizeSteps.less(ZoomPrefs(fill = 0.1f)))
    }

    @Test
    fun aValueBetweenStepsGoesToTheNextStep() {
        assertEquals(0.9f, SizeSteps.more(ZoomPrefs(fill = 0.85f)).fill, 0f)
        assertEquals(0.8f, SizeSteps.less(ZoomPrefs(fill = 0.85f)).fill, 0f)
        assertEquals(1.06f, SizeSteps.more(ZoomPrefs(extra = 1.05f)).extra, 0f)
        assertEquals(1.04f, SizeSteps.less(ZoomPrefs(extra = 1.05f)).extra, 0f)
        // A hair off a step counts as on it: one press is one whole step, not a sliver.
        assertEquals(0.4f, SizeSteps.more(ZoomPrefs(fill = 0.30001f)).fill, 0f)
        assertEquals(0.2f, SizeSteps.less(ZoomPrefs(fill = 0.30001f)).fill, 0f)
        assertEquals(0.4f, SizeSteps.more(ZoomPrefs(fill = 0.29999f)).fill, 0f)
        assertEquals(0.2f, SizeSteps.less(ZoomPrefs(fill = 0.29999f)).fill, 0f)
    }

    @Test
    fun aWholeSweepLandsOnCleanValuesEveryStep() {
        var prefs = ZoomPrefs(fill = 0f, extra = 1f)
        val seen = ArrayList<Int>()
        seen.add(SizeSteps.percent(prefs))
        while (SizeSteps.canMore(prefs)) {
            prefs = SizeSteps.more(prefs)
            seen.add(SizeSteps.percent(prefs))
        }
        // 0 % to 100 % in tens, then 102 % to 200 % in twos.
        assertEquals((0..100 step 10).toList() + (102..200 step 2).toList(), seen)
        assertEquals(ZoomPrefs(fill = 1f, extra = 2f), prefs)

        val back = ArrayList<Int>()
        back.add(SizeSteps.percent(prefs))
        while (SizeSteps.canLess(prefs)) {
            prefs = SizeSteps.less(prefs)
            back.add(SizeSteps.percent(prefs))
        }
        assertEquals(seen.reversed(), back)
        assertEquals(ZoomPrefs(fill = 0f, extra = 1f), prefs)
    }

    @Test
    fun onlyTheSizeChanges() {
        val prefs = ZoomPrefs(Shape.BALANCED, 0.5f, 1f, -0.3f, true)
        assertEquals(prefs.copy(fill = 0.6f), SizeSteps.more(prefs))
        assertEquals(prefs.copy(fill = 0.4f), SizeSteps.less(prefs))
    }

    @Test
    fun nonsenseIsMadeSafeFirst() {
        assertEquals(ZoomPrefs(fill = 1f, extra = 1.02f), SizeSteps.more(ZoomPrefs(fill = Float.NaN, extra = Float.NaN)))
        assertEquals(ZoomPrefs(fill = 1f, extra = 1.98f), SizeSteps.less(ZoomPrefs(fill = 7f, extra = 9f)))
        assertEquals(ZoomPrefs(fill = 0.1f, extra = 1f), SizeSteps.more(ZoomPrefs(fill = -3f, extra = 0.2f)))
    }

    @Test
    fun percentIsOfFullFill() {
        assertEquals(100, SizeSteps.percent(ZoomPrefs()))
        assertEquals(50, SizeSteps.percent(ZoomPrefs(fill = 0.5f)))
        assertEquals(0, SizeSteps.percent(ZoomPrefs(fill = 0f)))
        assertEquals(110, SizeSteps.percent(ZoomPrefs(extra = 1.1f)))
        assertEquals(200, SizeSteps.percent(ZoomPrefs(extra = 2f)))
        // With both set, "more" must still read as more and "less" as less.
        val both = ZoomPrefs(fill = 0.5f, extra = 1.1f)
        assertTrue(SizeSteps.percent(SizeSteps.more(both)) > SizeSteps.percent(both))
        assertTrue(SizeSteps.percent(SizeSteps.less(both)) < SizeSteps.percent(both))
    }

    @Test
    fun biggerSizeNeverMeansASmallerPicture() {
        var prefs = ZoomPrefs(fill = 0f, extra = 1f)
        var scale = ZoomMath.zoomFor(SCOPE, prefs, uniformOnly = false).sx
        while (SizeSteps.canMore(prefs)) {
            prefs = SizeSteps.more(prefs)
            val next = ZoomMath.zoomFor(SCOPE, prefs, uniformOnly = false).sx
            assertTrue("zoom went from $scale to $next at ${SizeSteps.percent(prefs)} %", next >= scale)
            scale = next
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
