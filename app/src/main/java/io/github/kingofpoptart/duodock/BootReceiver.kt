package io.github.kingofpoptart.duodock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlin.concurrent.thread

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!HelperClient.loadConfig(context).autoApply) return
        val done = goAsync()
        thread {
            try { HelperClient.ensure(context.applicationContext, restart = true) } finally { done.finish() }
        }
    }
}
