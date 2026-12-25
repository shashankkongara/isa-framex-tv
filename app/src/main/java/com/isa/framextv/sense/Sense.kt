package com.isa.framextv.sense

import android.service.notification.NotificationListenerService
import com.isa.framextv.boot.ServiceKeeper

/*
 * The sensing part of the app: what is playing, what the screen shows, where the video sits.
 *
 *   PlaybackSensor.kt   media sessions and sound
 *   FrameSampler.kt     screenshots for the black-bar detector
 *   SurfaceFinder.kt    the app in front and its video view, from the accessibility tree
 *   LayerProbe.kt       the compositor's layer table (read with the DUMP permission)
 *   LayerTable.kt       the pure logic behind LayerProbe: reading the table, choosing the layer
 */

/** What is playing on the device, as far as the app can tell. */
data class Playback(
    /** Something is playing right now. */
    val playing: Boolean,
    /** A video is loaded but paused (only known from a media session). */
    val paused: Boolean,
    /** The app that is playing, when known. */
    val pkg: String?,
    /** The film or show title, when the app publishes one. */
    val title: String?,
    /** Where this knowledge comes from. */
    val source: Source,
) {
    /** The ways the app can know that something is playing. */
    enum class Source {
        /** A media session: the app itself says what it is playing. Best. */
        SESSION,

        /** Only "sound is coming out". No app, no title. */
        AUDIO,

        /** Nothing known. */
        NONE,
    }

    companion object {
        /** Nothing is playing, as far as the app can tell. */
        val NOTHING = Playback(playing = false, paused = false, pkg = null, title = null, source = Source.NONE)
    }
}

/**
 * Exists only so the app may read media sessions: Android lets an app list them when it has an
 * enabled notification listener. It does nothing with notifications.
 */
class MediaListenerService : NotificationListenerService() {

    /**
     * Android connects this by itself after a restart. Some projectors hold back the restart
     * broadcast from apps like this one, so the zoom service is looked after here too.
     */
    override fun onListenerConnected() {
        super.onListenerConnected()
        ServiceKeeper.bringBack(applicationContext)
    }
}

/** A size in pixels: of a screenshot, of the screen, of the panel. */
internal data class PixelSize(val width: Int, val height: Int)
