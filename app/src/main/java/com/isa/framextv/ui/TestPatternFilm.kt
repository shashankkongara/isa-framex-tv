package com.isa.framextv.ui

import android.view.KeyEvent
import com.isa.framextv.core.Presets
import com.isa.framextv.core.ZoomMath
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// The parts of the test film that need no Android: what a launch asks for, where things go on the
// screen, how the film counts its frames and what each remote button means. Kept apart from the
// screen code so they can be checked by plain unit tests.

/** The tag on every log line of the test film; the same one the rest of the app uses. */
internal const val TEST_PATTERN_TAG = "FrameX"

/** Where the black bars of the test film come from. */
internal enum class TestPatternLayout(val key: String) {
    /** The video fills the screen and the bars are part of its picture, as in a film sent with bars. */
    BAKED("baked"),

    /** The video view has the picture's shape and the bars are the empty screen around it. */
    VIEW("view");

    /** The other of the two layouts. */
    fun other(): TestPatternLayout = if (this == BAKED) VIEW else BAKED

    companion object {
        /** The layout a launch named, or [BAKED] for anything else. Capitals and spaces do not matter. */
        fun of(key: String?): TestPatternLayout {
            val wanted = key?.trim()?.lowercase(Locale.ROOT)
            return entries.firstOrNull { it.key == wanted } ?: BAKED
        }
    }
}

/** Everything a launch can ask of the test film. */
internal data class TestPatternOptions(
    /** Picture width divided by height. */
    val aspect: Float = DEFAULT_ASPECT,
    val layout: TestPatternLayout = TestPatternLayout.BAKED,
    /** Hide the video from screenshots, like protected video. */
    val secure: Boolean = false,
    /** The film's name, as shown on screen and told to the system. Empty until a launch sets it. */
    val title: String = "",
    /** Tell the system what is playing through a media session. */
    val session: Boolean = true,
    /** Play (silent) sound while the film plays. */
    val sound: Boolean = true,
    /** The viewer wants the film to run. It only does while its screen is in front. */
    val playing: Boolean = true,
    /** Show a sample subtitle line. */
    val subs: Boolean = false,
) {
    companion object {
        const val DEFAULT_ASPECT = 2.39f

        /** The narrowest and the widest picture the film will draw. */
        const val MIN_ASPECT = 0.25f
        const val MAX_ASPECT = 8f

        /** Longer titles are cut here; the same length the rest of the app accepts for a title. */
        const val MAX_TITLE = 200

        /**
         * The film a launch describes. [extra] gives the launch extra of that name, or null when
         * it was not sent. Whatever is missing or makes no sense takes its default, so every
         * launch describes the film in full. Extras sent as the wrong type (a number or a yes/no
         * as text, as happens easily on a command line) are understood all the same.
         */
        fun from(fallbackTitle: String, extra: (String) -> Any?): TestPatternOptions {
            val defaults = TestPatternOptions()
            return TestPatternOptions(
                aspect = saneAspect(shape(extra(TestPatternActivity.EXTRA_ASPECT))),
                layout = TestPatternLayout.of(extra(TestPatternActivity.EXTRA_LAYOUT) as? String),
                secure = flag(extra(TestPatternActivity.EXTRA_SECURE), defaults.secure),
                title = saneTitle((extra(TestPatternActivity.EXTRA_TITLE) as? CharSequence)?.toString(), fallbackTitle),
                session = flag(extra(TestPatternActivity.EXTRA_SESSION), defaults.session),
                sound = flag(extra(TestPatternActivity.EXTRA_SOUND), defaults.sound),
                playing = flag(extra(TestPatternActivity.EXTRA_PLAYING), defaults.playing),
                subs = flag(extra(TestPatternActivity.EXTRA_SUBS), defaults.subs),
            )
        }

        /** A picture shape the film can draw: [DEFAULT_ASPECT] when none or nonsense was given. */
        fun saneAspect(aspect: Float?): Float =
            if (aspect == null || aspect.isNaN() || aspect.isInfinite() || aspect <= 0f) DEFAULT_ASPECT
            else aspect.coerceIn(MIN_ASPECT, MAX_ASPECT)

        /**
         * The given title without the spaces around it and cut to [MAX_TITLE], or [fallback] when
         * there is nothing left.
         */
        fun saneTitle(title: String?, fallback: String): String {
            var text = title?.trim().orEmpty()
            if (text.length > MAX_TITLE) {
                // Not through the middle of a character that takes two places, such as an emoji.
                val end = if (text[MAX_TITLE - 1].isHighSurrogate()) MAX_TITLE - 1 else MAX_TITLE
                text = text.substring(0, end).trimEnd()
            }
            return text.ifEmpty { fallback }
        }

        /** A shape however it was sent: a number of any kind, or text such as "2.39" or "16:9". */
        fun shape(value: Any?): Float? = when (value) {
            is Number -> value.toFloat()
            is String -> {
                val parts = value.split(':')
                val width = parts[0].trim().toFloatOrNull()
                val height = if (parts.size == 2) parts[1].trim().toFloatOrNull() else 1f
                if (parts.size <= 2 && width != null && height != null) width / height else null
            }
            else -> null
        }

        /** A yes or no however it was sent: as such, as a number (0 is no) or as text such as "true" or "0". */
        fun flag(value: Any?, fallback: Boolean): Boolean = when (value) {
            is Boolean -> value
            is Number -> value.toDouble() != 0.0
            is String -> when (value.trim().lowercase(Locale.ROOT)) {
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> fallback
            }
            else -> fallback
        }
    }
}

/** A rectangle in whole pixels. [right] and [bottom] are the first pixels outside it. */
internal data class TestPatternBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isEmpty: Boolean get() = width <= 0 || height <= 0
}

/** Where things go on a screen of a given size. All in whole pixels, so edges are exact. */
internal object TestPatternGeometry {

    /** How tall the subtitle line is, as a part of the screen's height. */
    const val SUBTITLE_HEIGHT = 0.045f

    /** Shapes closer than this count as the same when stepping through the presets. */
    private const val SAME_SHAPE = 0.005f

    /**
     * The picture of shape [aspect] centred in a frame of [frameWidth] x [frameHeight] pixels.
     * The two bars are always equally thick, as they are in a real film.
     */
    fun picture(frameWidth: Int, frameHeight: Int, aspect: Float): TestPatternBox {
        val w = max(frameWidth, 0)
        val h = max(frameHeight, 0)
        if (w == 0 || h == 0 || !(aspect > 0f) || aspect.isInfinite()) return TestPatternBox(0, 0, w, h)
        return if (aspect * h > w) {
            // Wider than the frame: bars above and below.
            val bar = ((h - w / aspect) / 2f).roundToInt().coerceIn(0, (h - 1) / 2)
            TestPatternBox(0, bar, w, h - bar)
        } else {
            // Narrower than the frame: bars left and right.
            val bar = ((w - h * aspect) / 2f).roundToInt().coerceIn(0, (w - 1) / 2)
            TestPatternBox(bar, 0, w - bar, h)
        }
    }

    /** Where the video view sits: the whole frame when the bars are baked in, else just the picture. */
    fun video(frameWidth: Int, frameHeight: Int, aspect: Float, layout: TestPatternLayout): TestPatternBox =
        when (layout) {
            TestPatternLayout.BAKED -> TestPatternBox(0, 0, max(frameWidth, 0), max(frameHeight, 0))
            TestPatternLayout.VIEW -> picture(frameWidth, frameHeight, aspect)
        }

    /**
     * The strip the subtitle line is drawn in: low in the frame, ending at the line the zoom code
     * takes as the lowest place subtitles reach. For a wide film that is inside the lower bar.
     */
    fun subtitle(frameWidth: Int, frameHeight: Int): TestPatternBox {
        val w = max(frameWidth, 0)
        val h = max(frameHeight, 0)
        val bottom = (h * ZoomMath.SUBTITLE_LINE).toInt()
        val height = min(bottom, max(1, (h * SUBTITLE_HEIGHT).roundToInt()))
        return TestPatternBox(0, bottom - height, w, bottom)
    }

    /**
     * The next preset shape after [aspect] ([wider] = true) or before it, going round at the ends
     * so that pressing one arrow often enough shows every shape.
     */
    fun step(aspect: Float, wider: Boolean): Float {
        val shapes = Presets.ASPECTS
        return if (wider) shapes.firstOrNull { it > aspect + SAME_SHAPE } ?: shapes.first()
        else shapes.lastOrNull { it < aspect - SAME_SHAPE } ?: shapes.last()
    }
}

/**
 * Sizes and places of the marks drawn inside one [picture]. Everything is worked out from the
 * picture's own size, so the pattern looks the same on a small and on a large surface.
 */
internal class TestPatternMarks(val picture: TestPatternBox) {

    /** The picture's shorter side: the measure all marks are sized by. */
    val unit: Int = max(0, min(picture.width, picture.height))

    /** Thickness of the circle and the centre cross. */
    val stroke: Int = max(1, (unit / 270f).roundToInt())

    /** Thickness of the grid lines. */
    val hairline: Int = max(1, stroke / 2)

    val centerX: Int = picture.left + picture.width / 2
    val centerY: Int = picture.top + picture.height / 2

    /** One radius for both directions: on square pixels this is a true circle. */
    val circleRadius: Float = unit * 0.4f

    /** Side of the coloured square in each corner. */
    val corner: Int = max(1, (unit * 0.06f).roundToInt())

    /** How far the centre cross reaches from the centre, each way. */
    val crossArm: Int = max(1, (unit * 0.07f).roundToInt())

    val ballRadius: Int = max(1, (unit * 0.035f).roundToInt())

    /** The shape readout ("2.39:1") sits above the centre, the frame counter below it. */
    val labelSize: Float = unit * 0.12f
    val labelBaseline: Float = centerY - unit * 0.11f
    val counterSize: Float = unit * 0.06f
    val counterBaseline: Float = centerY + unit * 0.2f

    /** Where the centre of the moving ball is in film frame [frame], across the picture. */
    fun ballX(frame: Long): Int =
        travel(picture.left + 1 + ballRadius, picture.right - 1 - ballRadius, frame + BALL_START_ACROSS, BALL_FRAMES_ACROSS)

    /** Where the centre of the moving ball is in film frame [frame], down the picture. */
    fun ballY(frame: Long): Int =
        travel(picture.top + 1 + ballRadius, picture.bottom - 1 - ballRadius, frame + BALL_START_DOWN, BALL_FRAMES_DOWN)

    /** Goes from [from] to [to] in [frames] frames and back again, for ever. */
    private fun travel(from: Int, to: Int, frame: Long, frames: Int): Int {
        if (to <= from) return (from + to) / 2
        val phase = Math.floorMod(frame, 2L * frames).toInt()
        val step = if (phase <= frames) phase else 2 * frames - phase
        return from + ((to - from).toLong() * step / frames).toInt()
    }

    companion object {
        /**
         * The ball crosses the picture in about three seconds and goes down it in about two.
         * The two numbers share no factor, so its path takes minutes to repeat and passes
         * everywhere, touching all four edges on the way.
         */
        const val BALL_FRAMES_ACROSS = 96
        const val BALL_FRAMES_DOWN = 61

        /**
         * Where the ball is in frame 0: a quarter of the way across and a third of the way down,
         * clear of the corner marks, so that a film that starts paused shows it too.
         */
        const val BALL_START_ACROSS = 24
        const val BALL_START_DOWN = 20
    }
}

/**
 * The film's clock. It counts frames at [FPS] a second while playing and holds still while paused.
 * A clock never changes; starting and stopping give a new one, so the drawing thread can read it
 * without locks.
 */
internal data class TestPatternClock(
    val playing: Boolean = false,
    /** The frame the film was at when this clock was made. */
    val frame: Long = 0L,
    /** When this clock was made, on the clock all times here are read from (milliseconds). */
    val sinceMs: Long = 0L,
) {
    /** The film frame on screen at [nowMs]. */
    fun frameAt(nowMs: Long): Long =
        if (playing) frame + max(0L, nowMs - sinceMs) * FPS / 1000L else frame

    /** How far into the film [nowMs] is, in milliseconds. */
    fun positionAt(nowMs: Long): Long = frameAt(nowMs) * 1000L / FPS

    /** The moment film frame [number] starts. Only meaningful while playing and for later frames. */
    fun timeOf(number: Long): Long = sinceMs + ((number - frame) * 1000L + FPS - 1) / FPS

    /** This clock, running from [nowMs] on. */
    fun started(nowMs: Long): TestPatternClock =
        if (playing) this else TestPatternClock(true, frame, nowMs)

    /** This clock, stopped at the frame it shows at [nowMs]. */
    fun stopped(nowMs: Long): TestPatternClock =
        if (playing) TestPatternClock(false, frameAt(nowMs), nowMs) else this

    companion object {
        /** Frames a second, like most streamed video. */
        const val FPS = 30L
    }
}

/** What a remote button does in the test film. */
internal enum class TestPatternKey {
    /** Play if paused, pause if playing. */
    TOGGLE,
    PLAY,
    PAUSE,

    /** The next wider preset shape. */
    WIDER,

    /** The next narrower preset shape. */
    NARROWER,

    /** Swap between bars in the video and bars around it. */
    LAYOUT,

    /** Close the film. Left to the system, which knows how. */
    LEAVE,

    /** Nothing of ours; only brings up the card with the title. */
    OTHER;

    companion object {
        /** The meaning of the button with Android key code [keyCode]. */
        fun of(keyCode: Int): TestPatternKey = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> TOGGLE
            KeyEvent.KEYCODE_MEDIA_PLAY -> PLAY
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP -> PAUSE
            KeyEvent.KEYCODE_DPAD_RIGHT -> WIDER
            KeyEvent.KEYCODE_DPAD_LEFT -> NARROWER
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN -> LAYOUT
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE -> LEAVE
            else -> OTHER
        }
    }
}
