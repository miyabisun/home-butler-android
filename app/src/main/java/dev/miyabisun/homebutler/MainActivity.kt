package dev.miyabisun.homebutler

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.miyabisun.homebutler.ui.ConnectionCheckState
import dev.miyabisun.homebutler.ui.HomeButlerTheme
import dev.miyabisun.homebutler.ui.MainScreen
import dev.miyabisun.homebutler.ui.MainUiState
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var configStore: ButlerConfigStore
    private lateinit var repository: IngestQueueRepository
    private val apiClient = HomeButlerApiClient()
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var uiState by mutableStateOf(
        MainUiState(
            config = ButlerConfig(),
            items = emptyList(),
        ),
    )

    private val openDocumentsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            enqueueAndUploadUris(uris)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configStore = ButlerConfigStore(this)
        repository = IngestQueueRepository(this)
        refreshState()

        setContent {
            HomeButlerTheme(themeMode = uiState.config.themeMode) {
                MainScreen(
                    state = uiState,
                    onPickFiles = {
                        openDocumentsLauncher.launch(
                            arrayOf(
                                "text/csv",
                                "text/comma-separated-values",
                                "text/plain",
                                "application/csv",
                                "application/vnd.ms-excel",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "application/pdf",
                                "image/*",
                                "application/octet-stream",
                            ),
                        )
                    },
                    onRetryAll = ::retryAllPending,
                    onTestConnection = ::testConnection,
                    onDeleteItem = ::deleteItem,
                    onClearCompleted = ::clearCompleted,
                    onSaveServerUrl = ::saveServerUrl,
                    onSelectTheme = ::selectTheme,
                    onToggleAutoPromptDelete = ::toggleAutoPromptDeleteAfterImageUpload,
                    onToggleNotificationForwarding = ::toggleNotificationForwarding,
                    onSaveNotificationAllowlist = ::saveNotificationAllowlist,
                    onOpenNotificationSettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    },
                    onCheckUpdate = { AppUpdater.checkForUpdate(this) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    override fun onDestroy() {
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun refreshState(syncNotice: String? = uiState.syncNotice) {
        val config = configStore.load()
        val granted = PaymentNotificationListenerService.isNotificationAccessGranted(this)
        ioExecutor.execute {
            val items = repository.listAll()
            runOnUiThread {
                uiState = uiState.copy(
                    config = config,
                    items = items,
                    syncNotice = syncNotice,
                    notificationAccessGranted = granted,
                )
            }
        }
    }

    private fun enqueueAndUploadUris(uris: List<Uri>) {
        uiState = uiState.copy(isSyncing = true, syncNotice = "ファイルを取り込んで送信しています…")
        ioExecutor.execute {
            val serverUrl = configStore.load().serverUrl
            val batch = repository.enqueueBatch(uris, null)
            if (batch.rejectionError != null) {
                val items = repository.listAll()
                runOnUiThread {
                    uiState = uiState.copy(
                        items = items,
                        isSyncing = false,
                        syncNotice = batch.rejectionError,
                    )
                }
                return@execute
            }
            val enqueuedCount = batch.entries.size
            val failedRead = batch.readErrors.size
            val drain = repository.drainPending(serverUrl)
            if (drain.retryPending > 0) {
                IngestUploadScheduler.enqueue(this)
            }
            val items = repository.listAll()
            val notice = buildString {
                if (drain.succeeded > 0) append("${drain.succeeded} 件送信完了")
                if (drain.retryPending > 0) {
                    if (isNotEmpty()) append("・")
                    append("${drain.retryPending} 件を自動再送キューへ保持")
                }
                if (drain.failedPermanent > 0) {
                    if (isNotEmpty()) append("・")
                    append("${drain.failedPermanent} 件失敗")
                }
                if (failedRead > 0) {
                    if (isNotEmpty()) append("・")
                    append("$failedRead 件の読み込みに失敗")
                }
                if (isEmpty() && enqueuedCount == 0) {
                    append(batch.readErrors.firstOrNull() ?: "ファイルを読み込めませんでした")
                }
            }
            runOnUiThread {
                uiState = uiState.copy(
                    items = items,
                    isSyncing = false,
                    syncNotice = notice,
                )
            }
        }
    }

    private fun retryAllPending() {
        uiState = uiState.copy(isSyncing = true, syncNotice = "待機中のファイルを再送しています…")
        ioExecutor.execute {
            val serverUrl = configStore.load().serverUrl
            val drain = repository.drainPending(serverUrl)
            if (drain.retryPending > 0) {
                IngestUploadScheduler.enqueue(this)
            }
            val items = repository.listAll()
            val notice = when {
                drain.succeeded > 0 && drain.retryPending == 0 -> "${drain.succeeded} 件の再送が完了しました"
                drain.retryPending > 0 -> "未送信 ${drain.retryPending} 件は接続復帰後に自動再送します"
                drain.failedPermanent > 0 -> "${drain.failedPermanent} 件は形式エラーのため送信できませんでした"
                else -> "送信待ちの項目はありません"
            }
            runOnUiThread {
                uiState = uiState.copy(
                    items = items,
                    isSyncing = false,
                    syncNotice = notice,
                )
            }
        }
    }

    private fun testConnection(rawUrl: String) {
        val normalized = normalizeServerUrl(rawUrl)
        if (normalized == null) {
            uiState = uiState.copy(
                connectionCheck = ConnectionCheckState(
                    checking = false,
                    ok = false,
                    message = "URL の形式が正しくありません（例: http://homeserver:5022）",
                ),
            )
            return
        }
        uiState = uiState.copy(
            connectionCheck = ConnectionCheckState(checking = true, ok = null, message = "接続を確認しています…"),
        )
        ioExecutor.execute {
            val res = apiClient.checkHealth(normalized)
            val next = when (res) {
                is ApiResult.Success -> ConnectionCheckState(
                    checking = false,
                    ok = true,
                    message = "接続できました（$normalized）",
                )
                is ApiResult.TransientError -> ConnectionCheckState(
                    checking = false,
                    ok = false,
                    message = "接続できません: ${res.message}",
                )
                is ApiResult.PermanentError -> ConnectionCheckState(
                    checking = false,
                    ok = false,
                    message = "接続できません: ${res.message}",
                )
            }
            runOnUiThread {
                uiState = uiState.copy(connectionCheck = next)
            }
        }
    }

    private fun saveServerUrl(rawUrl: String) {
        val normalized = normalizeServerUrl(rawUrl)
        if (normalized == null) {
            uiState = uiState.copy(
                connectionCheck = ConnectionCheckState(
                    checking = false,
                    ok = false,
                    message = "URL の形式が正しくありません",
                ),
            )
            return
        }
        val updated = uiState.config.copy(serverUrl = normalized)
        configStore.save(updated)
        uiState = uiState.copy(
            config = updated,
            connectionCheck = ConnectionCheckState(
                checking = false,
                ok = true,
                message = "接続先を保存しました（$normalized）",
            ),
        )
    }

    private fun selectTheme(mode: ThemeMode) {
        val updated = uiState.config.copy(themeMode = mode)
        configStore.save(updated)
        uiState = uiState.copy(config = updated)
    }

    private fun toggleAutoPromptDeleteAfterImageUpload(enabled: Boolean) {
        val updated = uiState.config.copy(autoPromptDeleteAfterImageUpload = enabled)
        configStore.save(updated)
        uiState = uiState.copy(config = updated)
    }

    private fun toggleNotificationForwarding(enabled: Boolean) {
        val updated = uiState.config.copy(notificationForwardingEnabled = enabled)
        configStore.save(updated)
        uiState = uiState.copy(
            config = updated,
            notificationAccessGranted = PaymentNotificationListenerService.isNotificationAccessGranted(this),
        )
    }

    private fun saveNotificationAllowlist(packages: List<String>) {
        val updated = uiState.config.copy(notificationAllowlist = packages)
        configStore.save(updated)
        uiState = uiState.copy(config = updated)
    }

    private fun deleteItem(id: Long) {
        ioExecutor.execute {
            repository.deleteItem(id)
            val items = repository.listAll()
            runOnUiThread {
                uiState = uiState.copy(items = items)
            }
        }
    }

    private fun clearCompleted() {
        ioExecutor.execute {
            repository.clearCompleted()
            val items = repository.listAll()
            runOnUiThread {
                uiState = uiState.copy(items = items)
            }
        }
    }
}
