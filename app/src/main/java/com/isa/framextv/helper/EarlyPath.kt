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
 * Best of all is the moment between the film's layer and its first picture: a path that is on by then
 * costs no dark moment at all. Asking the service what runs is too slow for that, so the projector's
 * log says when ([note]). While a film starts the service is busy, sometimes for a second. Then the
 * picture would come, go dark and come again, and only then the curtain closes: the projector's own
 * dark start just lasts a little longer.
 *
 * Lives in the helper because the app asks about the film only every few seconds. Not thread-safe:
 * [look] is for one thread; [watching] may be set from any.
 */
internal class EarlyPath(
    /** Something that is different for each stream of a Dolby Vision film, or null while none runs. */
    private val stream: () -> Int?,
    private val isFast: () -> Boolean,
    private val turnOn: () -> Unit,
    /** Asks for the path before the film's kind is known, see [FastPath.catchStart]. Returns whether it was taken. */
    private val catchStart: () -> Boolean,
    /** Whether the choice of the path is taken from the projector now, by [prepare] or on the app's order. */
    private val isHeld: () -> Boolean,
    /** Takes the choice of the path from the projector, before a film begins. May throw, and is then called again. */
    private val prepare: () -> Unit,
    /** Gives the path back to the projector. May throw, and is then called again. */
    private val release: () -> Unit,
    /** Leaves out the film's outermost hair, or no longer, maybe ahead of its first picture. See [VideoZoom.brim]. */
    private val brim: (on: Boolean, ahead: Boolean) -> Boolean,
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

    /** A decoder for Dolby Vision was made at this time, and its layer has not come yet. */
    @Volatile
    private var decoderAt = NEVER

    /** The layer of such a film came at this time, and nothing was done about it yet. */
    @Volatile
    private var layerAt = NEVER

    /** Since when the start of a film is being caught, whether the path is on by now, and since when. */
    @Volatile
    private var catching = NEVER

    @Volatile
    private var takenAt = NEVER
    private var haired = false

    /** The film that runs, or is about to, got its path that way. */
    private var caught = false

    /** The curtain is closed for a start that is caught too late. Guarded by this object. */
    private var covered = false

    /** The film's picture is on, since this time, or NEVER while the projector keeps it dark. */
    @Volatile
    private var pictureAt = NEVER

    /** What the projector's log just said. From any thread. Returns true when a [look] should follow at once. */
    fun note(note: StreamNote): Boolean {
        val now = nowMs()
        when (note) {
            StreamNote.DOLBY_DECODER -> decoderAt = now
            StreamNote.LAYER -> {
                val dolby = decoderAt != NEVER && now - decoderAt < LAYER_WITHIN_MS
                decoderAt = NEVER
                pictureAt = NEVER
                if (!dolby || !watching) return false
                takenAt = NEVER
                catching = now
                layerAt = now
                return true
            }
            StreamNote.DARK -> pictureAt = NEVER
            StreamNote.PICTURE -> pictureAt = now
        }
        return false
    }

    /**
     * To be called [LATE_MS] after a layer, from another thread than [look], which may be waiting for the
     * service: closes the curtain when the path will not be on before the first picture.
     */
    @Synchronized
    fun coverWhenLate() {
        if (covered || catching == NEVER || takenAt != NEVER) return
        covered = true
        opening(true)
    }

    /** The start of a film, from its layer on. Returns true while there is nothing else to look after. */
    private fun catchOne(now: Long): Boolean {
        if (layerAt != NEVER) {
            layerAt = NEVER
            haired = false
            caught = false
            known = null
        }
        val since = catching
        if (since == NEVER) return decoderAt != NEVER && now - decoderAt < LAYER_WITHIN_MS
        if (takenAt == NEVER && catchStart()) {
            takenAt = nowMs()
            caught = true
            goneAt = null
        }
        // After the path this time: every moment counts for it, and both fall into the same dark moment.
        if (takenAt != NEVER && !haired) haired = brim(true, true)
        val late = nowMs() - since > CATCH_MS
        if (layerAt == NEVER && ((takenAt != NEVER && haired && !isCovered) || late)) catching = NEVER
        return true
    }

    private val isCovered: Boolean @Synchronized get() = covered

    /** Opens the curtain once the film's picture has come to stay, or when it has been closed for too long. */
    @Synchronized
    private fun uncover(now: Long) {
        if (!covered) return
        val picture = pictureAt
        val taken = takenAt
        val steady = taken != NEVER && picture != NEVER && now - maxOf(picture, taken) >= STEADY_MS
        if (!steady && catching != NEVER && now - catching <= CATCH_MS) return
        covered = false
        opening(false)
    }

    /** One look. To be called every [paceMs]. Never throws. */
    fun look() {
        try {
            uncover(nowMs())
            if (watching && catchOne(nowMs())) return
            if (!watching && !isHeld()) {
                known = null
                armed = false
                return
            }
            val now = nowMs()
            val runs = stream()
            unveilWhenDone(now, runs != null)
            if (runs == null) {
                // The path is on, but the film's kind is told only seconds later (Netflix).
                if (caught && !filmSeen && now - takenAt < FILM_WITHIN_MS) return
                known = null
                armed = watching
                val gone = goneAt ?: now.also { goneAt = it }
                // Between two streams of one film there may be nothing for a moment.
                if (isHeld() && (filmSeen || caught || !watching) && now - gone >= END_MS) {
                    brim(false, false)
                    release()
                    filmSeen = false
                    caught = false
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
            if (caught) {
                // Should the chip have forgotten it. Costs nothing while it is there.
                if (now - since <= OPENING_MS) brim(true, false)
                return
            }
            if (!armed || now - since > OPENING_MS) return
            if (!veiled && tries == 0 && !isFast()) {
                veiled = true
                fastSince = null
                opening(true)
            }
            // First the hair, then the path: the other way round the screen would go dark twice.
            brim(true, false)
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
        if (catching != NEVER) return CATCH_PACE_MS
        val opens = known != null && nowMs() - since <= OPENING_MS
        return if (opens || (watching && known == null)) OPENING_PACE_MS else PACE_MS
    }

    companion object {
        private const val NEVER = -1L

        /** Between two attempts to catch the start of a film, and for how long that is tried. */
        const val CATCH_PACE_MS = 5L
        const val CATCH_MS = 2_500L

        /** The layer of a film comes so soon after its decoder, and its kind is known so soon after that. */
        const val LAYER_WITHIN_MS = 8_000L
        const val FILM_WITHIN_MS = 15_000L

        /** A path that is not on this long after the layer may miss the first picture. The curtain needs a moment, too. */
        const val LATE_MS = 130L

        /** A picture that stays this long goes dark no more (the switch follows within 0.07 s, measured). */
        const val STEADY_MS = 110L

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
