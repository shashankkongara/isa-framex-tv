package com.isa.framextv.engine

import com.isa.framextv.helper.Protocol

/*
 * The decisions the engine manager makes, kept apart from Android so they can be tested off the
 * device: which engine to use, when the magnifier must wait, and what to send when something
 * changes.
 */

/** Picks the engine a zoom goes to. */
internal object EngineChoice {

    /**
     * The order when nothing is preferred: the sharpest first; the magnifier last, because it may
     * draw a border. The video chip is not in it: it can only enlarge a film that runs through it.
     */
    val ORDER: List<EngineId> = listOf(EngineId.DISPLAY_CROP, EngineId.DISPLAY_OVERSIZE, EngineId.MAGNIFY)

    /**
     * The engine named by [preferred] (an [EngineId] key) if it can be used, else the first usable
     * one in [ORDER], else null. An engine can be used when [isReady] says so; the magnifier also
     * has to be free of the hold-off ([magnifierHeldOff], see [HelperHoldOff]).
     */
    fun pick(preferred: String?, magnifierHeldOff: Boolean, isReady: (EngineId) -> Boolean): EngineId? {
        val usable = { id: EngineId -> isReady(id) && !(magnifierHeldOff && id == EngineId.MAGNIFY) }
        EngineId.of(preferred)?.let { if (usable(it)) return it }
        return ORDER.firstOrNull(usable)
    }
}

/**
 * Keeps the magnifier from zooming on top of a display zoom.
 *
 * When the link to the helper is lost while the helper may be holding a zoom, nobody can tell
 * whether that zoom is still on screen. A helper that lives takes it off by itself,
 * [Protocol.WATCHDOG_MS] after it last heard from the app. But when Android stops its debug bridge
 * (on Android 11 and later a break in the Wi-Fi is enough), it kills every helper process with it,
 * and then the zoom stays. So the magnifier waits until a helper answers again, however long that
 * takes: a new helper starts by taking a left-over zoom off. Times are milliseconds on any steady
 * clock.
 */
internal class HelperHoldOff(private val stuckAfterMs: Long = STUCK_AFTER_MS) {

    private var lostAt = NOT_HOLDING

    /** The link went down at [nowMs]. [displayZoomMayBeOn]: a display zoom was sent and not confirmed taken off. */
    fun linkLost(nowMs: Long, displayZoomMayBeOn: Boolean) {
        if (displayZoomMayBeOn) lostAt = nowMs
    }

    /** The link is back: the helper can be told what to show again, so nothing has to wait. */
    fun linkBack() {
        lostAt = NOT_HOLDING
    }

    /** True while the magnifier must not zoom. */
    val isHolding: Boolean get() = lostAt != NOT_HOLDING

    /**
     * True when the helper has been away for so long that waiting quietly is no longer right: its
     * zoom may be stuck on screen, and the viewer has to be told what to do about it.
     */
    fun mayBeStuck(nowMs: Long): Boolean = isHolding && nowMs - lostAt >= stuckAfterMs

    /** How long until [mayBeStuck] turns true; 0 when it is true already or nothing is held. */
    fun untilStuckMs(nowMs: Long): Long = if (isHolding) (lostAt + stuckAfterMs - nowMs).coerceAtLeast(0L) else 0L

    companion object {
        /** The helper's watchdog time and two seconds on top, for the watchdog's own one-second step and a slow device. */
        const val STUCK_AFTER_MS = Protocol.WATCHDOG_MS + 2_000L

        private const val NOT_HOLDING = Long.MIN_VALUE
    }
}

/** Works out what to tell the engines so that the screen shows the wanted zoom and two zooms never stack. */
internal object EnginePlan {

    /** Why a wanted zoom cannot be shown. */
    enum class Trouble {
        /** No engine can zoom right now. */
        NONE_READY,

        /** The helper went away while its zoom was on; it may be back in a moment. */
        HELPER_STOPPED,

        /** The helper has stayed away since, and its zoom may be stuck on screen (see [HelperHoldOff.mayBeStuck]). */
        ZOOM_STUCK,
    }

    /** The state of things at one moment. */
    data class Now(
        /** The zoom asked for is not "no zoom". */
        val wantsZoom: Boolean,
        /** The engine that was given a zoom and has not confirmed taking it off; null when none. */
        val holder: EngineId?,
        /** The engine a zoom would go to now; null when none can be used. */
        val target: EngineId?,
        /** The helper's link was lost with its zoom on and is not back yet (see [HelperHoldOff]). */
        val holding: Boolean,
        /**
         * The holder was last asked for exactly what is wanted now (a zoom, or none), did not
         * turn that down, and nothing calls for asking again.
         */
        val alreadyOn: Boolean,
    )

    /** What to do, in this order: [release], then [unzoom], then [zoom]. */
    data class Steps(
        /** Take this engine's zoom off at once. */
        val release: EngineId? = null,
        /** Ask this engine to move back to no zoom. */
        val unzoom: EngineId? = null,
        /** Send the wanted zoom to this engine. */
        val zoom: EngineId? = null,
        /** Send it without a glide: the picture was already zoomed by another engine a moment ago. */
        val jump: Boolean = false,
        /** Set when the wanted zoom cannot be shown. */
        val trouble: Trouble? = null,
        /** The engine that holds a zoom, or has yet to confirm taking it off, once the steps are done. */
        val holder: EngineId? = null,
    )

    /** The steps that bring the engines in line with [now]. Sends nothing when nothing has to change. */
    fun steps(now: Now): Steps {
        val holder = now.holder
        val target = now.target
        if (!now.wantsZoom) {
            // The engine that zoomed takes its own zoom off, whichever engine would be picked now.
            // It stays the holder until it has confirmed that, so that an engine whose zoom may
            // still be up is never forgotten.
            return when {
                holder == null -> Steps()
                now.alreadyOn -> Steps(holder = holder)
                else -> Steps(unzoom = holder, holder = holder)
            }
        }
        if (target == null) {
            val trouble = if (now.holding) Trouble.HELPER_STOPPED else Trouble.NONE_READY
            // During the hold-off the display engine cannot be reached, and its zoom is either
            // still up or being taken off by the helper itself. It is left as it is: if the link
            // returns, the same zoom is sent again and the viewer sees no break.
            val waitingForHelper = holder != null && holder != EngineId.MAGNIFY && now.holding
            return if (waitingForHelper) Steps(trouble = trouble, holder = holder) else Steps(release = holder, trouble = trouble)
        }
        if (holder == target) {
            return if (now.alreadyOn) Steps(holder = holder) else Steps(zoom = target, holder = target)
        }
        if (holder != null) {
            // The engine in use changed while a zoom is on: old one off first, then the new one.
            return Steps(release = holder, zoom = target, jump = true, holder = target)
        }
        return Steps(zoom = target, holder = target)
    }
}
