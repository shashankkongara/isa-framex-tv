package com.isa.framextv.helper

import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.PictureSetting
import com.isa.framextv.core.Spot
import com.isa.framextv.core.VideoApps
import com.isa.framextv.core.align.Corners
import com.isa.framextv.core.align.Pt
import java.io.IOException
import java.io.InputStream

/** Limits of the text protocol on the helper's side. The protocol itself is described in [Protocol]. */
internal object Wire {
    /**
     * The longest line, in bytes, that the helper reads or writes. Commands are a few dozen bytes;
     * the cap keeps a stranger on the port from feeding the helper without end and keeps every
     * reply well inside what the app's reader accepts.
     */
    const val MAX_LINE = 512

    /** The longest glide the helper runs, however long the app asks for. */
    const val MAX_GLIDE_MS = 2_000L

    /** Android key codes are small positive numbers; anything past this is not a key. */
    const val MAX_KEY_CODE = 1_000
}

/** Shapes text into a reply line. */
internal object Reply {
    /**
     * Makes [text] safe to send as one reply: a single line without control characters, at most
     * [maxBytes] bytes of UTF-8, never cut in the middle of a character. Output of shell commands
     * and error messages can hold line breaks, and one stray line break would put the app's
     * reader out of step with the helper for good.
     */
    fun fit(text: String, maxBytes: Int = Wire.MAX_LINE - 1): String {
        val flat = buildString(text.length) {
            for (c in text) append(if (c < ' ' || c == '\u007f') ' ' else c)
        }.trimEnd()
        var bytes = 0
        var end = 0
        while (end < flat.length) {
            val codePoint = flat.codePointAt(end)
            val size = when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint < 0x10000 -> 3
                else -> 4
            }
            if (bytes + size > maxBytes) break
            bytes += size
            end += Character.charCount(codePoint)
        }
        return flat.substring(0, end)
    }
}

/** Reads the app's commands off a socket, one line at a time, never holding more than [maxBytes] of a line. */
internal class LineReader(private val input: InputStream, private val maxBytes: Int = Wire.MAX_LINE) {

    /** What [next] found. */
    sealed class Line {
        /** A whole line, without its line break. */
        data class Text(val text: String) : Line()

        /** A line longer than the limit. It has been skipped whole, so the next read starts on a fresh line. */
        data object TooLong : Line()

        /** The other side has gone, went quiet for too long, or sent text without end. */
        data object End : Line()
    }

    private val buffer = ByteArray(maxBytes)

    /** Waits for the next line. */
    fun next(): Line {
        var length = 0
        var skipped = 0
        while (true) {
            val b = try {
                input.read()
            } catch (e: IOException) {
                return Line.End
            }
            // A line that stops without a line break was cut off on the way; never act on half a command.
            if (b < 0) return Line.End
            if (b == '\n'.code) {
                if (skipped > 0) return Line.TooLong
                return Line.Text(String(buffer, 0, length, Charsets.UTF_8).trimEnd('\r'))
            }
            if (length < maxBytes) {
                buffer[length++] = b.toByte()
            } else if (++skipped > maxBytes * SKIP_FACTOR) {
                return Line.End
            }
        }
    }

    private companion object {
        /** How much of an over-long line is skipped (in multiples of the limit) before giving up on the sender. */
        const val SKIP_FACTOR = 8
    }
}

/** One line from the app, checked and ready to carry out. */
internal sealed class Command {
    /** Keep the zoom alive. */
    data object Ping : Command()

    /** Say what the display looks like. */
    data object Info : Command()

    /** Say whether a film runs through the video chip. */
    data object Film : Command()

    /** Say how bright these points of the projected picture are. */
    data class Spots(val spots: List<Spot>) : Command()

    /** Measure how evenly the video frames of one compositor layer are being presented. */
    data class Pace(val layer: String) : Command()

    /**
     * Turn the projector's fast picture path on or off. With [zoom] the film is enlarged by it in the dark
     * moment that turning it on brings, once the path is on and not before.
     */
    data class Path(val fast: Boolean, val zoom: Projector.Zoom? = null) : Command()

    /** Turn the fast picture path on by itself whenever a Dolby Vision film begins, or no longer. */
    data class PathWatch(val on: Boolean) : Command()

    /** Say how the projector's picture settings stand. */
    object Tuned : Command()

    /** Set one of them for the picture mode that is on. */
    data class Tune(val setting: PictureSetting, val value: Int) : Command()

    /** Say whether a Dolby Vision film is opening, as soon as that is other than [known]. */
    data class PathNews(val known: Boolean) : Command()

    /** Say which apps are open. */
    data object Apps : Command()

    /** End these apps for good. */
    data class Close(val apps: List<String>) : Command()

    /** Say which kind of picture the apps are asked for. */
    data object KindNow : Command()

    /** Ask the apps for [kind] from now on, and end the video app [restart] so that it notices at once. */
    data class Kind(val kind: PictureKind, val restart: String?) : Command()

    /** Take the zoom off and stop. */
    data object Quit : Command()

    /** Move to [zoom] over [durationMs], in the crop, the oversize or the video form ([mode]). */
    data class Set(val mode: String, val zoom: Projector.Zoom, val durationMs: Long) : Command()

    /** Take the zoom off over [durationMs]. */
    data class Reset(val durationMs: Long) : Command()

    /** Press the key with Android key code [code]. */
    data class Key(val code: Int) : Command()

    /** Open the maker's correction page and read the corners. */
    data object AlignOpen : Command()

    /** Say how the session with the correction page stands. */
    data object AlignState : Command()

    /** Bring the corners to [corners]. */
    data class AlignMove(val corners: Corners) : Command()

    /** Save the corners and leave the correction page. */
    data object AlignClose : Command()

    /** Run one of the fixed shell tasks. */
    data class Shell(val task: ShellTask) : Command()

    /** Not a command the helper will carry out; [reason] goes back to the app after "ERR ". */
    data class Invalid(val reason: String) : Command()

    companion object {
        private const val SET_USAGE = "usage: SET <crop|oversize|video> <sx> <sy> <cx> <cy> [durationMs [size]]"
        private const val PATH_USAGE = "usage: PATH <FAST [<sx> <sy> <cx> <cy> [size]]|USUAL|WATCH 0|WATCH 1|NEWS 0|NEWS 1>"
        private val MODES = setOf(Protocol.MODE_CROP, Protocol.MODE_OVERSIZE, Protocol.MODE_VIDEO)

        /**
         * How far outside its range a number may be and still count as "on the edge". The app
         * works in floating point, and 0.99999994 is what 1 looks like after a few sums.
         */
        private const val FUZZ = 0.001f

        // 0 to 9 written out: the "any digit" shorthand also takes the digits of other scripts on Android.
        private val NUMBER = Regex("[+-]?([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][+-]?[0-9]+)?")
        private val WHOLE = Regex("[0-9]{1,9}")

        /** As many points as fit on a line. They take about a second. */
        private const val MAX_SPOTS = 40

        /** Reads one protocol line. Never throws: anything it does not like comes back as [Invalid]. */
        fun parse(line: String): Command {
            val parts = line.trim().split(' ', '\t').filter { it.isNotEmpty() }
            val name = parts.firstOrNull() ?: return Invalid("empty line")
            val args = parts.drop(1)
            return when (name) {
                "PING" -> if (args.isEmpty()) Ping else Invalid("usage: PING")
                "INFO" -> if (args.isEmpty()) Info else Invalid("usage: INFO")
                "FILM" -> if (args.isEmpty()) Film else Invalid("usage: FILM")
                "SPOTS" -> spots(args)
                "PACE" -> pace(args)
                "PATH" -> when {
                    args == listOf("FAST") -> Path(true)
                    args == listOf("USUAL") -> Path(false)
                    args == listOf("NEWS", "1") -> PathNews(true)
                    args == listOf("NEWS", "0") -> PathNews(false)
                    args == listOf("WATCH", "1") -> PathWatch(true)
                    args == listOf("WATCH", "0") -> PathWatch(false)
                    args.size in 5..6 && args[0] == "FAST" -> zoom(args.drop(1))?.let { Path(true, it) } ?: Invalid(PATH_USAGE)
                    else -> Invalid(PATH_USAGE)
                }
                "QUIT" -> if (args.isEmpty()) Quit else Invalid("usage: QUIT")
                "SET" -> set(args)
                "RESET" -> reset(args)
                "KEY" -> key(args)
                "ALIGN" -> align(args)
                "KIND" -> kind(args)
                "APPS" -> if (args.isEmpty()) Apps else Invalid("usage: APPS")
                "CLOSE" -> if (args.isNotEmpty() && args.all(OpenApps::mayClose)) Close(args) else Invalid("usage: CLOSE <app> ...")
                "TUNE" -> tune(args)
                "SH" -> shell(args)
                else -> Invalid("unknown command")
            }
        }

        private fun tune(args: List<String>): Command {
            if (args.isEmpty()) return Tuned
            val setting = PictureSetting.of(args[0])
            val value = args.getOrNull(1)?.toIntOrNull()
            if (args.size != 2 || setting == null || value == null || value !in 0..setting.max) return Invalid("usage: TUNE [<setting> <value>]")
            return Tune(setting, value)
        }

        private fun set(args: List<String>): Command {
            if (args.size !in 5..7) return Invalid(SET_USAGE)
            val mode = args[0]
            if (mode !in MODES) return Invalid("unknown mode")
            val numbers = args.subList(1, 5).map { number(it) ?: return Invalid("bad number") }
            val sx = scale(numbers[0]) ?: return Invalid("scale out of range")
            val sy = scale(numbers[1]) ?: return Invalid("scale out of range")
            val cx = fraction(numbers[2]) ?: return Invalid("centre out of range")
            val cy = fraction(numbers[3]) ?: return Invalid("centre out of range")
            val duration = if (args.size >= 6) duration(args[5]) ?: return Invalid("bad duration") else 0L
            val size = if (args.size == 7) size(args[6]) ?: return Invalid("size out of range") else 1f
            if (size != 1f && mode != Protocol.MODE_VIDEO) return Invalid("only a film can be made smaller")
            return Set(mode, Projector.Zoom(sx, sy, cx, cy, size), duration)
        }

        /** The four numbers of a zoom, with the size of a smaller film after them, or null when they are not such numbers. */
        private fun zoom(args: List<String>): Projector.Zoom? {
            val numbers = args.take(4).map { number(it) ?: return null }
            return Projector.Zoom(
                scale(numbers[0]) ?: return null,
                scale(numbers[1]) ?: return null,
                fraction(numbers[2]) ?: return null,
                fraction(numbers[3]) ?: return null,
                if (args.size == 5) size(args[4]) ?: return null else 1f,
            )
        }

        private fun spots(args: List<String>): Command {
            if (args.size !in 1..MAX_SPOTS) return Invalid("usage: SPOTS <x>,<y> ... (at most $MAX_SPOTS)")
            return Spots(args.map { spot(it) ?: return Invalid("bad point") })
        }

        private fun pace(args: List<String>): Command {
            val layer = args.singleOrNull()
            return if (layer != null && layer.length <= 300) Pace(layer) else Invalid("usage: PACE <layer>")
        }

        private fun spot(text: String): Spot? {
            val (x, y) = text.split(',').takeIf { it.size == 2 } ?: return null
            return Spot(tenThousandth(x) ?: return null, tenThousandth(y) ?: return null)
        }

        private fun tenThousandth(text: String): Int? =
            text.takeIf { WHOLE.matches(it) }?.toIntOrNull()?.takeIf { it <= 10_000 }

        private fun reset(args: List<String>): Command = when (args.size) {
            0 -> Reset(0L)
            1 -> duration(args[0])?.let { Reset(it) } ?: Invalid("bad duration")
            else -> Invalid("usage: RESET [durationMs]")
        }

        private fun key(args: List<String>): Command {
            if (args.size != 1) return Invalid("usage: KEY <keyCode>")
            val code = args[0].takeIf { WHOLE.matches(it) }?.toIntOrNull()
            if (code == null || code !in 1..Wire.MAX_KEY_CODE) return Invalid("bad key code")
            return Key(code)
        }

        private fun align(args: List<String>): Command = when {
            args == listOf("OPEN") -> AlignOpen
            args == listOf("STATE") -> AlignState
            args == listOf("CLOSE") -> AlignClose
            args.size == 5 && args[0] == "MOVE" -> {
                val points = args.drop(1).map { text ->
                    val (x, y) = text.split(',').takeIf { it.size == 2 } ?: return Invalid("bad corner")
                    Pt(whole(x) ?: return Invalid("bad corner"), whole(y) ?: return Invalid("bad corner"))
                }
                AlignMove(Corners.of(points))
            }
            else -> Invalid("usage: ALIGN <OPEN|STATE|CLOSE|MOVE x,y x,y x,y x,y>")
        }

        private fun kind(args: List<String>): Command {
            if (args.isEmpty()) return KindNow
            val kind = PictureKind.entries.firstOrNull { it.key.uppercase() == args[0] }
            if (kind == null || args.size > 2) return Invalid("usage: KIND [<DOLBY|HDR10|SDR> [package]]")
            // The name ends up in a command line, so only names from the fixed list are taken.
            val app = args.getOrNull(1)
            if (app != null && (!VideoApps.isKnown(app) || app == Protocol.PACKAGE)) return Invalid("not a known video app")
            return Kind(kind, app)
        }

        private fun whole(text: String): Double? =
            text.takeIf { WHOLE.matches(it) }?.toIntOrNull()?.takeIf { it < 4_000 }?.toDouble()

        private fun shell(args: List<String>): Command {
            if (args.size != 1) return Invalid("usage: SH <task>")
            return ShellTask.find(args[0])?.let { Shell(it) } ?: Invalid("unknown task")
        }

        /** A plain decimal number, or null. Words such as "NaN" and "Infinity" are not numbers here. */
        private fun number(text: String): Float? {
            if (text.length > 32 || !NUMBER.matches(text)) return null
            return text.toFloatOrNull()?.takeIf { it.isFinite() }
        }

        private fun scale(value: Float): Float? =
            if (value < 1f - FUZZ || value > Projector.MAX_SCALE + FUZZ) null else value.coerceIn(1f, Projector.MAX_SCALE)

        /** The share of the screen a film is shown on: from [Projector.MIN_SIZE] to all of it. */
        private fun size(text: String): Float? =
            number(text)?.takeIf { it >= Projector.MIN_SIZE - FUZZ && it <= 1f + FUZZ }?.coerceIn(Projector.MIN_SIZE, 1f)

        private fun fraction(value: Float): Float? =
            if (value < -FUZZ || value > 1f + FUZZ) null else value.coerceIn(0f, 1f)

        /** Milliseconds as a whole number; longer than the helper allows is shortened, not refused. */
        private fun duration(text: String): Long? =
            text.takeIf { WHOLE.matches(it) }?.toLongOrNull()?.coerceIn(0L, Wire.MAX_GLIDE_MS)
    }
}
