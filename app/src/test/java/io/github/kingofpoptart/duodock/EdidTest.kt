package io.github.kingofpoptart.duodock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdidTest {
    @Test fun readsARealMonitor() {
        val e = Edid.parse(RealEdids.desk4k)!!
        assertEquals("TST", e.maker)
        assertEquals("DEMO4K", e.name)
        assertTrue(Mode(3840, 2160, 60f).sameAs(e.preferred))
        assertEquals(16f / 9, e.aspect, 0.01f)
        assertTrue(e.modes.any(Mode(1920, 1080, 60f)::sameAs))
        // Offered next to 4K, probably for picture-by-picture. The Duo picks this one by itself.
        assertTrue(e.modes.any(Mode(1920, 2160, 60f)::sameAs))
    }

    @Test fun readsVideoCodes() {
        val e = Edid.parse(edid(3840, 2160, 60, 121, 68, listOf(97, 118, 16, 31, 63)))!!
        for (m in listOf(Mode(3840, 2160, 120f), Mode(1920, 1080, 50f), Mode(1920, 1080, 120f))) assertTrue("$m", e.modes.any(m::sameAs))
    }

    @Test fun nonsenseSizeFallsBackToTheSignalShape() {
        assertEquals(16f / 9, Edid.parse(edid(1920, 1080, 60, 0, 0))!!.aspect, 0.01f) // projector
        assertEquals(16f / 9, Edid.parse(edid(1920, 1080, 60, 160, 1))!!.aspect, 0.01f)
    }

    @Test fun rejectsDamagedData() {
        val good = edid(1920, 1080, 60, 52, 29)
        assertNotNull(Edid.parse(good))
        assertNull(Edid.parse(ByteArray(0)))
        assertNull(Edid.parse(good.copyOf(64)))
        assertNull(Edid.parse(good.clone().also { it[60] = (it[60] + 1).toByte() }))
        // A cut-off or damaged extension must not lose the base block.
        assertNotNull(Edid.parse(good.copyOf(128)))
        assertNotNull(Edid.parse(good.clone().also { it[140] = 77 }))
    }
}
