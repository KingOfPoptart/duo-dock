package io.github.kingofpoptart.duodock

import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.content.AttributionSource
import android.content.ComponentName
import android.view.Display
import android.view.InputMonitor
import android.view.InputWindowHandle
import android.view.SurfaceControl
import java.lang.reflect.Method

/** Platform calls that are not in the public SDK. Only the helper process may use these. */
object Hidden {
    private fun find(c: Class<*>, name: String, argc: Int): Method {
        var k: Class<*>? = c
        while (k != null) {
            k.declaredMethods.firstOrNull { it.name == name && it.parameterCount == argc }?.let { it.isAccessible = true; return it }
            k = k.superclass
        }
        c.methods.firstOrNull { it.name == name && it.parameterCount == argc }?.let { return it }
        throw NoSuchMethodException("${c.name}.$name/$argc")
    }

    private fun call(o: Any, name: String, vararg a: Any?): Any? = find(o.javaClass, name, a.size).invoke(o, *a)
    private fun static(c: String, name: String, vararg a: Any?): Any? = find(Class.forName(c), name, a.size).invoke(null, *a)
    private fun field(o: Any, name: String): Any? = o.javaClass.getField(name).get(o)

    fun prop(name: String): String = static("android.os.SystemProperties", "get", name) as String
    fun setProp(name: String, value: String) { static("android.os.SystemProperties", "set", name, value) }

    // --- Displays ---

    private val displayManager by lazy { static("android.hardware.display.DisplayManagerGlobal", "getInstance")!! }

    fun screens(): List<Screen> {
        val ids = call(displayManager, "getDisplayIds") as IntArray
        return ids.sorted().mapNotNull { id ->
            val i = call(displayManager, "getDisplayInfo", id) ?: return@mapNotNull null
            val type = field(i, "type") as Int
            if (type != 1 && type != 2) return@mapNotNull null // INTERNAL, EXTERNAL
            @Suppress("UNCHECKED_CAST")
            val raw = (field(i, "supportedModes") as Array<Display.Mode>).toList()
            val current = field(i, "modeId") as Int
            fun conv(m: Display.Mode) = Mode(m.physicalWidth, m.physicalHeight, m.refreshRate)
            Screen(
                id, field(i, "uniqueId") as String, field(i, "name") as String, type == 2,
                field(i, "state") as Int == Display.STATE_ON,
                field(i, "logicalWidth") as Int, field(i, "logicalHeight") as Int, field(i, "rotation") as Int,
                field(i, "installOrientation") as Int,
                field(i, "layerStack") as Int, raw.find { it.modeId == current }?.let(::conv), raw.map(::conv),
            )
        }
    }

    /** null clears the preference. */
    fun preferMode(s: Screen, m: Mode?) {
        val info = call(displayManager, "getDisplayInfo", s.id) ?: return
        @Suppress("UNCHECKED_CAST")
        val raw = field(info, "supportedModes") as Array<Display.Mode>
        val target = m?.let { w -> raw.find { w.sameAs(Mode(it.physicalWidth, it.physicalHeight, it.refreshRate)) } }
        call(displayManager, "setUserPreferredDisplayMode", s.id, target)
    }

    // --- Sound ---

    private val audio by lazy { static("android.media.AudioManager", "getService")!! }

    /** The first connected output of these types, in this order. */
    fun audioOutput(types: List<Int>): AudioDeviceInfo? {
        @Suppress("UNCHECKED_CAST")
        val all = static("android.media.AudioManager", "getDevicesStatic", AudioManager.GET_DEVICES_OUTPUTS) as Array<AudioDeviceInfo>
        return types.firstNotNullOfOrNull { t -> all.find { it.type == t } }
    }

    /** Sends games, media, alerts and touch sounds to this output. null leaves the choice to Android. */
    fun routeAudio(to: AudioDeviceInfo?) {
        val usages = listOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_NOTIFICATION,
            AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).map { AudioAttributes.Builder().setUsage(it).build() }
        val strategies = (call(audio, "getAudioProductStrategies") as List<*>).filterNotNull()
            .filter { s -> usages.any { call(s, "supportsAudioAttributes", it) as Boolean } }.map { call(it, "getId") as Int }
        val device = to?.let {
            Class.forName("android.media.AudioDeviceAttributes").getConstructor(AudioDeviceInfo::class.java).newInstance(it)
        }
        for (s in strategies) {
            if (device != null) call(audio, "setPreferredDevicesForStrategy", s, listOf(device))
            else call(audio, "removePreferredDevicesForStrategy", s)
        }
    }

    // --- Input ---

    private val input by lazy { static("android.hardware.input.InputManagerGlobal", "getInstance")!! }

    /** Sees every touch on a display and can take a gesture away from the apps below. */
    fun touchMonitor(displayId: Int) = call(input, "monitorGestureInput", "duodock", displayId) as InputMonitor

    // --- Tasks ---

    private val tasks by lazy { static("android.app.ActivityTaskManager", "getService")!! }

    /** Package of the app in front on a display, and whether that is the home screen. */
    fun frontTask(displayId: Int): Pair<String?, Boolean> {
        val t = (call(tasks, "getAllRootTaskInfosOnDisplay", displayId) as List<*>).firstOrNull { it != null && field(it, "visible") as Boolean }
            ?: return null to true
        return (field(t, "topActivity") as ComponentName?)?.packageName to (field(t, "topActivityType") as Int == 2)
    }

    fun focusedDisplay() = call(tasks, "getFocusedRootTaskInfo")?.let { field(it, "displayId") as Int }

    /** Sends buttons and keys to the app in front on this display. */
    fun focus(displayId: Int) { call(tasks, "focusTopTask", displayId) }

    // --- Layers ---

    private val windowManager by lazy { static("android.view.WindowManagerGlobal", "getWindowManagerService")!! }

    fun mirror(displayId: Int): SurfaceControl {
        val sc = SurfaceControl::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val ok = call(windowManager, "mirrorDisplay", displayId, sc) as Boolean
        check(ok && sc.isValid) { "mirrorDisplay($displayId) failed" }
        return sc
    }

    /** A small picture of a layer. */
    fun thumbnail(sc: SurfaceControl, w: Int, h: Int, scale: Float): Bitmap? {
        val shot = static("android.window.ScreenCapture", "captureLayers", sc, Rect(0, 0, w, h), scale) ?: return null
        (call(shot, "getHardwareBuffer") as HardwareBuffer).use {
            return (call(shot, "asBitmap") as Bitmap?)?.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    fun layer(name: String, parent: SurfaceControl?, color: Boolean): SurfaceControl {
        val b = SurfaceControl.Builder().setName(name)
        call(b, if (color) "setColorLayer" else "setContainerLayer")
        if (parent != null) b.setParent(parent)
        return b.build()
    }

    fun SurfaceControl.Transaction.stack(sc: SurfaceControl, layerStack: Int) { call(this, "setLayerStack", sc, layerStack) }
    fun SurfaceControl.Transaction.scale(sc: SurfaceControl, x: Float, y: Float) { call(this, "setMatrix", sc, x, 0f, 0f, y) }
    fun SurfaceControl.Transaction.color(sc: SurfaceControl, rgb: FloatArray) { call(this, "setColor", sc, rgb) }
    fun SurfaceControl.Transaction.crop(sc: SurfaceControl, w: Int, h: Int) { call(this, "setWindowCrop", sc, w, h) }
    /**
     * Makes a layer swallow touches within its crop. Without it they reach the hidden app below, which then also
     * takes the buttons away from the game.
     */
    fun SurfaceControl.Transaction.swallowTouches(sc: SurfaceControl, displayId: Int) {
        call(this, "setInputWindowInfo", sc, InputWindowHandle(null, displayId).apply {
            name = "DuoDock cover"
            ownerPid = Process.myPid()
            ownerUid = Process.myUid()
            layoutParamsType = 2022 // TYPE_INPUT_CONSUMER
            inputConfig = NO_INPUT_CHANNEL or NOT_FOCUSABLE
            replaceTouchableRegionWithCrop = true
        })
    }
    private const val NO_INPUT_CHANNEL = 1
    private const val NOT_FOCUSABLE = 4

    fun SurfaceControl.Transaction.move(sc: SurfaceControl, x: Float, y: Float) { call(this, "setPosition", sc, x, y) }

    /** True while Android shows that [process] keeps stopping. */
    fun crashed(process: String): Boolean {
        val am = static("android.app.ActivityManager", "getService")!!
        return (call(am, "getProcessesInErrorState") as List<*>?).orEmpty().any { field(it!!, "processName") == process }
    }

    /** Lets a force-stopped app receive broadcasts again, without starting it. Returns true if it was stopped. */
    fun unstop(app: String): Boolean {
        val pm = static("android.app.ActivityThread", "getPackageManager")!!
        if (call(pm, "isPackageStoppedForUser", app, 0) != true) return false
        call(pm, "setPackageStoppedState", app, false, 0)
        return true
    }

    // --- Provider call without an application context ---

    /** Starts the app behind a provider. */
    fun startProvider(authority: String) {
        val am = static("android.app.ActivityManager", "getService")!!
        val token: IBinder = Binder()
        call(am, "getContentProviderExternal", authority, 0, token, "duodock") ?: return
        call(am, "removeContentProviderExternalAsUser", authority, token, 0)
    }

    fun callProvider(authority: String, method: String, extras: Bundle): Bundle? {
        val am = static("android.app.ActivityManager", "getService")!!
        val token: IBinder = Binder()
        val holder = call(am, "getContentProviderExternal", authority, 0, token, "duodock") ?: return null
        try {
            val provider = field(holder, "provider") ?: return null
            val source = AttributionSource.Builder(Process.myUid()).build()
            return call(provider, "call", source, authority, method, null, extras) as Bundle?
        } finally {
            call(am, "removeContentProviderExternalAsUser", authority, token, 0)
        }
    }
}
