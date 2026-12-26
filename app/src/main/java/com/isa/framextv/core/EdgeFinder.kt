package com.isa.framextv.core

/** A point of the screen, in ten-thousandths of its width and height, from the top left corner. */
data class Spot(val x: Int, val y: Int) {

    /** Where this point of the film is on the screen while the film is shown on [size] of it, in the middle. */
    fun onFilm(size: Float): Spot = if (size >= 1f) this else Spot(inwards(x, size), inwards(y, size))

    private fun inwards(at: Int, size: Float): Int = Math.round(MIDDLE + (at - MIDDLE) * size)

    private companion object {
        const val MIDDLE = 5_000
    }
}

/**
 * One attempt at finding where the picture ends, by the brightness of single points.
 *
 * Some projectors can tell how bright a point of the picture they are showing is, for protected
 * films too. Each point takes a frame of time, so there is no looking at everything, but a few
 * lines of points are enough: a bar is black from end to end, and the line right next to it is
 * picture from end to end. A dark scene does not look like that at the same distance from two
 * opposite sides, and still look like it a moment later.
 *
 * The caller measures the points of [first], hands their brightness (0 to 255) to [next], measures
 * the points that gives, and so on until there are no more. Then [picture] is the answer.
 *
 * [guess] is where the picture probably is. It is tried first, which saves half the time. A guess
 * that is [trusted] (it was measured before) is looked at once, any other place twice.
 */
class EdgePass(private val guess: PictureRect? = null, private val trusted: Boolean = false) {

    /** Where the picture is, or null while that is not known: a dark scene, or something drawn over the film. */
    var picture: PictureRect? = null
        private set

    /** A place that looked right the first time and could not be confirmed. A good guess for the next attempt. */
    var suspect: PictureRect? = null
        private set

    private var brightness: List<Int> = emptyList()

    /** How much brighter than usual this film's bars are. */
    private var black = 0
    private val steps: Iterator<List<Spot>> = iterator { search() }

    /** The points to measure first. */
    fun first(): List<Spot>? = step()

    /** Takes the [brightness] of the points asked for last, in the same order. Null when there is nothing more to measure. */
    fun next(brightness: List<Int>): List<Spot>? {
        this.brightness = brightness
        return step()
    }

    private fun step(): List<Spot>? = if (steps.hasNext()) steps.next() else null

    /** The two ways to run a line of points across the picture. */
    private enum class Across { ROW, COLUMN }

    /** The brightness of the points along one line. */
    private class Line(private val points: List<Int>, private val black: Int = 0) {
        private val lit = points.count { it >= LIT + black }

        /** Clearly picture from end to end, or nearly. A soft fade into the dark is not enough. */
        val isFilled: Boolean get() = points.count { it >= CLEAR + black } >= points.size - 2

        /** Picture rather than bar. */
        val isPicture: Boolean get() = lit * 2 > points.size

        /**
         * Bar from end to end. One point may be lit: a logo or an age rating sits there. So may the
         * middle, where subtitles are, as long as both ends are black.
         */
        val isBar: Boolean
            get() = lit <= 1 || (points.size == PLACES.size && ENDS.none { points[it] >= LIT + black })
    }

    private suspend fun SequenceScope<List<Spot>>.search() {
        val rows = edges(Across.ROW, ALL, guess?.let { inside(it.top, it.bottom) }) ?: return
        val sides = guess?.let { inside(it.left, it.right) }
        // Bars on all four sides are rare. Once those above and below are certain, sides that are
        // merely dark are no reason to start again, and a known film need not be asked about them.
        val columns = if (trusted && sides == null && rows != ALL) ALL
        else edges(Across.COLUMN, rows, sides) ?: if (rows == ALL) return else ALL
        suspect = null
        picture = rect(rows, columns)
    }

    /**
     * Where the picture begins and ends in the direction the lines are stacked: [ALL] when it
     * reaches both sides, null when that cannot be told now. The lines run [within] the other
     * direction. [guess] is how far in the edge probably is.
     */
    private suspend fun SequenceScope<List<Spot>>.edges(across: Across, within: IntRange, guess: Int?): IntRange? {
        if (guess != null && isEdge(across, within, guess, guess - MARGIN)) {
            if (trusted || isEdge(across, within, guess, guess / 2)) return guess..WHOLE - guess
        }
        lines(across, within, listOf(BORDER, WHOLE - BORDER))
        if (across == Across.ROW) black = blackOf(brightness)
        val (one, other) = brightness.chunked(PLACES.size) { Line(it.toList(), black) }
        if (one.isPicture && other.isPicture) return ALL
        if (!one.isBar || !other.isBar) return null
        if (!isPicture(across, within, DEEPEST)) return null
        var bar = BORDER
        var film = DEEPEST
        while (film - bar > EXACT) {
            val middle = (bar + film) / 2
            if (isPicture(across, within, middle)) film = middle else bar = middle
        }
        val edge = film + BLUR
        if (!isEdge(across, within, edge, edge - MARGIN)) return null
        if (across == Across.ROW) suspect = rect(edge..WHOLE - edge, ALL)
        return if (isEdge(across, within, edge, edge / 2)) edge..WHOLE - edge else null
    }

    /**
     * True when the picture ends [edge] from both sides: it fills the line just inside, and there
     * is only bar [outside]. Both sides are asked at the same moment, because that is what a dark
     * scene cannot imitate.
     */
    private suspend fun SequenceScope<List<Spot>>.isEdge(across: Across, within: IntRange, edge: Int, outside: Int): Boolean {
        val out = outside.coerceAtLeast(0)
        lines(across, within, listOf(edge + MARGIN, WHOLE - edge - MARGIN, out, WHOLE - out))
        if (across == Across.ROW) black = blackOf(brightness.drop(2 * PLACES.size))
        val seen = brightness.chunked(PLACES.size) { Line(it.toList(), black) }
        return seen[0].isFilled && seen[1].isFilled && seen[2].isBar && seen[3].isBar
    }

    private suspend fun SequenceScope<List<Spot>>.isPicture(across: Across, within: IntRange, at: Int): Boolean =
        lines(across, within, listOf(at), FEWER_PLACES).first().isPicture

    /** Measures one line of points for each of the places in [at]. */
    private suspend fun SequenceScope<List<Spot>>.lines(
        across: Across,
        within: IntRange,
        at: List<Int>,
        places: List<Int> = PLACES,
    ): List<Line> {
        val along = places.map { within.first + it * (within.last - within.first) / WHOLE }
        yield(at.flatMap { line -> along.map { if (across == Across.ROW) Spot(it, line) else Spot(line, it) } })
        return brightness.chunked(places.size) { Line(it.toList(), black) }
    }

    companion object {
        private const val WHOLE = 10_000
        private val ALL = 0..WHOLE

        /** From this brightness on a point is picture. Bars are 0; a coarse stream may lift them by one. */
        const val LIT = 3

        /** The brightness a point right beside a bar must have. A bar ends in a step, not in a slope. */
        private const val CLEAR = 6

        /** Bars are never brighter than this. */
        private const val GREYEST = 8

        /** How close to the screen's edge the outermost line runs. Thinner bars are not worth removing. */
        private const val BORDER = 120

        /** The widest bar that is looked for: that of a picture three and a half times as wide as high. */
        private const val DEEPEST = 2_500

        /** The edge is found to within this: two lines of a 4K picture. */
        private const val EXACT = 10

        /** The first lines of the picture are dimmed by the bar beside them. They go with it, or a dim line would stay. */
        private const val BLUR = 8

        /** How far beside an edge the lines run that confirm it. Clear of the blur that enlarging a stream leaves there. */
        private const val MARGIN = 24

        /** Where the points of a line sit. */
        private val PLACES = listOf(700, 1_900, 3_100, 5_000, 6_900, 8_100, 9_300)
        private val FEWER_PLACES = listOf(700, 3_100, 5_000, 6_900, 9_300)

        /** The places near both ends of a line, by their number: subtitles do not reach there. */
        private val ENDS = listOf(0, 1, 5, 6)

        /** The most points one step asks for. */
        const val MOST_POINTS = 28

        private fun rect(rows: IntRange, columns: IntRange) = PictureRect(
            columns.first / WHOLE.toFloat(), rows.first / WHOLE.toFloat(),
            columns.last / WHOLE.toFloat(), rows.last / WHOLE.toFloat(),
        )

        /** How far in the edges of a picture from [start] to [end] are, or null when it reaches the sides. */
        private fun inside(start: Float, end: Float): Int? =
            Math.round((start + 1f - end) / 2f * WHOLE).takeIf { it > BORDER + MARGIN }

        /**
         * How much brighter than usual the bars are when these points are bars: those of some HDR
         * films are not quite black, but they are the same all over. 0 when they are not.
         */
        private fun blackOf(border: List<Int>): Int {
            val sorted = border.sorted()
            val most = sorted[sorted.size * 2 / 3]
            return if (most <= GREYEST && most - sorted.first() < LIT) (most - LIT + 1).coerceAtLeast(0) else 0
        }

        /** The lines that tell, while a film is enlarged, whether bars are left: both borders and the middle. */
        fun leftovers(): List<Spot> =
            listOf(BORDER, WHOLE - BORDER, WHOLE / 2).flatMap { y -> PLACES.map { x -> Spot(x, y) } }

        /** True when the brightness of the points of [leftovers] says that there are still bars above and below. */
        fun hasLeftovers(brightness: List<Int>): Boolean {
            val black = blackOf(brightness.take(2 * PLACES.size))
            val (top, bottom, middle) = brightness.chunked(PLACES.size) { Line(it.toList(), black) }
            return top.isBar && bottom.isBar && middle.isFilled
        }
    }
}

/**
 * Remembers where the picture was measured to be, and says when and what to measure next.
 *
 * Pure logic. Times are milliseconds on any steady clock, the same one for every call.
 */
class EdgeFinder {

    /** Where the picture is, or null while that is not known. */
    var found: PictureRect? = null
        private set

    private var guess: PictureRect? = null
    private var trusted = false

    /** Since when, and until when, a film without bars was seen. */
    private var fullSinceMs = 0L
    private var fullUntilMs = 0L

    /** Bars that have turned up in a film without any, and when. They may belong to a clip that is shown in it. */
    private var rival: PictureRect? = null
    private var rivalSinceMs = 0L

    /** What is being measured now: an attempt at the edges, or (while the film is enlarged) a look for bars that are left. */
    private var pass: EdgePass? = null
    private var checking = false

    /** The attempt at the edges is made under the zoom, to prove that bars are left. */
    private var proving = false
    private var askedAt = 0L
    private var nextAtMs = 0L

    /** How many attempts in a row have said the same. */
    private var quiet = 0

    /** How many looks in a row found bars although the film is enlarged. */
    private var strikes = 0

    /** How often such a find led to nothing new. Each time the looks get rarer. */
    private var falseAlarms = 0

    /** How many attempts in a row could not tell. */
    private var unclear = 0

    /** When the film was looked at for the first time, or null when that is still to come. */
    private var startedMs: Long? = null

    /**
     * Starts measuring. Returns the points, or null when it is not time yet. [zoomed]: the film is
     * enlarged for [found], so its edges cannot be seen, only whether bars are left.
     */
    fun begin(nowMs: Long, zoomed: Boolean): List<Spot>? {
        if (dueInMs(nowMs) > 0) return null
        askedAt = nowMs
        proving = false
        if (startedMs == null) startedMs = nowMs
        if (zoomed) {
            pass = null
            checking = true
            return EdgePass.leftovers()
        }
        checking = false
        return EdgePass(guess, trusted).also { pass = it }.first()
    }

    /** Whether points are being measured now, and their answer is still to come. */
    val isAsking: Boolean get() = pass != null || checking

    /** How long until [begin] has something to measure: the next time, or when an answer that does not come is given up. */
    fun dueInMs(nowMs: Long): Long {
        val at = if (pass != null || checking) askedAt + LOST_MS else nextAtMs
        return (at - nowMs).coerceAtLeast(0L)
    }

    /** Takes the brightness of the points asked for last. Returns the next points, or null when that was all. */
    fun offer(brightness: List<Int>, nowMs: Long): List<Spot>? {
        askedAt = nowMs
        if (checking) {
            checking = false
            val left = EdgePass.hasLeftovers(brightness)
            if (left && strikes == STRIKES - 1) {
                // Before the zoom goes off, the bars must have an edge. A dark scene has none.
                proving = true
                return EdgePass().also { pass = it }.first()
            }
            onLeftovers(left, nowMs)
            return null
        }
        val pass = pass ?: return null
        pass.next(brightness)?.let { return it }
        this.pass = null
        val seen = pass.picture
        if (proving) {
            proving = false
            if (seen != null && seen.top > 0f) onLeftovers(true, nowMs) else nextAtMs = nowMs + STRIKE_PAUSE_MS
            return null
        }
        if (seen == null) onNothing(pass.suspect, nowMs) else onPicture(seen, nowMs)
        return null
    }

    /** What was being measured is of no use: the zoom changed, or no answer came. */
    fun cancel(nowMs: Long) {
        pass = null
        checking = false
        proving = false
        nextAtMs = nowMs + RETRY_MS
    }

    /** Another film: forgets everything. [guess] is where its picture may be. */
    fun reset(guess: PictureRect? = null) {
        found = null
        this.guess = guess
        trusted = false
        pass = null
        checking = false
        proving = false
        quiet = 0
        rival = null
        strikes = 0
        falseAlarms = 0
        unclear = 0
        startedMs = null
        nextAtMs = 0L
    }

    /** Something hints at another picture. It is measured anew, beginning with where it was. */
    fun doubt() {
        guess = found ?: guess
        trusted = found != null || trusted
        found = null
        pass = null
        checking = false
        proving = false
        quiet = 0
        rival = null
        strikes = 0
        unclear = 0
        startedMs = null
        nextAtMs = 0L
    }

    /** The first minute and a half: logos, warnings and trailers in every shape come before the film. */
    private fun isOpening(nowMs: Long): Boolean = nowMs - (startedMs ?: nowMs) < OPENING_MS

    private fun onNothing(suspect: PictureRect?, nowMs: Long) {
        if (suspect != null) {
            guess = suspect
            trusted = false
        }
        nextAtMs = nowMs + if (++unclear <= QUICK_RETRIES) RETRY_MS else SLOW_RETRY_MS
    }

    private fun onPicture(seen: PictureRect, nowMs: Long) {
        unclear = 0
        if (isOnlyAClip(seen, nowMs)) {
            guess = rival
            trusted = true
            nextAtMs = nowMs + if (isOpening(nowMs)) FIRST_PAUSE_MS else RIVAL_PAUSE_MS
            return
        }
        val before = found ?: guess.takeIf { trusted }
        if (before != null && seen.closeTo(before, SAME)) {
            // The first measurement stays, so that the zoom does not follow every hair's breadth.
            found = before
            quiet++
        } else {
            found = seen
            quiet = 0
            falseAlarms = 0
        }
        guess = found
        trusted = true
        val longest = if (isOpening(nowMs)) LONGEST_PAUSE_AT_FIRST else LONGEST_PAUSE
        nextAtMs = nowMs + (FIRST_PAUSE_MS shl quiet.coerceAtMost(longest))
    }

    /**
     * True while bars in a film that had none have not lasted long enough. An old clip in a
     * documentary has bars too, and once the film is enlarged for them nothing on the screen tells
     * that they are gone. So they have to stay as long as there were none, up to a minute. While
     * the film is just beginning a few seconds are enough: there they are mostly its own, and only a
     * maker's logo is gone again as fast.
     */
    private fun isOnlyAClip(seen: PictureRect, nowMs: Long): Boolean {
        if (seen == PictureRect.FULL) {
            if (found != PictureRect.FULL) fullSinceMs = nowMs
            fullUntilMs = nowMs
            rival = null
            return false
        }
        if (found != PictureRect.FULL) return false
        if (rival?.closeTo(seen, SAME) != true) {
            rival = seen
            rivalSinceMs = nowMs
        }
        val needed = if (isOpening(rivalSinceMs)) LONGEST_LOGO_MS else LONGEST_CLIP_MS
        if (nowMs - rivalSinceMs < (fullUntilMs - fullSinceMs).coerceAtMost(needed)) return true
        rival = null
        return false
    }

    private fun onLeftovers(seen: Boolean, nowMs: Long) {
        strikes = if (seen) strikes + 1 else 0
        if (strikes >= STRIKES) {
            falseAlarms++
            doubt()
            return
        }
        val pause = if (seen) STRIKE_PAUSE_MS else CHECK_PAUSE_MS shl falseAlarms.coerceAtMost(LONGEST_CHECK_PAUSE)
        nextAtMs = nowMs + pause
    }

    companion object {
        /** A measurement this close to the last one is the same. */
        const val SAME = 0.004f

        /** After an attempt that could not tell. */
        const val RETRY_MS = 400L
        private const val QUICK_RETRIES = 80
        private const val SLOW_RETRY_MS = 2_000L

        /** After an attempt that could, doubled each time it says the same, up to eight seconds. */
        private const val FIRST_PAUSE_MS = 1_000L
        private const val LONGEST_PAUSE = 3

        /** While a film is just beginning, there are never more than two seconds between two attempts. */
        private const val LONGEST_PAUSE_AT_FIRST = 1
        private const val OPENING_MS = 90_000L
        private const val LONGEST_LOGO_MS = 5_000L

        /** Bars that turn up in a film without any are believed after this long at the latest, and looked at this often until then. */
        private const val LONGEST_CLIP_MS = 60_000L
        private const val RIVAL_PAUSE_MS = 2_000L

        /** Between two looks for bars that are left, and how many finds in a row it takes. */
        private const val CHECK_PAUSE_MS = 5_000L
        private const val LONGEST_CHECK_PAUSE = 5
        private const val STRIKE_PAUSE_MS = 2_000L
        private const val STRIKES = 3

        /** Without an answer for this long, the question is given up. */
        private const val LOST_MS = 5_000L
    }
}
