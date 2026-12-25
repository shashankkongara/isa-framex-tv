package com.isa.framextv.ui

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.isa.framextv.R
import com.isa.framextv.data.Settings
import com.isa.framextv.service.FrameXStatus

/** The sections in the list on the left, in the order they are shown. */
internal enum class Section(
    /** The name the section goes by outside the screen: in a saved state and in an intent. */
    val key: String,
    /** The id of its entry in the list on the left. */
    val navId: Int,
) {
    STATUS("status", R.id.ui_nav_status),
    SETUP("setup", R.id.ui_nav_setup),
    ZOOM("zoom", R.id.ui_nav_zoom),
    ALIGN("align", R.id.ui_nav_align),
    REMOTE("remote", R.id.ui_nav_remote),
    SAVED("saved", R.id.ui_nav_saved),
    HELP("help", R.id.ui_nav_help);

    companion object {
        /** The section that goes by [key], or null. */
        fun of(key: String?): Section? = values().firstOrNull { it.key == key }
    }
}

/** What a page can ask of the screen it is shown on. Main thread only. */
internal interface PageHost {
    val activity: Activity
    val settings: Settings

    /** Settings and states put into words. */
    val words: Words

    /** The visible names of apps. */
    val names: AppNames

    /** Switching the zoom service on. */
    val service: ServiceSwitch

    /** Starting the helper. */
    val helper: HelperStart

    /** Shows [page] on top of the page that is showing now. Back returns to that one. */
    fun open(page: Page)

    /** Shows [page] in place of the one on top. Back returns to the page under it. */
    fun replace(page: Page)

    /** Takes the page on top away and returns to the one under it. A section's first page stays. */
    fun close()

    /** Shows one line under the page's name, as the answer to what the viewer just did. Null takes it away. */
    fun say(message: CharSequence?)

    /** Runs [task] on the main thread after [delayMs]. Pass a task made with [guarded]. */
    fun later(delayMs: Long, task: Runnable)

    /** Takes back a [task] given to [later] that has not run yet. */
    fun cancel(task: Runnable)

    /**
     * Runs [work] on another thread and gives its result to [done] on the main thread; [done]
     * gets null when [work] failed. [what] names the work in the log.
     */
    fun <T> background(what: String, work: () -> T, done: (T?) -> Unit)

    /**
     * The next remote button press goes to [onKey], as its key code, instead of doing its usual
     * job. Null stops waiting.
     */
    fun captureKey(onKey: ((Int) -> Unit)?)

    /** A setting or a saved choice was changed: tells the zoom service to look again. */
    fun settingsChanged()

    /**
     * Runs [change], during which views that have focus may be hidden or removed. Android then
     * moves the focus where it likes; that is not taken as the viewer picking a section, and
     * afterwards the focus is put right.
     */
    fun quietly(change: () -> Unit)

    /** Moves the focus to the list of sections. */
    fun focusSections()
}

/**
 * One page of rows on the right side of the screen. A section has one page; a page can open more
 * on top of itself (a list to choose from, a question).
 *
 * A page is built once, the first time it is shown. After that it is told when the viewer can see
 * it ([onShow]) and when not any more ([onHide]); whatever it starts in the first it stops in the
 * second.
 */
internal abstract class Page(protected val host: PageHost) {

    /** The page's name, shown above its rows. */
    abstract val title: CharSequence

    /** The page's rows. Only to be used from [onBuild] on. */
    protected lateinit var rows: RowList
        private set

    private var root: View? = null

    /** True while the viewer can see the page. */
    var isShowing: Boolean = false
        private set

    /** How often [onTick] runs while the page is showing, in milliseconds. 0 means never. */
    protected open val tickMs: Long get() = 0L

    /**
     * True for a page that only makes sense while the viewer is looking at it. It is closed when
     * the screen is left.
     */
    open val endsWhenLeft: Boolean get() = false

    private val ticker = object : Runnable {
        override fun run() {
            safely("bring \"$title\" up to date") {
                if (!isShowing) return
                onTick()
                // onTick may have closed the page.
                if (isShowing) host.later(tickMs, this)
            }
        }
    }

    /** The page's view once it has been built, else null. */
    val view: View? get() = root

    /** Puts the page's view into [parent], building it first when this is the first time. */
    fun attach(parent: ViewGroup): View {
        val view = root ?: build(parent)
        if (view.parent == null) parent.addView(view)
        return view
    }

    private fun build(parent: ViewGroup): View {
        val view = host.activity.layoutInflater.inflate(R.layout.ui_page, parent, false)
        root = view
        rows = RowList(host, view.findViewById(R.id.ui_page_rows))
        onBuild()
        return view
    }

    /** The viewer can see the page from now on. */
    fun show() {
        if (isShowing) return
        isShowing = true
        onShow()
        if (isShowing && tickMs > 0L) host.later(tickMs, ticker)
    }

    /** The viewer cannot see the page any more. */
    fun hide() {
        if (!isShowing) return
        isShowing = false
        host.cancel(ticker)
        onHide()
    }

    /** Makes the page's rows. Called once. */
    protected abstract fun onBuild()

    /** Bring the rows up to date and start whatever keeps them so. */
    protected open fun onShow() = Unit

    /** Stop everything [onShow] started. */
    protected open fun onHide() = Unit

    /** Called every [tickMs] while showing, for things that change without telling anyone. */
    protected open fun onTick() = Unit

    /** The zoom service reported a change. Only called while showing. */
    open fun onStatus(snapshot: FrameXStatus.Snapshot) = Unit

    /** The row that gets focus when the viewer comes into the page. */
    open fun preferredFocus(): View? = rows.first()?.view

    /** A text from the app's resources, with [args] filled into its gaps. */
    protected fun text(id: Int, vararg args: Any): String =
        if (args.isEmpty()) host.activity.getString(id) else host.activity.getString(id, *args)
}
