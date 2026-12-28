package io.github.kingofpoptart.duodock

import android.annotation.SuppressLint
import android.content.Context
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import java.io.File

/** Starts the helper process and talks to it. */
object HelperClient {
    @Volatile var helper: IHelper? = null
        private set

    fun attach(h: IHelper?) {
        h?.asBinder()?.linkToDeath({ if (helper === h) helper = null }, 0)
        helper = h
    }

    private fun prefs(c: Context) = c.getSharedPreferences("duodock", Context.MODE_PRIVATE)
    fun loadConfig(c: Context): Config = Config.parse(prefs(c).getString("config", null))
    fun saveConfig(c: Context, v: Config) { prefs(c).edit().putString("config", v.toJson().toString()).apply() }

    private fun pingFile(c: Context) = File(c.getExternalFilesDir(null), "ping")

    /** A file, because the firmware service cuts commands off after about 250 characters. */
    private fun startScript(c: Context): String {
        val apk = c.applicationInfo.sourceDir
        val file = File(c.getExternalFilesDir(null), "start.sh")
        file.writeText(
            "pkill -f '^duodock_helper'\n" +
                "CLASSPATH='$apk' setsid app_process /system/bin --nice-name=duodock_helper " +
                "${HelperMain::class.java.name} '$apk' '${pingFile(c).path}' ${c.applicationInfo.uid} >/dev/null 2>&1 </dev/null &\n"
        )
        return "sh ${file.path}"
    }

    fun adbCommand(c: Context) = "adb shell ${startScript(c)}"

    /** Blocking. Reuses a running helper, otherwise starts one through the firmware service. */
    @Synchronized
    fun ensure(c: Context, restart: Boolean = false): Boolean {
        // Without the firmware service only a helper started over ADB can exist, so keep it.
        if (!restart || !hasFirmwareService) {
            if (helper != null) return true
            pingFile(c).run { writeText("x"); setLastModified(System.currentTimeMillis()) }
            if (await(1800)) return true
        }
        helper = null
        if (!runAsRoot(startScript(c))) return false
        return await(6000)
    }

    private fun await(ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (helper != null) return true; Thread.sleep(50) }
        return false
    }

    val hasFirmwareService: Boolean get() = service() != null

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun service(): IBinder? = runCatching {
        Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "PServerBinder") as IBinder?
    }.getOrNull()

    /** Moorechip firmware (Retroid, AYN) ships a service that runs a shell command as root. */
    private fun runAsRoot(command: String): Boolean {
        val s = service() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeStringArray(arrayOf(command, "0"))
            s.transact(0, data, reply, 0)
        } catch (e: Exception) {
            Log.e(HelperMain.TAG, "firmware service", e)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
