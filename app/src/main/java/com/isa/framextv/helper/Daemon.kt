package com.isa.framextv.helper

import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.system.Os
import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.FramePaceReader
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Opens the door the app knocks on. */
internal object Doorway {
    private const val BACKLOG = 8

    /**
     * Listens on [port], or on any free port when another app has taken that one: the app learns
     * the port from the announcement, so it need not be the usual one. Only on the loopback
     * address: nothing outside this device can reach the helper.
     */
    fun open(port: Int): ServerSocket = try {
        bind(port)
    } catch (e: IOException) {
        HelperLog.w("port $port is taken (${e.message}); using another one")
        bind(0)
    }

    private fun bind(port: Int): ServerSocket {
        val server = ServerSocket()
        try {
            // A worker that has just died can leave the port half closed for a moment.
            server.reuseAddress = true
            server.bind(InetSocketAddress(Protocol.LOOPBACK, port), BACKLOG)
        } catch (e: IOException) {
            runCatching { server.close() }
            throw e
        }
        return server
    }
}

/**
 * "Main worker": the server of the helper. It owns the display zoom and takes orders from the app
 * over a loopback socket (see [Protocol]). The supervisor ([Supervisor]) starts it and starts it
 * again if it dies.
 *
 * It keeps itself safe to leave running:
 *  - it starts from a clean projection, so a zoom left behind by a crash is taken off;
 *  - if it holds a zoom and the app goes quiet, it takes the zoom off on its own;
 *  - before it ends, for whatever reason it can still notice, it takes the zoom off;
 *  - it stops when its APK disappears (the app was updated or removed), when another helper has
 *    taken over, and when its supervisor has gone.
 */
internal class Daemon(private val usualPort: Int) {

    /** One connection. [trusted] turns true once it has shown the token. */
    private class Client(val socket: Socket) {
        @Volatile
        var trusted = false
    }

    private val self = Process.myPid()
    private val parent = runCatching { Os.getppid() }.getOrDefault(0)

    /** The supervisor's pid, or 0 when this worker was started by hand. */
    private val supervisor = if (Processes.look(parent) == Role.SUPERVISOR) parent else 0

    private val token = newToken()
    private val zoomer = Zoomer()
    private val meter = SpotMeter()
    private val truth = PathTruth()
    private val path = FastPath(truth = { truth.fast }, believe = truth::assume, ask = HisenseChip::ask)
    private val switch = PathSwitch(
        turn = path::turn,
        enlarge = { zoomer.set(Protocol.MODE_VIDEO, it, 0L) },
        shrink = { zoomer.reset(0L) },
        // From here on the film at its normal size lacks its outermost hair, so that taking a zoom off later costs no dark moment.
        brim = { zoomer.brimFilm(it, false) },
        shownFor = truth::shownFor,
        isFollowed = { truth.fast != null },
        isGone = { truth.isGone },
        nowMs = SystemClock::uptimeMillis,
    )
    private val signal = PatientSignal(SignalReader(path::isOn, HisenseChip::read))

    /** A Dolby Vision film is opening, see [EarlyPath]. */
    private val opening = Bulletin()
    private val early = EarlyPath(
        stream = path::stream,
        catchStart = path::catchStart,
        dropStart = path::dropStart,
        isHeld = { path.isHeld },
        prepare = path::prepare,
        release = path::release,
        brim = zoomer::brimFilm,
        opening = opening::set,
        nowMs = SystemClock::uptimeMillis,
    )
    private val earlyBell = Semaphore(0)
    private val lateness = Executors.newSingleThreadScheduledExecutor { Thread(it, "framex-late").apply { isDaemon = true } }
    private val streamLog = StreamLog { note ->
        truth.note(note)
        switch.note(note)
        if (early.note(note)) {
            earlyBell.release()
            lateness.schedule({ runCatching { early.coverWhenLate() } }, EarlyPath.LATE_MS, TimeUnit.MILLISECONDS)
        }
    }
    private val corners = CornerDesk { SystemClock.uptimeMillis() - lastHeard < Protocol.WATCHDOG_MS }
    private val kinds = KindSwitch()
    private val tuner = PictureTuner(HisenseChip::ask)
    private val apkPath = Apk.path()

    /** In the order they connected. Guarded by itself. */
    private val clients = ArrayList<Client>()

    /** The port it really listens on. Set before the first client can come in. */
    @Volatile
    private var port = usualPort

    private val announceLock = Any()
    private var lastAnnounce = 0L

    @Volatile
    private var lastHeard = SystemClock.uptimeMillis()

    /** So that a PID file that cannot be written is reported once, not every second. */
    private var pidFileBroken = false

    /** Why the zoom could not be put back last time, so that the log hears of it once and not with every heartbeat. */
    @Volatile
    private var reapplyProblem: String? = null

    /**
     * Serves until the process is ended. Returns only when it cannot serve: an exit code from [Exit].
     */
    fun run(): Int {
        installSafetyNets()
        rival(PidFile.read())?.let {
            HelperLog.i("helper pid=$it is in charge; this worker is not needed")
            return Exit.REPLACED
        }
        val server = try {
            Doorway.open(usualPort)
        } catch (e: IOException) {
            HelperLog.w("cannot listen on 127.0.0.1: ${e.message}")
            println("ERR cannot listen on 127.0.0.1: ${e.message}")
            return Exit.PORT_BUSY
        }
        port = server.localPort
        // From here on this worker is the helper. Only now may it touch the display: nobody could
        // reach a worker without a port. Should an older helper still run, it sees the PID file
        // change and stops.
        keepPidFile()
        zoomer.resetNow()?.let { HelperLog.w("cannot start from a clean picture: $it") }
        startThread("framex-watchdog", ::watchdog)
        startThread("framex-film") { while (pause(zoomer.filmPaceMs())) zoomer.mindFilm() }
        startThread("framex-early") { 
            // A helper that was killed cannot give the path back. The projector would keep it for every film.
            runCatching { path.release() }.onFailure { HelperLog.w("cannot give the picture path back: $it") }
            while (true) {
                // Rings when a film's layer appears.
                earlyBell.tryAcquire(early.paceMs(), TimeUnit.MILLISECONDS)
                early.look()
            }
        }
        announce()
        HelperLog.i("listening on 127.0.0.1:$port pid=$self sdk=${Build.VERSION.SDK_INT}")
        println("OK helper listening on 127.0.0.1:$port pid=$self")
        acceptLoop(server)
        return Exit.ERROR
    }

    private fun acceptLoop(server: ServerSocket) {
        var failures = 0
        while (true) {
            val socket = try {
                server.accept().also { failures = 0 }
            } catch (e: IOException) {
                // Most likely out of file handles for a moment; the client threads free them as they end.
                if (++failures >= MAX_ACCEPT_FAILURES) {
                    HelperLog.w("cannot accept connections any more", e)
                    return
                }
                if (!pause(ACCEPT_RETRY_MS)) return
                continue
            }
            val client = Client(socket)
            admit(client)
            startThread("framex-client") {
                try {
                    serve(client)
                } catch (t: Throwable) {
                    HelperLog.w("client error: $t")
                } finally {
                    leave(client)
                }
            }
        }
    }

    /**
     * Takes [client] in. If too many connections are waiting to show the token, the oldest of
     * them is dropped, so that a stranger holding connections open cannot keep the app out.
     */
    private fun admit(client: Client) {
        val dropped = synchronized(clients) {
            clients.add(client)
            trim(trusted = false, limit = MAX_STRANGERS)
        }
        dropped.forEach { runCatching { it.socket.close() } }
    }

    /** Marks [client] as the app. The app needs one connection; older ones beyond a few are leftovers. */
    private fun trust(client: Client) {
        val dropped = synchronized(clients) {
            client.trusted = true
            trim(trusted = true, limit = MAX_TRUSTED)
        }
        dropped.forEach { runCatching { it.socket.close() } }
    }

    /** Takes the oldest connections of one kind off the list until at most [limit] are left. Call with [clients] locked. */
    private fun trim(trusted: Boolean, limit: Int): List<Client> {
        val group = clients.filter { it.trusted == trusted }
        val extra = group.take((group.size - limit).coerceAtLeast(0))
        clients.removeAll(extra.toSet())
        return extra
    }

    private fun leave(client: Client) {
        val appLeft = synchronized(clients) {
            clients.remove(client)
            clients.none { it.trusted }
        }
        // Without the app nobody knows whether the next film should have it. It says so again when it is back.
        if (appLeft) {
            early.watching = false
            streamLog.follow(false)
            truth.forget()
        }
        runCatching { client.socket.close() }
    }

    private fun serve(client: Client) {
        val socket = client.socket
        socket.tcpNoDelay = true
        socket.soTimeout = HELLO_TIMEOUT_MS
        val reader = LineReader(BufferedInputStream(socket.getInputStream(), Wire.MAX_LINE))
        val output = socket.getOutputStream()
        fun reply(text: String) {
            output.write((Reply.fit(text) + "\n").toByteArray(Charsets.UTF_8))
            output.flush()
        }

        val first = (reader.next() as? LineReader.Line.Text)?.text ?: return
        if (first == "WHO") {
            announce()
            reply("OK")
            return
        }
        val expected = "HELLO $token"
        if (!MessageDigest.isEqual(first.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))) {
            reply("ERR bad token")
            return
        }
        trust(client)
        reply("OK ${Protocol.VERSION} sdk=${Build.VERSION.SDK_INT} uid=${Process.myUid()}")
        // The app may be quiet for as long as it likes; the watchdog, not this socket, minds the zoom.
        socket.soTimeout = 0
        lastHeard = SystemClock.uptimeMillis()
        while (true) {
            val line = reader.next()
            if (line == LineReader.Line.End) return
            lastHeard = SystemClock.uptimeMillis()
            if (line !is LineReader.Line.Text) {
                reply("ERR line too long")
                continue
            }
            val command = Command.parse(line.text)
            val answer = try {
                carryOut(command)
            } catch (t: Throwable) {
                "ERR ${t.javaClass.simpleName}: ${t.message}"
            }
            try {
                reply(answer)
            } finally {
                // Even if the app hung up without waiting for the answer.
                if (command == Command.Quit) finish(Exit.OK, "the app asked the helper to stop")
            }
        }
    }

    private fun carryOut(command: Command): String = when (command) {
        // The answer says the helper is alive. Whether the zoom went back on is the log's business:
        // the next heartbeat tries again anyway.
        Command.Ping -> {
            val problem = zoomer.reapply()
            if (problem != null && problem != reapplyProblem) HelperLog.w("cannot put the zoom back: $problem")
            reapplyProblem = problem
            "OK"
        }
        Command.Info -> "OK ${zoomer.describe()} spots=${if (meter.isAvailable) 1 else 0}"
        Command.Film -> {
            val runs = zoomer.filmRuns()
            "OK film=${if (runs) 1 else 0} lost=${zoomer.filmLosses}" + if (runs) FilmFacts.write(signal.picture()) else ""
        }
        is Command.Spots -> meter.measure(command.spots).joinToString(" ", prefix = "OK ")
        is Command.Pace -> {
            var names = listOf(command.layer)
            if ("[...]" in command.layer) {
                val prefix = command.layer.substringBefore("[...]")
                val suffix = command.layer.substringAfter("[...]")
                names = Exec.call(listOf("dumpsys", "SurfaceFlinger", "--list"), 2_000).output.lineSequence()
                    .filter { it.startsWith(prefix) && it.endsWith(suffix) }.toList()
            }
            var pace: com.isa.framextv.core.FramePace? = null
            for (name in names) {
                val dump = Exec.call(listOf("dumpsys", "SurfaceFlinger", "--latency", name), 3_000)
                pace = if (!dump.timedOut && dump.exitCode == 0) FramePaceReader.read(dump.output) else null
                if (pace != null) break
            }
            if (pace == null) "ERR no frame-pace sample" else "OK steady=${if (pace.steady) 1 else 0}"
        }
        is Command.PathNews -> "OK opening=${if (opening.await(command.known, NEWS_MS)) 1 else 0}"
        is Command.PathWatch -> {
            early.watching = command.on
            streamLog.follow(command.on)
            // What the log said of the film is not kept up from here on.
            if (!command.on) truth.forget()
            "OK"
        }
        is Command.Path -> {
            switch.change(command.fast, command.zoom)
            "OK"
        }
        is Command.Set -> answer(zoomer.set(command.mode, command.zoom, command.durationMs))
        is Command.Reset -> answer(zoomer.reset(command.durationMs))
        is Command.Key ->
            if (KeyInjector.press(command.code)) "OK" else "ERR ${KeyInjector.lastError ?: "the key was not taken"}"
        Command.AlignOpen -> corners.open()
        Command.AlignState -> corners.state()
        is Command.AlignMove -> corners.move(command.corners)
        Command.AlignClose -> corners.close()
        is Command.Shell -> command.task.run().line()
        Command.Apps -> OpenApps.list()
        is Command.Close -> OpenApps.close(command.apps)
        Command.KindNow -> "OK kind=${kinds.now()?.key ?: "other"}"
        Command.Tuned -> "OK " + tuner.read().entries.joinToString(" ") { "${it.key.key}=${it.value}" }
        is Command.Tune -> {
            tuner.change(command.setting, command.value)
            "OK"
        }
        is Command.Kind -> {
            val before = kinds.now()
            kinds.turnTo(command.kind)
            HelperLog.i("picture kind is now ${command.kind.key}")
            // Before the answer: the app then opens the one on screen again.
            command.restart?.let { Exec.run("am", "force-stop", it) }
            if (before != command.kind) VideoAppsEnd.endAll()
            "OK"
        }
        // The reply promises the zoom is off, so take it off before answering.
        Command.Quit -> {
            takeZoomOff()
            "OK"
        }
        is Command.Invalid -> "ERR ${command.reason}"
    }

    private fun answer(error: String?): String = if (error == null) "OK" else "ERR $error"

    /** Minds the zoom and the reasons to stop, once a second. */
    private fun watchdog() {
        var ticks = 0L
        var quietTold = false
        while (pause(WATCH_EVERY_MS)) {
            try {
                ticks++
                if (zoomer.isZoomed && SystemClock.uptimeMillis() - lastHeard > Protocol.WATCHDOG_MS) {
                    val problem = zoomer.resetNow()
                    // A zoom that will not come off is tried again every second; the log hears of it once.
                    if (!quietTold) {
                        HelperLog.i("no word from the app for ${Protocol.WATCHDOG_MS} ms; taking the zoom off")
                        problem?.let { HelperLog.w("cannot take the zoom off: $it") }
                    }
                    quietTold = true
                } else {
                    quietTold = false
                }
                // Without its supervisor nothing would bring this worker back after a crash, and
                // stopping the supervisor is how the helper is told to stop from outside.
                if (Os.getppid() != parent) finish(Exit.ORPHANED, "the supervisor has gone")
                val named = PidFile.read()
                rival(named)?.let { finish(Exit.REPLACED, "helper pid=$it has taken over") }
                if (named != HelperPids(supervisor, self)) keepPidFile()
                zoomer.confirmReset()?.let { HelperLog.w("cannot make sure the zoom is off: $it") }
                if (ticks % APK_CHECK_TICKS == 0L && Apk.isGone(apkPath)) {
                    // An update takes the APK away too. Only when the app has gone for good is its setting put back.
                    if (VideoAppsEnd.isAppRemoved()) {
                        runCatching { kinds.turnTo(PictureKind.DOLBY_VISION) }.onFailure { HelperLog.w("cannot put the picture kind back: $it") }
                    }
                    finish(Exit.APK_GONE, "the app's APK is gone")
                }
            } catch (t: Throwable) {
                HelperLog.w("watchdog: $t")
            }
        }
    }

    /**
     * A living helper named in [pids] that is neither this worker nor its parent, or null. When
     * there is one, a newer helper has written its name into the PID file: this one is replaced.
     */
    private fun rival(pids: HelperPids?): Int? {
        if (pids == null) return null
        return listOf(pids.supervisor, pids.worker)
            .firstOrNull { it != self && it != parent && Processes.look(it) != null }
    }

    /** Puts this helper's name in the PID file (again, if the file was lost), so the next helper can find it. */
    private fun keepPidFile() {
        val ok = PidFile.write(HelperPids(supervisor, self))
        if (!ok && !pidFileBroken) HelperLog.w("the PID file cannot be kept; a later helper may not find this one")
        pidFileBroken = !ok
    }

    /** Tells the app (and only the app) which port and token to use. */
    private fun announce() {
        val now = SystemClock.uptimeMillis()
        synchronized(announceLock) {
            // Anyone can ask with WHO; do not let them make the helper start a process per request.
            if (lastAnnounce != 0L && now - lastAnnounce < ANNOUNCE_GAP_MS) return
            lastAnnounce = now
        }
        startThread("framex-announce") {
            val result = Exec.run(
                "am", "broadcast",
                "-n", "${Protocol.PACKAGE}/${Protocol.ANNOUNCE_RECEIVER}",
                "-a", Protocol.ACTION_ANNOUNCE,
                "--es", Protocol.EXTRA_TOKEN, token,
                "--ei", Protocol.EXTRA_PORT, port.toString(),
                "--ei", Protocol.EXTRA_VERSION, Protocol.VERSION.toString(),
                "--include-stopped-packages",
                "--receiver-foreground",
            )
            // What `am` prints names the broadcast but not its extras, so the token stays out of the log.
            HelperLog.i("announce: ${Reply.fit(result, ANNOUNCE_LOG_CHARS)}")
        }
    }

    /**
     * Whatever ends this process, the picture must not stay zoomed with nobody looking after it.
     * These cover an error nobody caught and an exit from somewhere else in the program. (Nothing
     * can be done about being killed outright; the next worker's clean start covers that.)
     */
    private fun installSafetyNets() {
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                HelperLog.w("uncaught error on thread ${thread.name}", error)
                takeZoomOff()
            } finally {
                Runtime.getRuntime().halt(Exit.ERROR)
            }
        }
        Runtime.getRuntime().addShutdownHook(Thread({ takeZoomOff() }, "framex-shutdown"))
    }

    /** Takes the zoom off if there is one, without waiting long: a hung system must not keep this process from ending. */
    private fun takeZoomOff() {
        if (!zoomer.isZoomed) return
        try {
            val reset = startThread("framex-reset") { zoomer.resetNow() }
            reset.join(RESET_WAIT_MS)
        } catch (t: Throwable) {
            HelperLog.w("cannot take the zoom off: $t")
        }
    }

    /** Gives the picture path back to the projector if it is held, without waiting long. */
    private fun letPathGo() {
        try {
            startThread("framex-path-end") { runCatching { path.release() } }.join(RESET_WAIT_MS)
        } catch (t: Throwable) {
            HelperLog.w("cannot give the picture path back: $t")
        }
    }

    /** Ends the process on purpose: zoom off first, then out with [code] for the supervisor to read. */
    private fun finish(code: Int, why: String) {
        HelperLog.i("worker stopping: $why")
        takeZoomOff()
        letPathGo()
        // A supervisor tidies the PID file after its worker. A worker that has none (any more) is
        // the last of this helper to leave, so it takes its own name out of the file.
        val last = supervisor == 0 || code == Exit.ORPHANED
        if (last && PidFile.read() == HelperPids(supervisor, self)) PidFile.delete()
        Runtime.getRuntime().halt(code)
    }

    private fun startThread(name: String, body: () -> Unit): Thread =
        Thread(body, name).apply {
            isDaemon = true
            start()
        }

    /** Sleeps for [ms]. False when the thread was told to stop. */
    private fun pause(ms: Long): Boolean = try {
        Thread.sleep(ms)
        true
    } catch (e: InterruptedException) {
        false
    }

    private companion object {
        const val MAX_STRANGERS = 3
        const val MAX_TRUSTED = 4

        /** The longest a question for news waits. Below the time after which the app gives up on an answer. */
        const val NEWS_MS = 8_000L
        const val HELLO_TIMEOUT_MS = 5_000
        const val ANNOUNCE_GAP_MS = 2_000L
        const val ANNOUNCE_LOG_CHARS = 160
        const val WATCH_EVERY_MS = 1_000L
        const val APK_CHECK_TICKS = 10L
        const val RESET_WAIT_MS = 1_500L
        const val MAX_ACCEPT_FAILURES = 20
        const val ACCEPT_RETRY_MS = 250L

        fun newToken(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
