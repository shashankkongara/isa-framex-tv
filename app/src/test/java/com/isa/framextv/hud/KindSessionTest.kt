package com.isa.framextv.hud

import com.isa.framextv.core.PictureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KindSessionTest {
    private val session = KindSession()
    private val usual = KindState(PictureKind.DOLBY_VISION, PictureKind.DOLBY_VISION, "Netflix")
    private val waiting = usual.copy(chosen = PictureKind.HDR10)

    @Test
    fun theMenuKeepsItsButtonsUntilRight() {
        for (button in PanelButton.entries) assertEquals(button == PanelButton.RIGHT, session.wants(button))
        assertFalse(session.wants(null))
        assertEquals(KindHint.ENTER, session.hint(usual))
        session.press(PanelButton.RIGHT, usual)
        for (button in PanelButton.entries) assertTrue(session.wants(button))
        assertFalse("volume and play stay with the system", session.wants(null))
    }

    @Test
    fun leftAndBackLeadBack() {
        for (button in listOf(PanelButton.LEFT, PanelButton.BACK)) {
            session.press(PanelButton.RIGHT, usual)
            assertNull(session.press(button, usual))
            assertFalse(session.inside)
        }
    }

    @Test
    fun movingChoosesNothing() {
        session.press(PanelButton.RIGHT, waiting)
        assertEquals("starts on the choice", PictureKind.HDR10, session.selected)
        repeat(3) { assertNull(session.press(PanelButton.DOWN, waiting)) }
        assertEquals(PictureKind.SDR, session.selected)
        assertEquals(KindHint.HD, session.hint(waiting))
        assertEquals(KindAction.Choose(PictureKind.SDR), session.press(PanelButton.OK, waiting))
        repeat(3) { session.press(PanelButton.UP, waiting) }
        assertEquals(PictureKind.DOLBY_VISION, session.selected)
    }

    @Test
    fun theAppIsOnlyEndedByASecondOk() {
        session.press(PanelButton.RIGHT, usual)
        session.press(PanelButton.DOWN, usual)
        assertEquals(KindHint.PICK, session.hint(usual))
        assertEquals(KindAction.Choose(PictureKind.HDR10), session.press(PanelButton.OK, usual))
        assertEquals(KindHint.RESTART, session.hint(waiting))
        assertEquals(KindAction.Restart, session.press(PanelButton.OK, waiting))
        // On a screen without a video app there is nothing to end.
        assertEquals(KindHint.LATER, session.hint(waiting.copy(app = null)))
        assertNull(session.press(PanelButton.OK, waiting.copy(app = null)))
        val done = waiting.copy(active = PictureKind.HDR10)
        assertEquals(KindHint.IN_USE, session.hint(done))
        assertNull(session.press(PanelButton.OK, done))
    }

    @Test
    fun aFailureCanBeTriedAgain() {
        session.press(PanelButton.RIGHT, waiting)
        val failed = waiting.copy(failed = true)
        assertEquals(KindHint.FAILED, session.hint(failed))
        assertEquals(KindAction.Choose(PictureKind.HDR10), session.press(PanelButton.OK, failed))
    }
}
