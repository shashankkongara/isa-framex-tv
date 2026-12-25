package com.isa.framextv.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.TextView
import com.isa.framextv.R
import com.isa.framextv.data.Settings
import com.isa.framextv.service.FrameXStatus
import java.util.EnumMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The app's one screen: the list of sections on the left and the chosen section's page on the
 * right. It owns the focus (which side has it, and where it goes when a page changes), the Back
 * button, the line of pages a section can pile up, and everything the pages share. Main thread only.
 *
 * How the remote moves around:
 *  - Up and Down stay inside the side they are on ([FocusColumn]).
 *  - In the section list, moving to a section shows its page at once. Right or OK goes into it.
 *  - In a page, Left goes back to the section list. Back closes a page that was opened on top;
 *    from a section's own page it goes to the section list, and from there it leaves the app.
 */
internal class Screen(override val activity: Activity) : PageHost {

    override val settings: Settings = Settings.get(activity)
    override val words = Words(activity)
    override val names = AppNames(activity)
    override val service = ServiceSwitch(this)
    override val helper = HelperStart(activity)

    private val handler = Handler(Looper.getMainLooper())

    /** One thread for everything slow: reading saved films, asking for app names, writing settings. */
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "framex-screens").apply { isDaemon = true }
    }

    private lateinit var nav: ViewGroup
    private lateinit var content: ViewGroup
    private lateinit var pages: ViewGroup
    private lateinit var titleView: TextView
    private lateinit var noticeView: TextView
    private val navItems = EnumMap<Section, View>(Section::class.java)

    /** Each section's own page, kept once it has been made. */
    private val firstPages = EnumMap<Section, Page>(Section::class.java)

    /** The pages of the section that is showing: its own page first, the one on screen last. */
    private val stack = ArrayList<Page>()

    /** For every page opened on top of another: the row that had focus when it was opened. */
    private val cameFrom = ArrayList<View?>()

    /** The row the viewer was on when they went over to the section list. */
    private var remembered: View? = null

    /** The section whose page is showing. */
    var section: Section = Section.STATUS
        private set

    private var started = false
    private var alive = true

    /** Above 0 while focus changes are the screen's own doing and not the viewer picking a section. */
    private var quiet = 0

    private val catcher = KeyCatcher()

    /** Who gets the next button press, while one is waited for. */
    private var capture: ((Int) -> Unit)? = null

    /** Counts the waits, so that an answer to an old one is not taken for the new one. */
    private var captureRound = 0

    // Kept in a field: the same function object has to be given to addListener and removeListener.
    private val statusListener: () -> Unit = {
        safely("take in a change from the zoom service") { onStatus() }
    }

    /**
     * A newcomer starts on the thing to do next, not on the list. Asked for once more when the
     * screen is on show: before that, some versions of Android hand out no focus to a view like
     * these rows, and the focus would be left on the list.
     */
    private val firstFocus: Runnable = guarded("put the focus on the next thing to do") {
        val focused = viewWithFocus()
        if (alive && stack.size == 1 && (focused == null || isInside(nav, focused))) focusPage()
    }

    private val navFocus = View.OnFocusChangeListener { view, hasFocus ->
        safely("follow the focus in the section list") {
            if (hasFocus && quiet == 0) {
                navItems.entries.firstOrNull { it.value === view }?.let { select(it.key) }
            }
        }
    }

    /**
     * Builds the screen. [wanted] is the key of the section to begin on, from a saved state or
     * from whoever opened the app; without one it is Status, or Set up while setting up is still
     * to do.
     */
    fun create(wanted: String?) {
        activity.setContentView(R.layout.ui_main)
        nav = activity.findViewById(R.id.ui_nav)
        content = activity.findViewById(R.id.ui_content)
        pages = activity.findViewById(R.id.ui_pages)
        titleView = activity.findViewById(R.id.ui_page_title)
        noticeView = activity.findViewById(R.id.ui_page_notice)
        for (entry in Section.values()) {
            val item: View = activity.findViewById(entry.navId)
            navItems[entry] = item
            item.onFocusChangeListener = navFocus
            item.setOnClickListener {
                safely("go into ${entry.key}") {
                    select(entry)
                    focusPage()
                }
            }
        }
        val asked = Section.of(wanted)
        val firstTime = asked == null && !settings.setupDone && !FrameXStatus.snapshot.serviceOn
        select(asked ?: if (firstTime) Section.SETUP else Section.STATUS, force = true)
        focusSections()
        if (firstTime) {
            focusPage()
            nav.post(firstFocus)
        }
    }

    /** The screen is visible from now on. */
    fun start() {
        if (started || !alive) return
        started = true
        FrameXStatus.addListener(statusListener)
        // The viewer may be coming back from Android's settings: have the service look again.
        settingsChanged()
        noteSetupDone(FrameXStatus.snapshot)
        stack.lastOrNull()?.show()
    }

    /** The screen is not visible any more. Everything [start] set going is stopped. */
    fun stop() {
        if (!started) return
        // Waiting for a button makes no sense for a screen nobody is looking at.
        if (stack.size > 1 && stack.last().endsWhenLeft) close()
        started = false
        captureKey(null)
        stack.lastOrNull()?.hide()
        FrameXStatus.removeListener(statusListener)
        service.stop()
    }

    /** The screen is gone for good. */
    fun destroy() {
        stop()
        alive = false
        if (::nav.isInitialized) nav.removeCallbacks(firstFocus)
        helper.release()
        handler.removeCallbacksAndMessages(null)
        // Not shutdownNow: a settings change that is half written must be finished.
        worker.shutdown()
    }

    /** Shows the section that goes by [key], if there is one. */
    fun goTo(key: String?) {
        val target = Section.of(key) ?: return
        select(target)
        focusSections()
    }

    /**
     * Has the first look at every button event. Returns true when the event was used here and
     * must go no further.
     */
    fun onKey(event: KeyEvent): Boolean {
        val down = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }
        when (catcher.offer(down, event.keyCode, event.repeatCount, event.downTime)) {
            KeyCatcher.Verdict.CAUGHT -> {
                caught(event.keyCode, takenAt = null)
                return true
            }
            KeyCatcher.Verdict.SWALLOW -> return true
            KeyCatcher.Verdict.PASS -> Unit
        }
        val focused = viewWithFocus() ?: return false
        val mirrored = nav.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val towardsPage = if (mirrored) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        val towardsSections = if (mirrored) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        return when {
            event.keyCode == towardsPage && isInside(nav, focused) -> {
                if (down) focusPage()
                true
            }
            event.keyCode == towardsSections && isInside(content, focused) -> {
                if (down) focusSections()
                true
            }
            else -> false
        }
    }

    /** Back was pressed. Returns false when there is nothing left to go back to but out of the app. */
    fun onBack(): Boolean {
        val focused = viewWithFocus()
        val inSections = focused != null && isInside(nav, focused)
        if (stack.size > 1 && !inSections) {
            close()
            return true
        }
        if (focused != null && isInside(content, focused)) {
            focusSections()
            return true
        }
        return false
    }

    private fun select(target: Section, force: Boolean = false) {
        if (target == section && !force) return
        quietly {
            // The page that is about to go must not be holding the focus when it does.
            if (content.hasFocus()) navItems[target]?.requestFocus()
            if (started) stack.lastOrNull()?.hide()
            stack.clear()
            cameFrom.clear()
            remembered = null
            pages.removeAllViews()
            section = target
            for ((other, item) in navItems) {
                if (other != target) {
                    item.isActivated = false
                    item.isFocusedByDefault = false
                }
            }
            // Activated draws the section as the one that is open; default focus is where the
            // focus lands when Android has to pick a view by itself.
            navItems[target]?.let {
                it.isActivated = true
                it.isFocusedByDefault = true
            }
            say(null)
            val page = firstPages.getOrPut(target) { firstPage(target) }
            stack.add(page)
            page.attach(pages)
            titleView.text = page.title
            if (started) page.show()
        }
    }

    private fun firstPage(section: Section): Page = when (section) {
        Section.STATUS -> StatusPage(this)
        Section.SETUP -> SetupPage(this)
        Section.ZOOM -> ZoomSettingsPage(this)
        Section.ALIGN -> AlignPage(this)
        Section.REMOTE -> RemotePage(this)
        Section.SAVED -> SavedPage(this)
        Section.HELP -> HelpPage(this)
    }

    override fun open(page: Page) {
        val under = stack.lastOrNull() ?: return
        quietly {
            val focused = viewWithFocus()?.takeIf { isInside(pages, it) }
            if (started) under.hide()
            stack.add(page)
            cameFrom.add(focused)
            remembered = null
            say(null)
            page.attach(pages)
            titleView.text = page.title
            // Move the focus over before the old page is taken away, so it is never left on nothing.
            if (focused != null) page.preferredFocus()?.requestFocus()
            under.view?.let { pages.removeView(it) }
            if (started) page.show()
        }
    }

    override fun replace(page: Page) {
        if (stack.size < 2) {
            open(page)
            return
        }
        quietly {
            val top = stack.removeAt(stack.lastIndex)
            val topView = top.view
            val hadFocus = topView != null && topView.hasFocus()
            if (started) top.hide()
            stack.add(page)
            remembered = null
            say(null)
            page.attach(pages)
            titleView.text = page.title
            if (hadFocus) page.preferredFocus()?.requestFocus()
            if (topView != null) pages.removeView(topView)
            if (started) page.show()
        }
    }

    override fun close() {
        if (stack.size < 2) return
        quietly {
            val top = stack.removeAt(stack.lastIndex)
            val back = cameFrom.removeAt(cameFrom.lastIndex)
            val under = stack.last()
            val topView = top.view
            val hadFocus = topView != null && topView.hasFocus()
            if (started) top.hide()
            remembered = null
            say(null)
            val underView = under.attach(pages)
            titleView.text = under.title
            if (hadFocus) {
                // Back to the row the viewer came from, if it is still there.
                val target = back?.takeIf { it.visibility == View.VISIBLE && isInside(underView, it) }
                    ?: under.preferredFocus()
                if (target == null || !target.requestFocus()) focusSections()
            }
            if (topView != null) pages.removeView(topView)
            if (started) under.show()
        }
    }

    override fun say(message: CharSequence?) {
        if (message.isNullOrEmpty()) {
            if (noticeView.visibility != View.GONE) {
                noticeView.visibility = View.GONE
                noticeView.text = ""
            }
        } else {
            noticeView.text = message
            noticeView.visibility = View.VISIBLE
        }
    }

    override fun later(delayMs: Long, task: Runnable) {
        if (alive) handler.postDelayed(task, delayMs)
    }

    override fun cancel(task: Runnable) {
        handler.removeCallbacks(task)
    }

    override fun <T> background(what: String, work: () -> T, done: (T?) -> Unit) {
        val task = Runnable {
            val result: T? = try {
                work()
            } catch (e: Exception) {
                Log.e(TAG, "Screens: could not $what", e)
                null
            }
            handler.post { if (alive) safely("show the result of: $what") { done(result) } }
        }
        try {
            worker.execute(task)
        } catch (e: RejectedExecutionException) {
            // The screen is gone; nobody is waiting for the answer.
            Log.w(TAG, "Screens: too late to $what")
        }
    }

    override fun captureKey(onKey: ((Int) -> Unit)?) {
        val wasWaiting = capture != null
        val round = ++captureRound
        capture = onKey
        if (onKey == null) {
            catcher.disarm()
            if (wasWaiting) stopServiceCapture()
            return
        }
        // Both ways are set up. While the zoom service is on it sees every button before this
        // screen does, so it has to hand the press over; while it is off, or if it does not answer,
        // the press arrives here like any other. Whichever comes first is taken.
        catcher.arm()
        safely("ask the zoom service for the next button") {
            FrameXStatus.handle?.captureNextKey { event ->
                // Read now: Android reuses the event object once this call returns.
                val keyCode = event.keyCode
                val downTime = event.downTime
                // By way of the queue, also when this already is the main thread: taking the button
                // can end in asking the service for the next one, and that must not happen while
                // the service is still in the middle of handing this one over.
                handler.post {
                    if (alive) {
                        safely("take a button from the zoom service") {
                            if (round == captureRound) caught(keyCode, takenAt = downTime)
                        }
                    }
                }
            }
        }
    }

    /**
     * The button that was waited for has been pressed. [takenAt] is when that press began if it
     * came through the zoom service, and null if it arrived on this screen.
     */
    private fun caught(keyCode: Int, takenAt: Long?) {
        val receiver = capture ?: return
        capture = null
        captureRound++
        catcher.disarm()
        // If the service lets the rest of a press it handed over through, that must not do its
        // usual job here.
        if (takenAt != null) catcher.taken(keyCode, takenAt)
        // One button was asked for. Whichever way it came, the service can stop looking for it.
        stopServiceCapture()
        receiver(keyCode)
    }

    private fun stopServiceCapture() {
        safely("tell the zoom service to stop waiting for a button") {
            FrameXStatus.handle?.captureNextKey(null)
        }
    }

    override fun settingsChanged() {
        safely("tell the zoom service to look again") { FrameXStatus.handle?.refresh() }
    }

    override fun quietly(change: () -> Unit) {
        quiet++
        try {
            change()
        } finally {
            quiet--
            if (quiet == 0) settleFocus()
        }
    }

    /**
     * When a view that had focus went away, Android put the focus on the first view of the
     * screen, the top of the section list. Bring it to the section that is actually open.
     */
    private fun settleFocus() {
        val focused = viewWithFocus() ?: return
        val own = navItems[section] ?: return
        if (focused !== own && isInside(nav, focused)) {
            quiet++
            try {
                own.requestFocus()
            } finally {
                quiet--
            }
        }
    }

    override fun focusSections() {
        val focused = viewWithFocus()
        if (focused != null && isInside(pages, focused)) remembered = focused
        quiet++
        try {
            navItems[section]?.requestFocus()
        } finally {
            quiet--
        }
    }

    /** Moves the focus into the page: to the row the viewer left it on, else to the page's first choice. */
    private fun focusPage() {
        val page = stack.lastOrNull() ?: return
        val target = remembered?.takeIf { it.isShown && isInside(pages, it) } ?: page.preferredFocus()
        remembered = null
        target?.requestFocus()
    }

    private fun onStatus() {
        if (!started) return
        val snapshot = FrameXStatus.snapshot
        noteSetupDone(snapshot)
        service.onStatus(snapshot)
        stack.lastOrNull()?.takeIf { it.isShowing }?.onStatus(snapshot)
    }

    /** With the service on, the one step that cannot be skipped is done: later visits start on Status. */
    private fun noteSetupDone(snapshot: FrameXStatus.Snapshot) {
        if (snapshot.serviceOn && !settings.setupDone) settings.setupDone = true
    }

    /** The view that has focus, or null when nothing on this screen has. */
    private fun viewWithFocus(): View? = activity.window?.currentFocus

    private fun isInside(group: View, view: View): Boolean {
        if (view === group) return true
        var parent: ViewParent? = view.parent
        while (parent != null) {
            if (parent === group) return true
            parent = parent.parent
        }
        return false
    }
}
