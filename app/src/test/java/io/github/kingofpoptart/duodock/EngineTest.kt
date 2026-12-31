package io.github.kingofpoptart.duodock

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {
    private fun m(w: Int, h: Int, hz: Int) = Mode(w, h, hz.toFloat())
    private val uhd = m(3840, 2160, 60)
    private val half = m(1920, 2160, 60)
    private val fhd = m(1920, 1080, 60)
    private val uhd30 = m(3840, 2160, 30)
    private val desk = FakeMonitor("desk", RealEdids.desk4k,
        listOf(half, m(1920, 1080, 120), fhd, m(1280, 1024, 60), m(1280, 720, 60), m(640, 480, 60)), wide = listOf(uhd30))

    private fun state(e: Engine) = JSONObject(e.state)
    private fun stage(e: Engine) = state(e).optString("stage")
    private fun mode(e: Engine, key: String) = e.config.profiles[key]?.mode

    /** One tile that covers the whole monitor, right way up. */
    private fun assertFills(d: FakeDuo) {
        assertEquals(0, d.seenRotation)
        val t = d.drawn.single()
        assertEquals(d.out.width.toFloat(), t.width, 1f)
        assertEquals(d.out.height.toFloat(), t.height, 1f)
    }

    private fun assertNoErrors(d: FakeDuo, e: Engine) {
        assertTrue("${d.errors}", d.errors.isEmpty())
        assertNull(e.error)
    }

    @Test fun sidewaysHalfWidthPictureIsRightOnConnectAndSharpAfterAutoFix() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk)
        assertEquals("starts out sideways", 3, d.seenRotation)
        e.run(d, 3000)
        assertFills(d) // upright and unstretched without asking
        e.autoFix()
        e.run(d, 4000)
        assertTrue("${d.currentMode}", fhd.sameAs(d.currentMode))
        assertEquals("CONFIRM", stage(e))
        assertEquals("TST DEMO4K", state(e).getJSONObject("monitor").getString("name"))
        assertEquals(1, state(e).getJSONArray("notes").length())
        assertTrue(d.bottomOn)
        e.confirm()
        assertEquals("", stage(e))

        // Next time it just works, without another reconnect.
        val before = d.reconnects
        d.replug()
        e.run(d, 30_000)
        assertTrue(fhd.sameAs(d.currentMode))
        assertEquals(0, d.seenRotation)
        assertEquals("", stage(e))
        assertEquals(before, d.reconnects)
        assertNoErrors(d, e)
    }

    @Test fun unconfirmedResolutionIsUndoneAndAvoided() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.autoFix()
        e.run(d, 30_000) // black screen, nobody presses Keep
        assertNull(mode(e, "desk"))
        assertTrue(half.sameAs(d.currentMode))
        assertEquals("", stage(e))
        assertTrue(e.config.bad["desk"]!!.single().sameAs(fhd))
        assertEquals(e.config, d.saved)
        e.autoFix()
        assertTrue("picks the next best, got ${mode(e, "desk")}", m(1280, 720, 60).sameAs(mode(e, "desk")))
        assertNoErrors(d, e)
    }

    @Test fun undoGoesBackToTheOutputChosenInTheFirmware() {
        val d = FakeDuo(output = m(1280, 720, 60))
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.change("desk", Profile(mode = fhd))
        e.run(d, 3000)
        e.undo()
        e.run(d, 3000)
        assertTrue(m(1280, 720, 60).sameAs(d.currentMode))
        assertNull(mode(e, "desk"))
    }

    @Test fun severalChangesUndoToTheStart() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.change("desk", Profile(mode = fhd)); e.run(d, 3000)
        e.change("desk", Profile(mode = m(1280, 720, 60))); e.run(d, 3000)
        e.undo(); e.run(d, 3000)
        assertTrue(half.sameAs(d.currentMode))
    }

    @Test fun fourKTurnsTheBottomScreenOffAndBackOn() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.change("desk", Profile(view = View.SIDE)); e.run(d, 1400)
        e.change("desk", Profile(view = View.SIDE, mode = uhd30)); e.run(d, 4000)
        assertTrue(uhd30.sameAs(d.currentMode))
        assertEquals("the bottom screen can't be shown", View.TOP, e.config.profiles["desk"]!!.view)
        assertTrue(!d.bottomOn)
        e.confirm()

        // Stored 4K comes back by itself.
        d.replug(); assertTrue(half.sameAs(d.currentMode))
        e.run(d, 8000)
        assertTrue(uhd30.sameAs(d.currentMode))

        // Asking for both screens leaves 4K.
        e.change("desk", e.config.profiles["desk"]!!.copy(view = View.PIP)); e.run(d, 4000)
        assertTrue(d.bottomOn)
        assertTrue("${d.currentMode} ${state(e)}", fhd.sameAs(d.currentMode))
        assertEquals(2, d.drawn.size)
        assertNoErrors(d, e)
    }

    @Test fun impossibleStoredModeIsNotTriedForever() {
        val d = FakeDuo()
        val e = Engine(d, Config(true, mapOf("desk" to Profile(mode = m(2560, 1440, 60)))))
        d.plug(desk)
        e.run(d, 30_000)
        assertEquals(1, d.reconnects)
        assertFills(d)
    }

    @Test fun wrongModeIsTriedAgain() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        d.flaky = 1
        e.change("desk", Profile(mode = m(1920, 1080, 120))); e.run(d, 10_000)
        assertTrue(m(1920, 1080, 120).sameAs(d.currentMode))
        assertTrue(m(1920, 1080, 120).sameAs(mode(e, "desk")))
        assertEquals("CONFIRM", stage(e))
        e.confirm()
        d.flaky = 1
        d.replug(); e.run(d, 10_000)
        assertTrue(m(1920, 1080, 120).sameAs(d.currentMode))
        assertNoErrors(d, e)
    }

    @Test fun formatTheDuoDoesNotOfferIsTriedOnlyOnce() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk.copy(wide = emptyList())); e.run(d, 3000)
        val before = d.reconnects
        e.change("desk", Profile(mode = uhd30)); e.run(d, 30_000)
        assertEquals("there and back", 2, d.reconnects - before)
        assertTrue(fhd.sameAs(d.currentMode))
        assertTrue(d.bottomOn)
        assertTrue(e.error!!.startsWith("Couldn't switch to 3840"))
        e.change("desk", Profile(mode = m(1280, 720, 60))); e.run(d, 4000); e.confirm()
        assertTrue("other formats still work", m(1280, 720, 60).sameAs(d.currentMode))
        assertNoErrors(d, e)
    }

    @Test fun bringsAStuckMonitorBack() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.change("desk", tvAndTouch.copy(mode = fhd)); e.run(d, 700)
        repeat(2) {
            d.stuck = true; e.run(d, 1400)
            assertEquals("may just be waking up", it, d.revives)
            e.run(d, 9000); e.run(d, 4000)
            assertEquals(it + 1, d.revives)
            assertTrue(d.sending() && fhd.sameAs(d.currentMode))
            assertEquals("settings stay", Panel.OTHER, e.config.profiles["desk"]!!.topPanel)
            assertTrue(d.panels.isNotEmpty())
        }
        assertNoErrors(d, e)
    }

    @Test fun everyPlugGetsTheDriverStuck() {
        val d = FakeDuo(output = m(1280, 720, 60))
        d.relightHelps = true
        val e = Engine(d, Config(profiles = mapOf("desk" to Profile(mode = m(1280, 720, 60)))))
        var start: Long
        repeat(5) {
            d.stuck = true; d.plug(desk); start = d.now
            while (d.stuck && d.now - start < 30_000) e.run(d, 100)
            assertTrue("quick: ${d.now - start}", d.now - start < 5000 + 4500)
            e.run(d, 8000)
            assertEquals(it + 1, d.relights)
            assertEquals("the format isn't blamed", m(1280, 720, 60), e.config.profiles["desk"]!!.mode)
            assertTrue(m(1280, 720, 60).sameAs(d.currentMode))
            assertNoErrors(d, e)
            d.unplug(); e.run(d, 4000)
        }
        assertEquals("the other screens stay on", 0, d.revives)
        assertEquals("connects only once", 0, d.reconnects)
    }

    @Test fun looseCableDoesNotKeepTheScreensDark() {
        val d = FakeDuo(output = fhd)
        d.relightHelps = true
        val e = Engine(d, Config(profiles = mapOf("desk" to Profile(mode = fhd))))
        repeat(12) { d.stuck = true; d.plug(desk); e.run(d, 9000); d.unplug(); e.run(d, 1000) }
        assertEquals(Engine.MANY, d.relights + d.revives)
        assertTrue(fhd.sameAs(e.config.profiles["desk"]!!.mode))
        e.run(d, Engine.MANY_MS)
        d.plug(desk); e.run(d, 9000)
        assertEquals("works again later", Engine.MANY + 1, d.relights)
        assertNoErrors(d, e)
    }

    @Test fun slowPictureAfterWakingUpIsNoReasonToReconnect() {
        val d = FakeDuo(output = fhd)
        d.relightHelps = true
        val e = Engine(d)
        d.plug(desk); e.run(d, 20_000)
        d.stuck = true; e.run(d, 3000); d.stuck = false; e.run(d, 3000)
        assertEquals(0, d.relights)
        d.stuck = true; e.run(d, 10_000)
        assertEquals(1, d.relights)
        assertNoErrors(d, e)
    }

    @Test fun saysWhenAStuckMonitorDoesNotComeBack() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        d.reviveHelps = false; d.stuck = true; e.run(d, 60_000)
        assertEquals("the screens don't keep going dark", 1, d.revives)
        assertEquals(Engine.NO_PICTURE, e.error)
        d.reviveHelps = true; e.autoFix(); e.run(d, 6000)
        assertEquals(2, d.revives)
        assertNoErrors(d, e)
    }

    @Test fun bringsADarkDuoScreenBack() {
        for (docked in listOf(true, false)) {
            val d = FakeDuo(output = fhd)
            val e = Engine(d)
            if (docked) d.plug(desk)
            e.run(d, 3000)
            d.panelDark = true; e.run(d, 1400)
            assertEquals("may just be waking up", 0, d.revives)
            e.run(d, 15_000)
            assertEquals(1, d.revives)
            assertTrue(d.panelsLit())
            assertNoErrors(d, e)
            d.reviveHelps = false; d.panelDark = true; e.run(d, 60_000)
            assertEquals("the screens don't keep going dark", 2, d.revives)
            assertEquals(Engine.DARK, e.error)
        }
    }

    @Test fun goesBackToTheChosenResolutionAfterARepair() {
        for (chosen in listOf(m(1280, 720, 60), null)) {
            val d = FakeDuo(output = chosen)
            val e = Engine(d)
            d.plug(desk); e.run(d, 3000)
            if (chosen != null) { e.change("desk", Profile(mode = chosen)); e.run(d, 4000); e.confirm() }
            val before = d.currentMode!!
            d.stuck = true; e.run(d, 30_000)
            assertEquals(1, d.revives)
            assertTrue(d.sending() && before.sameAs(d.currentMode))
            assertEquals(chosen, e.config.profiles["desk"]?.mode)
            assertEquals("adaptive stays adaptive", chosen == null, d.firmwareMode() == null)
            assertNoErrors(d, e)
        }
    }

    @Test fun staysOnTheSafeResolutionWhenTheChosenOneJamsTheDriver() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.change("desk", Profile(mode = m(1280, 720, 60))); e.run(d, 4000); e.confirm()
        d.jams = m(1280, 720, 60)
        d.stuck = true; e.run(d, 120_000)
        assertEquals("doesn't keep trying", 2, d.revives)
        assertTrue(d.sending() && fhd.sameAs(d.currentMode))
        assertTrue(fhd.sameAs(e.config.profiles["desk"]!!.mode))
        assertNoErrors(d, e)
    }

    @Test fun startsRetroidsSettingsApp() {
        for (starts in listOf(true, false)) {
            val d = FakeDuo(output = fhd)
            d.appDown = true; d.appStarts = starts
            d.plug(desk)
            val e = Engine(d); e.run(d, 60_000)
            assertEquals("only once", 1, d.reconnects)
            assertEquals(!starts, d.appDown)
            assertTrue(fhd.sameAs(d.currentMode))
            assertNoErrors(d, e)
        }
        val d = FakeDuo(output = fhd)
        d.appDown = true; d.plug(desk)
        val e = Engine(d, Config(stock = true)); e.run(d, 60_000)
        assertEquals("left alone after restoring the defaults", 0, d.reconnects)
    }

    @Test fun troubleshootingButtons() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.reconnectMonitor(); e.run(d, 9000)
        assertEquals(1, d.reconnects)
        assertTrue(fhd.sameAs(d.currentMode))
        e.resetScreens(); e.run(d, 9000)
        assertEquals(1, d.revives)
        e.restartDisplays()
        assertEquals(1, d.restarts)
        assertNoErrors(d, e)
    }

    @Test fun readsTheDriver() {
        val l = Link.parse("\tstate=0x100\n\tlink_rate=810000\n\tnum_lanes=2\n\tresolution=2560x1440@120Hz\n\tpclock=497750KHz\n\tbpp=30\n\tlane_count=2\n")!!
        assertEquals(Link("2560x1440@120Hz", 2, 6_480_000, 497_750, 30), l)
        assertTrue(l.compressed)
        assertTrue(!l.copy(bpp = 24).compressed)
        assertEquals(null, Link.parse("nothing"))
    }

    @Test fun resolutionWithoutAPictureIsNotOfferedToKeep() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        d.stuck = true
        e.change("desk", Profile(mode = m(1280, 720, 60)))
        repeat(8) { e.run(d, 700); assertTrue(stage(e) != "CONFIRM") }
        e.run(d, 15_000)
        assertEquals(1, d.revives)
        assertTrue("back on the format that worked", fhd.sameAs(d.currentMode))
        assertTrue(d.sending())
    }

    @Test fun gameThatShowsItselfOnTheMonitorIsLeftAlone() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.change("desk", tvAndTouch.copy(mode = fhd)); e.run(d, 700)
        assertTrue(d.panels.isNotEmpty())
        d.gameOnTv = true; e.run(d, 700)
        assertTrue("both Duo screens are normal", d.panels.isEmpty())
        assertTrue("nothing covers the game", d.drawn.isEmpty())
        d.gameOnTv = false; e.run(d, 700)
        assertTrue("the layout is back", d.panels.isNotEmpty() && d.drawn.isNotEmpty())
    }

    @Test fun secondScreenThatAGameOpenedOnTheMonitorComesBack() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        d.gameOnMonitor = true; e.run(d, 700)
        val t = d.panels[2]!!.single()
        assertEquals("copied from the monitor", d.out.id, t.source.displayId)
        assertEquals("fills the bottom screen", 1280f, t.width, .1f)
        assertEquals(960f, t.height, .1f)
        assertEquals("without the black sides", 240, t.source.left)
        assertEquals("the monitor shows the top screen instead", 0, d.drawn.single().source.displayId)
        assertTrue("the top is untouched", 0 !in d.panels)

        e.change("desk", tvAndTouch.copy(mode = fhd)); e.run(d, 700)
        assertEquals("touch screen on top", d.out.id, d.panels[0]!!.single().source.displayId)
        assertTrue(d.panels[2]!!.isEmpty())

        e.change("desk", Profile(view = View.SIDE, mode = fhd)); e.run(d, 700)
        assertEquals(listOf(0, d.out.id), d.drawn.map { it.source.displayId })

        e.setKeepSecond(false); e.run(d, 700)
        assertTrue(d.panels.isEmpty())
        e.setKeepSecond(true); d.gameOnMonitor = false; e.run(d, 700)
        assertTrue(d.panels.isEmpty())
        d.gameOnMonitor = true; e.run(d, 700); d.unplug(); e.run(d, 700)
        assertTrue(d.panels.isEmpty())
        assertNoErrors(d, e)
    }

    private val tvAndTouch = Profile(view = View.TOP, topPanel = Panel.OTHER, bottomPanel = Panel.BLANK)

    @Test fun monitorShowsTopWhileTheTopPanelShowsTheTouchScreen() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.change("desk", tvAndTouch)
        assertEquals("monitor", 0, d.drawn.single().source.displayId)
        assertEquals("top panel", 2, d.panels[0]!!.single().source.displayId)
        assertTrue("bottom panel is black", d.panels[2]!!.isEmpty())

        d.home = true; e.run(d, 700)
        assertTrue("normal on the home screen", d.panels.isEmpty())
        assertEquals("the monitor keeps going", 0, d.drawn.single().source.displayId)
        d.home = false; e.run(d, 700)
        assertEquals(2, d.panels.size)

        d.unplug(); e.run(d, 700)
        assertTrue("normal without a monitor", d.panels.isEmpty())
        d.plug(desk); e.run(d, 3000)
        assertEquals("comes back", 2, d.panels.size)
        e.restoreDefaults(); e.run(d, 5000)
        assertTrue(d.panels.isEmpty())
        assertNoErrors(d, e)
    }

    @Test fun buttonsStayWithTheGameWhenScreensAreMoved() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); d.home = true; e.run(d, 3000)
        for (borrowed in listOf(false, true)) {
            d.gameOnMonitor = borrowed
            e.change("desk", if (borrowed) Profile(view = View.TOP) else tvAndTouch)
            d.home = true; d.focused = 2; e.run(d, 1400)
            assertEquals("the home screen is free to use", 2, d.focused)
            d.home = false; e.run(d, 700)
            assertEquals("the game gets them", 0, d.focused)
        }
        d.gameOnMonitor = false
        e.change("desk", Profile(topPanel = Panel.BLANK)); e.run(d, 1400)
        d.typing = true; d.focused = 2; e.run(d, 1400)
        assertEquals("the keyboard needs them", 2, d.focused)
        d.typing = false; e.run(d, 700)
        assertEquals("the game can't be touched to get them back", 0, d.focused)
        e.change("desk", Profile()); d.focused = 2; e.run(d, 1400)
        assertEquals("normal screens work as Android has them", 2, d.focused)
        assertNoErrors(d, e)
    }

    /** Everything a person can set, unplugged at any moment, must leave a normal handheld behind. */
    @Test fun notificationFollowsTheMonitor() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        e.run(d, 3000)
        assertEquals("clears a leftover", listOf<MonitorInfo?>(null), d.notices)
        d.plug(desk); e.run(d, 30_000)
        assertEquals("once per connection", 2, d.notices.size)
        assertEquals("TST DEMO4K", d.notices.last()!!.name)
        assertEquals("1920 × 1080 at 60 Hz. The monitor prefers 3840 × 2160 at 60 Hz", d.notices.last()!!.text)
        e.change("desk", Profile(mode = m(1280, 720, 60))); e.run(d, 8000); e.confirm(); e.run(d, 700)
        assertEquals("not removed while reconnecting", 3, d.notices.size)
        assertTrue(d.notices.last()!!.text.startsWith("1280 × 720 at 60 Hz"))
        d.unplug(); e.run(d, 3000)
        assertEquals(null, d.notices.last())
        d.plug(desk); e.run(d, 3000)
        assertEquals("TST DEMO4K", d.notices.last()?.name)
    }

    @Test fun screensRunAt60WithA60HzMonitorOnly() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        e.run(d, 3000)
        assertEquals("120.0,120.0", d.refreshRate)
        d.plug(desk); e.run(d, 3000)
        assertEquals(Engine.RATE_60, d.refreshRate)
        e.change("desk", Profile(mode = m(1920, 1080, 120))); e.run(d, 8000); e.confirm()
        assertEquals("the monitor runs at 120 as well", "120.0,120.0", d.refreshRate)
        e.change("desk", Profile(mode = fhd)); e.run(d, 8000); e.confirm()
        assertEquals(Engine.RATE_60, d.refreshRate)
        d.unplug(); e.run(d, 700)
        assertEquals("120.0,120.0", d.refreshRate)
        assertNull(d.saved.oldRate)
        assertNoErrors(d, e)
    }

    @Test fun refreshRateComesBackAfterUnpluggingWhileOff() {
        val d = FakeDuo(output = fhd)
        d.refreshRate = "null,0.0"
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        assertEquals(Engine.RATE_60, d.refreshRate)
        d.unplug()
        val stored = Config.parse(d.saved.toJson().toString())
        assertEquals(d.saved, stored)
        val next = Engine(d, stored)
        next.run(d, 700)
        assertEquals("null,0.0", d.refreshRate)

        // A restart while plugged in keeps the original as well.
        d.plug(desk); next.run(d, 3000)
        Engine(d, d.saved).run(d, 3000)
        assertEquals("null,0.0", d.saved.oldRate)
    }

    @Test fun ownRefreshRateChoiceWins() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        d.refreshRate = "120.0,120.0"; e.run(d, 30_000)
        assertEquals("not changed back while plugged in", "120.0,120.0", d.refreshRate)
        d.unplug(); e.run(d, 700)
        d.refreshRate = Engine.RATE_60
        d.plug(desk); e.run(d, 3000); d.unplug(); e.run(d, 700)
        assertEquals("60 was the user's own", Engine.RATE_60, d.refreshRate)
    }

    @Test fun matchingTheRefreshRateCanBeTurnedOff() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.setMatchRate(false); e.run(d, 700)
        assertEquals("120.0,120.0", d.refreshRate)
        d.replug(); e.run(d, 3000)
        assertEquals("120.0,120.0", d.refreshRate)
        e.setMatchRate(true); e.run(d, 700)
        assertEquals(Engine.RATE_60, d.refreshRate)
        e.restoreDefaults(); e.run(d, 30_000)
        assertEquals("120.0,120.0", d.refreshRate)
        assertNoErrors(d, e)
    }

    private fun notes(e: Engine) = state(e).getJSONArray("notes").let { a -> (0 until a.length()).map(a::getString) }

    @Test fun autoFixLightsADarkBottomScreen() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        d.bottomDark = true
        e.autoFix(); e.run(d, 700)
        assertEquals(false, d.bottomDark)
        assertEquals(listOf("The bottom screen was dark."), notes(e))
        assertEquals("the monitor was fine", 0, d.reconnects)
        e.autoFix()
        assertEquals(listOf("No problems found."), notes(e))
        assertNoErrors(d, e)
    }

    @Test fun autoFixLeavesTheBottomScreenOffWith4K() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.change("desk", Profile(mode = uhd30)); e.run(d, 8000); e.confirm()
        assertTrue(!d.bottomOn)
        e.autoFix(); e.run(d, 700)
        assertNoErrors(d, e)
    }

    @Test fun bottomScreenButtonWorksWithAndWithoutAMonitor() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        e.run(d, 3000)
        for (plugged in listOf(false, true)) {
            if (plugged) { d.plug(desk); e.run(d, 3000) }
            d.bottomDark = true
            e.turnOnBottom()
            assertEquals(false, d.bottomDark)
            assertEquals(listOf("Turned the bottom screen on."), notes(e))
            e.turnOnBottom()
            assertEquals(listOf("The bottom screen is already on."), notes(e))
        }
        assertEquals(0, d.reconnects)
        assertNoErrors(d, e)
    }

    @Test fun bottomScreenButtonLeaves4K() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.change("desk", Profile(mode = uhd30)); e.run(d, 8000); e.confirm()
        assertTrue(!d.bottomOn)
        e.turnOnBottom(); e.run(d, 8000)
        assertTrue(d.bottomOn)
        assertTrue("${d.currentMode}", fhd.sameAs(d.currentMode))
        assertEquals("CONFIRM", stage(e))
        assertEquals(listOf("The bottom screen was off because of 4K. Switched to 1920 × 1080."), notes(e))
        assertNoErrors(d, e)
    }

    @Test fun lidOnlySleepsWithoutAMonitorByDefault() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 8000)
        assertEquals("keep playing on the monitor", false, d.lidSleeps)
        d.unplug(); e.run(d, 3000)
        assertTrue(d.lidSleeps)
        assertEquals("the lid is open", false, d.asleep)
    }

    @Test fun lidCanAlsoSleepWithAMonitor() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.setLidSleep(true); e.run(d, 700)
        assertTrue(d.lidSleeps && d.saved.lidSleep)
        d.unplug(); d.plug(desk); e.run(d, 3000)
        assertTrue("also after plugging in again", d.lidSleeps)
        d.lidSleeps = false; e.run(d, 5000)
        assertTrue("also when the firmware is late", d.lidSleeps)
        e.setLidSleep(false); e.run(d, 700)
        assertEquals(false, d.lidSleeps)
        e.setLidSleep(true); e.restoreDefaults(); e.run(d, 3000)
        assertEquals("the default", false, d.lidSleeps)
    }

    @Test fun unpluggingWithTheLidClosedSleeps() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.lidClosed = true
        e.run(d, 3000)
        assertEquals("only unplugging counts", false, d.asleep)
        d.plug(desk); e.run(d, 3000)
        e.change("desk", Profile(mode = m(1280, 720, 60))); e.run(d, 8000); e.confirm()
        assertEquals("a new resolution is not unplugging", false, d.asleep)
        d.unplug(); e.run(d, 3000)
        assertTrue(d.asleep)
        d.asleep = false; e.run(d, 60_000)
        assertEquals("only once", false, d.asleep)

        d.plug(desk); e.run(d, 3000)
        e.change("desk", Profile(mode = fhd)); d.unplug(); e.run(d, 20_000)
        assertTrue("also in the middle of a change", d.asleep)
    }

    @Test fun closingTheLidSleepsAfterUnpluggingWhileOff() {
        val d = FakeDuo(output = fhd)
        d.lidSleeps = false // left over from before the restart
        Engine(d).run(d, 3000)
        assertTrue(d.lidSleeps)
    }

    @Test fun unpluggingAlwaysLeavesANormalDuo() {
        val setups = listOf(
            tvAndTouch.copy(audio = Audio.HANDHELD),
            Profile(topPanel = Panel.BLANK, bottomPanel = Panel.BLANK, audio = Audio.MONITOR),
            Profile(view = View.SIDE, topPanel = Panel.OTHER, bottomPanel = Panel.OTHER, mode = fhd, rotation = 1),
            Profile(mode = uhd30, bottomPanel = Panel.BLANK),
            Profile(mode = m(2560, 1440, 60), topPanel = Panel.BLANK),
        )
        for (p in setups) for (wait in listOf(0L, 700L, 2100L, 4000L, 9000L, 30_000L)) {
            val d = FakeDuo()
            val e = Engine(d)
            d.plug(desk); e.run(d, 3000)
            e.change("desk", p); e.run(d, wait)
            d.unplug(); e.run(d, 700)
            fun check(at: String) {
                val name = "$p after $wait ms, $at"
                assertTrue(name, d.panels.isEmpty())
                assertTrue(name, d.drawn.isEmpty())
                assertEquals(name, Audio.AUTO, d.audio)
                assertTrue(name, d.bottomOn)
                assertTrue(name, !state(e).has("monitor"))
            }
            check("at once")
            e.run(d, 40_000)
            check("later")
            assertEquals("$p after $wait ms", "120.0,120.0", d.refreshRate)
            assertEquals("", stage(e))
            assertTrue("${d.errors}", d.errors.isEmpty())
        }
    }

    @Test fun touchScreenOnTheTopPanelLeaves4K() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        e.change("desk", Profile(mode = uhd30)); e.run(d, 4000); e.confirm()
        e.change("desk", tvAndTouch.copy(mode = uhd30)); e.run(d, 4000)
        assertTrue(d.bottomOn)
        assertTrue(fhd.sameAs(d.currentMode))
        // And the other way around: 4K gives up the touch screen.
        e.change("desk", e.config.profiles["desk"]!!.copy(mode = uhd30)); e.run(d, 4000)
        assertEquals(Panel.OWN, e.config.profiles["desk"]!!.topPanel)
        assertTrue(uhd30.sameAs(d.currentMode))
        assertNoErrors(d, e)
    }

    @Test fun soundFollowsTheMonitorsSetting() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk); e.run(d, 3000)
        assertEquals(Audio.AUTO, d.audio)
        e.change("desk", Profile(audio = Audio.HANDHELD)); e.run(d, 700)
        assertEquals(Audio.HANDHELD, d.audio)
        d.unplug(); e.run(d, 700)
        assertEquals("nothing is forced without a monitor", Audio.AUTO, d.audio)
        val again = Engine(d, Config.parse(d.saved.toJson().toString()))
        d.plug(desk); again.run(d, 3000)
        assertEquals("survives a restart", Audio.HANDHELD, d.audio)
        assertNoErrors(d, again)
    }

    @Test fun slowerRefreshRateThanRequestedIsKeptAndExplained() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.change("desk", Profile(mode = uhd)); e.run(d, 9000)
        assertEquals("CONFIRM", stage(e))
        assertTrue(uhd30.sameAs(mode(e, "desk")))
        assertTrue(state(e).getJSONArray("notes").toString().contains("30 Hz"))
        assertNoErrors(d, e)
    }

    @Test fun formatTheLinkCantCarryIsReportedAndUndone() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.change("desk", Profile(mode = m(2560, 1440, 60)))
        e.run(d, 18_000)
        assertTrue(e.error!!, e.error!!.contains("2560"))
        assertNull(mode(e, "desk"))
        assertTrue(d.bottomOn)
        assertFills(d)
    }

    @Test fun liveSwitchAsksAndRevertsByItself() {
        val d = FakeDuo(canReconnect = false, liveSwitch = true)
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.change("desk", Profile(mode = fhd))
        e.run(d, 2100)
        assertEquals("CONFIRM", stage(e))
        e.run(d, 25_000)
        assertTrue(half.sameAs(d.currentMode))
        assertEquals("", stage(e))
        assertNoErrors(d, e)
    }

    @Test fun refusedLiveSwitchIsReported() {
        val d = FakeDuo(canReconnect = false)
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.change("desk", Profile(mode = fhd))
        e.run(d, 3000)
        assertTrue(e.error!!.contains("1920"))
        assertNull(mode(e, "desk"))
    }

    @Test fun undoKeepsLayoutChosenMeanwhile() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.change("desk", Profile(mode = fhd))
        e.run(d, 3000)
        e.change("desk", e.config.profiles["desk"]!!.copy(view = View.SIDE))
        e.undo()
        assertEquals(View.SIDE, e.config.profiles["desk"]!!.view)
        assertNull(mode(e, "desk"))
    }

    @Test fun monitorThatDisappearsWithTheNewFormatComesBack() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        d.dropsOut = fhd
        e.change("desk", Profile(mode = fhd))
        e.run(d, 20_000)
        assertTrue(half.sameAs(d.currentMode))
        assertEquals("", stage(e))
        assertFills(d)
    }

    @Test fun restoreDefaultsLeavesTheMonitorToTheFirmware() {
        val d = FakeDuo(output = fhd)
        val e = Engine(d)
        d.plug(desk)
        e.run(d, 3000)
        e.change("desk", Profile(rotation = 2, mode = uhd30)); e.run(d, 4000)
        e.restoreDefaults(); e.run(d, 30_000)
        assertEquals("nothing stored", Config(keepSecond = false, stock = true), d.saved)
        assertEquals(Audio.AUTO, d.audio)
        assertNull("adaptive output", d.firmwareMode())
        assertTrue(d.bottomOn)
        assertTrue(!d.rotationLocked)
        assertTrue(d.drawn.isEmpty())
        assertEquals("", stage(e))
        d.replug(); e.run(d, 5000)
        assertTrue("stays untouched", !d.rotationLocked && d.drawn.isEmpty())

        // And the picture can still be repaired from there.
        e.autoFix(); e.run(d, 4000)
        assertEquals(0, d.seenRotation)
        assertTrue(fhd.sameAs(d.currentMode))
        assertNoErrors(d, e)
    }

    @Test fun restoreDefaultsWorksWithoutAMonitor() {
        val d = FakeDuo(output = uhd30)
        val e = Engine(d)
        e.run(d, 1000)
        e.restoreDefaults()
        assertNull(d.firmwareMode())
        assertNoErrors(d, e)
    }

    @Test fun unplugWhileSwitchingOrConfirmingIsHarmless() {
        for (wait in listOf(0L, 700L, 1400L, 3000L, 10_000L)) {
            val d = FakeDuo()
            val e = Engine(d)
            d.plug(desk); e.run(d, 3000)
            e.change("desk", Profile(mode = fhd)); e.run(d, wait)
            d.unplug(); e.run(d, 30_000)
            d.plug(desk); e.run(d, 30_000)
            assertEquals("after $wait ms", 0, d.seenRotation)
            assertEquals("after $wait ms", "", stage(e))
            assertTrue(d.errors.isEmpty())
        }
    }

    @Test fun eachMonitorKeepsItsOwnSettings() {
        val d = FakeDuo()
        val e = Engine(d)
        val tv = FakeMonitor("tv", edid(1920, 1080, 60, 89, 50, listOf(16)), listOf(m(1920, 1080, 60)))
        d.plug(desk); e.run(d, 4000)
        e.change("desk", Profile(view = View.SIDE))
        assertEquals(2, d.drawn.size)
        d.unplug(); e.run(d, 1400)
        assertTrue(d.drawn.isEmpty())
        d.plug(tv); e.run(d, 4000)
        assertTrue("a new monitor starts untouched", d.drawn.isEmpty())
        e.change("tv", Profile(view = View.BOTTOM))
        d.unplug(); d.plug(desk); e.run(d, 4000)
        assertEquals(2, d.drawn.size)
    }

    @Test fun autoApplyOffLeavesTheFirmwareAlone() {
        val d = FakeDuo()
        val e = Engine(d, Config(false, mapOf("desk" to Profile(rotation = 1, mode = fhd))))
        d.plug(desk)
        e.run(d, 10_000)
        assertEquals(3, d.seenRotation)
        assertEquals(0, d.reconnects)
    }

    @Test fun surviveRapidPlugging() {
        val d = FakeDuo()
        val e = Engine(d)
        repeat(20) { d.plug(desk); e.run(d, 700L * (it % 6)); d.unplug(); if (it % 2 == 0) e.run(d, 700) }
        d.plug(desk); e.run(d, 4000); e.autoFix(); e.run(d, 4000)
        assertEquals(0, d.seenRotation)
        assertNoErrors(d, e)
    }

    @Test fun monitorWithoutEdidStillWorks() {
        val d = FakeDuo()
        val e = Engine(d)
        d.plug(FakeMonitor("x", null, listOf(m(1280, 720, 60), m(1920, 1080, 60))))
        e.run(d, 4000)
        e.autoFix()
        assertTrue(m(1920, 1080, 60).sameAs(mode(e, "x")))
        assertNoErrors(d, e)
    }

    @Test fun commonScreens() {
        class Case(val name: String, val w: Int, val h: Int, val hz: Int, val cm: Pair<Int, Int>, val offered: List<Mode>, val expect: Mode?)
        val cases = listOf(
            Case("720p TV", 1280, 720, 60, 70 to 39, listOf(m(1280, 720, 60)), null),
            Case("1366x768 TV", 1366, 768, 60, 70 to 39, listOf(m(1366, 768, 60), m(1280, 720, 60)), null),
            Case("1080p TV", 1920, 1080, 60, 89 to 50, listOf(fhd, m(1280, 720, 60)), null),
            Case("1080p 50 Hz TV", 1920, 1080, 50, 89 to 50, listOf(m(1920, 1080, 50)), null),
            Case("1080p 144 Hz", 1920, 1080, 144, 53 to 30, listOf(m(1920, 1080, 144), fhd), null),
            Case("1080p 240 Hz", 1920, 1080, 240, 54 to 30, listOf(m(1920, 1080, 240), fhd), null),
            Case("1200p office", 1920, 1200, 60, 52 to 32, listOf(m(1920, 1200, 60), fhd), null),
            Case("16:10 portable", 2560, 1600, 60, 34 to 22, listOf(m(2560, 1600, 60), fhd), null),
            Case("5:4 office", 1280, 1024, 60, 38 to 30, listOf(m(1280, 1024, 60)), null),
            Case("1440p 60 Hz", 2560, 1440, 60, 60 to 34, listOf(m(2560, 1440, 60), fhd), null),
            Case("1440p 144 Hz", 2560, 1440, 144, 60 to 34, listOf(m(2560, 1440, 144), m(2560, 1440, 60), fhd), null),
            Case("1440p 165 Hz", 2560, 1440, 165, 60 to 34, listOf(m(2560, 1440, 165), m(2560, 1440, 60)), null),
            Case("ultrawide", 3440, 1440, 60, 80 to 34, listOf(m(3440, 1440, 60), fhd), null),
            Case("1080p ultrawide", 2560, 1080, 60, 67 to 28, listOf(m(2560, 1080, 60), fhd), null),
            Case("4K TV", 3840, 2160, 60, 121 to 68, listOf(uhd, fhd), null),
            Case("4K TV at 30 Hz", 3840, 2160, 60, 121 to 68, listOf(uhd30, fhd), fhd),
            Case("4K TV stuck at 720p", 3840, 2160, 60, 121 to 68, listOf(m(1280, 720, 60), fhd, uhd), fhd),
            Case("4K TV, half width", 3840, 2160, 60, 121 to 68, listOf(half, fhd), fhd),
            Case("1440p, half width", 2560, 1440, 60, 60 to 34, listOf(m(1280, 1440, 60), fhd), fhd),
            Case("1080p TV sent 5:4", 1920, 1080, 60, 89 to 50, listOf(m(1280, 1024, 60), fhd), fhd),
        )
        for (c in cases) {
            val d = FakeDuo()
            val e = Engine(d)
            d.plug(FakeMonitor(c.name, edid(c.w, c.h, c.hz, c.cm.first, c.cm.second, name = "T"), c.offered))
            e.run(d, 4000)
            e.autoFix()
            val got = mode(e, c.name)
            assertTrue("${c.name}: wanted ${c.expect}, got $got", if (c.expect == null) got == null else c.expect.sameAs(got))
            assertEquals(c.name, 0, d.seenRotation)
            if (got != null) {
                e.run(d, 4000); e.confirm(); d.replug(); e.run(d, 4000)
                assertTrue("${c.name}: ${d.currentMode}", c.expect!!.sameAs(d.currentMode))
                assertEquals(c.name, 0, d.seenRotation)
            } else assertEquals(c.name, "No problems found.", state(e).getJSONArray("notes").getString(0))
            assertNoErrors(d, e)
        }
    }

    @Test fun everyLayoutFitsEveryCommonResolution() {
        val sizes = listOf(640 to 480, 1280 to 720, 1366 to 768, 1920 to 1080, 1920 to 1200, 2560 to 1440, 3440 to 1440, 3840 to 2160, 1920 to 2160, 1080 to 1920)
        val sources = listOf(Source(0, 1920, 1080), Source(2, 1280, 960))
        for ((w, h) in sizes) for (v in View.entries) for (fill in listOf(false, true)) for (a in listOf(0f, 16f / 9)) {
            for (t in Layout.compute(Profile(view = v, fill = fill, panelAspect = a), sources, w, h)) {
                val where = "$w x $h $v fill=$fill aspect=$a $t"
                assertTrue(where, t.width > 0 && t.height > 0 && t.x >= -0.5f && t.y >= -0.5f)
                assertTrue(where, t.x + t.width <= w + 0.5f && t.y + t.height <= h + 0.5f)
            }
        }
    }
}
