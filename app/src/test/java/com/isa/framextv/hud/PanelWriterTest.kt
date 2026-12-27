package com.isa.framextv.hud

import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.Presets
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Shape
import com.isa.framextv.core.SizeRange
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomMath
import com.isa.framextv.core.ZoomPrefs
import com.isa.framextv.core.ZoomSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The panel's labels, checked with the words that ship in the app. */
class PanelWriterTest {

    private fun write(state: PanelState, selected: PanelRow = PanelRow.ZOOM, comparing: Boolean = false) =
        PanelWriter.write(state, selected, comparing, ShippedWords)

    private fun PanelText.row(row: PanelRow): RowText = rows.single { it.row == row }

    /** The zoom the rest of the app would put on screen for this choice. */
    private fun zoomFor(choice: ZoomChoice, prefs: ZoomPrefs = ZoomPrefs(), detected: PictureRect? = null): ZoomSpec =
        ZoomMath.zoomFor(choice, prefs, detected, FRAME, uniformOnly = false)

    @Test
    fun theHeaderNamesTheAppAndTheFilm() {
        val text = write(panelState(appName = "Netflix", title = "Dune: Part Two"))
        assertEquals("Netflix", text.appName)
        assertEquals("Dune: Part Two", text.title)
    }

    @Test
    fun headerLinesWithNothingToSayAreLeftOut() {
        assertNull(write(panelState(title = null)).title)
        assertNull(write(panelState(title = "   ")).title)
        assertNull(write(panelState(appName = "")).appName)
    }

    @Test
    fun namesAreKeptOnOneLine() {
        val text = write(panelState(appName = " Prime\tVideo ", title = "The Lord of the Rings:\n  The Two Towers"))
        assertEquals("Prime Video", text.appName)
        assertEquals("The Lord of the Rings: The Two Towers", text.title)
    }

    @Test
    fun theZoomLineSaysNoZoomWhenThereIsNone() {
        assertEquals("No zoom", write(panelState(zoom = ZoomSpec.IDENTITY)).zoom)
        // Chosen, but not on screen at the moment (paused, or the viewer is comparing).
        assertEquals("No zoom", write(panelState(choice = ZoomChoice.Aspect(2.39f), zoom = ZoomSpec.IDENTITY)).zoom)
    }

    @Test
    fun theZoomLineGivesTheShapeAndThePercentage() {
        val choice = ZoomChoice.Aspect(2.39f)
        assertEquals("2.39:1 · 134%", write(panelState(choice = choice, zoom = zoomFor(choice))).zoom)

        val bigger = ZoomPrefs(extra = 1.1f)
        assertEquals("2.39:1 · 148%", write(panelState(choice = choice, prefs = bigger, zoom = zoomFor(choice, bigger))).zoom)

        val pillarboxed = ZoomChoice.Aspect(Presets.FOUR_THREE)
        assertEquals("4:3 · 133%", write(panelState(choice = pillarboxed, zoom = zoomFor(pillarboxed))).zoom)
    }

    @Test
    fun theZoomLineGivesBothPercentagesWhenThePictureIsStretched() {
        val choice = ZoomChoice.Aspect(2.39f)
        val stretch = ZoomPrefs(shape = Shape.STRETCH)
        assertEquals(
            "2.39:1 · 100% x 134%",
            write(panelState(choice = choice, prefs = stretch, zoom = zoomFor(choice, stretch))).zoom,
        )
    }

    @Test
    fun onAutoTheZoomLineTakesTheShapeFromWhatWasFound() {
        val zoom = zoomFor(ZoomChoice.Auto, detected = SCOPE)
        assertEquals("2.39:1 · 134%", write(panelState(choice = ZoomChoice.Auto, detected = SCOPE, zoom = zoom)).zoom)
    }

    @Test
    fun withoutAKnownShapeTheZoomLineIsJustThePercentage() {
        val zoom = ZoomSpec(1.2f, 1.2f)
        assertEquals("120%", write(panelState(choice = ZoomChoice.Auto, detected = null, zoom = zoom)).zoom)
        assertEquals("120%", write(panelState(choice = ZoomChoice.Auto, detected = PictureRect.FULL, zoom = zoom)).zoom)
        assertEquals("120%", write(panelState(choice = ZoomChoice.Off, detected = SCOPE, zoom = zoom)).zoom)
    }

    @Test
    fun theDetectionLineSaysWhatWasFound() {
        assertEquals("Bars found: 2.39:1", write(panelState(detected = SCOPE)).detection)
        assertEquals("Bars found: 4:3", write(panelState(detected = PictureRect.forAspect(Presets.FOUR_THREE, FRAME))).detection)
        assertEquals("No bars found", write(panelState(detected = PictureRect.FULL)).detection)
        assertNull(write(panelState(detected = null)).detection)
        // Once zoomed there are none to be seen, and the zoom line names the shape.
        assertNull(write(panelState(detected = SCOPE, zoom = zoomFor(ZoomChoice.Auto, detected = SCOPE))).detection)
    }

    @Test
    fun aMeasuredShapeCloseToAPresetIsCalledByThePresetsName() {
        // A real measurement is a pixel or two off: 2.40 here.
        assertEquals("Bars found: 2.39:1", write(panelState(detected = PictureRect.forAspect(2.40f, FRAME))).detection)
        // Nothing like any preset: say what was measured.
        assertEquals("Bars found: 2.55:1", write(panelState(detected = PictureRect.forAspect(2.55f, FRAME))).detection)
    }

    @Test
    fun aDetectionThatMakesNoSenseIsNotShown() {
        assertNull(write(panelState(detected = PictureRect(0.4f, 0.4f, 0.41f, 0.41f))).detection)
        assertNull(write(panelState(detected = PictureRect(Float.NaN, 0f, 1f, 1f))).detection)
        // A screen shape that makes no sense is taken to be a TV's.
        assertEquals("Bars found: 2.39:1", write(panelState(detected = SCOPE, frameAspect = Float.NaN)).detection)
    }

    @Test
    fun theRowsComeInOrderWithTheirNames() {
        val text = write(panelState())
        assertEquals(PanelRow.ZOOM.page, text.rows.map { it.row })
        assertEquals(
            listOf("Zoom", "Size", "Fill by", "Move picture", "Keep subtitles", "Remember", "Picture settings", "Compare", "Reset to default", "Open ISA FrameX TV"),
            text.rows.map { it.label },
        )
    }

    @Test
    fun theRowsThatCloseAppsAreAPageOfTheirOwn() {
        val text = write(panelState().copy(openCount = 2, closeName = "Netflix"), PanelRow.CLOSE_APP)
        assertEquals(listOf("Close all apps", "Close app"), text.rows.map { it.label })
        assertEquals(listOf("2", "Netflix"), text.rows.map { it.value })
    }

    @Test
    fun exactlyTheSelectedRowIsMarked() {
        for (selected in PanelRow.entries) {
            val text = write(panelState(), selected)
            assertEquals(listOf(selected), text.rows.filter { it.selected }.map { it.row })
        }
    }

    @Test
    fun theZoomRowShowsTheChoice() {
        fun value(choice: ZoomChoice) = write(panelState(choice = choice)).row(PanelRow.ZOOM).value
        assertEquals("Off", value(ZoomChoice.Off))
        assertEquals("Auto", value(ZoomChoice.Auto))
        assertEquals(
            listOf("4:3", "16:9", "1.85:1", "2.00:1", "2.20:1", "2.35:1", "2.39:1", "2.76:1"),
            Presets.ASPECTS.map { value(ZoomChoice.Aspect(it)) },
        )
    }

    @Test
    fun theSizeRowShowsAPercentageOfFullFill() {
        val film = SizeRange(whole = 0.744f, least = 0.5f)
        fun row(prefs: ZoomPrefs) = write(panelState(prefs = prefs).copy(sizes = film)).row(PanelRow.SIZE)
        assertEquals("100%", row(ZoomPrefs()).value)
        assertEquals("110%", row(ZoomPrefs(extra = 1.1f)).value)
        assertEquals("74%", row(ZoomPrefs(extra = 0.744f)).value)
        assertEquals("73%", row(ZoomPrefs(extra = 0.73f)).value)

        // The arrows show which way there is still room to go.
        assertTrue(row(ZoomPrefs()).canGoLeft && row(ZoomPrefs()).canGoRight)
        val least = row(ZoomPrefs(extra = 0.5f))
        assertEquals("50%", least.value)
        assertFalse(least.canGoLeft)
        assertTrue(least.canGoRight)
        val most = row(ZoomPrefs(extra = ZoomPrefs.MAX_EXTRA))
        assertEquals("200%", most.value)
        assertTrue(most.canGoLeft)
        assertFalse(most.canGoRight)
    }

    @Test
    fun theLastLineSaysAtWhichSizeNothingIsCutOff() {
        val film = SizeRange(whole = 0.744f, least = 0.5f)
        fun hint(size: Float) = write(panelState(prefs = ZoomPrefs(extra = size)).copy(sizes = film), PanelRow.SIZE).footer
        assertEquals("All of the film, nothing cut off", hint(0.744f))
        assertEquals("Left or right to change", hint(0.73f))
        assertEquals("Left or right to change", hint(1f))
        // Also where the host has something to say, which it does all the time in an app without titles.
        val state = panelState(prefs = ZoomPrefs(extra = 0.744f), notice = "No title known").copy(sizes = film)
        assertEquals("All of the film, nothing cut off", write(state, PanelRow.SIZE).footer)
        assertEquals("No title known", write(state, PanelRow.ZOOM).footer)
    }

    @Test
    fun theScalesShowWhereTheirValueStands() {
        fun scale(row: PanelRow, prefs: ZoomPrefs) =
            write(panelState(prefs = prefs).copy(sizes = SizeRange(least = 0.5f))).row(row).gauge as Gauge.Scale

        val untouched = scale(PanelRow.SIZE, ZoomPrefs())
        assertEquals(untouched.home, untouched.at, 0f)
        assertEquals(0f, scale(PanelRow.SIZE, ZoomPrefs(extra = 0.5f)).at, 0f)
        assertEquals(1f, scale(PanelRow.SIZE, ZoomPrefs(extra = 2f)).at, 0f)

        assertEquals(Gauge.Scale(0.5f, 0.5f), scale(PanelRow.MOVE, ZoomPrefs()))
        // Right moves the picture up, so up is at the right end.
        assertEquals(1f, scale(PanelRow.MOVE, ZoomPrefs(shiftY = 1f)).at, 0f)
        assertEquals(0f, scale(PanelRow.MOVE, ZoomPrefs(shiftY = -1f)).at, 0f)
    }

    @Test
    fun onlyRowsThatOkWorksShowTheOkKey() {
        fun rows(state: PanelState) = write(state).rows.filter { it.takesOk }.map { it.row }
        assertEquals(listOf(PanelRow.PICTURE, PanelRow.COMPARE, PanelRow.RESET, PanelRow.OPEN_APP), rows(panelState()))
        // With nothing to reset, OK does nothing there.
        assertEquals(listOf(PanelRow.PICTURE, PanelRow.COMPARE, PanelRow.OPEN_APP), rows(panelState().copy(isDefault = true)))
    }

    @Test
    fun theDrawingShowsWhereTheFilmLies() {
        fun film(choice: ZoomChoice = ZoomChoice.Auto, zoom: ZoomSpec = ZoomSpec.IDENTITY, detected: PictureRect? = SCOPE) =
            write(panelState(choice = choice, zoom = zoom, detected = detected)).film

        // As it came: the bars are there.
        assertTrue(film()!!.closeTo(SCOPE, 0.001f))
        // Zoomed: top and bottom reach the edges, and the sides hang over by the same amount.
        val filled = film(zoom = zoomFor(ZoomChoice.Auto, detected = SCOPE))!!
        assertEquals(0f, filled.top, 0.001f)
        assertEquals(1f, filled.bottom, 0.001f)
        assertEquals(-0.172f, filled.left, 0.001f)
        assertEquals(1.172f, filled.right, 0.001f)
        // Smaller than the screen, as only the video chip can.
        assertTrue(film(zoom = ZoomSpec(size = 0.5f), detected = PictureRect.FULL)!!.closeTo(PictureRect(0.25f, 0.25f, 0.75f, 0.75f), 0.001f))
        // A shape picked by hand counts where nothing could be measured. Without either, nobody knows.
        assertTrue(film(choice = ZoomChoice.Aspect(2.39f), detected = null)!!.closeTo(SCOPE, 0.001f))
        assertNull(film(detected = null))
    }

    @Test
    fun theQualityLineComesApartAfterWhatThePictureIs() {
        assertEquals("4K Dolby Vision" to "24 fps · 18 Mbit/s", qualityParts("4K Dolby Vision · 24 fps · 18 Mbit/s"))
        assertEquals("Full HD" to null, qualityParts("Full HD"))
    }

    @Test
    fun theShapeRowShowsTheShape() {
        fun value(shape: Shape) = write(panelState(prefs = ZoomPrefs(shape = shape))).row(PanelRow.SHAPE).value
        assertEquals("Crop", value(Shape.CROP))
        assertEquals("Balanced", value(Shape.BALANCED))
        assertEquals("Stretch", value(Shape.STRETCH))
        assertTrue(write(panelState()).row(PanelRow.SHAPE).available)
    }

    @Test
    fun theShapeRowIsFixedOnCropWhenTheZoomMethodCannotStretch() {
        val row = write(panelState(prefs = ZoomPrefs(shape = Shape.STRETCH), canStretch = false)).row(PanelRow.SHAPE)
        assertEquals("Crop", row.value)
        assertFalse(row.available)
        assertFalse(row.canGoLeft)
        assertFalse(row.canGoRight)
        // Every other row stays usable.
        val others = write(panelState(canStretch = false)).rows.filter { it.row != PanelRow.SHAPE }
        assertTrue(others.all { it.available })
    }

    @Test
    fun theMoveRowSaysWhereThePictureSits() {
        fun row(shiftY: Float) = write(panelState(prefs = ZoomPrefs(shiftY = shiftY))).row(PanelRow.MOVE)
        assertEquals("Centre", row(0f).value)
        assertEquals("Up 20%", row(0.2f).value)
        assertEquals("Down 30%", row(-0.3f).value)
        assertEquals("Up 100%", row(1f).value)
        assertEquals("Down 100%", row(-1f).value)

        // Right moves the picture up, left moves it down.
        assertFalse(row(1f).canGoRight)
        assertTrue(row(1f).canGoLeft)
        assertTrue(row(-1f).canGoRight)
        assertFalse(row(-1f).canGoLeft)
    }

    @Test
    fun theSubtitlesRowIsOnOrOff() {
        assertEquals("Off", write(panelState()).row(PanelRow.SUBTITLES).value)
        assertEquals("On", write(panelState(prefs = ZoomPrefs(keepSubtitles = true))).row(PanelRow.SUBTITLES).value)
    }

    @Test
    fun theRememberRowSaysWhere() {
        fun value(scope: RememberScope) = write(panelState(remember = scope)).row(PanelRow.REMEMBER).value
        assertEquals("This film", value(RememberScope.TITLE))
        assertEquals("This app", value(RememberScope.APP))
        assertEquals("Not at all", value(RememberScope.NONE))
    }

    @Test
    fun theCompareRowSaysWhenTheOriginalIsShowing() {
        assertNull(write(panelState(), PanelRow.COMPARE, comparing = false).row(PanelRow.COMPARE).value)
        assertEquals("Original", write(panelState(), PanelRow.COMPARE, comparing = true).row(PanelRow.COMPARE).value)
    }

    @Test
    fun theDolbyRowSaysWhatIsChosenAndWhatItCosts() {
        val even = write(panelState().copy(dolbySmooth = false), PanelRow.DOLBY)
        assertEquals("No dark strips", even.row(PanelRow.DOLBY).value)
        assertEquals("No dark strips, motion is less smooth", even.footer)
        val smooth = write(panelState().copy(dolbySmooth = true), PanelRow.DOLBY)
        assertEquals("Smooth", smooth.row(PanelRow.DOLBY).value)
        assertEquals("Smooth motion, dark strips can show", smooth.footer)
        val none = write(panelState(), PanelRow.DOLBY)
        assertFalse(none.row(PanelRow.DOLBY).available)
        assertEquals("Only for Dolby Vision", none.footer)
    }

    @Test
    fun thePictureTypeSaysWhatIsOnAndWhatOkDoes() {
        val dolby = write(panelState().copy(kind = PictureKind.DOLBY_VISION, kindRestarts = "Disney+"), PanelRow.KIND)
        assertEquals("Dolby Vision", dolby.row(PanelRow.KIND).value)
        assertEquals("OK to change to HDR10. Disney+ starts again.", dolby.footer)
        val hdr = write(panelState().copy(kind = PictureKind.HDR10), PanelRow.KIND)
        assertEquals("HDR10", hdr.row(PanelRow.KIND).value)
        assertEquals("OK to change to Dolby Vision", hdr.footer)
        assertFalse(write(panelState(), PanelRow.KIND).row(PanelRow.KIND).available)
    }

    @Test
    fun rowsThatOkWorksHaveNoArrows() {
        val text = write(panelState(), PanelRow.COMPARE)
        for (row in listOf(PanelRow.COMPARE, PanelRow.RESET, PanelRow.OPEN_APP)) {
            assertFalse(text.row(row).canGoLeft)
            assertFalse(text.row(row).canGoRight)
        }
        assertNull(text.row(PanelRow.OPEN_APP).value)
    }

    @Test
    fun theLastLineIsAHintForTheRowTheViewerIsOn() {
        fun hint(row: PanelRow, comparing: Boolean = false) = write(panelState(), row, comparing).footer
        assertEquals("Left or right to change, up to close apps", hint(PanelRow.ZOOM))
        for (row in listOf(PanelRow.SIZE, PanelRow.SHAPE, PanelRow.MOVE, PanelRow.SUBTITLES, PanelRow.REMEMBER)) {
            assertEquals("Left or right to change", hint(row))
        }
        assertEquals("OK to see the original", hint(PanelRow.COMPARE))
        assertEquals("OK to see the zoom again", hint(PanelRow.COMPARE, comparing = true))
        assertEquals("OK to open the app", hint(PanelRow.OPEN_APP))
        assertEquals("OK to undo all changes for this film and app", hint(PanelRow.RESET))
        val untouched = write(panelState().copy(isDefault = true), PanelRow.RESET)
        assertEquals("Everything is on default", untouched.footer)
        assertFalse(untouched.row(PanelRow.RESET).available)
        assertFalse(write(panelState()).footerIsNotice)
    }

    @Test
    fun theHintSaysWhyTheShapeCannotBeChanged() {
        assertEquals(
            "Magnifier can only crop",
            write(panelState(canStretch = false, engineName = "Magnifier"), PanelRow.SHAPE).footer,
        )
        assertEquals(
            "This zoom method can only crop",
            write(panelState(canStretch = false, engineName = null), PanelRow.SHAPE).footer,
        )
        // On any other row the ordinary hint stands.
        assertEquals("Left or right to change", write(panelState(canStretch = false), PanelRow.SIZE).footer)
    }

    @Test
    fun aNoticeFromTheHostTakesTheLastLine() {
        val text = write(panelState(notice = "The helper is not running"), PanelRow.SIZE)
        assertEquals("The helper is not running", text.footer)
        assertTrue(text.footerIsNotice)
        // An empty notice is no notice.
        val blank = write(panelState(notice = "  \n"), PanelRow.SIZE)
        assertEquals("Left or right to change", blank.footer)
        assertFalse(blank.footerIsNotice)
    }

    @Test
    fun aNoticeDoesNotHideThatARowWantsOk() {
        // These rows have no value and no arrows: the hint is all that says how to use them.
        val state = panelState(notice = "The helper is not running")
        assertEquals("OK to see the original", write(state, PanelRow.COMPARE).footer)
        assertEquals("OK to see the zoom again", write(state, PanelRow.COMPARE, comparing = true).footer)
        assertEquals("OK to open the app", write(state, PanelRow.OPEN_APP).footer)
        assertFalse(write(state, PanelRow.COMPARE).footerIsNotice)
    }

    @Test
    fun theSameStateGivesTheSameText() {
        // The card skips drawing when the text has not changed, which relies on this.
        assertEquals(write(panelState(), PanelRow.MOVE), write(panelState(), PanelRow.MOVE))
    }

    @Test
    fun everyPhraseHasWordsThatReadPlainly() {
        for (word in Word.entries) {
            val text = ShippedWords.raw(word)
            assertTrue("$word has no words", text.isNotBlank())
            assertFalse("$word shouts: $text", text.contains('!'))
            assertEquals("$word has stray spaces", text.trim(), text)
        }
    }
}
