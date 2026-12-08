package dev.miyabisun.homebutler

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

interface ButlerNotificationPoster {
    fun post(spec: ButlerNotificationSpec): Boolean
}

class AndroidButlerNotifier(
    private val context: Context,
) : ButlerNotificationPoster {

    private val appContext = context.applicationContext

    override fun post(spec: ButlerNotificationSpec): Boolean {
        if (!hasPostNotificationPermission(appContext)) {
            return false
        }
        ensureChannels(appContext)
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return false

        val tapIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, TAB_BRIEFING)
            putExtra(EXTRA_NOTIFICATION_SEQ, spec.seq)
            putExtra(EXTRA_NOTIFICATION_TITLE, spec.title)
            if (!spec.url.isNullOrBlank()) {
                putExtra(EXTRA_NOTIFICATION_URL, spec.url)
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            spec.notificationId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = Notification.Builder(appContext, spec.channelId)
            .setSmallIcon(R.drawable.ic_stat_butler)
            .setContentTitle(spec.title)
            .setContentText(spec.contentText)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (spec.inboxLines.size >= 2) {
            val inbox = Notification.InboxStyle()
                .setBigContentTitle(spec.title)
            for (line in spec.inboxLines) {
                inbox.addLine(line)
            }
            builder.setStyle(inbox)
        } else if (!spec.bigText.isNullOrBlank()) {
            builder.setStyle(
                Notification.BigTextStyle()
                    .setBigContentTitle(spec.title)
                    .bigText(spec.bigText),
            )
        }

        manager.notify(spec.notificationId, builder.build())
        return true
    }

    companion object {
        const val EXTRA_OPEN_TAB = "dev.miyabisun.homebutler.extra.OPEN_TAB"
        const val EXTRA_NOTIFICATION_SEQ = "dev.miyabisun.homebutler.extra.NOTIFICATION_SEQ"
        const val EXTRA_NOTIFICATION_URL = "dev.miyabisun.homebutler.extra.NOTIFICATION_URL"
        const val EXTRA_NOTIFICATION_TITLE = "dev.miyabisun.homebutler.extra.NOTIFICATION_TITLE"
        const val TAB_BRIEFING = "briefing"

        fun hasPostNotificationPermission(context: Context): Boolean {
            val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return false
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager?.areNotificationsEnabled() == true
        }

        fun ensureChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val reminders = NotificationChannel(
                ButlerNotificationFormatter.CHANNEL_REMINDERS,
                "先回りリマインド・予定通知",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "期限 1 週間前の先回り提案と ToDo リマインドを通知します"
            }
            val briefing = NotificationChannel(
                ButlerNotificationFormatter.CHANNEL_BRIEFING,
                "今日のやることブリーフィング",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "朝の「おはよう」連動で今日のやることを通知します"
            }
            manager.createNotificationChannel(reminders)
            manager.createNotificationChannel(briefing)
        }
    }
}
