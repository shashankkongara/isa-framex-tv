package com.isa.framextv.engine

import android.os.Build
import android.util.Log
import com.isa.framextv.R
import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.Hdr
import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.PictureSetting
import com.isa.framextv.core.Spot
import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.helper.Protocol
import java.util.Locale

/** The lines the display engines send to the helper, and what its answers mean. Plain Kotlin, tested off the device. */
internal object HelperCommands {

    /** Which apps are open. */
    const val APPS = "APPS"

    /** End these apps. */
    fun close(apps: List<String>): String = "CLOSE " + apps.joinToString(" ")

    /** The packages in the answer to [APPS]. */
    fun apps(reply: String?): List<String> = HelperWire.details(reply)?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()


    /** Keeps the helper's watchdog quiet and makes it write the zoom to the display again. */
    const val PING = "PING"

    /** "RESET <ms>": back to the whole picture over [durationMs]. */
    fun reset(durationMs: Long): String = "RESET ${durationMs.coerceAtLeast(0L)}"

    /**
     * The command that shows [zoom] in the helper's [mode] ("crop", "oversize" or "video") over
     * [durationMs]: "SET <mode> sx sy cx cy ms", with the size at the end when it is smaller than
     * the screen, or a reset when [zoom] is no zoom. The zoom is
     * made safe first. Numbers always use a full stop and four decimals, whatever the device's
     * language, because the helper reads them that way.
     */
    fun zoom(mode: String, zoom: ZoomSpec, durationMs: Long): String {
        val z = zoom.clamped()
        if (z.isIdentity) return reset(durationMs)
        return String.format(
            Locale.US, "SET %s %.4f %.4f %.4f %.4f %d",
            mode, z.sx, z.sy, z.cx, z.cy, durationMs.coerceAtLeast(0L),
        ) + if (z.isSmaller) String.format(Locale.US, " %.4f", z.size) else ""
    }

    /** What the helper made of a command. */
    sealed class Outcome {
        /** It answered OK. */
        object Accepted : Outcome()

        /** It answered ERR, with [why] when it gave a reason, or with something that is neither OK nor ERR. */
        data class Refused(val why: String?) : Outcome()

        /** It could not be reached or did not answer. */
        object NoReply : Outcome()
    }

    /** Reads the helper's [reply] to a zoom or reset command. */
    fun outcome(reply: String?): Outcome = when {
        reply == null -> Outcome.NoReply
        HelperWire.isOk(reply) -> Outcome.Accepted
        reply == "ERR" || reply.startsWith("ERR ") ->
            Outcome.Refused(reply.removePrefix("ERR").trim().takeIf { it.isNotEmpty() })
        else -> Outcome.Refused(null)
    }

    /**
     * False when the helper said it found no display to work on ("display=0" in its answer to
     * INFO): it is running, but every zoom would be refused. True when it found one or did not say.
     */
    fun canZoom(displayInfo: String?): Boolean =
        displayInfo == null || "display=0" !in displayInfo.split(' ')

    /** True when the helper said that it found a video chip it can ask to enlarge a film. */
    fun canZoomFilm(displayInfo: String?): Boolean =
        displayInfo != null && "video=1" in displayInfo.split(' ')

    /** True when the helper said that the video chip can also show a film smaller than the screen. */
    fun canShrinkFilm(displayInfo: String?): Boolean =
        displayInfo != null && "smaller=1" in displayInfo.split(' ')

    /** True when the helper said that it can measure how bright a point of the projected picture is. */
    fun canMeasure(displayInfo: String?): Boolean =
        displayInfo != null && "spots=1" in displayInfo.split(' ')

    /** Asks how bright [spots] are. */
    fun measure(spots: List<Spot>): String = spots.joinToString(" ", prefix = "SPOTS ") { "${it.x},${it.y}" }

    /** The brightness of each of the [count] points asked about, or null when [reply] does not say. */
    fun brightness(reply: String?, count: Int): List<Int>? =
        HelperWire.details(reply)?.split(' ')?.map { it.toIntOrNull() ?: return null }?.takeIf { it.size == count }

    /**
     * Turns the projector's fast picture path on, or back to the usual one. With [zoom] the helper
     * enlarges the film by it as soon as the path is on, in the same dark moment. It answers once
     * the picture is back to stay.
     */
    fun fastPath(on: Boolean, zoom: ZoomSpec? = null): String {
        val z = zoom?.clamped()?.takeUnless { it.isIdentity }
        return when {
            !on -> "PATH USUAL"
            z == null -> "PATH FAST"
            else -> String.format(Locale.US, "PATH FAST %.4f %.4f %.4f %.4f", z.sx, z.sy, z.cx, z.cy) +
                if (z.isSmaller) String.format(Locale.US, " %.4f", z.size) else ""
        }
    }

    /** Has the helper turn that path on by itself whenever a Dolby Vision film begins, or no longer. */
    fun watchPath(on: Boolean): String = if (on) "PATH WATCH 1" else "PATH WATCH 0"

    /** Asks for the projector's picture settings. */
    const val TUNE = "TUNE"

    fun tune(setting: PictureSetting, value: Int): String = "TUNE ${setting.key} $value"

    /** The settings that [reply] tells of; none when the projector cannot be asked. */
    fun tuned(reply: String?): Map<PictureSetting, Int> = HelperWire.details(reply).orEmpty().split(' ').mapNotNull { part ->
        val setting = PictureSetting.of(part.substringBefore('=')) ?: return@mapNotNull null
        part.substringAfter('=', "").toIntOrNull()?.let { setting to it }
    }.toMap()

    /** Has the apps asked for [kind], and ends [restart], a video app, so that it notices at once. */
    fun kind(kind: PictureKind, restart: String? = null): String =
        "KIND ${kind.key.uppercase()}" + if (restart != null) " $restart" else ""

    /** Asks to be told as soon as a Dolby Vision film begins to open, or has opened: when that is other than [known]. */
    fun openingNews(known: Boolean): String = if (known) "PATH NEWS 1" else "PATH NEWS 0"

    /** Whether such a film is opening, or null when [reply] does not say. */
    fun isOpening(reply: String?): Boolean? = when (HelperWire.details(reply)) {
        "opening=1" -> true
        "opening=0" -> false
        else -> null
    }

    /** What the helper says about the film in the video chip. */
    data class Film(
        /** A film runs through it. */
        val runs: Boolean,
        /** How often its zoom was lost and put back because the stream began anew. */
        val lost: Int,
        /** Its size, frame rate and kind, or null when the helper did not say (an older one never does). */
        val picture: FilmPicture? = null,
    )

    /** Reads the answer to FILM, or null when it is none. */
    fun film(reply: String?): Film? {
        val facts = HelperWire.details(reply)?.split(' ')?.associate { it.substringBefore('=') to it.substringAfter('=') } ?: return null
        val runs = facts["film"] ?: return null
        return Film(runs == "1", facts["lost"]?.toIntOrNull() ?: 0, picture(facts))
    }

    private fun picture(facts: Map<String, String>): FilmPicture? {
        val size = facts["size"]?.split('x')?.map { it.toIntOrNull() ?: return null } ?: return null
        if (size.size != 2 || size.any { it <= 0 }) return null
        return FilmPicture(size[0], size[1], facts["fps"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0, Hdr.of(facts["hdr"]), when (facts["fast"]) { "1" -> true; "0" -> false; else -> null })
    }
}

/**
 * What the app knows about the zoom the helper has put on the display. The two display engines
 * share one ledger, because they share the one helper and the one display.
 *
 * Plain Kotlin, used on the main thread only. Times are milliseconds on any steady clock, the
 * same one for every call.
 */
internal class HelperZoomLedger {

    /** How many zoom and reset commands have been sent. */
    private var commands = 0L

    /** The number of the last zoom (not reset) that was sent. */
    private var lastZoom = 0L

    /** When the newest command the helper is known to have read was sent. */
    private var heardAt = NEVER

    /**
     * True from the moment a zoom is sent until the helper has confirmed a reset sent after it.
     * While it is true the display may be zoomed, also when the link has gone since.
     */
    var mayHoldZoom = false
        private set

    /**
     * Notes a zoom ([zooms] true) or a reset that is about to be sent. Returns its number, to be
     * handed back with the answer.
     */
    fun sending(zooms: Boolean): Long {
        val number = ++commands
        if (zooms) {
            lastZoom = number
            mayHoldZoom = true
        }
        return number
    }

    /** Notes that the helper answered a command sent at [sentAtMs]: it read something from the app then or later. */
    fun heard(sentAtMs: Long) {
        if (heardAt == NEVER || sentAtMs > heardAt) heardAt = sentAtMs
    }

    /** Notes that the display is known to be whole although no helper said so (see [HelperClient]). */
    fun displayIsWhole() {
        mayHoldZoom = false
    }

    /** Notes that the helper accepted the reset with this [number]. */
    fun resetDone(number: Long) {
        // The helper works through commands in order, so a reset it accepted, with no zoom sent
        // after it, means the display is whole again.
        if (lastZoom < number) mayHoldZoom = false
    }

    /**
     * True when the helper may have taken the zoom off by itself before a line that reaches it at
     * [nowMs]. It does that when it has heard nothing for [Protocol.WATCHDOG_MS], and all the app
     * knows is that it heard something no earlier than the newest answered command was sent.
     * After that a PING is answered with OK while the bars stay on screen, so the zoom itself has
     * to be said again. One heartbeat is taken off as a margin: saying the zoom once too often
     * does no harm, once too rarely leaves the bars on.
     */
    fun watchdogMayHaveFired(nowMs: Long): Boolean = heardAt == NEVER || nowMs - heardAt > SILENCE_LIMIT_MS

    companion object {
        /** The longest the helper may have heard nothing while a PING is still known to be enough. */
        const val SILENCE_LIMIT_MS = Protocol.WATCHDOG_MS - Protocol.HEARTBEAT_MS

        private const val NEVER = Long.MIN_VALUE
    }
}

/** What the display engines need from the connection to the helper. [HelperClient] gives the real one; tests use a stand-in. */
internal interface HelperLink {
    /** The link to the helper is up. */
    val isConnected: Boolean

    /** What the helper said about the display when the link last came up. */
    val displayInfo: String?

    /** What is known about the helper's zoom. One for both display engines. */
    val zoomLedger: HelperZoomLedger

    /** Sends one command. [onReply] gets the answer on the main thread, a moment later, or null when there was none. */
    fun request(line: String, onReply: (String?) -> Unit)

    /** Milliseconds on a clock that never jumps. */
    fun nowMs(): Long

    /** The words of one of the app's string resources. */
    fun text(id: Int): String
}

/**
 * Zooms by asking the helper process to change how the screen is mapped onto the panel, or how the
 * video chip shows a film. There is one of these for each form the helper knows
 * ([EngineId.DISPLAY_CROP], [EngineId.DISPLAY_OVERSIZE] and [EngineId.VIDEO]); they share the one
 * helper link, so only one of them should hold a zoom at a time.
 *
 * Main thread only.
 */
class DisplayEngine internal constructor(
    /** Which of the helper's forms this engine uses. */
    override val id: EngineId,
    private val link: HelperLink,
) : ZoomEngine {

    /**
     * @param id the form to use: any but [EngineId.MAGNIFY].
     * @param helper the connection to the helper, shared by both display engines.
     */
    constructor(id: EngineId, helper: HelperClient) : this(id, helper.link)

    init {
        require(id != EngineId.MAGNIFY) { "the magnifier is not a display engine" }
    }

    private val mode = when (id) {
        EngineId.DISPLAY_OVERSIZE -> Protocol.MODE_OVERSIZE
        EngineId.VIDEO -> Protocol.MODE_VIDEO
        else -> Protocol.MODE_CROP
    }
    private val ledger = link.zoomLedger

    /** True when the helper is linked and has a display, or for a film a video chip, that it can zoom. */
    override val isReady: Boolean
        get() = link.isConnected &&
            if (id == EngineId.VIDEO) HelperCommands.canZoomFilm(link.displayInfo) else HelperCommands.canZoom(link.displayInfo)

    /** The video chip enlarges the film alone; the two forms that work on the display enlarge everything. */
    override val zoomsEverything: Boolean get() = id != EngineId.VIDEO

    override val canShrink: Boolean
        get() = id == EngineId.VIDEO && link.isConnected && HelperCommands.canShrinkFilm(link.displayInfo)

    /** The helper scales each axis on its own. */
    override val canStretch: Boolean get() = true

    /**
     * A first guess the caller checks for itself. The oversize form leaves the picture apps draw
     * whole, so screenshots show all of it. With the crop form, Android 11 to 13 cut the screenshot
     * to the cropped part; Android 15 and newer capture the whole picture; 14 is not known, so the
     * careful answer is given. What the video chip does comes after everything a screenshot sees.
     */
    override val screenshotsStayWhole: Boolean
        get() = id != EngineId.DISPLAY_CROP || Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    /** The zoom last sent to the helper, made safe (identity when none). Updated when the command is sent, not when it is answered. */
    override var current: ZoomSpec = ZoomSpec.IDENTITY
        private set

    /**
     * Sends [zoom] to the helper. [onDone] gets null when the helper accepted it, the helper's own
     * words when it refused, or a short message when it did not answer.
     */
    override fun apply(zoom: ZoomSpec, durationMs: Long, onDone: ((String?) -> Unit)?) {
        val safe = zoom.clamped()
        val off = safe.isIdentity
        current = if (off) ZoomSpec.IDENTITY else safe
        send(HelperCommands.zoom(mode, safe, durationMs), zooms = !off, onDone = onDone)
    }

    /** Lets the helper know the zoom is still wanted. Does nothing when no zoom is on or the link is down. */
    override fun keepAlive() {
        if (current.isIdentity || !link.isConnected) return
        val sentAt = link.nowMs()
        if (ledger.watchdogMayHaveFired(sentAt)) {
            // The app was held up for so long that the helper may have given the zoom up already.
            sayZoomAgain()
            return
        }
        link.request(HelperCommands.PING) { reply ->
            if (reply != null) {
                // Judged before this answer is counted: what matters is how long the helper had
                // heard nothing when the ping reached it.
                val tooLate = ledger.watchdogMayHaveFired(link.nowMs())
                ledger.heard(sentAt)
                if (tooLate) sayZoomAgain()
            }
        }
    }

    /** Tells the helper to show the whole picture at once. Sent even when the link looks down, in case the helper can still be reached. */
    override fun release() {
        current = ZoomSpec.IDENTITY
        send(HelperCommands.reset(0L), zooms = false, onDone = null)
    }

    private fun sayZoomAgain() {
        if (current.isIdentity) return
        send(HelperCommands.zoom(mode, current, 0L), zooms = true, onDone = null)
    }

    private fun send(command: String, zooms: Boolean, onDone: ((String?) -> Unit)?) {
        val number = ledger.sending(zooms)
        val sentAt = link.nowMs()
        link.request(command) { reply ->
            val outcome = HelperCommands.outcome(reply)
            if (outcome !is HelperCommands.Outcome.NoReply) ledger.heard(sentAt)
            if (outcome is HelperCommands.Outcome.Refused) {
                Log.w(TAG, "the helper refused \"$command\": ${outcome.why}")
            }
            if (!zooms && outcome is HelperCommands.Outcome.Accepted) ledger.resetDone(number)
            onDone?.invoke(message(outcome))
        }
    }

    private fun message(outcome: HelperCommands.Outcome): String? = when (outcome) {
        HelperCommands.Outcome.Accepted -> null
        is HelperCommands.Outcome.Refused -> outcome.why ?: link.text(R.string.engine_helper_failed)
        HelperCommands.Outcome.NoReply -> link.text(R.string.engine_helper_not_running)
    }

    private companion object {
        const val TAG = "FrameX"
    }
}
