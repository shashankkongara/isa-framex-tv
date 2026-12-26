package com.isa.framextv.core

import kotlin.math.roundToInt

// How good the picture is that an app sends, and whether it is likely to get better. Plain Kotlin.

/** How a film stores its bright and dark parts. [key] is its name between the helper and the app. */
enum class Hdr(val key: String) {
    /** The projector did not say. */
    UNKNOWN("unknown"),

    /** The ordinary kind. */
    SDR("sdr"),

    /** One of the better kinds; which one is not known for sure. */
    HDR("hdr"),
    HDR10_PLUS("hdr10plus"),
    DOLBY_VISION("dolby");

    companion object {
        fun of(key: String?): Hdr = entries.firstOrNull { it.key == key } ?: UNKNOWN
    }
}

/** The film as it reaches the video chip. [fps] is frames per second, 0 when not known. */
data class FilmPicture(
    val width: Int,
    val height: Int,
    val fps: Int = 0,
    val hdr: Hdr = Hdr.UNKNOWN,
    /** For a Dolby Vision film: whether it takes the projector's fast picture path. Null for other films, or when not known. */
    val fastPath: Boolean? = null,
) {

    val size: Size
        get() = Size.entries.first { width >= it.width || height >= it.height }

    /**
     * What a size is called. The width counts, because a wide film is often sent without its bars,
     * with fewer lines. The height counts too, for old films that are narrower than the screen.
     */
    enum class Size(internal val width: Int, internal val height: Int) {
        UHD(3840, 2160),
        QHD(2560, 1440),
        FULL_HD(1920, 1080),
        HD(1280, 720),
        SD(0, 0),
    }
}

/**
 * How many megabits per second the device received over the last half minute. Apps fetch a film in
 * bursts with pauses between them, so anything shorter would jump up and down.
 */
class RateMeter {
    private class Sample(val atMs: Long, val bytes: Long)

    private val samples = ArrayDeque<Sample>()

    /** Takes the device's count of received [bytes]; negative when it keeps none. */
    fun add(nowMs: Long, bytes: Long) {
        val last = samples.lastOrNull()
        // The count starts at nothing again when the network is set up anew.
        if (bytes < 0 || (last != null && (bytes < last.bytes || nowMs < last.atMs))) samples.clear()
        while (samples.isNotEmpty() && nowMs - samples.first().atMs > WINDOW_MS) samples.removeFirst()
        if (bytes >= 0) samples.addLast(Sample(nowMs, bytes))
    }

    fun clear() = samples.clear()

    /** Whole megabits per second, or null while that cannot be told or rounds to nothing. */
    fun mbits(): Int? {
        val first = samples.firstOrNull() ?: return null
        val last = samples.last()
        val ms = last.atMs - first.atMs
        if (ms < LEAST_MS) return null
        return ((last.bytes - first.bytes) * 8.0 / ms / 1_000.0).roundToInt().takeIf { it > 0 }
    }

    private companion object {
        const val WINDOW_MS = 30_000L
        const val LEAST_MS = 10_000L
    }
}

/** What there is to say about the picture of the film that plays. */
data class FilmQuality(val now: FilmPicture, val best: FilmPicture, val verdict: Verdict, val mbits: Int?) {
    enum class Verdict {
        /** Less than 4K, or less than this film has shown, but not for long yet: streams start small and get sharper. */
        CLIMBING,

        /** 4K, which is all the projector can show. */
        AT_BEST,

        /** Less than 4K for a minute, with nothing better coming. */
        STEADY_BELOW_4K,
    }
}

/**
 * Follows the picture of each film: its size now, the best it has shown, and whether more is to be
 * expected. Only time during which the film plays counts. Times are milliseconds on any steady
 * clock, the same one for every call.
 */
class QualityWatch {
    private class Film {
        var best: FilmPicture? = null
        var ranMs = 0L
    }

    /** The films seen lately, the oldest first. */
    private val films = LinkedHashMap<String, Film>()

    /** The film that played last, as given to [film]. */
    var key: String? = null
        private set
    private var film = Film()
    private val rate = RateMeter()

    private var picture: FilmPicture? = null
    private var seenAt = 0L

    /** How long the picture has been below 4K without getting any larger, and its largest size in that time. */
    private var belowMs = 0L
    private var belowTop: FilmPicture? = null

    /** How long the picture has been smaller than the best this film has shown. */
    private var behindMs = 0L

    /** When the last [tick] was during which the film played, or null. */
    private var playedAt: Long? = null

    /** The film that plays now: the app with the title, or with the visit where there is no title. */
    fun film(key: String) {
        if (key == this.key) return
        this.key = key
        film = films.remove(key) ?: Film()
        films[key] = film
        if (films.size > MAX_FILMS) films.remove(films.keys.first())
        gone()
    }

    /** To be called every few seconds. [receivedBytes] is the device's own count, negative when it has none. */
    fun tick(nowMs: Long, playing: Boolean, receivedBytes: Long) {
        if (!playing) {
            playedAt = null
            rate.clear()
            return
        }
        val step = playedAt?.let { (nowMs - it).coerceIn(0L, MAX_STEP_MS) } ?: 0L
        playedAt = nowMs
        film.ranMs += step
        if (picture?.is4K == false) belowMs += step
        if (isBehind()) behindMs += step
        rate.add(nowMs, receivedBytes)
    }

    /** The projector says that the film comes as [seen]. */
    fun saw(nowMs: Long, seen: FilmPicture) {
        picture = seen
        seenAt = nowMs
        val best = film.best
        // At the same size the later word counts: the kind of film is known a moment after its size.
        if (best == null || !best.isLargerThan(seen)) {
            film.best = seen
            behindMs = 0L
        }
        val top = belowTop
        if (seen.is4K) {
            belowMs = 0L
            belowTop = null
        } else if (top == null || seen.isLargerThan(top)) {
            // It has just got sharper, so it may do so again: the minute starts anew. Going back
            // down does not count, or a stream that wavers would never be called steady.
            belowMs = 0L
            belowTop = seen
        }
    }

    /** No film is on the screen any more. The next stream starts small again and gets its time. */
    fun gone() {
        picture = null
        belowMs = 0L
        belowTop = null
        behindMs = 0L
    }

    /** What to tell the viewer, or null while nothing plays or the projector has not said for a while. */
    fun quality(nowMs: Long): FilmQuality? {
        val now = picture ?: return null
        if (playedAt == null || nowMs - seenAt > STALE_MS) return null
        val verdict = when {
            now.is4K -> FilmQuality.Verdict.AT_BEST
            belowMs < SETTLES_MS -> FilmQuality.Verdict.CLIMBING
            // After skipping ahead a stream starts small again. That is not all the app gives.
            isBehind() && behindMs < SETTLES_MS -> FilmQuality.Verdict.CLIMBING
            else -> FilmQuality.Verdict.STEADY_BELOW_4K
        }
        return FilmQuality(now, film.best ?: now, verdict, rate.mbits())
    }

    /** Everything on one line, for testing. */
    fun describe(nowMs: Long): String {
        val q = quality(nowMs)
        fun words(p: FilmPicture?) = p?.let { "${it.width}x${it.height} ${it.fps} fps ${it.hdr.key}" } ?: "-"
        return "now=${words(q?.now)}, best=${words(film.best)}, verdict=${q?.verdict ?: "-"}, ran=${film.ranMs} ms, " +
            "below 4K for ${belowMs} ms, receiving ${rate.mbits() ?: "-"} Mbit/s"
    }

    private fun isBehind(): Boolean = picture?.let { film.best?.isLargerThan(it) } == true

    private val FilmPicture.is4K: Boolean get() = size == FilmPicture.Size.UHD

    private fun FilmPicture.isLargerThan(other: FilmPicture): Boolean =
        width > other.width || (width == other.width && height > other.height)

    companion object {
        /** How long a stream gets to become sharper. */
        const val SETTLES_MS = 60_000L

        /**
         * An answer about the picture counts for this long. After a question that failed the helper
         * asks none for a few seconds, and the line must not come and go because of that.
         */
        const val STALE_MS = 25_000L

        /** The most time one [tick] adds: a longer gap was not spent watching. */
        private const val MAX_STEP_MS = 5_000L
        private const val MAX_FILMS = 30
    }
}

/**
 * What was last said about a film's picture, for the status screen, which is read after the film.
 * It stays while the same film has nothing new to say, and goes when another film is on.
 */
class LastQuality {
    var line: String? = null
        private set
    var note: String? = null
        private set
    private var film: String? = null

    /** [film] is the one that plays, as [QualityWatch.key] has it; [line] is null when nothing can be said now. */
    fun tell(film: String?, line: String?, note: String?) {
        if (line == null && film == this.film) return
        this.film = film
        this.line = line
        this.note = note
    }
}
