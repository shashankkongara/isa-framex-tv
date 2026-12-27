package com.isa.framextv.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.net.TrafficStats
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import com.isa.framextv.MainActivity
import com.isa.framextv.R
import com.isa.framextv.adb.AdbStarter
import com.isa.framextv.core.AutoPilot
import com.isa.framextv.core.Decision
import com.isa.framextv.core.EdgeFinder
import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.FramePace
import com.isa.framextv.core.FrameReading
import com.isa.framextv.core.Hdr
import com.isa.framextv.core.LastQuality
import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.Presets
import com.isa.framextv.core.Profile
import com.isa.framextv.core.QualityWatch
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Situation
import com.isa.framextv.core.Spot
import com.isa.framextv.core.Titles
import com.isa.framextv.core.VideoApps
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomMath
import com.isa.framextv.core.ZoomPrefs
import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.data.ProfileStore
import com.isa.framextv.data.Settings
import com.isa.framextv.engine.EngineId
import com.isa.framextv.engine.EngineManager
import com.isa.framextv.engine.HelperClient
import com.isa.framextv.engine.HelperCommands
import com.isa.framextv.engine.HelperHoldOff
import com.isa.framextv.engine.HelperWire
import com.isa.framextv.engine.ZoomEngine
import com.isa.framextv.hud.Curtain
import com.isa.framextv.hud.PanelAction
import com.isa.framextv.hud.PanelHost
import com.isa.framextv.hud.PanelState
import com.isa.framextv.hud.QualityWriter
import com.isa.framextv.hud.QuickPanel
import com.isa.framextv.hud.ResourceWords
import com.isa.framextv.hud.StatusPill
import com.isa.framextv.hud.Word
import com.isa.framextv.sense.FrameSampler
import com.isa.framextv.sense.LayerProbe
import com.isa.framextv.sense.PlaybackSensor
import com.isa.framextv.sense.SurfaceFinder
import com.isa.framextv.ui.OwnScreens
import com.isa.framextv.ui.Words
import kotlin.math.abs

/**
 * Decides which zoom is on screen, and when.
 *
 * It follows the app in front and what it plays, looks for the picture (pixels, the video
 * surface's place, the compositor's layers), turns the viewer's choice into a zoom and asks the
 * engine for it. The rules themselves live in small classes without Android in them
 * ([WatchTracker], [Detection], [ProfileKeeper], [ShapeMemory], [ZoomHint], [Reasoner] and the core
 * package); this class gathers their inputs, keeps the timers and passes results on.
 *
 * Main thread only. One handler holds every timer, so [stop] can take them all down.
 */
class ZoomController(
    private val service: AccessibilityService,
    private val settings: Settings,
    private val store: ProfileStore,
    private val engines: EngineManager,
    private val sensor: PlaybackSensor,
    private val sampler: FrameSampler,
    finder: SurfaceFinder,
    private val probe: LayerProbe,
    private val pill: StatusPill,
    private val curtain: Curtain,
) : PanelHost {

    /** The outcome of the last decision, kept for the status screen and the state dump. */
    private data class Verdict(
        val atMs: Long = 0L,
        val why: String = "",
        val videoApp: Boolean = false,
        val eligible: Boolean = false,
        val hasSession: Boolean = false,
        val sessionPlaying: Boolean? = null,
        val audio: Boolean = false,
        val detected: Detected? = null,
        val preview: Boolean = false,
        val wanted: ZoomSpec = ZoomSpec.IDENTITY,
        val decision: Decision = Decision.Rest,
        val reason: Reason = Reason.NOT_A_VIDEO_APP,
        val recheckInMs: Long = -1L,
        val looking: Boolean = false,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val windows = WindowReader(finder, handler)
    private val helper = HelperClient.get(service)
    private val adb = AdbStarter.get(service)

    private val front = FrontAppTracker()
    private val watch = WatchTracker()
    private val screen = ScreenWatch()
    private val detection = Detection(TrackerMemory())
    private val pacer = ProbePacer(ProbePacer.intervalFor(Build.VERSION.SDK_INT))
    private val shots = ShotPacer()
    private val remeasure = Remeasure()

    /**
     * Runs while the link to the helper is gone but its zoom may still be on screen. The engines
     * then say "no zoom", which must not be taken for the un-zoomed screen.
     */
    private val helperZoom = HelperHoldOff()
    private val keeper = ProfileKeeper(
        object : ProfileShelf {
            override fun find(pkg: String, title: String?): ProfileShelf.Saved? =
                store.find(pkg, title)?.let { ProfileShelf.Saved(it.profile, it.scope) }

            override fun save(scope: RememberScope, pkg: String, title: String?, profile: Profile) =
                store.save(scope, pkg, title, profile)

            override fun forget(scope: RememberScope, pkg: String, title: String?) = store.forget(scope, pkg, title)
        },
    ) {
        Profile(
            choice = if (settings.autoDetect) ZoomChoice.Auto else ZoomChoice.Off,
            prefs = settings.defaultPrefs(),
        ) to RememberScope.of(settings.defaultRemember)
    }

    private val shapes = ShapeMemory(read = settings::text, write = settings::setText)
    private val hint = ZoomHint()
    private val words = Words(service)

    /** How good the picture is that the app in front sends. Only told, never a reason to zoom or not. */
    private val quality = QualityWatch()

    /** The projector's own picture settings, for the panel. */
    private val desk = PictureDesk { line, onReply -> helper.request(line) { reply -> safely("picture settings") { onReply(reply) } } }

    /** Says when a Dolby Vision film may be enlarged, so that neither a shade nor a flicker is seen. */
    private val gate = DolbyGate(
        isOn = { settings.evenDolby && engines.active?.id == EngineId.VIDEO },
        isSmooth = { !settings.evenDolby && engines.active?.id == EngineId.VIDEO },
    )

    /** The loading screen is up for a film that opens (the helper says so). */
    private var openingCover = false

    /** Measurements of the bars that the helper has not answered yet, and a change of the picture path that waits for them. */
    private var spotsOnTheWay = 0
    private var laneWanted = false

    /** The loading screen is up, and until when it is still to be seen as it goes. The light meter would measure it. */
    private var curtainClosed = false
    private var curtainGoneAt = 0L
    /** What the helper was last told about watching for Dolby Vision films, or null when the link is new. */
    private var pathWatched: Boolean? = null

    /** The video layer whose presented-frame spacing is being sampled. */
    private var videoLayerName: String? = null
    private var framePace: FramePace? = null
    private var framePaceAt = 0L
    private var framePacePending = false

    /** A question whether a film is opening is on its way. */
    private var openingAsked = false
    private val lastQuality = LastQuality()

    /** A system page is on top of an enlarged film, or was a moment ago. Then nothing changes. */
    private val away = Away()

    /** The film's picture as the helper last told it. */
    private var lastPicture: FilmPicture? = null
    private val qualityWords = ResourceWords(service)

    /** Tells one film without a title from the next, as far as that can be told. */
    private var untitled = 0

    /** Held while a film plays, and never longer. */
    private val wifi = fastWifi(service)

    /** The open apps, for the panel's two rows that close them. */
    private val openApps = AppsDesk { line, onReply -> helper.request(line) { reply -> safely("open apps") { onReply(reply) } } }
    private var panel: QuickPanel? = null
    private var running = false
    private var deciding = false
    private var decideAgain = false
    private var screenOff = false
    private var hold = false
    private var comparing = false
    private var lastKeyMs = 0L

    /** Goes up whenever what was measured is thrown away, so answers still on their way are dropped. */
    private var generation = 0
    /**
     * The film in front runs through the projector's video chip, as far as the helper could tell.
     * Kept while nothing plays: a paused film may look like none.
     */
    private var filmOnChip = false
    private var chipAskedAt = NOT_SCHEDULED

    /** How often the film's stream had begun anew inside the chip when last asked, or null when not known. */
    private var losses: Int? = null

    /** Whether that is a reason to check the bars. */
    private val streamChecks = StreamChecks()

    /** Whether it is only the same film in another quality. */
    private val sameStream = SameStream()

    /** Whether a video that moved is worth measuring anew. */
    private val surfaceMoves = SurfaceMoves()

    /** Goes up whenever what is being measured on the projected picture is of no use any more. */
    private var edgeRound = 0

    /** When the zoom last changed. The picture takes a moment to follow. */
    private var zoomChangedAt = 0L

    /** How long the last change of the zoom takes to get there. */
    private var glideMs = 0L

    /** How often in a row the projector could not measure, and until when it is not asked again. */
    private var edgeFailures = 0
    private var noEdgesUntil = 0L

    /** Where the picture of the films seen lately was: the next time it is only checked. */
    private val lastEdges = HashMap<String, PictureRect>()

    /** When measuring last started from nothing: a new film, another app. */
    private var measuringSinceMs = 0L
    private var lastLook = Look.MOVING
    private var lastEngine: EngineId? = null
    private var lookDueAt = NOT_SCHEDULED
    private var homePkg: String? = null

    /** The test film was in front at the last look. It shares its package with this app's own pages. */
    private var filmInFront = false
    private var frameAspect = 16f / 9f

    /** The last title the app in front published, in the form Titles.normalize gives. */
    private var knownTitle: String? = null
    private var announcedFilm: String? = null
    private var announcedZoom: ZoomSpec? = null
    private var verdict = Verdict()

    /** What the panel was last asked to draw, so it is only asked again when something changed. */
    private var shownState: PanelState? = null
    private val appNames = HashMap<String, String>()

    private val tick = object : Runnable {
        override fun run() {
            safely("tick") {
                checkFront()
                decide("tick")
            }
            safely("quality") { followQuality() }
            if (running) handler.postDelayed(this, TICK_MS)
        }
    }
    private val windowSettled = Runnable {
        safely("window") {
            shots.event()
            pacer.event()
            checkFront()
            decide("window")
        }
    }
    private val recheck = Runnable { safely("recheck") { decide("time") } }
    private val openingAgain = Runnable { safely("opening") { if (running && pathWatched == true) awaitOpening(known = false) } }
    private val filmAwaited = Runnable { safely("film") { awaitFilm() } }
    private val edgesDue = Runnable { safely("edges") { measureEdges(SystemClock.uptimeMillis()) } }
    private val settingsSettled = Runnable { safely("settings") { decide("settings") } }
    private val feedback = Runnable { safely("feedback") { giveFeedback() } }
    private val lookTick = object : Runnable {
        override fun run() {
            safely("look") {
                val now = SystemClock.uptimeMillis()
                if (!running || !verdict.looking) {
                    lookDueAt = NOT_SCHEDULED
                } else {
                    // Booked before looking, so a decision made during the look finds the next one in place.
                    lookDueAt = now + LOOK_MS
                    handler.postAtTime(this, lookDueAt)
                    look(now)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Life cycle
    // ---------------------------------------------------------------------------------------

    /** Gives the controller the panel it steers. Call once, before [start]. */
    fun attach(panel: QuickPanel) {
        this.panel = panel
    }

    /** Starts following the app in front and what it plays. The engine and the sensors must already run. */
    fun start() {
        if (running) return
        running = true
        homePkg = resolveHome()
        frameAspect = readFrameAspect()
        forgetScreenshotsAfterUpdate()
        lastEngine = engines.active?.id
        // The service may have been switched off and on while a lost helper's zoom is still on screen.
        if (!helper.isConnected && helper.link.zoomLedger.mayHoldZoom) {
            helperZoom.linkLost(SystemClock.uptimeMillis(), true)
        }
        windows.start()
        engines.onChange = { safely("engine") { onEngineChanged() } }
        sensor.onChange = { safely("playback") { decide("playback") } }
        handler.post(tick)
    }

    /** Takes the zoom off, hides the panel and the note, and stops every timer and callback. */
    fun stop() {
        if (!running) return
        running = false
        generation++
        windows.stop()
        handler.removeCallbacksAndMessages(null)
        lookDueAt = NOT_SCHEDULED
        wifi.want(false)
        engines.onChange = null
        sensor.onChange = null
        safely("stop") {
            panel?.hide()
            pill.hide()
            curtain.drop()
            openingAsked = false
            openingCover = false
            gate.saw(SystemClock.uptimeMillis(), runs = false, picture = null)
            if (!engines.wanted.isIdentity) engines.apply(ZoomSpec.IDENTITY, 0L)
        }
    }

    // ---------------------------------------------------------------------------------------
    // What the service and the key router tell the controller
    // ---------------------------------------------------------------------------------------

    /** A window opened, closed or changed. Many arrive together, so the look is put off a moment. */
    fun windowChanged() {
        if (!running) return
        handler.removeCallbacks(windowSettled)
        handler.postDelayed(windowSettled, WINDOW_DEBOUNCE_MS)
    }

    /** The viewer pressed a button that the app in front will act on. */
    fun buttonPressed() {
        if (!running) return
        lastKeyMs = SystemClock.uptimeMillis()
        hint.buttonPressed()
        shots.event()
        // OK on a preview makes the same video full screen, with nothing else to tell by.
        pacer.event()
        safely("button") { decide("button") }
    }

    /** A setting was changed. Several change together, so they are read once they have settled. */
    fun settingsChanged() {
        if (!running) return
        gate.tryAgain()
        handler.removeCallbacks(settingsSettled)
        handler.post(settingsSettled)
    }

    /** Settings or permissions were changed from outside: read everything again. */
    fun refresh() {
        if (!running) return
        safely("refresh") {
            homePkg = resolveHome()
            frameAspect = readFrameAspect()
            pacer.event()
            checkFront()
            decide("refresh")
        }
    }

    /** The link to the helper came up or went down. */
    fun linkChanged() {
        if (!running) return
        safely("link") {
            if (helper.isConnected || !helper.link.zoomLedger.mayHoldZoom) {
                helperZoom.linkBack()
            } else {
                helperZoom.linkLost(SystemClock.uptimeMillis(), helper.link.zoomLedger.mayHoldZoom)
            }
            decide("helper link")
        }
    }

    /** The screen went off: the zoom comes off at once and stays off until [screenOn]. */
    fun screenOff() {
        if (!running) return
        screenOff = true
        wifi.want(false)
        safely("screen off") {
            panel?.hide()
            pill.hide()
            comparing = false
            if (!engines.wanted.isIdentity) engines.apply(ZoomSpec.IDENTITY, 0L)
            panel?.setScreenZoom(engines.screenZoom)
            decide("screen off")
        }
    }

    /** The screen is on again. */
    fun screenOn() {
        if (!running) return
        screenOff = false
        safely("screen on") { decide("screen on") }
    }

    /** True while the quick panel is on screen. */
    val panelShowing: Boolean get() = panel?.isShowing == true

    /** Hands a button event to the quick panel. True when the panel used it. */
    fun panelKey(event: KeyEvent): Boolean =
        try {
            panel?.onKey(event) == true
        } catch (t: Throwable) {
            Log.w(TAG, "panel key failed", t)
            false
        }

    /** Opens the quick panel over whatever is on screen. */
    fun openPanel() {
        if (!running || screenOff) return
        safely("open panel") {
            val p = panel ?: return@safely
            comparing = false
            hint.viewerActed()
            // The panel opens in the same corner, often because of what the note says.
            pill.hide()
            shots.event()
            shownState = null
            p.setScreenZoom(engines.screenZoom)
            p.show()
            desk.open { panel?.refresh() }
            openApps.open(front.pkg, homePkg) { panel?.refresh() }
            val now = SystemClock.uptimeMillis()
            val zoomed = !engines.wanted.isIdentity
            if (remeasure.beginForPanel(now, zoomed, probe.isAvailable, detection.geometry.isLayerSettled)) pacer.event()
            decide("panel opened")
            // Should another app be in front by now, the answer hides the panel again.
            checkFront()
        }
    }

    /** Hides the quick panel. */
    fun closePanel() {
        safely("close panel") {
            panel?.hide()
            comparing = false
            if (running) decide("panel closed")
        }
    }

    /** Opens the panel when it is hidden and hides it when it shows. */
    fun togglePanel() {
        if (panelShowing) closePanel() else openPanel()
    }

    /**
     * The on/off button: switches the zoom off for the film in front, or back to what it was, and
     * says so in a short note. Where the bars cannot be seen it switches between off and a shape,
     * because there the automatic choice does nothing the viewer could see.
     */
    fun toggleZoom() {
        if (!running) return
        safely("toggle") {
            if (offLimits(front.pkg)) return@safely
            // Nothing would happen, so say why instead of "Zoom on", and leave the choice as it is.
            val problem = when {
                !settings.enabled -> R.string.reason_switched_off
                engines.active == null -> R.string.reason_no_engine
                else -> null
            }
            if (problem != null) {
                if (settings.showPill) pill.show(service.getString(problem), engines.screenZoom)
                return@safely
            }
            hint.viewerActed()
            val unseen = detection.cannotBeSeen && verdict.wanted.isIdentity
            val on = keeper.toggle(insteadOfAuto = if (unseen) shapes.shapeFor(front.pkg) else null) { shape ->
                ShapeMemory.zooms(shape, frameAspect)
            }
            decide("on/off button")
            if (!settings.showPill) return@safely
            val choice = keeper.profile.choice
            val text = when {
                !on -> service.getString(R.string.pill_zoom_off)
                !verdict.wanted.isIdentity -> zoomNote(verdict.wanted, verdict.detected)
                // Chosen, but held back for the moment: the film is still being measured, say.
                choice is ZoomChoice.Aspect -> Presets.label(choice.aspect)
                else -> service.getString(R.string.pill_zoom_on)
            }
            // The note is zoomed with the screen, so it is drawn for the zoom the screen is moving to.
            pill.show(text, engines.asOnScreen(engines.wanted))
        }
    }

    // ---------------------------------------------------------------------------------------
    // For testing over ADB
    // ---------------------------------------------------------------------------------------

    /** Counts as watching even when nothing reports playback. For testing with silent test pictures. */
    fun setHold(on: Boolean) {
        hold = on
        if (running) safely("hold") { decide("hold") }
    }

    /**
     * Forgets where the picture was found and measures again. With [alsoScreenshots] it also
     * forgets what was learned about screenshots under each zoom method.
     */
    fun forgetAndMeasure(alsoScreenshots: Boolean) {
        if (!running) return
        safely("reset") {
            if (alsoScreenshots) EngineId.values().forEach { settings.setFlag(SHOTS_FLAG + it.key, null) }
            forgetDetection()
            decide("reset")
        }
    }

    /** The preferences of the film in front, as a starting point for changing one of them. */
    val currentPrefs: ZoomPrefs get() = keeper.profile.prefs

    /** The app in front, or null. */
    val frontPackage: String? get() = front.pkg

    /** The home screen's package while it is in front, else null. */
    val homeInFront: String? get() = front.pkg?.takeIf { running && it == homePkg }

    /** No film and no video app is on screen, nor waiting under a system page: the home screen or a settings page is. */
    val isAtRest: Boolean get() = running && front.pkg != null && offLimits(front.pkg) && !away.isOn && !watch.playing

    /** The zoom that anything drawn over the screen is under. */
    val screenZoom: ZoomSpec get() = engines.screenZoom

    fun nameOf(pkg: String): String = appName(pkg)

    /** A line of another part of the service for the state dump. */
    var alsoDescribe: () -> String? = { null }

    /** Who looks after the kind of picture the apps are asked for: what is on, who would start again, and how to change it. */
    var kindNow: () -> PictureKind? = { null }
    var kindRestarts: () -> String? = { null }
    var switchKind: (PictureKind) -> Unit = {}

    /** Everything the controller knows and why it decided what it did, one fact per line. */
    fun describe(): String {
        val now = SystemClock.uptimeMillis()
        val v = verdict
        val engine = engines.active
        val pkg = front.pkg
        val profile = keeper.profile
        val lines = ArrayList<String>()
        lines += "front app: ${pkg ?: "none"} (${pkg?.let { appName(it) } ?: "-"}), home app: ${homePkg ?: "unknown"}"
        lines += "video app: ${v.videoApp}, may be zoomed: ${v.eligible}, known: ${VideoApps.isKnown(pkg)}, " +
            "never: ${offLimits(pkg)}, has a choice: ${pkg?.let { keeper.hasChoiceFor(it, keeper.title) } ?: false}"
        lines += "playback: session=${if (v.hasSession) "playing=${v.sessionPlaying}" else "none"}, audio=${v.audio}, " +
            "can read sessions=${sensor.canReadSessions}, general=${sensor.now}"
        lines += "watching: ${watch.watching} for ${if (watch.watching) now - watch.sinceMs else 0} ms, playing=${watch.playing}, " +
            "paused=${watch.paused}, hold=$hold"
        lines += "title: ${keeper.title ?: "none"}"
        lines += "choice: ${profile.choice}, remember: ${keeper.scope.key}, for this visit only: ${keeper.keptForVisitOnly}"
        lines += "preferences: ${profile.prefs}"
        lines += "on/off button: cannot be seen=${detection.cannotBeSeen}, shape here=${Presets.label(shapes.shapeFor(pkg).aspect)}"
        lines += "settings: enabled=${settings.enabled}, auto=${settings.autoDetect}, peek=${settings.peek}/${settings.peekMs} ms, " +
            "settle=${settings.settleMs} ms, glide=${settings.glideMs} ms, unzoom when paused=${settings.unzoomWhenPaused}, " +
            "engine=${settings.enginePref}, app engine=${pkg?.let { store.engineFor(it) } ?: "-"}"
        lines += "pixels: steady=${detection.steady}, blind=${detection.blind}, sampler available=${sampler.isAvailable}"
        lines += "edges: ${detection.edges.found}, can measure=${detection.canMeasure}, next in ${detection.edges.dueInMs(now)} ms, " +
            "failures=$edgeFailures, stream began anew=${losses ?: "-"}, checked for nothing=${streamChecks.idle}"
        lines += "stream: measured in layer ${sameStream.known ?: "unknown"}"
        lines += "video surface: ${detection.geometry.rect}, preview=${v.preview}, layer table available=${probe.isAvailable}, " +
            "tunneled=${detection.geometry.isSideband}, on the chip=$filmOnChip, gone=${detection.geometry.noVideo}, measuring again=${remeasure.waiting(now)}"
        lines += "quality: ${quality.describe(now)}, told=${qualityLine(now) ?: "-"}, fast Wi-Fi=${wifi.isHeld}"
        lines += "menu on top: on=${away.isOn}, back=${away.isBack}"
        lines += "dolby gate: ${gate.describe()}"
        lines += "detected: ${v.detected?.rect ?: "nothing"} from ${v.detected?.source ?: "-"}"
        lines += "frame shape: $frameAspect"
        lines += "wanted zoom: ${v.wanted}"
        lines += "engine: ${engine?.id?.key ?: "none ready"} (stretch=${engine?.canStretch}, film only=${engine?.zoomsEverything == false}), asked=${engines.wanted}, " +
            "on screen=${engines.current}, error=${engines.lastError ?: "none"}"
        lines += "engines: " + engines.engines().joinToString { "${it.id.key}=${if (it.isReady) "ready" else "not ready"}" }
        lines += "helper: linked=${helper.isConnected}, display=${helper.displayInfo ?: "-"}, adb paired=${adb.hasPaired}, " +
            "adb failure=${adb.lastFailure ?: "none"}"
        lines += "decision: ${v.decision} because ${v.reason} (${reasonText(v.reason)}), made ${now - v.atMs} ms ago on \"${v.why}\", " +
            "next check in ${v.recheckInMs} ms"
        lines += "buttons: last press ${if (lastKeyMs > 0) "${now - lastKeyMs} ms ago" else "never"}, panel open=$panelShowing, " +
            "comparing=$comparing, screen off=$screenOff"
        alsoDescribe()?.let { lines += it }
        lines += "looks: wanted=${v.looking}, last=${lastLook.name}, screenshots while zoomed: " +
            EngineId.values().joinToString { id ->
                val learned = when (settings.flag(SHOTS_FLAG + id.key)) {
                    true -> "whole"
                    false -> "zoomed"
                    null -> "unknown"
                }
                "${id.key}=$learned"
            } + ", engine says whole=${engine?.screenshotsStayWhole}"
        return lines.joinToString("\n")
    }

    // ---------------------------------------------------------------------------------------
    // The quick panel
    // ---------------------------------------------------------------------------------------

    override fun panelState(): PanelState {
        val engine = engines.active
        val pkg = front.pkg
        val now = SystemClock.uptimeMillis()
        return PanelState(
            appName = pkg?.let { appName(it) } ?: "",
            isDefault = keeper.isDefault,
            isPictureDefault = desk.isDefault,
            kind = kindNow(),
            kindRestarts = kindRestarts(),
            dolbySmooth = if (kindNow() == PictureKind.DOLBY_VISION && HelperCommands.canZoomFilm(helper.displayInfo)) !settings.evenDolby else null,
            picture = desk.now(),
            title = keeper.title,
            choice = keeper.profile.choice,
            prefs = keeper.profile.prefs,
            zoom = engines.current,
            screenZoom = engines.screenZoom,
            detected = detection.detected()?.rect,
            frameAspect = frameAspect,
            remember = keeper.scope,
            canStretch = engine?.canStretch ?: true,
            engineName = engineName(engine?.id),
            notice = panelNotice(),
            closeName = openApps.picked?.let { appName(it) },
            openCount = openApps.apps.size,
            closeFirst = pkg != null && pkg == homePkg,
            quality = qualityLine(now),
            qualityNote = qualityNote(now),
            sizes = ZoomMath.sizesFor(
                keeper.profile.choice, prefsFor(engine), pictureToZoom(detection.detected()), frameAspect,
                uniformOnly = engine?.canStretch == false, canShrink = engine?.canShrink == true,
            ),
        )
    }

    /** What the viewer likes, for a zoom by [engine]. Subtitles lie above the film and are not enlarged with it, so they need no room then. */
    private fun prefsFor(engine: ZoomEngine?): ZoomPrefs =
        if (engine?.zoomsEverything != false) keeper.profile.prefs else keeper.profile.prefs.copy(keepSubtitles = false)

    /**
     * The picture to zoom. That the video fills the screen says nothing about bars inside of it: until
     * those were looked for, a size of the viewer's own has to wait. It would hide them.
     */
    private fun pictureToZoom(detected: Detected?): PictureRect? =
        detected?.takeUnless { it.source == Detected.Source.GEOMETRY && it.rect.isFull() }?.rect

    override fun onPanelAction(action: PanelAction) {
        safely("panel action") {
            when (action) {
                is PanelAction.Choose -> {
                    keeper.choose(action.choice)
                    hint.viewerActed()
                    shapes.chose(front.pkg.takeUnless { offLimits(it) }, action.choice, frameAspect)
                    decide("panel choice")
                }
                is PanelAction.ChangePrefs -> {
                    keeper.changePrefs(action.prefs)
                    decide("panel preferences")
                }
                is PanelAction.Remember -> {
                    keeper.remember(action.scope)
                    decide("panel remember")
                }
                is PanelAction.Compare -> {
                    comparing = action.showOriginal
                    decide("panel compare")
                }
                PanelAction.Reset -> {
                    keeper.reset()
                    hint.viewerActed()
                    decide("panel reset")
                }
                is PanelAction.Tune -> desk.change(action.setting, action.value)
                PanelAction.ResetPicture -> desk.reset()
                is PanelAction.SwitchKind -> switchKind(action.kind)
                // The settings listener tells the controller.
                is PanelAction.PreferSmoothDolby -> settings.evenDolby = !action.smooth
                is PanelAction.PickApp -> openApps.pick(action.forward)
                // Closing the app in front brings up another screen; the panel has no business there.
                PanelAction.CloseApp -> if (openApps.close() == front.pkg) closePanel()
                PanelAction.CloseAllApps -> openApps.closeAll()
                PanelAction.OpenApp -> {
                    // The panel goes away even when the app's screen cannot be opened.
                    safely("open app") {
                        service.startActivity(
                            Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                    closePanel()
                }
                PanelAction.Close -> closePanel()
            }
        }
    }

    /** The single most useful line for the bottom of the panel, or null. */
    private fun panelNotice(): String? {
        return when {
            !settings.enabled -> service.getString(R.string.notice_switched_off)
            offLimits(front.pkg) -> service.getString(R.string.notice_nothing_to_zoom)
            // While the helper is away its zoom may be stuck; the engines say what to do about that.
            engines.active == null && helperZoom.isHolding -> engines.lastError
            engines.active == null -> service.getString(R.string.notice_no_engine)
            keeper.profile.choice == ZoomChoice.Auto && detection.isUnseen -> service.getString(R.string.notice_blind)
            else -> NoticeRule.pick(
                zoomWanted = !engines.wanted.isIdentity,
                error = engines.lastError,
                visitOnly = if (keeper.keptForVisitOnly) service.getString(R.string.notice_saved_for_app) else null,
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // The app in front
    // ---------------------------------------------------------------------------------------

    /** True for screens that are never zoomed: system screens, the home screen and this app's own pages. */
    private fun offLimits(pkg: String?): Boolean =
        VideoAppRule.isOffLimits(pkg, homePkg) || OwnScreens.isPage(pkg, service.packageName)

    /** Asks which app is in front. The answer comes a moment later; a new app is then decided on at once. */
    private fun checkFront() = windows.front { seen ->
        safely("front app") { if (running && onFront(seen)) decide("front app") }
    }

    /** Takes the answer of [checkFront]. Returns true when another app is in front than before. */
    private fun onFront(seen: String?): Boolean {
        // The panel is this app's own window. Should the system ever name it as the app in front,
        // that must not count as the viewer leaving the app the panel was opened over.
        if (panelShowing && seen == service.packageName && seen != front.pkg) return false
        val before = front.pkg
        val nowMs = SystemClock.uptimeMillis()
        val changed = front.offer(seen, nowMs)
        if (changed && stayedAway(before, nowMs)) return false
        val film = front.pkg == service.packageName && OwnScreens.filmInFront
        // Going from the test film to a page of this app, or back, is a change of app although the package stays.
        if (!changed && film == filmInFront) return false
        filmInFront = film
        val pkg = front.pkg
        Log.i(TAG, "front app is now ${pkg ?: "none"}")
        watch.appChanged()
        detection.geometry.appChanged()
        filmOnChip = false
        measureFirst(SystemClock.uptimeMillis())
        comparing = false
        announcedFilm = null
        val title = pkg?.let { sensor.sessionFor(it)?.title }
        knownTitle = Titles.normalize(title)
        keeper.open(pkg, title, passingThrough = offLimits(pkg))
        hint.appChanged(pkg, passingThrough = offLimits(pkg))
        // The panel was opened for the app that has just gone, and a note was about its film.
        if (panelShowing) panel?.hide()
        pill.hide()
        return true
    }

    /** Another page is in front. Returns true when that is only a system page over the film, or the way back from it. */
    private fun stayedAway(before: String?, nowMs: Long): Boolean {
        if (!away.isOn) {
            val onlyFilm = engines.active?.id == EngineId.VIDEO && !engines.wanted.isIdentity && !screenOff
            if (!away.begin(before, front.pkg, onlyFilm, lastPicture, before?.let { sensor.sessionFor(it) } != null, nowMs)) return false
            Log.i(TAG, "${front.pkg ?: "a system menu"} is on top of the film; the zoom stays")
            comparing = false
            if (panelShowing) panel?.hide()
            pill.hide()
            return true
        }
        if (away.onFront(front.pkg, nowMs) == Away.Verdict.LEFT) return false
        // Back: the film should not wait for the usual pace.
        if (away.isBack) awaitFilm()
        return true
    }

    /** Asks the helper, in quick succession, whether the film goes on. */
    private fun awaitFilm() {
        if (!running || !away.isBack) return
        helper.request("FILM") { reply ->
            safely("film after a menu") {
                if (!running || !away.isBack) return@safely
                val film = HelperCommands.film(reply)
                val session = front.pkg?.let { sensor.sessionFor(it) }
                when (if (film == null) Away.Verdict.STAY else away.onFilm(film.runs, film.picture, session?.let { it.playing || it.paused }, SystemClock.uptimeMillis())) {
                    Away.Verdict.STAY -> handler.postDelayed(filmAwaited, AWAIT_FILM_MS)
                    Away.Verdict.SAME_FILM -> {
                        Log.i(TAG, "the film goes on; the zoom stays")
                        losses = film?.lost
                        sameStream.adopt()
                        pacer.event()
                        decide("back from a menu")
                    }
                    Away.Verdict.LEFT -> startOver("another film after a menu")
                }
            }
        }
    }

    /** What is on now is not the film from before the menu: from the normal picture on, everything anew. */
    private fun startOver(why: String) {
        Log.i(TAG, why)
        away.reset()
        if (!engines.wanted.isIdentity) engines.apply(ZoomSpec.IDENTITY, 0L)
        zoomChanges(SystemClock.uptimeMillis())
        watch.appChanged()
        detection.geometry.appChanged()
        filmOnChip = false
        measureFirst(SystemClock.uptimeMillis())
        keeper.open(front.pkg, front.pkg?.let { sensor.sessionFor(it)?.title }, passingThrough = offLimits(front.pkg))
        decide(why)
    }

    private fun forgetDetection() {
        generation++
        chipAskedAt = NOT_SCHEDULED
        losses = null
        streamChecks.reset()
        sameStream.reset()
        surfaceMoves.reset()
        measuringSinceMs = SystemClock.uptimeMillis()
        detection.reset()
        edgeRound++
        detection.edges.reset(guess = edgeKeys().firstNotNullOfOrNull { lastEdges[it] })
        pacer.event()
        shots.event()
    }

    /**
     * Another film or app is on, so nothing measured so far counts. Where the layer table can be
     * read, no zoom comes on before it was, a shape the viewer picked included: seen for the first
     * time through a zoom, a small preview in a menu could not be told from a film.
     */
    private fun measureFirst(nowMs: Long) {
        untitled++
        // What was known of the last film's stream and path says nothing about this one.
        gate.saw(nowMs, runs = false, picture = null)
        forgetDetection()
        if (probe.isAvailable) remeasure.begin(nowMs) else remeasure.done()
    }

    /**
     * The video moved under a zoom that hides how. Forgets what was measured and keeps the zoom
     * off, whatever the viewer chose, until a look at the un-zoomed screen has measured it again.
     */
    private fun measureAgain(nowMs: Long, why: String) {
        Log.i(TAG, "$why; measuring again")
        forgetDetection()
        remeasure.begin(nowMs)
        decide(why)
    }

    private fun onEngineChanged() {
        val id = engines.active?.id
        if (id != lastEngine) {
            Log.i(TAG, "zoom method is now ${id?.key ?: "none"}")
            lastEngine = id
            // Looks taken under the old method do not compare with looks under the new one.
            detection.zoomMoved()
        }
        panel?.setScreenZoom(engines.screenZoom)
        decide("engine")
    }

    // ---------------------------------------------------------------------------------------
    // The decision
    // ---------------------------------------------------------------------------------------

    /** Works out the zoom that should be on right now and asks the engine for it if it is not. */
    private fun decide(why: String) {
        if (!running) return
        if (deciding) {
            // Something called back while a decision was being made; decide again right after it.
            decideAgain = true
            return
        }
        deciding = true
        try {
            var rounds = 0
            do {
                decideAgain = false
                decideNow(why)
            } while (decideAgain && ++rounds < MAX_ROUNDS)
        } finally {
            deciding = false
        }
    }

    private fun decideNow(why: String) {
        val now = SystemClock.uptimeMillis()
        if (away.isOn) {
            // The screen, the switch in the settings and a lost helper count more than the film.
            val holds = settings.enabled && !screenOff && helper.isConnected && engines.active?.id == EngineId.VIDEO
            if (holds && away.onTime(now) == Away.Verdict.STAY) return
            startOver("the film was left")
            return
        }
        val pkg = front.pkg
        val session = pkg?.let { sensor.sessionFor(it) }

        val title = session?.title
        val titleKey = Titles.normalize(title)
        if (titleKey != Titles.normalize(keeper.title)) {
            keeper.open(pkg, title, passingThrough = offLimits(pkg))
            pacer.event()
            // A title that went away says nothing new, and the same one coming back (some apps drop
            // their session while paused) is the same film. Only a new title is a new film to measure.
            if (titleKey != null && titleKey != knownTitle) measureFirst(now)
        }
        if (titleKey != null) knownTitle = titleKey

        val never = offLimits(pkg)
        val videoApp = pkg != null && !never &&
            VideoAppRule.isVideoApp(pkg, homePkg, keeper.hasChoiceFor(pkg, keeper.title), session != null)
        val panelOpen = panelShowing
        // With the panel open the viewer is choosing, and may do so in any app that is not a system screen.
        val eligible = videoApp || (panelOpen && !never)
        val audio = sensor.audioActive
        val playing = PlayingRule.isPlaying(pkg, session?.playing, audio, sensor.now)
        val enabled = settings.enabled
        // Kept through a pause because the viewer wants it that way: then the same film goes on.
        val keptThroughPause = watch.watching && !hold
        // While only the film is enlarged no menu is cut off, so nothing has to give way to one.
        val unzoomWhenPaused = settings.unzoomWhenPaused && engines.active?.zoomsEverything != false
        if (watch.update(now, enabled, videoApp, playing, session?.paused, hold, unzoomWhenPaused)) {
            pacer.event()
            // The last film's bars must not be put on the next one. A title would tell them apart;
            // without one, any start may be another film.
            if (!keptThroughPause && (titleKey == null || watch.isNewFilm)) measureFirst(now)
            // Silence in a menu looks like a pause, so it may still be another film. Should its
            // stream begin anew under the zoom, that is worth a check again.
            else {
                streamChecks.reset()
                surfaceMoves.playbackStarted()
                if (sameStream.playbackStarted(now, zoomed = !engines.wanted.isIdentity)) checkBars()
                // No zoom is on for a full picture, so measuring it anew costs nothing. Kept, it would hold back the next film's bars for a minute.
                if (titleKey == null && engines.wanted.isIdentity && detection.edges.found?.isFull() == true) {
                    edgeRound++
                    detection.edges.doubt()
                }
            }
        }
        // A film that is over, not merely paused, tells nothing about the next one: its stream and its path are gone.
        if (!watch.playing && !watch.paused && !hold) gate.saw(now, runs = false, picture = null)
        if (watch.playing && pkg != null) quality.film(if (titleKey != null) "$pkg|$titleKey" else "$pkg|#$untitled")
        wifi.want(enabled && watch.playing && !screenOff)
        watchPath(enabled && settings.evenDolby && videoApp && !screenOff)
        // Netflix, Prime Video and Apple TV say that they play while they load the next film. The sound tells.
        if (sameStream.sound(audio, now, zoomed = !engines.wanted.isIdentity)) checkBars()
        // Every step along the row counts as a choice; the one that is kept is where the viewer stopped.
        if (!panelOpen) shapes.settle()
        // Counted on a clock that also runs in standby: the evening ends there too.
        val clock = SystemClock.elapsedRealtime()
        val active = !screenOff && (watch.playing || watch.paused || hold || panelOpen)
        if (keeper.idle(clock, active)) {
            Log.i(TAG, "the choice for this visit has ended")
        }

        val profile = keeper.profile
        detection.canMeasure = helper.isConnected && now >= noEdgesUntil && HelperCommands.canMeasure(helper.displayInfo)
        val detected = detection.detected()
        val fillsScreen = detection.geometry.rect?.isFull() != false
        val preferred = MethodRule.prefer(
            chosen = pkg?.let { store.engineFor(it) } ?: settings.enginePref,
            now = engines.preferred,
            sideband = detection.geometry.isSideband,
            videoReady = MethodRule.isChipThere(engineOf(EngineId.VIDEO)?.isReady == true, helper.isConnected, helper.displayInfo),
            onChip = filmOnChip,
            fillsScreen = fillsScreen,
            followsPixels = detected?.let { profile.choice == ZoomChoice.Auto && it.source == Detected.Source.PIXELS },
            cropWhole = learnedWhole(EngineId.DISPLAY_CROP) ?: engineOf(EngineId.DISPLAY_CROP)?.screenshotsStayWhole,
            oversizeWhole = learnedWhole(EngineId.DISPLAY_OVERSIZE),
        )
        if (engines.preferred != preferred) {
            // The new method would at once be given the zoom still wanted for the old one.
            // What is wanted now is worked out below, and asked for there.
            if (MethodRule.isOffFirst(engines.active?.id, preferred) && !engines.wanted.isIdentity) {
                engines.apply(ZoomSpec.IDENTITY, 0L)
                zoomChanges(now)
            }
            engines.preferred = preferred
        }
        val engine = engines.active
        val zoomsEverything = engine?.zoomsEverything != false
        val peek = settings.peek && zoomsEverything
        observeScreen(now)

        val preview = detection.isPreview
        // With the panel open the viewer sees what a choice does, also while a menu is on screen.
        val noVideo = detection.geometry.noVideo && !panelOpen
        val measuringAgain = remeasure.waiting(now)
        var wanted = if (!eligible || preview || noVideo || measuringAgain) {
            ZoomSpec.IDENTITY
        } else {
            val prefs = prefsFor(engine)
            val bars = pictureToZoom(detected)?.takeIf { MethodRule.canRemoveBars(zoomsEverything, fillsScreen) }
            ZoomMath.zoomFor(profile.choice, prefs, bars, frameAspect, engine?.canStretch == false, engine?.canShrink == true)
        }
        // A zoom too small to see is not worth the flicker of switching it on. A size that the viewer set is.
        val ownSize = abs(profile.prefs.extra - 1f) > ZoomSpec.EPSILON
        if (!ownSize && wanted.sx < MIN_ZOOM && wanted.sy < MIN_ZOOM) wanted = ZoomSpec.IDENTITY

        val situation = Situation(
            nowMs = now,
            enabled = enabled,
            panelOpen = panelOpen,
            comparing = comparing,
            watching = watch.watching,
            watchingSinceMs = watch.sinceMs,
            lastKeyMs = lastKeyMs,
            peek = peek,
            peekMs = settings.peekMs,
            settleMs = settings.settleMs,
            wanted = wanted,
        )
        val decision = if (screenOff) Decision.Rest else AutoPilot.decide(situation)
        var target = (decision as? Decision.Zoom)?.zoom ?: ZoomSpec.IDENTITY
        // A Dolby Vision film is enlarged only on the fast picture path, and gets that only once its stream is fine.
        val zoomedNow = !engines.wanted.isIdentity
        val calm = watch.playing && now - watch.playingSinceMs >= CALM_MS && (lastKeyMs <= 0 || now - lastKeyMs >= CALM_MS)
        var sharpening = false
        if (gate.isConcerned && watch.playing) askAboutChip(now)
        val step = gate.step(now, wants = !target.isIdentity, zoomed = zoomedNow, calm = calm)
        val changes = (step == DolbyGate.Step.ADVANCE && !target.isIdentity) || (step == DolbyGate.Step.RETREAT && gate.isFast)
        // The order for the path must not wait behind a measurement of the bars, with the loading screen up: that gives way.
        laneWanted = changes && spotsOnTheWay > 0
        if (laneWanted) {
            edgeRound++
            detection.edges.cancel(now)
        }
        when {
            laneWanted -> target = engines.wanted
            step == DolbyGate.Step.FREE -> Unit
            step == DolbyGate.Step.HOLD -> target = engines.wanted
            step == DolbyGate.Step.WAIT -> {
                sharpening = !target.isIdentity
                target = ZoomSpec.IDENTITY
            }
            step == DolbyGate.Step.ADVANCE -> if (changes) {
                changePath(fast = true, why)
                target = engines.wanted
            }
            changes -> {
                changePath(fast = false, why)
                target = engines.wanted
            }
            else -> target = ZoomSpec.IDENTITY
        }
        if (!sameZoom(target, engines.wanted)) {
            Log.i(TAG, "zoom ${engines.wanted} -> $target ($why)")
            glideMs = when {
                target.isIdentity || panelOpen -> settings.glideMs
                // Growing for a film: slowly, so that it is hardly noticed.
                else -> settings.glideMs * SLOWLY
            }
            engines.apply(target, glideMs)
            zoomChanges(now)
            // Also while the panel is hidden: the short note is zoomed with the screen just the same,
            // and has to move for as long as the screen does.
            panel?.setScreenZoom(engines.screenZoom, glideMs)
            observeScreen(now)
            // With no zoom method ready nothing comes on, so there is nothing to announce.
            if (!target.isIdentity && engine != null) announce(target, pkg, detected, panelOpen)
        }

        handler.removeCallbacks(recheck)
        var wait = if (screenOff) -1L else AutoPilot.recheckIn(situation)
        // Should the new measurement never come, the zoom must not stay off for it.
        if (measuringAgain && !screenOff) wait = remeasure.leftMs(now) + RECHECK_SLACK_MS
        // A Dolby Vision film is looked at often: its stream gets finer, or coarse again, at any time.
        if (gate.isConcerned && watch.playing && !screenOff) wait = if (wait < 0) CHIP_SOON_MS else minOf(wait, CHIP_SOON_MS)
        if (wait >= 0) handler.postDelayed(recheck, wait)

        val reason = Reasoner.explain(
            ReasonInput(
                screenOff = screenOff,
                enabled = enabled,
                engineReady = engine != null,
                zooming = !target.isIdentity,
                panelOpen = panelOpen,
                comparing = comparing,
                eligible = eligible,
                choice = profile.choice,
                watching = watch.watching,
                paused = watch.paused,
                preview = preview,
                wantedNone = wanted.isIdentity,
                blind = detection.isUnseen,
                source = detected?.source,
                settling = watch.watching && now - watch.sinceMs < settings.settleMs,
                sharpening = sharpening,
                peeking = peek && lastKeyMs > 0 && now - lastKeyMs < settings.peekMs,
                measuringAgain = measuringAgain,
                noVideo = noVideo,
                measuring = detection.isMeasuring,
            ),
        )
        // Looking is for finding the picture: while a film runs or the viewer is choosing, and not
        // when the viewer has said "off" (unless the panel is open, to show what is seen).
        val looking = enabled && !screenOff && eligible &&
            (panelOpen || ((watch.playing || hold) && profile.choice != ZoomChoice.Off))
        verdict = Verdict(
            atMs = now,
            why = why,
            videoApp = videoApp,
            eligible = eligible,
            hasSession = session != null,
            sessionPlaying = session?.playing,
            audio = audio,
            detected = detected,
            preview = preview,
            wanted = wanted,
            decision = decision,
            reason = reason,
            recheckInMs = wait,
            looking = looking,
        )
        val unseen = reason == Reason.BLIND && profile.choice == ZoomChoice.Auto && (watch.playing || hold) &&
            !panelOpen && engine != null && settings.showPill
        if (hint.due(clock, keeper.title, unseen, active)) {
            Log.i(TAG, "telling the viewer how to open the panel")
            val text = service.getString(R.string.pill_hint, words.hotkey(settings.hotkey))
            pill.show(text, engines.asOnScreen(engines.wanted), ZoomHint.SHOW_MS)
        }
        scheduleLook(now)
        handler.removeCallbacks(feedback)
        handler.post(feedback)
    }

    private fun sameZoom(a: ZoomSpec, b: ZoomSpec): Boolean = (a.isIdentity && b.isIdentity) || a.closeTo(b)

    /**
     * Notes the zoom on everything that is drawn, so each look can be judged by the zoom it was
     * taken under. While only the film is enlarged, inside the video chip, every look is a clean one.
     */
    private fun observeScreen(nowMs: Long) {
        if (screen.observe(engines.screenZoom, nowMs, glideMs)) {
            detection.zoomMoved()
            shots.event()
            lastLook = Look.MOVING
        }
    }

    private fun engineOf(id: EngineId) = engines.engines().firstOrNull { it.id == id }

    /** What was learned about screenshots under method [id], or null when nothing yet. */
    private fun learnedWhole(id: EngineId): Boolean? = settings.flag(SHOTS_FLAG + id.key)

    // ---------------------------------------------------------------------------------------
    // Looking for the picture
    // ---------------------------------------------------------------------------------------

    private fun scheduleLook(nowMs: Long) {
        if (!verdict.looking) {
            if (lookDueAt != NOT_SCHEDULED) {
                handler.removeCallbacks(lookTick)
                lookDueAt = NOT_SCHEDULED
            }
            return
        }
        var at = if (lookDueAt == NOT_SCHEDULED) nowMs + FIRST_LOOK_MS else lookDueAt
        // The moment a zoom has gone quiet is the first moment a look is worth something again.
        val quiet = screen.quietAtMs + QUIET_SLACK_MS
        if (quiet > nowMs && quiet < at) at = quiet
        if (at != lookDueAt) {
            handler.removeCallbacks(lookTick)
            handler.postAtTime(lookTick, at)
            lookDueAt = at
        }
    }

    /** One look: the accessibility tree each time, the layer table and a screenshot when they are due. */
    private fun look(nowMs: Long) {
        // The page on top says nothing about the film under it.
        if (away.isOn) return
        val pkg = front.pkg ?: return
        observeScreen(nowMs)
        // Nobody knows whether the helper's zoom is still up, so a look now could mean anything.
        if (helperZoom.isHolding) return
        val kind = screen.look(nowMs)
        val zoom = screen.zoom
        val engineId = engines.active?.id
        if (kind != lastLook) {
            lastLook = kind
            // A zoom that has just settled or just come off is a moment worth a read of the layers.
            if (kind != Look.MOVING) pacer.event()
        }
        if (kind == Look.MOVING) return
        val asked = generation

        windows.video { seen ->
            safely("video view") { if (stillValid(asked, kind, zoom, engineId)) onTree(seen, kind, engineId) }
        }

        if (probe.isAvailable && pacer.due(nowMs)) {
            pacer.started(nowMs)
            probe.probe(pkg) { answer ->
                safely("layers") {
                    pacer.finished()
                    if (stillValid(asked, kind, zoom, engineId)) onLayer(answer, kind, zoom, engineId, nowMs)
                }
            }
        }

        askAboutChip(nowMs)
        if (sameStream.isOverdue(nowMs)) checkBars()
        measureEdges(nowMs)

        // Where the projector can be asked, no picture of the screen is taken: under a film in 4K each
        // one stops the picture for more than half a second on the projector.
        val wantPixels = allowFrameCapture(Build.DEVICE, Build.MODEL, detection.canMeasure) &&
            (keeper.profile.choice == ZoomChoice.Auto || panelShowing)
        val shotsWhole = engineId?.let { learnedWhole(it) }
        val shotDue = panelShowing || shots.due(nowMs, zoomed = kind == Look.ZOOMED)
        if (wantPixels && shotDue && sampler.isAvailable && detection.wantsPixels(kind, zoom, shotsWhole)) {
            shots.taken(nowMs)
            sampler.sample { reading ->
                safely("pixels") {
                    if (reading != null && stillValid(asked, kind, zoom, engineId)) {
                        onPixels(reading, kind, zoom, engineId, shotsWhole)
                    }
                }
            }
        }
    }

    /** Now and then, asks the helper whether the film in front runs through the video chip. */
    private fun askAboutChip(nowMs: Long) {
        if (engineOf(EngineId.VIDEO)?.isReady != true) return
        // A Dolby Vision film waits for its stream to get fine, and must leave the fast path soon when it turns coarse.
        val every = if (gate.isConcerned) CHIP_SOON_MS else CHIP_EVERY_MS
        if (chipAskedAt != NOT_SCHEDULED && nowMs - chipAskedAt < every) return
        chipAskedAt = nowMs
        val asked = generation
        helper.request("FILM") { reply ->
            safely("video chip") {
                if (!running || asked != generation) return@safely
                val film = HelperCommands.film(reply) ?: return@safely
                // A paused film may be taken off the chip. That does not make it another kind of film.
                val news = (film.runs || watch.playing) && gate.saw(SystemClock.uptimeMillis(), film.runs, film.picture)
                if (news) Log.i(TAG, "film in the video chip: ${gate.describe()}")
                safely("quality") { onQuality(film) }
                val runs = film.runs || (filmOnChip && !watch.playing)
                if (runs != filmOnChip) {
                    filmOnChip = runs
                    decide("video chip")
                } else if (news) {
                    decide("film")
                }
                val before = losses
                losses = film.lost
                if (before != null && film.lost > before) onStreamAnew()
            }
        }
    }

    /**
     * Changes the picture path of a Dolby Vision film. On the way in the film keeps its size: it grows
     * once the picture is back on the new path ([decideNow] does that), smoothly and with no shade, like
     * any other film. On the way out the zoom goes first. The projector itself is dark for a third to
     * half a second while it changes the path (measured). No loading screen is laid over that: the
     * viewer found a longer dark screen worse.
     */
    private fun changePath(fast: Boolean, why: String) {
        gate.began()
        Log.i(TAG, if (fast) "Dolby Vision film: the fast path, then the zoom ($why)" else "Dolby Vision film: zoom off, then the usual path ($why)")
        if (!fast) zoomAtOnce(ZoomSpec.IDENTITY)
        // The helper answers when the picture is back to stay.
        helper.request(HelperCommands.fastPath(fast)) { reply ->
            safely("dolby") {
                val ok = HelperWire.isOk(reply)
                Log.i(TAG, "fast picture path: asked for $fast, answer $reply")
                gate.ended(SystemClock.uptimeMillis(), fast = if (ok) fast else !fast, ok = ok)
                if (running) decide("dolby change")
            }
        }
    }

    /** Sets the zoom without a glide, for a change that nobody sees happen. */
    private fun zoomAtOnce(target: ZoomSpec) {
        if (sameZoom(target, engines.wanted)) return
        val now = SystemClock.uptimeMillis()
        Log.i(TAG, "zoom ${engines.wanted} -> $target (at once)")
        glideMs = 0L
        engines.apply(target, 0L)
        zoomChanges(now)
        panel?.setScreenZoom(engines.screenZoom, 0L)
        observeScreen(now)
    }

    /** Tells the helper whether to look out for Dolby Vision films, when that has changed. */
    private fun watchPath(on: Boolean) {
        if (!helper.isConnected || !HelperCommands.canZoomFilm(helper.displayInfo)) {
            pathWatched = null
            return
        }
        if (pathWatched == on) return
        pathWatched = on
        helper.request(HelperCommands.watchPath(on)) { reply ->
            safely("path watch") { if (!HelperWire.isOk(reply)) pathWatched = null }
        }
        if (on) {
            awaitOpening(known = false)
        } else {
            openingCover = false
            showCurtain()
        }
    }

    /** Puts the loading screen up or takes it down, as the film's opening and a change of its path ask. */
    private fun showCurtain() {
        val closed = running && !screenOff && openingCover && !panelShowing
        if (curtainClosed && !closed) curtainGoneAt = SystemClock.uptimeMillis() + Curtain.FADE_MS + COVER_SLACK_MS
        curtainClosed = closed
        if (closed) curtain.close(soft = false) else curtain.open()
    }

    /**
     * Waits for the helper's word that a Dolby Vision film is opening, and draws the curtain until it
     * has opened. One question is always on its way while films are looked out for.
     */
    private fun awaitOpening(known: Boolean) {
        if (openingAsked) return
        openingAsked = true
        helper.request(HelperCommands.openingNews(known)) { reply ->
            safely("opening") {
                openingAsked = false
                val opening = HelperCommands.isOpening(reply)
                openingCover = opening == true
                showCurtain()
                if (!running || pathWatched != true) return@safely
                if (opening != null) awaitOpening(opening) else handler.postDelayed(openingAgain, OPENING_AGAIN_MS)
            }
        }
    }

    /** Takes what the helper said about the film's picture. A trailer in a menu says nothing about the film. */
    private fun onQuality(film: HelperCommands.Film) {
        val picture = film.picture
        if (away.isOn) return
        if (film.runs && picture != null) lastPicture = picture
        when {
            !watch.playing || detection.isPreview -> Unit
            !film.runs -> quality.gone()
            picture != null -> {
                val now = SystemClock.uptimeMillis()
                quality.saw(now, picture.copy(fastPath = null))
            }
        }
    }

    /** Counts the time and the traffic of the film that plays. */
    private fun followQuality() {
        if (!running) return
        val now = SystemClock.uptimeMillis()
        val playing = settings.enabled && watch.playing && !screenOff
        quality.tick(now, playing, if (playing) TrafficStats.getTotalRxBytes() else -1L)
        // With the zoom switched off for this film nobody looks for its picture, so ask from here.
        if (playing && !verdict.looking && !helperZoom.isHolding) askAboutChip(now)
        sampleFramePace(now)
    }

    private fun sampleFramePace(nowMs: Long) {
        val name = videoLayerName ?: return
        if (!running || !watch.playing || screenOff || framePacePending || nowMs - framePaceAt < 2_000L) return
        framePaceAt = nowMs
        framePacePending = true
        helper.request("PACE $name") { reply ->
            safely("frame pace") {
                framePacePending = false
                Log.i(TAG, "frame pace reply: $reply")
                val pace = if (HelperWire.isOk(reply) && reply?.contains("steady=") == true) {
                    FramePace(reply.contains("steady=1"))
                } else null
                Log.i(TAG, "frame pace: $pace for $name")
                if (framePace != pace) {
                    framePace = pace
                    panel?.refresh()
                }
            }
        }
    }

    private fun qualityLine(nowMs: Long): String? {
        val film = quality.quality(nowMs)?.takeUnless { detection.isPreview } ?: return null
        val line = QualityWriter.line(film, qualityWords)
        val pace = framePace ?: return line
        return line + " · " + qualityWords.say(if (pace.steady) Word.QUALITY_STEADY else Word.QUALITY_UNEVEN)
    }

    private fun qualityNote(nowMs: Long): String? =
        quality.quality(nowMs)?.takeUnless { detection.isPreview }?.let { QualityWriter.note(it, qualityWords) }

    /**
     * The film's stream has begun anew under its zoom: with a sharper or coarser picture, or with
     * the next film. A title would tell which. Without one the layers do: they are read at the next
     * look, and the zoom stays when nothing but the quality has changed.
     */
    private fun onStreamAnew() {
        // Also before a check: the bars it finds are to be known as those of the layer that is there now.
        pacer.event()
        if (sameStream.streamAnew(SystemClock.uptimeMillis(), watch.playing)) checkBars()
    }

    /**
     * The next film may be on. Checks the place of the bars, which takes less than a second. When
     * that has found nothing new a few times, it is left alone.
     */
    private fun checkBars() {
        if (keeper.title != null || keeper.profile.choice != ZoomChoice.Auto || engines.wanted.isIdentity) return
        if (detection.edges.found == null || !streamChecks.isDue(SystemClock.uptimeMillis())) return
        edgeRound++
        detection.edges.doubt()
        decide("the stream began anew")
    }

    // ---------------------------------------------------------------------------------------
    // Measuring the bars on the projected picture itself
    // ---------------------------------------------------------------------------------------

    /**
     * The app shows its video in another place, so it is most likely another video: a film after the
     * trailer in the menu. Under a zoom the place alone says nothing, and the zoom must not jump.
     */
    private fun surfaceMoved() {
        val rect = detection.geometry.rect
        val tunneled = detection.geometry.isSideband
        if (detection.edges.found == null || !engines.wanted.isIdentity) return surfaceMoves.follow(rect, tunneled)
        if (!surfaceMoves.isDue(rect, tunneled, SystemClock.uptimeMillis())) return
        edgeRound++
        detection.edges.doubt()
    }

    /** What the measured edges are kept under: this film if it has a title, and this app. */
    private fun edgeKeys(): List<String> {
        val pkg = front.pkg ?: return emptyList()
        return listOfNotNull(Titles.normalize(keeper.title)?.let { "$pkg|$it" }, pkg)
    }

    /** The zoom has just been changed: points measured before that belong to another picture. */
    private fun zoomChanges(nowMs: Long) {
        zoomChangedAt = nowMs
        edgeRound++
        detection.edges.cancel(nowMs)
    }

    private fun wantsEdges(): Boolean = running && detection.canMeasure && verdict.looking && !helperZoom.isHolding &&
        (keeper.profile.choice == ZoomChoice.Auto || panelShowing) &&
        !detection.isPreview && !detection.geometry.noVideo &&
        // The light meter sees the loading screen too, and would take it for the film.
        !curtainClosed && SystemClock.uptimeMillis() >= curtainGoneAt && !laneWanted

    /**
     * Asks the projector where the picture ends, a few points at a time: each answer leads to the
     * next points, so one measurement is over in two or three seconds. While the film is enlarged
     * only a few points are looked at now and then, to notice bars that are still there.
     */
    private fun measureEdges(nowMs: Long) {
        handler.removeCallbacks(edgesDue)
        // A size under 100 % leaves bars on purpose: they are no sign of another picture.
        if (away.isOn || !wantsEdges() || ZoomMath.leavesBars(engines.wanted, detection.edges.found)) return
        val settles = glideMs + if (engines.active?.zoomsEverything == false) FILM_SETTLES_MS else ScreenWatch.QUIET_MS
        var wait = zoomChangedAt + settles - nowMs
        if (wait <= 0) {
            val spots = detection.edges.begin(nowMs, zoomed = !engines.wanted.isIdentity)
            if (spots != null) {
                askForBrightness(spots)
                return
            }
            wait = detection.edges.dueInMs(nowMs)
        }
        handler.postDelayed(edgesDue, wait.coerceAtLeast(1L))
    }

    private fun askForBrightness(spots: List<Spot>) {
        val round = edgeRound
        spotsOnTheWay++
        // A film that is shown smaller has its borders further in. The points are places in the film.
        val size = engines.wanted.size
        helper.request(HelperCommands.measure(spots.map { it.onFilm(size) })) { reply ->
            safely("edges") {
                spotsOnTheWay = (spotsOnTheWay - 1).coerceAtLeast(0)
                // A change of the picture path was waiting for this to be out of its way.
                if (laneWanted && spotsOnTheWay == 0 && running) decide("dolby")
                if (!running || round != edgeRound) return@safely
                val now = SystemClock.uptimeMillis()
                val brightness = HelperCommands.brightness(reply, spots.size)
                when {
                    brightness == null -> onCannotMeasure(reply, now)
                    wantsEdges() -> onBrightness(brightness, now)
                    else -> detection.edges.cancel(now)
                }
            }
        }
    }

    private fun onBrightness(brightness: List<Int>, nowMs: Long) {
        edgeFailures = 0
        val before = detection.edges.found
        val more = detection.edges.offer(brightness, nowMs)
        if (more != null) {
            askForBrightness(more)
            return
        }
        val found = detection.edges.found
        if (found != before) {
            Log.i(TAG, "measured picture: ${found ?: "to be measured again"}")
            if (found != null) {
                rememberEdges(found)
                sameStream.measured()
            }
            decide("edges")
        }
        measureEdges(nowMs)
    }

    private fun rememberEdges(found: PictureRect) {
        if (lastEdges.size > MAX_LAST_EDGES) lastEdges.clear()
        val keys = edgeKeys()
        // The stream began anew and shows something else: the next time it does counts as the first.
        if (keys.isNotEmpty() && lastEdges[keys.first()]?.closeTo(found, EdgeFinder.SAME) != true) {
            streamChecks.reset()
        }
        for (key in keys) lastEdges[key] = found
    }

    /** The projector did not answer the question. After a few times it is left alone for a while, and screenshots have to do. */
    private fun onCannotMeasure(reply: String?, nowMs: Long) {
        detection.edges.cancel(nowMs)
        if (++edgeFailures < MAX_EDGE_FAILURES) return
        Log.w(TAG, "the picture cannot be measured: ${reply ?: "no answer"}")
        edgeFailures = 0
        noEdgesUntil = nowMs + NO_EDGES_MS
        decide("cannot measure")
    }

    private fun onTree(seen: PictureRect?, kind: Look, engineId: EngineId?) {
        when (detection.geometry.onTree(seen, kind, engineId)) {
            Outcome.SAME -> surfaceMoved()
            Outcome.CHANGED -> {
                pacer.event()
                surfaceMoved()
                decide("video surface")
            }
            Outcome.FORGET -> measureAgain(SystemClock.uptimeMillis(), "the video surface moved under the zoom")
        }
    }

    /** True when an answer asked for under ([kind], [zoom], [engineId]) still describes the screen. */
    private fun stillValid(asked: Int, kind: Look, zoom: ZoomSpec, engineId: EngineId?): Boolean {
        if (!running || asked != generation) return false
        val now = SystemClock.uptimeMillis()
        observeScreen(now)
        if (helperZoom.isHolding) return false
        return screen.look(now) == kind && screen.zoom.closeTo(zoom) && engines.active?.id == engineId
    }

    private fun onLayer(answer: LayerProbe.Answer, kind: Look, zoom: ZoomSpec, engineId: EngineId?, askedAtMs: Long) {
        val layer = answer.layer
        if (layer?.name != videoLayerName) {
            videoLayerName = layer?.name
            framePace = null
            framePaceAt = 0L
            framePacePending = false
        }
        // A table that could not be read says nothing about the video.
        val outcome = if (!answer.readable) Outcome.SAME else detection.geometry.onLayer(
            layer?.frame, layer?.sourceWidth ?: 0f, layer?.sourceHeight ?: 0f, kind, engineId, zoom,
            sideband = layer?.isSideband == true,
        )
        pacer.result(quiet = kind == Look.CLEAN && outcome == Outcome.SAME)
        if (detection.forgetIfFilmLeft()) {
            edgeRound++
            shots.event()
        }
        // A look that found no video has to be repeated before it counts, and soon. While a film is
        // loading there is no video either: that one is waited for closely, or its zoom comes late.
        val loading = detection.geometry.noVideo && watch.playing &&
            SystemClock.uptimeMillis() - measuringSinceMs < LOADING_MS
        if (answer.readable && (detection.geometry.isLayerInDoubt || loading)) pacer.event()
        // This is the look at the un-zoomed screen that a wait for a new measurement is for. When
        // the table cannot be read there is nothing to wait for.
        val measuredAgain = kind == Look.CLEAN && remeasure.waiting(SystemClock.uptimeMillis()) &&
            (detection.geometry.isLayerSettled || !answer.readable)
        if (measuredAgain) remeasure.done()
        when (outcome) {
            Outcome.SAME -> if (measuredAgain) decide("measured again")
            Outcome.CHANGED -> {
                surfaceMoved()
                decide("video layer")
            }
            Outcome.FORGET -> measureAgain(SystemClock.uptimeMillis(), "the video layer changed under the zoom")
        }
        val stream = layer?.identity?.let { id ->
            val hasSize = layer.sourceWidth > 0f && layer.sourceHeight > 0f
            StreamLayer(id, if (hasSize) layer.sourceWidth / layer.sourceHeight else null)
        }
        when (sameStream.onLayer(stream, askedAtMs, watch.playing)) {
            true -> checkBars()
            false -> Log.i(TAG, "the stream began anew in the same layer; the zoom stays")
            null -> if (sameStream.isWaiting) pacer.event()
        }
    }

    private fun onPixels(reading: FrameReading, kind: Look, zoom: ZoomSpec, engineId: EngineId?, shotsWhole: Boolean?) {
        val now = SystemClock.uptimeMillis()
        val before = detection.detected()
        val blindBefore = detection.blind
        hint.looked(reading)
        val news = detection.isNews(reading)
        val outcome = detection.onPixels(reading, now, kind, zoom, shotsWhole)
        shots.result(now, news || outcome.changed)
        val learned = outcome.learnedWhole
        if (learned != null && engineId != null) {
            Log.i(TAG, "screenshots under ${engineId.key} show the ${if (learned) "whole frame" else "zoomed picture"}")
            settings.setFlag(SHOTS_FLAG + engineId.key, learned)
        }
        if (outcome.changed || blindBefore != detection.blind || before != detection.detected()) decide("pixels")
    }

    // ---------------------------------------------------------------------------------------
    // Telling the viewer and the app's screens
    // ---------------------------------------------------------------------------------------

    /** Shows the short note for a zoom that is new for this film; a zoom coming back after a peek is not news. */
    private fun announce(target: ZoomSpec, pkg: String?, detected: Detected?, panelOpen: Boolean) {
        val film = "$pkg|${Titles.normalize(keeper.title)}"
        if (film == announcedFilm && announcedZoom?.closeTo(target, ANNOUNCE_TOLERANCE) == true) return
        announcedFilm = film
        announcedZoom = target
        if (panelOpen || !settings.showPill) return
        pill.show(zoomNote(target, detected), engines.asOnScreen(target))
    }

    /** "2.39:1 · 134%": the picture's shape and how far it is enlarged. */
    private fun zoomNote(zoom: ZoomSpec, detected: Detected?): String {
        val aspect = when (val choice = keeper.profile.choice) {
            is ZoomChoice.Aspect -> choice.aspect
            else -> (detected?.rect ?: PictureRect.FULL).aspect(frameAspect).let { Presets.nearest(it) ?: it }
        }
        return service.getString(R.string.pill_zoom, Presets.label(aspect), ZoomMath.percentLabel(zoom))
    }

    private fun giveFeedback() {
        if (!running) return
        val p = panel
        if (p != null && p.isShowing) {
            val state = panelState()
            if (state != shownState) {
                if (state.screenZoom != shownState?.screenZoom) p.setScreenZoom(state.screenZoom)
                shownState = state
                p.refresh()
            }
        } else {
            shownState = null
        }
        val v = verdict
        val engine = engines.active
        val playingLine = when {
            watch.playing -> keeper.title ?: service.getString(R.string.playing_untitled)
            watch.paused -> keeper.title?.let { service.getString(R.string.paused_titled, it) }
                ?: service.getString(R.string.paused_untitled)
            else -> null
        }
        val error = engines.lastError ?: if (helper.isConnected) null else adb.lastFailure
        val reason = reasonText(v.reason)
        // The status is read on one of this app's pages, which is then itself in front. So what was
        // last true of a film that ran is kept; the passing states on the way out of it say nothing.
        val film = v.videoApp && (watch.playing || hold) && v.reason != Reason.PEEKING &&
            v.reason != Reason.SETTLING && v.reason != Reason.SCREEN_OFF
        val now = SystemClock.uptimeMillis()
        if (film) lastQuality.tell(quality.key, qualityLine(now), qualityNote(now))
        FrameXStatus.update {
            it.copy(
                engineName = engineName(engine?.id),
                helperConnected = helper.isConnected,
                displayInfo = helper.displayInfo,
                canReadSessions = sensor.canReadSessions,
                canSeeScreen = sampler.isAvailable,
                frontApp = if (film) front.pkg else it.frontApp,
                playing = if (film) playingLine else it.playing,
                zoom = if (film) engines.current else it.zoom,
                reason = if (film) reason else it.reason,
                lastError = error,
                quality = lastQuality.line,
                qualityNote = lastQuality.note,
            )
        }
    }

    private fun reasonText(reason: Reason): String {
        val app = front.pkg?.let { appName(it) } ?: ""
        return when (reason) {
            Reason.SCREEN_OFF -> service.getString(R.string.reason_screen_off)
            Reason.SWITCHED_OFF -> service.getString(R.string.reason_switched_off)
            Reason.NO_ENGINE -> service.getString(R.string.reason_no_engine)
            Reason.COMPARING -> service.getString(R.string.reason_comparing)
            Reason.NOT_A_VIDEO_APP -> service.getString(R.string.reason_not_a_video_app)
            Reason.CHOICE_OFF -> service.getString(R.string.reason_choice_off)
            Reason.NOT_PLAYING -> service.getString(R.string.reason_not_playing)
            Reason.PAUSED -> service.getString(R.string.reason_paused)
            Reason.PREVIEW -> service.getString(R.string.reason_preview)
            Reason.BLIND -> service.getString(R.string.reason_blind)
            Reason.LOOKING -> service.getString(R.string.reason_looking)
            Reason.MEASURING -> service.getString(R.string.reason_measuring)
            Reason.NO_BARS -> service.getString(R.string.reason_no_bars)
            Reason.SHAPE_FITS -> service.getString(R.string.reason_shape_fits)
            Reason.SETTLING -> service.getString(R.string.reason_settling)
            Reason.SHARPENING -> service.getString(R.string.reason_sharpening)
            Reason.PEEKING -> service.getString(R.string.reason_peeking)
            Reason.ZOOM_PIXELS -> service.getString(R.string.reason_zoom_pixels, app)
            Reason.ZOOM_GEOMETRY -> service.getString(R.string.reason_zoom_geometry, app)
            Reason.ZOOM_SHAPE -> {
                val aspect = (keeper.profile.choice as? ZoomChoice.Aspect)?.aspect ?: frameAspect
                service.getString(R.string.reason_zoom_shape, app, Presets.label(aspect))
            }
        }
    }

    private fun engineName(id: EngineId?): String? = when (id) {
        EngineId.DISPLAY_CROP -> service.getString(R.string.engine_display)
        EngineId.DISPLAY_OVERSIZE -> service.getString(R.string.engine_display_oversize)
        EngineId.VIDEO -> service.getString(R.string.engine_video)
        EngineId.MAGNIFY -> service.getString(R.string.engine_magnifier)
        null -> null
    }

    // ---------------------------------------------------------------------------------------
    // Facts about the device
    // ---------------------------------------------------------------------------------------

    /** The app's visible name ("Netflix"), or its package name when the system will not say. */
    private fun appName(pkg: String): String = appNames.getOrPut(pkg) {
        try {
            val pm = service.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        } catch (e: RuntimeException) {
            Log.w(TAG, "no name for $pkg", e)
            pkg
        }
    }

    /** The home screen's package, which must never be zoomed. Null when the system does not name one. */
    private fun resolveHome(): String? = try {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val found = service.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        // "android" is the system's chooser, shown when no home app has been picked.
        found?.activityInfo?.packageName?.takeIf { it != "android" }
    } catch (e: RuntimeException) {
        Log.w(TAG, "could not find the home app", e)
        null
    }

    /**
     * What was learned about screenshots holds for one build of the system. After a system update
     * it is learned again: a stale "screenshots stay whole" would make the zoom go on and off for
     * ever, because every look while zoomed would then seem to show a picture without bars.
     */
    private fun forgetScreenshotsAfterUpdate() {
        val build = Build.FINGERPRINT ?: return
        if (settings.text(SHOTS_BUILD) == build) return
        EngineId.values().forEach { settings.setFlag(SHOTS_FLAG + it.key, null) }
        settings.setText(SHOTS_BUILD, build)
    }

    /** Width divided by height of the real screen. */
    private fun readFrameAspect(): Float = try {
        val display = (service.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
        val size = Point()
        @Suppress("DEPRECATION")
        display?.getRealSize(size)
        if (size.x > 0 && size.y > 0) size.x.toFloat() / size.y else DEFAULT_ASPECT
    } catch (e: RuntimeException) {
        Log.w(TAG, "could not read the screen size", e)
        DEFAULT_ASPECT
    }

    private inline fun safely(what: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "$what failed", t)
        }
    }

    companion object {
        private const val TAG = "FrameX"
        private const val TICK_MS = 2_000L

        /** Between two questions whether the film is back after a menu. */
        private const val AWAIT_FILM_MS = 250L

        /** Before a helper that did not answer is asked for news again. */
        private const val OPENING_AGAIN_MS = 3_000L
        private const val LOOK_MS = 1_200L
        private const val FIRST_LOOK_MS = 100L
        private const val QUIET_SLACK_MS = 30L
        private const val RECHECK_SLACK_MS = 20L
        private const val WINDOW_DEBOUNCE_MS = 150L

        /** How often to ask whether the film runs through the video chip. */
        private const val CHIP_EVERY_MS = 2_500L

        /** So long a film must have played, with the remote at rest, before its picture path is changed: a pause begins with a button. */
        private const val CALM_MS = 3_000L

        /** A moment more than the loading screen takes to go. */
        private const val COVER_SLACK_MS = 60L

        /** How often the helper is asked about a Dolby Vision film. */
        private const val CHIP_SOON_MS = 1_000L

        /** So long after the video chip was told to, the film surely has its new size. */
        private const val FILM_SETTLES_MS = 250L

        /** A film grows this many times slower than the pace set for everything else. */
        private const val SLOWLY = 3

        /** So many questions in a row without an answer, and the projector is not asked for this long. */
        private const val MAX_EDGE_FAILURES = 3
        private const val NO_EDGES_MS = 60_000L

        /** How many films' edges are kept in mind. */
        private const val MAX_LAST_EDGES = 60

        /** How long after its start a film without a picture yet counts as loading. */
        private const val LOADING_MS = 20_000L
        private const val NOT_SCHEDULED = -1L
        private const val MIN_ZOOM = 1.03f
        private const val MAX_ROUNDS = 3
        private const val ANNOUNCE_TOLERANCE = 0.01f
        private const val DEFAULT_ASPECT = 16f / 9f

        /** Settings flag, one per zoom method: do screenshots taken while it zooms show the whole frame. */
        const val SHOTS_FLAG = "shotsWhole."

        /** Settings text: the system build the screenshot flags were learned on. */
        private const val SHOTS_BUILD = "shotsWhole.build"
    }
}

// Even a disconnected helper or a meter timeout must not trigger a 4K screen capture here.
internal fun allowFrameCapture(device: String?, model: String?, canMeasure: Boolean): Boolean =
    !canMeasure && !(device == "hengshan" && model == "SmartLaser 4K")
