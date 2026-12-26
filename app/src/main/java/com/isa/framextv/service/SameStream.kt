package com.isa.framextv.service

import kotlin.math.abs

/** The video layer at one look: who it is, and the shape of the stream in it (null when not known). */
data class StreamLayer(val identity: String, val aspect: Float?)

/**
 * Tells a film that goes on in a sharper or coarser picture from the next film. The video chip
 * shows the whole film again for both, and without a title nothing else says which it was.
 *
 * A change of quality leaves the film's layer in place and does not interrupt playback. The next
 * film gets a layer of its own, or playback starts anew. So when a stream has begun anew, the layer
 * is looked at once more, and only a layer that is surely still the one the bars were measured on
 * lets the zoom stay. In any doubt the bars are to be checked.
 *
 * Pure logic. Times are milliseconds on any steady clock, the same one for every call.
 */
class SameStream {

    /** The layer at the last look, and the one the bars were measured on. */
    private var seen: StreamLayer? = null
    private var owner: StreamLayer? = null

    /** The bars were measured before the layer was seen: the next one seen is theirs. */
    private var ownerToCome = false

    /** When playback started last, if the bars have not been measured since. */
    private var startedAt = NEVER

    /** When the news came that a stream has begun anew: the first and the last that is not settled yet. */
    private var newsSince = NEVER
    private var newsAt = NEVER

    /** When a look said that it is the same film, if nothing has happened since. */
    private var sameAt = NEVER

    /** No sound is coming out. An app may say that it plays while it loads the next film. */
    private var silent = false

    /** The layer the bars belong to, for finding faults. */
    val known: String? get() = owner?.identity

    /** The next look at the layers is waited for, so it should come soon. */
    val isWaiting: Boolean get() = newsSince != NEVER

    /** Another film or app: forgets everything. */
    fun reset() {
        seen = null
        owner = null
        ownerToCome = false
        startedAt = NEVER
        settle()
    }

    /**
     * The film goes on after an interruption that was looked after elsewhere, maybe in a new layer
     * and a new stream. The next layer seen is its layer.
     */
    fun adopt() {
        owner = null
        ownerToCome = true
        startedAt = NEVER
        silent = false
        settle()
    }

    /** The bars were just measured, on the film that is on now. */
    fun measured() {
        // Should this layer be out of date by now, the next look shows another one, and there is a check.
        owner = seen
        ownerToCome = seen == null
        startedAt = NEVER
        settle()
    }

    /**
     * Playback started or went on at [nowMs]. It may be another film in the same layer. Under a zoom
     * ([zoomed]) its stream makes itself known within moments; when none does, the same film goes
     * on. Returns true when the bars are to be checked right now.
     */
    fun playbackStarted(nowMs: Long, zoomed: Boolean): Boolean {
        if (isWaiting) return doubt()
        startedAt = nowMs
        if (!zoomed) {
            owner = null
            ownerToCome = false
        }
        return false
    }

    /**
     * Sound is coming out ([on]) or not. Its return counts as a start of playback, also where the
     * app said all along that it plays. Returns true when the bars are to be checked right now.
     */
    fun sound(on: Boolean, nowMs: Long, zoomed: Boolean): Boolean {
        val back = on && silent
        silent = !on
        return back && playbackStarted(nowMs, zoomed)
    }

    /**
     * A stream has begun anew, which was learned at [nowMs]. Returns true when the bars are to be
     * checked right now, and false when the next look at the layers will tell.
     */
    fun streamAnew(nowMs: Long, playing: Boolean): Boolean {
        val justStarted = startedAt != NEVER && nowMs - startedAt < START_MS
        if (!playing || silent || justStarted || owner == null) return doubt()
        if (!isWaiting) newsSince = nowMs
        newsAt = nowMs
        return false
    }

    /**
     * The video layer as a look that began at [askedAtMs] showed it, null when that did not show
     * who it is. Returns true when the stream is another film as far as anybody can tell, false
     * when it is surely the same, and null when there is nothing to settle or no telling yet.
     */
    fun onLayer(layer: StreamLayer?, askedAtMs: Long, playing: Boolean): Boolean? {
        seen = layer
        if (ownerToCome && layer != null) {
            owner = layer
            ownerToCome = false
        }
        // The last film's layer may still have been there at the look that said "the same".
        val changedAfterAll = sameAt != NEVER && askedAtMs - sameAt < START_MS && layer != null && !isOwner(layer)
        if (!isWaiting && changedAfterAll) return doubt()
        // A look from before the news may show the last film's layer.
        if (!isWaiting || askedAtMs < newsAt) return null
        if (!playing || silent) return doubt()
        // One look that shows nothing may have come at a bad moment. [isOverdue] ends the wait.
        if (layer == null) return null
        if (!isOwner(layer)) return doubt()
        settle()
        sameAt = askedAtMs
        return false
    }

    /** True once at [nowMs] when no look has settled the news in time. */
    fun isOverdue(nowMs: Long): Boolean = isWaiting && nowMs - newsSince >= LONGEST_WAIT_MS && doubt()

    private fun isOwner(layer: StreamLayer): Boolean {
        val mine = owner ?: return false
        if (layer.identity != mine.identity) return false
        val before = mine.aspect ?: return true
        val now = layer.aspect ?: return true
        // A sharper picture has the same shape. A trailer and its film in one layer often do not.
        return abs(now - before) / before <= SAME_SHAPE
    }

    /** The bars are not known to belong to this stream, until they have been measured again. */
    private fun doubt(): Boolean {
        owner = null
        ownerToCome = false
        settle()
        return true
    }

    private fun settle() {
        newsSince = NEVER
        newsAt = NEVER
        sameAt = NEVER
    }

    companion object {
        private const val NEVER = -1L
        private const val SAME_SHAPE = 0.02f

        /** A stream that begins anew this soon after playback started may be another film, whatever its layer. */
        const val START_MS = 15_000L

        /** So long the zoom may be the wrong one while the layers are not to be seen. */
        const val LONGEST_WAIT_MS = 5_000L
    }
}
