package com.isa.framextv.service

import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.Hdr

/**
 * Says when a Dolby Vision film may be enlarged, so that neither a shade nor a flicker is seen.
 *
 * On the projector's usual picture path an enlarged Dolby Vision film has a shade where its bars were;
 * on its fast path it has none. But on the fast path a coarse film (960 by 540 points, as Disney+
 * begins every film) flickers for as long as it stays coarse (measured). And each change of the path
 * makes the screen dark for a third of a second. So the film is left alone, with its bars, until its
 * stream has settled. Then come, in this order and in one covered moment: the fast path, a steady
 * picture, the zoom. Should the film turn coarse again, or lose the path, the way back is the same.
 * A film that never gets fine keeps its bars.
 *
 * A film that is on the fast path from its first picture (Netflix, see the helper's EarlyPath) is
 * enlarged like any other.
 *
 * Pure logic, main thread. Times are milliseconds on any steady clock.
 */
internal class DolbyGate(
    private val isOn: () -> Boolean,
    /** The viewer wants smooth motion rather than no shade: films belong on the usual path, enlarged or not. */
    private val isSmooth: () -> Boolean = { false },
) {

    /** What is to be done about the film's size now. */
    enum class Step {
        /** Nothing stands in the way: enlarge the film or not, as any other. */
        FREE,

        /** Leave the film at its normal size for now. */
        WAIT,

        /** A change is under way: leave everything as it is. */
        HOLD,

        /** Turn the fast path on and enlarge the film, in one covered moment. */
        ADVANCE,

        /** Take the zoom off, and the fast path if it is on, in one covered moment. */
        RETREAT,
    }

    private var runs = false
    private var film: FilmPicture? = null

    /** Since when a film runs whose kind nobody has told yet. */
    private var unknownSince: Long? = null

    /** Since when the film has the size it has. */
    private var sizeSince = 0L

    /** A change of the path was made from here at this time: what was asked before it may still say otherwise. */
    private var changedAt: Long? = null

    /** The path that change was to bring, until the projector has said whether it did. */
    private var expected: Boolean? = null

    /** The projector keeps the fast path whatever is asked: the viewer chose its mode Game. */
    private var keepsFast = false
    private var changing = false
    private var failures = 0
    private var retryAt = 0L

    /** Whether the film is on the fast picture path, as far as known. */
    val isFast: Boolean get() = film?.fastPath == true

    /** How often the path could not be had, since the app started. */
    var refusals = 0
        private set

    /**
     * What the helper says about the film in the video chip: whether one [runs], and its [picture] when
     * known. Returns true when that is news about the film: its size, its kind or its path.
     */
    fun saw(nowMs: Long, runs: Boolean, picture: FilmPicture?): Boolean {
        if (!runs) {
            val news = this.runs
            reset()
            return news
        }
        val began = !this.runs
        this.runs = true
        if (picture == null) {
            if (film == null && unknownSince == null) unknownSince = nowMs
            return began
        }
        unknownSince = null
        val before = film
        if (before == null || before.width != picture.width || before.height != picture.height) sizeSince = nowMs
        // An answer may have been on its way while the path was changed, and one may not tell the path at all.
        val settled = changedAt?.let { nowMs - it >= TRUST_AGAIN_MS } != false
        val path = if (settled || before == null) picture.fastPath ?: before?.fastPath else before.fastPath
        val now = picture.copy(fastPath = path)
        film = now
        if (settled) {
            changedAt = null
            judge(nowMs, picture.fastPath)
        }
        return began || before == null || before.width != now.width || before.height != now.height ||
            before.hdr != now.hdr || before.fastPath != now.fastPath
    }

    /** The projector says which path the film is on, for the first time after a change that seemed to work. */
    private fun judge(nowMs: Long, fast: Boolean?) {
        val wanted = expected ?: return
        if (fast == null) return
        expected = null
        if (fast == wanted) return
        if (wanted) {
            // The path did not stay. Asked again and again, the loading screen would come again and again.
            failures++
            refusals++
            retryAt = nowMs + RETRY_MS
        } else {
            keepsFast = true
        }
    }

    /**
     * Whether a film runs that this has to look after: a Dolby Vision film, or one whose kind is not
     * known yet. Its size is then worth asking for often, because everything here waits for it.
     */
    val isConcerned: Boolean
        get() = runs && (film?.hdr ?: Hdr.DOLBY_VISION) == Hdr.DOLBY_VISION && (isOn() || isLeaving)

    /** The viewer has just chosen smooth motion, and the film that runs is still on the fast path. */
    private val isLeaving: Boolean
        get() = isSmooth() && runs && film?.hdr == Hdr.DOLBY_VISION &&
            (changing || (film?.fastPath == true && !keepsFast && failures < MAX_FAILURES))

    /**
     * What to do now. [wants] is whether the film is to be enlarged, [zoomed] whether it is, and [calm]
     * whether it has been playing untouched for a while: a change just before a pause, or on a paused
     * film, makes the projector flicker.
     */
    fun step(nowMs: Long, wants: Boolean, zoomed: Boolean, calm: Boolean): Step {
        if (!isOn()) return when {
            !isLeaving -> Step.FREE
            changing -> Step.HOLD
            // The zoom comes back by itself on the usual path. Until it is calm, all stays as it was on the fast one.
            calm && nowMs >= retryAt -> Step.RETREAT
            else -> Step.FREE
        }
        if (changing) return Step.HOLD
        if (!runs) return Step.FREE
        val film = film ?: return when {
            // What kind of film it is comes a moment after its first picture. Not known for too long, it is taken for an ordinary one.
            zoomed || unknownSince?.let { nowMs - it >= UNKNOWN_MS } != false -> Step.FREE
            else -> Step.WAIT
        }
        if (film.hdr != Hdr.DOLBY_VISION) return Step.FREE
        val fast = film.fastPath == true
        val coarse = film.size == FilmPicture.Size.SD
        return when {
            // On the fast path a coarse film flickers. Taking a zoom off is no change of the path, and always allowed.
            coarse -> when {
                // In the mode Game the projector itself keeps the path. Nothing more is to be done about such a film.
                fast && keepsFast -> Step.FREE
                fast -> if (calm) Step.RETREAT else Step.HOLD
                zoomed -> Step.RETREAT
                else -> Step.WAIT
            }
            fast -> Step.FREE
            !wants && !zoomed -> Step.FREE
            failures >= MAX_FAILURES -> if (zoomed) Step.RETREAT else Step.WAIT
            // Enlarged on the usual path, the film shows its shade.
            !isSettled(film, nowMs) || nowMs < retryAt -> if (zoomed) Step.RETREAT else Step.WAIT
            !calm -> if (zoomed) Step.HOLD else Step.WAIT
            else -> Step.ADVANCE
        }
    }

    /** A change that [step] asked for has begun. */
    fun began() {
        changing = true
    }

    /** That change is over. [fast] is the path the film is on now, and [ok] whether that is the one that was wanted. */
    fun ended(nowMs: Long, fast: Boolean, ok: Boolean) {
        changing = false
        changedAt = nowMs
        film = film?.copy(fastPath = fast)
        expected = if (ok) fast else null
        if (ok) {
            if (!fast) failures = 0
        } else {
            failures++
            refusals++
            retryAt = nowMs + RETRY_MS
        }
    }

    /**
     * A change that had begun was given up before anything was asked of the projector: the viewer
     * pressed a button, or the film stopped. No fault of the projector, so it does not count as one.
     */
    fun cancelled(nowMs: Long) {
        changing = false
        retryAt = nowMs + AGAIN_MS
    }

    /** A setting was changed, or the viewer asked: worth trying again. */
    fun tryAgain() {
        failures = 0
        retryAt = 0L
    }

    fun describe(): String = "on=${isOn()}, film=${film?.let { "${it.width}x${it.height} ${it.hdr.key} fast=${it.fastPath}" } ?: if (runs) "unknown" else "none"}, " +
        "changing=$changing, failures=$failures, refused=$refusals"

    /**
     * A stream gets finer in steps over its first half minute, and with each step the projector shows the
     * film whole again. So the last step is waited for: full sharpness, or a while without another step.
     * Full sharpness counts a moment after it has come.
     */
    private fun isSettled(film: FilmPicture, nowMs: Long): Boolean =
        nowMs - sizeSince >= if (film.size == FilmPicture.Size.UHD) STEP_REST_MS else QUIET_MS

    private fun reset() {
        runs = false
        film = null
        unknownSince = null
        changedAt = null
        expected = null
        keepsFast = false
        changing = false
        failures = 0
        retryAt = 0L
    }

    companion object {
        /** The step from 2560 by 1440 to full sharpness came 6 to 9 s after the one before it (measured in Disney+). */
        const val QUIET_MS = 11_000L

        /**
         * Right after a step the projector's service is busy with it, and answers slowly for a second or so (measured: an
         * order given 1.1 s after a step took 0.6 s, one given 4 s after it 0.15 s). The change waits that out.
         */
        const val STEP_REST_MS = 2_000L

        /** This long a film may run without its kind being known before it is enlarged all the same. */
        const val UNKNOWN_MS = 10_000L

        /** An answer about the path counts again this long after a change of it. */
        const val TRUST_AGAIN_MS = 4_000L

        /** After a refusal the next try waits this long, and after so many in a row the film keeps its bars. */
        const val RETRY_MS = 15_000L
        const val MAX_FAILURES = 3

        /** After a change that was given up the next try waits this long. */
        const val AGAIN_MS = 3_000L
    }
}
