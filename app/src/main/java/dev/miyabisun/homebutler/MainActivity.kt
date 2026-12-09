package dev.miyabisun.homebutler

import android.Manifest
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
import androidx.core.net.toUri
import dev.miyabisun.homebutler.ui.BriefingStateReducer
import dev.miyabisun.homebutler.ui.BriefingUiState
import dev.miyabisun.homebutler.ui.ConnectionCheckState
import dev.miyabisun.homebutler.ui.HomeButlerTheme
import dev.miyabisun.homebutler.ui.MainScreen
import dev.miyabisun.homebutler.ui.MainTab
import dev.miyabisun.homebutler.ui.MainUiState
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var configStore: ButlerConfigStore
    private lateinit var repository: IngestQueueRepository
    private val apiClient = HomeButlerApiClient()
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var briefingRefreshGen = 0L

    private var uiState by mutableStateOf(
        MainUiState(
            config = ButlerConfig(),
            items = emptyList(),
        ),
    )

    private val streamUpdateListener: () -> Unit = {
        runOnUiThread {
            refreshBriefing(triggerNotifications = false)
        }
    }

    private val openDocumentsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            enqueueAndUploadUris(uris)
        }
    }

    private val postNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        val granted = AndroidButlerNotifier.hasPostNotificationPermission(this)
        uiState = uiState.copy(postNotificationsGranted = granted)
        if (granted && uiState.config.briefingNotificationsEnabled) {
            BriefingStreamManager.onConfigChanged(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configStore = ButlerConfigStore(this)
        repository = IngestQueueRepository(this)
        handleLaunchIntent(intent)
        refreshState()
        refreshBriefing(triggerNotifications = true)
        BriefingStreamManager.addUpdateListener(streamUpdateListener)

        setContent {
            HomeButlerTheme(themeMode = uiState.config.themeMode) {
                MainScreen(
                    state = uiState,
                    onSelectTab = ::selectTab,
                    onPullToRefreshBriefing = {
                        refreshBriefing(triggerNotifications = true, isPullToRefresh = true)
                    },
                    onRetryBriefing = {
                        refreshBriefing(triggerNotifications = true, isPullToRefresh = false)
                    },
                    onCompleteTodo = ::completeTodo,
                    onDismissCompletedBanner = {
                        uiState = uiState.copy(
                            briefing = BriefingStateReducer.dismissCompletedBanner(uiState.briefing),
                        )
                    },
                    onOpenExternalUrl = ::openExternalUrl,
                    onDismissNotificationBanner = {
                        uiState = uiState.copy(
                            briefing = uiState.briefing.copy(
                                highlightedUrl = null,
                                highlightedTitle = null,
                            ),
                        )
                    },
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
                    onToggleBriefingNotifications = ::toggleBriefingNotifications,
                    onRequestPostNotifications = ::requestPostNotificationPermission,
                    onOpenAppNotificationSettings = ::openAppNotificationSettings,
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
        refreshBriefing(triggerNotifications = false)
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    override fun onDestroy() {
        BriefingStreamManager.removeUpdateListener(streamUpdateListener)
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return
        val tabExtra = intent.getStringExtra(AndroidButlerNotifier.EXTRA_OPEN_TAB)
        val notifUrl = intent.getStringExtra(AndroidButlerNotifier.EXTRA_NOTIFICATION_URL)
            ?.takeIf { it.isNotBlank() }
        val notifTitle = intent.getStringExtra(AndroidButlerNotifier.EXTRA_NOTIFICATION_TITLE)
            ?.takeIf { it.isNotBlank() }
        if (tabExtra == AndroidButlerNotifier.TAB_BRIEFING) {
            uiState = uiState.copy(
                selectedTab = MainTab.BRIEFING,
                briefing = uiState.briefing.copy(
                    highlightedUrl = notifUrl,
                    highlightedTitle = notifTitle,
                ),
            )
        }
    }

    private fun selectTab(tab: MainTab) {
        uiState = uiState.copy(selectedTab = tab)
        if (tab == MainTab.BRIEFING && uiState.briefing.snapshot == null && !uiState.briefing.loading) {
            refreshBriefing(triggerNotifications = false)
        }
    }

    private fun refreshState(syncNotice: String? = uiState.syncNotice) {
        val config = configStore.load()
        val listenerGranted = PaymentNotificationListenerService.isNotificationAccessGranted(this)
        val postNotifGranted = AndroidButlerNotifier.hasPostNotificationPermission(this)
        ioExecutor.execute {
            val items = repository.listAll()
            runOnUiThread {
                uiState = uiState.copy(
                    config = config,
                    items = items,
                    syncNotice = syncNotice,
                    notificationAccessGranted = listenerGranted,
                    postNotificationsGranted = postNotifGranted,
                )
            }
        }
    }

    private fun refreshBriefing(
        triggerNotifications: Boolean,
        isPullToRefresh: Boolean = false,
        force: Boolean = false,
    ) {
        val transition = BriefingStateReducer.startRefresh(
            state = uiState.briefing,
            isPullToRefresh = isPullToRefresh,
            force = force,
        )
        if (!transition.accepted) return
        val myGen = ++briefingRefreshGen
        uiState = uiState.copy(briefing = transition.state)
        ioExecutor.execute {
            val res = BriefingSyncCoordinator.syncBriefingCatchUp(
                context = this,
                apiClient = apiClient,
                notifyEnabledOverride = if (triggerNotifications) null else false,
            )
            runOnUiThread {
                if (myGen != briefingRefreshGen) return@runOnUiThread
                val nextBriefing = when (res) {
                    is ApiResult.Success -> BriefingStateReducer.finishRefreshSuccess(
                        state = uiState.briefing,
                        snapshot = res.data.snapshot,
                    )
                    is ApiResult.TransientError -> BriefingStateReducer.finishRefreshError(
                        state = uiState.briefing,
                        message = res.message,
                    )
                    is ApiResult.PermanentError -> BriefingStateReducer.finishRefreshError(
                        state = uiState.briefing,
                        message = res.message,
                    )
                }
                uiState = uiState.copy(briefing = nextBriefing)
            }
        }
    }

    private fun completeTodo(todoId: String) {
        val transition = BriefingStateReducer.startCompleteTodo(uiState.briefing, todoId)
        if (!transition.accepted) return
        val normalizedId = todoId.trim()
        uiState = uiState.copy(briefing = transition.state)
        val serverUrl = configStore.load().serverUrl
        ioExecutor.execute {
            val res = apiClient.completeTodo(serverUrl, normalizedId)
            if (res is ApiResult.Success) {
                val maxSeq = maxOf(res.data.seq ?: 0L, res.data.briefing.latestSeq)
                BriefingSyncCoordinator.recordKnownSeq(this, maxSeq)
            }
            runOnUiThread {
                val nextBriefing = when (res) {
                    is ApiResult.Success -> {
                        briefingRefreshGen++
                        BriefingStateReducer.finishCompleteTodoSuccess(
                            state = uiState.briefing,
                            todoId = normalizedId,
                            result = res.data,
                        )
                    }
                    is ApiResult.TransientError -> BriefingStateReducer.finishCompleteTodoError(
                        state = uiState.briefing,
                        todoId = normalizedId,
                        message = res.message,
                    )
                    is ApiResult.PermanentError -> BriefingStateReducer.finishCompleteTodoError(
                        state = uiState.briefing,
                        todoId = normalizedId,
                        message = res.message,
                    )
                }
                uiState = uiState.copy(briefing = nextBriefing)
            }
        }
    }

    private fun openExternalUrl(rawUrl: String) {
        val normalized = normalizeServerUrl(rawUrl) ?: return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, normalized.toUri()))
        }
    }

    private fun toggleBriefingNotifications(enabled: Boolean) {
        val updated = uiState.config.copy(briefingNotificationsEnabled = enabled)
        configStore.save(updated)
        val postGranted = AndroidButlerNotifier.hasPostNotificationPermission(this)
        uiState = uiState.copy(
            config = updated,
            postNotificationsGranted = postGranted,
        )
        BriefingStreamManager.onConfigChanged(this)
        if (enabled && !postGranted) {
            postNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestPostNotificationPermission() {
        if (AndroidButlerNotifier.hasPostNotificationPermission(this)) {
            openAppNotificationSettings()
            return
        }
        postNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun openAppNotificationSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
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
        BriefingStreamManager.onConfigChanged(this)
        refreshBriefing(triggerNotifications = false, isPullToRefresh = false, force = true)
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
