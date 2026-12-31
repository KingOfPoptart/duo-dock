package io.github.kingofpoptart.duodock

/** Builds a valid EDID: base block plus a CTA block with the given video codes. */
fun edid(w: Int, h: Int, hz: Int, cmW: Int, cmH: Int, vics: List<Int> = emptyList(), name: String = "TEST TV"): ByteArray {
    val b = ByteArray(256)
    fun put(i: Int, v: Int) { b[i] = v.toByte() }
    for (i in 1..6) put(i, 0xff)
    put(8, 0x50); put(9, 0xb4) // "TET"... any valid maker id
    put(18, 1); put(19, 3); put(21, cmW); put(22, cmH)
    val hb = 160
    val vb = 40
    val clock = Math.round((w + hb).toLong() * (h + vb) * hz / 10_000.0).toInt()
    val o = 54
    put(o, clock and 255); put(o + 1, clock shr 8)
    put(o + 2, w and 255); put(o + 3, hb); put(o + 4, (w shr 8) shl 4)
    put(o + 5, h and 255); put(o + 6, vb); put(o + 7, (h shr 8) shl 4)
    put(o + 17, 0x1a)
    put(72 + 3, 0xfc)
    "$name\n".padEnd(13).take(13).forEachIndexed { i, c -> put(77 + i, c.code) }
    put(126, 1)
    put(128, 2); put(129, 3); put(130, 4 + 1 + vics.size)
    put(132, (2 shl 5) or vics.size)
    vics.forEachIndexed { i, v -> put(133 + i, v) }
    for (s in listOf(0, 128)) put(s + 127, -(0..126).sumOf { b[s + it].toInt() and 255 } and 255)
    return b
}

data class FakeMonitor(
    val key: String,
    val edid: ByteArray?,
    /** What the link can carry while the bottom screen is on. */
    val modes: List<Mode>,
    /** What the firmware picks when left alone. */
    val adaptive: Mode = modes.first(),
    /** Formats that also need the bottom screen off. */
    val wide: List<Mode> = emptyList(),
)

/** A Duo with the behaviour measured on firmware 1.0.0.157. */
class FakeDuo(override val canReconnect: Boolean = true, private val liveSwitch: Boolean = false, private var output: Mode? = null) : Device {
    override var now = 1000L
    private var nextId = 23
    private var monitor: FakeMonitor? = null
    private var id = 0
    private var mode: Mode? = null
    private var rotation = 0
    var bottomOn = true
    var reconnects = 0
    /** How many connections come up with the wrong refresh rate, as seen now and then on the real thing. */
    var flaky = 0
    var rotationLocked = false
    /** A format that makes the monitor disappear completely. */
    var dropsOut: Mode? = null
    private var dropped: FakeMonitor? = null
    var drawn = emptyList<Tile>()
    var saved = Config()
    val errors = mutableListOf<Throwable>()

    /** The firmware only switches this when it sees a monitor come or go. */
    var lidSleeps = true
    val notices = mutableListOf<MonitorInfo?>()
    override fun notice(info: MonitorInfo?) { notices += info }
    var lidClosed = false
    var asleep = false
    override fun setLidSleep(on: Boolean) { lidSleeps = on }
    override fun sleepIfLidClosed() { if (lidClosed) asleep = true }

    override var refreshRate = "120.0,120.0"
    /** The backlight is off or an app shows only black, while Android considers the screen on. */
    var bottomDark = false
    override fun wake(s: Screen): Boolean {
        check(s.id == 2 && s.on)
        return bottomDark.also { bottomDark = false }
    }

    fun plug(m: FakeMonitor) {
        lidSleeps = false
        monitor = m
        id = nextId++ // the firmware gives a new id on every connection
        rotation = 0
        mode = offered().find { output != null && it.sameAs(output) }
            ?: offered().find { it.width == output?.width && it.height == output?.height } ?: m.adaptive
        if (jams?.sameAs(mode) == true) stuck = true
        if (output != null && flaky > 0) { flaky--; mode = mode!!.copy(hz = 50f) }
    }

    private fun offered() = monitor!!.let { if (bottomOn) it.modes else it.wide + it.modes }
    fun unplug() { monitor = null; mode = null; bottomOn = true }
    fun replug() { val m = monitor!!; unplug(); m.let(::plug) }
    val currentMode get() = mode
    val out get() = screens().last()

    /** The turn that ends up on the glass, in quarter turns. */
    val seenRotation get() = (install + rotation) % 4
    private val install get() = mode!!.let { if (it.width < it.height) 3 else 0 }

    override fun screens(): List<Screen> {
        val builtIn = listOf(
            Screen(0, "top", "Built-in Screen", false, true, 1920, 1080, 1, 0, 0, Mode(1080, 1920, 120f), emptyList()),
            Screen(2, "bottom", "Built-in Screen#2", false, bottomOn, 1280, 960, 0, 0, 2, Mode(1280, 960, 120f), emptyList()),
        )
        val m = monitor ?: return builtIn
        val c = mode!!
        val side = seenRotation % 2 == 1
        return builtIn + Screen(id, m.key, "HDMI Screen", true, true, if (side) c.height else c.width, if (side) c.width else c.height,
            rotation, install, id, c, offered())
    }

    override fun edid() = monitor?.edid?.let(Edid::parse)
    override fun firmwareMode() = output
    /** The display driver is stuck: the monitor is listed but gets nothing. */
    var stuck = false
    override fun sending() = !stuck
    var revives = 0
    var reviveHelps = true
    var relights = 0
    /** Off by default, so that tests get to the full reset. */
    var relightHelps = false
    override fun relight(m: Mode?): Boolean {
        relights++; now += 5000
        if (!relightHelps) return false
        stuck = false; output = m; replug()
        return true
    }
    /** The driver left a built-in screen off. */
    var panelDark = false
    override fun panelsLit() = !panelDark
    /** A format that gets the driver stuck. */
    var jams: Mode? = null
    /** Retroid's settings app crashed at startup. */
    var appDown = false
    var appStarts = true
    override fun firmwareAppDown() = appDown
    var restarts = 0
    override fun restartDisplays() { restarts++ }
    override fun revive() { revives++; now += 9000; if (reviveHelps) { stuck = false; panelDark = false }; if (monitor != null) { output = Engine.SAFE; replug() } }
    override fun reconnect(m: Mode?, bottomOff: Boolean) {
        check(canReconnect)
        reconnects++
        if (appStarts) appDown = false
        now += 4000
        output = m
        dropped?.let { dropped = null; plug(it) }
        val same = monitor ?: return
        bottomOn = !bottomOff
        if (dropsOut?.sameAs(m) == true) { dropped = same; unplug(); return }
        plug(same)
    }
    override fun preferMode(s: Screen, m: Mode?) {
        if (liveSwitch) mode = m?.let { w -> monitor!!.modes.find(w::sameAs) } ?: monitor!!.adaptive
    }
    override fun rotate(s: Screen, rotation: Int) { this.rotation = rotation; rotationLocked = true }
    override fun unlockRotation(s: Screen) { rotation = 0; rotationLocked = false }
    var home = false
    /** What Duo Dock put on the built-in screens, by display. Missing means the normal picture. */
    val panels = mutableMapOf<Int, List<Tile>>()
    override fun draw(out: Screen, tiles: List<Tile>?) {
        if (out.external) drawn = tiles.orEmpty()
        else if (tiles == null) panels.remove(out.id)
        else panels[out.id] = tiles
    }
    override fun atHome() = home
    /** The display that gets the buttons. */
    var focused = 0
    var typing = false
    override fun focusedDisplay() = focused.takeIf { !typing }
    override fun focus(s: Screen) { focused = s.id }
    override fun clear() { drawn = emptyList(); panels.clear() }
    var audio: Audio? = null
    /** A game that opens its second screen on the monitor, as some 3DS emulators do. */
    var gameOnMonitor = false
    override fun routeAudio(a: Audio) { audio = a }
    var margin: Float? = null
    override fun secondScreenMargin(s: Screen) = margin
    var gameOnTv = false
    /** A DS game with its second screen on the Duo's bottom display. That window can't take the buttons. */
    var gameOnBottom = false
    override fun hasGamePicture(s: Screen): Boolean {
        val copied = gameOnBottom && s.external && drawn.any { it.source.displayId == 2 }
        return s.external && gameOnTv || copied && Presentation.matches(2037, 10_123, Presentation.CLONE)
    }

    /** Where a touch ends up. */
    data class Hit(val display: Int, val x: Float, val y: Float)

    /** Touches a built-in screen. Android passes it to the original of a copy. Black areas of a layout swallow it. */
    fun touch(display: Int, x: Float, y: Float): Hit? {
        val tiles = panels[display]
        if (tiles == null) {
            if (display == 0 || !gameOnBottom) focused = display
            return Hit(display, x, y)
        }
        val t = tiles.lastOrNull { x >= it.x && y >= it.y && x < it.x + it.width && y < it.y + it.height } ?: return null
        // A game's second window can't take the buttons, any other app on the bottom display does.
        if (t.source.displayId == 0) focused = 0 else if (t.source.displayId == 2 && !gameOnBottom) focused = 2
        return Hit(t.source.displayId, t.source.left + (x - t.x) / t.width * t.source.width, (y - t.y) / t.height * t.source.height)
    }
    override fun hasSecondScreen(s: Screen) = gameOnMonitor && s.external
    override fun save(c: Config) { saved = c }
    override fun log(e: Throwable) { errors += e }
}

fun Engine.run(d: FakeDuo, ms: Long) {
    val end = d.now + ms
    while (d.now < end) { d.now += 700; tick() }
}
