package io.github.kingofpoptart.duodock

import android.os.IBinder
import android.os.Parcel

/** Debug builds only: run a command through the firmware service with `run-as`. */
object Probe {
    @JvmStatic
    fun main(args: Array<String>) {
        val s = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "PServerBinder") as IBinder?
        println("binder: $s")
        val d = Parcel.obtain()
        val r = Parcel.obtain()
        d.writeStringArray(arrayOf(args[0], args[1]))
        println("transact: ${s?.transact(0, d, r, 0)} size=${r.dataSize()}")
        println(runCatching { r.createByteArray()?.let { String(it) } })
    }
}
