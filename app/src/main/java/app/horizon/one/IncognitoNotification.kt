package app.horizon.one

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.lang.ref.WeakReference
import java.util.UUID

internal object IncognitoNotification {
    private const val id = 1107
    private const val channel = "incognito"
    private var owner: WeakReference<MainActivity>? = null
    private var token: String? = null

    fun show(activity: MainActivity) {
        val manager = activity.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        if (owner?.get() !== activity) {
            owner = WeakReference(activity)
            token = UUID.randomUUID().toString()
        }
        val title = activity.b("Incognito mode is active", "Режим инкогнито включён")
        val close = activity.b("End private session", "Завершить приватный сеанс")
        manager.createNotificationChannel(NotificationChannel(channel, title, NotificationManager.IMPORTANCE_LOW).apply {
            lockscreenVisibility = Notification.VISIBILITY_SECRET
            setShowBadge(false)
        })
        val intent = Intent(activity, IncognitoExitReceiver::class.java).putExtra("session", token)
        val action = PendingIntent.getBroadcast(activity, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(id, Notification.Builder(activity, channel)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(title)
            .setContentIntent(action)
            .addAction(Notification.Action.Builder(null, close, action).build())
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setShowWhen(false)
            .setOngoing(true)
            .build())
    }

    fun dismiss(context: Context) {
        owner = null
        token = null
        context.getSystemService(NotificationManager::class.java).cancel(id)
    }

    fun finish(context: Context, requested: String?) {
        val activity = owner?.get()
        if (activity == null) dismiss(context)
        else if (requested != null && requested == token) activity.endIncognito()
    }
}

class IncognitoExitReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        IncognitoNotification.finish(context, intent.getStringExtra("session"))
    }
}
