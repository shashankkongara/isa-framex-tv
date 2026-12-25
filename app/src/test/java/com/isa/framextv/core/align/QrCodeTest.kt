package com.isa.framextv.core.align

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QrCodeTest {
    @Test
    fun aTextThatIsTooLongIsRefused() {
        assertNotNull(QrCode.of("x".repeat(QrCode.MAX_BYTES)))
        assertNull(QrCode.of("x".repeat(QrCode.MAX_BYTES + 1)))
    }

    /** This code was read back by Apple's QR reader when the test was written; any change to it needs that check again. */
    @Test
    fun theCodeIsTheOneThatWasReadBack() {
        val code = QrCode.of("http://192.168.1.50:47620/k7q2m9")!!
        val rows = (0 until code.size).joinToString("\n") { y -> (0 until code.size).joinToString("") { x -> if (code.dark(x, y)) "#" else "." } }
        assertEquals(CHECKED, rows.hashCode())
    }

    private companion object {
        const val CHECKED = 1871508791
    }
}
