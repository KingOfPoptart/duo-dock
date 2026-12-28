package io.github.kingofpoptart.duodock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/** The notification that shows the connected monitor and opens the app. */
object MonitorNotice {
    private const val CHANNEL = "monitor"
    private const val ID = 1

    /** null removes it. */
    fun show(c: Context, info: MonitorInfo?) {
        val manager = c.getSystemService(NotificationManager::class.java)
        if (info == null) { manager.cancel(ID); return }
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Connected monitor", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 0,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(ID, Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_monitor)
            .setContentTitle("${info.name} connected")
            .setContentText(info.text)
            .setStyle(Notification.BigTextStyle().bigText(info.text))
            .setContentIntent(open)
            // Pops up once per connection. A new resolution only changes the text.
            .setOnlyAlertOnce(true)
            .build())
    }
}
