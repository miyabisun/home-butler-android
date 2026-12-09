package dev.miyabisun.homebutler.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.miyabisun.homebutler.AppUpdaterLogic
import dev.miyabisun.homebutler.BriefingTodoItem
import dev.miyabisun.homebutler.BuildConfig
import dev.miyabisun.homebutler.ButlerConfig
import dev.miyabisun.homebutler.IngestQueueItem
import dev.miyabisun.homebutler.QueueStatus
import dev.miyabisun.homebutler.ThemeMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class MainTab(val label: String, val icon: ImageVector) {
    BRIEFING("やること", Icons.Outlined.Checklist),
    QUEUE("送信", Icons.Outlined.UploadFile),
    SETTINGS("設定", Icons.Outlined.Settings),
}

data class ConnectionCheckState(
    val checking: Boolean = false,
    val ok: Boolean? = null,
    val message: String? = null,
)

data class MainUiState(
    val config: ButlerConfig,
    val items: List<IngestQueueItem>,
    val selectedTab: MainTab = MainTab.QUEUE,
    val briefing: BriefingUiState = BriefingUiState(),
    val isSyncing: Boolean = false,
    val syncNotice: String? = null,
    val connectionCheck: ConnectionCheckState = ConnectionCheckState(),
    val notificationAccessGranted: Boolean = false,
    val postNotificationsGranted: Boolean = false,
)

@Composable
fun MainScreen(
    state: MainUiState,
    onSelectTab: (MainTab) -> Unit,
    onPullToRefreshBriefing: () -> Unit,
    onRetryBriefing: () -> Unit,
    onCompleteTodo: (String) -> Unit,
    onDismissCompletedBanner: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onDismissNotificationBanner: () -> Unit,
    onPickFiles: () -> Unit,
    onRetryAll: () -> Unit,
    onTestConnection: (String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearCompleted: () -> Unit,
    onSaveServerUrl: (String) -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onToggleBriefingNotifications: (Boolean) -> Unit,
    onRequestPostNotifications: () -> Unit,
    onOpenAppNotificationSettings: () -> Unit,
    onToggleAutoPromptDelete: (Boolean) -> Unit,
    onToggleNotificationForwarding: (Boolean) -> Unit,
    onSaveNotificationAllowlist: (List<String>) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onCheckUpdate: () -> Unit,
) {
    val palette = LocalButlerPalette.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // Single-row 48dp fixed header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(palette.surfaceSubtle)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Home Butler",
                color = palette.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = state.selectedTab.label,
                color = palette.muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        HorizontalDivider(thickness = 1.dp, color = palette.borderSubtle)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (state.selectedTab) {
                MainTab.BRIEFING -> BriefingTab(
                    state = state.briefing,
                    onPullToRefresh = onPullToRefreshBriefing,
                    onRetry = onRetryBriefing,
                    onCompleteTodo = onCompleteTodo,
                    onDismissCompletedBanner = onDismissCompletedBanner,
                    onOpenExternalUrl = onOpenExternalUrl,
                    onDismissBanner = onDismissNotificationBanner,
                )
                MainTab.QUEUE -> QueueTab(
                    state = state,
                    onPickFiles = onPickFiles,
                    onRetryAll = onRetryAll,
                    onTestConnection = { onTestConnection(state.config.serverUrl) },
                    onDeleteItem = onDeleteItem,
                    onClearCompleted = onClearCompleted,
                )
                MainTab.SETTINGS -> SettingsTab(
                    state = state,
                    onSaveServerUrl = onSaveServerUrl,
                    onTestConnection = onTestConnection,
                    onSelectTheme = onSelectTheme,
                    onToggleBriefingNotifications = onToggleBriefingNotifications,
                    onRequestPostNotifications = onRequestPostNotifications,
                    onOpenAppNotificationSettings = onOpenAppNotificationSettings,
                    onToggleAutoPromptDelete = onToggleAutoPromptDelete,
                    onToggleNotificationForwarding = onToggleNotificationForwarding,
                    onSaveNotificationAllowlist = onSaveNotificationAllowlist,
                    onOpenNotificationSettings = onOpenNotificationSettings,
                    onCheckUpdate = onCheckUpdate,
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = palette.borderSubtle)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .background(palette.surfaceSubtle)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainTab.entries.forEach { tab ->
                val active = tab == state.selectedTab
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (active) palette.primary else palette.surfaceSubtle)
                        .semantics { selected = active }
                        .clickable(role = Role.Tab) { onSelectTab(tab) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = null,
                        tint = if (active) palette.onPrimary else palette.muted,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = tab.label,
                        color = if (active) palette.onPrimary else palette.muted,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BriefingTab(
    state: BriefingUiState,
    onPullToRefresh: () -> Unit,
    onRetry: () -> Unit,
    onCompleteTodo: (String) -> Unit,
    onDismissCompletedBanner: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onDismissBanner: () -> Unit,
) {
    val palette = LocalButlerPalette.current
    val snapshot = state.snapshot
    val dueThisWeek = snapshot?.dueThisWeek.orEmpty()
    val dueIds = dueThisWeek.map { it.id }.toSet()
    val remainingOpenTodos = snapshot?.openTodos.orEmpty().filterNot { it.id in dueIds }
    val pullToRefreshState = rememberPullToRefreshState()

    // Ensure fast refreshes never leave the Material3 pull indicator stuck above the list.
    LaunchedEffect(state.refreshing, pullToRefreshState.isAnimating) {
        if (!state.refreshing && !pullToRefreshState.isAnimating && pullToRefreshState.distanceFraction > 0f) {
            pullToRefreshState.animateToHidden()
        }
    }

    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = onPullToRefresh,
        state = pullToRefreshState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullToRefreshState,
                isRefreshing = state.refreshing,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = palette.surfaceRaised,
                color = palette.primary,
            )
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.highlightedUrl?.let { url ->
                item(key = "notif_target_banner") {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.primarySubtle,
                        border = BorderStroke(1.dp, palette.primary),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = state.highlightedTitle ?: "通知の対象リンク",
                                        color = palette.onSurface,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = url,
                                        color = palette.muted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(
                                    onClick = onDismissBanner,
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "閉じる",
                                        tint = palette.muted,
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = { onOpenExternalUrl(url) },
                                border = BorderStroke(1.dp, palette.borderControl),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = palette.surfaceRaised,
                                    contentColor = palette.onSurface,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("関連リンクを開く", fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            item(key = "briefing_summary") {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.surfaceRaised,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                val titleText = when {
                                    snapshot != null -> "今日のやること（${snapshot.count} 件）"
                                    state.loading -> "今日のやることを取得しています…"
                                    else -> "今日のやること"
                                }
                                Text(
                                    text = titleText,
                                    color = palette.onSurface,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                                val subText = if (snapshot != null) {
                                    buildString {
                                        if (snapshot.date.isNotBlank()) {
                                            append(snapshot.date)
                                            append(" ・ ")
                                        }
                                        append("今週期限 ${snapshot.dueThisWeek.size} 件")
                                    }
                                } else {
                                    "期限 1 週間前の先回り提案と未完了 ToDo"
                                }
                                Text(
                                    text = subText,
                                    color = palette.muted,
                                    fontSize = 13.sp,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }
                            if (state.loading && !state.refreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.primary,
                                )
                            }
                        }

                        state.completedBannerMessage?.let { completedMessage ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = palette.successSubtle,
                                border = BorderStroke(1.dp, palette.success),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = palette.success,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = completedMessage,
                                        color = palette.success,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = onDismissCompletedBanner,
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "完了通知を閉じる",
                                            tint = palette.success,
                                        )
                                    }
                                }
                            }
                        }

                        state.errorMessage?.let { err ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.dangerSubtle)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = "取得できませんでした: $err",
                                    color = palette.danger,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                )
                            }

                            Button(
                                onClick = onRetry,
                                enabled = !state.loading,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primary,
                                    contentColor = palette.onPrimary,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                            ) {
                                Text(
                                    text = "再試行",
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }

            if (dueThisWeek.isNotEmpty()) {
                item(key = "due_week_header") {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "今週やったほうがよくないですか？（${dueThisWeek.size} 件）",
                        color = palette.warning,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                items(dueThisWeek, key = { "due_${it.id}" }) { todo ->
                    BriefingTodoCard(
                        todo = todo,
                        highlightDue = true,
                        isCompleting = todo.id in state.completingTodoIds,
                        errorMessage = state.todoErrors[todo.id],
                        onComplete = { onCompleteTodo(todo.id) },
                        onOpenExternalUrl = onOpenExternalUrl,
                    )
                }
            }

            if (remainingOpenTodos.isNotEmpty()) {
                item(key = "open_todos_header") {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "その他の未完了 ToDo（${remainingOpenTodos.size} 件）",
                        color = palette.muted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                items(remainingOpenTodos, key = { "open_${it.id}" }) { todo ->
                    BriefingTodoCard(
                        todo = todo,
                        highlightDue = false,
                        isCompleting = todo.id in state.completingTodoIds,
                        errorMessage = state.todoErrors[todo.id],
                        onComplete = { onCompleteTodo(todo.id) },
                        onOpenExternalUrl = onOpenExternalUrl,
                    )
                }
            }

            if (snapshot != null && snapshot.openTodos.isEmpty() && snapshot.dueThisWeek.isEmpty()) {
                item(key = "empty_briefing") {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.surfaceRaised,
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "未完了のやることはありません。期限 1 週間以内に入った予定や朝のブリーフィングが届くとここに表示されます。",
                            color = palette.muted,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BriefingTodoCard(
    todo: BriefingTodoItem,
    highlightDue: Boolean,
    isCompleting: Boolean,
    errorMessage: String?,
    onComplete: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    val palette = LocalButlerPalette.current
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = palette.surfaceRaised,
        border = BorderStroke(1.dp, if (highlightDue) palette.warning else palette.borderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            todo.due?.takeIf { it.isNotBlank() }?.let { due ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9999.dp))
                        .background(if (highlightDue) palette.warningSubtle else palette.surfaceSubtle)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "期限 $due",
                        color = if (highlightDue) palette.warning else palette.muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
            Text(
                text = todo.title,
                color = palette.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )

            todo.body.trim().takeIf { it.isNotEmpty() }?.let { body ->
                Text(
                    text = body,
                    color = palette.muted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            errorMessage?.let { err ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.dangerSubtle)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "完了できませんでした: $err",
                        color = palette.danger,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                todo.url?.takeIf { it.isNotBlank() }?.let { url ->
                    OutlinedButton(
                        onClick = { onOpenExternalUrl(url) },
                        border = BorderStroke(1.dp, palette.borderControl),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.surfaceRaised,
                            contentColor = palette.onSurface,
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("開く", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }

                OutlinedButton(
                    onClick = onComplete,
                    enabled = !isCompleting,
                    border = BorderStroke(
                        1.dp,
                        if (isCompleting) palette.borderSubtle else palette.borderControl,
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = palette.surfaceRaised,
                        contentColor = palette.onSurface,
                        disabledContainerColor = palette.surfaceSubtle,
                        disabledContentColor = palette.muted,
                    ),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics {
                            contentDescription = if (isCompleting) {
                                "${todo.title} を完了処理中"
                            } else {
                                "${todo.title} を完了にする"
                            }
                        },
                ) {
                    if (isCompleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = palette.primary,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("完了中…", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = palette.success,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("完了", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueTab(
    state: MainUiState,
    onPickFiles: () -> Unit,
    onRetryAll: () -> Unit,
    onTestConnection: () -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearCompleted: () -> Unit,
) {
    val palette = LocalButlerPalette.current
    val pendingItems = state.items.filter {
        it.status == QueueStatus.PENDING || it.status == QueueStatus.UPLOADING
    }
    val completedItems = state.items.filter {
        it.status == QueueStatus.SUCCEEDED || it.status == QueueStatus.FAILED_PERMANENT
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "status_card") {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = palette.surfaceRaised,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = if (pendingItems.isEmpty()) "待機中のファイルはありません" else "送信待ち ${pendingItems.size} 件",
                                color = palette.onSurface,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            Text(
                                text = state.config.serverUrl,
                                color = palette.muted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (state.isSyncing || state.connectionCheck.checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = palette.primary,
                            )
                        }
                    }

                    state.syncNotice?.let { notice ->
                        Text(
                            text = notice,
                            color = palette.muted,
                            fontSize = 13.sp,
                        )
                    }

                    state.connectionCheck.message?.let { msg ->
                        val ok = state.connectionCheck.ok == true
                        Text(
                            text = msg,
                            color = if (ok) palette.success else palette.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (pendingItems.isNotEmpty()) {
                            Button(
                                onClick = onRetryAll,
                                enabled = !state.isSyncing,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primary,
                                    contentColor = palette.onPrimary,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("今すぐ再送", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = onPickFiles,
                                border = BorderStroke(1.dp, palette.borderControl),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = palette.surfaceRaised,
                                    contentColor = palette.onSurface,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("ファイルを選択")
                            }
                        } else {
                            Button(
                                onClick = onPickFiles,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primary,
                                    contentColor = palette.onPrimary,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("ファイルを選択", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = onTestConnection,
                                enabled = !state.connectionCheck.checking,
                                border = BorderStroke(1.dp, palette.borderControl),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = palette.surfaceRaised,
                                    contentColor = palette.onSurface,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("接続テスト")
                            }
                        }
                    }
                }
            }
        }

        if (pendingItems.isNotEmpty()) {
            item(key = "pending_header") {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "送信待ち（接続復帰で自動再送）",
                    color = palette.muted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            items(pendingItems, key = { "pending_${it.id}" }) { item ->
                QueueItemCard(item = item, onDelete = { onDeleteItem(item.id) })
            }
        }

        item(key = "history_header") {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "送信履歴",
                    color = palette.muted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (completedItems.isNotEmpty()) {
                    TextButton(
                        onClick = onClearCompleted,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("履歴を消去", color = palette.muted, fontSize = 13.sp)
                    }
                }
            }
        }

        if (completedItems.isEmpty()) {
            item(key = "empty_history") {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.surfaceRaised,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "履歴はまだありません。共有メニューやファイル選択から CSV / XLSX / PDF / 書類画像（JPEG / PNG / WebP）を送ると自動で取り込まれます。",
                        color = palette.muted,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(completedItems, key = { "done_${it.id}" }) { item ->
                QueueItemCard(item = item, onDelete = null)
            }
        }
    }
}

@Composable
private fun QueueItemCard(
    item: IngestQueueItem,
    onDelete: (() -> Unit)?,
) {
    val palette = LocalButlerPalette.current
    val (badgeLabel, badgeTextColor, badgeBg) = when {
        item.status == QueueStatus.SUCCEEDED && item.hasShortfall ->
            Triple("不足あり", palette.danger, palette.dangerSubtle)
        item.status == QueueStatus.SUCCEEDED ->
            Triple("完了", palette.success, palette.successSubtle)
        item.status == QueueStatus.FAILED_PERMANENT ->
            Triple("失敗", palette.danger, palette.dangerSubtle)
        item.status == QueueStatus.UPLOADING ->
            Triple("送信中", palette.primary, palette.primarySubtle)
        else ->
            Triple("待機中", palette.warning, palette.warningSubtle)
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = palette.surfaceRaised,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9999.dp))
                            .background(badgeBg)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badgeLabel,
                            color = badgeTextColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = item.displayName,
                        color = palette.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }

                item.summary?.takeIf { it.isNotBlank() }?.let { summary ->
                    Text(
                        text = summary,
                        color = palette.onSurface,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }

                item.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(
                        text = err,
                        color = palette.danger,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }

                val metaLine = buildString {
                    append(formatTimestamp(item.updatedAtMs))
                    append(" ・ ")
                    append(AppUpdaterLogic.formatBytes(item.byteSize))
                    if (item.attemptCount > 0 && item.status == QueueStatus.PENDING) {
                        append(" ・ 再試行 ${item.attemptCount} 回")
                    }
                }
                Text(
                    text = metaLine,
                    color = palette.muted,
                    fontSize = 12.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            if (onDelete != null) {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "待機項目を削除",
                        tint = palette.muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    state: MainUiState,
    onSaveServerUrl: (String) -> Unit,
    onTestConnection: (String) -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onToggleBriefingNotifications: (Boolean) -> Unit,
    onRequestPostNotifications: () -> Unit,
    onOpenAppNotificationSettings: () -> Unit,
    onToggleAutoPromptDelete: (Boolean) -> Unit,
    onToggleNotificationForwarding: (Boolean) -> Unit,
    onSaveNotificationAllowlist: (List<String>) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onCheckUpdate: () -> Unit,
) {
    val palette = LocalButlerPalette.current
    var urlDraft by rememberSaveable(state.config.serverUrl) { mutableStateOf(state.config.serverUrl) }
    var allowlistDraft by rememberSaveable(state.config.notificationAllowlist) {
        mutableStateOf(state.config.notificationAllowlist.joinToString("\n"))
    }
    var allowlistSavedNotice by rememberSaveable { mutableStateOf(false) }

    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = palette.onSurface,
        unfocusedTextColor = palette.onSurface,
        focusedBorderColor = palette.primary,
        unfocusedBorderColor = palette.borderControl,
        cursorColor = palette.primary,
        focusedContainerColor = palette.surfaceSunken,
        unfocusedContainerColor = palette.surfaceSunken,
    )

    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = palette.onPrimary,
        checkedTrackColor = palette.primary,
        uncheckedThumbColor = palette.muted,
        uncheckedTrackColor = palette.surfaceSunken,
        uncheckedBorderColor = palette.borderControl,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Card 1: Server connection
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "接続先サーバー",
                    color = palette.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "home-butler URL（LAN / Tailscale）",
                    color = palette.muted,
                    fontSize = 13.sp,
                )
                OutlinedTextField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it },
                    singleLine = true,
                    shape = RoundedCornerShape(6.dp),
                    colors = textFieldColors,
                    placeholder = { Text(ButlerConfig.DEFAULT_SERVER_URL, color = palette.muted) },
                    modifier = Modifier.fillMaxWidth(),
                )
                state.connectionCheck.message?.let { msg ->
                    val ok = state.connectionCheck.ok == true
                    Text(
                        text = msg,
                        color = if (ok) palette.success else palette.danger,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { onSaveServerUrl(urlDraft) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.primary,
                            contentColor = palette.onPrimary,
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Text("保存", fontWeight = FontWeight.Medium)
                    }
                    OutlinedButton(
                        onClick = { onTestConnection(urlDraft) },
                        enabled = !state.connectionCheck.checking,
                        border = BorderStroke(1.dp, palette.borderControl),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.surfaceRaised,
                            contentColor = palette.onSurface,
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Text("接続テスト")
                    }
                }
            }
        }

        // Card 2: Briefing & reminder push notifications (default ON)
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "通知の受取",
                            color = palette.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "期限 1 週間前の先回り提案と、朝の「今日のやること」を Android 通知で受け取ります。",
                            color = palette.muted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = state.config.briefingNotificationsEnabled,
                        onCheckedChange = onToggleBriefingNotifications,
                        colors = switchColors,
                    )
                }

                HorizontalDivider(thickness = 1.dp, color = palette.borderSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = if (state.postNotificationsGranted) {
                                "通知権限: 許可済み"
                            } else {
                                "通知権限: 未許可"
                            },
                            color = if (state.postNotificationsGranted) palette.success else palette.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = if (state.postNotificationsGranted) {
                                "SSE 即時受信と定期チェックで取りこぼしを防ぎます"
                            } else {
                                "通知を表示するには Android の通知権限を許可してください"
                            },
                            color = palette.muted,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    OutlinedButton(
                        onClick = if (state.postNotificationsGranted) {
                            onOpenAppNotificationSettings
                        } else {
                            onRequestPostNotifications
                        },
                        border = BorderStroke(1.dp, palette.borderControl),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.surfaceRaised,
                            contentColor = palette.onSurface,
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(if (state.postNotificationsGranted) "通知設定" else "通知を許可")
                    }
                }
            }
        }

        // Card 3: Theme
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "表示テーマ",
                    color = palette.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        ThemeMode.SYSTEM to "システム",
                        ThemeMode.DARK to "Sumi",
                        ThemeMode.LIGHT to "Yuki",
                    ).forEach { (mode, label) ->
                        val active = state.config.themeMode == mode
                        OutlinedButton(
                            onClick = { onSelectTheme(mode) },
                            border = BorderStroke(1.dp, if (active) palette.primary else palette.borderControl),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (active) palette.primarySubtle else palette.surfaceRaised,
                                contentColor = if (active) palette.primary else palette.onSurface,
                            ),
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = label,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Card 4: Auto-prompt deleting original photos after image document upload
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "画像送信完了時に削除確認を自動で開く",
                        color = palette.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "書類画像の送信が完了した直後に、元の写真を削除する OS の確認画面を自動で開きます。オフライン待機中や送信失敗時は開きません。",
                        color = palette.muted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = state.config.autoPromptDeleteAfterImageUpload,
                    onCheckedChange = onToggleAutoPromptDelete,
                    colors = switchColors,
                )
            }
        }

        // Card 5: Optional payment notification forwarding (default OFF)
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "決済通知の自動転送（任意）",
                            color = palette.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "既定はオフです。許可したアプリの通知だけ転送し、認証コード・OTP は端末内で必ず破棄します。",
                            color = palette.muted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = state.config.notificationForwardingEnabled,
                        onCheckedChange = onToggleNotificationForwarding,
                        colors = switchColors,
                    )
                }

                if (state.config.notificationForwardingEnabled) {
                    HorizontalDivider(thickness = 1.dp, color = palette.borderSubtle)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (state.notificationAccessGranted) {
                                "通知アクセス権限: 許可済み"
                            } else {
                                "通知アクセス権限: 未許可"
                            },
                            color = if (state.notificationAccessGranted) palette.success else palette.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        OutlinedButton(
                            onClick = onOpenNotificationSettings,
                            border = BorderStroke(1.dp, palette.borderControl),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.surfaceRaised,
                                contentColor = palette.onSurface,
                            ),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("通知アクセス設定")
                        }
                    }

                    Text(
                        text = "許可パッケージ名（1行1件）",
                        color = palette.muted,
                        fontSize = 13.sp,
                    )
                    OutlinedTextField(
                        value = allowlistDraft,
                        onValueChange = {
                            allowlistDraft = it
                            allowlistSavedNotice = false
                        },
                        minLines = 3,
                        maxLines = 6,
                        shape = RoundedCornerShape(6.dp),
                        colors = textFieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val parsed = allowlistDraft
                                    .lines()
                                    .map { it.trim() }
                                    .filter { it.isNotEmpty() }
                                    .distinct()
                                onSaveNotificationAllowlist(parsed)
                                allowlistSavedNotice = true
                            },
                            border = BorderStroke(1.dp, palette.borderControl),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.surfaceRaised,
                                contentColor = palette.onSurface,
                            ),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("許可リストを保存")
                        }
                        if (allowlistSavedNotice) {
                            Text(
                                text = "保存しました",
                                color = palette.success,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
            }
        }

        // Card 6: App info & self-update
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "アプリ情報",
                        color = palette.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "バージョン v${BuildConfig.VERSION_NAME}",
                        color = palette.muted,
                        fontSize = 13.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                OutlinedButton(
                    onClick = onCheckUpdate,
                    border = BorderStroke(1.dp, palette.borderControl),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = palette.surfaceRaised,
                        contentColor = palette.onSurface,
                    ),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("更新を確認")
                }
            }
        }
    }
}

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd HH:mm")

private fun formatTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.systemDefault())
        .format(TIME_FORMATTER)
}
