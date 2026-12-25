package com.isa.framextv.service

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log

/**
 * Keeps something for as long as it is wanted. [take] and [give] are called once per change. If
 * taking it fails it is not tried again: what the system refuses once it refuses every time.
 */
internal class Hold(private val take: () -> Unit, private val give: () -> Unit) {
    var isHeld = false
        private set

    private var refused = false

    /** Takes it or lets it go, whichever is needed. Never throws. */
    fun want(wanted: Boolean) {
        if (wanted == isHeld || (wanted && refused)) return
        try {
            isHeld = wanted
            if (wanted) take() else give()
        } catch (e: RuntimeException) {
            if (wanted) {
                isHeld = false
                refused = true
            }
            Log.w("FrameX", "cannot ${if (wanted) "take" else "let go of"} the hold", e)
        }
    }
}

/**
 * Wi-Fi with its power saving switched off, so that a film's stream is not slowed down by the radio
 * dozing between two packets. This keeps neither the screen nor the processor awake.
 */
internal fun fastWifi(context: Context): Hold {
    // Made only when first needed: a projector on a cable may have no Wi-Fi at all.
    val lock by lazy {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        // Newer Android prefers another kind, but that one works only for the app in front.
        @Suppress("DEPRECATION")
        wifi?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "FrameX:film")?.apply { setReferenceCounted(false) }
    }
    return Hold(take = { checkNotNull(lock) { "no Wi-Fi" }.acquire() }, give = { lock?.release() })
}
