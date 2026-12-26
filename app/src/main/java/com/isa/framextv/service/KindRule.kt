package com.isa.framextv.service

import com.isa.framextv.core.PictureKind

/**
 * When the kind of picture that the viewer chose is passed on. Changing it under a film could make the
 * app begin its stream anew, so it waits until no video app is on screen. Pure logic, main thread.
 */
internal class KindRule {
    /** What the apps are asked for now. Null when the helper has not said, or when it is somebody else's choice. */
    var active: PictureKind? = null
        private set

    /** The helper can do it on this device. */
    var isPossible = false
        private set
    var failed = false
        private set
    private var waiting = false

    fun linkLost() {
        active = null
        isPossible = false
        waiting = false
    }

    /** The helper's answer to the question what is on. */
    fun told(ok: Boolean, kind: PictureKind?) {
        isPossible = ok
        active = kind
    }

    /** The viewer chose, or a setting changed: worth trying again. */
    fun chosen() {
        failed = false
    }

    /** What to ask the helper for now, or null for nothing. [atRest]: no video app is on screen. */
    fun due(wanted: PictureKind, atRest: Boolean): PictureKind? =
        if (isPossible && atRest && !waiting && !failed && active != wanted) wanted else null

    fun asked() {
        waiting = true
    }

    fun answered(kind: PictureKind, ok: Boolean) {
        waiting = false
        failed = !ok
        // Without a yes nobody knows what is on.
        active = if (ok) kind else null
    }

    companion object {
        /** The app switched off as a whole leaves nothing changed. */
        fun wanted(enabled: Boolean, chosen: PictureKind): PictureKind = if (enabled) chosen else PictureKind.DOLBY_VISION
    }
}
