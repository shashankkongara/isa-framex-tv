package com.isa.framextv.ui

import android.content.Intent
import android.os.Build
import android.util.Log
import android.view.View
import com.isa.framextv.R
import com.isa.framextv.adb.AdbStarter
import com.isa.framextv.service.FrameXStatus
import android.provider.Settings as AndroidSettings

/**
 * Set up: a short guide in three steps, each showing where it stands. Step 1 switches the zoom
 * service on, step 2 starts the helper that gives the clean zoom, step 3 tries it on a test film.
 */
internal class SetupPage(host: PageHost) : Page(host) {

    override val title: CharSequence get() = text(R.string.ui_nav_setup)

    // Nobody reports when a developer setting changes or how a start is going: look once a second.
    override val tickMs: Long get() = 1_000L

    /** What can be found out about a setting of Android's. */
    private enum class Known { YES, NO, CANNOT_TELL }

    private lateinit var serviceRow: Row
    private lateinit var turnOnRow: Row
    private lateinit var settingsRow: Row
    private lateinit var helperRow: Row
    private lateinit var developerRow: Row
    private lateinit var debuggingRow: Row
    private lateinit var startRow: Row
    private lateinit var stepRows: List<Row>
    private lateinit var allowedRow: Row
    private lateinit var failureRow: Row
    private lateinit var testRow: Row

    override fun onBuild() {
        rows.heading(text(R.string.ui_setup_step1))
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
        rows.info(text(R.string.ui_setup_magnifier_title), text(R.string.ui_setup_magnifier), Mark.DOT)

        rows.heading(text(R.string.ui_setup_step2))
        helperRow = rows.info("")
        rows.info(text(R.string.ui_setup_guide_title), text(R.string.ui_setup_guide), Mark.DOT)
        developerRow = rows.action("") {
            // With Developer options off there is no such page yet: About is where they are turned on.
            val on = known(AndroidSettings.Global.DEVELOPMENT_SETTINGS_ENABLED) == Known.YES
            openSettingsPage(
                if (on) AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS else AndroidSettings.ACTION_DEVICE_INFO_SETTINGS,
            )
        }
        debuggingRow = rows.action("") {
            openSettingsPage(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        }
        startRow = rows.action(text(R.string.ui_setup_start)) { startOrStop() }
        stepRows = List(HelperStart.MAX_LINES) { rows.info("") }
        allowedRow = rows.info("")
        failureRow = rows.info(text(R.string.ui_setup_failure), mark = Mark.CROSS)
        rows.info(text(R.string.ui_setup_computer_title), text(R.string.ui_setup_computer), Mark.DOT)

        rows.heading(text(R.string.ui_setup_step3))
        testRow = rows.action(text(R.string.ui_setup_test)) { playTestFilm() }
        render()
    }

    override fun onShow() {
        host.helper.onChange = { if (isShowing) render() }
        render()
    }

    override fun onHide() {
        host.helper.onChange = null
    }

    override fun onTick() = render()

    override fun onStatus(snapshot: FrameXStatus.Snapshot) = render()

    /** The next thing to do gets the focus, so that a newcomer can simply keep pressing OK. */
    override fun preferredFocus(): View? {
        val snapshot = FrameXStatus.snapshot
        val row = when {
            !snapshot.serviceOn -> if (isShown(turnOnRow)) turnOnRow else settingsRow
            snapshot.helperConnected && !host.helper.hasPaired -> startRow
            snapshot.helperConnected -> testRow
            known(AndroidSettings.Global.DEVELOPMENT_SETTINGS_ENABLED) == Known.NO -> developerRow
            known(AndroidSettings.Global.ADB_ENABLED) == Known.NO -> debuggingRow
            else -> startRow
        }
        return if (isShown(row)) row.view else super.preferredFocus()
    }

    private fun isShown(row: Row): Boolean = row.view.visibility == View.VISIBLE

    private fun render() {
        val snapshot = FrameXStatus.snapshot
        val state = host.service.state()
        val on = state == ServiceState.ON

        host.service.describe(serviceRow, state)
        rows.setVisible(settingsRow, !on)
        rows.setVisible(turnOnRow, !on && host.service.canWrite)

        if (snapshot.helperConnected) {
            helperRow.mark = Mark.TICK
            helperRow.title = text(R.string.ui_helper_linked)
            helperRow.summary = host.words.display(snapshot.displayInfo)
        } else {
            helperRow.mark = Mark.CROSS
            helperRow.title = text(R.string.ui_helper_not_linked)
            // It is the zoom service that links to the helper, so without it nothing can show here.
            helperRow.summary = text(if (on) R.string.ui_setup_helper_todo else R.string.ui_setup_helper_needs_service)
        }

        val developer = known(AndroidSettings.Global.DEVELOPMENT_SETTINGS_ENABLED)
        developerRow.mark = mark(developer)
        developerRow.title = text(
            when (developer) {
                Known.YES -> R.string.ui_setup_dev_on
                Known.NO -> R.string.ui_setup_dev_off
                Known.CANNOT_TELL -> R.string.ui_setup_dev_unknown
            },
        )
        developerRow.summary = text(
            when (developer) {
                Known.YES -> R.string.ui_setup_dev_on_summary
                Known.NO -> R.string.ui_setup_dev_off_summary
                Known.CANNOT_TELL -> R.string.ui_setup_dev_unknown_summary
            },
        )

        val debugging = known(AndroidSettings.Global.ADB_ENABLED)
        debuggingRow.mark = mark(debugging)
        debuggingRow.title = text(
            when (debugging) {
                Known.YES -> R.string.ui_setup_debug_on
                Known.NO -> R.string.ui_setup_debug_off
                Known.CANNOT_TELL -> R.string.ui_setup_debug_unknown
            },
        )
        debuggingRow.summary = text(
            when (debugging) {
                Known.YES -> R.string.ui_setup_debug_on_summary
                Known.NO -> R.string.ui_setup_debug_off_summary
                Known.CANNOT_TELL -> R.string.ui_setup_debug_unknown_summary
            },
        )

        val running = host.helper.isRunning
        val lines = host.helper.linesToShow(linked = snapshot.helperConnected)
        val asking = running && lines.lastOrNull()?.step == AdbStarter.Step.WAITING_FOR_ALLOW
        // Started from a computer: it runs, but the app may not yet start it by itself after a restart.
        val onlyOnce = snapshot.helperConnected && !host.helper.hasPaired
        startRow.title = text(
            when {
                running -> R.string.ui_setup_stop
                onlyOnce -> R.string.ui_setup_start_allow
                else -> R.string.ui_setup_start
            },
        )
        startRow.summary = text(
            when {
                asking -> R.string.ui_setup_asking
                running -> R.string.ui_setup_running
                onlyOnce -> R.string.ui_setup_start_allow_summary
                snapshot.helperConnected -> R.string.ui_setup_start_linked
                else -> R.string.ui_setup_start_summary
            },
        )

        for ((index, row) in stepRows.withIndex()) {
            val line = lines.getOrNull(index)
            if (line == null) {
                rows.setVisible(row, false)
            } else {
                row.mark = when (line.step) {
                    AdbStarter.Step.DONE -> Mark.TICK
                    AdbStarter.Step.FAILED -> Mark.CROSS
                    else -> Mark.DOT
                }
                row.title = line.message.ifEmpty { text(wordsFor(line.step)) }
                rows.setVisible(row, true)
            }
        }

        val allowed = host.helper.hasPaired
        allowedRow.mark = if (allowed) Mark.TICK else Mark.DOT
        allowedRow.title = text(if (allowed) R.string.ui_setup_allowed else R.string.ui_setup_not_allowed)
        allowedRow.summary = text(
            if (allowed) R.string.ui_setup_allowed_summary else R.string.ui_setup_not_allowed_summary,
        )

        val failure = HelperStart.oldFailure(
            host.helper.lastFailure,
            running = running,
            linked = snapshot.helperConnected,
            stepsShown = lines.isNotEmpty(),
        )
        failureRow.summary = failure
        rows.setVisible(failureRow, failure.isNotEmpty())

        testRow.summary = if (on) {
            text(R.string.ui_setup_test_summary, host.words.hotkeyInSentence(host.settings.hotkey))
        } else {
            text(R.string.ui_setup_test_needs_service)
        }
    }

    private fun mark(known: Known): Mark = when (known) {
        Known.YES -> Mark.TICK
        Known.NO -> Mark.CROSS
        Known.CANNOT_TELL -> Mark.DOT
    }

    /**
     * Whether the developer setting [name] is on. Newer versions of Android answer "off" to every
     * app whatever the truth is, so there an "off" counts as not knowing.
     */
    private fun known(name: String): Known {
        val value = try {
            AndroidSettings.Global.getInt(host.activity.contentResolver, name, 0)
        } catch (e: RuntimeException) {
            return Known.CANNOT_TELL
        }
        return when {
            value != 0 -> Known.YES
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> Known.NO
            else -> Known.CANNOT_TELL
        }
    }

    /** What to say for a step that came without words of its own. */
    private fun wordsFor(step: AdbStarter.Step): Int = when (step) {
        AdbStarter.Step.CONNECTING -> R.string.ui_setup_step_connecting
        AdbStarter.Step.WAITING_FOR_ALLOW -> R.string.ui_setup_asking
        AdbStarter.Step.STARTING -> R.string.ui_setup_step_starting
        AdbStarter.Step.DONE -> R.string.ui_setup_step_done
        AdbStarter.Step.FAILED -> R.string.ui_setup_step_failed
    }

    private fun startOrStop() {
        if (host.helper.isRunning) {
            host.helper.cancel()
            host.say(text(R.string.ui_setup_stopped))
        } else {
            host.say(null)
            host.helper.start()
        }
        render()
    }

    private fun openSettingsPage(action: String) {
        try {
            host.activity.startActivity(Intent(action))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Screens: this projector has no page for $action", e)
            host.say(text(R.string.ui_setup_no_page))
        }
    }

    private fun playTestFilm() {
        try {
            host.activity.startActivity(Intent(host.activity, TestPatternActivity::class.java))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Screens: the test film did not start", e)
            host.say(text(R.string.ui_setup_test_failed))
        }
    }
}
