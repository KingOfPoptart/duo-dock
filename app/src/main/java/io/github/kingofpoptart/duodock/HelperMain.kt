package io.github.kingofpoptart.duodock

import android.media.AudioDeviceInfo
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs outside the app through app_process, as root (firmware service) or shell (started over ADB).
 * It keeps working while the app is closed and exits when the app is uninstalled.
 */
object HelperMain {
    const val TAG = "DuoDock"
    private const val APP = "io.github.kingofpoptart.duodock"
    private const val LID = "lid_behavior"
    private val RATES = listOf("peak_refresh_rate", "min_refresh_rate")
    private const val TICK_MS = 700L
    private const val FAST_TICK_MS = 250L
    private const val STOPPED_CHECK_MS = 5000L

    private lateinit var handler: Handler
    private lateinit var apk: File
    private lateinit var ping: File
    private var appUid = -1
    private var lastPing = 0L
    private lateinit var engine: Engine

    @JvmStatic
    fun main(args: Array<String>) {
        apk = File(args[0])
        ping = File(args[1])
        appUid = args[2].toInt()
        Looper.prepareMainLooper()
        handler = Handler(Looper.getMainLooper())
        engine = Engine(AndroidDevice)
        Log.e(TAG, "helper started, uid=${Process.myUid()}")
        lastPing = ping.lastModified()
        // While Android is still starting, the app may not answer yet.
        for (i in 1..10) { engine.config = Config.parse(attach() ?: run { SystemClock.sleep(2000); null } ?: continue); break }
        AndroidDevice.recoverPort()
        handler.post(::tick)
        Looper.loop()
    }

    private fun callApp(method: String, extras: Bundle): Bundle? = try {
        Hidden.callProvider(HelperProvider.AUTHORITY, method, extras)
    } catch (e: Throwable) {
        Log.e(TAG, "could not reach the app", e)
        null
    }

    private fun attach() = callApp(HelperProvider.ATTACH, Bundle().apply { putBinder("binder", binder) })?.getString("config")

    private fun tick() {
        if (!apk.exists()) stop()
        val p = ping.lastModified()
        if (p != lastPing) { lastPing = p; attach() }
        keepStartable()
        engine.tick()
        handler.postDelayed(::tick, if (engine.remapped) FAST_TICK_MS else TICK_MS)
    }

    private var nextStoppedCheck = 0L
    /**
     * Retroid's launcher force-stops an app that is swiped away. Android then no longer tells it about a restart or an
     * update, so it wouldn't start until someone opens it.
     */
    private fun keepStartable() {
        val now = SystemClock.elapsedRealtime()
        if (now < nextStoppedCheck || !engine.config.autoApply) return
        nextStoppedCheck = try {
            if (Hidden.unstop(APP)) Log.i(TAG, "the app was force-stopped, made it startable again")
            now + STOPPED_CHECK_MS
        } catch (e: Exception) { Log.e(TAG, "could not check whether the app is stopped", e); Long.MAX_VALUE }
    }

    /** Android restarted without the device, so this process has lost its connections to it. */
    private fun relaunch(first: String = ""): Nothing {
        ProcessBuilder("setsid", "sh", "-c", "$first sleep 8; until [ \"$(getprop init.svc.bootanim)\" = stopped ]; do sleep 1; done; " +
            "for i in $(seq 60); do [ -f ${ping.parent}/start.sh ] && break; sleep 1; done; sleep 3; sh ${ping.parent}/start.sh").start()
        SystemClock.sleep(500)
        exitProcess(0)
    }

    private fun stop() { AndroidDevice.clear(); runCatching { engine.restoreRate() }; runCatching { AndroidDevice.routeAudio(Audio.AUTO) }; exitProcess(0) }

    private val binder = object : IHelper.Stub() {
        private fun post(f: () -> Unit) {
            check()
            handler.post(f)
        }
        private fun check() {
            val uid = Binder.getCallingUid()
            if (uid != appUid && uid != Process.myUid()) throw SecurityException("uid $uid")
        }
        override fun getState(): String { check(); return engine.state }
        override fun setAutoApply(on: Boolean) = post { engine.setAutoApply(on) }
        override fun apply(monitorKey: String, profileJson: String) {
            val p = Profile.from(JSONObject(profileJson))
            post { engine.change(monitorKey, p) }
        }
        override fun autoFix() = post { engine.autoFix() }
        override fun confirm() = post { engine.confirm() }
        override fun undo() = post { engine.undo() }
        override fun setKeepSecond(on: Boolean) = post { engine.setKeepSecond(on) }
        override fun setLidSleep(on: Boolean) = post { engine.setLidSleep(on) }
        override fun setMatchRate(on: Boolean) = post { engine.setMatchRate(on) }
        override fun turnOnBottom() = post { engine.turnOnBottom() }
        override fun reconnectMonitor() = post { engine.reconnectMonitor() }
        override fun resetScreens() = post { engine.resetScreens() }
        override fun restartDisplays() = post { engine.restartDisplays() }
        override fun getDriver(): String { check(); return AndroidDevice.driver() }
        override fun restoreDefaults() = post { engine.restoreDefaults() }
        override fun stop() = post { HelperMain.stop() }
    }

    private object AndroidDevice : Device {
        private const val DP = "persist.vendor.dp"
        private val MONITOR_OUTPUTS = listOf(AudioDeviceInfo.TYPE_HDMI)
        private val HEADPHONES = listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        override val now get() = SystemClock.elapsedRealtime()
        override fun screens() = Hidden.screens()

        /** /sys/class/drm/card0-DP-1 or similar. */
        private val port: File? by lazy {
            File("/sys/class/drm").listFiles().orEmpty().firstOrNull { it.name.contains("-DP-") && File(it, "status").exists() }
        }

        override fun edid(): Edid? = port?.let { runCatching { Edid.parse(File(it, "edid").readBytes()) }.getOrNull() }

        override val canReconnect get() = Process.myUid() == 0 && port != null && Hidden.prop("$DP.select").isNotEmpty()

        override fun firmwareMode(): Mode? = if (Hidden.prop("$DP.select") != "1") null else runCatching {
            Mode(Hidden.prop("$DP.hdisplay").toInt(), Hidden.prop("$DP.vdisplay").toInt(), Hidden.prop("$DP.fps").toFloat())
        }.getOrNull()

        /** The value Retroid's own settings store with a 4K output. */
        private fun bottomOffWithMonitor(on: Boolean) = Hidden.setProp("persist.sys.dp_secondary_off", if (on) "1" else "0")
        private fun plug(on: Boolean) = File(port, "status").writeText(if (on) "detect" else "off")

        /** A helper that was stopped in the middle of [reconnect] leaves the port off, and one in [relight] the top screen. */
        fun recoverPort() {
            if (canReconnect && File(port, "status").readText().trim() == "disconnected") plug(true)
            if (canReconnect && !panelsLit()) trying("cmd display power-reset 0")
        }

        override fun sending() = runCatching { File(port, "enabled").readText().trim() != "disabled" }.getOrDefault(true)

        override fun panelsLit(): Boolean {
            val lit = screens().filter { !it.external }.withIndex().none { (i, s) ->
                s.on && runCatching { File(port!!.parentFile, "${port!!.name.substringBefore('-')}-DSI-${i + 1}/dpms").readText().trim() == "Off" }.getOrDefault(false)
            }
            return lit || lidClosed()
        }

        private const val DRIVER = "/sys/kernel/debug/drm_dp"
        private fun link(): Link? = runCatching {
            if (!sending()) return null // the file keeps the last connection
            val b = ByteArray(4096)
            Link.parse(File("$DRIVER/dp_debug").inputStream().use { String(b, 0, it.read(b).coerceAtLeast(0)) })
        }.getOrNull()

        /** For people looking for the cause of a problem. */
        fun driver(): String {
            val dir = port?.parentFile ?: return "Not available"
            val card = port!!.name.substringBefore('-')
            fun read(f: String) = runCatching { File(dir, f).readText().trim() }.getOrDefault("?")
            val l = link()
            return listOf(
                "Monitor: ${read("${port!!.name}/status")}, output ${read("${port!!.name}/enabled")}",
                if (l == null) "Signal: none" else "Signal: ${l.resolution}, ${l.bpp} bpp" + if (l.compressed) ", compressed" else "",
                if (l == null) "Cable: not in use" else "Cable: ${l.lanes} lanes, ${"%.1f".format(java.util.Locale.ROOT, l.lanes * l.laneKbit / 1e6)} Gbit/s, " +
                    "needs ${"%.1f".format(java.util.Locale.ROOT, l.clockKhz * l.bpp / 1e6)}",
                "Duo screens: top ${read("$card-DSI-1/dpms")}, bottom ${read("$card-DSI-2/dpms")}",
            ).joinToString("\n")
        }

        /**
         * The driver compresses the picture of a monitor that was just plugged in, with hardware that only the top screen
         * can free. The second connection is uncompressed and works next to the top screen.
         */
        override fun relight(m: Mode?): Boolean {
            val card = port!!.name.substringBefore('-')
            val top = File(port!!.parentFile, "$card-DSI-1/dpms")
            fun until(ms: Long, what: () -> Boolean): Boolean {
                val end = now + ms
                while (now < end) { if (what()) return true; SystemClock.sleep(50) }
                return what()
            }
            fun connect(f: Mode?): Boolean {
                plug(false)
                until(3000) { !File(port, "enabled").readText().startsWith("enabled") && !monitorOn(screens()) }
                SystemClock.sleep(400)
                fixFormat(f)
                plug(true)
                val on = until(4000) { File(port, "enabled").readText().startsWith("enabled") && monitorOn(screens()) }
                SystemClock.sleep(800)
                return on
            }
            try {
                plug(false)
                startFirmwareApp()
                trying("cmd display power-off 0")
                if (!until(2000) { top.readText().trim() == "Off" }) return false
                bottomOffWithMonitor(false)
                connect(Engine.SAFE)
                if (!connect(m)) return false
            } finally {
                plug(true)
                trying("cmd display power-reset 0")
            }
            return until(3000) { top.readText().trim() == "On" && sending() }
        }

        /** The format matters, see [Engine.SAFE], and so does connecting while the built-in screens hold no hardware. */
        override fun revive() {
            try {
                plug(false)
                waitFor { !monitorOn(it) }
                SystemClock.sleep(1000)
                startFirmwareApp()
                sh("input", "keyevent", "KEYCODE_SLEEP")
                SystemClock.sleep(3000)
                fixFormat(Engine.SAFE)
                bottomOffWithMonitor(false)
                plug(true)
                SystemClock.sleep(4000)
            } finally {
                plug(true)
                sh("input", "keyevent", "KEYCODE_WAKEUP")
            }
            SystemClock.sleep(1500)
            waitFor { monitorOn(it) && panelsLit() }
        }

        private fun fixFormat(m: Mode?) {
            if (m != null) {
                Hidden.setProp("$DP.hdisplay", "${m.width}")
                Hidden.setProp("$DP.vdisplay", "${m.height}")
                Hidden.setProp("$DP.fps", "${Math.round(m.hz)}")
            }
            Hidden.setProp("$DP.select", if (m != null) "1" else "0")
        }

        private const val FIRMWARE_APP = "com.rp.settings"
        private val hasFirmwareApp by lazy { trying("pm path $FIRMWARE_APP").isNotBlank() }
        /** While it keeps crashing, there is a new process every time, or an old one behind Android's message. */
        override fun firmwareAppDown(): Boolean {
            if (!hasFirmwareApp) return false
            val pid = trying("pidof $FIRMWARE_APP").trim()
            SystemClock.sleep(400)
            return pid.isEmpty() || trying("pidof $FIRMWARE_APP").trim() != pid || Hidden.crashed(FIRMWARE_APP)
        }
        /** A request for its provider starts it, even after Android gave up on it. */
        private fun startFirmwareApp() {
            if (!firmwareAppDown()) return
            try { Hidden.startProvider("com.ro.settings") } catch (e: Exception) { log(e) }
            repeat(5) { if (!firmwareAppDown()) return }
        }

        override fun restartDisplays() {
            relaunch("echo off > $port/status; sleep 1; setprop ctl.restart vendor.qti.hardware.display.composer;")
        }

        private fun waitFor(what: (List<Screen>) -> Boolean): Boolean {
            repeat(40) { if (what(screens())) return true; SystemClock.sleep(200) }
            return false
        }
        private fun bottomOn(l: List<Screen>) = l.none { !it.external && !it.on }
        private fun monitorOn(l: List<Screen>) = l.any { it.external }

        override fun reconnect(m: Mode?, bottomOff: Boolean) {
            fixFormat(m)
            if (!monitorOn(screens())) {
                bottomOffWithMonitor(bottomOff)
                plug(true)
                return
            }
            try {
                if (bottomOff) {
                    // The firmware chooses the format while connecting, so the bottom screen has to be off by then.
                    if (bottomOn(screens())) {
                        bottomOffWithMonitor(true)
                        cycle { waitFor { !monitorOn(it) } }
                        waitFor { !bottomOn(it) }
                    }
                    bottomOffWithMonitor(false) // keeps it off through the next disconnect
                    cycle { waitFor { !monitorOn(it) } }
                } else {
                    bottomOffWithMonitor(true) // makes the disconnect turn it back on
                    cycle {
                        waitFor { !monitorOn(it) && bottomOn(it) }
                        bottomOffWithMonitor(false)
                    }
                }
            } finally {
                bottomOffWithMonitor(bottomOff)
            }
        }

        private fun cycle(between: () -> Unit) {
            try { plug(false); between(); SystemClock.sleep(1000); startFirmwareApp() } finally { plug(true) }
            waitFor(::monitorOn)
        }

        override fun preferMode(s: Screen, m: Mode?) = Hidden.preferMode(s, m)

        override fun rotate(s: Screen, rotation: Int) {
            sh("wm", "fixed-to-user-rotation", "-d", "${s.id}", "enabled")
            sh("wm", "user-rotation", "-d", "${s.id}", "lock", "$rotation")
        }

        override fun unlockRotation(s: Screen) {
            sh("wm", "fixed-to-user-rotation", "-d", "${s.id}", "default")
            sh("wm", "user-rotation", "-d", "${s.id}", "free")
        }

        /** What was routed last. null at the start, because an earlier helper may have left a route behind. */
        private var routed: String? = null

        override fun routeAudio(a: Audio) {
            val target = when (a) {
                Audio.AUTO -> null
                Audio.MONITOR -> Hidden.audioOutput(MONITOR_OUTPUTS)
                // Headphones count as the device's own sound.
                Audio.HANDHELD -> Hidden.audioOutput(HEADPHONES) ?: Hidden.audioOutput(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
            }
            val id = target?.let { "${it.type}:${it.address}" } ?: ""
            if (id == routed) return
            routed = id
            Hidden.routeAudio(target)
        }

        private val windows by lazy { WindowWatch().also { it.start() } }
        private var edges: EdgeWatch? = null

        override fun hasSecondScreen(s: Screen) = windows.misplaced(s.id).also { if (!it) stopEdges() }
        override fun hasGamePicture(s: Screen) = s.id in windows.presentations && !windows.misplaced(s.id)
        override fun secondScreenMargin(s: Screen): Float? {
            if (edges?.displayId != s.id) { stopEdges(); edges = EdgeWatch(s.id) }
            return edges!!.margin(s.width, s.height, now)
        }

        private fun stopEdges() { edges?.close(); edges = null }

        /** For commands that may fail. */
        private fun trying(cmd: String) = sh("sh", "-c", "$cmd 2>/dev/null; true")
        private fun sh(vararg cmd: String): String {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(5, TimeUnit.SECONDS) || p.exitValue() != 0) error("${cmd.joinToString(" ")}: $out")
            return out
        }

        private val compositors = mutableMapOf<Int, Compositor>()
        private val panels = mutableMapOf<Int, PanelSurface>()

        override fun draw(out: Screen, tiles: List<Tile>?) {
            if (tiles == null) {
                compositors.remove(out.id)?.clear()
                panels.remove(out.id)?.close()
                return
            }
            compositors.getOrPut(out.id) {
                Compositor(if (out.external) null else panels.getOrPut(out.id) { PanelSurface(out.id) }.surface)
            }.show(out, tiles)
        }

        override fun clear() {
            compositors.values.forEach { it.clear() }
            compositors.clear()
            panels.values.forEach { it.close() }
            panels.clear()
            stopEdges()
        }

        override fun focusedDisplay() = if (windows.keyboard) null else Hidden.focusedDisplay()
        override fun focus(s: Screen) = Hidden.focus(s.id)
        override fun atHome() = Hidden.frontTask(0).let { (pkg, home) -> home || pkg == APP }
        override fun setLidSleep(on: Boolean) {
            val want = if (on) "1" else "0"
            if (sh("cmd", "settings", "get", "global", LID).trim() != want) sh("cmd", "settings", "put", "global", LID, want)
        }
        private fun lidClosed() = "mLidState=LID_CLOSED" in sh("dumpsys", "window", "displays")
        override fun sleepIfLidClosed() {
            if (lidClosed()) sh("input", "keyevent", "KEYCODE_SLEEP")
        }
        override var refreshRate: String
            get() = RATES.joinToString(",") { sh("cmd", "settings", "get", "system", it).trim() }
            set(v) = RATES.zip(v.split(",")).forEach { (key, hz) ->
                if (hz == "null") sh("cmd", "settings", "delete", "system", key) else sh("cmd", "settings", "put", "system", key, hz)
            }
        override fun wake(s: Screen): Boolean {
            // Retroid's Dual Screen Assistant switches the backlight off in its "top screen only" mode.
            val power = File("/sys/class/backlight/panel1-backlight/bl_power")
            fun dark() = runCatching { power.readText().trim() != "0" }.getOrDefault(false)
            val wasDark = dark()
            if (wasDark) {
                // It also ties the buttons to the top screen in that mode.
                for (key in listOf("dual_screen_display_mode", "screen_focus_lock", "enable_system_key_focus_lock"))
                    sh("cmd", "settings", "put", "system", key, "0")
                SystemClock.sleep(1000)
                if (dark()) power.writeText("0")
            }
            // Some home screen apps can leave an empty page there.
            val black = showsOnlyBlack(s)
            if (black) sh("input", "-d", "${s.id}", "keyevent", "KEYCODE_HOME")
            return wasDark || black
        }

        /** A new mirror is empty at first, so this takes a real screenshot. */
        private fun showsOnlyBlack(s: Screen): Boolean {
            val p = ProcessBuilder("screencap", "-d", s.key.substringAfter(':')).redirectError(File("/dev/null")).start()
            val raw = p.inputStream.use { it.readBytes() }
            return p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0 && isBlack(raw, s.width * s.height)
        }
        override fun notice(info: MonitorInfo?) {
            callApp(HelperProvider.NOTICE, Bundle().apply { if (info != null) { putString("name", info.name); putString("text", info.text) } })
        }
        override fun save(c: Config) {
            callApp(HelperProvider.SAVE, Bundle().apply { putString("config", c.toJson().toString()) })
        }
        override fun log(e: Throwable) {
            Log.e(TAG, "engine", e)
            if (generateSequence(e) { it.cause }.any { it.javaClass.simpleName.startsWith("DeadSystem") }) relaunch()
        }
    }
}
