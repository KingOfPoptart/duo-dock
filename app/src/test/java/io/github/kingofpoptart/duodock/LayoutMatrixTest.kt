package io.github.kingofpoptart.duodock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every monitor layout with every combination of the Duo's own screens, while a game runs. */
class LayoutMatrixTest {
    private enum class Game {
        /** A 3DS game: the touch screen is a window on the monitor. */
        ON_MONITOR,
        /** A DS game: the touch screen is a window on the Duo's bottom display. */
        ON_BOTTOM,
        /** One screen only, such as SNES. The home screen stays on the bottom display and takes the buttons when touched. */
        SINGLE,
    }

    private class Case(val d: FakeDuo, val e: Engine, val p: Profile, val game: Game, val name: String) {
        val touchScreen get() = if (game == Game.ON_MONITOR) d.out.id else 2
        /** With both screens as usual, touching the game gives it the buttons back. */
        val keepsButtons get() = game != Game.SINGLE || p.topPanel != Panel.OWN || p.bottomPanel != Panel.OWN
        fun shown(panel: Int): Int? = when (if (panel == 0) p.topPanel else p.bottomPanel) {
            Panel.BLANK -> null
            Panel.OWN -> if (panel == 0) 0 else touchScreen
            Panel.OTHER -> if (panel == 0) touchScreen else 0
        }
    }

    private val monitor = FakeMonitor("tv", edid(1920, 1080, 60, 88, 50), listOf(Mode(1920, 1080, 60f)))

    private fun forAll(check: Case.() -> Unit) {
        var n = 0
        for (game in Game.entries) for (view in View.entries) for (swap in listOf(false, true))
            for (top in Panel.entries) for (bottom in Panel.entries) {
                val p = Profile(view = view, swap = swap, topPanel = top, bottomPanel = bottom)
                val d = FakeDuo()
                val e = Engine(d)
                d.gameOnMonitor = game == Game.ON_MONITOR
                d.gameOnBottom = game == Game.ON_BOTTOM
                d.plug(monitor); e.run(d, 3000)
                e.change("tv", p); e.run(d, 7000)
                Case(d, e, p, game, "$game $view swap=$swap top=$top bottom=$bottom").check()
                assertTrue("${d.errors}", d.errors.isEmpty())
                n++
            }
        assertEquals(3 * 6 * 2 * 9, n)
    }

    @Test fun everyLayoutShowsTheRightScreensAndStays() = forAll {
        val both = if (p.swap) listOf(touchScreen, 0) else listOf(0, touchScreen)
        val want = when (p.view) {
            // Android's own mirroring would show the game's touch screen, so Duo Dock draws the top screen then.
            View.SYSTEM -> if (game == Game.ON_MONITOR) listOf(0) else emptyList()
            View.TOP -> listOf(0)
            View.BOTTOM -> listOf(touchScreen)
            else -> both
        }
        repeat(8) {
            e.run(d, 700)
            assertEquals("$name, monitor", want, d.drawn.map { it.source.displayId })
            for (panel in listOf(0, 2)) {
                val tiles = d.panels[panel]
                val shows = if (tiles == null) panel else tiles.singleOrNull()?.source?.displayId
                assertEquals("$name, panel $panel", shown(panel), shows)
            }
        }
    }

    @Test fun touchReachesWhatIsShownAndTheGameKeepsTheButtons() = forAll {
        for (panel in listOf(0, 2)) {
            val (w, h) = if (panel == 0) 1920f to 1080f else 1280f to 960f
            for (i in 0..20) for (j in 0..20) {
                val x = (w - 1) * i / 20
                val y = (h - 1) * j / 20
                val hit = d.touch(panel, x, y)
                val at = "$name, panel $panel at $x, $y"
                if (hit != null) assertEquals(at, shown(panel), hit.display)
                if (game == Game.SINGLE) e.run(d, 700)
                assertEquals("$at, buttons", if (keepsButtons) 0 else panel, d.focused)
                if (i == 10 && j == 10) assertEquals("$at, the middle", shown(panel), hit?.display)
            }
        }
    }

    @Test fun touchLandsOnTheSamePointOfThePicture() = forAll {
        for ((panel, tiles) in d.panels) for (t in tiles) for ((fx, fy) in listOf(.01f to .01f, .5f to .5f, .91f to .85f, .99f to .99f)) {
            val hit = d.touch(panel, t.x + t.width * fx, t.y + t.height * fy)!!
            assertEquals(name, t.source.left + t.source.width * fx, hit.x, 1.5f)
            assertEquals(name, t.source.height * fy, hit.y, 1.5f)
        }
    }

    @Test fun blackAreasSwallowTouches() = forAll {
        if (p.topPanel == Panel.OTHER) {
            assertEquals("$name, left bar", null, d.touch(0, 100f, 540f))
            assertEquals("$name, right bar", null, d.touch(0, 1850f, 540f))
        }
        if (p.bottomPanel == Panel.OTHER) assertEquals("$name, bar above", null, d.touch(2, 640f, 20f))
        if (p.topPanel == Panel.BLANK) assertEquals(name, null, d.touch(0, 960f, 540f))
        if (p.bottomPanel == Panel.BLANK) assertEquals(name, null, d.touch(2, 640f, 480f))
        assertEquals("$name, buttons", 0, d.focused)
    }

    /** The bottom screen had the buttons when the game started, for instance because it was opened from there. */
    @Test fun gameGetsTheButtonsBackWhenItsScreensAreMoved() = forAll {
        d.home = true; e.run(d, 700)
        d.focused = 2
        d.home = false; e.run(d, 1400)
        val moved = game == Game.ON_MONITOR || p.topPanel != Panel.OWN || p.bottomPanel != Panel.OWN
        assertEquals(name, if (moved) 0 else 2, d.focused)
        // Android gives them back by itself when the game's own picture is touched.
        if (!moved) { d.touch(0, 960f, 540f); assertEquals(name, 0, d.focused) }
    }

    @Test fun homeScreenAndUnpluggingLeaveNormalScreens() = forAll {
        d.home = true; e.run(d, 700)
        assertTrue("$name, home", d.panels.isEmpty())
        d.touch(2, 640f, 480f)
        if (game == Game.ON_MONITOR) assertEquals("$name, the bottom screen can be used", 2, d.focused)
        d.home = false; e.run(d, 700)
        d.unplug(); e.run(d, 700)
        assertTrue("$name, unplugged", d.panels.isEmpty() && d.drawn.isEmpty())
    }

    @Test fun copiesDoNotCountAsAGameOnTheMonitor() {
        assertTrue(Presentation.matches(2037, 10_123, 4))
        assertFalse("Duo Dock's own copy", Presentation.matches(2037, 10_123, 4 or Presentation.CLONE))
        assertFalse("hidden", Presentation.matches(2037, 10_123, 2))
        assertFalse("system window", Presentation.matches(2037, 1000, 0))
        assertFalse("normal window", Presentation.matches(1, 10_123, 0))
    }

    @Test fun onlyAnOpenKeyboardCounts() {
        assertTrue(Presentation.isKeyboard(2011, 4))
        assertFalse("closed", Presentation.isKeyboard(2011, 2))
        assertFalse("Duo Dock's own copy", Presentation.isKeyboard(2011, Presentation.CLONE))
        assertFalse("normal window", Presentation.isKeyboard(1, 0))
    }
}
