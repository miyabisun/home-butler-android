package dev.miyabisun.homebutler

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.miyabisun.homebutler.ui.HomeButlerTheme
import dev.miyabisun.homebutler.ui.LocalButlerPalette
import java.util.concurrent.Executors

private sealed interface ShareSheetState {
    data class Working(val message: String) : ShareSheetState
    data class Completed(
        val fileNames: List<String>,
        val summaries: List<String>,
        val hasShortfall: Boolean,
    ) : ShareSheetState

    data class QueuedOffline(
        val fileNames: List<String>,
        val pendingCount: Int,
        val reason: String,
    ) : ShareSheetState

    data class Failed(
        val title: String,
        val detail: String,
    ) : ShareSheetState
}

class ShareReceiveActivity : ComponentActivity() {
    private lateinit var configStore: ButlerConfigStore
    private lateinit var repository: IngestQueueRepository
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var themeMode by mutableStateOf(ThemeMode.SYSTEM)
    private var sheetState by mutableStateOf<ShareSheetState>(
        ShareSheetState.Working("共有ファイルを受け取っています…"),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configStore = ButlerConfigStore(this)
        repository = IngestQueueRepository(this)
        themeMode = configStore.load().themeMode

        setContent {
            HomeButlerTheme(themeMode = themeMode, updateSystemBars = false) {
                ShareBottomSheetOverlay(
                    state = sheetState,
                    onDismiss = { finish() },
                    onOpenApp = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            },
                        )
                        finish()
                    },
                )
            }
        }

        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onDestroy() {
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun handleShareIntent(incoming: Intent?) {
        val uris = ShareIntentExtractor.extractUris(incoming)
        if (uris.isEmpty()) {
            sheetState = ShareSheetState.Failed(
                title = "共有ファイルが見つかりません",
                detail = "Moneytree の明細（CSV / XLSX）または請求 PDF を共有してください。",
            )
            return
        }

        sheetState = ShareSheetState.Working("home-butler へ送信しています（${uris.size} 件）…")
        val intentMime = incoming?.type

        ioExecutor.execute {
            val serverUrl = configStore.load().serverUrl
            val enqueued = mutableListOf<IngestQueueItem>()
            val readErrors = mutableListOf<String>()

            for (uri in uris) {
                runCatching {
                    repository.enqueueFromUri(uri, intentMime)
                }.onSuccess { item ->
                    enqueued += item
                }.onFailure { err ->
                    readErrors += (err.message ?: err.javaClass.simpleName)
                }
            }

            if (enqueued.isEmpty()) {
                runOnUiThread {
                    sheetState = ShareSheetState.Failed(
                        title = "共有ファイルを読み込めませんでした",
                        detail = readErrors.firstOrNull() ?: "アクセス権または形式を確認してください。",
                    )
                }
                return@execute
            }

            val summaries = mutableListOf<String>()
            var anyShortfall = false
            var queuedOffline = 0
            var lastRetryReason = ""
            val permanentErrors = mutableListOf<String>()

            for (item in enqueued) {
                when (val outcome = repository.uploadItem(item.id, serverUrl)) {
                    is UploadOutcome.Succeeded -> {
                        summaries += outcome.summary
                        if (outcome.hasShortfall) anyShortfall = true
                    }
                    is UploadOutcome.QueuedForRetry -> {
                        queuedOffline++
                        lastRetryReason = outcome.reason
                    }
                    is UploadOutcome.FailedPermanent -> {
                        permanentErrors += "${item.displayName}: ${outcome.reason}"
                    }
                }
            }

            if (queuedOffline > 0) {
                IngestUploadScheduler.enqueue(this)
            }

            val pendingTotal = repository.listPending().size
            val names = enqueued.map { it.displayName }

            val nextState = when {
                queuedOffline > 0 -> ShareSheetState.QueuedOffline(
                    fileNames = names,
                    pendingCount = pendingTotal,
                    reason = lastRetryReason,
                )
                permanentErrors.isNotEmpty() && summaries.isEmpty() -> ShareSheetState.Failed(
                    title = "取り込みに失敗しました",
                    detail = permanentErrors.joinToString("\n"),
                )
                else -> ShareSheetState.Completed(
                    fileNames = names,
                    summaries = summaries,
                    hasShortfall = anyShortfall,
                )
            }

            runOnUiThread {
                sheetState = nextState
            }
        }
    }
}

@Composable
private fun ShareBottomSheetOverlay(
    state: ShareSheetState,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit,
) {
    val palette = LocalButlerPalette.current
    val backdropInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.scrim)
            .clickable(
                interactionSource = backdropInteraction,
                indication = null,
                onClick = {
                    if (state !is ShareSheetState.Working) onDismiss()
                },
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            color = palette.surfaceRaised,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (state) {
                    is ShareSheetState.Working -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp,
                                color = palette.accent,
                            )
                            Text(
                                text = state.message,
                                color = palette.onSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    is ShareSheetState.Completed -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val badgeBg = if (state.hasShortfall) palette.dangerSubtle else palette.okSubtle
                            val badgeFg = if (state.hasShortfall) palette.danger else palette.ok
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(badgeBg)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = if (state.hasShortfall) "入金不足あり" else "突合完了",
                                    color = badgeFg,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text(
                                text = state.fileNames.joinToString(", "),
                                color = palette.muted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        state.summaries.forEach { line ->
                            Text(
                                text = line,
                                color = palette.onSurface,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 23.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }

                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accent,
                                contentColor = palette.onAccent,
                            ),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                        ) {
                            Text("元の画面へ戻る", fontWeight = FontWeight.Medium)
                        }
                    }

                    is ShareSheetState.QueuedOffline -> {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(palette.accentSubtle)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "自動再送キューへ保存",
                                color = palette.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = "接続復帰後に自動送信します（待機 ${state.pendingCount} 件）",
                            color = palette.onSurface,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                        Text(
                            text = "${state.fileNames.joinToString(", ")}\n${state.reason}",
                            color = palette.muted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Button(
                                onClick = onDismiss,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = palette.onAccent,
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("元の画面へ戻る", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = onOpenApp,
                                border = BorderStroke(1.dp, palette.border),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.onSurface),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("キューを確認")
                            }
                        }
                    }

                    is ShareSheetState.Failed -> {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(palette.dangerSubtle)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "送信失敗",
                                color = palette.danger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = state.title,
                            color = palette.onSurface,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = state.detail,
                            color = palette.muted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Button(
                                onClick = onDismiss,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = palette.onAccent,
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("閉じる", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = onOpenApp,
                                border = BorderStroke(1.dp, palette.border),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.onSurface),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("設定を確認")
                            }
                        }
                    }
                }
            }
        }
    }
}
