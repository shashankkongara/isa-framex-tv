package com.isa.framextv.sense

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import android.view.Display
import android.view.Surface
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.FramePace
import com.isa.framextv.core.FramePaceReader
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads the system compositor's layer table (the text `dumpsys SurfaceFlinger` prints) to learn
 * where the front app's video layer sits and how it is composed. No pixels are involved, so this
 * works for protected video too. Needs the DUMP permission, given once over ADB.
 *
 * Every look makes the compositor print its state, which costs it a little time while a film is
 * playing. Look when there is a reason to, not all the time.
 */
class LayerProbe(private val context: Context) {

    /** The front app's video layer as the compositor sees it. */
    data class VideoLayer(
        /** The layer's name, for diagnostics. */
        val name: String,
        /** Where it sits on the panel, as fractions of the panel. */
        val frame: PictureRect,
        /** How it reaches the panel: "DEVICE", "CLIENT", "SIDEBAND", ... (upper case, as printed). */
        val composition: String,
        /** Size of the part of the video buffer being shown, in buffer pixels. 0 when not printed. */
        val sourceWidth: Float,
        /** Height of that part, in buffer pixels. 0 when not printed. */
        val sourceHeight: Float,
        /** The same as long as it is the same layer, and never used again. Null when that cannot be told. */
        val identity: String? = null,
    ) {
        /** True for tunneled video, which the crop form of the display zoom cannot crop. */
        val isSideband: Boolean get() = composition == "SIDEBAND"
    }

    /** What one look at the table gave. */
    data class Answer(
        /** False when the table could not be read, so [layer] says nothing. */
        val readable: Boolean,
        /** The front app's video layer, or null when it has none on screen. */
        val layer: VideoLayer?,
    )

    /** True when the app holds the DUMP permission. */
    val isAvailable: Boolean
        get() = try {
            context.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            Log.w(TAG, "The DUMP permission could not be checked", t)
            false
        }

    private val main = Handler(Looper.getMainLooper())

    /** Reads and answers. One thread, which ends by itself when nobody has asked for a while. */
    private val worker = ThreadPoolExecutor(
        1, 1, IDLE_SECONDS, TimeUnit.SECONDS, LinkedBlockingQueue(),
    ) { task ->
        Thread({
            try {
                // A film is playing; reading text must not take processor time from it.
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            } catch (t: Throwable) {
                Log.w(TAG, "The layer thread keeps its normal priority", t)
            }
            task.run()
        }, "framex-layers").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

    private val lock = Any()

    /** Questions not yet answered. Guarded by [lock]. */
    private val waiting = ArrayList<(Look?) -> Unit>()

    /** True while the worker has been told to answer. Guarded by [lock]. */
    private var answering = false

    /** True while a call into the compositor has not come back. */
    private val asking = AtomicBoolean(false)

    /** True once the short form of the dump turned out not to hold the table on this device. */
    @Volatile
    private var shortFormUseless = false

    /** Which size the table's numbers were last seen to be in. */
    @Volatile
    private var lastSpace: TableSpace? = null

    /**
     * Looks once, off the main thread. [onResult] is called on the main thread with the video
     * layer of app [pkg]; "it has none" and "the table could not be read" are told apart.
     *
     * The table describes the panel after any display zoom, so while a display zoom is on the
     * frame is the zoomed one: with the oversize form it may reach outside 0..1 (it is not
     * clamped here); with the crop form it is cut off at the panel's edges.
     */
    fun probe(pkg: String, onResult: (Answer) -> Unit) {
        ask(onResult, Answer(readable = false, layer = null)) { look ->
            val layer = VideoLayerPicker.pick(look.table, pkg)
            Answer(
                // Something is always on screen, so a table without a single layer was not understood.
                readable = look.table.layers.isNotEmpty(),
                layer = layer?.let {
                    VideoLayer(
                        name = it.name,
                        frame = LayerMath.frame(it, look.size),
                        composition = it.composition,
                        sourceWidth = it.sourceWidth,
                        sourceHeight = it.sourceHeight,
                        identity = it.identity,
                    )
                },
            )
        }
    }

    /**
     * For the status screen and for finding faults: a few plain lines listing every layer of app
     * [pkg] with its place, size and how it is composed. Called back on the main thread.
     *
     * The lines are in the table's own pixels, top layer first. Empty when the table cannot be
     * read or the app has no layer in it.
     */
    fun describe(pkg: String, onResult: (String) -> Unit) {
        ask(onResult, "") { look -> LayerText.describe(look.table, pkg) }
    }

    /**
     * Measures the spacing of frames presented to the panel from the compositor's timestamp table.
     * This is an interval measurement, not a subjective "smooth" flag; null when no sample is available.
     */
    fun pace(layerName: String, onResult: (FramePace?) -> Unit) {
        try {
            worker.execute {
                val text = latency(layerName)
                Log.i(TAG, "frame pace input: ${text?.length ?: -1} ${text?.take(90)?.replace('\n', '|')}")
                val pace = FramePaceReader.read(text)
                main.post { onResult(pace) }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "No thread for the frame-pace sample", t)
            main.post { onResult(null) }
        }
    }

    /**
     * Queues one question. [read] turns what was seen into the answer, on the worker; [nothing] is
     * the answer when nothing could be seen. Questions that arrive while the worker is busy share
     * its next look, so asking twice in a row costs one dump, not two.
     */
    private fun <T> ask(onResult: (T) -> Unit, nothing: T, read: (Look) -> T) {
        val question: (Look?) -> Unit = { look ->
            val answer = try {
                if (look == null) nothing else read(look)
            } catch (t: Throwable) {
                Log.w(TAG, "The layer table could not be understood", t)
                nothing
            }
            main.post {
                try {
                    onResult(answer)
                } catch (t: Throwable) {
                    Log.w(TAG, "The listener for the layer table failed", t)
                }
            }
        }
        val mustStart = synchronized(lock) {
            waiting.add(question)
            if (answering) false else true.also { answering = true }
        }
        if (!mustStart) return
        try {
            worker.execute(::answerAll)
        } catch (t: Throwable) {
            Log.w(TAG, "The layer table could not be asked for", t)
            val unanswered = synchronized(lock) {
                answering = false
                ArrayList(waiting).also { waiting.clear() }
            }
            for (each in unanswered) each(null)
        }
    }

    /** Runs on the worker until no question is left. */
    private fun answerAll() {
        try {
            while (true) {
                val questions = synchronized(lock) {
                    if (waiting.isEmpty()) {
                        answering = false
                        return
                    }
                    ArrayList(waiting).also { waiting.clear() }
                }
                val look = try {
                    look()
                } catch (t: Throwable) {
                    Log.w(TAG, "The layer table could not be read", t)
                    null
                }
                for (question in questions) question(look)
            }
        } catch (t: Throwable) {
            // Nothing may bring the thread down. The next question starts the worker again.
            Log.w(TAG, "Answering about the layer table failed", t)
            synchronized(lock) { answering = false }
        }
    }

    private fun look(): Look? {
        if (!isAvailable) return null
        val table = readTable() ?: return null
        val size = sizeOf(table) ?: return null
        return Look(table, size)
    }

    /**
     * Android 14 and later print just the table when asked with "--hwclayers", which is much less
     * work for the compositor than the whole dump. Where that gives no table, the whole dump is
     * read instead, from then on.
     */
    private fun readTable(): LayerTable? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !shortFormUseless) {
            val short = dump(arrayOf(SHORT_FORM)) ?: return null
            read(short)?.let { return it }
            if (short.contains(DENIED)) return null
            val table = read(dump(emptyArray()) ?: return null) ?: return null
            shortFormUseless = true
            return table
        }
        return read(dump(emptyArray()) ?: return null)
    }

    private fun read(dump: String): LayerTable? = LayerTableParser.read(dump)?.let {
        LayerIdentity.fill(it, dump, namesAreUnique = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
    }

    /**
     * What the compositor prints for [args], or null when it did not take the request or did not
     * answer in time.
     *
     * The call into the compositor only comes back when everything has been written, and a pipe
     * holds very little. So the call is made on a thread of its own while this one reads, and
     * this one gives up when it takes too long.
     */
    private fun dump(args: Array<String>): String? {
        if (!asking.compareAndSet(false, true)) {
            // The last call never came back. Calling again would only pile up stuck threads.
            return null
        }
        val pipe = try {
            ParcelFileDescriptor.createPipe()
        } catch (t: Throwable) {
            asking.set(false)
            Log.w(TAG, "No pipe for the layer table", t)
            return null
        }
        val readSide = pipe[0]
        val writeSide = pipe[1]
        val written = AtomicBoolean(false)
        val refused = AtomicBoolean(false)
        try {
            Thread({
                try {
                    if (!Debug.dumpService(COMPOSITOR, writeSide.fileDescriptor, args)) {
                        refused.set(true)
                        Log.i(TAG, "The compositor did not take the request for its layer table")
                    }
                } catch (t: Throwable) {
                    refused.set(true)
                    Log.w(TAG, "The compositor could not be asked for its layer table", t)
                } finally {
                    // In this order: the reader sees the end of the text only once this side is
                    // closed, and by then the next look must be free to start.
                    asking.set(false)
                    written.set(true)
                    close(writeSide)
                }
            }, "framex-dump").apply { isDaemon = true }.start()
        } catch (t: Throwable) {
            close(writeSide)
            close(readSide)
            asking.set(false)
            Log.w(TAG, "No thread for the layer table", t)
            return null
        }
        return try {
            val text = readAll(readSide.fileDescriptor, written)
            if (refused.get()) null else text
        } catch (t: Throwable) {
            Log.w(TAG, "The layer table could not be read from the pipe", t)
            null
        } finally {
            // If the compositor is still writing, this makes its writing fail instead of wait.
            close(readSide)
        }
    }

    /**
     * Reads [pipe] to its end. Stops keeping text after [SIZE_LIMIT] bytes but goes on reading, so
     * the writer is never left waiting. Null when the end did not come within [TIME_LIMIT_MS].
     */
    private fun readAll(pipe: FileDescriptor, written: AtomicBoolean): String? {
        val text = ByteArrayOutputStream(FIRST_ROOM)
        val chunk = ByteArray(CHUNK)
        val watch = StructPollfd()
        watch.fd = pipe
        watch.events = OsConstants.POLLIN.toShort()
        val watched = arrayOf(watch)
        val deadline = SystemClock.uptimeMillis() + TIME_LIMIT_MS
        while (true) {
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 0) {
                Log.w(TAG, "The compositor took too long to print its layer table")
                return null
            }
            // Asked before waiting: if the writer had finished by now and nothing more shows up,
            // nothing more will.
            val wasWritten = written.get()
            watch.revents = 0
            if (Os.poll(watched, minOf(left, WAIT_SLICE_MS).toInt()) <= 0) {
                if (wasWritten) break
                continue
            }
            val count = Os.read(pipe, chunk, 0, chunk.size)
            if (count <= 0) break
            val room = SIZE_LIMIT - text.size()
            if (room > 0) text.write(chunk, 0, minOf(count, room))
        }
        return String(text.toByteArray(), Charsets.UTF_8)
    }

    /**
     * The size the table's numbers are in. That is the panel's own size (the display mode), except
     * on devices where the table itself shows that it is drawn in the smaller size apps use.
     */
    private fun sizeOf(table: LayerTable): PixelSize? {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return null
        val mode = display.mode
        val panel = PixelSize(mode.physicalWidth, mode.physicalHeight)
        if (panel.width <= 0 || panel.height <= 0) return null
        val real = Point()
        @Suppress("DEPRECATION") // The newer way needs Android 11; this one works on all of them.
        display.getRealSize(real)
        if (real.x <= 0 || real.y <= 0) return panel
        // The mode is given as the panel is built; the screen size turns with the screen.
        val turned = display.rotation == Surface.ROTATION_90 || display.rotation == Surface.ROTATION_270
        val screen = if (turned) PixelSize(real.y, real.x) else PixelSize(real.x, real.y)
        val space = LayerMath.spaceOf(table, panel, screen)?.also { lastSpace = it } ?: lastSpace
        return if (space == TableSpace.SCREEN) screen else panel
    }

    private fun close(side: ParcelFileDescriptor) {
        try {
            side.close()
        } catch (t: Throwable) {
            Log.w(TAG, "A pipe for the layer table could not be closed", t)
        }
    }

    /** The compositor's full latency table: the debug-service dump returns only its first line. */
    private fun latency(layerName: String): String? = try {
        val process = ProcessBuilder("dumpsys", "SurfaceFlinger", "--latency", layerName)
            .redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        if (process.waitFor() == 0) text else null
    } catch (t: Throwable) {
        Log.w(TAG, "The frame-pace table could not be read", t)
        null
    }

    /** What one look gave: the table, and the size its numbers are in. */
    private class Look(val table: LayerTable, val size: PixelSize)

    private companion object {
        const val TAG = "FrameX"
        const val COMPOSITOR = "SurfaceFlinger"
        const val SHORT_FORM = "--hwclayers"

        /** What the compositor prints instead of its state when it does not trust the caller. */
        const val DENIED = "Permission Denial"

        /** The whole dump is some 50 KB on an idle TV and a few hundred with many windows open. */
        const val SIZE_LIMIT = 2 * 1024 * 1024
        const val TIME_LIMIT_MS = 3_000L
        const val WAIT_SLICE_MS = 100L
        const val FIRST_ROOM = 64 * 1024
        const val CHUNK = 16 * 1024
        const val IDLE_SECONDS = 10L
    }
}
