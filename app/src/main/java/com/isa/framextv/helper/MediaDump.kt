package com.isa.framextv.helper

/** Picks the playing app, state and title out of `dumpsys media_session`. */
internal object MediaDump {

    private const val STATE_PLAYING = 3

    /**
     * The number in "state=PlaybackState {state=3, ..." (Android 12 and older) or
     * "state=PlaybackState {state=PLAYING(3), ..." (Android 13 and newer).
     */
    private val STATE = Regex("PlaybackState \\{state=(?:[A-Z_]+\\()?([0-9]+)")

    private class Session(val pkg: String) {
        var active = false
        var state = 0
        var title = ""
    }

    /**
     * Returns "pkg=<package> state=<n> title=<text>" for the first active session, preferring one
     * that is playing (state 3), or "none".
     */
    fun summary(dump: String): String {
        val sessions = ArrayList<Session>()
        var current: Session? = null
        for (raw in dump.lineSequence()) {
            val line = raw.trim()
            when {
                // Every session's block has one "package=" line, ahead of the lines read below.
                line.startsWith("package=") -> {
                    current = Session(line.substringAfter("package=").trim())
                    sessions.add(current)
                }
                current == null -> Unit
                line.startsWith("active=") -> current.active = line.substringAfter("active=").trim() == "true"
                line.startsWith("state=") ->
                    current.state = STATE.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                line.startsWith("metadata:") -> current.title = title(line.substringAfter("description=", ""))
            }
        }
        val active = sessions.filter { it.active }
        val best = active.firstOrNull { it.state == STATE_PLAYING } ?: active.firstOrNull() ?: return "none"
        return "pkg=${best.pkg} state=${best.state} title=${best.title}"
    }

    /**
     * The title out of a session's description, which Android prints as "title, subtitle,
     * description" with nothing to tell a comma between the three from a comma inside one. When
     * the last of them is plainly empty ("null"), the one before it is the subtitle and all the
     * rest is the title, which keeps "Crouching Tiger, Hidden Dragon" whole. Otherwise the first
     * two pieces are taken as title and subtitle.
     */
    private fun title(description: String): String {
        val parts = description.split(", ")
        val (name, subtitle) = if (parts.size > 3 && parts.last() == "null") {
            parts.dropLast(2).joinToString(", ") to parts[parts.size - 2]
        } else {
            parts[0] to parts.getOrElse(1) { "" }
        }
        return listOf(name, subtitle).map { it.trim() }.filter { it.isNotEmpty() && it != "null" }.joinToString(" - ")
    }
}
