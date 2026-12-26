package com.isa.framextv.helper

/** What the projector's log tells about a film that opens. It says so sooner than its service does when asked. */
internal enum class StreamNote {
    /** An app has made a decoder for Dolby Vision: the next layer is such a film. */
    DOLBY_DECODER,

    /** The film's layer is there. Its picture comes about 0.4 s later at the earliest (measured). */
    LAYER,

    /** The projector shows nothing of the film for now, and shows it again. */
    DARK,
    PICTURE;

    companion object {
        /** The parts of the system that say so. */
        val TAGS = listOf("C2MtkComponentStore:D", "DispService:D", "DispLinkRender:I")

        /** Reads one line without its tag, or returns null when it is about something else. */
        fun read(line: String): StreamNote? = when {
            line.startsWith("find: name=c2.mtk.dvhe") -> DOLBY_DECODER
            line.startsWith("[createDispLink] str") -> LAYER
            line.endsWith("[setMute] 0 -> 1") -> DARK
            line.endsWith("[setMute] 1 -> 0") -> PICTURE
            else -> null
        }
    }
}

/** Follows the projector's log while [follow] is on, and hands every [StreamNote] to [tell], on a thread of its own. */
internal class StreamLog(private val tell: (StreamNote) -> Unit) {
    private var log: Process? = null

    @Synchronized
    fun follow(on: Boolean) {
        val runs = log?.isAlive == true
        if (on == runs) return
        log?.destroy()
        log = null
        if (!on) return
        // Only what is new: an old line would speak of a film that is over.
        val since = System.currentTimeMillis().let { "%d.%03d".format(it / 1000, it % 1000) }
        val started = try {
            ProcessBuilder(listOf("logcat", "-v", "raw", "-T", since, "-s") + StreamNote.TAGS).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            HelperLog.w("cannot follow the log: $t")
            return
        }
        log = started
        Thread({
            runCatching { started.inputStream.bufferedReader().forEachLine { StreamNote.read(it)?.let(tell) } }
        }, "framex-stream-log").apply { isDaemon = true }.start()
    }
}
