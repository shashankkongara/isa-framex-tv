package com.isa.framextv.ui

import android.view.KeyEvent
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.Presets
import com.isa.framextv.core.Titles
import com.isa.framextv.core.ZoomMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TestPatternFilmTest {

    private val sizes = listOf(1920 to 1080, 3840 to 2160, 1280 to 720, 1366 to 768, 1081 to 607, 720 to 1280)

    // ---- what a launch asks for ----

    @Test
    fun layoutNamesAreForgivingAndFallBackToBaked() {
        assertEquals(TestPatternLayout.VIEW, TestPatternLayout.of("view"))
        assertEquals(TestPatternLayout.VIEW, TestPatternLayout.of(" View "))
        assertEquals(TestPatternLayout.BAKED, TestPatternLayout.of("baked"))
        assertEquals(TestPatternLayout.BAKED, TestPatternLayout.of("something else"))
        assertEquals(TestPatternLayout.BAKED, TestPatternLayout.of(null))
        assertEquals(TestPatternLayout.VIEW, TestPatternLayout.BAKED.other())
        assertEquals(TestPatternLayout.BAKED, TestPatternLayout.VIEW.other())
    }

    @Test
    fun layoutKeysMatchTheNamesTheActivityPublishes() {
        assertEquals(TestPatternActivity.LAYOUT_BAKED, TestPatternLayout.BAKED.key)
        assertEquals(TestPatternActivity.LAYOUT_VIEW, TestPatternLayout.VIEW.key)
    }

    @Test
    fun defaultsAreTheOnesTheLaunchContractPromises() {
        val o = TestPatternOptions()
        assertEquals(2.39f, o.aspect, 0f)
        assertEquals(TestPatternLayout.BAKED, o.layout)
        assertFalse(o.secure)
        assertTrue(o.session)
        assertTrue(o.sound)
        assertTrue(o.playing)
        assertFalse(o.subs)
    }

    @Test
    fun nonsenseShapesBecomeUsableOnes() {
        assertEquals(2.39f, TestPatternOptions.saneAspect(null), 0f)
        assertEquals(2.39f, TestPatternOptions.saneAspect(Float.NaN), 0f)
        assertEquals(2.39f, TestPatternOptions.saneAspect(0f), 0f)
        assertEquals(2.39f, TestPatternOptions.saneAspect(-1.78f), 0f)
        assertEquals(2.39f, TestPatternOptions.saneAspect(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(2.39f, TestPatternOptions.saneAspect(Float.POSITIVE_INFINITY), 0f)
        assertEquals(TestPatternOptions.MAX_ASPECT, TestPatternOptions.saneAspect(100f), 0f)
        assertEquals(TestPatternOptions.MIN_ASPECT, TestPatternOptions.saneAspect(0.01f), 0f)
        assertEquals(1.85f, TestPatternOptions.saneAspect(1.85f), 0f)
        assertEquals(9f / 16f, TestPatternOptions.saneAspect(9f / 16f), 0f)
    }

    @Test
    fun emptyTitlesBecomeTheFallback() {
        assertEquals("Film", TestPatternOptions.saneTitle(null, "Film"))
        assertEquals("Film", TestPatternOptions.saneTitle("", "Film"))
        assertEquals("Film", TestPatternOptions.saneTitle("   ", "Film"))
        assertEquals("Dune", TestPatternOptions.saneTitle("  Dune ", "Film"))
    }

    @Test
    fun longTitlesAreCutToWhatTheAppRemembers() {
        val long = "a".repeat(500)
        val cut = TestPatternOptions.saneTitle(long, "Film")
        assertEquals(TestPatternOptions.MAX_TITLE, cut.length)
        // The rest of the app only keeps titles it can turn into a key.
        assertEquals(cut, Titles.normalize(cut))
        assertEquals("b".repeat(200), TestPatternOptions.saneTitle("b".repeat(200), "Film"))
        // Never through the middle of a two-place character.
        val emoji = "c".repeat(199) + "\uD83C\uDFAC" + "tail"
        assertEquals("c".repeat(199), TestPatternOptions.saneTitle(emoji, "Film"))
        assertEquals("d".repeat(150), TestPatternOptions.saneTitle("d".repeat(150) + " ".repeat(60) + "e", "Film"))
    }

    @Test
    fun launchWithoutExtrasGivesTheDefaultFilm() {
        val o = TestPatternOptions.from("FrameX test film") { null }
        assertEquals(TestPatternOptions(title = "FrameX test film"), o)
    }

    @Test
    fun launchExtrasAreReadByTheirPublishedNames() {
        val extras = mapOf<String, Any?>(
            "aspect" to 1.85f,
            "layout" to "view",
            "secure" to true,
            "title" to "Blade Runner",
            "session" to false,
            "sound" to false,
            "playing" to false,
            "subs" to true,
        )
        val o = TestPatternOptions.from("Film") { extras[it] }
        assertEquals(
            TestPatternOptions(
                aspect = 1.85f, layout = TestPatternLayout.VIEW, secure = true, title = "Blade Runner",
                session = false, sound = false, playing = false, subs = true,
            ),
            o,
        )
        // And by the constants other parts of the app use.
        assertEquals("aspect", TestPatternActivity.EXTRA_ASPECT)
        assertEquals("layout", TestPatternActivity.EXTRA_LAYOUT)
        assertEquals("secure", TestPatternActivity.EXTRA_SECURE)
        assertEquals("title", TestPatternActivity.EXTRA_TITLE)
        assertEquals("session", TestPatternActivity.EXTRA_SESSION)
        assertEquals("sound", TestPatternActivity.EXTRA_SOUND)
        assertEquals("playing", TestPatternActivity.EXTRA_PLAYING)
        assertEquals("subs", TestPatternActivity.EXTRA_SUBS)
    }

    @Test
    fun eachLaunchDescribesTheWholeFilm() {
        // Only one extra given: everything else is the default again, whatever came before.
        val o = TestPatternOptions.from("Film") { if (it == "aspect") 2f else null }
        assertEquals(TestPatternOptions(aspect = 2f, title = "Film"), o)
    }

    @Test
    fun extrasOfTheWrongTypeAreUnderstoodOrIgnored() {
        val typedOnACommandLine = mapOf<String, Any?>(
            "aspect" to "16:9",
            "layout" to 7,
            "secure" to "true",
            "title" to 42,
            "session" to "0",
            "sound" to 0,
            "playing" to "nonsense",
            "subs" to 1L,
        )
        val o = TestPatternOptions.from("Film") { typedOnACommandLine[it] }
        assertEquals(16f / 9f, o.aspect, 0.0001f)
        assertEquals(TestPatternLayout.BAKED, o.layout)
        assertTrue(o.secure)
        assertEquals("Film", o.title)
        assertFalse(o.session)
        assertFalse(o.sound)
        assertTrue(o.playing)
        assertTrue(o.subs)
    }

    @Test
    fun shapesCanBeNumbersOrText() {
        assertEquals(2.39f, TestPatternOptions.shape(2.39f)!!, 0f)
        assertEquals(2.39f, TestPatternOptions.shape(2.39)!!, 0.0001f)
        assertEquals(2f, TestPatternOptions.shape(2)!!, 0f)
        assertEquals(1.85f, TestPatternOptions.shape(" 1.85 ")!!, 0f)
        assertEquals(2.39f, TestPatternOptions.shape("2.39:1")!!, 0.0001f)
        assertEquals(4f / 3f, TestPatternOptions.shape("4:3")!!, 0.0001f)
        assertEquals(16f / 9f, TestPatternOptions.shape("16 : 9")!!, 0.0001f)
        assertEquals(null, TestPatternOptions.shape(null))
        assertEquals(null, TestPatternOptions.shape(""))
        assertEquals(null, TestPatternOptions.shape("wide"))
        assertEquals(null, TestPatternOptions.shape("16:9:1"))
        assertEquals(null, TestPatternOptions.shape("16:"))
        assertEquals(null, TestPatternOptions.shape(true))
        // Nonsense that parses still ends up as a shape the film can draw.
        assertEquals(2.39f, TestPatternOptions.saneAspect(TestPatternOptions.shape("16:0")), 0f)
        assertEquals(2.39f, TestPatternOptions.saneAspect(TestPatternOptions.shape("0:0")), 0f)
        assertEquals(2.39f, TestPatternOptions.saneAspect(TestPatternOptions.shape("-16:9")), 0f)
    }

    @Test
    fun yesAndNoCanBeSentInManyWays() {
        for (yes in listOf<Any>(true, 1, 2L, 0.5, "true", "TRUE", " yes ", "on", "1")) {
            assertTrue("$yes", TestPatternOptions.flag(yes, false))
        }
        for (no in listOf<Any>(false, 0, 0L, 0.0, "false", "False", "no", " off", "0")) {
            assertFalse("$no", TestPatternOptions.flag(no, true))
        }
        for (unclear in listOf<Any?>(null, "", "maybe", "2", listOf(1))) {
            assertTrue("$unclear", TestPatternOptions.flag(unclear, true))
            assertFalse("$unclear", TestPatternOptions.flag(unclear, false))
        }
    }

    // ---- where things go ----

    @Test
    fun scopeFilmOnFullHdHasEqualBars() {
        val p = TestPatternGeometry.picture(1920, 1080, 2.39f)
        assertEquals(TestPatternBox(0, 138, 1920, 942), p)
        assertEquals(804, p.height)
    }

    @Test
    fun fourByThreeOnFullHdHasEqualSideBars() {
        assertEquals(TestPatternBox(240, 0, 1680, 1080), TestPatternGeometry.picture(1920, 1080, Presets.FOUR_THREE))
    }

    @Test
    fun sixteenByNineFillsASixteenByNineFrame() {
        for ((w, h) in listOf(1920 to 1080, 3840 to 2160, 1280 to 720)) {
            assertEquals(TestPatternBox(0, 0, w, h), TestPatternGeometry.picture(w, h, Presets.SIXTEEN_NINE))
        }
    }

    @Test
    fun barsAreAlwaysEqualAndThePictureStaysInTheFrame() {
        val shapes = Presets.ASPECTS + listOf(0.25f, 0.5625f, 1f, 1.5f, 3.2f, 8f)
        for ((w, h) in sizes) for (aspect in shapes) {
            val p = TestPatternGeometry.picture(w, h, aspect)
            val where = "$w x $h at $aspect: $p"
            assertTrue(where, p.left >= 0 && p.top >= 0 && p.right <= w && p.bottom <= h)
            assertFalse(where, p.isEmpty)
            assertEquals(where, p.left, w - p.right)
            assertEquals(where, p.top, h - p.bottom)
            // Bars on one pair of sides only.
            assertTrue(where, p.left == 0 || p.top == 0)
        }
    }

    @Test
    fun pictureAgreesWithTheZoomCodeToWithinAPixel() {
        for ((w, h) in sizes) for (aspect in Presets.ASPECTS) {
            val p = TestPatternGeometry.picture(w, h, aspect)
            val expected = PictureRect.forAspect(aspect, w.toFloat() / h)
            val where = "$w x $h at $aspect: $p against $expected"
            assertTrue(where, abs(p.left - expected.left * w) <= 1f)
            assertTrue(where, abs(p.top - expected.top * h) <= 1f)
            assertTrue(where, abs(p.right - expected.right * w) <= 1f)
            assertTrue(where, abs(p.bottom - expected.bottom * h) <= 1f)
        }
    }

    @Test
    fun pictureCopesWithFramesThatDoNotExistYet() {
        assertEquals(TestPatternBox(0, 0, 0, 0), TestPatternGeometry.picture(0, 0, 2.39f))
        assertEquals(TestPatternBox(0, 0, 0, 1080), TestPatternGeometry.picture(0, 1080, 2.39f))
        assertEquals(TestPatternBox(0, 0, 1920, 0), TestPatternGeometry.picture(1920, -5, 2.39f))
        assertEquals(TestPatternBox(0, 0, 1920, 1080), TestPatternGeometry.picture(1920, 1080, Float.NaN))
        assertEquals(TestPatternBox(0, 0, 1920, 1080), TestPatternGeometry.picture(1920, 1080, 0f))
        // Absurd shapes still leave a picture at least a pixel thick.
        assertFalse(TestPatternGeometry.picture(1920, 1080, 100_000f).isEmpty)
        assertFalse(TestPatternGeometry.picture(1920, 1080, 0.00001f).isEmpty)
    }

    @Test
    fun videoViewIsTheWholeFrameOrJustThePicture() {
        for ((w, h) in sizes) for (aspect in Presets.ASPECTS) {
            assertEquals(TestPatternBox(0, 0, w, h), TestPatternGeometry.video(w, h, aspect, TestPatternLayout.BAKED))
            assertEquals(
                TestPatternGeometry.picture(w, h, aspect),
                TestPatternGeometry.video(w, h, aspect, TestPatternLayout.VIEW),
            )
        }
    }

    @Test
    fun subtitleLineEndsWhereTheZoomCodeExpectsSubtitlesToEnd() {
        for ((w, h) in sizes) {
            val s = TestPatternGeometry.subtitle(w, h)
            assertEquals(0, s.left)
            assertEquals(w, s.right)
            assertTrue("$w x $h: $s", s.bottom <= h * ZoomMath.SUBTITLE_LINE)
            assertTrue("$w x $h: $s", s.bottom > h * ZoomMath.SUBTITLE_LINE - 1.5f)
            assertTrue("$w x $h: $s", s.height in 1..(h / 10) && s.top >= 0)
        }
        assertTrue(TestPatternGeometry.subtitle(0, 0).isEmpty)
    }

    @Test
    fun subtitleLineIsInsideTheLowerBarOfWideFilms() {
        for ((w, h) in listOf(1920 to 1080, 3840 to 2160, 1280 to 720)) for (aspect in listOf(2.2f, 2.35f, 2.39f, 2.76f)) {
            val picture = TestPatternGeometry.picture(w, h, aspect)
            val s = TestPatternGeometry.subtitle(w, h)
            assertTrue("$w x $h at $aspect: $s below $picture", s.top >= picture.bottom)
        }
    }

    // ---- stepping through the shapes ----

    @Test
    fun rightGoesThroughEveryPresetAndRound() {
        var aspect = Presets.ASPECTS.first()
        val seen = mutableListOf(aspect)
        repeat(Presets.ASPECTS.size) {
            aspect = TestPatternGeometry.step(aspect, wider = true)
            seen += aspect
        }
        assertEquals(Presets.ASPECTS + Presets.ASPECTS.first(), seen)
    }

    @Test
    fun leftGoesThroughEveryPresetBackwardsAndRound() {
        var aspect = Presets.ASPECTS.last()
        val seen = mutableListOf(aspect)
        repeat(Presets.ASPECTS.size) {
            aspect = TestPatternGeometry.step(aspect, wider = false)
            seen += aspect
        }
        assertEquals(Presets.ASPECTS.reversed() + Presets.ASPECTS.last(), seen)
    }

    @Test
    fun steppingFromAShapeBetweenPresetsGoesToItsNeighbours() {
        assertEquals(2.76f, TestPatternGeometry.step(2.5f, wider = true), 0f)
        assertEquals(2.39f, TestPatternGeometry.step(2.5f, wider = false), 0f)
        assertEquals(Presets.FOUR_THREE, TestPatternGeometry.step(1f, wider = true), 0f)
        assertEquals(2.76f, TestPatternGeometry.step(1f, wider = false), 0f)
        assertEquals(Presets.FOUR_THREE, TestPatternGeometry.step(5f, wider = true), 0f)
        assertEquals(2.76f, TestPatternGeometry.step(5f, wider = false), 0f)
    }

    // ---- the marks in the picture ----

    @Test
    fun marksScaleWithThePicture() {
        val small = TestPatternMarks(TestPatternGeometry.picture(1920, 1080, 2.39f))
        val large = TestPatternMarks(TestPatternGeometry.picture(3840, 2160, 2.39f))
        assertEquals(804, small.unit)
        // Twice the size, give or take the whole pixels the bars are rounded to.
        assertEquals(1606, large.unit)
        assertEquals(960, small.centerX)
        assertEquals(540, small.centerY)
        assertEquals(1920, large.centerX)
        assertEquals(1080, large.centerY)
        assertEquals(small.circleRadius * 2f, large.circleRadius, 1f)
        assertEquals(small.labelSize * 2f, large.labelSize, 1f)
        assertEquals(small.corner * 2, large.corner)
        assertEquals(small.stroke * 2, large.stroke)
        assertEquals(small.ballRadius * 2, large.ballRadius)
    }

    @Test
    fun circleAndTextFitInsideThePictureForEveryPreset() {
        for ((w, h) in sizes) for (aspect in Presets.ASPECTS) {
            val p = TestPatternGeometry.picture(w, h, aspect)
            val m = TestPatternMarks(p)
            val where = "$w x $h at $aspect"
            assertTrue(where, m.centerX - m.circleRadius > p.left && m.centerX + m.circleRadius < p.right)
            assertTrue(where, m.centerY - m.circleRadius > p.top && m.centerY + m.circleRadius < p.bottom)
            // The two lines of text sit clear of the centre cross, inside the circle.
            assertTrue(where, m.labelBaseline < m.centerY - m.crossArm)
            assertTrue(where, m.labelBaseline - m.labelSize > m.centerY - m.circleRadius)
            assertTrue(where, m.counterBaseline - m.counterSize > m.centerY + m.crossArm)
            assertTrue(where, m.counterBaseline < m.centerY + m.circleRadius)
        }
    }

    @Test
    fun ballStaysInsideTheEdgeAndReachesAllFourSides() {
        val p = TestPatternGeometry.picture(1920, 1080, 2.39f)
        val m = TestPatternMarks(p)
        var minX = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var minY = Int.MAX_VALUE
        var maxY = Int.MIN_VALUE
        for (frame in 0L until 2L * TestPatternMarks.BALL_FRAMES_ACROSS * TestPatternMarks.BALL_FRAMES_DOWN) {
            val x = m.ballX(frame)
            val y = m.ballY(frame)
            minX = minOf(minX, x); maxX = maxOf(maxX, x)
            minY = minOf(minY, y); maxY = maxOf(maxY, y)
        }
        // One pixel in from each side is the white edge; the ball touches it and never covers it.
        assertEquals(p.left + 1 + m.ballRadius, minX)
        assertEquals(p.right - 1 - m.ballRadius, maxX)
        assertEquals(p.top + 1 + m.ballRadius, minY)
        assertEquals(p.bottom - 1 - m.ballRadius, maxY)
    }

    @Test
    fun ballMovesALittleEveryFrameAndNeverJumps() {
        val m = TestPatternMarks(TestPatternGeometry.picture(1920, 1080, 2.39f))
        for (frame in 0L until 5_000L) {
            val dx = abs(m.ballX(frame + 1) - m.ballX(frame))
            val dy = abs(m.ballY(frame + 1) - m.ballY(frame))
            assertTrue("frame $frame stands still", dx + dy > 0)
            assertTrue("frame $frame jumps by $dx, $dy", dx <= 1920 / 90 && dy <= 804 / 55)
        }
    }

    @Test
    fun ballStartsClearOfTheCornerMarks() {
        // A film that starts paused shows frame 0 for good, so the ball must be in plain view there.
        for ((w, h) in sizes) for (aspect in Presets.ASPECTS) {
            val p = TestPatternGeometry.picture(w, h, aspect)
            val m = TestPatternMarks(p)
            val where = "$w x $h at $aspect"
            assertTrue(where, m.ballX(0) - m.ballRadius > p.left + m.corner)
            assertTrue(where, m.ballX(0) + m.ballRadius < p.right - m.corner)
            assertTrue(where, m.ballY(0) - m.ballRadius > p.top + m.corner)
            assertTrue(where, m.ballY(0) + m.ballRadius < p.bottom - m.corner)
        }
    }

    @Test
    fun marksCopeWithAPictureTooSmallToDrawIn() {
        val m = TestPatternMarks(TestPatternBox(0, 0, 2, 2))
        assertEquals(1, m.ballX(7))
        assertEquals(1, m.ballY(7))
        val none = TestPatternMarks(TestPatternBox(0, 0, 0, 0))
        assertEquals(0, none.unit)
        assertEquals(0, none.ballX(3))
    }

    // ---- the film's clock ----

    @Test
    fun clockStandsStillUntilStarted() {
        val clock = TestPatternClock(frame = 42)
        assertFalse(clock.playing)
        assertEquals(42, clock.frameAt(0))
        assertEquals(42, clock.frameAt(1_000_000))
        assertEquals(1_400, clock.positionAt(5))
        assertSame(clock, clock.stopped(99))
    }

    @Test
    fun clockCountsThirtyFramesASecond() {
        val clock = TestPatternClock().started(10_000)
        assertTrue(clock.playing)
        assertEquals(0, clock.frameAt(10_000))
        assertEquals(0, clock.frameAt(10_033))
        assertEquals(1, clock.frameAt(10_034))
        assertEquals(30, clock.frameAt(11_000))
        assertEquals(1_800, clock.frameAt(70_000))
        assertEquals(60_000, clock.positionAt(70_000))
        // A reading from before the start (two threads, two looks at the time) is not a step back.
        assertEquals(0, clock.frameAt(9_000))
        assertSame(clock, clock.started(12_345))
    }

    @Test
    fun pausingKeepsTheFrameAndPlayingGoesOnFromIt() {
        val paused = TestPatternClock().started(1_000).stopped(2_500)
        assertFalse(paused.playing)
        assertEquals(45, paused.frameAt(2_500))
        assertEquals(45, paused.frameAt(60_000))
        val again = paused.started(60_000)
        assertEquals(45, again.frameAt(60_000))
        assertEquals(75, again.frameAt(61_000))
    }

    @Test
    fun eachFrameStartsExactlyWhenTheClockSaysItDoes() {
        val clock = TestPatternClock(frame = 7).started(123_456)
        for (number in 8L..2_000L) {
            val at = clock.timeOf(number)
            assertEquals(number, clock.frameAt(at))
            assertEquals(number - 1, clock.frameAt(at - 1))
        }
        // About 33 milliseconds apart.
        assertEquals(123_456 + 34, clock.timeOf(8))
        assertEquals(123_456 + 1_000, clock.timeOf(37))
    }

    // ---- the remote ----

    @Test
    fun remoteButtonsMeanWhatTheContractSays() {
        for (code in listOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        )) {
            assertEquals(TestPatternKey.TOGGLE, TestPatternKey.of(code))
        }
        assertEquals(TestPatternKey.PLAY, TestPatternKey.of(KeyEvent.KEYCODE_MEDIA_PLAY))
        assertEquals(TestPatternKey.PAUSE, TestPatternKey.of(KeyEvent.KEYCODE_MEDIA_PAUSE))
        assertEquals(TestPatternKey.PAUSE, TestPatternKey.of(KeyEvent.KEYCODE_MEDIA_STOP))
        assertEquals(TestPatternKey.WIDER, TestPatternKey.of(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(TestPatternKey.NARROWER, TestPatternKey.of(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(TestPatternKey.LAYOUT, TestPatternKey.of(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(TestPatternKey.LAYOUT, TestPatternKey.of(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(TestPatternKey.LEAVE, TestPatternKey.of(KeyEvent.KEYCODE_BACK))
        assertEquals(TestPatternKey.OTHER, TestPatternKey.of(KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(TestPatternKey.OTHER, TestPatternKey.of(KeyEvent.KEYCODE_HOME))
        assertEquals(TestPatternKey.OTHER, TestPatternKey.of(KeyEvent.KEYCODE_5))
    }
}
