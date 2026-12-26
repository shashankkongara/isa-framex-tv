package com.isa.framextv.boot

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import com.isa.framextv.data.Settings
import com.isa.framextv.helper.Protocol
import com.isa.framextv.ui.ServiceList
import android.provider.Settings as AndroidSettings

/**
 * Brings the zoom service back after a restart when the projector's own software has dropped it
 * from Android's list of accessibility services that are on.
 *
 * A viewer who switches the service off must be left in peace, so the service says when it starts
 * and when it stops, and only one that was still wanted at the end is put back.
 */
internal object ServiceKeeper {
    private const val TAG = "FrameX"

    /** The name under which [Settings.flag] keeps whether the service is wanted. */
    private const val WANTED = "service_wanted"

    /** The name under which [Settings.text] keeps the restart (Android counts them) since which the service last ran. */
    private const val RAN_IN_BOOT = "service_boot"

    /** The zoom service is running, so it is wanted. */
    fun serviceStarted(context: Context) {
        val settings = Settings.get(context)
        if (settings.flag(WANTED) != true) settings.setFlag(WANTED, true)
        val boot = boot(context)
        if (boot != null && boot != settings.text(RAN_IN_BOOT)) settings.setText(RAN_IN_BOOT, boot)
    }

    /**
     * Android has let go of the zoom service. When it is no longer in the list, it was switched off
     * on purpose; when it still is, this is only an update of the app or Android itself stopping.
     */
    fun serviceStopped(context: Context) {
        try {
            if (!ServiceList.contains(read(context), Protocol.SERVICE_COMPONENT)) {
                Settings.get(context).setFlag(WANTED, false)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not read whether the zoom service was switched off", e)
        }
    }

    /** False once the viewer has switched the zoom service off. */
    fun isWanted(context: Context): Boolean = Settings.get(context).flag(WANTED) != false

    /** Switches the zoom service back on if it is wanted, missing from the list, and the app may do so. */
    fun bringBack(context: Context) {
        try {
            val may = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
            if (may != PackageManager.PERMISSION_GRANTED) return
            val settings = Settings.get(context)
            val list = listToWrite(settings.flag(WANTED), read(context)) ?: return
            if (wasStopped(ranIn = settings.text(RAN_IN_BOOT), now = boot(context))) {
                settings.setFlag(WANTED, false)
                Log.i(TAG, "the zoom service was stopped by force; it stays off until it is switched on again")
                return
            }
            val resolver = context.contentResolver
            AndroidSettings.Secure.putString(resolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list)
            AndroidSettings.Secure.putInt(resolver, AndroidSettings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "the zoom service was gone after the restart; switched it back on")
        } catch (e: RuntimeException) {
            // Without having read the list nothing is written: it holds other apps' services too.
            Log.w(TAG, "could not switch the zoom service back on", e)
        }
    }

    /** The list with the zoom service put back, or null when [list] is to be left as it is. */
    fun listToWrite(wanted: Boolean?, list: String?): String? =
        if (wanted != true || ServiceList.contains(list, Protocol.SERVICE_COMPONENT)) {
            null
        } else {
            ServiceList.with(list, Protocol.SERVICE_COMPONENT)
        }

    /**
     * True when the service ran since the last restart ([ranIn] and [now] are the same one) and is
     * missing all the same. Nothing at a restart took it away then: somebody pressed "Force stop",
     * which ends the app without a word and has to hold.
     */
    fun wasStopped(ranIn: String?, now: String?): Boolean = now != null && now == ranIn

    /** Which restart this is, or null when Android does not say. */
    private fun boot(context: Context): String? =
        AndroidSettings.Global.getInt(context.contentResolver, AndroidSettings.Global.BOOT_COUNT, -1)
            .takeIf { it >= 0 }?.toString()

    private fun read(context: Context): String? = AndroidSettings.Secure.getString(
        context.contentResolver,
        AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    )
}
