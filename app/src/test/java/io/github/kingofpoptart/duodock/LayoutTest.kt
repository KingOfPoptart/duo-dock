package io.github.kingofpoptart.duodock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutTest {
    private val top = Source(0, 1920, 1080)
    private val bottom = Source(2, 1280, 960)
    private val both = listOf(top, bottom)

    private fun check(t: Tile, id: Int, x: Float, y: Float, w: Float, h: Float) {
        assertEquals(id, t.source.displayId)
        listOf(x to t.x, y to t.y, w to t.width, h to t.height).forEach { (e, a) -> assertEquals(e, a, 0.6f) }
    }

    @Test fun systemDrawsNothing() = assertTrue(Layout.compute(Profile(), both, 3840, 2160).isEmpty())

    @Test fun topFillsSameShape() =
        check(Layout.compute(Profile(view = View.TOP), both, 3840, 2160).single(), 0, 0f, 0f, 3840f, 2160f)

    @Test fun bottomIsPillarboxed() =
        check(Layout.compute(Profile(view = View.BOTTOM), both, 3840, 2160).single(), 2, 480f, 0f, 2880f, 2160f)

    @Test fun halfWidthSignalIsCorrectedByPanelAspect() {
        val p = Profile(view = View.TOP, panelAspect = 16f / 9)
        check(Layout.compute(p, both, 1920, 2160).single(), 0, 0f, 0f, 1920f, 2160f)
        val b = p.copy(view = View.BOTTOM)
        check(Layout.compute(b, both, 1920, 2160).single(), 2, 240f, 0f, 1440f, 2160f)
    }

    @Test fun twoScreenLayoutsStayInsideAndDoNotOverlap() {
        for (v in listOf(View.SIDE, View.STACK)) for (s in 50..85 step 5) for (swap in listOf(false, true)) {
            val (a, b) = Layout.compute(Profile(view = v, split = s, swap = swap), both, 1920, 1080)
            assertEquals(if (swap) 2 else 0, a.source.displayId)
            for (t in listOf(a, b)) {
                assertTrue(t.x >= -0.1f && t.y >= -0.1f && t.x + t.width <= 1920.1f && t.y + t.height <= 1080.1f)
                assertEquals(t.source.width / t.source.height.toFloat(), t.width / t.height, 0.01f)
            }
            assertTrue(if (v == View.SIDE) a.x + a.width <= b.x + 0.1f else a.y + a.height <= b.y + 0.1f)
        }
    }

    @Test fun pipSitsInTheCorner() {
        val (a, b) = Layout.compute(Profile(view = View.PIP, split = 70), both, 1920, 1080)
        check(a, 0, 0f, 0f, 1920f, 1080f)
        check(b, 2, 1488f, 756f, 432f, 324f)
    }

    @Test fun singleScreenDeviceIgnoresTwoScreenLayouts() =
        check(Layout.compute(Profile(view = View.SIDE), listOf(top), 1920, 1080).single(), 0, 0f, 0f, 1920f, 1080f)

    @Test fun panelsShowTheOtherScreenWhenAsked() {
        val tiles = Layout.panel(Profile(topPanel = Panel.OTHER), 0, both)!!
        check(tiles.single(), 2, 240f, 0f, 1440f, 1080f)
        assertEquals(null, Layout.panel(Profile(), 0, both))
        assertEquals("one screen", null, Layout.panel(Profile(topPanel = Panel.OTHER), 0, listOf(top)))
    }

    @Test fun borrowedSecondScreenGetsItsRealShape() {
        fun show(margin: Float?) = Layout.panel(Profile(), 1, listOf(top, Source.borrowed(9, 1920, 1080, bottom, margin)), bottom)!!.single()
        for (m in listOf(null, 0.125f, 0.4f)) { // centred 4:3 picture, black sides
            val t = show(m)
            check(t, 9, 0f, 0f, 1280f, 960f)
            assertEquals(240, t.source.left); assertEquals(1440, t.source.width)
        }
        val stretched = show(0f)
        check(stretched, 9, 0f, 0f, 1280f, 960f)
        assertEquals(1920, stretched.source.width)
        val gba = show(0.078f) // 3:2 keeps its shape
        assertEquals(1.5f, gba.width / gba.height, .01f)
        assertEquals("already narrow", 0, Source.borrowed(9, 1280, 1024, bottom, null).left)
    }

    @Test fun edgesAreFoundInDarkPictures() {
        assertEquals(null, EdgeWatch.emptySides(96, 54) { _, _ -> false })
        assertEquals(0f, EdgeWatch.emptySides(96, 54) { x, y -> x == 0 && y == 3 || x == 95 })
        assertEquals(0.125f, EdgeWatch.emptySides(96, 54) { x, _ -> x in 12..83 })
    }

    @Test fun configRoundTripsAndSurvivesGarbage() {
        val c = Config(false, keepSecond = false, lidSleep = true, profiles = mapOf("m" to Profile(1, Mode(1920, 1080, 60f), View.PIP, true, 1.5f, true, 70, Audio.HANDHELD, Panel.OTHER, Panel.BLANK)))
        assertEquals(c, Config.parse(c.toJson().toString()))
        assertEquals(Config(), Config.parse("nope"))
        assertEquals(Config(), Config.parse(null))
    }

    @Test fun onlyACompleteBlackScreenshotCountsAsBlack() {
        val black = ByteArray(16 + 8 * 4) { if (it >= 16 && it % 4 == 3) -1 else 0 }
        assertTrue(isBlack(black, 8))
        assertFalse("one bright pixel", isBlack(black.copyOf().also { it[24] = -1 }, 8))
        assertFalse("failed capture", isBlack(ByteArray(0), 8))
        assertFalse("cut off", isBlack(black.copyOf(30), 8))
    }
}
