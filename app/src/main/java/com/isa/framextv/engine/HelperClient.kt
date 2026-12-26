package com.isa.framextv.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.isa.framextv.helper.Protocol
import java.util.concurrent.CopyOnWriteArraySet

/** Where the app keeps the port and token its helper announced. */
internal object HelperStore {
    private const val PREFS = "helper"

    /** Remembers what the helper announced. Readable at once from any thread; written to disk in the background. */
    fun save(context: Context, port: Int, token: String, version: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("port", port).putString("token", token).putInt("version", version).apply()
    }

    /** The port the helper last announced, or the usual one if it never announced. */
    fun port(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("port", Protocol.DEFAULT_PORT)

    /** The token the helper last announced, or null if it never announced. */
    fun token(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("token", null)
}

/**
 * Receives the helper's announcement. The manifest restricts senders to holders of
 * android.permission.DUMP, which the shell user has and ordinary apps do not.
 */
class HelperAnnounceReceiver : BroadcastReceiver() {

    /** Stores the announced port and token, then lets the client connect with them. */
    override fun onReceive(context: Context, intent: Intent) {
        try {
            if (intent.action == Protocol.ACTION_ZOOM_OFF) {
                HelperClient.get(context).onZoomTakenOff()
                return
            }
            if (intent.action != Protocol.ACTION_ANNOUNCE) return
            val token = intent.getStringExtra(Protocol.EXTRA_TOKEN) ?: return
            if (!TOKEN_SHAPE.matches(token)) return
            val port = intent.getIntExtra(Protocol.EXTRA_PORT, Protocol.DEFAULT_PORT)
            if (port !in 1024..65535) return
            HelperStore.save(context, port, token, intent.getIntExtra(Protocol.EXTRA_VERSION, 0))
            Log.i(HelperClient.TAG, "helper announced on port $port")
            HelperClient.get(context).onAnnounced()
        } catch (t: Throwable) {
            // A broken broadcast must not take the app down. The next announcement gets another chance.
            Log.w(HelperClient.TAG, "could not take the helper's announcement", t)
        }
    }

    private companion object {
        val TOKEN_SHAPE = Regex("[0-9a-f]{32}")
    }
}

/**
 * The app's connection to its helper process.
 *
 * Three connections are kept. Zoom commands (and everything else that is answered at once) share
 * one, so they reach the helper in the order they were sent. Shell tasks and key presses, which
 * can take seconds inside the helper, use a second one, so a slow task never holds up a zoom or
 * the heartbeat that keeps a zoom alive. The third waits for news of a film that opens.
 *
 * [isConnected] and [displayInfo] tell about the first of the two. They only change on the main
 * thread, in the same step in which the listeners are told, so code on the main thread never sees
 * a state its listener has not heard about yet. All callbacks arrive on the main thread.
 *
 * The link is watched all the time, not only while something is sent: when the helper goes away,
 * [isConnected] turns false within moments. When a helper comes back with a new token, its
 * announcement reconnects the link; a helper that is running but unknown is asked to announce
 * itself again.
 */
class HelperClient private constructor(private val app: Context) {

    /** Hears about the link to the helper. */
    fun interface Listener {
        /**
         * Called on the main thread when the link to the helper comes up or goes down, and once more
         * with true when the helper finds the video chip only after the link came up.
         */
        fun onHelperLinkChanged(connected: Boolean)
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    private val zoomLane = HelperChannel(
        name = "framex-helper",
        primary = true,
        address = ::address,
        onLink = ::onLink,
    )

    private val taskLane = HelperChannel(
        name = "framex-helper-tasks",
        primary = false,
        address = ::address,
    )

    private val newsLane = HelperChannel(
        name = "framex-helper-news",
        primary = false,
        address = ::address,
    )

    /** Asks a helper that has not found the video chip again, and tells the listeners once it has. */
    private val filmCheck = FilmCheck(
        clock = MainScheduler,
        ask = { onReply -> request("INFO", onReply) },
        // Not through onLink: posted once more, it could overtake the news that the link has gone.
        onFound = { info -> linkIs(true, info) },
    )

    /** True while the helper is running and linked. Changes only on the main thread. */
    @Volatile
    var isConnected = false
        private set

    /**
     * What the helper said about the display when the link last came up, or when it found the video
     * chip after that, for example "logical=1920x1080 physical=3840x2160 rotation=0 display=1".
     * Kept while the link is down.
     */
    @Volatile
    var displayInfo: String? = null
        private set

    /**
     * This client as the display engines see it. There is one, so the two engines also share the
     * one record of what the helper is showing.
     */
    internal val link: HelperLink = object : HelperLink {
        override val isConnected: Boolean get() = this@HelperClient.isConnected
        override val displayInfo: String? get() = this@HelperClient.displayInfo
        override val zoomLedger = HelperZoomLedger()
        override fun request(line: String, onReply: (String?) -> Unit) = this@HelperClient.request(line, onReply)
        override fun nowMs(): Long = MainScheduler.nowMs()
        override fun text(id: Int): String = app.getString(id)
    }

    /**
     * Adds a listener for changes of the link. It is not called for the state as it is now: read
     * [isConnected] for that. Returns false if it was already added.
     */
    fun addListener(listener: Listener): Boolean = listeners.add(listener)

    /** Removes a listener. Returns false if it was not there. */
    fun removeListener(listener: Listener): Boolean = listeners.remove(listener)

    /**
     * Sends one command, connecting first if the link is down. [onReply] gets the reply line on
     * the main thread, or null if the helper could not be reached or did not answer in time. A
     * [line] that cannot be sent as one command is answered with "ERR ..." without being sent.
     */
    fun request(line: String, onReply: ((String?) -> Unit)? = null) {
        val problem = HelperWire.problemWith(line)
        if (problem != null) {
            Log.w(TAG, "not sent to the helper: $problem")
            deliver(onReply, "ERR $problem")
            return
        }
        val lane = when {
            HelperWire.isNews(line) -> newsLane
            HelperWire.isTask(line) -> taskLane
            else -> zoomLane
        }
        lane.request(line, HelperWire.replyTimeoutMs(line)) { reply -> deliver(onReply, reply) }
    }

    /**
     * Tries to reach the helper now. Use after it has been started, and from time to time while it
     * is wanted. [onDone] gets the result on the main thread, after [isConnected] has been updated
     * and the listeners have been told.
     */
    fun connect(onDone: ((Boolean) -> Unit)? = null) {
        zoomLane.connect { ok -> deliver(onDone, ok) }
    }

    /**
     * A helper announced itself. If it is the one already linked, nothing changes; if it is a new
     * one, the link moves to it.
     */
    internal fun onAnnounced() {
        zoomLane.connect { }
    }

    /** The display was made whole from outside while no helper is linked. Main thread. */
    internal fun onZoomTakenOff() {
        // With a helper linked the record is about that one, and it knows best.
        if (isConnected || !link.zoomLedger.mayHoldZoom) return
        link.zoomLedger.displayIsWhole()
        // The listeners look at the record again; for them nothing else has changed.
        onLink(false, null)
    }

    private fun address() = HelperChannel.Address(HelperStore.port(app), HelperStore.token(app))

    /** Called on the zoom lane's thread. Hands the change to the main thread, where the state lives. */
    private fun onLink(up: Boolean, info: String?) {
        main.post { linkIs(up, info) }
    }

    /** Takes in the state of the link and tells the listeners. Main thread. */
    private fun linkIs(up: Boolean, info: String?) {
        if (up) displayInfo = info
        isConnected = up
        if (up) filmCheck.linked(info) else filmCheck.unlinked()
        for (listener in listeners) {
            try {
                listener.onHelperLinkChanged(up)
            } catch (t: Throwable) {
                Log.w(TAG, "a helper link listener failed", t)
            }
        }
    }

    private fun <T> deliver(callback: ((T) -> Unit)?, value: T) {
        if (callback == null) return
        main.post {
            try {
                callback(value)
            } catch (t: Throwable) {
                Log.w(TAG, "a helper callback failed", t)
            }
        }
    }

    companion object {
        /** The log tag of the whole app. */
        const val TAG = "FrameX"

        @Volatile
        private var instance: HelperClient? = null

        /** The one client of this process. */
        fun get(context: Context): HelperClient =
            instance ?: synchronized(this) {
                instance ?: HelperClient(context.applicationContext).also { instance = it }
            }
    }
}
