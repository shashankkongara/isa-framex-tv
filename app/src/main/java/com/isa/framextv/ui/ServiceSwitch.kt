package com.isa.framextv.ui

import android.Manifest
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import com.isa.framextv.R
import com.isa.framextv.helper.Protocol
import com.isa.framextv.service.FrameXStatus
import android.provider.Settings as AndroidSettings

/**
 * Getting the zoom service switched on: either by sending the viewer to Android's accessibility
 * settings, or, once the app has been given the right to change secure settings, by doing it for
 * them. Shared by the Status and the Set up page. Main thread only.
 */
internal class ServiceSwitch(private val host: PageHost) {

    /** A change to the settings is being written. */
    private var busy = false

    /** The settings were changed and the service has yet to show up. */
    private var waiting = false

    private val slowStart: Runnable = guarded("check on the zoom service") {
        if (waiting) {
            waiting = false
            if (!FrameXStatus.snapshot.serviceOn) host.say(host.activity.getString(R.string.ui_service_slow))
        }
    }

    /**
     * True when Android lets this app switch its own service on. The helper's first start gives
     * the app that right.
     */
    val canWrite: Boolean
        get() = host.activity.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    /** Where the service stands right now. */
    fun state(): ServiceState = ServiceState.of(FrameXStatus.snapshot.serviceOn, isListed())

    private fun isListed(): Boolean =
        try {
            ServiceList.contains(
                AndroidSettings.Secure.getString(
                    host.activity.contentResolver,
                    AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ),
                Protocol.SERVICE_COMPONENT,
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Screens: could not read the accessibility settings", e)
            false
        }

    /** Makes [row] say where the service stands: a tick or a cross, and what it means. */
    fun describe(row: Row, state: ServiceState) {
        val context = host.activity
        row.mark = if (state == ServiceState.ON) Mark.TICK else Mark.CROSS
        row.title = context.getString(
            when (state) {
                ServiceState.ON -> R.string.ui_service_on
                ServiceState.STUCK -> R.string.ui_service_stuck
                ServiceState.OFF -> R.string.ui_service_off
            },
        )
        row.summary = when (state) {
            ServiceState.ON -> null
            ServiceState.STUCK -> context.getString(R.string.ui_service_stuck_summary)
            ServiceState.OFF -> context.getString(R.string.ui_service_off_summary)
        }
    }

    /**
     * Opens Android's accessibility settings. Some TV builds have no such page to open; the
     * viewer is then told where to find it.
     */
    fun openSettings() {
        try {
            host.activity.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Screens: this projector has no accessibility settings page to open", e)
            host.say(host.activity.getString(R.string.ui_service_no_settings))
        }
    }

    /**
     * Switches the zoom service on by adding it to Android's list of accessibility services that
     * are on. Needs [canWrite]. What comes of it shows by itself when the service connects; when
     * Android refuses, or nothing happens, the viewer is told what to do instead.
     */
    fun turnOn() {
        if (busy) return
        busy = true
        waiting = false
        host.cancel(slowStart)
        host.say(host.activity.getString(R.string.ui_service_turning_on))
        val resolver = host.activity.applicationContext.contentResolver
        host.background("switch the zoom service on", { write(resolver) }) { written ->
            busy = false
            when {
                FrameXStatus.snapshot.serviceOn -> host.say(null)
                written == true -> {
                    waiting = true
                    host.later(SLOW_START_MS, slowStart)
                }
                else -> host.say(host.activity.getString(R.string.ui_service_not_allowed))
            }
        }
    }

    /** The zoom service reported a change: when it is the one that was waited for, the waiting ends. */
    fun onStatus(snapshot: FrameXStatus.Snapshot) {
        if (waiting && snapshot.serviceOn) {
            waiting = false
            host.cancel(slowStart)
            host.say(null)
        }
    }

    /** The screen is going away: nothing is waited for any more. */
    fun stop() {
        waiting = false
        host.cancel(slowStart)
    }

    /**
     * Writes the settings, on a background thread. Returns true when Android took them; throws
     * when the app is not allowed to.
     */
    private fun write(resolver: ContentResolver): Boolean {
        val key = AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val component = Protocol.SERVICE_COMPONENT
        val before = AndroidSettings.Secure.getString(resolver, key)
        if (ServiceList.contains(before, component)) {
            // On in the settings, yet not running: Android starts a service only when the list
            // changes, so take it out for a moment and put it back.
            AndroidSettings.Secure.putString(resolver, key, ServiceList.without(before, component))
            pause(RESTART_PAUSE_MS)
        }
        // Read again: another service may have been switched on or off in the meantime.
        val now = AndroidSettings.Secure.getString(resolver, key)
        val listed = AndroidSettings.Secure.putString(resolver, key, ServiceList.with(now, component))
        val enabled = AndroidSettings.Secure.putInt(resolver, AndroidSettings.Secure.ACCESSIBILITY_ENABLED, 1)
        return listed && enabled
    }

    /** Waits, and carries on when woken early: the service must never be left out of the list. */
    private fun pause(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private companion object {
        /** Long enough for Android to notice that the service left the list. */
        const val RESTART_PAUSE_MS = 600L

        /** A service that has not connected after this long is not going to. */
        const val SLOW_START_MS = 6_000L
    }
}
