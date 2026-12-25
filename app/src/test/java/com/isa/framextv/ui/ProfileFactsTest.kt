package com.isa.framextv.ui

import com.isa.framextv.core.Profile
import com.isa.framextv.core.Shape
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomPrefs
import com.isa.framextv.ui.ProfileFacts.Kind
import com.isa.framextv.ui.ProfileFacts.Shift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileFactsTest {

    @Test
    fun anOrdinaryAutomaticZoomSaysOnlyItsShape() {
        val facts = ProfileFacts.of(Profile())
        assertEquals(Kind.AUTO, facts.kind)
        assertNull(facts.aspect)
        assertEquals(Shape.CROP, facts.shape)
        assertNull(facts.fillPercent)
        assertNull(facts.extraPercent)
        assertEquals(Shift.NONE, facts.shift)
        assertFalse(facts.keepSubtitles)
    }

    @Test
    fun offSaysNothingElse() {
        // The shaping is stored with the choice, but means nothing while the zoom is off.
        val prefs = ZoomPrefs(Shape.STRETCH, fill = 0.5f, extra = 1.5f, shiftY = 1f, keepSubtitles = true)
        val facts = ProfileFacts.of(Profile(ZoomChoice.Off, prefs))
        assertEquals(ProfileFacts(Kind.OFF, null, null, null, null, Shift.NONE, false), facts)
    }

    @Test
    fun aFixedPictureShapeIsNamedTheWayThePanelNamesIt() {
        assertEquals("2.39:1", ProfileFacts.of(Profile(ZoomChoice.Aspect(2.39f))).aspect)
        assertEquals("4:3", ProfileFacts.of(Profile(ZoomChoice.Aspect(4f / 3f))).aspect)
        assertEquals("16:9", ProfileFacts.of(Profile(ZoomChoice.Aspect(16f / 9f))).aspect)
        assertEquals(Kind.ASPECT, ProfileFacts.of(Profile(ZoomChoice.Aspect(2f))).kind)
    }

    @Test
    fun everythingOutOfTheOrdinaryIsTold() {
        val prefs = ZoomPrefs(Shape.BALANCED, fill = 0.8f, extra = 1.05f, shiftY = -0.25f, keepSubtitles = true)
        val facts = ProfileFacts.of(Profile(ZoomChoice.Aspect(2.39f), prefs))
        assertEquals(Shape.BALANCED, facts.shape)
        assertEquals(80, facts.fillPercent)
        assertEquals(5, facts.extraPercent)
        assertEquals(Shift.UP, facts.shift)
        assertTrue(facts.keepSubtitles)
    }

    @Test
    fun movedDown() {
        val facts = ProfileFacts.of(Profile(ZoomChoice.Auto, ZoomPrefs(shiftY = 0.5f)))
        assertEquals(Shift.DOWN, facts.shift)
    }

    @Test
    fun differencesTooSmallToSeeAreLeftOut() {
        val prefs = ZoomPrefs(fill = 0.999f, extra = 1.002f, shiftY = 0.01f)
        val facts = ProfileFacts.of(Profile(ZoomChoice.Auto, prefs))
        assertNull(facts.fillPercent)
        assertNull(facts.extraPercent)
        assertEquals(Shift.NONE, facts.shift)
    }

    @Test
    fun valuesOutOfRangeAreReadTheWayTheZoomReadsThem() {
        val prefs = ZoomPrefs(fill = -3f, extra = 9f, shiftY = Float.NaN)
        val facts = ProfileFacts.of(Profile(ZoomChoice.Auto, prefs))
        assertEquals(0, facts.fillPercent)
        assertEquals(100, facts.extraPercent)
        assertEquals(Shift.NONE, facts.shift)
    }

    @Test
    fun whatWasSavedIsWhatIsTold() {
        val saved = Profile(ZoomChoice.Aspect(2.2f), ZoomPrefs(Shape.STRETCH, 0.6f, 1.2f, 0.4f, true))
        val read = Profile.decode(saved.encode())!!
        assertEquals(ProfileFacts.of(saved), ProfileFacts.of(read))
    }
}
