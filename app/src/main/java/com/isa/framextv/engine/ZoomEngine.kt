package com.isa.framextv.engine

import com.isa.framextv.core.ZoomSpec

/** The ways this app can zoom the screen. */
enum class EngineId(val key: String) {
    /**
     * Helper process, crop form: the visible part of the screen is scaled up to the whole panel.
     * Sharpest and safest; no border; can stretch.
     */
    DISPLAY_CROP("crop"),

    /**
     * Helper process, oversize form: the whole screen is drawn larger than the panel. The same
     * picture as crop on most devices, but some TV video chips only follow this one.
     */
    DISPLAY_OVERSIZE("oversize"),

    /**
     * Helper process, through the projector's video chip: only the film is enlarged, menus and
     * subtitles keep their size. For films that bypass the compositor (Netflix), on projectors
     * whose chip can be asked.
     */
    VIDEO("video"),

    /** Android's own screen magnifier. Needs no helper, cannot stretch, and may draw a border. */
    MAGNIFY("magnify");

    companion object {
        fun of(key: String?): EngineId? = values().firstOrNull { it.key == key }
    }
}

/**
 * One way of zooming the screen. All calls are made on the main thread, and all callbacks arrive
 * on it.
 */
interface ZoomEngine {
    val id: EngineId

    /** True when this engine can zoom right now. */
    val isReady: Boolean

    /** True when it can scale width and height by different amounts. */
    val canStretch: Boolean

    /**
     * True when a screenshot taken through the accessibility service still shows the whole
     * un-zoomed frame while this engine is zooming. Bar detection can then keep running.
     */
    val screenshotsStayWhole: Boolean

    /**
     * True when everything on screen is enlarged: menus, subtitles and this app's own panel. False
     * when only the film is; then nothing is cut off that a viewer would need to see whole.
     */
    val zoomsEverything: Boolean get() = true

    /** True when it can show the film smaller than the screen ([ZoomSpec.size]). */
    val canShrink: Boolean get() = false

    /** The zoom last asked for (identity when none). */
    val current: ZoomSpec

    /**
     * Moves to [zoom] over [durationMs]; identity takes the zoom off. [onDone] gets null when the
     * request was accepted, or a short message saying why not.
     */
    fun apply(zoom: ZoomSpec, durationMs: Long, onDone: ((String?) -> Unit)? = null)

    /** Called about every two seconds while a zoom is wanted, so the engine can keep it in place. */
    fun keepAlive()

    /** Takes the zoom off at once and lets go of anything held. The engine may be used again later. */
    fun release()
}
