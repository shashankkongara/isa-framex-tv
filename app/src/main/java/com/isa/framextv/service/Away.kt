package com.isa.framextv.service

import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.VideoApps
import kotlin.math.abs

/**
 * The viewer has opened a system page on top of an enlarged film: the picture menu, the settings,
 * voice search. The film goes on underneath, or is taken up again right after. Nothing is to change
 * meanwhile: no bars, no growing anew.
 *
 * While this is on, the controller leaves everything as it is. It ends in one of two ways. Either the
 * same film goes on, and the zoom simply stays. Or something else is on (home, another app, another
 * film, no film at all), and then everything starts from the normal picture, as without this.
 *
 * Only for a zoom that enlarges the film alone. The other methods would enlarge the page itself.
 *
 * Pure logic, main thread. Times are milliseconds on any steady clock, the same one for every call.
 */
internal class Away {

    /** What the controller has to do. */
    enum class Verdict {
        /** Leave everything as it is. */
        STAY,

        /** The same film goes on: carry on with the zoom that is on. */
        SAME_FILM,

        /** Something else is on, or nothing: begin again with the normal picture. */
        LEFT,
    }

    private var pkg: String? = null
    private var film: FilmPicture? = null
    private var saidPlaying = false
    private var since = 0L
    private var backAt: Long? = null

    /** Since when something runs that the app's media session does not call its film. */
    private var strangeSince: Long? = null

    val isOn: Boolean get() = pkg != null

    /** The viewer is back in the app, and the film is waited for. */
    val isBack: Boolean get() = backAt != null

    /**
     * Another page is in front of [from]. Begins when [to] is a passing one and [onlyFilmZoomed]: a
     * zoom of the film alone is on. [film] is the picture as last known, and [session] whether the
     * app has a media session, which will then say when the film goes on. Returns true when it began.
     */
    fun begin(from: String?, to: String?, onlyFilmZoomed: Boolean, film: FilmPicture?, session: Boolean, nowMs: Long): Boolean {
        if (isOn || from == null || !onlyFilmZoomed || VideoApps.isPassing(from) || !VideoApps.isPassing(to)) return false
        pkg = from
        this.film = film
        saidPlaying = session
        since = nowMs
        backAt = null
        return true
    }

    /** [front] is in front now. */
    fun onFront(front: String?, nowMs: Long): Verdict = when {
        front == pkg -> {
            if (backAt == null) backAt = nowMs
            Verdict.STAY
        }
        VideoApps.isPassing(front) -> {
            backAt = null
            Verdict.STAY
        }
        else -> end(Verdict.LEFT)
    }

    /**
     * What the helper says about the chip: whether a film [runs] in it, and its [picture] when known.
     * [session] is what the app's media session says now: null when there is none, else whether the
     * film is loaded in it, playing or paused. An app that had one and has none now shows its menu
     * again, and what runs there is a trailer: that gets [STRANGE_MS], for a session that is late. Only means something once the viewer [isBack].
     */
    fun onFilm(runs: Boolean, picture: FilmPicture?, session: Boolean?, nowMs: Long): Verdict {
        if (!isBack || !runs || picture == null) {
            strangeSince = null
            return Verdict.STAY
        }
        if (saidPlaying && session != true) {
            val began = strangeSince ?: nowMs.also { strangeSince = it }
            return if (nowMs - began >= STRANGE_MS) end(Verdict.LEFT) else Verdict.STAY
        }
        return end(if (isSame(picture)) Verdict.SAME_FILM else Verdict.LEFT)
    }

    /** To be asked now and then: neither a page nor a missing film keeps the zoom for ever. */
    fun onTime(nowMs: Long): Verdict {
        val back = backAt
        return when {
            back != null && nowMs - back >= FILM_WITHIN_MS -> end(Verdict.LEFT)
            nowMs - since >= LONGEST_MS -> end(Verdict.LEFT)
            else -> Verdict.STAY
        }
    }

    fun reset() {
        pkg = null
        film = null
        backAt = null
        strangeSince = null
    }

    /**
     * A film that is taken up again begins with a smaller picture, and often as an ordinary one before
     * it turns to HDR. Its shape stays, and its frame rate.
     */
    private fun isSame(now: FilmPicture): Boolean {
        val before = film ?: return true
        val shape = before.width.toFloat() / before.height
        val sameShape = abs(now.width.toFloat() / now.height - shape) / shape <= SAME_SHAPE
        return sameShape && (now.fps == before.fps || now.fps == 0 || before.fps == 0)
    }

    private fun end(verdict: Verdict): Verdict {
        reset()
        return verdict
    }

    companion object {
        /** So soon after the return a film has to run again. */
        const val FILM_WITHIN_MS = 20_000L

        /** So long a film may run before the app's media session says so. */
        const val STRANGE_MS = 1_500L

        /** Nobody changes a setting for longer. */
        const val LONGEST_MS = 600_000L
        private const val SAME_SHAPE = 0.02f
    }
}
