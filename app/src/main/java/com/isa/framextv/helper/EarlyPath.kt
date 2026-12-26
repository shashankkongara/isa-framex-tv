package com.isa.framextv.helper

/**
 * Turns the fast picture path on in the first moments of each stream of a Dolby Vision film, before
 * anything is enlarged. The change makes the screen blink. Here the blink falls together with the
 * projector's own start of the stream, and no shade is seen.
 *
 * A film can have several streams: Disney+ begins small and sharpens three or four times in the first
 * minute, and each time the projector starts anew and forgets the path (measured). It also sets its
 * picture up several times in the first second or so and may take the path away again. So the path
 * is asked for again for a short while.
 *
 * A new stream means that the film is running, so this is safe: a change on a paused film would make
 * the picture flicker. Any other loss of the path is the app's business, which knows about pauses.
 *
 * Lives in the helper because the app asks about the film only every few seconds. Not thread-safe:
 * [look] is for one thread; [watching] may be set from any.
 */
internal class EarlyPath(
    /** Something that is different for each stream of a Dolby Vision film, or null while none runs. */
    private val stream: () -> Int?,
    private val isFast: () -> Boolean,
    private val turnOn: () -> Unit,
    /** Leaves out the film's outermost hair, or no longer. See [VideoZoom.brim]. */
    private val brim: (Boolean) -> Unit,
    private val nowMs: () -> Long,
) {
    /** The app wants it, and a video app is in front. */
    @Volatile
    var watching = false

    /** The stream that runs, and when it was first seen. */
    private var known: Int? = null
    private var since = 0L
    private var tries = 0
    private var brimmed = false

    /** Something was seen before the stream that runs, so that one was seen from its beginning. Another may be paused. */
    private var armed = false

    /** One look. To be called every [PACE_MS]. Never throws. */
    fun look() {
        try {
            if (!watching) {
                known = null
                armed = false
                unbrim()
                return
            }
            val now = nowMs()
            val runs = stream()
            if (runs == null) {
                known = null
                armed = true
                unbrim()
                return
            }
            if (runs != known) {
                if (known != null) armed = true
                known = runs
                since = now
                tries = 0
            }
            if (!armed || now - since > OPENING_MS) return
            // First the hair, then the path: the other way round the screen would blink twice.
            brimmed = true
            brim(true)
            if (tries < MAX_TRIES && !isFast()) {
                tries++
                turnOn()
            }
        } catch (t: Throwable) {
            // The film may just have ended, or the service is busy with it. The next look tells.
        }
    }

    private fun unbrim() {
        if (!brimmed) return
        brimmed = false
        brim(false)
    }

    companion object {
        const val PACE_MS = 200L

        /** How long after its first picture a stream counts as just begun. */
        const val OPENING_MS = 4_000L
        const val MAX_TRIES = 6
    }
}
