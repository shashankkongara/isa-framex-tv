package com.isa.framextv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.widget.TextView
import com.isa.framextv.adb.AdbStarter
import com.isa.framextv.ui.Screen
import com.isa.framextv.ui.TAG
import com.isa.framextv.ui.safely

/**
 * The app's own screen, made for a TV remote: the sections (Status, Set up, Zoom settings, Remote
 * button, Saved films, Help) on the left and the chosen section's page on the right.
 *
 * The activity itself only passes on what Android tells it; [Screen] does the work. Everything
 * passed on is fenced in, because this screen shares its process with the zoom service: a mistake
 * here must not stop the zoom of a film that is playing.
 */
class MainActivity : Activity() {

    /** Null when the screen could not be built; the activity then shows one line of text. */
    private var screen: Screen? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        var made: Screen? = null
        try {
            made = Screen(this)
            // A section the viewer was on before Android rebuilt the screen wins over the one asked for.
            made.create(savedInstanceState?.getString(STATE_SECTION) ?: intent?.getStringExtra(EXTRA_SECTION))
            screen = made
        } catch (e: Exception) {
            Log.e(TAG, "Screens: could not be built", e)
            made?.let { broken -> safely("clear up a screen that was not built") { broken.destroy() } }
            showBroken()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        safely("go to the section that was asked for") { screen?.goTo(intent.getStringExtra(EXTRA_SECTION)) }
    }

    override fun onStart() {
        super.onStart()
        safely("start the screen") { screen?.start() }
    }

    override fun onStop() {
        safely("stop the screen") { screen?.stop() }
        super.onStop()
    }

    override fun onDestroy() {
        safely("take the screen down") { screen?.destroy() }
        screen = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        safely("remember the section") { screen?.let { outState.putString(STATE_SECTION, it.section.key) } }
    }

    /** Android does not say when its debugging question was answered "No"; the focus coming back does. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        safely("tell the start about the focus") { AdbStarter.get(this).screenFocus(hasFocus) }
    }

    /** Lets the screen have the first look at every remote button, before any view gets it. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val used = try {
            screen?.onKey(event) == true
        } catch (e: Exception) {
            Log.e(TAG, "Screens: could not handle a button", e)
            false
        }
        return used || super.dispatchKeyEvent(event)
    }

    /**
     * Back closes a page that was opened on top of another, then goes to the list of sections,
     * and only from there leaves the app.
     */
    @Deprecated("Android has a newer way to hear about Back; this app uses the older one, which works on every version it runs on.")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val used = try {
            screen?.onBack() == true
        } catch (e: Exception) {
            Log.e(TAG, "Screens: could not go back", e)
            false
        }
        if (!used) super.onBackPressed()
    }

    /** Says that the screen could not be shown, in place of a blank screen. Back still leaves. */
    private fun showBroken() {
        try {
            val edge = (EDGE_DP * resources.displayMetrics.density).toInt()
            setContentView(
                TextView(this).apply {
                    setText(R.string.ui_broken)
                    textSize = BROKEN_TEXT_SP
                    gravity = Gravity.CENTER
                    setPadding(edge, edge, edge, edge)
                },
            )
        } catch (e: Exception) {
            Log.e(TAG, "Screens: could not even say that the screen is broken", e)
        }
    }

    companion object {
        /**
         * Intent extra naming the section to open: "status", "setup", "zoom", "remote", "saved" or
         * "help". Without it the app opens on Status, or on Set up while setting up is still to do.
         */
        const val EXTRA_SECTION = "section"

        private const val STATE_SECTION = "ui.section"

        /** Keeps the one line of text clear of the part of the picture a TV may cut off. */
        private const val EDGE_DP = 48

        private const val BROKEN_TEXT_SP = 20f
    }
}
