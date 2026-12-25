package com.isa.framextv.service

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.isa.framextv.core.ZoomSpec
import java.util.concurrent.CopyOnWriteArraySet

/** What the app's own screens can ask of the running accessibility service. */
interface ServiceHandle {
    /** Opens the quick panel over whatever is on screen. */
    fun openPanel()

    /** Opens the screen that straightens the picture. */
    fun align()

    /**
     * The next remote button press goes to [onKey] instead of to apps (used to learn a hotkey).
     * Pass null to stop waiting.
     */
    fun captureNextKey(onKey: ((KeyEvent) -> Unit)?)

    /** Settings or permissions were changed from outside; look at them again. */
    fun refresh()
}

/**
 * The service's state, for the app's own screens. The service writes it; screens read it and
 * listen for changes. All in one process.
 */
object FrameXStatus {

    data class Snapshot(
        /** The accessibility service is connected. */
        val serviceOn: Boolean = false,
        /** Short name of the zoom method in use, or null when none is ready. */
        val engineName: String? = null,
        /** The helper process is running and linked (full-quality zoom available). */
        val helperConnected: Boolean = false,
        /** What the helper said about the display ("logical=1920x1080 physical=3840x2160 ..."). */
        val displayInfo: String? = null,
        /** Media sessions can be read (films are recognised by title). */
        val canReadSessions: Boolean = false,
        /** The screen can be looked at for black bars. */
        val canSeeScreen: Boolean = false,
        /** Package of the last video app that played, this app's test film included. */
        val frontApp: String? = null,
        /** One line about what that app last played, or null. */
        val playing: String? = null,
        /** The zoom that was last on screen over it. */
        val zoom: ZoomSpec = ZoomSpec.IDENTITY,
        /** One line about why that zoom (or none) was on, for the status screen. */
        val reason: String? = null,
        /** The last problem, or null. */
        val lastError: String? = null,
        /** How good the picture was that the app sent ("4K · 24 fps · 18 Mbit/s"), or null when not known. */
        val quality: String? = null,
        /** One line more about that, or null. */
        val qualityNote: String? = null,
    )

    /** Non-null while the accessibility service is connected. */
    @Volatile
    var handle: ServiceHandle? = null

    @Volatile
    var snapshot: Snapshot = Snapshot()
        private set

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    /** Replaces the snapshot and tells listeners (on the main thread) if anything changed. */
    fun update(change: (Snapshot) -> Snapshot) {
        val next: Snapshot
        synchronized(this) {
            next = change(snapshot)
            if (next == snapshot) return
            snapshot = next
        }
        main.post { listeners.forEach { it() } }
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }
}
