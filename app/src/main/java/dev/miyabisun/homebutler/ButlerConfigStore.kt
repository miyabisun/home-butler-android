package dev.miyabisun.homebutler

import android.content.Context
import androidx.core.content.edit

class ButlerConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ButlerConfig {
        val url = prefs.getString(KEY_SERVER_URL, ButlerConfig.DEFAULT_SERVER_URL)
            ?.takeIf { it.isNotBlank() }
            ?: ButlerConfig.DEFAULT_SERVER_URL
        val theme = ThemeMode.fromWire(prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.wireValue))
        val notifEnabled = prefs.getBoolean(KEY_NOTIF_ENABLED, false)
        val allowlistRaw = prefs.getString(KEY_NOTIF_ALLOWLIST, null)
        val allowlist = if (allowlistRaw == null) {
            ButlerConfig.DEFAULT_NOTIFICATION_ALLOWLIST
        } else {
            allowlistRaw.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        }
        val autoPromptDelete = prefs.getBoolean(KEY_AUTO_PROMPT_DELETE_IMAGES, false)
        return ButlerConfig(
            serverUrl = url,
            themeMode = theme,
            notificationForwardingEnabled = notifEnabled,
            notificationAllowlist = allowlist,
            autoPromptDeleteAfterImageUpload = autoPromptDelete,
        )
    }

    fun save(config: ButlerConfig) {
        prefs.edit {
            putString(KEY_SERVER_URL, config.serverUrl)
            putString(KEY_THEME_MODE, config.themeMode.wireValue)
            putBoolean(KEY_NOTIF_ENABLED, config.notificationForwardingEnabled)
            putString(KEY_NOTIF_ALLOWLIST, config.notificationAllowlist.joinToString("\n"))
            putBoolean(KEY_AUTO_PROMPT_DELETE_IMAGES, config.autoPromptDeleteAfterImageUpload)
        }
    }

    companion object {
        private const val PREFS_NAME = "home_butler_prefs"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_NOTIF_ENABLED = "notification_forwarding_enabled"
        private const val KEY_NOTIF_ALLOWLIST = "notification_allowlist"
        private const val KEY_AUTO_PROMPT_DELETE_IMAGES = "auto_prompt_delete_after_image_upload"
    }
}
