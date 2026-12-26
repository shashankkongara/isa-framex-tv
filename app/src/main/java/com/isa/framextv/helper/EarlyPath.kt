package com.isa.framextv.helper

/**
 * Looks after the projector's fast picture path around a Dolby Vision film: takes the choice of the
 * path from the projector while a video app is in front ([FastPath.prepare]), turns the path on at the
 * start of a film where that costs nothing, and gives everything back when the film ends.
 *
 * The path may only be on while the film's picture is fine. On it the projector shows a Dolby Vision
 * film of 960 by 540 points with two brightnesses in turn, picture by picture, for as long as the
 * stream stays that coarse (measured: seen as flicker for the first 10 to 20 seconds of a film in
 * Disney+, and the same in the projector's own mode Game). From 1280 by 720 it is steady. So:
 *
 *  - A film that goes straight to the picture chip (Netflix) has its layer one or two seconds before
 *    its first picture, and is sharp from the start. Its path is asked for right after the layer
 *    ([FastPath.catchStart]): the film is then set up on the path at once, without one dark moment.
 *  - A film that is an ordinary layer ([StreamNote.ORDINARY], Disney+) begins coarse, and its first
 *    picture follows the layer within half a second. It is left alone here. The app turns the path on
 *    later, when the stream has got fine, in the same moment in which it enlarges the film.
 *  - So is any film that is announced with a coarse picture ([StreamNote.COARSE]), whatever its layer.
 *    Should that only be said after the path was asked for, and before the first picture, the path is
 *    taken back at once, in the dark.
 *
 * Nothing is ever changed here in a film that runs: that makes the screen dark for a moment, and on a
 * paused film it makes the picture flicker. What the projector's log says ([note]) comes sooner than
 * its service's answers, and tells which path a film was really set up on.
 *
 * Lives in the helper because the app asks about the film only every few seconds. Not thread-safe:
 * [look] is for one thread; [note], [coverWhenLate] and [watching] may be used from any.
 */
internal class EarlyPath(
    /** Something that is different for each stream of a Dolby Vision film, or null while none runs. */
    private val stream: () -> Int?,
    /** Asks for the path before the film's kind is known, see [FastPath.catchStart]. Returns whether it was taken. */
    private val catchStart: () -> Boolean,
    /** Takes that back, see [FastPath.dropStart]. */
    private val dropStart: () -> Unit,
    /** Whether the choice of the path is taken from the projector now, by [prepare] or on the app's order. */
    private val isHeld: () -> Boolean,
    /** Takes the choice of the path from the projector, before a film begins. May throw, and is then called again. */
    private val prepare: () -> Unit,
    /** Gives the path back to the projector. May throw, and is then called again. */
    private val release: () -> Unit,
    /** Leaves out the film's outermost hair, or no longer, maybe ahead of its first picture. See [VideoZoom.brim]. */
    private val brim: (on: Boolean, ahead: Boolean) -> Boolean,
    /**
     * The film is opening, and its picture will go dark once more: true from then until that is over.
     * The app draws a loading screen meanwhile, so that the picture appears only once.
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

    /** Since when no film runs, or null while one does. */
    private var goneAt: Long? = null

    /** A Dolby Vision film has run since the path was last given back. Its end has to be seen to, also while the app stays in front. */
    private var filmSeen = false

    /** A decoder for Dolby Vision was made at this time, and its layer has not come yet. */
    @Volatile
    private var decoderAt = NEVER

    /** The layer of such a film came at this time, and nothing was done about it yet. */
    @Volatile
    private var layerAt = NEVER

    /** That layer is an ordinary one, see [StreamNote.ORDINARY]. */
    @Volatile
    private var ordinary = false

    /** The film that comes next goes straight to the chip, see [StreamNote.DIRECT]. */
    @Volatile
    private var direct = false

    /** The film that is there, or about to be, was announced with a coarse picture, see [StreamNote.COARSE]. */
    @Volatile
    private var coarse = false

    /** The film has shown a picture since its layer came. */
    @Volatile
    private var shown = false

    /** The path was asked for a film that turned out coarse before its first picture: it is to be taken back. */
    @Volatile
    private var backOut = false

    /** Since when the start of a film is being caught, whether the path is on by now, and since when. */
    @Volatile
    private var catching = NEVER

    @Volatile
    private var takenAt = NEVER
    private var haired = false

    /** The film that runs, or is about to, got its path that way. */
    private var caught = false

    /** The projector took the order for the path, and set the film up on the usual one all the same. */
    @Volatile
    private var missed = false

    /** The loading screen is up for a start that is caught too late. Guarded by this object. */
    private var covered = false

    /** The film's picture is on, since this time, or NEVER while the projector keeps it dark. */
    @Volatile
    private var pictureAt = NEVER

    /** What the projector's log just said. From any thread. Returns true when a [look] should follow at once. */
    fun note(note: StreamNote): Boolean {
        val now = nowMs()
        when (note) {
            StreamNote.DOLBY_DECODER -> {
                decoderAt = now
                direct = false
                // What was said of the stream before, a preview maybe, is not about this film.
                coarse = false
            }
            StreamNote.DIRECT -> direct = true
            StreamNote.LAYER -> {
                val dolby = decoderAt != NEVER && now - decoderAt < LAYER_WITHIN_MS
                decoderAt = NEVER
                pictureAt = NEVER
                shown = false
                backOut = false
                missed = false
                if (!dolby || !watching) return false
                takenAt = NEVER
                // Lines of the log get lost when the projector writes many at once (seen). Only a film that is
                // known to go straight to the chip is touched: in doubt it is left alone, which is always right.
                ordinary = !direct
                direct = false
                catching = now
                layerAt = now
                return true
            }
            StreamNote.ORDINARY -> if (catching != NEVER && takenAt == NEVER) ordinary = true
            StreamNote.DARK -> pictureAt = NEVER
            StreamNote.PICTURE -> {
                pictureAt = now
                shown = true
            }
            // The order was sent too soon or too late for this film: it runs on the usual path, whatever the service says.
            StreamNote.USUAL -> if (takenAt != NEVER) missed = true
            StreamNote.FAST -> Unit
            StreamNote.COARSE -> {
                coarse = true
                // On the fast path it would flicker. Nothing of it was shown yet: taken back in the dark, nobody sees it.
                if (takenAt != NEVER && !shown) {
                    backOut = true
                    return true
                }
            }
            StreamNote.FINE, StreamNote.GONE -> coarse = false
        }
        return false
    }

    /**
     * To be called [LATE_MS] after a layer, from another thread than [look], which may be waiting for the
     * service: puts the loading screen up when the path will not be on before the first picture.
     */
    @Synchronized
    fun coverWhenLate() {
        if (covered || ordinary || coarse || catching == NEVER || takenAt != NEVER) return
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
        // An ordinary layer says so right after it is there, and the service needs a moment to know the new film.
        if (now - since < HOLD_OFF_MS) return true
        if (ordinary || coarse) {
            catching = NEVER
            return true
        }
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

    /** Takes the loading screen down once the film's picture has come to stay, or when it has been up for too long. */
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
            if (missed) {
                missed = false
                // Nothing more is tried in this film from here: the app asks for the path when it enlarges the film.
                caught = false
                takenAt = NEVER
                catching = NEVER
            }
            if (backOut) {
                backOut = false
                caught = false
                takenAt = NEVER
                catching = NEVER
                haired = false
                // Only while nothing is shown: later it would be a dark moment in the film, which is left to the app to cover.
                if (!shown) dropStart()
            }
            uncover(nowMs())
            if (watching && catchOne(nowMs())) return
            if (!watching && !isHeld()) {
                known = null
                return
            }
            val now = nowMs()
            val runs = stream()
            if (runs == null) {
                // The path is on, but the film's kind is told only seconds later (Netflix).
                if (caught && !filmSeen && now - takenAt < FILM_WITHIN_MS) return
                known = null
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
                known = runs
                since = now
            }
            // Should the chip have forgotten the hair. Costs nothing while it is there.
            if (caught && now - since <= OPENING_MS) brim(true, false)
        } catch (t: Throwable) {
            // The film may just have ended, or the service is busy with it. The next look tells.
        }
    }

    /** How long to wait before the next [look]: closely while the start of a film is caught. */
    fun paceMs(): Long = if (catching != NEVER) CATCH_PACE_MS else PACE_MS

    companion object {
        private const val NEVER = -1L

        /** Between two attempts to catch the start of a film, and for how long that is tried. */
        const val CATCH_PACE_MS = 5L
        const val CATCH_MS = 2_500L

        /**
         * Nothing is ordered this long after a layer. An ordinary layer says so within a thousandth of a second, and
         * an order within the first few goes to the film before (measured: 7 ms was too soon, 12 ms was not).
         */
        const val HOLD_OFF_MS = 30L

        /** The layer of a film comes so soon after its decoder, and its kind is known so soon after that. */
        const val LAYER_WITHIN_MS = 8_000L
        const val FILM_WITHIN_MS = 15_000L

        /** A path that is not on this long after the layer may miss the first picture. The loading screen needs a moment, too. */
        const val LATE_MS = 130L

        /** A picture that stays this long goes dark no more (the switch follows within 0.07 s, measured). */
        const val STEADY_MS = 110L

        const val PACE_MS = 200L

        /** How long after its first picture a stream counts as just begun. */
        const val OPENING_MS = 4_000L

        /** This long without a film is the end of it. */
        const val END_MS = 1_500L
    }
}
