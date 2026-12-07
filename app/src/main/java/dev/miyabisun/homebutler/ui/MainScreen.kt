package dev.miyabisun.homebutler.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.miyabisun.homebutler.AppUpdaterLogic
import dev.miyabisun.homebutler.BuildConfig
import dev.miyabisun.homebutler.ButlerConfig
import dev.miyabisun.homebutler.IngestQueueItem
import dev.miyabisun.homebutler.QueueStatus
import dev.miyabisun.homebutler.ThemeMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class MainTab(val label: String) {
    QUEUE("送信"),
    SETTINGS("設定"),
}

data class ConnectionCheckState(
    val checking: Boolean = false,
    val ok: Boolean? = null,
    val message: String? = null,
)

data class MainUiState(
    val config: ButlerConfig,
    val items: List<IngestQueueItem>,
    val isSyncing: Boolean = false,
    val syncNotice: String? = null,
    val connectionCheck: ConnectionCheckState = ConnectionCheckState(),
    val notificationAccessGranted: Boolean = false,
)

@Composable
fun MainScreen(
    state: MainUiState,
    onPickFiles: () -> Unit,
    onRetryAll: () -> Unit,
    onTestConnection: (String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearCompleted: () -> Unit,
    onSaveServerUrl: (String) -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onToggleAutoPromptDelete: (Boolean) -> Unit,
    onToggleNotificationForwarding: (Boolean) -> Unit,
    onSaveNotificationAllowlist: (List<String>) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onCheckUpdate: () -> Unit,
) {
    val palette = LocalButlerPalette.current
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.QUEUE) }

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
                .background(palette.washBase)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Home Butler",
                color = palette.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                MainTab.entries.forEach { tab ->
                    val active = tab == selectedTab
                    Box(
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) palette.accentSubtle else palette.surface)
                            .clickable(role = Role.Tab) { selectedTab = tab }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tab.label,
                            color = if (active) palette.accent else palette.muted,
                            fontSize = 14.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = palette.border)

        when (selectedTab) {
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
                onToggleAutoPromptDelete = onToggleAutoPromptDelete,
                onToggleNotificationForwarding = onToggleNotificationForwarding,
                onSaveNotificationAllowlist = onSaveNotificationAllowlist,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onCheckUpdate = onCheckUpdate,
            )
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
                shape = RoundedCornerShape(10.dp),
                color = palette.surfaceRaised,
                border = BorderStroke(1.dp, palette.border),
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
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                color = palette.accent,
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
                            color = if (ok) palette.ok else palette.danger,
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
                                    containerColor = palette.accent,
                                    contentColor = palette.onAccent,
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("今すぐ再送", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = onPickFiles,
                                border = BorderStroke(1.dp, palette.border),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.onSurface),
                                shape = RoundedCornerShape(8.dp),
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
                                    containerColor = palette.accent,
                                    contentColor = palette.onAccent,
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("ファイルを選択", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = onTestConnection,
                                enabled = !state.connectionCheck.checking,
                                border = BorderStroke(1.dp, palette.border),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.onSurface),
                                shape = RoundedCornerShape(8.dp),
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
                    shape = RoundedCornerShape(10.dp),
                    color = palette.surfaceRaised,
                    border = BorderStroke(1.dp, palette.border),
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
            Triple("完了", palette.ok, palette.okSubtle)
        item.status == QueueStatus.FAILED_PERMANENT ->
            Triple("失敗", palette.danger, palette.dangerSubtle)
        item.status == QueueStatus.UPLOADING ->
            Triple("送信中", palette.accent, palette.accentSubtle)
        else ->
            Triple("待機中", palette.accent, palette.accentSubtle)
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = palette.surfaceRaised,
        border = BorderStroke(1.dp, palette.border),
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
                            .clip(RoundedCornerShape(4.dp))
                            .background(badgeBg)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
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
        focusedBorderColor = palette.accent,
        unfocusedBorderColor = palette.border,
        cursorColor = palette.accent,
        focusedContainerColor = palette.surface,
        unfocusedContainerColor = palette.surface,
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
            shape = RoundedCornerShape(10.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.border),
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
                    colors = textFieldColors,
                    placeholder = { Text(ButlerConfig.DEFAULT_SERVER_URL, color = palette.muted) },
                    modifier = Modifier.fillMaxWidth(),
                )
                state.connectionCheck.message?.let { msg ->
                    val ok = state.connectionCheck.ok == true
                    Text(
                        text = msg,
                        color = if (ok) palette.ok else palette.danger,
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
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Text("保存", fontWeight = FontWeight.Medium)
                    }
                    OutlinedButton(
                        onClick = { onTestConnection(urlDraft) },
                        enabled = !state.connectionCheck.checking,
                        border = BorderStroke(1.dp, palette.border),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.onSurface),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Text("接続テスト")
                    }
                }
            }
        }

        // Card 2: Theme
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.border),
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
                        ThemeMode.LIGHT to "Kinari",
                    ).forEach { (mode, label) ->
                        val active = state.config.themeMode == mode
                        OutlinedButton(
                            onClick = { onSelectTheme(mode) },
                            border = BorderStroke(1.dp, if (active) palette.accent else palette.border),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (active) palette.accentSubtle else palette.surface,
                                contentColor = if (active) palette.accent else palette.onSurface,
                            ),
                            shape = RoundedCornerShape(8.dp),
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

        // Card 3: Auto-prompt deleting original photos after image document upload
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.border),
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
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = palette.onAccent,
                        checkedTrackColor = palette.accent,
                        uncheckedThumbColor = palette.muted,
                        uncheckedTrackColor = palette.surface,
                        uncheckedBorderColor = palette.muted,
                    ),
                )
            }
        }

        // Card 4: Optional payment notification forwarding (default OFF)
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.border),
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
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.accent,
                            uncheckedThumbColor = palette.muted,
                            uncheckedTrackColor = palette.surface,
                            uncheckedBorderColor = palette.muted,
                        ),
                    )
                }

                if (state.config.notificationForwardingEnabled) {
                    HorizontalDivider(thickness = 1.dp, color = palette.border)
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
                            color = if (state.notificationAccessGranted) palette.ok else palette.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        OutlinedButton(
                            onClick = onOpenNotificationSettings,
                            border = BorderStroke(1.dp, palette.border),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.onSurface),
                            shape = RoundedCornerShape(8.dp),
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
                            border = BorderStroke(1.dp, palette.border),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.onSurface),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("許可リストを保存")
                        }
                        if (allowlistSavedNotice) {
                            Text(
                                text = "保存しました",
                                color = palette.ok,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
            }
        }

        // Card 4: App info & self-update
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.border),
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
                    border = BorderStroke(1.dp, palette.border),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.onSurface),
                    shape = RoundedCornerShape(8.dp),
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
