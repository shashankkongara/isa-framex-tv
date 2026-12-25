package com.isa.framextv.adb

import com.isa.framextv.adb.AdbException.Kind
import com.isa.framextv.helper.Protocol
import java.io.Closeable

/**
 * What starting the helper needs from the device it runs on. Kept behind an interface so that the
 * steps themselves ([StartFlow]) can be tried out without a device.
 */
internal interface StartHost {
    /** Android's API level. */
    val sdk: Int

    /** Path of the installed APK, which the helper's classes are loaded from. */
    val apkPath: String

    /** Kept across restarts: Android has accepted this app's key at least once. */
    var paired: Boolean

    /** Kept across restarts: the last time this app was let in, it was through wireless debugging. */
    val cameInWireless: Boolean

    /** True when the helper answers already, so there is nothing to start. May take a few seconds. */
    fun helperReachable(): Boolean

    /** Waits up to [timeoutMs] for the helper that was just started to answer. */
    fun awaitHelper(timeoutMs: Long): Boolean

    /** The bridge has just let this app in, through wireless debugging or ([wireless] false) the classic port. */
    fun letIn(wireless: Boolean)

    /** Makes sure wireless debugging is on, switching it on when the app is allowed to. */
    fun wirelessDebugging(): Wireless

    /** Wireless debugging was thought to be on, but its port did not turn up. */
    fun noWirelessPort()

    /** Starts looking for the port that wireless debugging listens on. The caller closes the result. */
    fun searchWirelessPort(): PortSearch

    /** Takes one line for the log. */
    fun note(message: String)
}

/** Where [StartHost.wirelessDebugging] left Android's switch for wireless debugging. */
internal enum class Wireless {
    /** Off, and it has to stay off; the reason is in the log. */
    OFF,

    /** On already, or there is no telling. */
    ON,

    /** Switched on just now. Android may first ask whether to allow it on this Wi-Fi network. */
    SWITCHED_ON,
}

/** A running search for the port of this device's wireless debugging. */
internal interface PortSearch : Closeable {
    /** The next port found, or null when [timeoutMs] pass without one. */
    fun next(timeoutMs: Long): Int?

    /** Stops the search. */
    override fun close()
}

/**
 * What a shell command printed and the exit status it ended with. The debug bridge's plain shell
 * service does not report a status, so the command is given one more line that prints it.
 */
internal class ShellResult(
    /** Everything the command printed, without the status line. */
    val output: String,
    /** The exit status, or null when the status line is missing. */
    val status: Int?,
) {
    /** True when the command reported success. */
    val ok: Boolean get() = status == 0

    companion object {
        private const val MARK = "framex-status="

        /** [command] with the line added that prints its exit status. */
        fun withStatus(command: String): String = "$command; echo $MARK\$?"

        /** Takes apart what a command made with [withStatus] printed. */
        fun parse(printed: String): ShellResult {
            val at = printed.lastIndexOf(MARK)
            if (at < 0) return ShellResult(printed.trim(), null)
            val status = printed.substring(at + MARK.length).trim().toIntOrNull()
            return ShellResult(printed.substring(0, at).trim(), status)
        }
    }
}

/**
 * One attempt to start the helper through Android's debug bridge, from finding the bridge to
 * hearing from the helper. [run] does the work on the calling thread and says how it ended;
 * [cancel] may be called from any other thread.
 *
 * The steps:
 *  1. Nothing to do if the helper answers already, unless it was started from a computer and
 *     Android has yet to be asked about this app's key: without that the app could not start the
 *     helper after a restart, so a viewer who is there is asked now.
 *  2. Find the bridge: on the classic port, or, where nothing listens there and Android is 11 or
 *     later, on the port of wireless debugging.
 *  3. Prove who this app is. When Android does not know the key yet, [mayAsk] decides whether the
 *     viewer may be asked; that is only possible on the classic port.
 *  4. Run the one-time set-up commands, start the helper, and wait for it to answer.
 *  5. If the viewer had to be asked, find out whether they said yes for always or only for now.
 */
internal class StartFlow(
    private val host: StartHost,
    private val keys: AdbKeyStore,
    private val mayAsk: () -> Boolean,
    private val onPhase: (Phase) -> Unit,
    private val classicPort: Int = CLASSIC_PORT,
    private val timing: AdbConnection.Timing = AdbConnection.Timing(),
    private val saveMs: Long = SAVE_MS,
) {

    /** Where an attempt has got to. */
    enum class Phase {
        /** Looking for the bridge. */
        CONNECTING,

        /** Still looking; Android may be asking the viewer whether to allow wireless debugging on this network. */
        WAITING_FOR_WIRELESS,

        /** Android is asking the viewer whether to allow this app's key. */
        WAITING_FOR_ALLOW,

        /** Let in; running the commands. */
        STARTING,
    }

    /** How an attempt ended. */
    enum class Outcome(
        /** True when the helper is running. */
        val worked: Boolean = false,
    ) {
        /** The helper answers. */
        DONE(worked = true),

        /** The helper answers, but the viewer allowed the key only for now, so it is unknown again after a restart. */
        ALLOWED_ONCE(worked = true),

        /** The helper was running already, and there was no way to get this app's key allowed. */
        RUNNING_WITHOUT_KEY(worked = true),

        /** No debug bridge listens on the classic port, and wireless debugging is not there to try. */
        NO_BRIDGE,

        /** Wireless debugging is switched on, but its port did not turn up or did not answer. */
        WIRELESS_SILENT,

        /** The viewer was asked and said no, or did not say yes in time. */
        NOT_ALLOWED,

        /** Android does not know the key (any more) and the viewer could not be asked. */
        KEY_REFUSED,

        /** Wireless debugging turned the key down; it cannot ask the viewer. */
        WIRELESS_KEY_UNKNOWN,

        /** The bridge was there but the conversation with it broke down. */
        BRIDGE_FAILED,

        /** The start command ran, and the helper never answered. */
        HELPER_SILENT,

        /** [cancel] was called. */
        STOPPED,
    }

    @Volatile
    private var cancelled = false

    @Volatile
    private var connection: AdbConnection? = null

    @Volatile
    private var runner: Thread? = null

    /** The viewer has closed Android's question without saying yes. */
    @Volatile
    private var declined = false

    /** True while Android's question about this app's key is with the viewer. */
    @Volatile
    var isAsking = false
        private set

    /** Wireless debugging was on (or was switched on) and its port was looked for. */
    private var wirelessTried = false

    /** The port on which the viewer had to be asked, if they were. */
    private var askedOn: Int? = null

    /** Makes the attempt. Blocks until it has ended one way or another; never throws. */
    fun run(): Outcome {
        runner = Thread.currentThread()
        return try {
            val outcome = attempt()
            if (cancelled && !outcome.worked) stopped() else outcome
        } catch (e: AdbException) {
            if (cancelled) {
                stopped()
            } else {
                host.note("debug bridge: ${e.kind}: ${e.message}")
                outcomeOf(e.kind)
            }
        } catch (e: InterruptedException) {
            stopped()
        } catch (e: Exception) {
            host.note("start failed: $e")
            if (cancelled) stopped() else Outcome.BRIDGE_FAILED
        } finally {
            runner = null
            // The interrupt cancel() may have sent was for this attempt, not for whatever the thread does next.
            Thread.interrupted()
        }
    }

    /** Gives up: closes the connection in use and wakes the running thread out of any wait. */
    fun cancel() {
        cancelled = true
        connection?.cancel()
        runner?.interrupt()
    }

    /**
     * The question has gone from the screen and nothing came of it, so the answer was no. The
     * bridge does not pass a no on; without this the attempt would wait for its time to run out.
     */
    fun decline() {
        if (!isAsking) return
        declined = true
        cancel()
    }

    private fun stopped(): Outcome = if (declined) Outcome.NOT_ALLOWED else Outcome.STOPPED

    private fun attempt(): Outcome {
        onPhase(Phase.CONNECTING)
        val up = host.helperReachable()
        if (up && (host.paired || !mayAsk())) return Outcome.DONE
        val loaded = keys.loadOrCreate()
        // A key made just now is one Android has never seen, whatever was remembered about an older one.
        if (loaded.fresh && host.paired) host.paired = false
        val bridge = try {
            open(loaded.key)
        } catch (e: AdbException) {
            if (!up || cancelled || e.kind == Kind.NOT_ALLOWED) throw e
            host.note("the helper runs, but the key was not allowed: ${e.kind}: ${e.message}")
            null
        }
        if (bridge == null) {
            return when {
                up -> Outcome.RUNNING_WITHOUT_KEY
                wirelessTried -> Outcome.WIRELESS_SILENT
                else -> Outcome.NO_BRIDGE
            }
        }
        try {
            host.letIn(wireless = bridge.secure)
            if (!host.paired) host.paired = true
            // A helper that runs already is left alone: a new one would take its place in the middle of a film.
            if (!up) {
                onPhase(Phase.STARTING)
                for (command in Protocol.SETUP_COMMANDS) setUp(bridge, command)
                bridge.shell(Protocol.launchCommand(host.apkPath), COMMAND_MS)
            }
            val forGood = askedOn?.let { allowedForGood(loaded.key, it) } ?: true
            if (!forGood) {
                host.note("the key was allowed for now only")
                host.paired = false
            }
            return when {
                !up && !host.awaitHelper(HELPER_WAIT_MS) -> Outcome.HELPER_SILENT
                forGood -> Outcome.DONE
                else -> Outcome.ALLOWED_ONCE
            }
        } finally {
            connection = null
            bridge.close()
        }
    }

    /**
     * Android passes on a yes, but not whether "Always allow" was ticked. So this knocks once more
     * on [port] and sees whether the key alone is enough. Android writes its list of keys a moment
     * after the answer, so a refusal only counts once [saveMs] have passed.
     */
    private fun allowedForGood(key: AdbKey, port: Int): Boolean {
        val deadline = System.nanoTime() + saveMs * NANOS_PER_MS
        while (true) {
            try {
                connect(key, port, ask = { false })?.close()
                return true
            } catch (e: AdbException) {
                if (cancelled) throw e
                // Any other trouble says nothing about the key.
                if (e.kind != Kind.KEY_REFUSED) return true
            }
            if (System.nanoTime() >= deadline) return false
            Thread.sleep(SAVE_POLL_MS)
        }
    }

    /** A proven connection to the bridge, or null when there is no way in. */
    private fun open(key: AdbKey): AdbConnection? =
        try {
            findWayIn(key)
        } catch (e: AdbException) {
            // Android turned the key down, so what was remembered about it is no longer true.
            if ((e.kind == Kind.KEY_REFUSED || e.kind == Kind.TLS_REFUSED) && host.paired) host.paired = false
            throw e
        }

    private fun findWayIn(key: AdbKey): AdbConnection? {
        try {
            connect(key, classicPort)?.let { return it }
        } catch (e: AdbException) {
            // Where the bridge was last found through wireless debugging, the classic port is closed
            // and any app may listen there. What such a stranger says about the key means nothing.
            if (cancelled || e.kind == Kind.NOT_ALLOWED || !host.cameInWireless) throw e
            host.note("no way in on port $classicPort, trying wireless debugging: ${e.kind}: ${e.message}")
        }
        // Nothing of use on the classic port. Android 11 and later have a second door.
        if (host.sdk < WIRELESS_MIN_SDK) return null
        val wireless = host.wirelessDebugging()
        if (wireless == Wireless.OFF) return null
        wirelessTried = true
        // Somebody who has to read a question and tick a box first needs more time than Android does.
        val asked = wireless == Wireless.SWITCHED_ON && mayAsk()
        if (asked) onPhase(Phase.WAITING_FOR_WIRELESS)
        val found = host.searchWirelessPort().use { search ->
            openFirstFound(key, search, if (asked) SEARCH_ASKED_MS else SEARCH_MS)
        }
        if (found == null) host.noWirelessPort()
        return found
    }

    /** Tries the ports [search] turns up, until one lets this app in or [searchMs] are over. */
    private fun openFirstFound(key: AdbKey, search: PortSearch, searchMs: Long): AdbConnection? {
        val deadline = System.nanoTime() + searchMs * NANOS_PER_MS
        while (true) {
            val leftMs = (deadline - System.nanoTime()) / NANOS_PER_MS
            if (leftMs <= 0) return null
            val port = search.next(leftMs) ?: return null
            // An announcement can outlive the port it names. Then keep looking.
            connect(key, port)?.let { return it }
        }
    }

    /** A proven connection to the bridge on [port], or null when nothing listens there. Other failures are thrown. */
    private fun connect(key: AdbKey, port: Int, ask: () -> Boolean = mayAsk): AdbConnection? {
        val link = AdbConnection(key, timing, tlsAllowed = host.sdk >= TLS_MIN_SDK)
        connection = link
        var proven = false
        try {
            // cancel() may have looked for a connection to close a moment before this one existed.
            if (cancelled) throw AdbException(Kind.CANCELLED, "stopped")
            link.connect(Protocol.LOOPBACK, port)
            link.handshake(ask) {
                askedOn = port
                isAsking = true
                onPhase(Phase.WAITING_FOR_ALLOW)
            }
            // Which door it was is the first thing to know when a start is looked into later.
            val way = if (link.secure) "over TLS" else "the classic way"
            host.note("the debug bridge on port $port let this app in $way: ${link.banner.take(LOG_CHARS)}")
            proven = true
            return link
        } catch (e: AdbException) {
            if (e.kind == Kind.UNREACHABLE) return null
            throw e
        } finally {
            isAsking = false
            if (!proven) {
                connection = null
                link.close()
            }
        }
    }

    /** Runs one set-up command. A command that fails is noted and the rest go on: none depends on another. */
    private fun setUp(bridge: AdbConnection, command: String) {
        try {
            val result = ShellResult.parse(bridge.shell(ShellResult.withStatus(command), COMMAND_MS))
            if (!result.ok) {
                host.note("set-up step failed (status ${result.status}): $command: ${result.output.take(LOG_CHARS)}")
            }
        } catch (e: AdbException) {
            if (e.kind != Kind.SERVICE_REFUSED) throw e
            host.note("set-up step not run: $command")
        }
    }

    private fun outcomeOf(kind: Kind): Outcome = when (kind) {
        Kind.CANCELLED -> Outcome.STOPPED
        // Not reached in practice: a port where nothing listens is passed over, not reported.
        Kind.UNREACHABLE -> Outcome.NO_BRIDGE
        Kind.NOT_ALLOWED -> Outcome.NOT_ALLOWED
        Kind.KEY_REFUSED -> Outcome.KEY_REFUSED
        Kind.TLS_REFUSED -> Outcome.WIRELESS_KEY_UNKNOWN
        // Only the start command gets this far with a refusal; the set-up commands shrug it off.
        Kind.SERVICE_REFUSED -> Outcome.HELPER_SILENT
        Kind.TIMEOUT, Kind.TLS_FAILED, Kind.TLS_UNAVAILABLE, Kind.PROTOCOL, Kind.BROKEN -> Outcome.BRIDGE_FAILED
    }

    companion object {
        /** Where the debug bridge listens when "USB debugging" over the network is on. */
        const val CLASSIC_PORT = 5555

        /** Wireless debugging exists from Android 11 on. */
        private const val WIRELESS_MIN_SDK = 30

        /** The TLS version the bridge insists on exists from Android 10 on. */
        private const val TLS_MIN_SDK = 29

        /** How long to look for the port of wireless debugging. It is announced within seconds of being switched on. */
        private const val SEARCH_MS = 10_000L

        /** The same, when Android may first have to ask the viewer about the network. */
        private const val SEARCH_ASKED_MS = 60_000L

        /** How long Android gets to write down a key that was allowed for always, and how often to look. */
        private const val SAVE_MS = 3_000L
        private const val SAVE_POLL_MS = 300L

        /** The most one shell command may take. They take well under a second, except just after a restart. */
        private const val COMMAND_MS = 20_000L

        /** How long the helper gets to come up and answer. It takes seconds at most, except just after a restart. */
        private const val HELPER_WAIT_MS = 20_000L

        private const val LOG_CHARS = 200
        private const val NANOS_PER_MS = 1_000_000L
    }
}
