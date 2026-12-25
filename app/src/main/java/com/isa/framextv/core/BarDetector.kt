package com.isa.framextv.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What one look at the screen showed. */
data class FrameReading(
    /** Where the picture is, or null if this frame does not say (too dark, or no clean edges). */
    val picture: PictureRect?,
    /** 0 to 1: how sure the detector is of [picture]. */
    val confidence: Float,
    /** The whole frame is black or nearly so: protected video, a fade, or a night scene. */
    val dark: Boolean,
    /** 0 to 1: the part of the frame that is not black. Only said of a dark frame. */
    val lit: Float = 0f,
)

/**
 * Finds black bars in one frame.
 *
 * One pass over the pixels counts, for every row and every column, how many pixels are not black
 * and how bright the line is in total. Everything after that works on those few numbers.
 *
 * A bar is a run of black lines that starts at an edge of the frame and ends in a sharp step: the
 * lines right after it are picture nearly all the way across. Each side of the frame is read as one
 * of three things: clearly no bar, clearly a bar, or unclear (the scene is dark there, or something
 * is drawn in the bar: subtitles, a logo, player buttons). Bars come in equal pairs, so an unclear
 * side is settled by the side across from it: if that one clearly has no bar, neither has this one;
 * if it clearly has a bar, this one has the same bar, but only when the lines at that very place
 * show the step too. Two clear sides that differ are taken as measured, with little confidence,
 * unless the side with less bar shows a step where an equal bar would end: then a panel lies over
 * a bar there. Everything else is reported as "cannot say" and never guessed, because a wrong
 * answer cuts into the film while a missing answer only waits for the next look.
 *
 * An answer that would cut the frame must also look like a film: at least half the frame each way,
 * not off centre both ways at once, no black gaps between bright stripes (a page of cards) and
 * not all of one grey (a dialog).
 */
object BarDetector {

    /** A pixel this bright or less is black. Video black is 16 and compression adds a little noise. */
    private const val BLACK = 24

    /** A bar line may hold this share of brighter pixels: noise, the corner of a small logo. */
    private const val CLEAN_SHARE = 0.05f

    /**
     * A picture line next to a bar must be brighter than black over this share of its length. Higher
     * than the widest line of subtitles reaches (about 0.55), so text in a bar never passes for picture.
     */
    private const val SOLID_SHARE = 0.65f

    /** A frame with no more than this share of brighter pixels is dark; subtitles and a logo stay below it. */
    private const val DARK_SHARE = 0.12f

    /** The picture is never taken to be smaller than this share of the frame, either way. */
    private const val MIN_PICTURE = 0.5f

    /** How many lines must be solid right behind an edge, as a share of the frame. At least [MIN_EDGE_RUN]. */
    private const val EDGE_RUN = 0.015f
    private const val MIN_EDGE_RUN = 2

    /** Two bars this close in thickness (share of the frame) are equal. At least one line. */
    private const val EVEN_SLACK = 0.012f

    /** A bar with things drawn in it must still be black over all but this share of its area. */
    private const val BAR_CLUTTER_SHARE = 0.35f

    /** Lines inside the picture with no more than this share of brighter pixels are a dark band. */
    private const val BAND_SHARE = 0.15f

    /** More dark bands than this share of the frame's lines (at least one) means cards, not a film. */
    private const val BAND_LIMIT = 0.01f

    /**
     * A crop is refused when more than this share of the brighter pixels lies within 16 levels of
     * brightness: a dialog or a settings sheet over protected video is a sharp box too, but all of
     * one grey. Plain equal bars, the shape films come in, only have to pass the loose limit, so
     * that cartoons and foggy scenes still count. Odd shapes, the ones a dialog makes, have to pass
     * the tight one.
     */
    private const val FLAT_SHARE_PLAIN = 0.8f
    private const val FLAT_SHARE_ODD = 0.5f

    /** The picture's first lines must be at least this much brighter than the bar, on average. */
    private const val MIN_CONTRAST = 16f

    /** From this much contrast on, an edge counts as fully clear. */
    private const val FULL_CONTRAST = 48f

    /**
     * Where one side has less bar than the other, a covered bar gives itself away at the mirrored
     * place: the lines get this much brighter there, or this much more of their length gets
     * brighter than black. Half of what a real edge needs, as the thing on top hides most of the step.
     */
    private const val ECHO_CONTRAST = 8f
    private const val ECHO_LIT_SHARE = 0.03f

    /** How far the two sides agree: equal bars, a bar confirmed at the mirrored place, and so on. */
    private const val AGREE_EVEN = 1f
    private const val AGREE_MIRRORED = 0.8f
    private const val AGREE_ASSUMED = 0.7f
    private const val AGREE_LOPSIDED = 0.45f

    /** Confidence of "no bars at all" when every side shows picture right at the frame's edge. */
    private const val FULL_CONFIDENCE = 0.9f

    /** Brightness is sorted into 32 ranges of 8 levels each to tell a picture from a flat panel. */
    private const val LEVEL_SHIFT = 3
    private const val LEVELS = 32

    /** Frames smaller than this, either way, are not looked at. */
    private const val MIN_FRAME = 16

    private const val NONE = 0
    private const val BAR = 1
    private const val UNCLEAR = 2

    private val UNSURE = FrameReading(picture = null, confidence = 0f, dark = false)

    /** [luma] holds [width] x [height] brightness values (0 = black, 255 = white), row by row. */
    fun analyze(luma: ByteArray, width: Int, height: Int): FrameReading {
        if (width < MIN_FRAME || height < MIN_FRAME || luma.size.toLong() < width.toLong() * height) return UNSURE

        val rowLit = IntArray(height)
        val rowSum = IntArray(height)
        val colLit = IntArray(width)
        val colSum = IntArray(width)
        val levels = IntArray(LEVELS)
        var lit = 0
        var at = 0
        for (y in 0 until height) {
            var litHere = 0
            var sumHere = 0
            for (x in 0 until width) {
                val v = luma[at++].toInt() and 0xff
                sumHere += v
                colSum[x] += v
                if (v > BLACK) {
                    litHere++
                    colLit[x]++
                    levels[v shr LEVEL_SHIFT]++
                }
            }
            rowLit[y] = litHere
            rowSum[y] = sumHere
            lit += litHere
        }

        // Protected video is black in every screenshot, often with subtitles or a logo on top.
        if (lit <= width.toLong() * height * DARK_SHARE) {
            return FrameReading(picture = null, confidence = 0f, dark = true, lit = lit / (width.toFloat() * height))
        }

        // Rows are judged over the part of their length that can be picture at all, so that a
        // picture with bars on its sides is not mistaken for a half-empty one.
        val sideBars = blackRun(colLit, width, height, false) + blackRun(colLit, width, height, true)
        val pictureAcross = width - sideBars
        if (pictureAcross < width * MIN_PICTURE) return UNSURE

        val rows = Lines(rowLit, rowSum, height, pictureAcross).measure() ?: return UNSURE
        val pictureHeight = height - rows.near - rows.far
        if (pictureHeight < height * MIN_PICTURE) return UNSURE

        val cols = Lines(colLit, colSum, width, pictureHeight).measure() ?: return UNSURE
        val pictureWidth = width - cols.near - cols.far
        if (pictureWidth < width * MIN_PICTURE) return UNSURE

        val agreement = min(rows.agreement, cols.agreement)
        if (rows.near + rows.far + cols.near + cols.far == 0) {
            return FrameReading(PictureRect.FULL, FULL_CONFIDENCE * agreement, dark = false)
        }

        // From here on the answer would be a crop, so it has to look like a film in every way.
        // A film is not off centre both ways at once; a small window in the corner of a page is.
        if (rows.lopsided && cols.lopsided) return UNSURE
        // Cards on a dark page leave black gaps between them; a film frame has none.
        if (hasBands(rowLit, rows.near, height - rows.far, pictureWidth, height)) return UNSURE
        if (hasBands(colLit, cols.near, width - cols.far, pictureHeight, width)) return UNSURE
        val plain = !rows.lopsided && !cols.lopsided && (rows.near + rows.far == 0 || cols.near + cols.far == 0)
        if (flatShare(levels, lit) > (if (plain) FLAT_SHARE_PLAIN else FLAT_SHARE_ODD)) return UNSURE

        val contrast = min(rows.contrast, cols.contrast)
        val confidence = agreement * (contrast / FULL_CONTRAST).coerceIn(0f, 1f)
        val picture = PictureRect(
            cols.near.toFloat() / width,
            rows.near.toFloat() / height,
            (width - cols.far).toFloat() / width,
            (height - rows.far).toFloat() / height,
        )
        return FrameReading(picture, confidence, dark = false)
    }

    /** Brightness of each ARGB pixel, in the layout [analyze] takes. */
    fun lumaOf(argb: IntArray): ByteArray {
        val out = ByteArray(argb.size)
        for (i in argb.indices) {
            val c = argb[i]
            val r = (c shr 16) and 0xff
            val g = (c shr 8) and 0xff
            val b = c and 0xff
            out[i] = ((r * 54 + g * 183 + b * 19) shr 8).toByte()
        }
        return out
    }

    /** How many lines in a row, counted from one end, are black over their whole length of [across] pixels. */
    private fun blackRun(lit: IntArray, count: Int, across: Int, fromEnd: Boolean): Int {
        val most = (across * CLEAN_SHARE).toInt()
        var n = 0
        while (n < count && lit[if (fromEnd) count - 1 - n else n] <= most) n++
        return n
    }

    /**
     * True when dark lines lie between brighter ones inside the picture, which spans lines
     * [from] until [to] and is [across] pixels long the other way. Dark lines at the picture's own
     * rim do not count: that is a dark part of a scene.
     */
    private fun hasBands(lit: IntArray, from: Int, to: Int, across: Int, count: Int): Boolean {
        val most = (across * BAND_SHARE).toInt()
        var first = from
        while (first < to && lit[first] <= most) first++
        var last = to - 1
        while (last > first && lit[last] <= most) last--
        val limit = max(1, (count * BAND_LIMIT).toInt())
        var bands = 0
        for (i in first..last) {
            if (lit[i] <= most && ++bands > limit) return true
        }
        return false
    }

    /** The biggest share of the brighter pixels that falls within two neighbouring ranges of brightness. */
    private fun flatShare(levels: IntArray, lit: Int): Float {
        var most = 0
        for (i in 0 until LEVELS - 1) most = max(most, levels[i] + levels[i + 1])
        return most.toFloat() / lit
    }

    /** One side of the frame: what it is and, unless unclear, the first line that is solid picture. */
    private class Side(val kind: Int, val start: Int, val contrast: Float)

    /** Both sides of one direction: how many lines to cut at the start and at the end. */
    private class Span(
        val near: Int,
        val far: Int,
        val agreement: Float,
        val contrast: Float,
        val lopsided: Boolean,
    )

    /**
     * The rows, or the columns, of the frame. [lit] and [sum] hold for each of the [count] lines
     * the number of brighter-than-black pixels and the total brightness; [across] is how many
     * pixels of a line can be picture. Lines are numbered from the side being looked at, 0 = the
     * outermost.
     */
    private class Lines(
        private val lit: IntArray,
        private val sum: IntArray,
        private val count: Int,
        private val across: Int,
    ) {
        private val cleanMost = (across * CLEAN_SHARE).toInt()
        private val solidLeast = ceil(across * SOLID_SHARE).toInt()

        // A bar thinner than 1.5 % of the frame is no bar. Whole numbers, so 3.0 never becomes 4.
        private val minBar = (count * 15 + 999) / 1000
        private val run = max(MIN_EDGE_RUN, (count * EDGE_RUN).roundToInt())
        private val slack = max(1, (count * EVEN_SLACK).toInt())

        private fun index(line: Int, fromEnd: Boolean) = if (fromEnd) count - 1 - line else line

        /** Where the bars of this direction end, or null when the lines do not say. */
        fun measure(): Span? {
            val near = read(fromEnd = false)
            val far = read(fromEnd = true)
            return when {
                near.kind == NONE && far.kind == NONE ->
                    Span(0, 0, AGREE_EVEN, Float.MAX_VALUE, lopsided = false)

                near.kind == BAR && far.kind == BAR && abs(near.start - far.start) <= slack ->
                    Span(near.start + 1, far.start + 1, AGREE_EVEN, min(near.contrast, far.contrast), lopsided = false)

                near.kind != UNCLEAR && far.kind != UNCLEAR -> uneven(near, far)

                // Picture right at the frame's edge on one side: by symmetry no bar on the other,
                // whose darkness is then part of the scene. If that is wrong the answer is only
                // too big, which loses nothing.
                near.kind == NONE || far.kind == NONE ->
                    Span(0, 0, AGREE_ASSUMED, Float.MAX_VALUE, lopsided = false)

                near.kind == BAR -> mirrored(near, fromEnd = true)?.let {
                    Span(near.start + 1, it.start + 1, AGREE_MIRRORED, min(near.contrast, it.contrast), lopsided = false)
                }

                far.kind == BAR -> mirrored(far, fromEnd = false)?.let {
                    Span(it.start + 1, far.start + 1, AGREE_MIRRORED, min(far.contrast, it.contrast), lopsided = false)
                }

                else -> null
            }
        }

        /**
         * Bars of different thickness, or a bar on one side only. Taken as measured, but only when
         * the side with less bar shows nothing at the place where an equal bar would end. A step
         * there means that something drawn over a bar, a panel or a row of small pictures, is
         * passing for picture.
         */
        private fun uneven(near: Side, far: Side): Span? {
            val nearCut = if (near.kind == BAR) near.start + 1 else 0
            val farCut = if (far.kind == BAR) far.start + 1 else 0
            val thickIsNear = nearCut > farCut
            val thick = if (thickIsNear) near else far
            val thin = if (thickIsNear) far else near
            if (echoes(thick, thin, fromEnd = thickIsNear)) return null
            val contrast = if (thin.kind == BAR) min(near.contrast, far.contrast) else thick.contrast
            return Span(nearCut, farCut, AGREE_LOPSIDED, contrast, lopsided = true)
        }

        /**
         * True when the side read [fromEnd], whose picture starts at [thin], gets clearly brighter
         * at the place where a bar as thick as [thick] would end. Only lines that are picture on
         * this side for certain are compared, so that its own edge is not taken for the step.
         */
        private fun echoes(thick: Side, thin: Side, fromEnd: Boolean): Boolean {
            // The line at thin.start may still be half bar, so the lines compared begin after it.
            val first = max(thick.start - slack, thin.start + run + 2)
            val last = min(thick.start + slack, count - run)
            for (start in first..last) {
                if (stepAt(sum, start, fromEnd) >= ECHO_CONTRAST || stepAt(lit, start, fromEnd) >= ECHO_LIT_SHARE) return true
            }
            return false
        }

        /** Reads one side on its own. */
        private fun read(fromEnd: Boolean): Side {
            var black = 0
            while (black < count && lit[index(black, fromEnd)] <= cleanMost) black++
            // The first line that is not black may be half bar, half picture (the screenshot was
            // scaled down), so the solid picture may begin on it or on the next one.
            val start = when {
                solidFrom(black, fromEnd) -> black
                solidFrom(black + 1, fromEnd) -> black + 1
                else -> return Side(UNCLEAR, -1, 0f)
            }
            if (black < minBar) return Side(NONE, start, 0f)
            val contrast = contrastAt(start, fromEnd)
            return if (contrast >= MIN_CONTRAST) Side(BAR, start, contrast) else Side(UNCLEAR, -1, 0f)
        }

        /**
         * Looks for the same bar as [bar] on the other side, the one read [fromEnd]. That side has
         * something in its bar, so it is not asked to be black, only to be mostly black and to end
         * in the same kind of step at the same place.
         */
        private fun mirrored(bar: Side, fromEnd: Boolean): Side? {
            val first = max(1, bar.start - slack)
            val last = bar.start + slack
            var start = first
            while (start <= last && !solidFrom(start, fromEnd)) start++
            if (start > last) return null
            // Solid lines further out as well: the picture runs past the place where the bar should end.
            if (lit[index(start - 1, fromEnd)] >= solidLeast) return null
            var clutter = 0L
            for (line in 0 until start) clutter += lit[index(line, fromEnd)]
            if (clutter > BAR_CLUTTER_SHARE * across * start) return null
            // The line just outside may be half picture; the one before it must be dark again,
            // or this is a slow fade and not an edge.
            if (start >= 2 && lit[index(start - 2, fromEnd)] > BAR_CLUTTER_SHARE * across) return null
            val contrast = contrastAt(start, fromEnd)
            return if (contrast >= MIN_CONTRAST) Side(BAR, start, contrast) else null
        }

        /** True when line [start] and the lines right behind it are all picture nearly all the way across. */
        private fun solidFrom(start: Int, fromEnd: Boolean): Boolean {
            if (start + run > count) return false
            for (line in start until start + run) {
                if (lit[index(line, fromEnd)] < solidLeast) return false
            }
            return true
        }

        /**
         * How much brighter the picture's first lines, from [start] inwards, are than the bar lines
         * outside them, per pixel. The line right outside [start] is left out, as it may be a mix.
         */
        private fun contrastAt(start: Int, fromEnd: Boolean): Float = stepAt(sum, start, fromEnd)

        /**
         * How much higher [of] is on the lines from [start] inwards than on the lines outside
         * them, per line and per pixel of its length. The line right outside [start] is left out.
         */
        private fun stepAt(of: IntArray, start: Int, fromEnd: Boolean): Float {
            val outLast = max(0, start - 2)
            val outFirst = max(0, outLast - run + 1)
            val inside = total(of, start, start + run - 1, fromEnd).toFloat() / run
            val outside = total(of, outFirst, outLast, fromEnd).toFloat() / (outLast - outFirst + 1)
            return (inside - outside) / across
        }

        private fun total(of: IntArray, first: Int, last: Int, fromEnd: Boolean): Long {
            var t = 0L
            for (line in first..last) t += of[index(line, fromEnd)]
            return t
        }
    }
}

/**
 * Turns a stream of single-frame readings into a steady answer, so one dark scene or one odd frame
 * never changes the zoom.
 *
 * Moving to a smaller picture cuts something off, so it has to be seen several times over a few
 * seconds. Moving to a bigger picture gives something back, so two looks in a row are enough.
 * A picture that is bigger on one side and smaller on another gets the room it needs at once and
 * loses the room it left only by the slow rule. Looks that show nothing (dark, or no clean edges)
 * change nothing, with one exception: "no bars" is given up after a long black stretch, because a
 * loading picture or a menu before a protected film shows a full screen too.
 *
 * Not thread-safe: call it from one thread.
 */
class BarTracker {

    /** Where the picture is, once enough readings agree. Null until then. [PictureRect.FULL] means "no bars". */
    var steady: PictureRect? = null
        private set

    /**
     * True when the last looks were all dark, so the screen cannot say anything right now
     * (protected video is black in every screenshot). [steady] is then null.
     */
    var blind: Boolean = false
        private set

    /** Readings with a picture that differ from [steady], oldest first. */
    private val seen = ArrayList<Seen>()

    /** The latest clean looks in a row that agree with [steady] give or take a little, oldest first. */
    private val close = ArrayList<PictureRect>()

    /** The picture of the reading before this one, for "twice in a row". */
    private var previous: PictureRect? = null

    private var darkLooks = 0
    private var darkSinceMs = 0L

    /** Forget everything (new film, new app). */
    fun reset() {
        steady = null
        blind = false
        seen.clear()
        close.clear()
        previous = null
        darkLooks = 0
        darkSinceMs = 0L
    }

    /** Forgets every picture seen, and stays blind: the screen has been black for a long time. */
    private fun turnBlind() {
        steady = null
        seen.clear()
        close.clear()
        previous = null
        blind = true
    }

    /** Takes one reading made at [nowMs]. Returns true if [steady] changed. */
    fun offer(reading: FrameReading, nowMs: Long): Boolean {
        val picture = reading.picture
        if (reading.dark) {
            // A clock that went back (the caller started it again) starts the count again too.
            if (darkLooks == 0 || nowMs < darkSinceMs) {
                darkLooks = 0
                darkSinceMs = nowMs
            }
            darkLooks++
            // "No bars" was seen before the screen went black for good, most likely on a loading
            // picture. Kept, it would for ever outweigh what the video layer's place says. In a film
            // that can be seen nothing is lost: "no bars" zooms nothing, and two looks bring it back.
            // Bars that were really seen are kept: a long dark scene must not take the zoom off.
            if (steady?.isFull() == true && darkLooks >= BLIND_LOOKS && nowMs - darkSinceMs >= FULL_DARK_MS) {
                turnBlind()
                return true
            }
            blind = steady == null && darkLooks >= BLIND_LOOKS && nowMs - darkSinceMs >= BLIND_SPAN_MS
            return false
        }
        // Anything but black on screen: the screen can be read, even if this frame says nothing.
        darkLooks = 0
        blind = false
        if (picture == null || !picture.isValid()) return false

        val before = previous
        previous = picture
        forget(picture, nowMs)
        val current = steady
        if (current != null && picture.closeTo(current, EDGE)) return refine(picture, current, reading.confidence)
        // Something else is on screen now, so the small corrections start over.
        close.clear()

        seen.add(Seen(picture, nowMs, reading.confidence >= CLEAN_CONFIDENCE))
        if (seen.size > MAX_SEEN) seen.removeAt(0)

        // Picture where the answer has none: the zoom is cutting the film there, so that room is
        // given back at once. Where this picture is smaller than the answer nothing is taken away
        // here; that is for the slow rule below, on the looks that follow.
        if (current != null && sticksOut(picture, current) && before != null && before.closeTo(picture, EDGE)) {
            return settle(
                PictureRect(
                    min(current.left, (before.left + picture.left) / 2f),
                    min(current.top, (before.top + picture.top) / 2f),
                    max(current.right, (before.right + picture.right) / 2f),
                    max(current.bottom, (before.bottom + picture.bottom) / 2f),
                ),
            )
        }

        var looks = 0
        var cleanLooks = 0
        var firstMs = nowMs
        var firstCleanMs = nowMs
        var lastCleanMs = nowMs
        val alike = ArrayList<PictureRect>(seen.size)
        for (s in seen) {
            if (!s.picture.closeTo(picture, EDGE)) continue
            looks++
            alike.add(s.picture)
            firstMs = min(firstMs, s.atMs)
            if (s.clean) {
                if (cleanLooks == 0) firstCleanMs = s.atMs
                cleanLooks++
                lastCleanMs = s.atMs
            }
        }
        val agreed = middleOf(alike)
        val enough = if (current == null && agreed.isFull()) {
            // "No bars" costs nothing if it is wrong, so it may come quickly as a first answer.
            looks >= FULL_LOOKS && nowMs - firstMs >= FULL_SPAN_MS
        } else {
            (isPlain(agreed) && cleanLooks >= PLAIN_LOOKS && lastCleanMs - firstCleanMs >= PLAIN_SPAN_MS) ||
                (looks >= ODD_LOOKS && nowMs - firstMs >= ODD_SPAN_MS)
        }
        return if (enough) settle(agreed) else false
    }

    /**
     * A look that agrees with the answer, give or take a little. A small error matters all the
     * same: it leaves a thin black line at the edge, or cuts more than it has to, for a whole
     * film. So when several looks in a row agree with each other much better than with the answer,
     * the answer moves to them.
     */
    private fun refine(picture: PictureRect, current: PictureRect, confidence: Float): Boolean {
        if (confidence < CLEAN_CONFIDENCE) return false
        close.add(picture)
        if (close.size > REFINE_LOOKS) close.removeAt(0)
        if (close.size < REFINE_LOOKS) return false
        val better = middleOf(close)
        if (close.any { !it.closeTo(better, REFINE_AGREE) } || better.closeTo(current, REFINE_STEP)) return false
        close.clear()
        steady = better
        return true
    }

    /**
     * The middle value of each edge. Unlike an average it is not moved by one odd look, such as
     * the first one, taken while the picture was still fading in.
     */
    private fun middleOf(looks: List<PictureRect>): PictureRect {
        fun middle(edge: (PictureRect) -> Float): Float {
            val sorted = looks.map(edge).sorted()
            val half = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[half] else (sorted[half - 1] + sorted[half]) / 2f
        }
        return PictureRect(middle { it.left }, middle { it.top }, middle { it.right }, middle { it.bottom })
    }

    /** Makes [picture] the answer. The readings that show it are used up; any others still count. */
    private fun settle(picture: PictureRect): Boolean {
        close.clear()
        steady = picture
        val each = seen.iterator()
        while (each.hasNext()) {
            if (each.next().picture.closeTo(picture, EDGE)) each.remove()
        }
        return true
    }

    /**
     * Drops what can no longer count: readings that are too old, and readings that [picture]
     * reaches beyond. Picture seen outside a rectangle proves that rectangle would cut the film;
     * the other way round proves nothing, as a dark part of a scene often passes for more bar.
     */
    private fun forget(picture: PictureRect, nowMs: Long) {
        val each = seen.iterator()
        while (each.hasNext()) {
            val s = each.next()
            if (nowMs - s.atMs > MEMORY_MS || s.atMs > nowMs || sticksOut(picture, s.picture)) each.remove()
        }
    }

    /** True when [a] uses room outside [b]. */
    private fun sticksOut(a: PictureRect, b: PictureRect): Boolean =
        a.left < b.left - EDGE || a.top < b.top - EDGE || a.right > b.right + EDGE || a.bottom > b.bottom + EDGE

    /** True for no bars, or equal bars on two opposite sides only: the shapes films come in. */
    private fun isPlain(p: PictureRect): Boolean {
        val sides = p.left > NO_BAR || p.right < 1f - NO_BAR
        val ends = p.top > NO_BAR || p.bottom < 1f - NO_BAR
        return when {
            sides && ends -> false
            ends -> abs(p.top - (1f - p.bottom)) <= EVEN
            sides -> abs(p.left - (1f - p.right)) <= EVEN
            else -> true
        }
    }

    private class Seen(val picture: PictureRect, val atMs: Long, val clean: Boolean)

    private companion object {
        /** Two readings show the same rectangle when every edge is within this (share of the frame). */
        const val EDGE = 0.02f

        /** Bars on opposite sides are equal within this. */
        const val EVEN = 0.02f

        /** A bar thinner than this is no bar (the same limit as [PictureRect.isFull]). */
        const val NO_BAR = 0.012f

        /** A reading at least this sure counts towards the quick rule for plain letterbox and pillarbox. */
        const val CLEAN_CONFIDENCE = 0.5f

        /** So many looks in a row, this close to each other, correct an answer that is off by more than this. */
        const val REFINE_LOOKS = 4
        const val REFINE_AGREE = 0.003f
        const val REFINE_STEP = 0.004f

        const val PLAIN_LOOKS = 3
        const val PLAIN_SPAN_MS = 2_000L
        const val ODD_LOOKS = 5
        const val ODD_SPAN_MS = 6_000L
        const val FULL_LOOKS = 2
        const val FULL_SPAN_MS = 1_000L
        const val BLIND_LOOKS = 3
        const val BLIND_SPAN_MS = 2_000L

        /** After this long with nothing but black, "no bars" no longer counts. */
        const val FULL_DARK_MS = 10_000L

        /** Readings older than this no longer count: the film may have moved on. */
        const val MEMORY_MS = 30_000L
        const val MAX_SEEN = 16
    }
}
