package com.isa.framextv.engine

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * The small rules of talking to the helper that need no socket: which lines may be sent, how long
 * an answer may take, and how to read the answers. Plain Kotlin, so it is tested off the device.
 */
internal object HelperWire {

    /** The helper cuts the connection when a line is longer than this (its own limit). */
    const val MAX_REQUEST_BYTES = 512

    /**
     * More room than any answer needs: the helper cuts each one to a line of 512 bytes
     * (Wire.MAX_LINE).
     */
    const val MAX_REPLY_BYTES = 16_384

    /** Zoom commands are answered at once; this long without an answer means the helper is stuck. */
    const val ZOOM_REPLY_MS = 4_000L

    /** Shell tasks and key presses may run for ten seconds inside the helper before it answers. */
    const val TASK_REPLY_MS = 15_000L

    /** The commands that can be slow. They travel on their own connection so a zoom never waits behind one. */
    private val TASKS = setOf("SH", "KEY", "SPOTS", "PATH", "KIND", "TUNE", "PACE", "APPS", "CLOSE")

    /** The first word of [line]: the command. */
    fun verb(line: String): String = line.trimStart().substringBefore(' ')

    /** True for the commands that may take seconds inside the helper. */
    fun isTask(line: String): Boolean = verb(line) in TASKS

    /** True for the question whose answer waits for something to happen. It has a connection to itself. */
    fun isNews(line: String): Boolean = line.startsWith("PATH NEWS")

    /** How long to wait for the answer to [line]. */
    fun replyTimeoutMs(line: String): Long = if (isTask(line)) TASK_REPLY_MS else ZOOM_REPLY_MS

    /**
     * Why [line] must not be sent, or null when it is fine. A line break would reach the helper as
     * two commands and bring back two answers, and the second would be taken for the answer to
     * whatever is sent next.
     */
    fun problemWith(line: String): String? = when {
        line.indexOf('\n') >= 0 || line.indexOf('\r') >= 0 -> "a command must be one line"
        line.toByteArray(Charsets.UTF_8).size > MAX_REQUEST_BYTES -> "the command is too long"
        else -> null
    }

    /**
     * Reads one line of at most [maxBytes] bytes. Returns null when the stream ends first, also in
     * the middle of a line: half an answer is no answer.
     *
     * @throws IOException when the line is longer than [maxBytes] or the stream fails.
     */
    fun readLine(input: InputStream, maxBytes: Int): String? {
        // Most answers are a few bytes ("OK"), so the room grows only when a long one comes.
        val line = ByteArrayOutputStream(64)
        while (true) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return String(line.toByteArray(), Charsets.UTF_8).trimEnd('\r')
            if (line.size() >= maxBytes) throw IOException("line longer than $maxBytes bytes")
            line.write(b)
        }
    }

    /** True when [reply] says yes: "OK", or "OK" followed by details. */
    fun isOk(reply: String?): Boolean = reply != null && (reply == "OK" || reply.startsWith("OK "))

    /** The details in an answer that says yes ("OK logical=1920x1080 ..." gives "logical=1920x1080 ..."), or null. */
    fun details(reply: String?): String? =
        if (reply != null && isOk(reply)) reply.removePrefix("OK").trim().takeIf { it.isNotEmpty() } else null

    /** The protocol version in the helper's answer to HELLO ("OK <version> sdk=<n> uid=<n>"), or null. */
    fun helloVersion(reply: String?): Int? = details(reply)?.substringBefore(' ')?.toIntOrNull()
}
