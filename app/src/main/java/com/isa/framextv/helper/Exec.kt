package com.isa.framextv.helper

import android.os.SystemClock
import java.util.concurrent.TimeUnit

/** Runs a fixed command line as the helper's user. */
internal object Exec {

    /**
     * How a command ended. [exitCode] is null when it could not be started or was stopped for
     * taking too long ([timedOut]). [output] is what it printed, trimmed.
     */
    class Result(val exitCode: Int?, val output: String, val timedOut: Boolean)

    private const val MAX_OUTPUT = 200_000

    /** Runs [command] and waits at most [timeoutMs] for it. Never throws. */
    fun call(command: List<String>, timeoutMs: Long): Result {
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            return Result(null, "${t.javaClass.simpleName}: ${t.message}", timedOut = false)
        }
        return try {
            process.outputStream.close()
            val output = StringBuilder()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader().use { r ->
                        val chunk = CharArray(4096)
                        while (true) {
                            val n = r.read(chunk)
                            if (n < 0) break
                            // Keep reading past the cap, or a talkative command would block on a full pipe.
                            synchronized(output) { if (output.length < MAX_OUTPUT) output.append(chunk, 0, n) }
                        }
                    }
                }
            }
            reader.isDaemon = true
            reader.start()
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                return Result(null, synchronized(output) { output.toString().trim() }, timedOut = true)
            }
            reader.join(1_000)
            Result(process.exitValue(), synchronized(output) { output.toString().trim() }, timedOut = false)
        } catch (t: Throwable) {
            process.destroyForcibly()
            Result(null, "${t.javaClass.simpleName}: ${t.message}", timedOut = false)
        }
    }

    /**
     * Runs [command] and returns what it printed, or "timeout" / "exec failed: ..." when it did
     * not finish.
     */
    fun run(vararg command: String, timeoutSeconds: Long = 10): String {
        val result = call(command.toList(), timeoutSeconds * 1_000)
        return when {
            result.timedOut -> "timeout"
            result.exitCode == null -> "exec failed: ${result.output}"
            else -> result.output
        }
    }
}

/** What a shell task has to say: whether it worked, and one line of text (may be empty). */
internal data class TaskReply(val ok: Boolean, val text: String) {
    /** The protocol reply: "OK", "OK <text>" or "ERR <text>". */
    fun line(): String {
        val word = if (ok) "OK" else "ERR"
        return if (text.isEmpty()) word else "$word $text"
    }
}

/**
 * The only shell work the app may ask for. Each entry is a fixed command: nothing the app sends is
 * ever passed to a shell.
 *
 * The app waits only a few seconds for a reply, so every task is held to less than that.
 * [id] is the name the app uses for the task in "SH <name>".
 */
internal enum class ShellTask(val id: String) {
    /** Lets the app change secure settings itself (used to switch its own accessibility service back on). */
    GRANT_SECURE_SETTINGS("grant-secure-settings") {
        override fun run() = Setup.run(listOf("pm grant ${Protocol.PACKAGE} android.permission.WRITE_SECURE_SETTINGS"))
    },

    /** The first-run commands ([Protocol.SETUP_COMMANDS]), for an app that has a helper but no ADB of its own. */
    SETUP("setup") {
        override fun run() = Setup.run(Protocol.SETUP_COMMANDS)
    },

    /** What is playing, from the media sessions the system knows about. */
    MEDIA("media") {
        override fun run(): TaskReply {
            val dump = Exec.call(listOf("dumpsys", "media_session"), Setup.BUDGET_MS)
            return if (dump.exitCode == 0) {
                TaskReply(true, MediaDump.summary(dump.output))
            } else {
                TaskReply(false, "cannot read media sessions")
            }
        }
    };

    /** Does the work and says how it went. */
    abstract fun run(): TaskReply

    companion object {
        /** The task called [id], or null. */
        fun find(id: String?): ShellTask? = values().firstOrNull { it.id == id }
    }
}

/** Runs a list of fixed shell commands and sums up how it went in one short line. */
internal object Setup {
    /**
     * Time for a whole run. The app gives up on a reply after four seconds and would then ask
     * again, so a run that takes longer is worse than one that stops and says so.
     */
    const val BUDGET_MS = 3_500L

    private const val MAX_REASON = 160
    private val lock = Any()

    /** "Error: ", "java.lang.SecurityException: " and the like at the start of a line, which tell the reader nothing. */
    private val NOISE = Regex("^(Error: )?([A-Za-z_][\\w.$]*(Exception|Error): )?")

    /** Runs [commands] on the device, one at a time. */
    fun run(commands: List<String>): TaskReply = synchronized(lock) {
        run(commands, BUDGET_MS, SystemClock::elapsedRealtime) { command, timeoutMs ->
            // Fixed text from this program, so handing it to a shell is safe; it is written as a shell line.
            Exec.call(listOf("sh", "-c", command), timeoutMs)
        }
    }

    /**
     * The rules, free of the device so they can be tested: run each of [commands] in turn with
     * [exec] (command, time allowed), within [budgetMs] in all as measured by [now]. One failure
     * does not stop the rest, because each command is useful without the others. The reply is OK,
     * or names the first command that failed and why.
     */
    fun run(commands: List<String>, budgetMs: Long, now: () -> Long, exec: (String, Long) -> Exec.Result): TaskReply {
        val deadline = now() + budgetMs
        var firstFailure: String? = null
        for (command in commands) {
            val left = deadline - now()
            val problem = if (left <= 0) "no time left" else problemIn(exec(command, left))
            if (problem != null && firstFailure == null) firstFailure = "$command: $problem"
        }
        return if (firstFailure == null) TaskReply(true, "") else TaskReply(false, firstFailure)
    }

    /** Null when [result] is a success, else a few words on what went wrong. */
    fun problemIn(result: Exec.Result): String? = when {
        result.timedOut -> "took too long"
        result.exitCode == 0 -> null
        else -> gist(result.output) ?: if (result.exitCode == null) "could not run" else "exit code ${result.exitCode}"
    }

    /** The line of [output] that says what happened, shortened. Null when nothing was printed. */
    private fun gist(output: String): String? {
        val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        // Android prints "Exception occurred while executing 'grant':" and then the line that matters.
        val line = lines.firstOrNull { !it.startsWith("Exception occurred while executing") } ?: return null
        return line.replaceFirst(NOISE, "").take(MAX_REASON).ifBlank { null }
    }
}
