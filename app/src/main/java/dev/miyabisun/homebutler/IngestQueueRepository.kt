package dev.miyabisun.homebutler

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

sealed interface UploadOutcome {
    data class Succeeded(val item: IngestQueueItem, val summary: String, val hasShortfall: Boolean) : UploadOutcome
    data class QueuedForRetry(val item: IngestQueueItem, val reason: String) : UploadOutcome
    data class FailedPermanent(val item: IngestQueueItem, val reason: String) : UploadOutcome
}

data class DrainSummary(
    val succeeded: Int,
    val retryPending: Int,
    val failedPermanent: Int,
)

data class EnqueuedEntry(
    val item: IngestQueueItem,
    val sourceUris: List<Pair<Uri, String>>,
)

data class BatchEnqueueResult(
    val entries: List<EnqueuedEntry>,
    val readErrors: List<String>,
    val rejectionError: String? = null,
)

class IngestQueueRepository(
    private val appContext: Context,
    private val db: IngestQueueDbHelper = IngestQueueDbHelper(appContext),
    private val apiClient: HomeButlerApiClient = HomeButlerApiClient(),
    private val queueDir: File = File(appContext.filesDir, "ingest_queue"),
) {
    fun enqueueBatch(uris: List<Uri>, intentMime: String?): BatchEnqueueResult {
        if (uris.isEmpty()) {
            return BatchEnqueueResult(
                entries = emptyList(),
                readErrors = emptyList(),
                rejectionError = "共有ファイルが見つかりません",
            )
        }
        val resolvedPairs = uris.map { uri -> uri to resolveMeta(uri, intentMime) }
        return when (val plan = IngestBatchPlanner.planBatch(resolvedPairs.map { it.second })) {
            is BatchPlan.Rejected -> BatchEnqueueResult(
                entries = emptyList(),
                readErrors = emptyList(),
                rejectionError = plan.message,
            )
            is BatchPlan.ImageBundle -> {
                val result = runCatching {
                    enqueueImageBundleResolved(resolvedPairs)
                }
                result.fold(
                    onSuccess = { item ->
                        BatchEnqueueResult(
                            entries = listOf(
                                EnqueuedEntry(
                                    item = item,
                                    sourceUris = resolvedPairs.map { (uri, meta) -> uri to meta.mimeType },
                                ),
                            ),
                            readErrors = emptyList(),
                        )
                    },
                    onFailure = { err ->
                        BatchEnqueueResult(
                            entries = emptyList(),
                            readErrors = listOf(err.message ?: err.javaClass.simpleName),
                        )
                    },
                )
            }
            is BatchPlan.IndividualFiles -> {
                val entries = mutableListOf<EnqueuedEntry>()
                val readErrors = mutableListOf<String>()
                for ((uri, meta) in resolvedPairs) {
                    runCatching {
                        enqueueSingleResolved(uri, meta)
                    }.onSuccess { item ->
                        entries += EnqueuedEntry(
                            item = item,
                            sourceUris = listOf(uri to meta.mimeType),
                        )
                    }.onFailure { err ->
                        readErrors += (err.message ?: err.javaClass.simpleName)
                    }
                }
                BatchEnqueueResult(entries = entries, readErrors = readErrors)
            }
        }
    }

    fun enqueueFromUri(uri: Uri, intentMime: String?): IngestQueueItem {
        val meta = resolveMeta(uri, intentMime)
        return enqueueSingleResolved(uri, meta)
    }

    fun enqueueImageBundle(uris: List<Uri>, intentMime: String?): IngestQueueItem {
        if (uris.isEmpty()) {
            throw IOException("共有ファイルが見つかりません")
        }
        if (uris.size > IngestBatchPlanner.MAX_DOCUMENT_IMAGE_PAGES) {
            throw IOException(
                "書類画像は一度に ${IngestBatchPlanner.MAX_DOCUMENT_IMAGE_PAGES} 枚まで送信できます（選択: ${uris.size} 枚）",
            )
        }
        val resolvedPairs = uris.map { uri -> uri to resolveMeta(uri, intentMime) }
        return enqueueImageBundleResolved(resolvedPairs)
    }

    private fun resolveMeta(uri: Uri, intentMime: String?): ResolvedFileMeta {
        val resolver = appContext.contentResolver
        val queriedName = queryDisplayName(uri)
        val resolverMime = runCatching { resolver.getType(uri) }.getOrNull()
        return ShareFileMetaResolver.resolve(
            displayName = queriedName,
            uriLastSegment = uri.lastPathSegment,
            resolverMime = resolverMime,
            intentMime = intentMime,
        )
    }

    private fun enqueueSingleResolved(uri: Uri, meta: ResolvedFileMeta): IngestQueueItem {
        ensureQueueDir()
        val copied = copyUriToQueue(uri, meta, IngestBatchPlanner.MAX_UPLOAD_BYTES)
        val id = db.insertPending(
            displayName = meta.displayName,
            mimeType = meta.mimeType,
            localPath = copied.localPath,
            byteSize = copied.byteSize,
            parts = listOf(copied),
        )
        return db.getById(id) ?: throw IOException("キュー登録に失敗しました")
    }

    private fun enqueueImageBundleResolved(
        resolvedPairs: List<Pair<Uri, ResolvedFileMeta>>,
    ): IngestQueueItem {
        ensureQueueDir()
        val copiedParts = mutableListOf<QueueFilePart>()
        var totalBytes = 0L
        try {
            for ((uri, meta) in resolvedPairs) {
                val remaining = IngestBatchPlanner.MAX_UPLOAD_BYTES - totalBytes
                if (remaining <= 0L) {
                    throw IOException("合計ファイルサイズが上限（50 MB）を超えています")
                }
                val part = copyUriToQueue(uri, meta, remaining)
                copiedParts += part
                totalBytes += part.byteSize
            }
        } catch (t: Throwable) {
            copiedParts.forEach { File(it.localPath).delete() }
            throw t
        }

        val metas = resolvedPairs.map { it.second }
        val bundleDisplayName = IngestBatchPlanner.formatBundleDisplayName(metas)
        val id = try {
            db.insertPending(
                displayName = bundleDisplayName,
                mimeType = metas.first().mimeType,
                localPath = copiedParts.first().localPath,
                byteSize = totalBytes,
                parts = copiedParts,
            )
        } catch (t: Throwable) {
            copiedParts.forEach { File(it.localPath).delete() }
            throw t
        }
        return db.getById(id) ?: throw IOException("キュー登録に失敗しました")
    }

    private fun copyUriToQueue(
        uri: Uri,
        meta: ResolvedFileMeta,
        maxBytes: Long,
    ): QueueFilePart {
        val uniqueName = "${UUID.randomUUID()}_${meta.displayName}"
        val destFile = File(queueDir, uniqueName)
        val bytesCopied = try {
            val stream = appContext.contentResolver.openInputStream(uri)
                ?: throw IOException("共有ファイルを開けませんでした")
            stream.use { input ->
                FileOutputStream(destFile).use { output ->
                    copyWithLimit(input, output, maxBytes)
                }
            }
        } catch (t: Throwable) {
            destFile.delete()
            throw t
        }

        if (bytesCopied <= 0L) {
            destFile.delete()
            throw IOException("共有ファイルが空です")
        }

        return QueueFilePart(
            displayName = meta.displayName,
            mimeType = meta.mimeType,
            localPath = destFile.absolutePath,
            byteSize = bytesCopied,
        )
    }

    private fun ensureQueueDir() {
        if (!queueDir.exists()) {
            queueDir.mkdirs()
        }
    }

    fun uploadItem(id: Long, serverUrl: String): UploadOutcome {
        val item = db.getById(id)
            ?: return UploadOutcome.FailedPermanent(
                IngestQueueItem(
                    id = id,
                    displayName = "",
                    mimeType = "application/octet-stream",
                    localPath = "",
                    byteSize = 0L,
                    status = QueueStatus.FAILED_PERMANENT,
                    attemptCount = 1,
                    lastError = "対象項目が見つかりません",
                    summary = null,
                    detectedKind = null,
                    hasShortfall = false,
                    createdAtMs = 0L,
                    updatedAtMs = 0L,
                ),
                "対象項目が見つかりません",
            )

        if (item.status == QueueStatus.SUCCEEDED) {
            return UploadOutcome.Succeeded(item, item.summary.orEmpty(), item.hasShortfall)
        }

        val parts = item.effectiveParts()
        val filesMissing = parts.isEmpty() || parts.any { !File(it.localPath).exists() }
        if (filesMissing) {
            deletePartFiles(parts)
            val reason = "一時キャッシュが見つかりません"
            db.markPermanentFailure(id, reason)
            val updated = db.getById(id) ?: item
            return UploadOutcome.FailedPermanent(updated, reason)
        }

        db.markUploading(id)
        val uploadParts = parts.map { part ->
            UploadPart(
                file = File(part.localPath),
                displayName = part.displayName,
                mimeType = part.mimeType,
            )
        }
        return when (
            val result = apiClient.uploadFiles(
                serverUrl = serverUrl,
                parts = uploadParts,
                explicitFilename = parts.first().displayName,
            )
        ) {
            is ApiResult.Success -> {
                val summary = IngestSummaryFormatter.format(result.data)
                val hasShortfall = result.data.hasShortfall == true
                deletePartFiles(parts)
                db.markSucceeded(
                    id = id,
                    summary = summary,
                    detectedKind = result.data.detectedKind,
                    hasShortfall = hasShortfall,
                )
                val updated = db.getById(id) ?: item
                UploadOutcome.Succeeded(updated, summary, hasShortfall)
            }
            is ApiResult.TransientError -> {
                db.markRetryableFailure(id, result.message)
                val updated = db.getById(id) ?: item
                UploadOutcome.QueuedForRetry(updated, result.message)
            }
            is ApiResult.PermanentError -> {
                deletePartFiles(parts)
                db.markPermanentFailure(id, result.message)
                val updated = db.getById(id) ?: item
                UploadOutcome.FailedPermanent(updated, result.message)
            }
        }
    }

    fun drainPending(serverUrl: String): DrainSummary {
        var succeeded = 0
        var retryPending = 0
        var failedPermanent = 0
        for (item in db.listPending()) {
            when (uploadItem(item.id, serverUrl)) {
                is UploadOutcome.Succeeded -> succeeded++
                is UploadOutcome.QueuedForRetry -> retryPending++
                is UploadOutcome.FailedPermanent -> failedPermanent++
            }
        }
        return DrainSummary(
            succeeded = succeeded,
            retryPending = retryPending,
            failedPermanent = failedPermanent,
        )
    }

    fun listAll(): List<IngestQueueItem> = db.listAll()

    fun listPending(): List<IngestQueueItem> = db.listPending()

    fun deleteItem(id: Long) {
        val item = db.getById(id)
        if (item != null) {
            deletePartFiles(item.effectiveParts())
        }
        db.deleteById(id)
    }

    fun clearCompleted() {
        db.clearCompleted()
    }

    private fun deletePartFiles(parts: List<QueueFilePart>) {
        for (part in parts) {
            if (part.localPath.isNotBlank()) {
                File(part.localPath).delete()
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme != "content") return uri.lastPathSegment
        return runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun copyWithLimit(
        input: java.io.InputStream,
        output: FileOutputStream,
        maxBytes: Long,
    ): Long {
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("ファイルサイズが上限（50 MB）を超えています")
            }
            output.write(buffer, 0, read)
        }
        return total
    }
}
