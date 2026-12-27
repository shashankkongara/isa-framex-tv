package com.isa.framextv.helper

/** What the projector's log tells about a film that opens. It says so sooner than its service does when asked. */
internal enum class StreamNote {
    /** An app has made a decoder for Dolby Vision: the next layer is such a film. */
    DOLBY_DECODER,

    /** The app has its film sent straight from the decoder to the chip (Netflix). Said before the layer is there. */
    DIRECT,

    /** The film's layer is there, and its link to the picture chip is made. */
    LAYER,

    /**
     * The layer is an ordinary one, whose pictures the app hands over itself (Disney+). Its first picture
     * follows within half a second, which the projector's service is too busy to use (measured), and it
     * starts coarse, at 960 by 540. A film that goes straight to the chip (Netflix) says nothing like it.
     */
    ORDINARY,

    /** The projector shows nothing of the film for now, and shows it again. */
    DARK,
    PICTURE,

    /** The projector has set the film up on its usual picture path, or on its fast one. */
    USUAL,
    FAST,

    /**
     * A stream begins, or goes on at another size: too coarse for the fast picture path (see [FastPath.isCoarse]), or
     * fine. In Disney+ the first of these comes a quarter of a second or more before the film's layer (measured).
     */
    COARSE,
    FINE,

    /** The stream has ended. */
    GONE;

    companion object {
        /** The parts of the system that say so. */
        val TAGS = listOf(
            "C2MtkComponentStore:D", "DispService:D", "DispLinkRender:I", "DispLink:I", "hwcomposer:I", "HISMW@eventhandler:D", "CCodec:I",
        )
        private val SIZE = Regex("""timing change: (\d+)\*(\d+) """)

        /** Reads one line without its tag, or returns null when it is about something else. */
        fun read(line: String): StreamNote? = when {
            line.startsWith("find: name=c2.mtk.dvhe") -> DOLBY_DECODER
            line.startsWith("Configuring TUNNELED video") -> DIRECT
            // Not the line that begins the layer: for a few thousandths of a second after that one the
            // projector's service still holds the film before, and an order would go to that (measured).
            line == "[createDispLink] out" -> LAYER
            line.startsWith("HWComposerMMVideo::deferConfigDispLink") -> ORDINARY
            line.endsWith("[setMute] 0 -> 1") -> DARK
            line.endsWith("[setMute] 1 -> 0") -> PICTURE
            line.endsWith("doConfig - MODE_NONMEMC") -> FAST
            line.endsWith("doConfig - MODE_MEMC") -> USUAL
            else -> SIZE.find(line)?.let { size(it.groupValues[1].toIntOrNull(), it.groupValues[2].toIntOrNull()) }
        }

        private fun size(width: Int?, height: Int?): StreamNote? = when {
            width == null || height == null -> null
            width == 0 && height == 0 -> GONE
            width <= 0 || height <= 0 -> null
            FastPath.isCoarse(width, height) -> COARSE
            else -> FINE
        }
    }
}

/**
 * What the projector's log said last about the film's layer: which picture path it is really on, and
 * whether its picture is shown. The projector's service can answer otherwise: asked before a film runs
 * it tells of the last one, and an order that came too soon went to the film before (measured).
 * [fast] is null while the log has not said, or is not followed.
 */
internal class PathTruth(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    @Volatile
    var fast: Boolean? = null
        private set

    /** Since when the projector keeps the film dark, or null while it shows it. */
    @Volatile
    private var darkSince: Long? = null

    /** When the film's picture last came back. */
    @Volatile
    private var pictureAt = 0L

    /** The stream has ended, and no other has begun: no picture is to be waited for. */
    @Volatile
    var isGone = false
        private set

    fun note(note: StreamNote) {
        when (note) {
            StreamNote.LAYER -> {
                fast = null
                isGone = false
            }
            StreamNote.FAST -> fast = true
            StreamNote.USUAL -> fast = false
            StreamNote.DARK -> darkSince = nowMs()
            StreamNote.PICTURE -> {
                darkSince = null
                pictureAt = nowMs()
            }
            StreamNote.GONE -> isGone = true
            StreamNote.COARSE, StreamNote.FINE -> isGone = false
            else -> Unit
        }
    }

    /** For how long the film's picture has been shown without a break, or null while the projector keeps it dark. */
    fun shownFor(): Long? = if (darkSince != null) null else nowMs() - pictureAt

    /**
     * The projector's service says so, and the log's word about it did not come: lines are lost now and then
     * when the projector writes many at once (measured).
     */
    fun assume(fast: Boolean) {
        this.fast = fast
    }

    /** Nobody follows the log any more: what it said last may be out of date. */
    fun forget() {
        fast = null
        darkSince = null
        isGone = false
    }
}

/** Follows the projector's log while [follow] is on, and hands every [StreamNote] to [tell], on a thread of its own. */
internal class StreamLog(private val tell: (StreamNote) -> Unit) {
    @Volatile private var log: Process? = null

    @Synchronized
    fun follow(on: Boolean) {
        val runs = log?.isAlive == true
        if (on == runs) return
        // The write end is owned only by this worker. Its death also closes the pipe.
        log?.let { runCatching { it.outputStream.close() } }
        log = null
        if (!on) return
        // Only what is new: an old line would speak of a film that is over.
        val since = System.currentTimeMillis().let { "%d.%03d".format(it / 1000, it % 1000) }
        val started = try {
            ProcessBuilder(listOf("/system/bin/sh", "-c", LOG_OWNER, "framex-log", "-v", "raw", "-T", since, "-s") +
                StreamNote.TAGS).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            HelperLog.w("cannot follow the log: $t")
            return
        }
        log = started
        Thread({
            try {
                started.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (log !== started) break
                        StreamNote.read(line)?.let(tell)
                    }
                }
            } catch (e: Exception) {
                if (log === started) HelperLog.w("stream log ended: $e")
            } finally {
                runCatching { started.outputStream.close() }
            }
        }, "framex-stream-log").apply { isDaemon = true }.start()
    }
}

// Only logcat retains stdout. EOF on the worker's input pipe requests cleanup,
// even after the worker dies abruptly. No polling, PID files or global kill.
internal const val LOG_OWNER = """logcat "$@" </dev/null &
child=$!
exec >/dev/null 2>&1
read -r stop
kill "${'$'}child"
wait "${'$'}child"
"""
