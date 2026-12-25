package com.isa.framextv.sense

import android.accessibilityservice.AccessibilityService
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.isa.framextv.core.PictureRect
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One view of an app's screen, as much of it as the search for the video needs. */
internal interface TreeNode {
    /** The kind of view, as the app reports it. Often only "android.view.View". */
    val className: CharSequence?

    /**
     * The view's id in the app's own words ("com.app:id/player_view"). Null unless the
     * accessibility service asks Android for view ids (flagReportViewIds).
     */
    val viewId: String?
    val isVisible: Boolean
    val childCount: Int

    /** The child at [index], or null when the app does not hand it out. */
    fun child(index: Int): TreeNode?

    /** Writes left, top, right and bottom on the screen, in pixels, into [out]. */
    fun bounds(out: IntArray)

    /** Gives the node back to the system. It is not touched afterwards. */
    fun release()
}

/** A rectangle on the screen, in pixels. */
internal data class ScreenBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val area: Long get() = (right - left).toLong() * (bottom - top)
}

/**
 * Finds the view that shows the video in an app's view tree. Pure logic over [TreeNode].
 *
 * One search may look through several trees (an app's windows), one [find] each. It is kept
 * short, because every view may have to be fetched from the app: [MAX_MILLIS] on [clock]
 * (milliseconds) for all of it, counted from when the search is made.
 */
internal class VideoSurfaceSearch(
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val clock: () -> Long,
) {
    private val deadline = clock() + MAX_MILLIS

    /** True once the time ran out. Nothing is found from then on: half a look could name the wrong view. */
    var outOfTime = false
        private set

    /**
     * Looks through the tree under [root], level by level, for views that are known to show video,
     * can be seen, and cover at least a quarter of the screen. Returns the largest, cut off at the
     * screen's edges, or null.
     *
     * A player's outer frame often fills the screen while the picture inside it is smaller, so a
     * video view that holds another one is passed over for the inner one. For the same reason one
     * whose inside could not be looked through to the end is not trusted.
     *
     * At most [MAX_NODES] views and [MAX_DEPTH] levels are looked at. Every node, [root] included,
     * is released.
     */
    fun find(root: TreeNode): ScreenBox? {
        val quarter = screenWidth.toLong() * screenHeight / 4
        val queue = ArrayDeque<Waiting>()
        queue.add(Waiting(root, 0, null))
        val found = ArrayList<Found>()
        val edges = IntArray(4)
        var fetched = 1
        try {
            while (queue.isNotEmpty()) {
                if (timeIsUp()) return null
                val waiting = queue.removeFirst()
                val node = waiting.node
                try {
                    // What cannot be seen holds nothing that can be.
                    if (!node.isVisible) continue
                    var inside = waiting.inside
                    if (quarter > 0 && (isVideoClass(node.className) || isVideoId(node.viewId))) {
                        node.bounds(edges)
                        val box = onScreen(edges)
                        if (box != null && box.area >= quarter) {
                            inside?.holdsAnother = true
                            inside = Found(box, inside).also(found::add)
                        }
                    }
                    val count = node.childCount
                    var index = 0
                    if (waiting.depth < MAX_DEPTH) {
                        while (index < count && fetched < MAX_NODES) {
                            if (timeIsUp()) return null
                            fetched++
                            node.child(index)?.let { queue.add(Waiting(it, waiting.depth + 1, inside)) }
                            index++
                        }
                    }
                    if (index < count) inside?.markNotSeenWhole()
                } finally {
                    node.release()
                }
            }
        } finally {
            for (left in queue) left.node.release()
        }
        return found.filter { !it.holdsAnother && it.seenWhole }.maxByOrNull { it.box.area }?.box
    }

    private fun timeIsUp(): Boolean {
        if (!outOfTime && clock() > deadline) outOfTime = true
        return outOfTime
    }

    private fun onScreen(edges: IntArray): ScreenBox? {
        val left = max(edges[0], 0)
        val top = max(edges[1], 0)
        val right = min(edges[2], screenWidth)
        val bottom = min(edges[3], screenHeight)
        return if (right > left && bottom > top) ScreenBox(left, top, right, bottom) else null
    }

    /** A node still to be looked at. [inside] is the nearest video view around it, if any. */
    private class Waiting(val node: TreeNode, val depth: Int, val inside: Found?)

    /** A video view that was found. [around] is the nearest video view it sits in, if any. */
    private class Found(val box: ScreenBox, private val around: Found?) {
        var holdsAnother = false
        var seenWhole = true
            private set

        /** Part of what is inside this view was left out, and so of every view around it. */
        fun markNotSeenWhole() {
            var each: Found? = this
            while (each != null) {
                each.seenWhole = false
                each = each.around
            }
        }
    }

    companion object {
        const val MAX_NODES = 400
        const val MAX_DEPTH = 40
        const val MAX_MILLIS = 30L

        /**
         * Kinds of view that show video. Android's own SurfaceView and TextureView say what they
         * are only from Android 16 on; before that they look like any plain view, and a player is
         * known by its id alone.
         */
        private val CLASS_MARKS = arrayOf("SurfaceView", "TextureView", "VideoView", "PlayerView")

        /** Usual ids of video views, in small letters without underscores: exo_content_frame, video_surface, ... */
        private val ID_ENDINGS = arrayOf(
            "exocontentframe", "exovideosurface", "videosurface", "surfaceview", "playerview", "videoview",
            "textureview",
        )

        /** True when the view says by its kind that it shows video. */
        fun isVideoClass(name: CharSequence?): Boolean = name != null && CLASS_MARKS.any { name.contains(it) }

        /** True when the view's id ends in one of the names players give their video view. */
        fun isVideoId(id: String?): Boolean {
            if (id == null) return false
            val plain = id.substringAfterLast('/').lowercase(Locale.ROOT).replace("_", "")
            return ID_ENDINGS.any { plain.endsWith(it) }
        }

        /** [box] as fractions of the screen; exactly [PictureRect.FULL] when it covers the screen. */
        fun toPicture(box: ScreenBox, screenWidth: Int, screenHeight: Int): PictureRect {
            val picture = PictureRect(
                box.left / screenWidth.toFloat(),
                box.top / screenHeight.toFloat(),
                box.right / screenWidth.toFloat(),
                box.bottom / screenHeight.toFloat(),
            )
            return if (picture.isFull()) PictureRect.FULL else picture
        }
    }
}

/**
 * Undoes Android's screen magnifier. While it is on, apps report where their views appear on the
 * magnified screen; this gives back where they are on the screen as the app drew it.
 *
 * ([centerX], [centerY]) is the point of the un-zoomed screen shown at ([viewCenterX], [viewCenterY]).
 */
internal class Lens(
    private val scale: Float,
    private val centerX: Float,
    private val centerY: Float,
    private val viewCenterX: Float,
    private val viewCenterY: Float,
) {
    /** Turns left, top, right, bottom in [edges] from magnified into un-zoomed screen pixels. */
    fun undo(edges: IntArray) {
        edges[0] = ((edges[0] - viewCenterX) / scale + centerX).roundToInt()
        edges[1] = ((edges[1] - viewCenterY) / scale + centerY).roundToInt()
        edges[2] = ((edges[2] - viewCenterX) / scale + centerX).roundToInt()
        edges[3] = ((edges[3] - viewCenterY) / scale + centerY).roundToInt()
    }
}

/** What choosing the front window needs to know about one window on the screen. */
internal data class WindowFacts(
    /** True for an app's own window; false for system bars, keyboards and overlays. */
    val isApp: Boolean,
    val isFocused: Boolean,
    /** In use: the window the viewer last worked with. On a TV that is nearly always the focused one. */
    val isActive: Boolean,
    val isPictureInPicture: Boolean,
    /** Its place in the stack: a larger number is further up. */
    val layer: Int,
)

/** Chooses the window the viewer is looking at. Pure logic. */
internal object FrontWindow {

    /**
     * The place in [windows] of the app window the viewer is looking at, or -1 when there is
     * none: the one with focus, else the one in use, else the top one that is not a small
     * picture-in-picture window. The last case is a system panel, or this app's own panel,
     * holding the focus over a film.
     */
    fun choose(windows: List<WindowFacts>): Int {
        var active = -1
        var top = -1
        for ((index, window) in windows.withIndex()) {
            if (!window.isApp) continue
            if (window.isFocused) return index
            if (window.isActive) {
                if (active < 0) active = index
            } else if (!window.isPictureInPicture && (top < 0 || window.layer > windows[top].layer)) {
                top = index
            }
        }
        return if (active >= 0) active else top
    }
}

/**
 * Finds the video surface of the app in front from the accessibility tree: many players letterbox
 * by making the video view smaller than the screen, and that shows here even for protected video.
 *
 * A video view is known by its kind or by its id. Before Android 16 most players' video views do
 * not say what kind they are, so there the id decides, and Android hands ids only to a service
 * that asks for them (flagReportViewIds in the service's settings).
 *
 * Both methods may have to wait for the app in front, for seconds when it is busy. So call them
 * from one background thread, always the same one, and never from the main thread.
 */
class SurfaceFinder(private val service: AccessibilityService) {

    /**
     * The package of each window already asked about. A window never changes hands, so one
     * question per window is enough.
     */
    private val packages = HashMap<Int, String>()

    /**
     * The place of the biggest video-like surface of the front app, as fractions of the screen.
     * [PictureRect.FULL] when it covers the screen; null when no such surface is found.
     *
     * The answer is where the app put the view on the screen as apps draw it; what Android's
     * magnifier does to it is taken out again. When the app's front window is one of its own
     * menus or dialogs, its windows behind are looked at too.
     */
    fun videoRect(): PictureRect? {
        return try {
            val screen = screenSize() ?: return null
            val search = VideoSurfaceSearch(screen.width, screen.height) { SystemClock.uptimeMillis() }
            val lens = lens()
            val scratch = Rect()
            val windows = service.windows
            val front = frontWindow(windows)
            val box = when {
                front != null -> {
                    val root = front.root ?: return null
                    // Read before the search, which gives the root back.
                    val pkg = root.packageName?.toString()
                    search.find(Node(root, lens, scratch))
                        ?: pkg?.let { findBehind(front, it, windows, search, lens, scratch) }
                }
                // Android gave no list of windows. The window in use is the best guess.
                windows.isEmpty() -> service.rootInActiveWindow?.let { search.find(Node(it, lens, scratch)) }
                else -> null
            }
            box?.let { VideoSurfaceSearch.toPicture(it, screen.width, screen.height) }
        } catch (t: Throwable) {
            Log.w(TAG, "The video view could not be looked for", t)
            null
        }
    }

    /**
     * The package of the app whose window has focus, or null.
     *
     * Only app windows count: system bars, keyboards and overlays (this app's own panel among
     * them) never do. While one of those has the focus, the answer is the app behind it. Asks the
     * app at most once per window, so it can be called on every window event.
     */
    fun frontPackage(): String? {
        return try {
            val windows = service.windows
            forgetAllBut(windows)
            val front = frontWindow(windows)
            when {
                front != null -> packageOf(front)
                // Android gave no list of windows, so their kinds are unknown. The window in use is the best guess.
                windows.isEmpty() -> packageOfActiveWindow()
                else -> null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "The app in front could not be found", t)
            null
        }
    }

    /** The app window the viewer is looking at, as [FrontWindow] chooses it, or null. */
    private fun frontWindow(windows: List<AccessibilityWindowInfo>): AccessibilityWindowInfo? {
        val facts = windows.map {
            WindowFacts(
                isApp = it.type == AccessibilityWindowInfo.TYPE_APPLICATION,
                isFocused = it.isFocused,
                isActive = it.isActive,
                isPictureInPicture = it.isInPictureInPictureMode,
                layer = it.layer,
            )
        }
        return windows.getOrNull(FrontWindow.choose(facts))
    }

    /**
     * Looks for the video in the other windows of app [pkg], top one first. A player's own menu or
     * dialog is a window too; while it has the focus, the video is in the window behind it.
     */
    private fun findBehind(
        front: AccessibilityWindowInfo,
        pkg: String,
        windows: List<AccessibilityWindowInfo>,
        search: VideoSurfaceSearch,
        lens: Lens?,
        scratch: Rect,
    ): ScreenBox? {
        var asked = 0
        for (window in windows.sortedByDescending { it.layer }) {
            if (asked >= MAX_WINDOWS_BEHIND || search.outOfTime) break
            if (window.id == front.id || window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = window.root ?: continue
            asked++
            if (root.packageName?.toString() != pkg) {
                giveBack(root)
                continue
            }
            search.find(Node(root, lens, scratch))?.let { return it }
        }
        return null
    }

    private fun packageOf(window: AccessibilityWindowInfo): String? {
        val id = window.id
        synchronized(packages) { packages[id] }?.let { return it }
        val root = window.root ?: return null
        val pkg = try {
            root.packageName?.toString()
        } finally {
            giveBack(root)
        }
        if (pkg != null) synchronized(packages) { packages[id] = pkg }
        return pkg
    }

    private fun packageOfActiveWindow(): String? {
        val root = service.rootInActiveWindow ?: return null
        return try {
            root.packageName?.toString()
        } finally {
            giveBack(root)
        }
    }

    /** Keeps the memory of windows from growing: closed windows are dropped once a few have piled up. */
    private fun forgetAllBut(windows: List<AccessibilityWindowInfo>) {
        synchronized(packages) {
            if (packages.size <= MAX_REMEMBERED) return
            val open = windows.mapTo(HashSet()) { it.id }
            packages.keys.retainAll(open)
        }
    }

    /** The size apps draw the screen at, in pixels. */
    private fun screenSize(): PixelSize? {
        val display = service.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return null
        val size = Point()
        @Suppress("DEPRECATION") // The newer way needs Android 11; this one works on all of them.
        display.getRealSize(size)
        return if (size.x > 0 && size.y > 0) PixelSize(size.x, size.y) else null
    }

    /** The magnifier as it is set now, or null when it is off. */
    @Suppress("DEPRECATION") // These read the full-screen magnifier, the only kind this app uses, on every version.
    private fun lens(): Lens? {
        val magnifier = service.magnificationController
        val scale = magnifier.scale
        if (!(scale > 1f + MAGNIFIER_OFF_MARGIN)) return null
        val view = magnifier.magnificationRegion.bounds
        if (view.isEmpty) return null
        return Lens(scale, magnifier.centerX, magnifier.centerY, view.exactCenterX(), view.exactCenterY())
    }

    private fun giveBack(info: AccessibilityNodeInfo) {
        // Android 13 stopped reusing these objects; before that, handing them back saves memory.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            info.recycle()
        }
    }

    /** One accessibility node, seen as a [TreeNode]. [scratch] is shared by a whole search to save objects. */
    private inner class Node(
        private val info: AccessibilityNodeInfo,
        private val lens: Lens?,
        private val scratch: Rect,
    ) : TreeNode {
        override val className: CharSequence? get() = info.className
        override val viewId: String? get() = info.viewIdResourceName
        override val isVisible: Boolean get() = info.isVisibleToUser
        override val childCount: Int get() = info.childCount

        override fun child(index: Int): TreeNode? = info.getChild(index)?.let { Node(it, lens, scratch) }

        override fun bounds(out: IntArray) {
            info.getBoundsInScreen(scratch)
            out[0] = scratch.left
            out[1] = scratch.top
            out[2] = scratch.right
            out[3] = scratch.bottom
            lens?.undo(out)
        }

        override fun release() {
            giveBack(info)
        }
    }

    private companion object {
        const val TAG = "FrameX"
        const val MAX_REMEMBERED = 16

        /** How many more windows of the app are asked for when its front window shows no video. */
        const val MAX_WINDOWS_BEHIND = 3

        /** Below this much zoom the magnifier counts as off. */
        const val MAGNIFIER_OFF_MARGIN = 0.001f
    }
}
