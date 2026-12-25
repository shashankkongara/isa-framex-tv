package com.isa.framextv.helper

import android.os.Process
import android.os.SystemClock
import android.system.Os
import java.io.File

/** What a running helper process is. [word] is the argument on its command line that says so. */
internal enum class Role(val word: String) {
    /** "Main daemon": watches over the worker and starts it again when it dies. */
    SUPERVISOR("daemon"),

    /** "Main worker": the server that owns the zoom. */
    WORKER("worker"),
}

/** The two processes of a running helper. A pid of 0 means "none" (a worker not started yet, or one run by hand). */
internal data class HelperPids(val supervisor: Int, val worker: Int)

/**
 * The file that says which helper is in charge ([Protocol.PID_FILE]): one line, the supervisor's
 * pid and then the worker's. A new helper finds the old one through it, and a worker that sees
 * another helper named in it knows it has been replaced.
 *
 * Helpers built before the supervisor existed wrote a single pid; that still reads as a supervisor.
 */
internal object PidFile {
    private val file = File(Protocol.PID_FILE)

    /** Owner may write, everyone may read: nobody else gets to say who the helper is. */
    private const val MODE = 420 // rw-r--r--

    /** Reads the text of a PID file. Null when it is not one. */
    fun parse(text: String): HelperPids? {
        val parts = text.trim().split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 2) return null
        val pids = parts.map { part -> part.takeIf { it.length <= 9 && it.all { c -> c in '0'..'9' } }?.toIntOrNull() ?: return null }
        val found = HelperPids(pids[0], pids.getOrElse(1) { 0 })
        return found.takeIf { it.supervisor > 0 || it.worker > 0 }
    }

    /** The text to store for [pids]. */
    fun format(pids: HelperPids): String = "${pids.supervisor} ${pids.worker}\n"

    /** What the file says now, or null when it is missing or unreadable. */
    fun read(): HelperPids? = runCatching { parse(file.readText()) }.getOrNull()

    /** Stores [pids]. Readers never see a half-written file. Returns false when it could not be stored. */
    fun write(pids: HelperPids): Boolean {
        val draft = File("${Protocol.PID_FILE}.${Process.myPid()}.tmp")
        return try {
            draft.writeText(format(pids))
            runCatching { Os.chmod(draft.path, MODE) }
            if (!draft.renameTo(file)) {
                file.writeText(format(pids))
                draft.delete()
            }
            true
        } catch (t: Throwable) {
            HelperLog.w("cannot write ${Protocol.PID_FILE}: $t")
            runCatching { draft.delete() }
            false
        }
    }

    /** Removes the file. */
    fun delete() {
        runCatching { file.delete() }
    }
}

/** Looks at running processes to tell which of them are helpers. */
internal object Processes {

    /**
     * The role of the process whose command line is [cmdline] (arguments separated by NUL, as
     * /proc gives them), or null when it is not a helper. Only a real "app_process ... Main daemon"
     * counts: the shell that started the helper carries the same words inside one long argument,
     * and that shell must never be taken for a helper.
     */
    fun roleOf(cmdline: String): Role? {
        val argv = cmdline.split('\u0000')
        if (!argv[0].substringAfterLast('/').startsWith("app_process")) return null
        val at = argv.indexOf(Protocol.MAIN_CLASS)
        if (at < 0) return null
        val word = argv.getOrNull(at + 1)
        return Role.values().firstOrNull { it.word == word }
    }

    /** The port the helper with command line [cmdline] was started on. */
    fun portOf(cmdline: String): Int {
        val argv = cmdline.split('\u0000')
        return argv.getOrNull(argv.indexOf(Protocol.MAIN_CLASS) + 2)?.toIntOrNull() ?: Protocol.DEFAULT_PORT
    }

    /** The user id in the text of /proc/<pid>/status, or null. */
    fun uidOf(status: String): Int? =
        status.lineSequence().firstOrNull { it.startsWith("Uid:") }
            ?.removePrefix("Uid:")?.trim()?.split(' ', '\t')?.firstOrNull()?.toIntOrNull()

    /**
     * The role of process [pid] if it is a living helper run by the same user as this process,
     * else null. Checked every time before a process is stopped: a pid read from a file may have
     * been handed to an unrelated process since it was written.
     */
    fun look(pid: Int): Role? {
        if (pid <= 1) return null
        return try {
            // A process that has ended but not been collected yet still has an entry, with an empty command line.
            val role = roleOf(File("/proc/$pid/cmdline").readText()) ?: return null
            if (uidOf(File("/proc/$pid/status").readText()) != Process.myUid()) return null
            role
        } catch (t: Throwable) {
            null
        }
    }

    /** The port helper process [pid] was started on. */
    fun portOf(pid: Int): Int =
        runCatching { portOf(File("/proc/$pid/cmdline").readText()) }.getOrDefault(Protocol.DEFAULT_PORT)
}

/** Stops the helper that was running before. */
internal object Retirement {
    private const val GONE_WAIT_MS = 3_000L
    private const val POLL_MS = 25L

    /**
     * Which of the processes named in [pids] to stop, in order. Never [self] and never [parent]: the
     * file may be stale or name the very supervisor that started the caller. Supervisors come
     * first, so that none of them starts a fresh worker while its old one is being stopped.
     * [roleOf] says what a pid is now (null: not a helper, or gone).
     */
    fun plan(pids: HelperPids?, self: Int, parent: Int, roleOf: (Int) -> Role?): List<Int> {
        if (pids == null) return emptyList()
        return listOf(pids.supervisor, pids.worker)
            .distinct()
            .filter { it > 1 && it != self && it != parent }
            .mapNotNull { pid -> roleOf(pid)?.let { role -> pid to role } }
            .sortedBy { (_, role) -> if (role == Role.SUPERVISOR) 0 else 1 }
            .map { (pid, _) -> pid }
    }

    /**
     * Stops the helper named in [pids] and waits until it has gone. Returns the pids it stopped.
     * The processes get no chance to tidy up, so the caller must put the display right afterwards
     * (a new worker does that when it starts).
     */
    fun retire(pids: HelperPids?): List<Int> {
        val parent = runCatching { Os.getppid() }.getOrDefault(0)
        val targets = plan(pids, Process.myPid(), parent, Processes::look)
        for (pid in targets) {
            Process.killProcess(pid)
            val deadline = SystemClock.uptimeMillis() + GONE_WAIT_MS
            while (Processes.look(pid) != null && SystemClock.uptimeMillis() < deadline) {
                try {
                    Thread.sleep(POLL_MS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return targets
                }
            }
            if (Processes.look(pid) != null) HelperLog.w("helper pid=$pid is still there after being told to stop")
        }
        return targets
    }
}
