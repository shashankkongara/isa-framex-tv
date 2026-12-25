package com.isa.framextv.ui

import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.isa.framextv.R
import com.isa.framextv.service.FrameXStatus

/**
 * Help: the version, how to use the app in four lines, a button that opens the panel right away,
 * and how the zoom methods differ.
 */
internal class HelpPage(host: PageHost) : Page(host) {

    override val title: CharSequence get() = text(R.string.ui_nav_help)

    private lateinit var holdRow: Row

    override fun onBuild() {
        val version = version()
        rows.info(
            text(R.string.app_name),
            value = if (version.isEmpty()) null else text(R.string.ui_help_version, version),
        )

        rows.heading(text(R.string.ui_help_use_heading))
        rows.info(text(R.string.ui_help_use_start), text(R.string.ui_help_use_start_summary))
        holdRow = rows.info("", text(R.string.ui_help_use_panel_summary))
        rows.info(text(R.string.ui_help_use_shape), text(R.string.ui_help_use_shape_summary))
        rows.info(text(R.string.ui_help_use_remembered), text(R.string.ui_help_use_remembered_summary))
        rows.action(text(R.string.ui_help_open_panel), text(R.string.ui_help_open_panel_summary)) { openPanel() }

        rows.heading(text(R.string.ui_help_methods_heading))
        rows.info(text(R.string.ui_engine_crop), text(R.string.ui_help_method_crop))
        rows.info(text(R.string.ui_engine_oversize), text(R.string.ui_help_method_oversize))
        rows.info(text(R.string.ui_engine_magnify), text(R.string.ui_help_method_magnify))
        rows.info(text(R.string.ui_engine_auto), text(R.string.ui_help_method_auto))
        render()
    }

    override fun onShow() = render()

    private fun render() {
        // The button may have been changed in the Remote button section.
        holdRow.title = text(R.string.ui_help_use_panel, host.words.hotkey(host.settings.hotkey))
    }

    private fun openPanel() {
        val handle = FrameXStatus.handle
        if (handle == null) {
            // The panel belongs to the zoom service; without it there is nothing to open.
            host.say(text(R.string.ui_help_panel_needs_service))
        } else {
            host.say(null)
            handle.openPanel()
        }
    }

    /** The app's version as the viewer would quote it ("0.1.0"), or an empty text when Android will not say. */
    private fun version(): String =
        try {
            val context = host.activity
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName.orEmpty()
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Screens: the app's own version is not known", e)
            ""
        }
}
