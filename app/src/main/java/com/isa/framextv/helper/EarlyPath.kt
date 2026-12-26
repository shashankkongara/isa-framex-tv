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
    /** Takes the choice of the path from the projector, before a film begins. May throw, and is then called again. */
    private val prepare: () -> Unit,
    /** Gives the path back to the projector. May throw, and is then called again. */
    private val release: () -> Unit,
    /** Leaves out the film's outermost hair, or no longer. See [VideoZoom.brim]. */
    private val brim: (Boolean) -> Unit,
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

    /** Since when no film runs, or null while one does. */
    private var goneAt: Long? = null

    /** The path was taken from the projector, so it has to be given back. */
    private var touched = false

    /** A Dolby Vision film was touched. Its end has to be seen to, also while the app stays in front. */
    private var opened = false

    /** Something was seen before the stream that runs, so that one was seen from its beginning. Another may be paused. */
    private var armed = false

    /** One look. To be called every [paceMs]. Never throws. */
    fun look() {
        try {
            if (!watching && !touched) {
                known = null
                armed = false
                return
            }
            val now = nowMs()
            val runs = stream()
            if (runs == null) {
                known = null
                armed = watching
                val gone = goneAt ?: now.also { goneAt = it }
                // Between two streams of one film there may be nothing for a moment.
                if (touched && (opened || !watching) && now - gone >= END_MS) {
                    brim(false)
                    release()
                    touched = false
                    opened = false
                }
                if (watching && !touched) {
                    prepare()
                    touched = true
                }
                return
            }
            goneAt = null
            if (!watching) return
            if (runs != known) {
                if (known != null) armed = true
                known = runs
                since = now
                tries = 0
            }
            if (!armed || now - since > OPENING_MS) return
            // First the hair, then the path: the other way round the screen would go dark twice.
            touched = true
            opened = true
            brim(true)
            if (tries < MAX_TRIES && !isFast()) {
                tries++
                turnOn()
            }
        } catch (t: Throwable) {
            // The film may just have ended, or the service is busy with it. The next look tells.
        }
    }

    /** How long to wait before the next [look]: closely while a film opens. */
    fun paceMs(): Long = if (known != null && nowMs() - since <= OPENING_MS) OPENING_PACE_MS else PACE_MS

    companion object {
        const val PACE_MS = 200L
        const val OPENING_PACE_MS = 60L

        /** How long after its first picture a stream counts as just begun. */
        const val OPENING_MS = 4_000L
        const val MAX_TRIES = 20

        /** This long without a film is the end of it. */
        const val END_MS = 1_500L
    }
}
