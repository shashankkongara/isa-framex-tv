package com.isa.framextv.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Finds the port of this device's wireless debugging. Android picks a new port every time wireless
 * debugging is switched on and announces it on the network the way printers and speakers announce
 * themselves (as a service of the type [SERVICE_TYPE]); this listens for that announcement.
 *
 * Other devices on the same network announce theirs too, so an announcement only counts when it
 * leads back to this device.
 *
 * [start], [next] and [close] are called from one background thread; Android's answers come in on
 * a thread of its own.
 */
internal class WirelessPortSearch(context: Context, private val note: (String) -> Unit) : PortSearch {

    private val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val lock = Any()

    /** Ports found and not handed out yet. [NONE] in it means that no more will come. */
    private val found = LinkedBlockingQueue<Int>()

    /** Announcements waiting for their details to be asked. Guarded by [lock]. */
    private val waiting = ArrayDeque<NsdServiceInfo>()

    /** Ports handed out already; an announcement is often heard more than once. Guarded by [lock]. */
    private val seen = HashSet<Int>()

    /** The one request for details that is out. Android before 14 takes one at a time. Guarded by [lock]. */
    private var asking: Details? = null

    /** Guarded by [lock]. */
    private var listening = false

    /** Guarded by [lock]. */
    private var closed = false

    private val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit

        override fun onDiscoveryStopped(serviceType: String) = Unit

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = guarded {
            // Android has dropped the listener by itself, so there is nothing to stop later.
            synchronized(lock) { listening = false }
            giveUp("the search for wireless debugging did not start (error $errorCode)")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = guarded {
            note("the search for wireless debugging did not stop cleanly (error $errorCode)")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) = guarded {
            synchronized(lock) { if (!closed) waiting.addLast(serviceInfo) }
            askNext()
        }

        // A port that has gone shows soon enough: nothing answers on it.
        override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
    }

    /** Starts listening for announcements. */
    fun start() {
        val manager = nsd
        if (manager == null) {
            giveUp("this device has no service discovery")
            return
        }
        synchronized(lock) {
            if (closed || listening) return
            listening = true
        }
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: RuntimeException) {
            synchronized(lock) { listening = false }
            giveUp("the search for wireless debugging did not start: $e")
        }
    }

    override fun next(timeoutMs: Long): Int? {
        val port = found.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: return null
        if (port == NONE) {
            // Left in place for whoever asks next: the answer stays the same.
            found.offer(NONE)
            return null
        }
        return port
    }

    override fun close() {
        val manager = nsd
        val stopListening: Boolean
        val open: Details?
        synchronized(lock) {
            if (closed) return
            closed = true
            stopListening = listening
            listening = false
            open = asking
            asking = null
            waiting.clear()
        }
        if (manager == null) return
        if (stopListening) {
            try {
                manager.stopServiceDiscovery(listener)
            } catch (e: IllegalArgumentException) {
                // Android had already let go of the listener.
            }
        }
        // Before Android 14 a request for details cannot be taken back; its late answer is ignored.
        if (open != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                manager.stopServiceResolution(open)
            } catch (e: IllegalArgumentException) {
                // It was answered in the meantime.
            }
        }
    }

    /** Asks Android where the next waiting announcement comes from, unless a question is still out. */
    private fun askNext() {
        val manager = nsd ?: return
        val service: NsdServiceInfo
        val request: Details
        synchronized(lock) {
            if (closed || asking != null) return
            service = waiting.removeFirstOrNull() ?: return
            request = Details()
            asking = request
        }
        try {
            // The newer way to ask exists only from Android 14 on; this one works on every version.
            @Suppress("DEPRECATION")
            manager.resolveService(service, request)
        } catch (e: RuntimeException) {
            note("could not look up a wireless debugging announcement: $e")
            answered(request)
        }
    }

    private fun answered(request: Details) {
        synchronized(lock) { if (asking === request) asking = null }
        askNext()
    }

    /** Takes the port of an announcement when it is this device's own. */
    private fun consider(service: NsdServiceInfo) {
        val port = service.port
        if (port !in 1..MAX_PORT || !LocalAddresses.anyIsOwn(addressesOf(service), LocalAddresses.current())) return
        synchronized(lock) {
            if (closed || !seen.add(port)) return
        }
        found.offer(port)
    }

    private fun addressesOf(service: NsdServiceInfo): List<InetAddress> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            service.hostAddresses
        } else {
            @Suppress("DEPRECATION")
            listOfNotNull(service.host)
        }

    /** Ends the search early: [next] answers "none" from now on instead of waiting. */
    private fun giveUp(why: String) {
        note(why)
        found.offer(NONE)
    }

    /** Runs what Android calls back. Nothing thrown in there may get back into Android's own thread. */
    private fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: RuntimeException) {
            note("the search for wireless debugging hit a problem: $e")
        }
    }

    /** One request for the details (address and port) of an announcement. Each request needs a listener of its own. */
    private inner class Details : NsdManager.ResolveListener {
        override fun onServiceResolved(serviceInfo: NsdServiceInfo) = guarded {
            try {
                consider(serviceInfo)
            } finally {
                answered(this)
            }
        }

        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = guarded {
            answered(this)
        }
    }

    private companion object {
        /** The name under which Android announces the port of wireless debugging. */
        const val SERVICE_TYPE = "_adb-tls-connect._tcp"
        const val MAX_PORT = 65_535

        /** Stands in the queue for "no port will come". */
        const val NONE = -1
    }
}
