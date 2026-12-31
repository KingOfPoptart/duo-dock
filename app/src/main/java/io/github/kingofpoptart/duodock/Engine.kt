package io.github.kingofpoptart.duodock

import org.json.JSONArray
import org.json.JSONObject

data class Screen(
    val id: Int, val key: String, val name: String, val external: Boolean, val on: Boolean,
    /** Size as apps see it, after rotation. */
    val width: Int, val height: Int, val rotation: Int, val installOrientation: Int, val layerStack: Int,
    val mode: Mode?, val modes: List<Mode>,
)

/** Everything the engine needs from the device, so tests can stand in for one. */
interface Device {
    val now: Long
    fun screens(): List<Screen>
    fun edid(): Edid?
    /** True when the monitor can be disconnected and connected again in software. */
    val canReconnect: Boolean
    /** The output format fixed in the firmware's settings, or null when it is adaptive. */
    fun firmwareMode(): Mode?
    /** Reconnects the monitor with this format, null for adaptive. Returns once it is back. Without one, only stores the format. */
    fun reconnect(m: Mode?, bottomOff: Boolean)
    /**
     * False when nothing reaches the monitor although Android lists it with a resolution. The Duo's display driver can get
     * stuck like that.
     */
    fun sending(): Boolean
    /** False when a built-in screen that Android considers on is switched off in the display driver. */
    fun panelsLit(): Boolean
    /**
     * The quick way to get a stuck monitor going with this format: only the top screen goes dark, for a few seconds. False
     * when it didn't help.
     */
    fun relight(m: Mode?): Boolean
    /** Gets stuck screens going again. All of them go dark for a few seconds, and the monitor comes back with [Engine.SAFE]. */
    fun revive()
    /**
     * True when Retroid's settings app isn't running. It crashes when it starts with a monitor connected, so after starting
     * the device like that it stays down. Every reconnect gives it a chance to start.
     */
    fun firmwareAppDown(): Boolean
    /** Restarts Android's display service and with it all apps. */
    fun restartDisplays()
    /** Asks Android to switch without reconnecting. Only used when [canReconnect] is false. */
    fun preferMode(s: Screen, m: Mode?)
    fun rotate(s: Screen, rotation: Int)
    /** Leaves rotation to Android again. */
    fun unlockRotation(s: Screen)
    /** Shows these copies on a display, black for none. null brings back its own picture. */
    fun draw(out: Screen, tiles: List<Tile>?)
    /** True on the home screen and in this app. The device's own screens are normal then, so nobody gets stuck. */
    fun atHome(): Boolean
    /** The display whose app gets the buttons. Null while the on-screen keyboard is open, which needs them where they are. */
    fun focusedDisplay(): Int?
    /** Buttons go to the app on this display from now on. */
    fun focus(s: Screen)
    fun clear()
    /** Cheap when nothing changed, so it is called on every tick. */
    fun routeAudio(a: Audio)
    /** True when a game opened its second screen on this display. */
    fun hasSecondScreen(s: Screen): Boolean
    /** An app shows the game itself on this display on purpose. */
    fun hasGamePicture(s: Screen): Boolean
    /** The empty share on each side of that second screen, null while unknown. */
    fun secondScreenMargin(s: Screen): Float?
    /**
     * Whether closing the lid puts the device to sleep. The firmware turns this off while a monitor is connected, and
     * forgets to turn it back on when the monitor is unplugged while the device is off or restarting.
     */
    fun setLidSleep(on: Boolean)
    /** Android only reacts to the lid moving, so a lid that is already closed needs this after unplugging. */
    fun sleepIfLidClosed()
    /** The user's refresh rate setting for the built-in screens, as "highest,lowest". */
    var refreshRate: String
    /** Lights a built-in screen whose backlight is off, and leaves an app that only shows black there. False if it was fine. */
    fun wake(s: Screen): Boolean
    /** Tells the user which monitor is connected, null for none. Only called when that changes. */
    fun notice(info: MonitorInfo?)
    fun save(c: Config)
    fun log(e: Throwable)
}

data class MonitorInfo(val name: String, val text: String)

/** Decides what to do when monitors come and go and when settings change. Not thread safe. */
class Engine(private val device: Device, var config: Config = Config()) {
    companion object {
        const val SETTLE_MS = 1500L
        const val VERIFY_MS = 1500L
        const val CONFIRM_MS = 20_000L
        const val LOST_MS = 10_000L
        val LID_CHECKS = listOf(SETTLE_MS, 6000L)
        /** The link sometimes comes up with another format than the one asked for. */
        const val TRIES = 2
        /** Right after connecting or waking up, the picture takes a moment. */
        const val SILENT_MS = 4000L
        /** Android is quicker with a monitor that was just plugged in, and there it is usually the driver that is stuck. */
        const val SILENT_NEW_MS = 2000L
        const val NO_PICTURE = "The Duo isn't sending a picture to the monitor. Tap Auto fix to try again."
        const val DARK = "One of the Duo's screens didn't turn on. Try Restart display service in the Troubleshooting tab."
        /**
         * The display driver compresses anything bigger while the device's screens are off, with hardware the top screen
         * needs. Once a monitor came up without compression, other formats work too.
         */
        val SAFE = Mode(1920, 1080, 60f)
        /** Getting stuck again this soon after a repair is no coincidence. */
        const val AGAIN_MS = 60_000L
        /** With a loose cable, the screens shouldn't keep going dark. */
        const val MANY = 6
        const val MANY_MS = 180_000L
        /** What Retroid's own 60 Hz switch stores. */
        const val RATE_60 = "60.0,60.0"
    }

    enum class Stage { SWITCHING, CONFIRM }

    /** A resolution change that is undone unless the user confirms it. */
    private class Pending(val key: String, val before: Mode?, val firmware: Mode?, var stage: Stage, var at: Long)

    private var pending: Pending? = null
    private var monitorId: Int? = null
    private var since = 0L
    private var settled = false
    /** What the notification says. It may be left over from an earlier helper, so the first tick always sets it. */
    private var noticed = false
    private var notice: MonitorInfo? = null
    private var lidChecks = 0
    private var undocked = false
    /** Only once per connection, so a rate the user picks meanwhile stays. */
    private var rateMatched = false
    /** The next connection is one this engine made, so stored settings are not applied a second time. */
    private var ownReconnect = false
    private var tries = 0
    private var silentSince: Long? = null
    /** This connection already showed something. */
    private var pictured = false
    /** Tried by itself only once until there is a picture again, because it turns the screens off. */
    private var revived = false
    private class Again(val mode: Mode?, val failed: Boolean)
    /** What to go back to once the monitor works again. */
    private var afterRevive: Again? = null
    private var revivedAt = -AGAIN_MS
    private var repairs = emptyList<Long>()
    /** Only once, in case the app is down for another reason. */
    private var appChecked = false
    /** True while the device's own screens may have to change when another app opens. */
    var remapped = false
        private set
    private var edid: Edid? = null
    private var notes = emptyList<String>()
    var error: String? = null
        private set
    @Volatile var state = "{}"
        private set

    private fun monitor() = device.screens().firstOrNull { it.external }
    private fun profile(key: String) = config.profiles[key] ?: Profile()
    /** Nothing is stored for this monitor and nothing should happen by itself. */
    private fun untouched(key: String) = (config.stock || !config.autoApply) && key !in config.profiles

    fun tick() = guard {
        val m = monitor()
        if (m?.id != monitorId) {
            // The driver gets stuck again with every plug. That says nothing about the format.
            if (m == null && (!ownReconnect || since >= revivedAt)) revivedAt = -AGAIN_MS
            device.clear()
            remapped = false
            undocked = m == null
            monitorId = m?.id
            since = device.now
            settled = false
            pictured = false
            lidChecks = 0
            edid = null
            if (!ownReconnect) { notes = emptyList(); error = null }
        }
        if (m != null && !settled && device.now - since >= SETTLE_MS) {
            settled = true
            edid = device.edid()
            onConnected(m)
        }
        // The firmware changes the lid setting around the same time, so look twice.
        if (lidChecks < LID_CHECKS.size && device.now - since >= LID_CHECKS[lidChecks] && !(m == null && ownReconnect)) {
            lidChecks++
            device.setLidSleep(m == null || config.lidSleep)
            if (undocked) { undocked = false; device.sleepIfLidClosed() }
        }
        // Unplugged by hand, or the new format made the monitor disappear.
        if (m == null && ownReconnect && device.now - since >= LOST_MS) { ownReconnect = false; undo() }
        pending?.let { if (device.now >= it.at) if (it.stage == Stage.SWITCHING) verify(it, monitor()) else undo() }
        if (settled) draw()
        watchOutput(monitor())
        if (!ownReconnect) notify(monitor())
        if (!ownReconnect && (m == null || settled)) matchRate(m)
        device.routeAudio(if (m == null || untouched(m.key)) Audio.AUTO else profile(m.key).audio)
        publish()
    }

    private fun watchOutput(m: Screen?) {
        if (m != null && !settled || device.screens().none { !it.external && it.on }) { silentSince = null; return }
        val dark = !device.panelsLit()
        if (!dark && (m == null || !m.on || device.sending())) {
            silentSince = null
            if (m == null || m.on) {
                pictured = m != null
                revived = false
                if (error == NO_PICTURE || error == DARK) error = null
            }
            if (m != null && m.on) checkFirmwareApp(m)
            return
        }
        val from = silentSince ?: device.now.also { silentSince = it }
        val new = !dark && !pictured
        if (if (new) device.now - since < SILENT_NEW_MS else device.now - from < SILENT_MS) return
        val handsOff = if (m == null) config.stock else pending != null || untouched(m.key)
        val many = repairs.size == MANY && device.now - repairs.first() < MANY_MS
        if (revived || many || handsOff || !device.canReconnect) error = if (dark) DARK else NO_PICTURE
        else if (dark) revive("One of the Duo's screens didn't turn on, so Duo Dock reset the screens.")
        else revive("The Duo wasn't sending a picture to the monitor, so Duo Dock reconnected it.", quick = true)
    }

    private fun checkFirmwareApp(m: Screen) {
        if (appChecked || pending != null || !device.canReconnect || untouched(m.key) || device.now - since < SILENT_MS) return
        appChecked = true
        if (!device.firmwareAppDown()) return
        notes = listOf("Retroid's settings app can't start with a monitor connected, so Duo Dock reconnected the monitor.")
        again(m)
    }

    private fun revive(note: String, quick: Boolean = false) {
        revived = true
        silentSince = null
        ownReconnect = monitor() != null
        settled = false
        error = null
        notes = listOf(note)
        val m = monitor()
        val mode = m?.let { profile(it.key).mode } ?: device.firmwareMode()
        repairs = repairs.takeLast(MANY - 1) + device.now
        val failed = device.now - revivedAt < AGAIN_MS
        publish()
        device.clear()
        if (!quick || m == null || failed || AutoFix.needsBottomOff(mode) || !device.relight(mode)) {
            if (m != null) afterRevive = Again(mode, failed)
            device.revive()
        }
        revivedAt = device.now
    }

    fun resetScreens() = guard { if (device.canReconnect) revive("The screens were reset.") }

    fun reconnectMonitor() = guard {
        if (!device.canReconnect) return@guard
        error = null
        notes = listOf("The monitor was reconnected.")
        again(monitor())
    }

    /** Connects again with the same format. */
    private fun again(m: Screen?) {
        val mode = m?.let { profile(it.key).mode } ?: device.firmwareMode()
        tries = 0
        if (m != null) switch(m, mode) else device.reconnect(mode, AutoFix.needsBottomOff(mode))
    }

    fun restartDisplays() = guard {
        if (!device.canReconnect) return@guard
        restoreRate()
        device.clear()
        device.restartDisplays()
    }

    /** With 120 Hz on the device and 60 on the monitor, 3DS games only reach 54 of 60 frames per second and stutter. */
    private fun matchRate(m: Screen?) {
        if (m == null || !config.matchRate || untouched(m.key) || (m.mode?.hz ?: 0f) > 61) return restoreRate()
        if (rateMatched) return
        rateMatched = true
        val now = device.refreshRate
        if (now.startsWith("60")) return
        // Saved first, so it can still be restored after a crash or an empty battery.
        config = config.copy(oldRate = now)
        device.save(config)
        device.refreshRate = RATE_60
    }

    fun restoreRate() {
        rateMatched = false
        val old = config.oldRate ?: return
        if (device.refreshRate == RATE_60) device.refreshRate = old
        config = config.copy(oldRate = null)
        device.save(config)
    }

    private fun name(m: Screen) = listOfNotNull(edid?.maker, edid?.name?.ifEmpty { null } ?: m.name).joinToString(" ")

    private fun notify(m: Screen?) {
        if (m != null && !settled) return
        val info = m?.let {
            val best = edid?.preferred
            MonitorInfo(name(m), listOfNotNull(m.mode?.label, best?.takeUnless { m.mode != null && it.sameAs(m.mode) }?.let { "The monitor prefers ${it.label}" })
                .joinToString(". "))
        }
        if (noticed && info == notice) return
        noticed = true
        notice = info
        device.notice(info)
    }

    private fun onConnected(m: Screen) {
        val own = ownReconnect
        ownReconnect = false
        if (!own) tries = 0
        val back = afterRevive
        afterRevive = null
        if (own && back != null && back.mode?.sameAs(m.mode) != true && device.sending()) {
            revived = false
            if (!back.failed) {
                tries = 0
                return switch(m, back.mode)
            }
            // It was this format that got the driver stuck.
            store(m.key, profile(m.key).copy(mode = m.mode))
            notes = notes + "The resolution stays at ${m.mode?.width} × ${m.mode?.height}, because the previous one failed twice."
        }
        if (untouched(m.key) || !own && !config.autoApply) return
        val p = profile(m.key)
        // Reconnecting again and again for a format that is not offered can leave the display driver stuck.
        val hopeless = tries > 0 && p.mode != null && m.modes.none(p.mode::sameAs)
        if (tries < TRIES && !hopeless && p.mode != null && !p.mode.sameAs(m.mode) && device.canReconnect) {
            switch(m, p.mode)
            return
        }
        rotate(m, p)
    }

    private fun switch(m: Screen, mode: Mode?) {
        if (device.canReconnect) {
            ownReconnect = true
            settled = false
            tries++
            publish()
            device.clear()
            device.reconnect(mode, AutoFix.needsBottomOff(mode))
        } else device.preferMode(m, mode)
    }

    private fun verify(p: Pending, m: Screen?) {
        if (device.canReconnect && !settled) { p.at = device.now + 500; return }
        val wanted = profile(p.key).mode
        val got = m?.mode
        val slower = wanted != null && got != null && !wanted.sameAs(got) && got.width == wanted.width && got.height == wanted.height
        if (slower) {
            store(p.key, profile(p.key).copy(mode = got))
            notes = notes + "This connection can't do ${Math.round(wanted!!.hz)} Hz at this resolution, so it runs at ${Math.round(got!!.hz)} Hz."
        }
        if ((wanted == null || slower || wanted.sameAs(got)) && device.sending()) {
            p.stage = Stage.CONFIRM
            p.at = device.now + CONFIRM_MS
        } else {
            undo()
            // With 4K the Duo's display driver can refuse too, whatever the hub and monitor support.
            if (wanted != null) error = "Couldn't switch to ${wanted.width} × ${wanted.height} at ${Math.round(wanted.hz)} Hz. " +
                "The Duo, the hub, the cable or the monitor doesn't support it."
        }
    }

    fun change(key: String, wanted: Profile) = guard {
        val old = profile(key)
        error = null
        notes = emptyList()
        val screens = device.screens()
        val m = screens.firstOrNull { it.external && it.key == key }
        if (m != null) edid = edid ?: device.edid()
        var next = wanted
        if (m != null && next.needsBottom && device.canReconnect) {
            if (AutoFix.needsBottomOff(next.mode) && old.mode != next.mode) {
                next = next.copy(view = if (next.view.usesBottom) View.TOP else next.view, topPanel = Panel.OWN)
                notes = listOf("4K only works with the bottom screen off, so only the top screen can be shown.")
            } else if (AutoFix.needsBottomOff(next.mode) || screens.any { !it.external && !it.on }) {
                next = next.copy(mode = AutoFix.best(m, edid, config.bad[key].orEmpty() + m.modes.filter(AutoFix::needsBottomOff)))
                notes = listOf("The bottom screen was off because of 4K. Switched to ${next.mode?.width} × ${next.mode?.height}.")
            }
        }
        store(key, next)
        if (m != null) {
            if (old.rotation != next.rotation) rotate(m, next)
            if (old.mode != next.mode && !(next.mode != null && next.mode.sameAs(m.mode))) {
                val p = pending?.takeIf { it.key == key }
                pending = Pending(key, if (p != null) p.before else old.mode, if (p != null) p.firmware else device.firmwareMode(),
                    Stage.SWITCHING, device.now + VERIFY_MS)
                tries = 0
                switch(m, next.mode)
            }
            draw()
        }
        publish()
    }

    fun autoFix() = guard {
        val m = monitor() ?: return@guard
        if (settled && !device.sending()) return@guard revive("The Duo wasn't sending a picture to the monitor, so Duo Dock reconnected it.")
        if (!device.panelsLit()) return@guard revive("One of the Duo's screens didn't turn on, so Duo Dock reset the screens.")
        // With 4K the bottom screen has to stay off.
        val woke = bottom()?.takeIf { it.on }?.let { b -> runCatching { device.wake(b) }.onFailure(device::log).getOrDefault(false) } ?: false
        edid = edid ?: device.edid()
        val r = AutoFix.run(m, edid, profile(m.key), config.bad[m.key].orEmpty())
        if (r.problems.isNotEmpty()) rotate(m, r.profile)
        change(m.key, r.profile)
        val problems = if (woke) r.problems + "The bottom screen was dark." else r.problems
        notes = problems.ifEmpty { listOf("No problems found.") } + notes
        publish()
    }

    private fun bottom() = device.screens().filter { !it.external }.getOrNull(1)

    fun turnOnBottom() = guard {
        val b = bottom() ?: return@guard
        val m = monitor()
        error = null
        if (!b.on && m != null && device.canReconnect) {
            edid = edid ?: device.edid()
            val mode = AutoFix.best(m, edid, config.bad[m.key].orEmpty() + (m.modes + AutoFix.hidden(m, edid)).filter(AutoFix::needsBottomOff))
            change(m.key, profile(m.key).copy(mode = mode))
            notes = listOf("The bottom screen was off because of 4K. Switched to ${mode?.width} × ${mode?.height}.")
        } else notes = listOf(if (device.wake(b)) "Turned the bottom screen on." else "The bottom screen is already on.")
        publish()
    }

    fun setKeepSecond(on: Boolean) = guard { config = config.copy(keepSecond = on); device.save(config); publish() }

    fun setLidSleep(on: Boolean) = guard { config = config.copy(lidSleep = on); lidChecks = 0; device.save(config); publish() }

    fun setMatchRate(on: Boolean) = guard { config = config.copy(matchRate = on); device.save(config); publish() }

    fun setAutoApply(on: Boolean) = guard { config = config.copy(autoApply = on); device.save(config); publish() }

    fun confirm() = guard {
        val p = pending
        if (p?.stage == Stage.CONFIRM) {
            pending = null
            // It works after all, so stop avoiding it.
            profile(p.key).mode?.let { ok -> setBad(p.key, config.bad[p.key].orEmpty().filterNot(ok::sameAs)) }
        }
        publish()
    }

    /** Only the resolution is undone. Layout choices made in the meantime stay. */
    fun undo() = guard {
        val p = pending ?: return@guard
        pending = null
        profile(p.key).mode?.let { tried -> setBad(p.key, config.bad[p.key].orEmpty().filterNot(tried::sameAs) + tried) }
        store(p.key, profile(p.key).copy(mode = p.before))
        val m = monitor()
        val back = p.before ?: p.firmware
        notes = listOf("Went back to the previous resolution.")
        if (m != null && m.key == p.key) switch(m, back)
        else if (m == null && device.canReconnect) device.reconnect(back, AutoFix.needsBottomOff(back))
        publish()
    }

    /** Back to how the device handles monitors without this app, which then stays out of the way. */
    fun restoreDefaults() = guard {
        pending = null
        error = null
        restoreRate()
        config = Config(autoApply = config.autoApply, keepSecond = false, stock = true)
        device.save(config)
        device.clear()
        device.routeAudio(Audio.AUTO)
        lidChecks = 0
        notes = listOf("Default display settings restored.")
        val m = monitor()
        if (m != null) {
            device.unlockRotation(m)
            switch(m, null)
        } else if (device.canReconnect) device.reconnect(null, false)
        publish()
    }

    private fun setBad(key: String, l: List<Mode>) { config = config.copy(bad = config.bad + (key to l)); device.save(config) }
    private fun store(key: String, p: Profile) { config = config.copy(profiles = config.profiles + (key to p), stock = false); device.save(config) }

    private fun rotate(m: Screen, p: Profile) =
        device.rotate(m, if (p.rotation >= 0) p.rotation else AutoFix.upright(m.installOrientation))

    private fun draw() {
        val screens = device.screens()
        val m = screens.firstOrNull { it.external } ?: return
        remapped = false
        if (m.id != monitorId || untouched(m.key)) return
        if (device.hasGamePicture(m)) {
            screens.take(3).forEach { device.draw(it, null) }
            remapped = true
            return
        }
        var p = profile(m.key)
        // The correction is known for the signal; a quarter turn swaps its sides.
        val signal = AutoFix.aspect(p, m.mode, edid)
        // The firmware's own mirroring can't correct a stretched picture.
        if (signal > 0f && p.view == View.SYSTEM) p = p.copy(view = View.TOP)
        val turned = m.mode != null && m.mode.width != m.mode.height && (m.mode.width > m.mode.height) != (m.width > m.height)
        val own = screens.filter { !it.external }.map { Source(it.id, it.width, it.height) }
        // Some emulators open their second screen on the monitor. Bring it back to where it belongs.
        val borrowed = config.keepSecond && own.size > 1 && device.hasSecondScreen(m)
        val sources = if (borrowed) listOf(own[0], Source.borrowed(m.id, m.width, m.height, own[1], device.secondScreenMargin(m))) else own
        if (borrowed && p.view == View.SYSTEM) p = p.copy(view = View.TOP)
        device.draw(m, Layout.compute(p.copy(panelAspect = if (signal > 0f && turned) 1 / signal else signal), sources, m.width, m.height).takeIf { p.view != View.SYSTEM })

        remapped = borrowed || p.topPanel != Panel.OWN || p.bottomPanel != Panel.OWN
        val normal = !remapped || device.atHome()
        val builtIn = screens.filter { !it.external }.take(2)
        builtIn.forEachIndexed { i, s -> device.draw(s, if (normal) null else Layout.panel(p, i, sources, own[i])) }
        // Touching the bottom screen's app takes the buttons away from the game, and with moved screens there may be no
        // way to touch the game to get them back.
        if (!normal && (device.focusedDisplay() ?: builtIn[0].id) != builtIn[0].id) device.focus(builtIn[0])
    }

    private fun guard(f: () -> Unit) {
        try { f() } catch (e: Throwable) {
            device.log(e)
            error = (e.cause ?: e).let { it.message ?: it.javaClass.simpleName }
            runCatching { publish() }
        }
    }

    private fun publish() {
        val screens = device.screens()
        val m = screens.firstOrNull { it.external }
        val o = JSONObject().put("config", config.toJson()).put("builtIn", screens.count { !it.external })
            .put("canReconnect", device.canReconnect).put("error", error ?: JSONObject.NULL).put("notes", JSONArray(notes))
        if (m != null) {
            val e = edid
            val modes = (if (device.canReconnect) AutoFix.hidden(m, e) else emptyList()) + m.modes
            o.put("monitor", JSONObject().put("key", m.key)
                .put("name", name(m))
                .put("wants", e?.preferred?.toJson() ?: JSONObject.NULL)
                .put("mode", m.mode?.toJson() ?: JSONObject.NULL)
                .put("modes", JSONArray(modes.map { it.toJson() })))
        }
        pending?.let { o.put("stage", it.stage.name).put("seconds", ((it.at - device.now + 999) / 1000).coerceAtLeast(0)) }
        if (pending == null && ownReconnect) o.put("stage", Stage.SWITCHING.name)
        state = o.toString()
    }
}
