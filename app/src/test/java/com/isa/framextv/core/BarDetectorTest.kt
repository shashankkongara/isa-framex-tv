package com.isa.framextv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class BarDetectorTest {
    private val wide = 16f / 9f
    private val scope = PictureRect.forAspect(2.39f, wide)

    private fun look(frame: FrameBuilder): FrameReading = BarDetector.analyze(frame.build(), frame.width, frame.height)

    /** A black frame with a bright film in [picture]. */
    private fun film(picture: PictureRect, bars: Int = 0): FrameBuilder = FrameBuilder.tv().fill(bars).film(picture)

    /**
     * Each edge must sit on the picture, never on the bar: where the frame has a bar, the found
     * edge may be up to two lines inside the true one and never outside it; where it has none,
     * the found edge must be the frame's own.
     */
    private fun assertPicture(expected: PictureRect, reading: FrameReading, frame: FrameBuilder, slackLines: Float = 2f) {
        val found = reading.picture ?: throw AssertionError("no picture found, expected $expected")
        assertFalse("a frame with a picture is not dark", reading.dark)
        assertEdge("left", expected.left, found.left, frame.width, 1f, slackLines)
        assertEdge("top", expected.top, found.top, frame.height, 1f, slackLines)
        assertEdge("right", expected.right, found.right, frame.width, -1f, slackLines)
        assertEdge("bottom", expected.bottom, found.bottom, frame.height, -1f, slackLines)
    }

    private fun assertEdge(name: String, expected: Float, found: Float, lines: Int, inwards: Float, slackLines: Float) {
        if (expected <= 0f || expected >= 1f) {
            assertEquals("$name edge of a side without a bar", expected, found, 0f)
            return
        }
        val inside = (found - expected) * inwards * lines
        assertTrue("$name edge is $inside lines inside the picture (found $found, true $expected)", inside >= -0.01f && inside <= slackLines + 0.01f)
    }

    private fun assertNothing(reading: FrameReading) {
        assertNull("expected no picture, got ${reading.picture}", reading.picture)
        assertFalse("content on screen is not dark", reading.dark)
        assertTrue("no picture means low confidence", reading.confidence <= 0.3f)
    }

    private fun assertDark(reading: FrameReading) {
        assertNull("expected no picture, got ${reading.picture}", reading.picture)
        assertTrue("expected a dark frame", reading.dark)
    }

    /** Protected video leaves a black hole; how much is drawn over it tells a menu from the film alone. */
    @Test
    fun aDarkFrameSaysHowMuchOfItIsLit() {
        val empty = look(FrameBuilder.tv())
        assertDark(empty)
        assertEquals(0f, empty.lit, 0f)
        // A title and two buttons on top of a trailer.
        val menu = look(
            FrameBuilder.tv().box(PictureRect(0.05f, 0.2f, 0.35f, 0.3f), 200)
                .box(PictureRect(0.05f, 0.6f, 0.25f, 0.68f), 235)
                .box(PictureRect(0.05f, 0.7f, 0.25f, 0.78f), 90),
        )
        assertDark(menu)
        assertEquals(0.062f, menu.lit, 0.005f)
    }

    /** The size the frame sampler hands over: finer in height, so the edges come out nearly exact. */
    @Test
    fun edgesAreExactAtTheSamplersSize() {
        for (aspect in floatArrayOf(2.39f, 2.35f, 2f, 1.85f, 4f / 3f)) {
            val picture = PictureRect.forAspect(aspect, wide)
            for (look in 0 until 4) {
                val frame = FrameBuilder(480, 540, 7L + look).fill(16).film(picture, look = look).grain(3)
                val reading = look(frame)
                assertPicture(picture, reading, frame, slackLines = 1.5f)
                val zoom = ZoomMath.zoomFor(reading.picture!!, ZoomPrefs(), uniformOnly = false)
                val ideal = maxOf(aspect / wide, wide / aspect)
                assertTrue("$aspect:1 zooms by ${zoom.sx}, ideal is $ideal", zoom.sx >= ideal - 0.001f && zoom.sx <= ideal * 1.011f)
            }
        }
    }

    // Letterbox, pillarbox, windowbox

    @Test
    fun letterbox239() = letterbox(2.39f)

    @Test
    fun letterbox235() = letterbox(2.35f)

    @Test
    fun letterbox200() = letterbox(2.0f)

    @Test
    fun letterbox185() = letterbox(1.85f)

    private fun letterbox(aspect: Float) {
        val picture = PictureRect.forAspect(aspect, wide)
        val frame = film(picture)
        val reading = look(frame)
        assertPicture(picture, reading, frame)
        assertTrue("a bright, even letterbox is a sure thing", reading.confidence >= 0.9f)
        val found = reading.picture!!
        assertEquals("top and bottom bars are equal", found.top, 1f - found.bottom, 0.0001f)
    }

    @Test
    fun pillarbox43() {
        val picture = PictureRect.forAspect(4f / 3f, wide)
        val frame = film(picture)
        val reading = look(frame)
        assertPicture(picture, reading, frame)
        assertTrue(reading.confidence >= 0.9f)
        assertEquals(reading.picture!!.left, 1f - reading.picture!!.right, 0.0001f)
    }

    @Test
    fun windowbox() {
        val picture = PictureRect(0.125f, 0.1f, 0.875f, 0.9f)
        val frame = film(picture)
        val reading = look(frame)
        assertPicture(picture, reading, frame)
        assertTrue(reading.confidence >= 0.9f)
    }

    @Test
    fun greyBarsWithNoise() {
        for (level in 16..20) {
            val frame = film(scope, bars = level).grain(3)
            assertPicture(scope, look(frame), frame)
            val pillar = PictureRect.forAspect(4f / 3f, wide)
            val sides = film(pillar, bars = level).grain(4)
            assertPicture(pillar, look(sides), sides)
        }
    }

    @Test
    fun everyPictureShapeBetweenFlatAndScope() {
        var aspect = 1.85f
        while (aspect <= 2.76f) {
            val picture = PictureRect.forAspect(aspect, wide)
            val frame = film(picture)
            assertPicture(picture, look(frame), frame)
            aspect += 0.03f
        }
    }

    // Things drawn in the bars

    @Test
    fun subtitlesInTheBottomBar() {
        val plain = look(film(scope)).picture!!
        val oneLine = film(scope).text(PictureRect(0.25f, 0.895f, 0.75f, 0.945f))
        val twoLines = film(scope).text(PictureRect(0.2f, 0.885f, 0.8f, 0.985f), lines = 2)
        for (frame in listOf(oneLine, twoLines)) {
            val reading = look(frame)
            assertPicture(scope, reading, frame)
            assertEquals("subtitles must not move the edge", plain, reading.picture)
            assertTrue("still sure enough to act on", reading.confidence >= 0.5f)
        }
    }

    @Test
    fun subtitlesInTheTopBar() {
        val frame = film(scope).text(PictureRect(0.3f, 0.03f, 0.7f, 0.09f))
        assertPicture(scope, look(frame), frame)
    }

    @Test
    fun subtitlesAcrossThePicturesEdge() {
        // Half on the picture, half in the bar: the edge is still where the top bar says it is.
        val frame = film(scope).text(PictureRect(0.3f, 0.84f, 0.7f, 0.9f))
        assertPicture(scope, look(frame), frame)
    }

    @Test
    fun logoInABarCorner() {
        val small = film(scope).box(PictureRect(0.92f, 0.03f, 0.96f, 0.09f), 210)
        val big = film(scope).box(PictureRect(0.84f, 0.02f, 0.96f, 0.1f), 210)
        val bottomLeft = film(scope).box(PictureRect(0.03f, 0.9f, 0.12f, 0.97f), 210)
        for (frame in listOf(small, big, bottomLeft)) assertPicture(scope, look(frame), frame)
    }

    @Test
    fun logoInAPillarboxBar() {
        val picture = PictureRect.forAspect(4f / 3f, wide)
        val frame = film(picture).box(PictureRect(0.02f, 0.05f, 0.1f, 0.15f), 210)
        assertPicture(picture, look(frame), frame)
    }

    @Test
    fun playerControlsOverTheBottomBarOnly() {
        val frame = film(scope)
            .box(PictureRect(0.05f, 0.925f, 0.95f, 0.935f), 220)
            .text(PictureRect(0.05f, 0.95f, 0.16f, 0.98f))
            .text(PictureRect(0.84f, 0.95f, 0.95f, 0.98f))
        assertPicture(scope, look(frame), frame)
    }

    @Test
    fun playerControlsAndTitleOverBothBars() {
        // Nothing clean is left to measure from, so the detector must not guess.
        val frame = film(scope)
            .text(PictureRect(0.05f, 0.025f, 0.45f, 0.095f))
            .box(PictureRect(0.05f, 0.925f, 0.95f, 0.935f), 220)
            .text(PictureRect(0.05f, 0.95f, 0.16f, 0.98f))
        assertNothing(look(frame))
    }

    @Test
    fun aBigOverlayOverABar() {
        // A panel that covers most of the bottom bar and reaches into the picture.
        val frame = film(scope).box(PictureRect(0.1f, 0.7f, 0.9f, 0.97f), 60).text(PictureRect(0.15f, 0.75f, 0.85f, 0.95f), lines = 3)
        val reading = look(frame)
        assertTrue("an overlay must never shrink the picture", reading.picture == null || reading.picture == PictureRect.FULL)
        assertFalse(reading.dark)
    }

    @Test
    fun aPanelOverABarIsNotPicture() {
        // The film's own edge still shows beside the panel, at the place the top bar points to.
        for (level in listOf(40, 90, 200)) {
            for (width in listOf(0.7f, 0.8f, 0.9f)) {
                val side = (1f - width) / 2f
                val toTheEdge = film(scope).box(PictureRect(side, 0.75f, 1f - side, 1f), level)
                val shortOfIt = film(scope).box(PictureRect(side, 0.75f, 1f - side, 0.97f), level)
                val overTheBarOnly = film(scope).box(PictureRect(side, 0.89f, 1f - side, 0.98f), level)
                for (frame in listOf(toTheEdge, shortOfIt, overTheBarOnly)) assertNothing(look(frame))
            }
        }
        // The same over the top bar, and over a side bar of a pillarbox.
        assertNothing(look(film(scope).box(PictureRect(0.1f, 0f, 0.9f, 0.3f), 90)))
        val pillar = PictureRect.forAspect(4f / 3f, wide)
        assertNothing(look(film(pillar).box(PictureRect(0.7f, 0.1f, 1f, 0.9f), 90)))
    }

    @Test
    fun aSeeThroughPanelOverABarIsNotPicture() {
        // A grey veil over the lower part of the screen, as wide as the screen: the bar under it
        // is no longer black, but the film still shows through above it.
        val veiled = film(scope).build()
        val width = 320
        for (y in 126 until 180) {
            for (x in 0 until width) {
                val under = veiled[y * width + x].toInt() and 0xff
                veiled[y * width + x] = (under * 0.4f + 90f * 0.6f).toInt().toByte()
            }
        }
        assertNothing(BarDetector.analyze(veiled, width, 180))
    }

    @Test
    fun aRowOfSmallPicturesOverABarIsNotPicture() {
        val frame = film(scope)
        for (i in 0 until 5) {
            val x = 0.04f + i * 0.19f
            frame.film(PictureRect(x, 0.72f, x + 0.17f, 0.96f), look = 30 + i)
        }
        assertNothing(look(frame))
    }

    @Test
    fun aSheetThatHidesABarCompletelyIsNeverACropOfTheFilm() {
        // Nothing of the film's lower edge is left to see, so this cannot be told from a film
        // with a bar on one side. What matters: the answer is unsure and no smaller than the film.
        val frame = film(scope).box(PictureRect(0f, 0.7f, 1f, 1f), 90).text(PictureRect(0.1f, 0.76f, 0.6f, 0.94f), lines = 3)
        val reading = look(frame)
        assertFalse(reading.dark)
        val found = reading.picture
        if (found != null) {
            assertTrue("unsure: ${reading.confidence}", reading.confidence < 0.5f)
            assertTrue("no smaller than the film: $found", found.top <= scope.top + 2f / 180f && found.bottom >= scope.bottom)
            assertEquals(0f, found.left, 0f)
            assertEquals(1f, found.right, 0f)
        }
    }

    @Test
    fun barsOfSlightlyDifferentSizeAreStillMeasured() {
        // A film that sits a few lines too high: no panel, just a picture that is off centre.
        for (shift in listOf(0.015f, 0.02f, 0.03f, 0.05f)) {
            val picture = PictureRect(0f, scope.top - shift, 1f, scope.bottom - shift)
            val frame = film(picture)
            val reading = look(frame)
            assertPicture(picture, reading, frame)
        }
    }

    /**
     * What this app's own test film looks like: a slope of colour with a white rim, and a line of
     * yellow text at 93 % of the screen's height, which is in the lower bar of a wide film.
     */
    private fun testFilm(aspect: Float): Pair<FrameBuilder, PictureRect> {
        val picture = PictureRect.forAspect(aspect, wide)
        val rimX = 6f / 1920f
        val rimY = 6f / 1080f
        val frame = FrameBuilder.tv().fill(0)
            .slope(picture, 71, 164)
            .box(PictureRect(picture.left, picture.top, picture.right, picture.top + rimY), 255)
            .box(PictureRect(picture.left, picture.bottom - rimY, picture.right, picture.bottom), 255)
            .box(PictureRect(picture.left, picture.top, picture.left + rimX, picture.bottom), 255)
            .box(PictureRect(picture.right - rimX, picture.top, picture.right, picture.bottom), 255)
            .text(PictureRect(0.355f, 0.898f, 0.645f, 0.93f), level = 244)
        return frame to picture
    }

    @Test
    fun theAppsOwnTestFilm() {
        for (aspect in listOf(4f / 3f, 1f, 1.85f, 2.0f, 2.35f, 2.39f, 2.76f)) {
            val (frame, picture) = testFilm(aspect)
            val reading = look(frame)
            assertPicture(picture, reading, frame)
            assertTrue("$aspect: sure enough for the quick rule (${reading.confidence})", reading.confidence >= 0.5f)
        }
    }

    @Test
    fun theAppsOwnTestFilmWithItsTextAcrossTheEdge() {
        // At 2.2:1 the yellow text lies half on the picture and half in the bar.
        val (frame, picture) = testFilm(2.2f)
        val reading = look(frame)
        assertFalse(reading.dark)
        if (reading.picture != null) assertPicture(picture, reading, frame)
    }

    // Dark frames

    @Test
    fun solidBlack() {
        assertDark(look(FrameBuilder.tv().fill(0)))
        for (level in 16..20) assertDark(look(FrameBuilder.tv().fill(level).grain(3)))
    }

    @Test
    fun blackWithSubtitles() {
        // Protected video: the film is black in the screenshot, the subtitles are not.
        assertDark(look(FrameBuilder.tv().fill(0).text(PictureRect(0.2f, 0.82f, 0.8f, 0.92f), lines = 2)))
        assertDark(look(FrameBuilder.tv().fill(0).text(PictureRect(0.15f, 0.86f, 0.85f, 0.91f))))
        assertDark(look(FrameBuilder.tv().fill(17).grain(2).text(PictureRect(0.2f, 0.05f, 0.8f, 0.1f))))
    }

    @Test
    fun blackWithSubtitlesAndALogo() {
        val frame = FrameBuilder.tv().fill(0)
            .text(PictureRect(0.2f, 0.82f, 0.8f, 0.92f), lines = 2)
            .box(PictureRect(0.88f, 0.05f, 0.95f, 0.12f), 200)
        assertDark(look(frame))
    }

    @Test
    fun blackWithPlayerControls() {
        val frame = FrameBuilder.tv().fill(0)
            .text(PictureRect(0.05f, 0.05f, 0.4f, 0.1f))
            .box(PictureRect(0.05f, 0.9f, 0.95f, 0.91f), 220)
            .text(PictureRect(0.05f, 0.93f, 0.15f, 0.96f))
        assertDark(look(frame))
    }

    @Test
    fun darkSceneWithOneBrightSpot() {
        // A lamp in a night scene: far too little to tell where the picture ends.
        assertDark(look(FrameBuilder.tv().fill(0).box(PictureRect(0.6f, 0.3f, 0.68f, 0.42f), 230)))
        assertDark(look(FrameBuilder.tv().fill(0).film(PictureRect(0.3f, 0.4f, 0.5f, 0.6f))))
        // A bigger light is content, but still no picture with edges.
        val window = look(FrameBuilder.tv().fill(0).film(PictureRect(0.25f, 0.3f, 0.7f, 0.7f)))
        assertNothing(window)
    }

    @Test
    fun nightSceneInsideALetterbox() {
        for (share in listOf(0.1f, 0.2f, 0.3f, 0.4f, 0.5f)) {
            val reading = look(FrameBuilder.tv().fill(0).night(scope, share, look = (share * 10).toInt()))
            assertNull("a night scene shows no trustworthy edge (lit share $share)", reading.picture)
        }
    }

    @Test
    fun sceneDarkNextToABar() {
        // The top third of the picture is black sky; the bottom bar alone cannot place the top edge.
        val frame = film(scope).box(PictureRect(0f, scope.top, 1f, 0.4f), 6)
        assertNothing(look(frame))
        // The same with a ragged skyline instead of a straight one.
        val skyline = film(scope).box(PictureRect(0f, scope.top, 1f, 0.3f), 6)
            .box(PictureRect(0.2f, 0.3f, 0.5f, 0.38f), 6).box(PictureRect(0.7f, 0.3f, 0.9f, 0.45f), 6)
        assertNothing(look(skyline))
    }

    @Test
    fun fadeNeverMovesTheEdges() {
        val sure = look(film(scope)).picture!!
        for (high in listOf(230, 160, 110, 80, 60, 45, 35, 28, 20, 10)) {
            val reading = look(FrameBuilder.tv().fill(0).film(scope, low = high / 5, high = high))
            val found = reading.picture ?: continue
            assertTrue("a darker frame may say nothing, but not something else ($high: $found)", found.closeTo(sure, 0.012f))
        }
        assertDark(look(FrameBuilder.tv().fill(0).film(scope, low = 2, high = 10)))
    }

    // No bars

    @Test
    fun noBars() {
        val reading = look(FrameBuilder.tv().film(PictureRect.FULL))
        assertEquals(PictureRect.FULL, reading.picture)
        assertTrue("content without bars is a sure thing", reading.confidence >= 0.8f)
        assertFalse(reading.dark)
    }

    @Test
    fun noBarsWithSubtitlesOnThePicture() {
        val reading = look(FrameBuilder.tv().film(PictureRect.FULL).text(PictureRect(0.2f, 0.82f, 0.8f, 0.92f), lines = 2))
        assertEquals(PictureRect.FULL, reading.picture)
    }

    @Test
    fun noBarsOnAPlainLightPage() {
        assertEquals(PictureRect.FULL, look(FrameBuilder.tv().fill(60)).picture)
    }

    @Test
    fun barsThinnerThanOneAndAHalfPercentAreNoBars() {
        // One percent of black above and below: two lines of 180.
        val reading = look(film(PictureRect(0f, 0.01f, 1f, 0.99f)))
        assertEquals(PictureRect.FULL, reading.picture)
        val sides = look(film(PictureRect(0.01f, 0f, 0.99f, 1f)))
        assertEquals(PictureRect.FULL, sides.picture)
    }

    @Test
    fun aBarOfTwoPercentIsABar() {
        val picture = PictureRect(0f, 0.02f, 1f, 0.98f)
        val frame = film(picture)
        assertPicture(picture, look(frame), frame)
    }

    // Lopsided and odd pictures

    @Test
    fun lopsidedBars() {
        val picture = PictureRect(0f, 0.05f, 1f, 0.8f)
        val frame = film(picture)
        val reading = look(frame)
        assertPicture(picture, reading, frame)
        assertTrue("uneven bars are measured but not trusted much", reading.confidence < 0.5f)
        assertTrue(reading.confidence < look(film(scope)).confidence)
    }

    @Test
    fun barOnOneSideOnly() {
        // What a zoomed screen looks like when a strip is kept for subtitles.
        val picture = PictureRect(0f, 0f, 1f, 0.85f)
        val frame = film(picture)
        val reading = look(frame)
        assertPicture(picture, reading, frame)
        assertTrue(reading.confidence < 0.5f)
    }

    @Test
    fun pictureOffCentreBothWaysIsNotAFilm() {
        assertNothing(look(film(PictureRect(0.05f, 0.04f, 0.7f, 0.75f))))
    }

    @Test
    fun pictureSmallerThanHalfTheFrame() {
        // A preview window, and an upright phone video.
        assertNothing(look(film(PictureRect(0.3f, 0.3f, 0.7f, 0.7f))))
        assertNothing(look(film(PictureRect.forAspect(9f / 16f, wide))))
        assertNothing(look(film(PictureRect(0f, 0.3f, 1f, 0.7f))))
        // Just over half is still a picture.
        val picture = PictureRect(0f, 0.2f, 1f, 0.8f)
        val frame = film(picture)
        assertPicture(picture, look(frame), frame)
    }

    @Test
    fun aNeverSmallerThanHalfPictureComesBack() {
        val random = Random(5)
        repeat(300) { n ->
            val left = random.nextFloat() * 0.6f
            val top = random.nextFloat() * 0.6f
            val right = left + 0.1f + random.nextFloat() * (0.9f - left)
            val bottom = top + 0.1f + random.nextFloat() * (0.9f - top)
            val found = look(FrameBuilder.tv(n.toLong()).fill(0).film(PictureRect(left, top, right, bottom), look = n)).picture
            if (found != null) {
                assertTrue("picture narrower than half the frame: $found", found.width >= 0.5f)
                assertTrue("picture lower than half the frame: $found", found.height >= 0.5f)
            }
        }
    }

    // Pages that are not films

    /** A page of cards on a dark background: a rail of icons, a line of headings, rows of cards with titles. */
    private fun cardPage(background: Int, cardsPerRow: Int, seed: Long): FrameBuilder {
        val page = FrameBuilder.tv(seed).fill(background)
        for (i in 0 until 5) page.box(PictureRect(0.02f, 0.2f + i * 0.13f, 0.045f, 0.245f + i * 0.13f), 180)
        page.text(PictureRect(0.1f, 0.045f, 0.5f, 0.085f))
        val gap = 0.025f
        val cardWidth = (0.87f - gap * (cardsPerRow - 1)) / cardsPerRow
        var y = 0.14f
        var look = seed.toInt() * 10
        while (y + cardWidth < 1.02f) {
            for (i in 0 until cardsPerRow) {
                val x = 0.09f + i * (cardWidth + gap)
                page.film(PictureRect(x, y, x + cardWidth, y + cardWidth), look = look++)
                page.text(PictureRect(x, y + cardWidth + 0.012f, x + cardWidth * 0.8f, y + cardWidth + 0.047f))
            }
            y += cardWidth + 0.09f
        }
        return page
    }

    @Test
    fun darkMenuWithBrightCards() {
        for (background in listOf(0, 15, 20, 24)) {
            for (cards in 3..5) assertNothing(look(cardPage(background, cards, seed = cards.toLong())))
        }
    }

    @Test
    fun darkMenuWithABannerAndShelves() {
        // Headings on top, one wide picture, then shelves of cards that run off the right edge.
        for (background in listOf(0, 18)) {
            val page = FrameBuilder.tv(3).fill(background)
            page.text(PictureRect(0.06f, 0.04f, 0.4f, 0.08f))
            page.film(PictureRect(0.05f, 0.13f, 0.95f, 0.52f), look = 7)
            var y = 0.62f
            var look = 20
            while (y < 1f) {
                page.text(PictureRect(0.05f, y - 0.05f, 0.25f, y - 0.015f))
                var x = 0.05f
                while (x < 1f) {
                    page.film(PictureRect(x, y, x + 0.2f, y + 0.2f), look = look++)
                    x += 0.215f
                }
                y += 0.29f
            }
            assertNothing(look(page))
        }
    }

    @Test
    fun menusNeverComeOutAsACrop() {
        val random = Random(42)
        repeat(400) { n ->
            val page = FrameBuilder.tv(n.toLong()).fill(listOf(0, 12, 18, 24)[n % 4])
            val rail = 0.03f + random.nextFloat() * 0.06f
            val head = 0.06f + random.nextFloat() * 0.1f
            if (random.nextBoolean()) page.text(PictureRect(rail + 0.03f, head * 0.35f, rail + 0.15f + random.nextFloat() * 0.4f, head * 0.75f))
            if (random.nextBoolean()) for (i in 0 until 4) page.box(PictureRect(rail * 0.3f, 0.2f + i * 0.15f, rail * 0.75f, 0.25f + i * 0.15f), 170)
            var y = head
            if (random.nextInt(3) == 0) {
                // A wide picture on top, sometimes starting part of the way in.
                val bannerLeft = if (random.nextBoolean()) rail else 0.25f + random.nextFloat() * 0.2f
                val bannerBottom = 0.4f + random.nextFloat() * 0.25f
                page.film(PictureRect(bannerLeft, y, 1f, bannerBottom), look = n)
                y = bannerBottom + 0.06f + random.nextFloat() * 0.05f
            }
            var look = n * 31
            while (y < 1f) {
                val size = 0.14f + random.nextFloat() * 0.14f
                val gap = 0.012f + random.nextFloat() * 0.02f
                val titles = random.nextBoolean()
                var x = rail + random.nextFloat() * 0.03f
                while (x < 1f) {
                    page.film(PictureRect(x, y, x + size, y + size), low = 30, high = 150 + random.nextInt(100), look = look++)
                    if (titles) page.text(PictureRect(x, y + size + 0.012f, x + size * 0.8f, y + size + 0.045f))
                    x += size + gap
                }
                y += size + (if (titles) 0.07f else 0.03f) + random.nextFloat() * 0.05f
                if (!titles && random.nextBoolean()) page.text(PictureRect(rail + 0.02f, y - 0.045f, rail + 0.25f, y - 0.012f))
            }
            val reading = look(page)
            assertTrue("page $n came out as a crop: ${reading.picture}", reading.picture == null || reading.picture == PictureRect.FULL)
            assertFalse("page $n is not dark", reading.dark)
        }
    }

    @Test
    fun aDialogOverProtectedVideoIsNotAPicture() {
        // A grey box with a few lines of text in the middle of a black screen.
        for (level in listOf(32, 48, 70, 120)) {
            val dialog = FrameBuilder.tv().fill(0).box(PictureRect(0.2f, 0.15f, 0.8f, 0.85f), level)
                .text(PictureRect(0.26f, 0.25f, 0.74f, 0.31f))
                .text(PictureRect(0.26f, 0.4f, 0.6f, 0.56f), lines = 3)
                .box(PictureRect(0.55f, 0.7f, 0.72f, 0.78f), 200)
            assertNothing(look(dialog))
            // The same as a sheet that slides up from the bottom, as wide as the screen.
            val sheet = FrameBuilder.tv().fill(0).box(PictureRect(0f, 0.35f, 1f, 1f), level)
                .text(PictureRect(0.1f, 0.45f, 0.6f, 0.51f))
                .text(PictureRect(0.1f, 0.6f, 0.5f, 0.76f), lines = 3)
            assertNothing(look(sheet))
        }
    }

    @Test
    fun twoPicturesSideBySideAreNotOnePicture() {
        val frame = FrameBuilder.tv().fill(0)
            .film(PictureRect(0f, 0.15f, 0.485f, 0.85f), look = 1)
            .film(PictureRect(0.515f, 0.15f, 1f, 0.85f), look = 2)
        assertNothing(look(frame))
    }

    // Sizes

    @Test
    fun oddSizes() {
        for ((width, height) in listOf(160 to 90, 426 to 240, 320 to 200, 96 to 54, 640 to 360, 200 to 150)) {
            val shape = width.toFloat() / height
            for (aspect in listOf(2.39f, 4f / 3f, 1f / 0.9f)) {
                if (aspect == shape) continue
                val picture = PictureRect.forAspect(aspect, shape)
                if (picture.width < 0.55f || picture.height < 0.55f) continue
                val frame = FrameBuilder(width, height).fill(0).film(picture)
                val reading = look(frame)
                assertPicture(picture, reading, frame)
                assertTrue("$aspect in ${width}x$height", reading.confidence >= 0.9f)
            }
            assertEquals(PictureRect.FULL, look(FrameBuilder(width, height).film(PictureRect.FULL)).picture)
            assertDark(look(FrameBuilder(width, height).fill(0).text(PictureRect(0.2f, 0.8f, 0.8f, 0.9f))))
        }
    }

    @Test
    fun sixteenByNineOnASixteenByTenScreen() {
        val picture = PictureRect.forAspect(16f / 9f, 16f / 10f)
        val frame = FrameBuilder(320, 200).fill(0).film(picture)
        assertPicture(picture, look(frame), frame)
    }

    @Test
    fun aLargerArrayThanTheFrameIsFine() {
        val frame = film(scope)
        val luma = frame.build().copyOf(320 * 180 + 500)
        assertPicture(scope, BarDetector.analyze(luma, 320, 180), frame)
    }

    @Test
    fun badInputSaysNothingAndDoesNotThrow() {
        val nothing = FrameReading(null, 0f, false)
        assertEquals(nothing, BarDetector.analyze(ByteArray(0), 0, 0))
        assertEquals(nothing, BarDetector.analyze(ByteArray(0), 320, 180))
        assertEquals(nothing, BarDetector.analyze(ByteArray(100), 320, 180))
        assertEquals(nothing, BarDetector.analyze(ByteArray(320 * 180), -320, -180))
        assertEquals(nothing, BarDetector.analyze(ByteArray(64), 8, 8))
        assertEquals(nothing, BarDetector.analyze(ByteArray(16), 65_536, 65_536))
    }

    // Where exactly the edge is put

    @Test
    fun edgesLandOnThePictureWhereverTheBarEnds() {
        // Bars ending anywhere between two lines, in quarter-line steps, over bright and dim films.
        for (quarter in 0 until 12) {
            val bar = (20 * 4 + quarter) / (180f * 4f)
            val picture = PictureRect(0f, bar, 1f, 1f - bar)
            for ((low, high) in listOf(40 to 230, 120 to 255, 30 to 110)) {
                val frame = FrameBuilder.tv().fill(0).film(picture, low, high)
                assertPicture(picture, look(frame), frame)
            }
            val sideBar = (40 * 4 + quarter) / (320f * 4f)
            val pillar = PictureRect(sideBar, 0f, 1f - sideBar, 1f)
            val frame = film(pillar)
            assertPicture(pillar, look(frame), frame)
        }
    }

    @Test
    fun randomFilmsAreMeasuredRightOrNotAtAll() {
        val random = Random(2024)
        var found = 0
        val total = 600
        repeat(total) { n ->
            val letterbox = random.nextInt(3) != 0
            val picture = if (letterbox) {
                PictureRect.forAspect(1.85f + random.nextFloat() * 0.95f, wide)
            } else {
                PictureRect.forAspect(1.2f + random.nextFloat() * 0.4f, wide)
            }
            val bars = if (random.nextBoolean()) 0 else 16 + random.nextInt(5)
            val low = 10 + random.nextInt(50)
            val high = low + 60 + random.nextInt(180)
            val frame = FrameBuilder.tv(n.toLong()).fill(bars).film(picture, low, minOf(255, high), look = n)
            val bar = if (letterbox) picture.top else picture.left
            // Things that players and broadcasters draw into bars.
            when (random.nextInt(6)) {
                0 -> if (letterbox && bar > 0.05f) {
                    frame.text(PictureRect(0.2f + random.nextFloat() * 0.15f, picture.bottom + bar * 0.2f, 0.65f + random.nextFloat() * 0.2f, picture.bottom + bar * 0.8f))
                }
                1 -> if (letterbox) {
                    frame.box(PictureRect(0.86f, bar * 0.15f, 0.86f + 0.03f + random.nextFloat() * 0.08f, bar * 0.85f), 200)
                } else {
                    frame.box(PictureRect(bar * 0.2f, 0.05f, bar * 0.8f, 0.12f), 200)
                }
                2 -> if (letterbox) {
                    frame.box(PictureRect(0.05f, picture.bottom + bar * 0.45f, 0.95f, picture.bottom + bar * 0.45f + 0.008f), 220)
                }
                3 -> if (letterbox) frame.text(PictureRect(0.3f, picture.bottom - 0.03f, 0.7f, picture.bottom + 0.03f))
                else -> Unit
            }
            if (bars > 0) frame.grain(3)
            val reading = look(frame)
            if (reading.picture != null) {
                found++
                assertPicture(picture, reading, frame, slackLines = 3f)
            }
            assertFalse(reading.dark)
        }
        assertTrue("only $found of $total films were measured", found > total * 6 / 10)
    }

    // lumaOf

    @Test
    fun lumaOfWeighsTheColours() {
        val luma = BarDetector.lumaOf(
            intArrayOf(
                0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(),
                0x00FFFFFF, 0xFF101010.toInt(), 0xFF808080.toInt(),
            ),
        )
        val values = luma.map { it.toInt() and 0xff }
        assertEquals(listOf(0, 255, 53, 182, 18, 255, 16, 128), values)
        assertEquals(0, BarDetector.lumaOf(IntArray(0)).size)
    }

    @Test
    fun lumaOfFeedsAnalyze() {
        // A whole trip: colours in, picture out.
        val width = 320
        val height = 180
        val argb = IntArray(width * height) { i ->
            val y = i / width
            val x = i % width
            if (y < 23 || y >= 157) 0xFF000000.toInt() else {
                val v = 60 + (x * 150 / width) + (y % 7) * 3
                (0xFF shl 24) or (v shl 16) or (v shl 8) or (v / 2)
            }
        }
        val reading = BarDetector.analyze(BarDetector.lumaOf(argb), width, height)
        assertNotNull(reading.picture)
        assertEquals(24f / 180f, reading.picture!!.top, 0.0001f)
        assertEquals(156f / 180f, reading.picture!!.bottom, 0.0001f)
    }
}
