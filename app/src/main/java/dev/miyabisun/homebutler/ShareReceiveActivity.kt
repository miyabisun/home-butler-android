package dev.miyabisun.homebutler

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.core.content.ContextCompat
import dev.miyabisun.homebutler.ui.HomeButlerTheme
import dev.miyabisun.homebutler.ui.LocalButlerPalette
import java.util.concurrent.Executors

internal sealed interface ShareSheetState {
    data class Working(val message: String) : ShareSheetState
    data class Completed(
        val fileNames: List<String>,
        val summaries: List<String>,
        val hasShortfall: Boolean,
        val isDocumentOnly: Boolean = false,
        val deletablePhotoUris: List<Uri> = emptyList(),
        val deleteNotice: String? = null,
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

internal object ShareOutcomeEvaluator {
    fun buildState(
        fileNames: List<String>,
        summaries: List<String>,
        anyShortfall: Boolean,
        isDocumentOnly: Boolean,
        queuedOffline: Int,
        pendingTotal: Int,
        lastRetryReason: String,
        permanentErrors: List<String>,
        resolvedDeletablePhotoUris: List<Uri>,
    ): ShareSheetState = when {
        queuedOffline > 0 -> ShareSheetState.QueuedOffline(
            fileNames = fileNames,
            pendingCount = pendingTotal,
            reason = lastRetryReason,
        )
        permanentErrors.isNotEmpty() && summaries.isEmpty() -> ShareSheetState.Failed(
            title = "取り込みに失敗しました",
            detail = permanentErrors.joinToString("\n"),
        )
        else -> ShareSheetState.Completed(
            fileNames = fileNames,
            summaries = summaries,
            hasShortfall = anyShortfall,
            isDocumentOnly = isDocumentOnly,
            deletablePhotoUris = resolvedDeletablePhotoUris,
        )
    }

    fun shouldAutoPromptDelete(
        state: ShareSheetState,
        autoPromptSettingEnabled: Boolean,
    ): Boolean =
        autoPromptSettingEnabled &&
            state is ShareSheetState.Completed &&
            state.deletablePhotoUris.isNotEmpty()
}

class ShareReceiveActivity : ComponentActivity() {
    private lateinit var configStore: ButlerConfigStore
    private lateinit var repository: IngestQueueRepository
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var themeMode by mutableStateOf(ThemeMode.SYSTEM)
    private var sheetState by mutableStateOf<ShareSheetState>(
        ShareSheetState.Working("共有ファイルを受け取っています…"),
    )
    private var pendingDeleteUris: List<Uri> = emptyList()
    private var autoDeletePrompted: Boolean = false

    private val deleteRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            finish()
        }
        // On cancel (RESULT_CANCELED), remain on the Completed bottom sheet without showing an error.
    }

    private val readMediaImagesPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val uris = pendingDeleteUris
        pendingDeleteUris = emptyList()
        val granted = results[Manifest.permission.READ_MEDIA_IMAGES] == true ||
            results[Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED] == true
        if (granted && uris.isNotEmpty()) {
            launchMediaStoreDeleteRequest(uris, allowPermissionRequest = false)
        } else if (uris.isNotEmpty()) {
            updateCompletedDeleteNotice("写真の読み取り権限が許可されていないため、元の写真を削除できませんでした。")
        }
    }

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
                    onDeleteOriginalPhotos = { uris ->
                        launchMediaStoreDeleteRequest(uris, allowPermissionRequest = true)
                    },
                )
            }
        }

        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingDeleteUris = emptyList()
        autoDeletePrompted = false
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
                detail = "Moneytree の明細（CSV / XLSX）、請求 PDF、または書類画像（JPEG / PNG / WebP）を共有してください。",
            )
            return
        }

        sheetState = ShareSheetState.Working("home-butler へ送信しています（${uris.size} 件）…")
        val intentMime = incoming?.type

        ioExecutor.execute {
            val config = configStore.load()
            val batch = repository.enqueueBatch(uris, intentMime)

            if (batch.rejectionError != null) {
                runOnUiThread {
                    sheetState = ShareSheetState.Failed(
                        title = "送信できません",
                        detail = batch.rejectionError,
                    )
                }
                return@execute
            }

            if (batch.entries.isEmpty()) {
                runOnUiThread {
                    sheetState = ShareSheetState.Failed(
                        title = "共有ファイルを読み込めませんでした",
                        detail = batch.readErrors.firstOrNull() ?: "アクセス権または形式を確認してください。",
                    )
                }
                return@execute
            }

            val summaries = mutableListOf<String>()
            var anyShortfall = false
            var allSucceededAreDocuments = true
            var queuedOffline = 0
            var lastRetryReason = ""
            val permanentErrors = mutableListOf<String>()
            val succeededSourceUris = mutableListOf<Pair<Uri, String>>()

            for (entry in batch.entries) {
                when (val outcome = repository.uploadItem(entry.item.id, config.serverUrl)) {
                    is UploadOutcome.Succeeded -> {
                        summaries += outcome.summary
                        if (outcome.hasShortfall) anyShortfall = true
                        val kind = outcome.item.detectedKind
                        if (kind != "pdf_document" && kind != "image_document") {
                            allSucceededAreDocuments = false
                        }
                        succeededSourceUris += entry.sourceUris
                    }
                    is UploadOutcome.QueuedForRetry -> {
                        queuedOffline++
                        lastRetryReason = outcome.reason
                    }
                    is UploadOutcome.FailedPermanent -> {
                        permanentErrors += "${entry.item.displayName}: ${outcome.reason}"
                    }
                }
            }

            if (queuedOffline > 0) {
                IngestUploadScheduler.enqueue(this)
            }

            val pendingTotal = repository.listPending().size
            val names = batch.entries.map { it.item.displayName }
            val deletableUris = if (queuedOffline == 0 && succeededSourceUris.isNotEmpty()) {
                MediaStoreUriResolver.resolveAllForImages(this, succeededSourceUris)
            } else {
                emptyList()
            }

            val nextState = ShareOutcomeEvaluator.buildState(
                fileNames = names,
                summaries = summaries,
                anyShortfall = anyShortfall,
                isDocumentOnly = summaries.isNotEmpty() && allSucceededAreDocuments,
                queuedOffline = queuedOffline,
                pendingTotal = pendingTotal,
                lastRetryReason = lastRetryReason,
                permanentErrors = permanentErrors,
                resolvedDeletablePhotoUris = deletableUris,
            )

            runOnUiThread {
                sheetState = nextState
                if (
                    !autoDeletePrompted &&
                    ShareOutcomeEvaluator.shouldAutoPromptDelete(
                        state = nextState,
                        autoPromptSettingEnabled = config.autoPromptDeleteAfterImageUpload,
                    )
                ) {
                    autoDeletePrompted = true
                    val completed = nextState as ShareSheetState.Completed
                    launchMediaStoreDeleteRequest(completed.deletablePhotoUris, allowPermissionRequest = true)
                }
            }
        }
    }

    private fun launchMediaStoreDeleteRequest(
        uris: List<Uri>,
        allowPermissionRequest: Boolean,
    ) {
        if (uris.isEmpty()) return
        try {
            val pendingIntent = MediaStore.createDeleteRequest(contentResolver, uris)
            val request = IntentSenderRequest.Builder(pendingIntent.intentSender).build()
            deleteRequestLauncher.launch(request)
        } catch (_: SecurityException) {
            handleDeletePermissionOrError(uris, allowPermissionRequest)
        } catch (_: IllegalArgumentException) {
            handleDeletePermissionOrError(uris, allowPermissionRequest)
        } catch (t: Throwable) {
            updateCompletedDeleteNotice("元の写真を削除できませんでした: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun handleDeletePermissionOrError(
        uris: List<Uri>,
        allowPermissionRequest: Boolean,
    ) {
        val hasFullAccess = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_MEDIA_IMAGES,
        ) == PackageManager.PERMISSION_GRANTED
        if (allowPermissionRequest && !hasFullAccess) {
            pendingDeleteUris = uris
            readMediaImagesPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                ),
            )
        } else {
            updateCompletedDeleteNotice("元の写真が見つからないか、削除権限がないため削除できませんでした。")
        }
    }

    private fun updateCompletedDeleteNotice(notice: String) {
        val current = sheetState
        if (current is ShareSheetState.Completed) {
            sheetState = current.copy(deleteNotice = notice)
        }
    }
}

@Composable
internal fun ShareBottomSheetOverlay(
    state: ShareSheetState,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit,
    onDeleteOriginalPhotos: (List<Uri>) -> Unit,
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
            border = BorderStroke(1.dp, palette.borderSubtle),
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
                                color = palette.primary,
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
                            val badgeBg = if (state.hasShortfall) palette.dangerSubtle else palette.successSubtle
                            val badgeFg = if (state.hasShortfall) palette.danger else palette.success
                            val badgeText = when {
                                state.hasShortfall -> "入金不足あり"
                                state.isDocumentOnly -> "取り込み完了"
                                else -> "突合完了"
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(badgeBg)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = badgeText,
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

                        state.deleteNotice?.let { notice ->
                            Text(
                                text = notice,
                                color = palette.danger,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                            )
                        }

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (state.deletablePhotoUris.isNotEmpty()) {
                                val deleteLabel = if (state.deletablePhotoUris.size == 1) {
                                    "元の写真を削除"
                                } else {
                                    "元の写真を削除（${state.deletablePhotoUris.size} 枚）"
                                }
                                OutlinedButton(
                                    onClick = { onDeleteOriginalPhotos(state.deletablePhotoUris) },
                                    border = BorderStroke(1.dp, palette.danger),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = palette.dangerSubtle,
                                        contentColor = palette.danger,
                                    ),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        text = deleteLabel,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }

                            Button(
                                onClick = onDismiss,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primary,
                                    contentColor = palette.onPrimary,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("元の画面へ戻る", fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    is ShareSheetState.QueuedOffline -> {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9999.dp))
                                .background(palette.warningSubtle)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "自動再送キューへ保存",
                                color = palette.warning,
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
                                    containerColor = palette.primary,
                                    contentColor = palette.onPrimary,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("元の画面へ戻る", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = onOpenApp,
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
                                Text("キューを確認")
                            }
                        }
                    }

                    is ShareSheetState.Failed -> {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9999.dp))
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
                                    containerColor = palette.primary,
                                    contentColor = palette.onPrimary,
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("閉じる", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = onOpenApp,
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
                                Text("設定を確認")
                            }
                        }
                    }
                }
            }
        }
    }
}
