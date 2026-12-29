package io.github.kingofpoptart.duodock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlin.concurrent.thread

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!HelperClient.loadConfig(context).autoApply) return
        val done = goAsync()
        thread {
            try {
                // The app's storage may not be there yet.
                for (i in 1..15) {
                    val ok = runCatching { HelperClient.ensure(context.applicationContext, restart = true) }
                    if (ok.isSuccess) break
                    Log.e(HelperMain.TAG, "could not start the helper yet", ok.exceptionOrNull())
                    Thread.sleep(2000)
                }
            } finally { done.finish() }
        }
    }
}
