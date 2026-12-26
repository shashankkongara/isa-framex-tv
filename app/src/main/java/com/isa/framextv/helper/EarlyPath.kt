package com.isa.framextv.helper

/**
 * Turns the fast picture path on in the first moments of a Dolby Vision film, before anything is
 * enlarged, and gives it back when the film ends. The change makes the screen dark for a moment.
 * Here that falls together with the projector's own start of the film, and no shade is seen. After
 * that the path is held (see [FastPath]), so nothing changes any more while the film runs.
 *
 * A change on a paused film would make the picture flicker. So only a stream seen from its beginning
 * is touched: then the film is running. Should the path be lost later all the same, that is the
 * app's business, which knows about pauses.
 *
 * Lives in the helper because the app asks about the film only every few seconds. Not thread-safe:
 * [look] is for one thread; [watching] may be set from any.
 */
internal class EarlyPath(
    /** Something that is different for each stream of a Dolby Vision film, or null while none runs. */
    private val stream: () -> Int?,
    private val isFast: () -> Boolean,
    private val turnOn: () -> Unit,
    /** Whether the choice of the path is taken from the projector now, by [prepare] or on the app's order. */
    private val isHeld: () -> Boolean,
    /** Takes the choice of the path from the projector, before a film begins. May throw, and is then called again. */
    private val prepare: () -> Unit,
    /** Gives the path back to the projector. May throw, and is then called again. */
    private val release: () -> Unit,
    /** Leaves out the film's outermost hair, or no longer. See [VideoZoom.brim]. */
    private val brim: (Boolean) -> Unit,
    /**
     * The film is opening, and its picture will go dark once more: true from its first moment until
     * that is over. The app draws a curtain meanwhile, so that the picture appears only once.
     */
    private val opening: (Boolean) -> Unit,
    private val nowMs: () -> Long,
) {
    /**
     * The app wants it, and a video app is in front. When that ends, the film that runs keeps the
     * path: the viewer may only have opened the projector's picture menu on top of it.
     */
    @Volatile
    var watching = false

    /** The stream that runs, and when it was first seen. */
    private var known: Int? = null
    private var since = 0L
    private var tries = 0

    /** The app was told that the film is opening, and since when the path is on. */
    private var veiled = false
    private var fastSince: Long? = null

    /** Since when no film runs, or null while one does. */
    private var goneAt: Long? = null

    /** A Dolby Vision film has run since the path was last given back. Its end has to be seen to, also while the app stays in front. */
    private var filmSeen = false

    /** Something was seen before the stream that runs, so that one was seen from its beginning. Another may be paused. */
    private var armed = false

    /** One look. To be called every [paceMs]. Never throws. */
    fun look() {
        try {
            if (!watching && !isHeld()) {
                known = null
                armed = false
                return
            }
            val now = nowMs()
            val runs = stream()
            unveilWhenDone(now, runs != null)
            if (runs == null) {
                known = null
                armed = watching
                val gone = goneAt ?: now.also { goneAt = it }
                // Between two streams of one film there may be nothing for a moment.
                if (isHeld() && (filmSeen || !watching) && now - gone >= END_MS) {
                    brim(false)
                    release()
                    filmSeen = false
                }
                if (watching && !isHeld()) prepare()
                return
            }
            goneAt = null
            filmSeen = true
            if (!watching) return
            if (runs != known) {
                if (known != null) armed = true
                known = runs
                since = now
                tries = 0
            }
            if (!armed || now - since > OPENING_MS) return
            if (!veiled && tries == 0 && !isFast()) {
                veiled = true
                fastSince = null
                opening(true)
            }
            // First the hair, then the path: the other way round the screen would go dark twice.
            brim(true)
            if (tries < MAX_TRIES && !isFast()) {
                tries++
                turnOn()
            }
        } catch (t: Throwable) {
            // The film may just have ended, or the service is busy with it. The next look tells.
        }
    }

    /** Says that the film has opened, a moment after the path is on, or when it is not to be had. */
    private fun unveilWhenDone(now: Long, runs: Boolean) {
        if (!veiled) return
        if (runs && fastSince == null && isFast()) fastSince = now
        val settled = fastSince?.let { now - it >= DARK_MS } == true
        if (runs && !settled && now - since < VEIL_MS) return
        veiled = false
        opening(false)
    }

    /** How long to wait before the next [look]: closely while a film opens, and while one is waited for. */
    fun paceMs(): Long {
        val opens = known != null && nowMs() - since <= OPENING_MS
        return if (opens || (watching && known == null)) OPENING_PACE_MS else PACE_MS
    }

    companion object {
        const val PACE_MS = 200L
        const val OPENING_PACE_MS = 60L

        /** How long after its first picture a stream counts as just begun. */
        const val OPENING_MS = 4_000L
        const val MAX_TRIES = 20

        /** The dark moment after the path was turned on ends after 0.6 s (measured). */
        const val DARK_MS = 700L

        /** The curtain never stays longer than this. */
        const val VEIL_MS = 2_500L

        /** This long without a film is the end of it. */
        const val END_MS = 1_500L
    }
}
