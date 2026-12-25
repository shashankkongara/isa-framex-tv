package com.isa.framextv.service

import com.isa.framextv.core.FrameReading
import com.isa.framextv.core.Titles

/**
 * Says when to tell the viewer how to open the panel: a film is running, its bars cannot be seen,
 * and nobody has done anything about it. Once for each film, and only until the viewer has shown
 * that they know the way, so that it helps the first time and never nags.
 *
 * Pure logic. All times are from one clock, which must also run while the device sleeps.
 */
class ZoomHint {

    /** The app the visit is to. System screens on top of it do not end the visit. */
    private var pkg: String? = null

    /** A system screen is in front. */
    private var passing = false

    /** The viewer has opened the panel or picked something during this visit. */
    private var known = false

    /** The films it was shown for during this visit. [UNTITLED] stands for one without a title. */
    private val shownFor = HashSet<String>()

    /** The last look at the screen showed the film and nothing else. */
    private var clear = false

    /** Since when a film has been running unseen with no button pressed, or [NOT_YET]. */
    private var sinceMs = NOT_YET

    /** When something was last on during this visit, or [NOT_YET]. */
    private var lastOnMs = NOT_YET

    /** Another app is in front. [passingThrough] as in [ProfileKeeper.open]. */
    fun appChanged(pkg: String?, passingThrough: Boolean) {
        startOver()
        passing = passingThrough
        if (passingThrough || pkg == this.pkg) return
        this.pkg = pkg
        newVisit()
    }

    /** The viewer opened the panel, or used the on/off button: they know how it works. */
    fun viewerActed() {
        if (!passing) known = true
    }

    /** A button was pressed for the app. Its menus may be on screen, so the wait starts again. */
    fun buttonPressed() = startOver()

    /**
     * A look at the screen was taken. A trailer in a menu may fill the screen and be as black in
     * the look as a film, but a menu has words and buttons on top of it. Subtitles look the same;
     * they are gone again at one of the next looks.
     */
    fun looked(reading: FrameReading) {
        clear = reading.dark && reading.lit <= CLEAR_SHARE
    }

    /**
     * True when the hint is to be shown now; it then counts as shown. [title] is the film's, when
     * known. [unseen] is true while a film runs whose bars cannot be seen and a note may be shown.
     * [active] is as in [ProfileKeeper.idle]: after as long a break a new visit begins.
     */
    fun due(nowMs: Long, title: String?, unseen: Boolean, active: Boolean): Boolean {
        if (active) {
            if (lastOnMs != NOT_YET && nowMs - lastOnMs >= ProfileKeeper.VISIT_ENDS_MS) newVisit()
            lastOnMs = nowMs
        }
        if (!unseen) {
            sinceMs = NOT_YET
            return false
        }
        if (sinceMs == NOT_YET) sinceMs = nowMs
        if (known || !clear || nowMs - sinceMs < AFTER_MS) return false
        val film = Titles.normalize(title) ?: UNTITLED
        if (film in shownFor) return false
        if (shownFor.isNotEmpty()) {
            // A title that went away is no new film.
            if (film == UNTITLED) return false
            // Neither is one that came late: it belongs to the film the hint was shown for.
            if (shownFor.remove(UNTITLED)) {
                shownFor.add(film)
                return false
            }
        }
        shownFor.add(film)
        return true
    }

    private fun startOver() {
        sinceMs = NOT_YET
        clear = false
    }

    private fun newVisit() {
        known = false
        shownFor.clear()
        lastOnMs = NOT_YET
    }

    companion object {
        /**
         * How long a film must have run unseen. It comes on top of the few seconds it takes to find
         * out that the picture cannot be seen, and lets a dark opening scene pass.
         */
        const val AFTER_MS = 3_000L

        /** How long the hint stays. Longer than other notes: it is read, not just noticed. */
        const val SHOW_MS = 4_000L

        /** With more than this part of the screen lit, something is drawn over the film. One button is as much. */
        const val CLEAR_SHARE = 0.01f

        private const val NOT_YET = -1L

        /** Not a title: [Titles.normalize] never gives an empty text. */
        private const val UNTITLED = ""
    }
}
