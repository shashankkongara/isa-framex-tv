package com.isa.framextv.service

import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.engine.EngineConductor
import com.isa.framextv.engine.EngineId
import com.isa.framextv.engine.FakeScheduler
import com.isa.framextv.engine.HelperPort
import com.isa.framextv.engine.ZoomEngine
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * What the engines are really sent when the method changes from the video chip to another one, or
 * when the link to the helper breaks: [MethodRule] and the real [EngineConductor] together, called
 * in the order the controller calls them.
 */
class MethodChangeTest {
    private val log = ArrayList<String>()
    private val zoom = ZoomSpec(1.34f, 1.34f)

    private val port = object : HelperPort {
        override var isConnected = true
        override var mayHoldZoom = false
        override fun connect() = Unit
    }

    /** Accepts everything at once. Ready while the helper is linked; there is no magnifier here. */
    private inner class FakeEngine(override val id: EngineId) : ZoomEngine {
        override val isReady get() = id != EngineId.MAGNIFY && port.isConnected
        override val canStretch = true
        override val screenshotsStayWhole = false
        override var current = ZoomSpec.IDENTITY

        override fun apply(zoom: ZoomSpec, durationMs: Long, onDone: ((String?) -> Unit)?) {
            log.add("${id.key} ${if (zoom.isIdentity) "off" else "zoom"} in $durationMs")
            current = zoom
            port.mayHoldZoom = !zoom.isIdentity
            onDone?.invoke(null)
        }

        override fun keepAlive() = Unit

        override fun release() {
            current = ZoomSpec.IDENTITY
            log.add("${id.key} release")
        }
    }

    private val fakes = EngineId.values().associateWith { FakeEngine(it) }
    private val engines = EngineConductor(
        engine = fakes::getValue, helper = port, clock = FakeScheduler(), words = { it.name }, onChange = {},
    )

    /** The controller's step from one method to the next. */
    private fun decide(sideband: Boolean) {
        val preferred = MethodRule.prefer(
            chosen = "auto", now = engines.preferred, sideband = sideband,
            videoReady = MethodRule.isChipThere(fakes.getValue(EngineId.VIDEO).isReady, port.isConnected, "display=1 video=1"),
            onChip = false, fillsScreen = true, followsPixels = null, cropWhole = false, oversizeWhole = null,
        )
        if (engines.preferred == preferred) return
        if (MethodRule.isOffFirst(engines.active?.id, preferred) && !engines.wanted.isIdentity) {
            engines.apply(ZoomSpec.IDENTITY, 0L)
        }
        engines.preferred = preferred
    }

    @Before
    fun aFilmIsEnlargedByTheChip() {
        engines.start()
        decide(sideband = true)
        engines.apply(zoom, 300)
        assertEquals("video zoom in 300", log.last())
        log.clear()
    }

    @Test
    fun leavingTheFilmNeverEnlargesTheNextScreen() {
        decide(sideband = false)
        engines.apply(ZoomSpec.IDENTITY, 300)
        assertEquals(listOf("video off in 0"), log)
    }

    @Test
    fun aZoomStillWantedAfterwardsGoesToTheNewMethod() {
        decide(sideband = false)
        engines.apply(zoom, 300)
        assertEquals(listOf("video off in 0", "crop zoom in 300"), log)
    }

    @Test
    fun aHelperThatComesBackIsAskedForTheFilmAlone() {
        port.isConnected = false
        engines.onHelperLink(false)
        decide(sideband = true)
        port.isConnected = true
        engines.onHelperLink(true)
        decide(sideband = true)
        assertEquals(listOf("video zoom in 300"), log)
    }
}
