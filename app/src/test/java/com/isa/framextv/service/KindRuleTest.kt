package com.isa.framextv.service

import com.isa.framextv.core.PictureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KindRuleTest {
    private val rule = KindRule()
    private fun due(kind: PictureKind = PictureKind.HDR10, atRest: Boolean = true) = rule.due(kind, atRest)

    @Test
    fun waitsForTheHelperAndForTheFilmToEnd() {
        assertNull(due())
        rule.told(true, PictureKind.DOLBY_VISION)
        assertNull(due(atRest = false))
        assertEquals(PictureKind.HDR10, due())
        rule.asked()
        assertNull("one order at a time", due())
        rule.answered(PictureKind.HDR10, true)
        assertNull(due())
        assertEquals(PictureKind.DOLBY_VISION, due(PictureKind.DOLBY_VISION))
    }

    @Test
    fun doesNothingWhereItCannotBeDone() {
        rule.told(false, null)
        assertNull(due())
    }

    @Test
    fun aFailureIsNotRepeatedByItself() {
        rule.told(true, PictureKind.DOLBY_VISION)
        rule.asked()
        rule.answered(PictureKind.HDR10, false)
        assertNull(due())
        rule.chosen()
        assertEquals(PictureKind.HDR10, due())
    }

    @Test
    fun aLostHelperIsAskedAnew() {
        rule.told(true, PictureKind.HDR10)
        rule.asked()
        rule.linkLost()
        assertNull(due())
        rule.told(true, PictureKind.DOLBY_VISION)
        assertEquals(PictureKind.HDR10, due())
    }

    @Test
    fun switchedOffMeansNothingIsChanged() {
        assertEquals(PictureKind.DOLBY_VISION, KindRule.wanted(false, PictureKind.SDR))
        assertEquals(PictureKind.SDR, KindRule.wanted(true, PictureKind.SDR))
    }
}
