package com.isa.framextv.helper

import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.VideoApps
import java.io.File

/** Android's own setting for the kinds of HDR that apps are not to be told about. */
internal interface HdrGate {
    /** [types] are the kinds left out. They count only while [ignored] is false. */
    data class State(val types: Set<Int>, val ignored: Boolean)

    fun read(): State
    fun setTypes(types: Set<Int>)
    fun setIgnored(ignored: Boolean)
}

/** The real one. Android 12 and later; it needs a right the shell has. Android keeps it over a restart. */
internal object SystemHdrGate : HdrGate {
    private val type by lazy { Class.forName("android.hardware.display.DisplayManagerGlobal") }
    private val manager by lazy { type.getMethod("getInstance").invoke(null) ?: throw IllegalStateException("no display manager") }

    override fun read() = HdrGate.State(
        types = (type.getMethod("getUserDisabledHdrTypes").invoke(manager) as IntArray).toSet(),
        ignored = type.getMethod("areUserDisabledHdrTypesAllowed").invoke(manager) as Boolean,
    )

    override fun setTypes(types: Set<Int>) {
        type.getMethod("setUserDisabledHdrTypes", IntArray::class.java).invoke(manager, types.sorted().toIntArray())
    }

    override fun setIgnored(ignored: Boolean) {
        type.getMethod("setAreUserDisabledHdrTypesAllowed", Boolean::class.javaPrimitiveType).invoke(manager, ignored)
    }
}

/** A short text that outlives the helper. */
internal interface Note {
    fun read(): String?

    /** Returns whether it was kept. */
    fun write(text: String): Boolean
    fun clear()
}

internal class FileNote(path: String) : Note {
    private val file = File(path)
    override fun read(): String? = runCatching { file.readText().trim() }.getOrNull()
    override fun write(text: String): Boolean = runCatching { file.writeText(text) }.isSuccess
    override fun clear() {
        file.delete()
    }
}

/**
 * Chooses the kind of picture the apps send, by leaving kinds of HDR out of what Android tells them.
 *
 * What the setting was before the first change is kept in [before], and [PictureKind.DOLBY_VISION] puts
 * exactly that back. Without that note the setting is not this app's work, and is left alone.
 */
internal class KindSwitch(
    private val gate: HdrGate = SystemHdrGate,
    private val before: Note = FileNote(Protocol.KIND_BEFORE_FILE),
) {
    /** The kind chosen from here, or null when somebody else has changed the setting since. */
    @Synchronized
    fun now(): PictureKind? {
        val state = gate.read()
        if (before.read() == null) return PictureKind.DOLBY_VISION
        return PictureKind.entries.firstOrNull { it.hidden.isNotEmpty() && !state.ignored && state.types == it.hidden }
    }

    /** Changes to [kind] and reads it back. Throws when it did not work; the setting is then as it was before all changes. */
    @Synchronized
    fun turnTo(kind: PictureKind) {
        if (kind == PictureKind.DOLBY_VISION) return putBack()
        val state = gate.read()
        if (before.read() == null) check(before.write(write(state))) { "the way back could not be noted" }
        try {
            // The list first: while it is ignored nothing changes, so the apps hear of one change and not of two.
            if (state.types != kind.hidden) gate.setTypes(kind.hidden)
            if (state.ignored) gate.setIgnored(false)
            check(now() == kind) { "the system did not take it" }
        } catch (t: Throwable) {
            runCatching { putBack() }
            throw t
        }
    }

    private fun putBack() {
        val text = before.read() ?: return
        // A note that cannot be read any more: the state every device comes with.
        val old = read(text) ?: HdrGate.State(emptySet(), ignored = true)
        val state = gate.read()
        if (old.ignored && !state.ignored) gate.setIgnored(true)
        if (state.types != old.types) gate.setTypes(old.types)
        if (!old.ignored && state.ignored) gate.setIgnored(false)
        check(gate.read() == old) { "the system did not take it back" }
        before.clear()
    }

    companion object {
        /** "ignored:" or "counts:", then the numbers. */
        fun write(state: HdrGate.State): String = (if (state.ignored) "ignored:" else "counts:") + state.types.sorted().joinToString(",")

        fun read(text: String): HdrGate.State? {
            val (word, list) = text.split(':').takeIf { it.size == 2 } ?: return null
            if (word != "ignored" && word != "counts") return null
            val types = list.split(',').filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: return null }
            return HdrGate.State(types.toSet(), word == "ignored")
        }
    }
}

/** An app asks what the screen can show when it starts. So those that run unseen are ended after a change. */
internal object VideoAppsEnd {
    private const val EACH_MS = 2_000L

    /** Ends the known video apps that are in the background. Android itself spares the one on screen, and any with work to finish. */
    fun endHidden() {
        for (app in VideoApps.KNOWN) if (app != Protocol.PACKAGE) Exec.call(listOf("am", "kill", app), EACH_MS)
    }

    /** True when this app is no longer installed. Asked twice, since it may be in the middle of an update. */
    fun isAppRemoved(): Boolean {
        repeat(2) { round ->
            if (round > 0) Thread.sleep(3_000L)
            val answer = Exec.call(listOf("pm", "path", Protocol.PACKAGE), 5_000L)
            // No answer in time is not a no.
            if (answer.exitCode == null || answer.output.contains("package:")) return false
        }
        return true
    }
}
