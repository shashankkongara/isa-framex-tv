package com.isa.framextv.helper

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Changes the picture path of a Dolby Vision film that runs, and with it the film's size, so that the
 * screen goes dark once, and the film is never enlarged on the usual path, where it has a shade.
 *
 * Turning the path on makes the projector set the film up anew: dark 0.03 to 0.1 s after the order, on
 * the new path 0.1 s later, shown again 0.3 s after that (measured). The order itself can take longer
 * than all of that to return, when the maker's service is busy, as it is after a stream got finer. So
 * the film is enlarged from another thread, the moment the projector's log says that it is on the
 * fast path ([note]). A region set in the dark is there when the picture comes back. Set after it, it
 * costs a second dark moment (measured: 0.46 s).
 *
 * [change] returns only when the picture is back to stay, so that whoever covers the change knows
 * when to stop.
 */
internal class PathSwitch(
    /** Turns the path on or off, and returns when the projector has done so. Throws when it has not. See [FastPath.turn]. */
    private val turn: (Boolean) -> Unit,
    /** Shows the film enlarged, at once. Returns null, or why it could not. */
    private val enlarge: (Projector.Zoom) -> String?,
    /** Shows the film at its normal size, at once. */
    private val shrink: () -> Unit,
    /** Leaves out the film's outermost hair from now on, or no longer. See [VideoZoom.brim]. */
    private val brim: (Boolean) -> Unit,
    /** For how long the film's picture has been shown without a break, or null while the projector keeps it dark. */
    private val shownFor: () -> Long?,
    /** Whether the projector's log is followed, so that [shownFor] and [note] tell anything. */
    private val isFollowed: () -> Boolean,
    /** Whether the film has ended: then no picture comes back. */
    private val isGone: () -> Boolean,
    private val nowMs: () -> Long,
    private val nap: (Long) -> Unit = { Thread.sleep(it) },
    /** Runs something on another thread. */
    private val aside: (() -> Unit) -> Unit = { Thread(it, "framex-switch").apply { isDaemon = true }.start() },
) {
    private class Waiting(
        /** Null for a film that is to keep its size for now: it only loses its outermost hair. */
        val zoom: Projector.Zoom?,
    ) {
        val done = CountDownLatch(1)
    }

    /** The zoom that waits for the fast path. Whoever takes it out of here shows it. */
    private val waiting = AtomicReference<Waiting?>(null)

    /** What the projector's log just said. From the thread that reads it; returns at once. */
    fun note(note: StreamNote) {
        if (note != StreamNote.FAST) return
        val mine = waiting.getAndSet(null) ?: return
        aside {
            try {
                if (mine.zoom == null) brim(true) else enlarge(mine.zoom)?.let { HelperLog.w("the film was not enlarged with its picture path: $it") }
            } catch (t: Throwable) {
                HelperLog.w("the film was not enlarged with its picture path: $t")
            } finally {
                mine.done.countDown()
            }
        }
    }

    /**
     * Turns the path on ([fast]) or off, and returns when the film's picture is back to stay. With
     * [zoom] the film is enlarged on the way, once the path is on. Throws when the path was not to be
     * had: the film is then at its normal size.
     */
    @Synchronized
    fun change(fast: Boolean, zoom: Projector.Zoom?) {
        // The hair, too, has to go in the dark: after it that would be a dark moment of its own.
        val mine = if (fast) Waiting(zoom?.takeUnless { it.isIdentity }) else null
        waiting.set(mine)
        try {
            turn(fast)
        } catch (t: Throwable) {
            // Enlarged all the same, by a word of the log that the order did not wait for: not on the usual path.
            if (mine?.zoom != null && waiting.getAndSet(null) == null) {
                mine.done.await(ENLARGE_LIMIT_MS, TimeUnit.MILLISECONDS)
                runCatching { shrink() }
            }
            throw t
        }
        if (mine != null) {
            if (waiting.getAndSet(null) != null) {
                // The log did not say so in time, or the path was on already.
                mine.zoom?.let { runCatching { enlarge(it) } }
            } else {
                mine.done.await(ENLARGE_LIMIT_MS, TimeUnit.MILLISECONDS)
            }
        }
        runCatching { brim(fast) }
        awaitPicture()
    }

    /** Waits until the picture has been shown for [STEADY_MS] without a break, as far as the log tells. */
    private fun awaitPicture() {
        if (!isFollowed()) {
            nap(BLIND_MS)
            return
        }
        val end = nowMs() + PICTURE_LIMIT_MS
        // A dark moment that the last order brings has begun by now.
        nap(BEGIN_MS)
        while (nowMs() < end && !isGone()) {
            val shown = shownFor()
            if (shown != null && shown >= STEADY_MS) return
            nap(PACE_MS)
        }
    }

    companion object {
        /** The chip takes a region in a few thousandths of a second; busy, in a few tenths. */
        const val ENLARGE_LIMIT_MS = 1_500L

        /** A dark moment begins this soon after the order that brings it (measured: 0.03 to 0.1 s). */
        const val BEGIN_MS = 120L

        /** A picture that has stayed this long goes dark no more (a second dark moment followed the first within 0.08 s, measured). */
        const val STEADY_MS = 150L
        const val PACE_MS = 20L

        /** The longest wait for the picture, and the wait when the log is not followed (a change takes 0.3 to 0.5 s). */
        const val PICTURE_LIMIT_MS = 2_500L
        const val BLIND_MS = 600L
    }
}
