package io.github.kingofpoptart.duodock

import org.json.JSONArray
import org.json.JSONObject

data class Mode(val width: Int, val height: Int, val hz: Float) {
    fun sameAs(o: Mode?) = o != null && width == o.width && height == o.height && kotlin.math.abs(hz - o.hz) < 0.5f

    fun toJson(): JSONObject = JSONObject().put("w", width).put("h", height).put("hz", hz.toDouble())

    val label get() = "$width × $height at ${hzLabel(hz)} Hz"

    companion object {
        fun hzLabel(v: Float) = if (kotlin.math.abs(v - Math.round(v)) < 0.02f) "${Math.round(v)}" else "%.2f".format(v)
        fun from(o: JSONObject?) = o?.let { Mode(it.getInt("w"), it.getInt("h"), it.getDouble("hz").toFloat()) }
    }
}

/** What the monitor shows. SYSTEM leaves mirroring to the firmware. */
enum class View {
    SYSTEM, TOP, BOTTOM, SIDE, STACK, PIP;

    val usesBottom get() = this != SYSTEM && this != TOP
}

/** What one of the device's own screens shows while a monitor is connected. */
enum class Panel { OWN, OTHER, BLANK }

/** Where sound goes while a monitor is connected. AUTO leaves it to Android, which prefers the monitor. */
enum class Audio { AUTO, MONITOR, HANDHELD }

/** Settings for one monitor. */
data class Profile(
    /** Surface.ROTATION_* to lock, or -1 to keep the picture upright. */
    val rotation: Int = -1,
    /** null = the firmware's choice. */
    val mode: Mode? = null,
    val view: View = View.SYSTEM,
    /** Stretch to fill instead of keeping proportions. */
    val fill: Boolean = false,
    /** Real width/height of a monitor that stretches the signal. 0 = detect, -1 = never correct. */
    val panelAspect: Float = 0f,
    /** Bottom screen is the main one in two-screen layouts. */
    val swap: Boolean = false,
    /** Share of the monitor given to the main screen in two-screen layouts, in percent. */
    val split: Int = 57,
    val audio: Audio = Audio.AUTO,
    val topPanel: Panel = Panel.OWN,
    val bottomPanel: Panel = Panel.OWN,
) {
    /** The bottom screen has to be running for this, so 4K is not possible. */
    val needsBottom get() = view.usesBottom || topPanel == Panel.OTHER

    fun toJson(): JSONObject = JSONObject()
        .put("rotation", rotation).put("mode", mode?.toJson() ?: JSONObject.NULL).put("view", view.name)
        .put("fill", fill).put("panelAspect", panelAspect.toDouble()).put("swap", swap).put("split", split)
        .put("audio", audio.name).put("topPanel", topPanel.name).put("bottomPanel", bottomPanel.name)

    companion object {
        private fun panel(o: JSONObject, k: String) = Panel.entries.find { it.name == o.optString(k) } ?: Panel.OWN

        fun from(o: JSONObject?): Profile {
            if (o == null) return Profile()
            return Profile(
                rotation = o.optInt("rotation", -1).takeIf { it in 0..3 } ?: -1,
                mode = Mode.from(o.optJSONObject("mode")),
                view = View.entries.find { it.name == o.optString("view") } ?: View.SYSTEM,
                fill = o.optBoolean("fill"),
                panelAspect = o.optDouble("panelAspect", 0.0).toFloat().takeIf { it == -1f || it in 0.2f..5f } ?: 0f,
                swap = o.optBoolean("swap"),
                split = o.optInt("split", 57).coerceIn(50, 85),
                topPanel = panel(o, "topPanel"),
                bottomPanel = panel(o, "bottomPanel"),
                audio = Audio.entries.find { it.name == o.optString("audio") } ?: Audio.AUTO,
            )
        }
    }
}

data class Config(
    val autoApply: Boolean = true,
    /** Settings by monitor. */
    val profiles: Map<String, Profile> = emptyMap(),
    /** Formats that were tried on a monitor and not confirmed. Auto fix avoids them. */
    val bad: Map<String, List<Mode>> = emptyMap(),
    /** Makes emulators that prefer an external display keep their second screen on the device. */
    val keepSecond: Boolean = true,
    /** Closing the lid puts the device to sleep even while a monitor is connected. */
    val lidSleep: Boolean = false,
    /** Runs the device's own screens at 60 Hz while the monitor does. */
    val matchRate: Boolean = true,
    /** The device's refresh rate setting to go back to, null while it is the user's own. */
    val oldRate: String? = null,
    /** Set by "restore defaults": monitors are left alone until something is changed again. */
    val stock: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("autoApply", autoApply).put("keepSecond", keepSecond).put("lidSleep", lidSleep).put("stock", stock)
        .put("matchRate", matchRate).put("oldRate", oldRate ?: JSONObject.NULL)
        .put("profiles", JSONObject().also { o -> profiles.forEach { (k, v) -> o.put(k, v.toJson()) } })
        .put("bad", JSONObject().also { o -> bad.forEach { (k, v) -> o.put(k, JSONArray(v.map { it.toJson() })) } })

    companion object {
        fun parse(s: String?): Config = runCatching {
            val o = JSONObject(s ?: return Config())
            val p = o.optJSONObject("profiles") ?: JSONObject()
            val b = o.optJSONObject("bad") ?: JSONObject()
            Config(
                o.optBoolean("autoApply", true),
                p.keys().asSequence().associateWith { Profile.from(p.getJSONObject(it)) },
                b.keys().asSequence().associateWith { k -> b.getJSONArray(k).let { a -> (0 until a.length()).map { Mode.from(a.getJSONObject(it))!! } } },
                o.optBoolean("keepSecond", true),
                o.optBoolean("lidSleep"),
                o.optBoolean("matchRate", true),
                if (o.isNull("oldRate")) null else o.getString("oldRate"),
                o.optBoolean("stock"),
            )
        }.getOrDefault(Config())
    }
}
