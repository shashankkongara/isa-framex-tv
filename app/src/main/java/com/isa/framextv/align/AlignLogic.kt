package com.isa.framextv.align

import com.isa.framextv.core.align.Corners
import com.isa.framextv.core.align.PicturePlan
import com.isa.framextv.core.align.PlaneMap
import com.isa.framextv.core.align.Pt
import com.isa.framextv.core.align.Reach
import com.isa.framextv.core.align.WallFinder
import com.isa.framextv.core.align.WallPhoto
import kotlin.math.abs

/** A part of the picture that can be moved by hand. [corners] are the corners it takes along; [across] and [down] say which way. */
enum class Handle(val corners: List<Int>, val across: Boolean, val down: Boolean) {
    TOP_LEFT(listOf(0), true, true),
    TOP(listOf(0, 1), false, true),
    TOP_RIGHT(listOf(1), true, true),
    RIGHT(listOf(1, 3), true, false),
    BOTTOM_RIGHT(listOf(3), true, true),
    BOTTOM(listOf(2, 3), false, true),
    BOTTOM_LEFT(listOf(2), true, true),
    LEFT(listOf(0, 2), true, false),
}

/** What the viewer is told, besides the menu. */
enum class AlignNote {
    NONE, PHOTO_GOOD, PHOTO_MOVE_ON, PHOTO_NO_MARKS, PHOTO_NO_LENS, PHOTO_UNREADABLE, PHOTO_WAIT,
    ALIGNED, TOO_CROOKED, PHOTOS_DISAGREE, AT_END,
}

/** The remote's buttons that matter here. */
enum class AlignKey { UP, DOWN, LEFT, RIGHT, OK, BACK }

/**
 * What the alignment screen does, without Android in it: the menu, the moving by hand, the photos
 * and the way back. [moveTo] sends new corners to the projector, which follows at its own pace.
 */
class AlignLogic(private val host: Host) {

    interface Host {
        fun moveTo(corners: Corners)

        /** Save and leave. */
        fun finish()

        /** The photo page for the phone is wanted, or not any more. */
        fun photosWanted(wanted: Boolean)
    }

    enum class Mode { OPENING, MENU, HANDLE, PHOTOS, CLOSING, FAILED }
    enum class Row { AUTO, SIZE, HANDLE, STEP, UNDO, PLAIN, DONE }

    var mode = Mode.OPENING
        private set
    var row = Row.AUTO
        private set
    var handle = Handle.TOP_LEFT
        private set
    var step = 1
        private set
    var note = AlignNote.NONE
        private set
    var photos: List<WallPhoto> = emptyList()
        private set

    /** Where the corners will be once the projector has caught up. */
    var target: Corners = Reach.HOME
        private set

    /** Where the corners are now. */
    var at: Corners? = null
        private set

    /** The picture's size as a part of the largest straight one, or null when that cannot be told. */
    var size: Double? = null
        private set

    val moving get() = at != null && at != target
    val canUndo get() = undo.isNotEmpty()

    private val reach = Reach.HISENSE
    private var plan: PicturePlan? = null
    private val undo = ArrayList<Corners>()

    /** What changed last. Presses of the same kind in a row are undone together. */
    private var lastChange: Any? = null

    /** The projector says where the corners are. */
    fun cornersAre(corners: Corners) {
        val first = at == null
        at = corners
        if (first) {
            target = corners
            byHand()
            mode = Mode.MENU
        }
    }

    fun failed() {
        if (mode == Mode.PHOTOS) host.photosWanted(false)
        mode = Mode.FAILED
    }

    fun key(key: AlignKey) {
        when (mode) {
            Mode.MENU -> menu(key)
            Mode.HANDLE -> handleKey(key)
            Mode.PHOTOS -> if (key == AlignKey.BACK) endPhotos()
            Mode.OPENING, Mode.CLOSING, Mode.FAILED -> Unit
        }
    }

    private fun menu(key: AlignKey) {
        note = AlignNote.NONE
        val rows = Row.values()
        when (key) {
            AlignKey.UP -> row = rows[(row.ordinal + rows.size - 1) % rows.size]
            AlignKey.DOWN -> row = rows[(row.ordinal + 1) % rows.size]
            AlignKey.LEFT, AlignKey.RIGHT -> {
                val by = if (key == AlignKey.RIGHT) 1 else -1
                when (row) {
                    Row.SIZE -> resize(by * SIZE_STEP)
                    Row.HANDLE -> handle = Handle.values().let { it[(handle.ordinal + it.size + by) % it.size] }
                    Row.STEP -> step = STEPS[(STEPS.indexOf(step) + by).coerceIn(STEPS.indices)]
                    else -> Unit
                }
            }
            AlignKey.OK -> when (row) {
                Row.AUTO -> {
                    photos = emptyList()
                    mode = Mode.PHOTOS
                    host.photosWanted(true)
                }
                Row.HANDLE -> mode = Mode.HANDLE
                Row.UNDO -> undo.removeLastOrNull()?.let { change(it, null) }
                Row.PLAIN -> change(Reach.HOME, Row.PLAIN)
                Row.DONE -> finish()
                Row.SIZE, Row.STEP -> Unit
            }
            AlignKey.BACK -> finish()
        }
    }

    private fun finish() {
        mode = Mode.CLOSING
        host.finish()
    }

    private fun handleKey(key: AlignKey) {
        note = AlignNote.NONE
        val (dx, dy) = when (key) {
            AlignKey.LEFT -> -step to 0
            AlignKey.RIGHT -> step to 0
            AlignKey.UP -> 0 to -step
            AlignKey.DOWN -> 0 to step
            AlignKey.OK, AlignKey.BACK -> {
                mode = Mode.MENU
                return
            }
        }
        if (dx != 0 && !handle.across || dy != 0 && !handle.down) return
        val next = reach.within(target.edit { i, p -> if (i in handle.corners) Pt(p.x + dx, p.y + dy) else p })
        if (next == target) note = AlignNote.AT_END else change(next, handle)
    }

    private fun resize(by: Double) {
        val now = size ?: return
        val p = plan ?: return
        val next = (Math.round((now + by) / SIZE_STEP) * SIZE_STEP).coerceIn(p.smallest ?: return, 1.0)
        val corners = p.corners(next)
        if (corners == null || abs(next - now) < 1e-9) {
            note = AlignNote.AT_END
            return
        }
        keep(Row.SIZE)
        // The plan stays as it is, so that going up and down again ends at the same picture.
        size = next
        send(corners)
    }

    /** Moves to [corners], from which the sizes then follow. [kind] null means that this is itself an undo. */
    private fun change(corners: Corners, kind: Any?) {
        if (corners == target) return
        if (kind != null) keep(kind) else lastChange = null
        send(corners)
        byHand()
    }

    private fun keep(kind: Any) {
        if (kind != lastChange) undo.add(target)
        lastChange = kind
    }

    private fun send(corners: Corners) {
        target = reach.within(corners).whole()
        host.moveTo(target)
    }

    private fun byHand() {
        val found = PicturePlan.fromHand(target, reach)
        plan = found?.first
        size = found?.second
    }

    private fun endPhotos() {
        mode = Mode.MENU
        host.photosWanted(false)
    }

    /** A photo has come from the phone. Returns what to tell there. */
    fun photo(result: PhotoReader.Result): AlignNote {
        if (mode != Mode.PHOTOS) return AlignNote.PHOTO_WAIT
        note = when {
            // While a corner moves, the pattern does not stand still.
            moving -> AlignNote.PHOTO_WAIT
            result is PhotoReader.Result.Unreadable -> AlignNote.PHOTO_UNREADABLE
            result is PhotoReader.Result.NoLens -> AlignNote.PHOTO_NO_LENS
            result is PhotoReader.Result.NoMarks -> AlignNote.PHOTO_NO_MARKS
            result is PhotoReader.Result.Ok -> {
                photos = photos + result.photo
                if (photos.size < NEEDED) AlignNote.PHOTO_GOOD else solve()
            }
            else -> AlignNote.PHOTO_UNREADABLE
        }
        return note
    }

    private fun solve(): AlignNote = when (val result = WallFinder.find(photos)) {
        is WallFinder.Result.Found -> align(result.wall)
        WallFinder.Result.Unclear -> if (photos.size < MOST) AlignNote.PHOTO_MOVE_ON else startOver()
        WallFinder.Result.Failed -> startOver()
    }

    private fun startOver(): AlignNote {
        photos = emptyList()
        return AlignNote.PHOTOS_DISAGREE
    }

    private fun align(seen: PlaneMap): AlignNote {
        val fresh = PicturePlan.behind(seen, target)?.let { PicturePlan(it, reach) }
        val least = fresh?.smallest
        val start = least?.let { maxOf(it, FIRST_SIZE) }
        val corners = start?.let { fresh.corners(it) }
        endPhotos()
        if (corners == null) return AlignNote.TOO_CROOKED
        keep(Row.AUTO)
        plan = fresh
        size = start
        row = Row.SIZE
        send(corners)
        return AlignNote.ALIGNED
    }

    companion object {
        /** How many photos are needed at least, and how many are taken before starting over. */
        const val NEEDED = 3
        const val MOST = 6

        /** The size after Auto: a little under the largest, so that there is room both ways. */
        const val FIRST_SIZE = 0.95
        const val SIZE_STEP = 0.01
        val STEPS = listOf(1, 5, 20)
    }
}
