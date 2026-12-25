package com.isa.framextv.adb

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.isa.framextv.engine.HelperClient
import com.isa.framextv.helper.Protocol
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * What starting the helper needs from the real device: the link to the helper, what is remembered
 * between restarts, and wireless debugging. Everything that waits is meant for a background thread.
 */
internal class DeviceHost(
    private val context: Context,
    private val helper: HelperClient,
    /** True while somebody is watching the start in progress, so questions on screen are expected. */
    private val viewerPresent: () -> Boolean,
) : StartHost {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val switch = WirelessSwitch(Setting())

    override val sdk: Int get() = Build.VERSION.SDK_INT

    override val apkPath: String get() = context.packageCodePath

    override var paired: Boolean
        get() = prefs.getBoolean(KEY_PAIRED, false)
        set(value) {
            // Written at once, not later: the next thing that happens may be the projector being switched off.
            val saved = prefs.edit().putBoolean(KEY_PAIRED, value).commit()
            if (!saved) note("could not save whether Android knows this app's key")
        }

    override fun helperReachable(): Boolean {
        if (helper.isConnected && answersNow()) return true
        val tried = CountDownLatch(1)
        helper.connect { tried.countDown() }
        tried.await(CONNECT_WAIT_MS, TimeUnit.MILLISECONDS)
        if (helper.isConnected) return true
        // A helper can be running whose token this app has lost (the app's data was cleared,
        // say). The try above has asked it to announce itself again, which takes a moment.
        // Nothing listening on its port means there is no such helper to wait for.
        if (!somethingListensOn(Protocol.DEFAULT_PORT)) return false
        return awaitLink(ANNOUNCE_WAIT_MS)
    }

    override fun awaitHelper(timeoutMs: Long): Boolean = awaitLink(timeoutMs)

    override val cameInWireless: Boolean get() = prefs.getBoolean(KEY_WIRELESS, false)

    override fun letIn(wireless: Boolean) {
        if (cameInWireless != wireless) prefs.edit().putBoolean(KEY_WIRELESS, wireless).commit()
        if (wireless) switch.worked()
    }

    override fun wirelessDebugging(): Wireless = switch.turnOn(viewerPresent())

    override fun noWirelessPort() = switch.noPort()

    override fun searchWirelessPort(): PortSearch = WirelessPortSearch(context, ::note).also { it.start() }

    override fun note(message: String) {
        Log.i(TAG, message)
    }

    /**
     * Asks the helper for a sign of life over a link that looks up. A link only shows that the
     * other end has gone when something is sent over it, so "connected" alone can be out of date,
     * and then the helper would be reported as running when it is not.
     */
    private fun answersNow(): Boolean {
        val heard = CountDownLatch(1)
        val reply = AtomicReference<String?>()
        helper.request(SIGN_OF_LIFE) { line ->
            reply.set(line)
            heard.countDown()
        }
        // No word either way in time: go by what the link itself says.
        if (!heard.await(CONNECT_WAIT_MS, TimeUnit.MILLISECONDS)) return helper.isConnected
        // Any answer will do. Without a helper there is none at all.
        return reply.get() != null
    }

    /**
     * Waits up to [timeoutMs] for the link to the helper to stand. The helper says by itself when
     * it is up; trying to reach it now and then as well covers an announcement that got lost.
     */
    private fun awaitLink(timeoutMs: Long): Boolean {
        val up = CountDownLatch(1)
        val listener = HelperClient.Listener { connected -> if (connected) up.countDown() }
        helper.addListener(listener)
        try {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (!helper.isConnected) {
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0) return false
                helper.connect()
                up.await(minOf(left, RETRY_MS), TimeUnit.MILLISECONDS)
            }
            return true
        } finally {
            helper.removeListener(listener)
        }
    }

    private fun somethingListensOn(port: Int): Boolean =
        try {
            Socket().use { it.connect(InetSocketAddress(Protocol.LOOPBACK, port), PROBE_MS) }
            true
        } catch (e: IOException) {
            false
        }

    /** Android's own switch for wireless debugging, and what bears on it. */
    private inner class Setting : WirelessSwitch.Device {
        override fun isOn(): Boolean? =
            try {
                Settings.Global.getInt(context.contentResolver, WIRELESS_DEBUGGING, 0) == 1
            } catch (e: SecurityException) {
                // Kept from apps on this Android version.
                null
            }

        override fun maySwitch(): Boolean =
            context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

        override fun switchOn(): Boolean =
            try {
                val written = Settings.Global.putInt(context.contentResolver, WIRELESS_DEBUGGING, 1)
                if (!written) note("Android did not take the switch for wireless debugging")
                written
            } catch (e: SecurityException) {
                note("could not switch wireless debugging on: ${e.message}")
                false
            }

        override fun onNetwork(): Boolean = LocalAddresses.onNetwork(LocalAddresses.current())

        // The one other way to ask is to be told of every change, which is more than one look needs.
        @Suppress("DEPRECATION")
        @SuppressLint("MissingPermission")
        override fun onWifi(): Boolean? =
            try {
                context.getSystemService(ConnectivityManager::class.java)?.let { networks ->
                    networks.allNetworks.any {
                        networks.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                    }
                }
            } catch (e: SecurityException) {
                // Without the permission ACCESS_NETWORK_STATE there is no telling.
                null
            }

        override var refusedUnseen: Boolean
            get() = prefs.getBoolean(KEY_WIRELESS_REFUSED, false)
            set(value) {
                prefs.edit().putBoolean(KEY_WIRELESS_REFUSED, value).commit()
            }

        override fun note(message: String) = this@DeviceHost.note(message)
    }

    private companion object {
        const val TAG = "FrameX"
        const val PREFS = "adb"
        const val KEY_PAIRED = "paired"
        const val KEY_WIRELESS = "wireless"
        const val KEY_WIRELESS_REFUSED = "wireless_unseen_refused"

        /** The name of Android's switch for wireless debugging, which has no public constant. */
        const val WIRELESS_DEBUGGING = "adb_wifi_enabled"

        /** The helper's "are you there?" command (see [Protocol]). It changes nothing on screen. */
        const val SIGN_OF_LIFE = "PING"

        /** How long the first try to reach the helper may take. It answers within moments or not at all. */
        const val CONNECT_WAIT_MS = 5_000L

        /** How long a running helper gets to announce itself again. */
        const val ANNOUNCE_WAIT_MS = 2_500L

        /** How often to try reaching the helper while waiting for it. */
        const val RETRY_MS = 1_000L

        /** How long to knock on the helper's port. On this very device the answer is immediate. */
        const val PROBE_MS = 300
    }
}
