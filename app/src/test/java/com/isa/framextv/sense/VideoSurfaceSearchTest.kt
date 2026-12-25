package com.isa.framextv.sense

import com.isa.framextv.core.PictureRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSurfaceSearchTest {

    private val full = ScreenBox(0, 0, 1920, 1080)
    private val letterbox = ScreenBox(0, 138, 1920, 942)

    /** Every node the search was given, to check that each one is given back exactly once. */
    private val handedOut = ArrayList<FakeNode>()

    private inner class FakeNode(
        override val className: CharSequence? = "android.view.View",
        override val viewId: String? = null,
        private val box: ScreenBox = full,
        override val isVisible: Boolean = true,
        private val children: List<FakeNode?> = emptyList(),
    ) : TreeNode {
        var released = 0

        override val childCount: Int get() = children.size

        override fun child(index: Int): TreeNode? = children[index]?.also { handedOut.add(it) }

        override fun bounds(out: IntArray) {
            out[0] = box.left
            out[1] = box.top
            out[2] = box.right
            out[3] = box.bottom
        }

        override fun release() {
            released++
        }
    }

    private fun group(vararg children: FakeNode?, id: String? = null, box: ScreenBox = full, visible: Boolean = true) =
        FakeNode("android.widget.FrameLayout", id, box, visible, children.toList())

    private fun surface(box: ScreenBox = full, visible: Boolean = true) =
        FakeNode("android.view.SurfaceView", null, box, visible)

    /** A clock that stands still: time never runs out. */
    private fun search(clock: () -> Long = { 0L }) = VideoSurfaceSearch(1920, 1080, clock)

    private fun find(root: FakeNode, search: VideoSurfaceSearch = search()): ScreenBox? {
        handedOut.add(root)
        return search.find(root)
    }

    private fun assertAllGivenBackOnce() {
        assertTrue(handedOut.isNotEmpty())
        for (node in handedOut) assertEquals(1, node.released)
    }

    @Test
    fun findsASurfaceViewByItsKind() {
        assertEquals(letterbox, find(group(group(), group(surface(letterbox)))))
        assertAllGivenBackOnce()
    }

    @Test
    fun findsAViewByItsId() {
        val frame = FakeNode("android.widget.FrameLayout", "com.app:id/exo_content_frame", letterbox)
        assertEquals(letterbox, find(group(frame)))
    }

    @Test
    fun findsNothingAmongOrdinaryViews() {
        val root = group(group(FakeNode("android.widget.ImageView")), FakeNode("android.widget.TextView"))
        assertNull(find(root))
        assertAllGivenBackOnce()
    }

    @Test
    fun passesOverWhatCannotBeSeen() {
        assertNull(find(group(surface(visible = false))))
        assertEquals(2, handedOut.size)
        // Nothing under a hidden view is even asked for: only the root and the hidden view are.
        val hidden = group(surface(), visible = false)
        assertNull(find(group(hidden)))
        assertEquals(4, handedOut.size)
        assertAllGivenBackOnce()
    }

    @Test
    fun passesOverSurfacesSmallerThanAQuarterOfTheScreen() {
        val preview = ScreenBox(1200, 100, 1840, 460)
        assertNull(find(group(surface(preview))))
        // Exactly a quarter is enough.
        val quarter = ScreenBox(0, 0, 960, 540)
        assertEquals(quarter, find(group(surface(quarter))))
        assertNull(find(group(surface(ScreenBox(0, 0, 960, 539)))))
    }

    @Test
    fun takesTheLargestOfSeveralSurfaces() {
        val inset = ScreenBox(960, 0, 1920, 1080)
        assertEquals(letterbox, find(group(surface(inset), surface(letterbox))))
        assertEquals(letterbox, find(group(surface(letterbox), surface(inset))))
    }

    @Test
    fun prefersThePictureToTheFrameAroundIt() {
        val content = group(surface(letterbox), id = "com.app:id/exo_content_frame", box = letterbox)
        val player = group(content, group(), id = "com.app:id/player_view")
        assertEquals(letterbox, find(group(player)))
        assertAllGivenBackOnce()
    }

    @Test
    fun keepsTheFrameWhenThePictureInsideDoesNotCount() {
        val tiny = surface(ScreenBox(0, 0, 320, 180))
        val player = group(tiny, id = "com.app:id/player_view", box = letterbox)
        assertEquals(letterbox, find(group(player)))
    }

    @Test
    fun cutsASurfaceOffAtTheScreenEdges() {
        val wide = ScreenBox(-240, 0, 2160, 1080)
        assertEquals(full, find(group(surface(wide))))
        // What is left on screen is what must be a quarter of it.
        assertNull(find(group(surface(ScreenBox(1500, 0, 3420, 1080)))))
        assertNull(find(group(surface(ScreenBox(1920, 0, 3840, 1080)))))
    }

    @Test
    fun looksAtNoMoreThanFourHundredNodes() {
        val many = (0 until 1000).map { index -> if (index == 700) surface(letterbox) else group() }
        assertNull(find(FakeNode(children = many)))
        assertEquals(VideoSurfaceSearch.MAX_NODES, handedOut.size)
        assertAllGivenBackOnce()
    }

    @Test
    fun stillFindsASurfaceWithinTheFirstFourHundred() {
        val many = (0 until 1000).map { index -> if (index == 300) surface(letterbox) else group() }
        assertEquals(letterbox, find(FakeNode(children = many)))
        assertAllGivenBackOnce()
    }

    @Test
    fun doesNotTrustAFrameItCouldNotLookInside() {
        // The player's frame is found, but its children come after the four hundredth node.
        val player = group(surface(letterbox), id = "com.app:id/player_view")
        val many = (0 until 500).map { index -> if (index == 10) player else group() }
        assertNull(find(FakeNode(children = many)))
        assertAllGivenBackOnce()
    }

    @Test
    fun stopsFortyLevelsDown() {
        fun chain(levels: Int, last: FakeNode): FakeNode = if (levels == 0) last else group(chain(levels - 1, last))

        assertEquals(letterbox, find(chain(VideoSurfaceSearch.MAX_DEPTH, surface(letterbox))))
        assertNull(find(chain(VideoSurfaceSearch.MAX_DEPTH + 1, surface(letterbox))))
        assertAllGivenBackOnce()
    }

    @Test
    fun skipsAChildTheAppDoesNotHandOut() {
        assertEquals(letterbox, find(group(null, surface(letterbox), null)))
        assertAllGivenBackOnce()
    }

    @Test
    fun givesUpWhenTheTimeRunsOut() {
        var now = 0L
        // Every look at the clock takes a millisecond: time runs out long before the tree does.
        val search = search { now++ }
        val many = (0 until 200).map { group() }
        assertNull(find(FakeNode(children = listOf(surface(letterbox)) + many), search))
        assertTrue(search.outOfTime)
        assertAllGivenBackOnce()
    }

    @Test
    fun findsNothingMoreOnceTheTimeHasRunOut() {
        var now = 0L
        val search = search { now }
        assertEquals(letterbox, find(group(surface(letterbox)), search))
        assertFalse(search.outOfTime)
        now = VideoSurfaceSearch.MAX_MILLIS + 1
        assertNull(find(group(surface(letterbox)), search))
        assertTrue(search.outOfTime)
        assertAllGivenBackOnce()
    }

    @Test
    fun theWholeTimeIsStillInTime() {
        var now = 100L
        val search = search { now }
        now = 100L + VideoSurfaceSearch.MAX_MILLIS
        assertEquals(letterbox, find(group(surface(letterbox)), search))
    }

    @Test
    fun knowsVideoViewsByTheirKind() {
        assertTrue(VideoSurfaceSearch.isVideoClass("android.view.SurfaceView"))
        assertTrue(VideoSurfaceSearch.isVideoClass("android.opengl.GLSurfaceView"))
        assertTrue(VideoSurfaceSearch.isVideoClass("android.view.TextureView"))
        assertTrue(VideoSurfaceSearch.isVideoClass("android.widget.VideoView"))
        assertTrue(VideoSurfaceSearch.isVideoClass("androidx.media3.ui.PlayerView"))
        assertFalse(VideoSurfaceSearch.isVideoClass("android.view.View"))
        assertFalse(VideoSurfaceSearch.isVideoClass("android.widget.FrameLayout"))
        assertFalse(VideoSurfaceSearch.isVideoClass("android.widget.ImageView"))
        assertFalse(VideoSurfaceSearch.isVideoClass(null))
    }

    @Test
    fun knowsVideoViewsByTheirId() {
        val ids = listOf(
            "exo_content_frame", "exo_video_surface", "video_surface", "surface_view", "player_view", "video_view",
            "texture_view",
        )
        for (id in ids) assertTrue(id, VideoSurfaceSearch.isVideoId("com.app:id/$id"))
        assertTrue(VideoSurfaceSearch.isVideoId("com.app:id/playerView"))
        assertTrue(VideoSurfaceSearch.isVideoId("com.app:id/main_video_surface"))
        assertTrue(VideoSurfaceSearch.isVideoId("player_view"))
        assertFalse(VideoSurfaceSearch.isVideoId("com.app:id/player_view_controls"))
        assertFalse(VideoSurfaceSearch.isVideoId("com.app:id/preview"))
        assertFalse(VideoSurfaceSearch.isVideoId("com.app:id/title"))
        // The id must say it, not the package in front of it.
        assertFalse(VideoSurfaceSearch.isVideoId("com.video_view:id/title"))
        assertFalse(VideoSurfaceSearch.isVideoId(null))
    }

    @Test
    fun givesTheBoxAsFractionsOfTheScreen() {
        val picture = VideoSurfaceSearch.toPicture(letterbox, 1920, 1080)
        assertEquals(0f, picture.left, 0f)
        assertEquals(138f / 1080f, picture.top, 0.00001f)
        assertEquals(1f, picture.right, 0f)
        assertEquals(942f / 1080f, picture.bottom, 0.00001f)
    }

    @Test
    fun callsAlmostTheWholeScreenFull() {
        assertEquals(PictureRect.FULL, VideoSurfaceSearch.toPicture(full, 1920, 1080))
        assertEquals(PictureRect.FULL, VideoSurfaceSearch.toPicture(ScreenBox(0, 10, 1920, 1070), 1920, 1080))
        assertFalse(VideoSurfaceSearch.toPicture(ScreenBox(0, 20, 1920, 1060), 1920, 1080).isFull())
    }

    @Test
    fun undoesTheMagnifierAroundTheMiddle() {
        // Twice as big around the middle of the screen: the screen shows the middle half.
        val lens = Lens(scale = 2f, centerX = 960f, centerY = 540f, viewCenterX = 960f, viewCenterY = 540f)
        val edges = intArrayOf(-960, -264, 2880, 1344)
        lens.undo(edges)
        assertEquals(listOf(0, 138, 1920, 942), edges.toList())
    }

    @Test
    fun undoesTheMagnifierAroundAnotherPoint() {
        // The point (480, 270) of the screen is shown in the middle, 1.5 times as big.
        val lens = Lens(scale = 1.5f, centerX = 480f, centerY = 270f, viewCenterX = 960f, viewCenterY = 540f)
        val edges = intArrayOf(240, 135, 3120, 1755)
        lens.undo(edges)
        assertEquals(listOf(0, 0, 1920, 1080), edges.toList())
    }
}
