package com.isa.framextv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceListTest {
    private val ours = "com.isa.framextv/com.isa.framextv.service.FrameXService"
    private val oursShort = "com.isa.framextv/.service.FrameXService"
    private val talkBack = "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService"
    private val other = "com.example.reader/.ReaderService"

    @Test
    fun addsToAnEmptyOrMissingList() {
        assertEquals(ours, ServiceList.with(null, ours))
        assertEquals(ours, ServiceList.with("", ours))
        assertEquals(ours, ServiceList.with("  ", ours))
    }

    @Test
    fun keepsWhatIsThereAndAddsAtTheEnd() {
        assertEquals("$talkBack:$ours", ServiceList.with(talkBack, ours))
        assertEquals("$talkBack:$other:$ours", ServiceList.with("$talkBack:$other", ours))
    }

    @Test
    fun neverListsItTwice() {
        val already = "$talkBack:$ours"
        assertEquals(already, ServiceList.with(already, ours))
        assertEquals(ours, ServiceList.with(ours, ours))
        assertEquals(already, ServiceList.with(ServiceList.with(talkBack, ours), ours))
    }

    @Test
    fun shortAndFullSpellingsAreTheSameService() {
        val listedShort = "$oursShort:$talkBack"
        assertTrue(ServiceList.contains(listedShort, ours))
        assertTrue(ServiceList.contains(ours, oursShort))
        // Already there in the short spelling: nothing is added and the text is left as it was.
        assertEquals(listedShort, ServiceList.with(listedShort, ours))
        assertEquals(talkBack, ServiceList.without(listedShort, ours))
    }

    @Test
    fun otherAppsNamesAreNotRewritten() {
        // The short spelling of somebody else's service stays short.
        assertEquals("$other:$ours", ServiceList.with(other, ours))
        assertEquals(other, ServiceList.without("$other:$ours", ours))
    }

    @Test
    fun emptyPiecesAndSpacesAreDroppedWhenTheListIsRewritten() {
        assertEquals("$talkBack:$ours", ServiceList.with(":$talkBack::", ours))
        assertEquals("$talkBack:$other:$ours", ServiceList.with(" $talkBack : $other ", ours))
        assertEquals(listOf(talkBack, other), ServiceList.names(":$talkBack: :$other:"))
    }

    @Test
    fun contains() {
        assertFalse(ServiceList.contains(null, ours))
        assertFalse(ServiceList.contains("", ours))
        assertFalse(ServiceList.contains(talkBack, ours))
        assertTrue(ServiceList.contains("$talkBack:$ours", ours))
        // A name that merely starts the same is another service.
        assertFalse(ServiceList.contains(ours + "Two", ours))
        assertFalse(ServiceList.contains("com.isa.framextv/com.isa.framextv.service.Other", ours))
    }

    @Test
    fun without() {
        assertEquals("", ServiceList.without(null, ours))
        assertEquals("", ServiceList.without(ours, ours))
        assertEquals(talkBack, ServiceList.without("$ours:$talkBack", ours))
        assertEquals("$talkBack:$other", ServiceList.without("$talkBack:$ours:$other", ours))
        // Listed twice by mistake, in both spellings: both go.
        assertEquals(talkBack, ServiceList.without("$ours:$talkBack:$oursShort", ours))
        assertEquals(talkBack, ServiceList.without(talkBack, ours))
    }

    @Test
    fun takingOutAndPuttingBackEndsWithItListedOnce() {
        val start = "$talkBack:$oursShort:$other"
        val out = ServiceList.without(start, ours)
        assertFalse(ServiceList.contains(out, ours))
        val back = ServiceList.with(out, ours)
        assertEquals("$talkBack:$other:$ours", back)
        assertEquals(1, ServiceList.names(back).count { ServiceList.full(it) == ours })
    }

    @Test
    fun fullSpelling() {
        assertEquals(ours, ServiceList.full(oursShort))
        assertEquals(ours, ServiceList.full(ours))
        assertEquals(ours, ServiceList.full("  $oursShort "))
        assertEquals("nonsense", ServiceList.full("nonsense"))
        assertEquals("pkg/", ServiceList.full("pkg/"))
        assertEquals("/.Cls", ServiceList.full("/.Cls"))
        assertEquals("pkg/Cls", ServiceList.full("pkg/Cls"))
    }
}
