package com.isa.framextv.service

import com.isa.framextv.core.ZoomChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShapeMemoryTest {

    private val kept = HashMap<String, String>()
    private val netflix = "com.netflix.ninja"
    private val prime = "com.amazon.amazonvideo.livingroom"
    private val memory = newMemory()

    /** The same store read again, as after a restart. */
    private fun newMemory() = ShapeMemory(read = { kept[it] }, write = { name, value -> kept[name] = value })

    private fun ShapeMemory.chose(pkg: String?, aspect: Float) = chose(pkg, ZoomChoice.Aspect(aspect), FRAME)

    @Test
    fun withNothingPickedItIsTheShapeOfMostCinemaFilms() {
        assertEquals(ZoomChoice.Aspect(2.39f), memory.shapeFor(netflix))
        assertEquals(ZoomChoice.Aspect(2.39f), memory.shapeFor(null))
    }

    @Test
    fun eachAppKeepsItsOwnShapeAcrossRestarts() {
        memory.chose(netflix, 2.0f)
        memory.settle()
        memory.chose(prime, 1.85f)
        memory.settle()
        val later = newMemory()
        assertEquals(ZoomChoice.Aspect(2.0f), later.shapeFor(netflix))
        assertEquals(ZoomChoice.Aspect(1.85f), later.shapeFor(prime))
        assertEquals(ZoomChoice.Aspect(2.39f), later.shapeFor("com.disney.disneyplus"))
    }

    @Test
    fun onlyTheShapeTheViewerStopsAtCounts() {
        memory.chose(netflix, 2.39f)
        memory.chose(netflix, 2.0f)
        memory.chose(netflix, 1.85f)
        assertTrue(kept.isEmpty())
        memory.settle()
        assertEquals(1, kept.size)
        assertEquals(ZoomChoice.Aspect(1.85f), memory.shapeFor(netflix))
    }

    @Test
    fun switchingOffOrToAutomaticKeepsTheShapeFromBefore() {
        memory.chose(netflix, 2.0f)
        memory.settle()
        for (end in listOf(ZoomChoice.Off, ZoomChoice.Auto)) {
            // The way there leads past other shapes.
            memory.chose(netflix, 2.76f)
            memory.chose(netflix, end, FRAME)
            memory.settle()
            assertEquals(ZoomChoice.Aspect(2.0f), memory.shapeFor(netflix))
        }
    }

    @Test
    fun aShapeThatZoomsNothingIsNotKept() {
        memory.chose(netflix, 2.0f)
        memory.settle()
        memory.chose(netflix, 16f / 9f)
        memory.settle()
        assertEquals(ZoomChoice.Aspect(2.0f), memory.shapeFor(netflix))
        assertFalse(ShapeMemory.zooms(ZoomChoice.Aspect(1.78f), FRAME))
        assertTrue(ShapeMemory.zooms(ZoomChoice.Aspect(1.85f), FRAME))
        assertTrue(ShapeMemory.zooms(ZoomChoice.Aspect(4f / 3f), FRAME))
    }

    @Test
    fun aPickBelongsToTheAppItWasMadeIn() {
        memory.chose(netflix, 2.0f)
        // The other app came to the front before the pick was kept.
        memory.settle()
        assertEquals(ZoomChoice.Aspect(2.39f), memory.shapeFor(prime))
        // No app, or one whose picks are not worth keeping.
        memory.chose(null, 1.85f)
        memory.settle()
        assertEquals(1, kept.size)
    }

    @Test
    fun nonsenseInTheStoreIsIgnored() {
        for (text in listOf("", "wide", "NaN", "0", "-2", "400")) {
            kept[ShapeMemory.KEY + netflix] = text
            assertEquals(ZoomChoice.Aspect(2.39f), memory.shapeFor(netflix))
        }
    }

    private companion object {
        const val FRAME = 16f / 9f
    }
}
