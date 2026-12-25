package com.isa.framextv.helper

import com.isa.framextv.core.align.Corners

/** Holds the one session in which the corners are moved, for the ALIGN commands. It runs on a thread of its own. */
internal class CornerDesk(private val appIsThere: () -> Boolean) {

    private var driver: CornerDriver? = null

    @Synchronized
    fun open(): String {
        if (driver?.isBusy == true) return "ERR busy"
        if (!HisenseCornerPage.exists()) return "ERR this device has no correction page"
        val page = try {
            HisenseCornerPage()
        } catch (t: Throwable) {
            return "ERR ${t.message}"
        }
        val fresh = CornerDriver(page)
        driver = fresh
        Thread({
            page.use { fresh.run(appIsThere) }
            fresh.problem?.let { HelperLog.w("corners: $it") }
        }, "framex-corners").apply { isDaemon = true }.start()
        return "OK"
    }

    @Synchronized
    fun move(corners: Corners): String = driver?.takeIf { it.isBusy }?.let { it.moveTo(corners); "OK" } ?: "ERR not open"

    @Synchronized
    fun close(): String = driver?.takeIf { it.isBusy }?.let { it.close(); "OK" } ?: "ERR not open"

    @Synchronized
    fun state(): String {
        val d = driver ?: return "OK state=closed"
        val at = d.at?.all?.joinToString(";") { "${it.x.toInt()},${it.y.toInt()}" }
        return "OK state=${d.state.name.lowercase()}" + (if (at != null) " at=$at" else "") + (d.problem?.let { " why=${it.replace(' ', '_')}" } ?: "")
    }
}
