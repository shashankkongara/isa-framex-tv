package com.isa.framextv.service

import com.isa.framextv.core.ZoomChoice
import org.junit.Assert.assertEquals
import org.junit.Test

class ReasonerTest {

    /** A film playing in a video app with bars found on screen and the zoom on. */
    private val zoomed = ReasonInput(
        screenOff = false, enabled = true, engineReady = true, zooming = true, panelOpen = false,
        comparing = false, eligible = true, choice = ZoomChoice.Auto, watching = true, paused = false,
        preview = false, wantedNone = false, blind = false, source = Detected.Source.PIXELS,
        settling = false, peeking = false,
    )
    private val resting = zoomed.copy(zooming = false)

    @Test
    fun zoomingSaysHowThePictureWasFound() {
        assertEquals(Reason.ZOOM_PIXELS, Reasoner.explain(zoomed))
        assertEquals(Reason.ZOOM_GEOMETRY, Reasoner.explain(zoomed.copy(source = Detected.Source.GEOMETRY)))
        assertEquals(Reason.ZOOM_SHAPE, Reasoner.explain(zoomed.copy(choice = ZoomChoice.Aspect(2.39f))))
        assertEquals(Reason.NO_ENGINE, Reasoner.explain(zoomed.copy(engineReady = false)))
    }

    @Test
    fun theSwitchesComeFirst() {
        assertEquals(Reason.SCREEN_OFF, Reasoner.explain(zoomed.copy(screenOff = true)))
        assertEquals(Reason.SWITCHED_OFF, Reasoner.explain(resting.copy(enabled = false)))
    }

    @Test
    fun restingSaysTheNearestCause() {
        assertEquals(Reason.NOT_A_VIDEO_APP, Reasoner.explain(resting.copy(eligible = false)))
        assertEquals(Reason.CHOICE_OFF, Reasoner.explain(resting.copy(choice = ZoomChoice.Off, wantedNone = true)))
        assertEquals(Reason.NOT_PLAYING, Reasoner.explain(resting.copy(watching = false)))
        assertEquals(Reason.PAUSED, Reasoner.explain(resting.copy(watching = false, paused = true)))
        assertEquals(Reason.PREVIEW, Reasoner.explain(resting.copy(preview = true, wantedNone = true)))
        assertEquals(Reason.SETTLING, Reasoner.explain(resting.copy(settling = true)))
        assertEquals(Reason.SHARPENING, Reasoner.explain(resting.copy(sharpening = true)))
        assertEquals("first things first", Reason.SETTLING, Reasoner.explain(resting.copy(settling = true, sharpening = true)))
        assertEquals(Reason.PEEKING, Reasoner.explain(resting.copy(peeking = true)))
        assertEquals(Reason.COMPARING, Reasoner.explain(resting.copy(panelOpen = true, comparing = true)))
    }

    @Test
    fun noZoomWantedSaysWhatDetectionSaw() {
        val none = resting.copy(wantedNone = true)
        assertEquals(Reason.NO_BARS, Reasoner.explain(none))
        assertEquals(Reason.LOOKING, Reasoner.explain(none.copy(source = null)))
        assertEquals(Reason.BLIND, Reasoner.explain(none.copy(source = null, blind = true)))
        assertEquals(Reason.SHAPE_FITS, Reasoner.explain(none.copy(choice = ZoomChoice.Aspect(1.78f))))
    }

    @Test
    fun measuringAgainIsSaidEvenForAShapeTheViewerPicked() {
        val again = resting.copy(wantedNone = true, source = null, measuringAgain = true)
        assertEquals(Reason.MEASURING, Reasoner.explain(again))
        assertEquals(Reason.MEASURING, Reasoner.explain(again.copy(choice = ZoomChoice.Aspect(2.39f))))
        // A pause explains the missing zoom better than the measuring does.
        assertEquals(Reason.PAUSED, Reasoner.explain(again.copy(watching = false, paused = true)))
    }

    @Test
    fun anAppWhoseVideoIsGoneIsNotPlayingWhateverItSays() {
        val menu = resting.copy(wantedNone = true, source = null, choice = ZoomChoice.Aspect(2.39f), noVideo = true)
        assertEquals(Reason.NOT_PLAYING, Reasoner.explain(menu))
    }

    @Test
    fun withThePanelOpenNotPlayingIsNoReason() {
        val open = resting.copy(panelOpen = true, watching = false, wantedNone = true, source = null)
        assertEquals(Reason.LOOKING, Reasoner.explain(open))
    }

    @Test
    fun aRefusedZoomIsSaidBeforeTheNoteAboutTheVisit() {
        assertEquals("no film", NoticeRule.pick(zoomWanted = true, error = "no film", visitOnly = "this visit"))
        assertEquals("this visit", NoticeRule.pick(zoomWanted = true, error = null, visitOnly = "this visit"))
        // With no zoom wanted nothing is missing on screen.
        assertEquals("this visit", NoticeRule.pick(zoomWanted = false, error = "no film", visitOnly = "this visit"))
        assertEquals("no film", NoticeRule.pick(zoomWanted = false, error = "no film", visitOnly = null))
    }

    @Test
    fun aProjectorThatMeasuresIsSaidToBeLooking() {
        val resting = zoomed.copy(zooming = false, wantedNone = true, source = Detected.Source.GEOMETRY)
        assertEquals(Reason.LOOKING, Reasoner.explain(resting.copy(measuring = true)))
        assertEquals(Reason.NO_BARS, Reasoner.explain(resting))
        assertEquals(Reason.NO_BARS, Reasoner.explain(resting.copy(source = Detected.Source.MEASURED)))
        assertEquals(Reason.ZOOM_PIXELS, Reasoner.explain(zoomed.copy(source = Detected.Source.MEASURED)))
    }
}
