package io.github.kingofpoptart.duodock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import kotlin.concurrent.thread

/** Debug builds only: drives the helper from adb. The sender needs the DUMP permission, which adb has. */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val result = goAsync()
        thread {
            result.resultData = runCatching {
                check(HelperClient.ensure(c)) { "no helper" }
                val h = HelperClient.helper!!
                when (i.getStringExtra("do")) {
                    "fix" -> h.autoFix()
                    "keep" -> h.confirm()
                    "undo" -> h.undo()
                    "reset" -> h.restoreDefaults()
                    "auto" -> h.setAutoApply(true)
                    "second" -> h.setKeepSecond(true)
                    "nosecond" -> h.setKeepSecond(false)
                    "lid" -> h.setLidSleep(true)
                    "nolid" -> h.setLidSleep(false)
                    "bottom" -> h.turnOnBottom()
                    "reconnect" -> h.reconnectMonitor()
                    "resetscreens" -> h.resetScreens()
                    "restart" -> h.restartDisplays()
                    "driver" -> { result.resultData = h.driver; result.finish(); return@thread }
                    "rate" -> h.setMatchRate(true)
                    "norate" -> h.setMatchRate(false)
                    "noauto" -> h.setAutoApply(false)
                    "set" -> {
                        // k=v pairs changed in the stored profile, mode as 1920x1080x60
                        val s = JSONObject(h.state)
                        val key = s.getJSONObject("monitor").getString("key")
                        val p = (Config.parse(s.getJSONObject("config").toString()).profiles[key] ?: Profile()).toJson()
                        i.getStringExtra("v")!!.split(",").forEach { kv ->
                            val (k, v) = kv.split("=")
                            p.put(k, if (k != "mode") v else if (v == "auto") JSONObject.NULL else
                                v.split("x").let { Mode(it[0].toInt(), it[1].toInt(), it[2].toFloat()).toJson() })
                        }
                        h.apply(key, p.toString())
                    }
                }
                Thread.sleep(300)
                val s = JSONObject(h.state)
                s.optJSONObject("monitor")?.run { put("modes", getJSONArray("modes").length()); remove("wants") }
                s.toString()
            }.getOrElse { "$it" }
            result.finish()
        }
    }
}
