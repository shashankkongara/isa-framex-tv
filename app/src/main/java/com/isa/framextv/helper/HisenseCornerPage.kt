package com.isa.framextv.helper

import android.os.SystemClock
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The real correction page of the projector: opened with "am", steered with key presses, read through the log. */
internal class HisenseCornerPage : CornerPage, AutoCloseable {

    private val notes = LinkedBlockingQueue<CornerNote>()
    private val log: Process = ProcessBuilder(
        // Only new lines, only from the page's own parts, as "tag: text".
        "logcat", "-v", "tag", "-T", "1", "-s", "BeginFragment:D", "ScreenFragment:D", "SeriesUtils:D", "ScreenAdjustDialogUSB:D",
    ).redirectErrorStream(true).start()

    init {
        Thread({
            runCatching {
                log.inputStream.bufferedReader().forEachLine { line ->
                    // "-v tag" writes "D/ScreenFragment: text".
                    CornerNote.read(line.substringAfter('/'))?.let { notes.offer(it) }
                }
            }
        }, "framex-corner-log").apply { isDaemon = true }.start()
    }

    override fun open(): Boolean {
        // Lets the log reader get to the end of what is old.
        sleep(500)
        notes.clear()
        val result = Exec.call(listOf("am", "start", "-a", ACTION, "-p", PACKAGE), 5_000)
        return result.exitCode == 0 && !result.output.contains("Error")
    }

    override fun inFront() = focus().contains(PACKAGE)

    override fun clearMenu() {
        repeat(8) {
            sleep(250)
            if (focus().contains("com.android.tv.settings")) {
                KeyInjector.press(CornerDriver.BACK)
                return
            }
        }
    }

    private fun focus(): String =
        Exec.call(listOf("sh", "-c", "dumpsys window | grep mCurrentFocus"), 3_000).output

    override fun key(code: Int, down: Boolean, repeat: Int, downTime: Long) = KeyInjector.event(code, down, repeat, downTime)
    override fun note(timeoutMs: Long): CornerNote? = notes.poll(timeoutMs.coerceAtLeast(1), TimeUnit.MILLISECONDS)
    override fun forgetNotes() = notes.clear()
    override fun now() = SystemClock.uptimeMillis()
    override fun sleep(ms: Long) = SystemClock.sleep(ms)
    override fun close() = log.destroy()

    companion object {
        private const val PACKAGE = "com.vt.geometriccorrection"
        private const val ACTION = "com.vt.manual_correction_start"

        /** The projector has the maker's correction page. */
        fun exists(): Boolean = Exec.call(listOf("pm", "path", PACKAGE), 3_000).output.startsWith("package:")
    }
}
