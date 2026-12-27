package com.isa.framextv.service

import com.isa.framextv.engine.HelperCommands

/**
 * The open apps, for the panel: which there are, which one the viewer points at, and closing them.
 * Pure logic but for [send]; main thread.
 */
internal class AppsDesk(private val send: (line: String, onReply: (String?) -> Unit) -> Unit) {
    var apps: List<String> = emptyList()
        private set
    private var at = 0

    /** The app that OK would close, or null when none is open. */
    val picked: String? get() = apps.getOrNull(at)

    /** The panel opens over [front]: that app is offered first, else the one used last. [home] is never offered. */
    fun open(front: String?, home: String?, onNews: () -> Unit) {
        apps = emptyList()
        at = 0
        send(HelperCommands.APPS) { reply ->
            apps = HelperCommands.apps(reply).filter { it != home }
            at = apps.indexOf(front).coerceAtLeast(0)
            onNews()
        }
    }

    fun pick(forward: Boolean) {
        if (apps.isNotEmpty()) at = Math.floorMod(at + if (forward) 1 else -1, apps.size)
    }

    /** Closes the picked app and returns it. */
    fun close(): String? {
        val app = picked ?: return null
        end(listOf(app))
        return app
    }

    /** Closes every open app. A VPN is spared: ending it would cut the connection it keeps. */
    fun closeAll() {
        val all = apps.filterNot { it.contains("vpn", ignoreCase = true) }
        if (all.isNotEmpty()) end(all)
    }

    private fun end(gone: List<String>) {
        apps = apps - gone.toSet()
        at = at.coerceAtMost((apps.size - 1).coerceAtLeast(0))
        send(HelperCommands.close(gone)) {}
    }
}
