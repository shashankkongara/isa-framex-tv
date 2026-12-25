package com.isa.framextv.engine

import android.accessibilityservice.AccessibilityService
import android.util.Log
import com.isa.framextv.R
import com.isa.framextv.core.ZoomSpec

/**
 * Owns the zoom engines and sends each zoom to the right one.
 *
 * Which engine is used: the one named by [preferred] if it is ready; otherwise, in order, the first
 * ready one of crop, oversize, magnify. The video engine is only ever used by name, because it does
 * nothing for a film that does not run through the video chip. When the engine in use changes while a zoom is on, the old
 * engine is released first so two zooms never stack.
 *
 * While a zoom is on, the manager keeps it in place by itself (it calls [keepAlive] on its own
 * timer); callers only use [apply]. If the helper's link is lost while its zoom is on, that zoom may
 * stay on screen, so no other engine may zoom until the helper is back: two zooms never stack.
 * After ten seconds [lastError] says that the zoom may be stuck. The manager keeps looking for the
 * helper, and when the link comes back it makes the helper show what is wanted now.
 *
 * Main thread only. The manager may be made before the service is connected, but is to be used
 * only from then on. [onChange] is always called a moment later, never from inside a call into
 * the manager.
 */
class EngineManager(private val service: AccessibilityService) {

    /** Called when the engine in use, the readiness of an engine, or [lastError] changes. */
    var onChange: (() -> Unit)? = null

    /** The engine to use if it is ready: an [EngineId] key, or null / "auto" for the default order. */
    var preferred: String?
        get() = conductor.preferred
        set(value) {
            conductor.preferred = value
        }

    /** The engine a zoom would go to now, or null if none is ready. */
    val active: ZoomEngine? get() = guarded("active", null) { conductor.active }

    /** The zoom the engine in use was last given (identity when none is ready). */
    val current: ZoomSpec get() = guarded("current", ZoomSpec.IDENTITY) { conductor.current }

    /**
     * The zoom that everything apps draw goes through right now: [current], or none while only
     * the film is enlarged. This app's own panel and notes go by it, and so does every look at the
     * screen.
     */
    val screenZoom: ZoomSpec get() = asOnScreen(current)

    /** What [zoom] would do to everything on screen with the engine in use: itself, or nothing (see [screenZoom]). */
    fun asOnScreen(zoom: ZoomSpec): ZoomSpec = if (active?.zoomsEverything == false) ZoomSpec.IDENTITY else zoom

    /** The zoom last asked for through [apply]. */
    val wanted: ZoomSpec get() = conductor.wanted

    /**
     * The last reason a zoom could not be shown, or null: an engine's own words when it refused,
     * or a sentence saying that the helper stopped or that no zoom method is ready.
     */
    val lastError: String? get() = conductor.lastError

    // The engines are made on first use, not with the manager: a service usually makes its
    // manager before Android has given the service its context.
    private val helper: HelperClient by lazy(LazyThreadSafetyMode.NONE) { HelperClient.get(service) }
    private val crop: DisplayEngine by lazy(LazyThreadSafetyMode.NONE) { DisplayEngine(EngineId.DISPLAY_CROP, helper) }
    private val oversize: DisplayEngine by lazy(LazyThreadSafetyMode.NONE) { DisplayEngine(EngineId.DISPLAY_OVERSIZE, helper) }
    private val video: DisplayEngine by lazy(LazyThreadSafetyMode.NONE) { DisplayEngine(EngineId.VIDEO, helper) }
    private val magnify: MagnificationEngine by lazy(LazyThreadSafetyMode.NONE) { MagnificationEngine(service) }

    private val helperPort = object : HelperPort {
        override val isConnected: Boolean get() = helper.isConnected
        override val mayHoldZoom: Boolean get() = helper.link.zoomLedger.mayHoldZoom
        override fun connect() = helper.connect()
    }

    private val conductor = EngineConductor(
        engine = ::engine,
        helper = helperPort,
        clock = MainScheduler,
        words = ::words,
        onChange = { onChange?.invoke() },
    )

    private val linkListener = HelperClient.Listener { connected -> conductor.onHelperLink(connected) }

    /** Every engine, ready or not, for the status screen: crop, oversize, video, magnify. */
    fun engines(): List<ZoomEngine> = guarded("engines", emptyList()) { listOf(crop, oversize, video, magnify) }

    /** Start watching for the helper and the magnifier. Does nothing when already started. */
    fun start() {
        guarded("start", Unit) {
            if (!conductor.isStarted) {
                magnify.onReadyChanged = conductor::reviewSoon
                helper.addListener(linkListener)
                conductor.start()
            }
        }
    }

    /**
     * Take any zoom off and stop; [wanted] goes back to no zoom. Does nothing when not started.
     * [start] may be called again later.
     */
    fun stop() {
        guarded("stop", Unit) {
            if (conductor.isStarted) {
                conductor.stop()
                helper.removeListener(linkListener)
                magnify.onReadyChanged = null
            }
        }
    }

    /**
     * Zoom to [zoom] (identity = off) over [durationMs] with whichever engine is in use. Sends
     * nothing when that zoom is already on. Before [start] the zoom is only remembered.
     */
    fun apply(zoom: ZoomSpec, durationMs: Long) = conductor.apply(zoom, durationMs)

    /**
     * Keeps the zoom in place: the engine in use is told the zoom is still wanted, and a zoom
     * that was turned down is asked for again. The manager calls this itself every two seconds
     * while a zoom is on.
     */
    fun keepAlive() = conductor.keepAlive()

    private fun engine(id: EngineId): ZoomEngine = when (id) {
        EngineId.DISPLAY_CROP -> crop
        EngineId.DISPLAY_OVERSIZE -> oversize
        EngineId.VIDEO -> video
        EngineId.MAGNIFY -> magnify
    }

    private fun words(trouble: EnginePlan.Trouble): String = service.getString(
        when (trouble) {
            EnginePlan.Trouble.NONE_READY -> R.string.engine_none_ready
            EnginePlan.Trouble.HELPER_STOPPED -> R.string.engine_helper_stopped
            EnginePlan.Trouble.ZOOM_STUCK -> R.string.engine_zoom_stuck
        },
    )

    /** Nothing thrown in here may reach the system: it would take the accessibility service down. */
    private inline fun <T> guarded(what: String, otherwise: T, block: () -> T): T =
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "engine manager: $what failed", t)
            otherwise
        }

    private companion object {
        const val TAG = "FrameX"
    }
}
