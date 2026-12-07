package dev.miyabisun.homebutler

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.time.Instant
import java.util.concurrent.Executors

class PaymentNotificationListenerService : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val apiClient = HomeButlerApiClient()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val config = ButlerConfigStore(applicationContext).load()
        if (!config.notificationForwardingEnabled) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val body = bigText?.takeIf { it.isNotBlank() } ?: text
        val appName = runCatching {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrNull()

        val decision = PaymentNotificationFilter.evaluate(
            enabled = true,
            allowlist = config.notificationAllowlist.toSet(),
            packageName = sbn.packageName,
            appName = appName,
            title = title,
            body = body,
            receivedAtIso = Instant.ofEpochMilli(sbn.postTime).toString(),
        )
        if (decision is FilterDecision.Forward) {
            val serverUrl = config.serverUrl
            executor.execute {
                apiClient.sendNotification(serverUrl, decision.payload)
            }
        }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    companion object {
        fun isNotificationAccessGranted(context: Context): Boolean {
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ) ?: return false
            val expected = ComponentName(context, PaymentNotificationListenerService::class.java)
                .flattenToString()
            return enabledListeners.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}
