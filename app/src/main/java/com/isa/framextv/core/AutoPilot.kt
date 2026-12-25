package com.isa.framextv.core

/** Everything the decision "zoom now, or not" depends on, at one moment. */
data class Situation(
    /** The clock all the times below are read from (milliseconds, any steady clock). */
    val nowMs: Long,
    /** The master switch in the app's settings. */
    val enabled: Boolean,
    /** The quick panel is on screen: the viewer is choosing, so show what they chose. */
    val panelOpen: Boolean,
    /** The viewer is holding "compare" in the panel: show the picture as it came. */
    val comparing: Boolean,
    /** A video is playing in the app in front. */
    val watching: Boolean,
    /** When [watching] last became true. */
    val watchingSinceMs: Long,
    /** The last press of a remote button that is not ours, volume or power. 0 if there was none. */
    val lastKeyMs: Long,
    /** Take the zoom off while the viewer is pressing buttons, so the app's menus are whole. */
    val peek: Boolean,
    /** How long after the last button the zoom stays off. */
    val peekMs: Long,
    /** How long a video must have been playing before the zoom goes on. */
    val settleMs: Long,
    /** The zoom the profile and the detection ask for. Identity if they ask for none. */
    val wanted: ZoomSpec,
)

sealed class Decision {
    /** Show the picture as it came. */
    object Rest : Decision() {
        override fun toString() = "Rest"
    }

    data class Zoom(val zoom: ZoomSpec) : Decision()
}

/** Decides when the zoom is on. Pure logic: no clocks, no Android. */
object AutoPilot {

    fun decide(s: Situation): Decision {
        if (!s.enabled) return Decision.Rest
        if (s.wanted.isIdentity) return Decision.Rest
        if (s.panelOpen) return if (s.comparing) Decision.Rest else Decision.Zoom(s.wanted)
        if (!s.watching) return Decision.Rest
        if (s.nowMs - s.watchingSinceMs < s.settleMs) return Decision.Rest
        if (peeking(s)) return Decision.Rest
        return Decision.Zoom(s.wanted)
    }

    /**
     * Milliseconds until the passing of time alone could change [decide]'s answer, or -1 if only
     * a new event can. The caller checks again after this long.
     */
    fun recheckIn(s: Situation): Long {
        if (!s.enabled || s.wanted.isIdentity || s.panelOpen || !s.watching) return -1
        var wait = -1L
        val settleLeft = s.settleMs - (s.nowMs - s.watchingSinceMs)
        if (settleLeft > 0) wait = settleLeft
        if (peeking(s)) {
            val peekLeft = s.peekMs - (s.nowMs - s.lastKeyMs)
            if (peekLeft > wait) wait = peekLeft
        }
        return if (wait > 0) wait + 20 else -1
    }

    private fun peeking(s: Situation): Boolean =
        s.peek && s.lastKeyMs > 0 && s.nowMs - s.lastKeyMs < s.peekMs
}
