package com.isa.framextv.helper

import com.isa.framextv.core.VideoApps

/** The apps that are open, and ending them for good ("Force stop" of Android's settings). */
internal object OpenApps {
    /** As many names as fit in an answer of one line. */
    private const val MOST = 10
    private const val EACH_MS = 3_000L

    /** A line of `am stack list` that names a task of the first user and what is on top of it. */
    private val TASK = Regex("^\\s*taskId=\\d+: ([A-Za-z0-9._]+)/\\S+.* userId=0 ")
    private val NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

    /** Android's and the maker's own parts are not apps the viewer opened. */
    private val SYSTEM = listOf("com.android.", "com.vt.", "com.hisense.", "com.mstar.", "com.mediatek.")

    /** True for an app the viewer may end from here. Never this app: ending it switches its service off. */
    fun mayClose(pkg: String): Boolean = NAME.matches(pkg) && pkg != Protocol.PACKAGE &&
        pkg !in VideoApps.NEVER && pkg !in VideoApps.PASSING && SYSTEM.none { pkg.startsWith(it) }

    /** The open apps in the answer of `am stack list`, the one used last first. */
    fun read(dump: String): List<String> = dump.lineSequence()
        .mapNotNull { TASK.find(it)?.groupValues?.get(1) }
        .filter(::mayClose).distinct().take(MOST).toList()

    /** The reply to APPS. */
    fun list(): String {
        val answer = Exec.call(listOf("am", "stack", "list"), EACH_MS)
        if (answer.exitCode != 0) return "ERR cannot read the open apps"
        return "OK " + read(answer.output).joinToString(" ")
    }

    /** The reply to CLOSE: ends each of [apps] for good. */
    fun close(apps: List<String>): String {
        val failed = apps.filter { mayClose(it) && Exec.call(listOf("am", "force-stop", it), EACH_MS).exitCode != 0 }
        return if (failed.isEmpty()) "OK" else "ERR could not close ${failed.joinToString(" ")}"
    }
}
