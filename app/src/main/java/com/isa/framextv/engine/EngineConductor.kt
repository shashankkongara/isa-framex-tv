package com.isa.framextv.engine

import android.util.Log
import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.helper.Protocol

/** What the conductor needs to know about the helper, and the one thing it asks of it. */
internal interface HelperPort {
    /** The link to the helper is up. */
    val isConnected: Boolean

    /** A display zoom was sent to the helper and has not been confirmed taken off. */
    val mayHoldZoom: Boolean

    /** Try to reach the helper now. The answer comes as a link change, if it changes anything. */
    fun connect()
}

/**
 * The working part of [EngineManager]: decides which engine zooms, keeps the zoom alive, and
 * handles the helper coming and going. It knows the engines only as [ZoomEngine]s and the world
 * only through [HelperPort] and [Scheduler], so all of it is tested off the device.
 *
 * Main thread only. [onChange] is always called from the scheduler, never from inside a call.
 *
 * @param engine gives the engine for an id. Asked only when an engine is really needed, so the
 *   engines can be made late.
 * @param words turns a trouble into the sentence shown to the viewer.
 * @param onChange called when the engine in use, the readiness of an engine, or [lastError] changes.
 */
internal class EngineConductor(
    private val engine: (EngineId) -> ZoomEngine,
    private val helper: HelperPort,
    private val clock: Scheduler,
    private val words: (EnginePlan.Trouble) -> String,
    private val onChange: () -> Unit,
) {

    /** The engine to use if it is ready: an [EngineId] key, or null / "auto" for the default order. */
    var preferred: String? = null
        set(value) {
            if (field == value) return
            field = value
            if (started) {
                guarded("choosing an engine") {
                    settle(glideMs)
                    publish()
                }
            }
        }

    /** True between [start] and [stop]. */
    val isStarted: Boolean get() = started

    /** The engine a zoom would go to now, or null if none is ready. */
    val active: ZoomEngine? get() = pick(magnifierOnTrial = false)

    /** The zoom the engine in use was last given (identity when none is ready). */
    val current: ZoomSpec get() = active?.current ?: ZoomSpec.IDENTITY

    /** The zoom last asked for through [apply]. */
    var wanted: ZoomSpec = ZoomSpec.IDENTITY
        private set

    /** Why the wanted zoom may not be on screen, or null. */
    var lastError: String? = null
        private set

    private val holdOff = HelperHoldOff()

    private var started = false

    /** The engine that was given a zoom and has not confirmed taking it off. */
    private var holder: ZoomEngine? = null

    /** What [holder] was last asked to show (identity when it was asked to take its zoom off). */
    private var sent = ZoomSpec.IDENTITY

    /** The engine turned the last request down. The same thing may then be asked for again. */
    private var sendFailed = false

    /** Goes up with every request to an engine; an answer to an older request is ignored. */
    private var sendNumber = 0

    /** The glide the caller last asked for, used for zooms the conductor repeats by itself. */
    private var glideMs = 0L

    /** When the helper link was last lost. */
    private var lastLossAt = NEVER

    /** When a magnifier that had turned a request down was last given another try. */
    private var lastTrialAt = NEVER

    /** What [onChange] was last called about. */
    private var published: Published? = null
    private var changePosted = false
    private var reviewPosted = false
    private var beating = false

    private data class Published(
        val active: EngineId?,
        val cropReady: Boolean,
        val oversizeReady: Boolean,
        val videoReady: Boolean,
        val magnifyReady: Boolean,
        val error: String?,
    )

    private val heartbeat = object : Runnable {
        override fun run() {
            beating = false
            if (!started || goal().isIdentity) return
            // Booked first, so that a failure below can never stop the beat while a zoom is wanted.
            scheduleHeartbeat()
            guarded("the heartbeat") { keepAliveNow() }
        }
    }

    private val reconnect = object : Runnable {
        override fun run() {
            if (!started || helper.isConnected) return
            clock.post(this, RECONNECT_MS)
            guarded("reaching the helper") { helper.connect() }
        }
    }

    /** The helper has been away for long: time to tell the viewer that its zoom may be stuck. */
    private val stuckNews = Runnable { lookAgain() }

    private val review = Runnable {
        reviewPosted = false
        lookAgain()
    }

    private val change = Runnable {
        changePosted = false
        if (started) guarded("onChange") { onChange() }
    }

    /** Starts looking after the engines and looking for the helper. Does nothing when already started. */
    fun start() {
        if (started) return
        started = true
        guarded("start") {
            if (helper.isConnected) {
                // The link was made before the conductor started (by one of the app's screens).
                settle(glideMs, again = true)
                clearHelperUnlessInUse()
            } else {
                // The link may have been lost while the conductor was stopped, or just before.
                holdBackMagnifier(clock.nowMs())
                settle(glideMs)
                scheduleReconnect(0L)
            }
            publish()
        }
    }

    /**
     * Takes every zoom off and stops; [wanted] goes back to no zoom. Does nothing when not
     * started. [start] may be called again later.
     */
    fun stop() {
        if (!started) return
        started = false
        guarded("stop") {
            for (task in listOf(heartbeat, reconnect, stuckNews, review, change)) clock.cancel(task)
            beating = false
            changePosted = false
            reviewPosted = false
            // Answers still on their way must not be taken for news.
            sendNumber++
            for (id in EngineId.values()) {
                guarded("releasing ${id.key}") { engine(id).release() }
            }
            holder = null
            sent = ZoomSpec.IDENTITY
            sendFailed = false
            wanted = ZoomSpec.IDENTITY
            glideMs = 0L
            lastError = null
            holdOff.linkBack()
            lastLossAt = NEVER
            lastTrialAt = NEVER
            published = null
        }
    }

    /**
     * Zooms to [zoom] (identity = off) over [durationMs] with whichever engine is in use. Sends
     * nothing when that zoom is already on. Before [start] the zoom is only remembered.
     */
    fun apply(zoom: ZoomSpec, durationMs: Long) {
        wanted = zoom
        glideMs = durationMs.coerceAtLeast(0L)
        if (!started) return
        guarded("apply") {
            settle(glideMs)
            publish()
        }
    }

    /** One beat of the heart: keeps the zoom in place, and asks again where it was turned down. */
    fun keepAlive() {
        if (!started) return
        guarded("keepAlive") { keepAliveNow() }
    }

    /** The link to the helper came up or went down. Every change must be passed in, in order. */
    fun onHelperLink(connected: Boolean) {
        if (!started) return
        guarded("a helper link change") {
            val now = clock.nowMs()
            // Answers still on their way were given by the link as it was.
            sendNumber++
            if (connected) {
                holdOff.linkBack()
                clock.cancel(stuckNews)
                clock.cancel(reconnect)
                lastError = null
                // A helper that was restarted shows no zoom, and one that was out of reach for
                // long has taken its zoom off: say again what is wanted.
                settle(glideMs, again = true)
                clearHelperUnlessInUse()
            } else {
                holdBackMagnifier(now)
                settle(glideMs)
                // A link that broke for a passing reason is back after one quick try, before the
                // helper's watchdog takes the zoom off. A link that keeps breaking is tried at
                // the usual, slow pace.
                val firstInAWhile = lastLossAt == NEVER || now - lastLossAt > RECONNECT_MS
                lastLossAt = now
                scheduleReconnect(if (firstInAWhile) RETRY_SOON_MS else RECONNECT_MS)
            }
            publish()
        }
    }

    /**
     * With the helper out of reach: while it may have left a zoom on screen the magnifier must
     * not add to it, so until the helper is back nothing can zoom.
     */
    private fun holdBackMagnifier(nowMs: Long) {
        // The record can change while the link stays down: then the display is known to be whole.
        if (helper.mayHoldZoom) holdOff.linkLost(nowMs, true) else holdOff.linkBack()
        clock.cancel(stuckNews)
        if (holdOff.isHolding) clock.post(stuckNews, holdOff.untilStuckMs(nowMs))
    }

    /**
     * Something outside changed which engines are ready. The conductor looks again a moment
     * later; safe to call from inside an engine's own work.
     */
    fun reviewSoon() {
        if (reviewPosted || !started) return
        reviewPosted = true
        clock.post(review, 0L)
    }

    /** What should be on screen: [wanted] made safe, and exactly "no zoom" when it comes to that. */
    private fun goal(): ZoomSpec = wanted.clamped().let { if (it.isIdentity) ZoomSpec.IDENTITY else it }

    /**
     * The engine a zoom goes to now. With [magnifierOnTrial], a magnifier that turned its last
     * request down counts as ready, so that it gets another try.
     */
    private fun pick(magnifierOnTrial: Boolean): ZoomEngine? {
        val id = EngineChoice.pick(preferred, holdOff.isHolding) { id ->
            engine(id).isReady || (magnifierOnTrial && id == EngineId.MAGNIFY)
        }
        return id?.let { engine(it) }
    }

    /**
     * Brings the engines in line with what is wanted. [again] asks a display engine once more
     * even for what it was asked before, for a helper that may have lost it.
     */
    private fun settle(durationMs: Long, again: Boolean = false, magnifierOnTrial: Boolean = false) {
        val goal = goal()
        val before = holder
        val steps = EnginePlan.steps(
            EnginePlan.Now(
                wantsZoom = !goal.isIdentity,
                holder = before?.id,
                target = pick(magnifierOnTrial)?.id,
                holding = holdOff.isHolding,
                alreadyOn = goal.closeTo(sent) && !sendFailed &&
                    !(again && before != null && before.id != EngineId.MAGNIFY),
            ),
        )
        // What is known is put right before any engine is asked: the magnifier answers before
        // apply() returns, and its answer is read against this.
        holder = steps.holder?.let { engine(it) }
        if (holder == null) {
            sent = ZoomSpec.IDENTITY
            sendFailed = false
        }
        val trouble = steps.trouble
        if (trouble != null) {
            lastError = words(trouble)
        } else if (goal.isIdentity && holder == null) {
            // Nothing is zoomed and nothing is wanted: whatever went wrong before no longer matters.
            lastError = null
        }
        steps.release?.let { id -> guarded("releasing ${id.key}") { engine(id).release() } }
        steps.unzoom?.let { send(engine(it), ZoomSpec.IDENTITY, durationMs) }
        // After a change of engine the picture jumps: it was zoomed a moment ago, and a glide
        // would show it without zoom for longer in between.
        steps.zoom?.let { send(engine(it), goal, if (steps.jump) 0L else durationMs) }
        noteStuckZoom()
        if (goal.isIdentity) stopHeartbeat() else scheduleHeartbeat()
    }

    private fun send(to: ZoomEngine, zoom: ZoomSpec, durationMs: Long) {
        val number = ++sendNumber
        sent = zoom
        sendFailed = false
        try {
            // The magnifier answers before apply() returns, the display engines a moment later.
            to.apply(if (to.canShrink) zoom else zoom.copy(size = 1f), durationMs) { error -> onSent(number, error) }
        } catch (t: Throwable) {
            Log.w(TAG, "zoom engines: ${to.id.key} failed", t)
            // Asked for again at the next beat.
            if (number == sendNumber) sendFailed = true
        }
    }

    private fun onSent(number: Int, error: String?) {
        // Only the newest request says how things stand now.
        if (!started || number != sendNumber) return
        guarded("an engine's answer") {
            sendFailed = error != null
            if (error == null) {
                // An engine that has confirmed taking its zoom off holds nothing any more.
                if (sent.isIdentity) holder = null
                if (goal().closeTo(sent)) lastError = null
            } else {
                // When a refused zoom leaves nothing that can zoom, say that: it is what the
                // viewer can act on.
                val nothingLeft = !sent.isIdentity && pick(magnifierOnTrial = false) == null
                lastError = if (nothingLeft) words(troubleNow()) else error
            }
            noteStuckZoom()
            publish()
        }
    }

    private fun troubleNow(): EnginePlan.Trouble =
        if (holdOff.isHolding) EnginePlan.Trouble.HELPER_STOPPED else EnginePlan.Trouble.NONE_READY

    /**
     * A zoom that may be stuck on screen matters more than any other trouble, and also when no
     * zoom is wanted: then it is the menus and the home screen that are cut off.
     */
    private fun noteStuckZoom() {
        if (holdOff.mayBeStuck(clock.nowMs())) lastError = words(EnginePlan.Trouble.ZOOM_STUCK)
    }

    private fun keepAliveNow() {
        if (goal().isIdentity) return
        val now = clock.nowMs()
        // Nothing can zoom, and the magnifier is the one engine that needs no helper. If it
        // turned its last request down, it gets another try now and then: that is how it recovers.
        val trial = holder == null && !holdOff.isHolding &&
            pick(magnifierOnTrial = false) == null && trialDue(now)
        if (trial) lastTrialAt = now
        val asked = sendNumber
        // Looked at afresh on every beat, so nothing stays wrong for longer than that: an engine
        // that refused is asked again, and one that stopped being ready is left.
        settle(glideMs, magnifierOnTrial = trial)
        // Nothing had to be sent: the zoom is where it should be and only has to be kept there.
        if (sendNumber == asked) holder?.keepAlive()
        publish()
    }

    private fun trialDue(now: Long): Boolean = lastTrialAt == NEVER || now - lastTrialAt >= RECONNECT_MS

    /**
     * Makes sure the helper shows no zoom of its own when no display engine is in use: it may
     * still hold one from an earlier run of the app, or from before the magnifier took over.
     */
    private fun clearHelperUnlessInUse() {
        val zoomed = holder
        if (zoomed == null || zoomed.id == EngineId.MAGNIFY) engine(EngineId.DISPLAY_CROP).release()
    }

    private fun lookAgain() {
        if (!started) return
        guarded("looking again") {
            settle(glideMs)
            publish()
        }
    }

    /** Calls [onChange], a moment later and once, when what its listeners see has changed. */
    private fun publish() {
        val now = Published(
            active = pick(magnifierOnTrial = false)?.id,
            cropReady = engine(EngineId.DISPLAY_CROP).isReady,
            oversizeReady = engine(EngineId.DISPLAY_OVERSIZE).isReady,
            videoReady = engine(EngineId.VIDEO).isReady,
            magnifyReady = engine(EngineId.MAGNIFY).isReady,
            error = lastError,
        )
        if (now == published) return
        published = now
        if (changePosted) return
        changePosted = true
        clock.post(change, 0L)
    }

    private fun scheduleHeartbeat() {
        if (beating) return
        beating = true
        clock.post(heartbeat, Protocol.HEARTBEAT_MS)
    }

    private fun stopHeartbeat() {
        clock.cancel(heartbeat)
        beating = false
    }

    private fun scheduleReconnect(delayMs: Long) {
        clock.cancel(reconnect)
        clock.post(reconnect, delayMs)
    }

    /** Nothing thrown in here may reach the system: it would take the accessibility service down. */
    private inline fun guarded(what: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "zoom engines: $what failed", t)
        }
    }

    companion object {
        private const val TAG = "FrameX"
        private const val NEVER = Long.MIN_VALUE

        /** How often the helper is looked for while it is not linked. A refused connection on this device costs nothing. */
        const val RECONNECT_MS = 15_000L

        /** The one quick try after the link breaks. Long enough for a helper that was restarted to announce itself. */
        const val RETRY_SOON_MS = 500L
    }
}
