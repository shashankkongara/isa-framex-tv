package com.isa.framextv.align

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.net.ConnectivityManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import com.isa.framextv.R
import com.isa.framextv.core.align.Corners
import com.isa.framextv.core.align.Pt
import com.isa.framextv.core.align.QrCode
import com.isa.framextv.core.align.Reach
import com.isa.framextv.engine.HelperClient
import java.net.Inet4Address
import java.net.InetAddress
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The alignment screen while it is open. It covers the maker's correction page, which the helper
 * works underneath, and takes the remote's buttons for itself. Main thread only.
 *
 * [practice] is for the emulator: the corners then move only in this class.
 */
class AlignSession(
    private val service: AccessibilityService,
    private val practice: Boolean,
    private val onEnd: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val helper = HelperClient.get(service)
    private var door: PhotoDoor? = null
    private var ended = false
    private var opened = false
    private var closingSince = 0L

    /** The buttons that went down here; their release is kept from the app underneath too. */
    private val held = HashSet<Int>()
    private var repeating: AlignKey? = null

    private val logic: AlignLogic = AlignLogic(object : AlignLogic.Host {
        override fun moveTo(corners: Corners) = send(corners)

        override fun finish() {
            closingSince = SystemClock.uptimeMillis()
            if (practice) end() else helper.request("ALIGN CLOSE")
        }

        override fun photosWanted(wanted: Boolean) = if (wanted) openDoor() else closeDoor()
    })
    private val view = AlignView(service, logic)

    private val repeat = object : Runnable {
        override fun run() {
            val key = repeating ?: return
            act(key)
            handler.postDelayed(this, REPEAT_MS)
        }
    }

    /** Asks the helper how things stand. This also tells it that the app is still there. */
    private val poll = object : Runnable {
        override fun run() {
            if (ended) return
            helper.request("ALIGN STATE") { reply -> if (!ended) heard(reply) }
        }
    }

    /** Opens the screen. False when the system does not allow it. */
    fun start(): Boolean {
        val manager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            manager.addView(view, params())
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot open the alignment screen", e)
            return false
        }
        if (practice) {
            logic.cornersAre(Reach.HOME)
            redraw()
        } else {
            helper.request("ALIGN OPEN") { reply ->
                if (ended) return@request
                if (reply?.startsWith("OK") == true) {
                    opened = true
                    handler.post(poll)
                } else {
                    fail(reply)
                }
            }
        }
        return true
    }

    /** Takes the screen away. The corners stay where they are. */
    fun end() {
        if (ended) return
        ended = true
        handler.removeCallbacksAndMessages(null)
        closeDoor()
        if (!practice && opened && closingSince == 0L) helper.request("ALIGN CLOSE")
        runCatching { (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(view) }
        onEnd()
    }

    private fun fail(why: String?) {
        Log.w(TAG, "alignment: $why")
        logic.failed()
        redraw()
    }

    private fun heard(reply: String?) {
        val words = reply.orEmpty().split(' ').drop(1).associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val state = words["state"]
        words["at"]?.let(::corners)?.let(logic::cornersAre)
        when {
            state == "closed" -> return if (closingSince != 0L) end() else fail(reply)
            state == null || state == "failed" -> return fail(reply)
            closingSince != 0L && SystemClock.uptimeMillis() - closingSince > CLOSE_MS -> return end()
        }
        redraw()
        handler.postDelayed(poll, POLL_MS)
    }

    private fun corners(text: String): Corners? {
        val points = text.split(';').map { p ->
            val (x, y) = p.split(',').takeIf { it.size == 2 } ?: return null
            Pt(x.toDoubleOrNull() ?: return null, y.toDoubleOrNull() ?: return null)
        }
        return if (points.size == 4) Corners.of(points) else null
    }

    private fun send(corners: Corners) {
        if (practice) {
            handler.postDelayed({ logic.cornersAre(corners); redraw() }, 600)
            return
        }
        val line = corners.all.joinToString(" ", "ALIGN MOVE ") { "${it.x.toInt()},${it.y.toInt()}" }
        helper.request(line) { reply -> if (!ended && reply?.startsWith("OK") != true) fail(reply) }
    }

    private fun redraw() = view.invalidate()

    /** One button event. True when it is for this screen. */
    fun onKey(event: KeyEvent): Boolean {
        val key = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> AlignKey.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> AlignKey.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> AlignKey.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> AlignKey.RIGHT
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> AlignKey.OK
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> AlignKey.BACK
            KeyEvent.KEYCODE_HOME -> {
                // The page underneath goes away with Home, so this screen goes first.
                if (event.action == KeyEvent.ACTION_DOWN) end()
                return false
            }
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_UP) {
            stopRepeat()
            return held.remove(event.keyCode)
        }
        held.add(event.keyCode)
        if (event.repeatCount > 0) return true
        stopRepeat()
        if (logic.mode == AlignLogic.Mode.FAILED) {
            if (key == AlignKey.BACK) end()
            return true
        }
        act(key)
        // Android sends a service no repeats, so a held arrow is timed here.
        if (!ended && key != AlignKey.OK && key != AlignKey.BACK) {
            repeating = key
            handler.postDelayed(repeat, HOLD_MS)
        }
        return true
    }

    private fun act(key: AlignKey) {
        logic.key(key)
        if (!ended) redraw()
    }

    private fun stopRepeat() {
        repeating = null
        handler.removeCallbacks(repeat)
    }

    private fun openDoor() {
        closeDoor()
        view.code = null
        val address = homeAddress() ?: return
        val secret = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val fresh = PhotoDoor(secret, ::page, ::photo)
        val port = fresh.open(address) ?: return
        door = fresh
        view.code = QrCode.of("http://${address.hostAddress}:$port/$secret")
    }

    private fun closeDoor() {
        // Not at once: the last photo's answer is still on its way to the phone.
        door?.let { old -> Handler(Looper.getMainLooper()).postDelayed({ old.close() }, DOOR_MS) }
        door = null
    }

    /** The projector's own address in the home network. */
    private fun homeAddress(): InetAddress? = try {
        val net = service.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        net.getLinkProperties(net.activeNetwork)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
    } catch (e: RuntimeException) {
        null
    }

    /** Looks at one photo. Runs on a thread of the door. */
    private fun photo(bytes: ByteArray): String {
        val result = try {
            PhotoReader.read(bytes, Reach.RIGHT, Reach.BOTTOM)
        } catch (t: Throwable) {
            // Also when a huge photo does not fit into the memory.
            Log.w(TAG, "photo", t)
            PhotoReader.Result.Unreadable
        }
        var said = AlignNote.PHOTO_WAIT
        val done = CountDownLatch(1)
        handler.post {
            if (!ended) {
                said = logic.photo(result)
                redraw()
            }
            done.countDown()
        }
        done.await(10, TimeUnit.SECONDS)
        Log.i(TAG, "photo: $said")
        return service.getString(AlignView.words(said))
    }

    private fun page(): String {
        fun t(id: Int) = TextUtils.htmlEncode(service.getString(id))
        return """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${t(R.string.align_web_title)}</title><style>
body{font:18px/1.45 system-ui,sans-serif;margin:0;padding:24px;background:#12171c;color:#fff;max-width:32em}
h1{font-size:26px;margin:0 0 12px}li{margin:10px 0}label{display:block;background:#ffc44d;color:#111;text-align:center;font-weight:700;font-size:22px;padding:20px;border-radius:14px;margin:24px 0}
input{position:absolute;opacity:0;width:1px;height:1px}#s{font-size:20px;min-height:3em}</style></head><body>
<h1>${t(R.string.align_web_title)}</h1><ol><li>${t(R.string.align_web_1)}</li><li>${t(R.string.align_web_2)}</li><li>${t(R.string.align_web_3)}</li></ol>
<p>${t(R.string.align_web_lens)}</p><label>${t(R.string.align_web_button)}<input id="f" type="file" accept="image/*" capture="environment"></label><p id="s" role="status"></p>
<script>var f=document.getElementById('f'),s=document.getElementById('s');f.onchange=function(){if(!f.files[0])return;s.textContent=${js(R.string.align_web_sending)};
fetch(location.pathname+'/photo',{method:'POST',body:f.files[0]}).then(function(r){if(!r.ok)throw 0;return r.text()}).then(function(t){s.textContent=t}).catch(function(){s.textContent=${js(R.string.align_web_lost)}}).then(function(){f.value=''})}</script></body></html>"""
    }

    private fun js(id: Int): String = org.json.JSONObject.quote(service.getString(id)).replace("<", "\\u003c")

    private fun params() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        // Never the focus: the maker's page underneath needs it for the helper's presses.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        PixelFormat.OPAQUE,
    ).apply {
        title = "ISA FrameX align"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
    }

    private companion object {
        const val TAG = "FrameX"
        const val POLL_MS = 300L
        const val HOLD_MS = 450L
        const val REPEAT_MS = 110L
        const val DOOR_MS = 3_000L

        /** Longer than the longest way of all corners. */
        const val CLOSE_MS = 120_000L
    }
}
