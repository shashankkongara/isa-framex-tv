package com.isa.framextv.helper

import com.isa.framextv.core.PictureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class KindSwitchTest {
    private val usual = HdrGate.State(emptySet(), ignored = true)
    private var state = usual
    private var takes = true

    /** What the apps were told is left out, one entry per change they could notice. */
    private val seen = ArrayList<Set<Int>>()
    private val gate = object : HdrGate {
        override fun read() = state
        override fun setTypes(types: Set<Int>) = change(state.copy(types = types))
        override fun setIgnored(ignored: Boolean) = change(state.copy(ignored = ignored))
    }
    private var text: String? = null
    private var noteWorks = true
    private val note = object : Note {
        override fun read() = text
        override fun write(text: String): Boolean {
            if (noteWorks) this@KindSwitchTest.text = text
            return noteWorks
        }
        override fun clear() { text = null }
    }
    private val switch = KindSwitch(gate, note)

    private fun hidden(s: HdrGate.State) = if (s.ignored) emptySet() else s.types

    private fun change(next: HdrGate.State) {
        if (!takes) return
        if (hidden(next) != hidden(state)) seen += hidden(next)
        state = next
    }

    @Test
    fun hidesAndPutsBackWithOneChangeEach() {
        assertEquals(PictureKind.DOLBY_VISION, switch.now())
        switch.turnTo(PictureKind.HDR10)
        assertEquals(HdrGate.State(setOf(1), false), state)
        assertEquals(PictureKind.HDR10, switch.now())
        switch.turnTo(PictureKind.SDR)
        assertEquals(PictureKind.SDR, switch.now())
        switch.turnTo(PictureKind.DOLBY_VISION)
        assertEquals(usual, state)
        assertNull(text)
        assertEquals(listOf(setOf(1), setOf(1, 2, 3, 4), emptySet()), seen)
    }

    @Test
    fun aSettingOfTheViewersOwnComesBackAsItWas() {
        val own = HdrGate.State(setOf(3), ignored = false)
        state = own
        switch.turnTo(PictureKind.DOLBY_VISION)
        assertEquals("not this app's work, so left alone", own, state)
        switch.turnTo(PictureKind.SDR)
        // The next helper finds the note.
        KindSwitch(gate, note).turnTo(PictureKind.DOLBY_VISION)
        assertEquals(own, state)
    }

    @Test
    fun somebodyElsesChangeIsNoticed() {
        switch.turnTo(PictureKind.HDR10)
        state = HdrGate.State(setOf(2), false)
        assertNull(switch.now())
    }

    @Test
    fun withoutAWayBackNothingIsChanged() {
        noteWorks = false
        assertThrows(IllegalStateException::class.java) { switch.turnTo(PictureKind.HDR10) }
        assertEquals(usual, state)
    }

    @Test
    fun aSystemThatDoesNotTakeItIsReported() {
        takes = false
        assertThrows(IllegalStateException::class.java) { switch.turnTo(PictureKind.HDR10) }
        assertEquals(usual, state)
    }

    @Test
    fun aBrokenNoteMeansTheUsualState() {
        state = HdrGate.State(setOf(1), false)
        text = "what?"
        switch.turnTo(PictureKind.DOLBY_VISION)
        assertEquals(usual, state)
    }

    @Test
    fun theNoteKeepsEveryState() {
        for (s in listOf(usual, HdrGate.State(setOf(4, 1), false), HdrGate.State(setOf(2), true))) {
            assertEquals(s, KindSwitch.read(KindSwitch.write(s)))
        }
        for (bad in listOf("", "ignored", "x:1", "counts:a")) assertNull(KindSwitch.read(bad))
    }
}
