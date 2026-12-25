package com.isa.framextv.ui

/**
 * Picks "the next button press" out of the key events this screen gets, for learning a hotkey
 * while the zoom service is off (when it is on, the service sees buttons first and does this job).
 *
 * A press arrives as several events: down, perhaps repeats while it is held, then up. Only the
 * first down counts as the press; the rest of that press is swallowed so the button does not also
 * do its usual job on this screen.
 *
 * Plain numbers in, a verdict out: no Android, so it can be tested without a device.
 */
internal class KeyCatcher {

    /** What to do with one key event. */
    enum class Verdict {
        /** Not ours: handle it as usual. */
        PASS,

        /** Part of a press that was taken, or noise while waiting: drop it. */
        SWALLOW,

        /** This is the press that was waited for. */
        CAUGHT,
    }

    /** True while the next press is wanted. */
    var isWaiting: Boolean = false
        private set

    /** The button whose press was taken and whose release is still to come. */
    private var heldKey = NONE

    /** When that press began, as its events tell it. */
    private var heldSince = 0L

    /** False while the first event of that press has not been seen on this screen yet. */
    private var downSeen = true

    /** Start waiting for the next press. */
    fun arm() {
        isWaiting = true
    }

    /** Stop waiting. The rest of a press that was already taken is still swallowed. */
    fun disarm() {
        isWaiting = false
    }

    /**
     * The press of [keyCode] that began at [downTime] was taken somewhere else (by the zoom
     * service). Whatever part of that press still reaches this screen is swallowed.
     */
    fun taken(keyCode: Int, downTime: Long) {
        heldKey = keyCode
        heldSince = downTime
        downSeen = false
    }

    /**
     * Judges one key event: [down] is true for a press and false for a release, [repeat] is the
     * event's repeat count (above 0 while the button is being held) and [downTime] is when the
     * press it belongs to began.
     */
    fun offer(down: Boolean, keyCode: Int, repeat: Int, downTime: Long): Verdict {
        if (keyCode == heldKey) {
            if (!down) {
                heldKey = NONE
                return Verdict.SWALLOW
            }
            if (repeat > 0) return Verdict.SWALLOW
            if (!downSeen && downTime == heldSince) {
                // The very press the service took, arriving here as well. Only once: some remotes
                // give every press the same time, and those must not be swallowed for ever.
                downSeen = true
                return Verdict.SWALLOW
            }
            // A new press of the same button: the release of the old one never reached this screen.
            heldKey = NONE
        }
        if (!isWaiting) return Verdict.PASS
        // Releases and repeats belong to a press that began before the wait did.
        if (!down || repeat > 0) return Verdict.SWALLOW
        isWaiting = false
        heldKey = keyCode
        heldSince = downTime
        downSeen = true
        return Verdict.CAUGHT
    }

    private companion object {
        /** No key code is ever this number. */
        const val NONE = Int.MIN_VALUE
    }
}
