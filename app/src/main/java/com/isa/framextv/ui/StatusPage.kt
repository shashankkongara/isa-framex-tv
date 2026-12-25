package com.isa.framextv.ui

import com.isa.framextv.R
import com.isa.framextv.service.FrameXStatus

/**
 * Status: how the app is doing, each line with a tick or a cross, and what it did in the last video
 * app. Not in the app in front: while this page can be read, that is this app. It follows the zoom
 * service's reports as they come, and looks once a second at the things nobody reports (whether
 * Android has the service switched on, and the names of apps).
 */
internal class StatusPage(host: PageHost) : Page(host) {

    override val title: CharSequence get() = text(R.string.ui_nav_status)

    override val tickMs: Long get() = 1_000L

    private lateinit var serviceRow: Row
    private lateinit var turnOnRow: Row
    private lateinit var settingsRow: Row
    private lateinit var laterRow: Row
    private lateinit var methodRow: Row
    private lateinit var helperRow: Row
    private lateinit var titlesRow: Row
    private lateinit var screenRow: Row
    private lateinit var frontRow: Row
    private lateinit var zoomRow: Row
    private lateinit var qualityRow: Row
    private lateinit var problemRow: Row

    /** The rows that only mean something while the service is on. */
    private lateinit var details: List<Row>

    /** The app whose name was last asked for, so that the same one is not asked for over and over. */
    private var asked: String? = null

    override fun onBuild() {
        serviceRow = rows.info("")
        turnOnRow = rows.action(text(R.string.ui_turn_on), text(R.string.ui_turn_on_summary)) {
            host.service.turnOn()
        }
        settingsRow = rows.action(
            text(R.string.ui_open_accessibility),
            text(R.string.ui_open_accessibility_summary),
        ) {
            host.service.openSettings()
        }
        laterRow = rows.info(text(R.string.ui_status_later), mark = Mark.DOT)
        methodRow = rows.info(text(R.string.ui_status_method))
        helperRow = rows.info("")
        titlesRow = rows.info("")
        screenRow = rows.info("")
        frontRow = rows.info(text(R.string.ui_status_front), mark = Mark.DOT)
        zoomRow = rows.info(text(R.string.ui_status_zoom), mark = Mark.DOT)
        qualityRow = rows.info(text(R.string.ui_status_quality), mark = Mark.DOT)
        problemRow = rows.info("")
        details = listOf(methodRow, helperRow, titlesRow, screenRow, frontRow, zoomRow, qualityRow, problemRow)
        render()
    }

    override fun onShow() = render()

    override fun onTick() = render()

    override fun onStatus(snapshot: FrameXStatus.Snapshot) = render()

    private fun render() {
        val snapshot = FrameXStatus.snapshot
        val state = host.service.state()
        val on = state == ServiceState.ON
        host.service.describe(serviceRow, state)

        // Show what is coming before hiding what is going, so that a row which has focus always
        // has a neighbour to hand it to.
        if (on) {
            for (row in details) rows.setVisible(row, true)
            showButtons(false)
            showDetails(snapshot)
        } else {
            showButtons(true)
            for (row in details) rows.setVisible(row, false)
        }
    }

    private fun showButtons(wanted: Boolean) {
        rows.setVisible(turnOnRow, wanted && host.service.canWrite)
        rows.setVisible(settingsRow, wanted)
        rows.setVisible(laterRow, wanted)
    }

    private fun showDetails(snapshot: FrameXStatus.Snapshot) {
        val engine = snapshot.engineName?.trim().orEmpty()
        methodRow.mark = if (engine.isEmpty()) Mark.CROSS else Mark.TICK
        methodRow.value = engine.ifEmpty { text(R.string.ui_status_method_none) }
        methodRow.summary = if (engine.isEmpty()) text(R.string.ui_status_method_none_summary) else null

        if (snapshot.helperConnected) {
            helperRow.mark = Mark.TICK
            helperRow.title = text(R.string.ui_helper_linked)
            helperRow.summary = host.words.display(snapshot.displayInfo)
        } else {
            helperRow.mark = Mark.CROSS
            helperRow.title = text(R.string.ui_helper_not_linked)
            helperRow.summary = text(R.string.ui_helper_not_linked_summary)
        }

        titlesRow.mark = if (snapshot.canReadSessions) Mark.TICK else Mark.CROSS
        titlesRow.title = text(
            if (snapshot.canReadSessions) R.string.ui_status_titles_yes else R.string.ui_status_titles_no,
        )
        titlesRow.summary = if (snapshot.canReadSessions) null else text(R.string.ui_status_titles_no_summary)

        screenRow.mark = if (snapshot.canSeeScreen) Mark.TICK else Mark.CROSS
        screenRow.title = text(
            if (snapshot.canSeeScreen) R.string.ui_status_screen_yes else R.string.ui_status_screen_no,
        )
        screenRow.summary = if (snapshot.canSeeScreen) null else text(R.string.ui_status_screen_no_summary)

        frontRow.value = frontName(snapshot.frontApp)
        frontRow.summary = when {
            snapshot.frontApp.isNullOrBlank() -> text(R.string.ui_status_front_none_summary)
            else -> snapshot.playing?.trim()?.takeIf { it.isNotEmpty() } ?: text(R.string.ui_status_not_playing)
        }

        zoomRow.value = host.words.zoom(snapshot.zoom)
        zoomRow.summary = snapshot.reason?.trim()

        qualityRow.summary = listOfNotNull(snapshot.quality, snapshot.qualityNote).joinToString("\n")
            .ifEmpty { text(R.string.ui_status_quality_none) }

        val problem = snapshot.lastError?.trim().orEmpty()
        problemRow.mark = if (problem.isEmpty()) Mark.TICK else Mark.CROSS
        problemRow.title = text(if (problem.isEmpty()) R.string.ui_status_no_problem else R.string.ui_status_problem)
        problemRow.summary = problem
    }

    /**
     * The name of the last video app. Until Android has been asked for it, which happens on another
     * thread, the package name stands in.
     */
    private fun frontName(pkg: String?): String {
        val wanted = pkg?.trim().orEmpty()
        if (wanted.isEmpty()) return text(R.string.ui_status_front_none)
        host.names.cached(wanted)?.let { return it }
        if (asked != wanted) {
            asked = wanted
            host.background("find the name of $wanted", { host.names.resolve(wanted) }) {
                if (isShowing) render()
            }
        }
        return wanted
    }
}
