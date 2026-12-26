package com.isa.framextv.ui

import com.isa.framextv.R
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Shape
import com.isa.framextv.data.Settings
import com.isa.framextv.engine.EngineId

/**
 * Zoom settings. Every row writes straight to [Settings]: OK on a switch flips it, OK on anything
 * else opens a short list to pick from.
 */
internal class ZoomSettingsPage(host: PageHost) : Page(host) {

    override val title: CharSequence get() = text(R.string.ui_nav_zoom)

    /** One per row: sets the row's value from the setting. Run whenever the page comes into view. */
    private val refreshers = ArrayList<() -> Unit>()

    override fun onBuild() {
        val settings = host.settings

        toggle(R.string.ui_zoom_enabled, R.string.ui_zoom_enabled_summary, { settings.enabled }) {
            settings.enabled = it
        }
        toggle(R.string.ui_zoom_auto, R.string.ui_zoom_auto_summary, { settings.autoDetect }) {
            settings.autoDetect = it
        }

        val methods = listOf(
            Settings.ENGINE_AUTO to R.string.ui_engine_auto_summary,
            EngineId.DISPLAY_CROP.key to R.string.ui_engine_crop_summary,
            EngineId.DISPLAY_OVERSIZE.key to R.string.ui_engine_oversize_summary,
            EngineId.VIDEO.key to R.string.ui_engine_video_summary,
            EngineId.MAGNIFY.key to R.string.ui_engine_magnify_summary,
        )
        choice(
            R.string.ui_zoom_method,
            R.string.ui_zoom_method_summary,
            options = methods.map { (key, summary) -> ChoicePage.Option(host.words.engine(key), text(summary)) },
            // A stored value this version does not know lets the app pick, which is what the service does with it.
            chosen = { methods.indexOfFirst { it.first == settings.enginePref }.coerceAtLeast(0) },
        ) {
            settings.enginePref = methods[it].first
        }

        toggle(R.string.ui_zoom_peek, R.string.ui_zoom_peek_summary, { settings.peek }) {
            settings.peek = it
        }
        choice(
            R.string.ui_zoom_peek_time,
            R.string.ui_zoom_peek_time_summary,
            options = Options.PEEK_MS.map { ChoicePage.Option(host.words.seconds(it)) },
            chosen = { Options.nearest(Options.PEEK_MS, settings.peekMs) },
        ) {
            settings.peekMs = Options.PEEK_MS[it]
        }
        choice(
            R.string.ui_zoom_settle,
            R.string.ui_zoom_settle_summary,
            options = Options.SETTLE_MS.map { ChoicePage.Option(host.words.seconds(it)) },
            chosen = { Options.nearest(Options.SETTLE_MS, settings.settleMs) },
        ) {
            settings.settleMs = Options.SETTLE_MS[it]
        }

        val glides = listOf(
            R.string.ui_glide_off,
            R.string.ui_glide_fast,
            R.string.ui_glide_medium,
            R.string.ui_glide_slow,
        )
        choice(
            R.string.ui_zoom_glide,
            R.string.ui_zoom_glide_summary,
            options = Options.GLIDE_MS.mapIndexed { index, ms ->
                ChoicePage.Option(
                    text(glides[index]),
                    if (ms == 0L) text(R.string.ui_glide_off_summary) else host.words.seconds(ms),
                )
            },
            chosen = { Options.nearest(Options.GLIDE_MS, settings.glideMs) },
        ) {
            settings.glideMs = Options.GLIDE_MS[it]
        }

        toggle(R.string.ui_zoom_paused, R.string.ui_zoom_paused_summary, { settings.unzoomWhenPaused }) {
            settings.unzoomWhenPaused = it
        }
        toggle(R.string.ui_zoom_dolby, R.string.ui_zoom_dolby_summary, { settings.evenDolby }) {
            settings.evenDolby = it
        }
        toggle(R.string.ui_zoom_note, R.string.ui_zoom_note_summary, { settings.showPill }) {
            settings.showPill = it
        }

        rows.heading(text(R.string.ui_zoom_new_heading))
        choice(
            R.string.ui_zoom_size,
            R.string.ui_zoom_size_summary,
            options = Options.SIZE_PERCENT.map {
                ChoicePage.Option(
                    text(R.string.ui_zoom_one, it.toInt()),
                    if (it == 100L) text(R.string.ui_zoom_size_full) else null,
                )
            },
            chosen = { Options.nearest(Options.SIZE_PERCENT, Math.round(settings.defaultSize * 100f).toLong()) },
        ) {
            settings.defaultSize = Options.SIZE_PERCENT[it] / 100f
        }
        val shapes = listOf(
            Shape.CROP to R.string.ui_shape_crop_summary,
            Shape.BALANCED to R.string.ui_shape_balanced_summary,
            Shape.STRETCH to R.string.ui_shape_stretch_summary,
        )
        choice(
            R.string.ui_zoom_shape,
            R.string.ui_zoom_shape_summary,
            options = shapes.map { (shape, summary) -> ChoicePage.Option(host.words.shape(shape), text(summary)) },
            chosen = { shapes.indexOfFirst { it.first == settings.defaultShape } },
        ) {
            settings.defaultShape = shapes[it].first
        }
        toggle(R.string.ui_zoom_subtitles, R.string.ui_zoom_subtitles_summary, { settings.defaultKeepSubtitles }) {
            settings.defaultKeepSubtitles = it
        }
        val scopes = listOf(
            RememberScope.TITLE to R.string.ui_remember_title_summary,
            RememberScope.APP to R.string.ui_remember_app_summary,
            RememberScope.NONE to R.string.ui_remember_none_summary,
        )
        choice(
            R.string.ui_zoom_remember,
            R.string.ui_zoom_remember_summary,
            options = scopes.map { (scope, summary) -> ChoicePage.Option(host.words.remember(scope), text(summary)) },
            chosen = { scopes.indexOfFirst { it.first == RememberScope.of(settings.defaultRemember) } },
        ) {
            settings.defaultRemember = scopes[it].first.key
        }

        rows.heading(text(R.string.ui_zoom_helper_heading))
        toggle(R.string.ui_zoom_boot, R.string.ui_zoom_boot_summary, { settings.startHelperAtBoot }) {
            settings.startHelperAtBoot = it
        }

        for (refresh in refreshers) refresh()
    }

    override fun onShow() {
        // The values may have been changed in a list that was open on top, or in the panel.
        for (refresh in refreshers) refresh()
    }

    /** A row for a setting that is either on or off. OK flips it. */
    private fun toggle(title: Int, summary: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
        lateinit var row: Row
        row = rows.action(text(title), text(summary)) {
            set(!get())
            host.settingsChanged()
            row.value = host.words.onOff(get())
        }
        refreshers += { row.value = host.words.onOff(get()) }
    }

    /**
     * A row for a setting with a few possible values. The row shows the one in use; OK opens the
     * list. [chosen] gives the position in [options] of the one in use, [pick] stores another.
     */
    private fun choice(
        title: Int,
        summary: Int,
        options: List<ChoicePage.Option>,
        chosen: () -> Int,
        pick: (Int) -> Unit,
    ) {
        val name = text(title)
        val row = rows.action(name, text(summary)) {
            host.open(
                ChoicePage(host, name, options, chosen()) {
                    pick(it)
                    host.settingsChanged()
                },
            )
        }
        refreshers += { row.value = options.getOrNull(chosen())?.label }
    }
}
