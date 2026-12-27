package com.isa.framextv.service

import com.isa.framextv.core.PictureSetting
import com.isa.framextv.core.SettingValue
import com.isa.framextv.engine.HelperCommands

/**
 * The projector's picture settings, for the panel. Shows a change at once and sends it on, one at a time:
 * while an arrow is held, only the latest value counts. Pure logic but for [send]; main thread.
 */
internal class PictureDesk(private val send: (line: String, onReply: (String?) -> Unit) -> Unit) {
    private var values: Map<PictureSetting, SettingValue> = emptyMap()
    private val waiting = LinkedHashMap<PictureSetting, Int>()
    private var busy = false

    fun now(): Map<PictureSetting, SettingValue> = values

    /** True when every control is back at the value it had when the Picture page was opened. */
    val isDefault: Boolean get() = values.values.all { it.now == it.before }

    /** The panel opens: another mode may be on than last time. */
    fun open(onNews: () -> Unit) {
        send(HelperCommands.TUNE) { reply ->
            val read = HelperCommands.tuned(reply)
            values = read.mapValues { SettingValue(it.value, it.value) }
            onNews()
        }
    }

    fun change(setting: PictureSetting, value: Int) {
        val old = values[setting] ?: return
        values = values + (setting to old.copy(now = value.coerceIn(0, setting.max)))
        waiting[setting] = values.getValue(setting).now
        next()
    }

    /** Returns every picture control that was changed on this page to its opening value. */
    fun reset() {
        for ((setting, value) in values) if (value.now != value.before) change(setting, value.before)
    }

    private fun next() {
        if (busy) return
        val (setting, value) = waiting.entries.firstOrNull()?.toPair() ?: return
        waiting.remove(setting)
        busy = true
        send(HelperCommands.tune(setting, value)) {
            busy = false
            next()
        }
    }
}
