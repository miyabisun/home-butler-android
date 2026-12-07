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

class IngestQueueRepository(
    private val appContext: Context,
    private val db: IngestQueueDbHelper = IngestQueueDbHelper(appContext),
    private val apiClient: HomeButlerApiClient = HomeButlerApiClient(),
    private val queueDir: File = File(appContext.filesDir, "ingest_queue"),
) {
    fun enqueueFromUri(uri: Uri, intentMime: String?): IngestQueueItem {
        if (!queueDir.exists()) {
            queueDir.mkdirs()
        }
        val resolver = appContext.contentResolver
        val queriedName = queryDisplayName(uri)
        val resolverMime = runCatching { resolver.getType(uri) }.getOrNull()
        val meta = ShareFileMetaResolver.resolve(
            displayName = queriedName,
            uriLastSegment = uri.lastPathSegment,
            resolverMime = resolverMime,
            intentMime = intentMime,
        )

        val uniqueName = "${UUID.randomUUID()}_${meta.displayName}"
        val destFile = File(queueDir, uniqueName)

        val bytesCopied = try {
            val stream = resolver.openInputStream(uri)
                ?: throw IOException("共有ファイルを開けませんでした")
            stream.use { input ->
                FileOutputStream(destFile).use { output ->
                    copyWithLimit(input, output, MAX_UPLOAD_BYTES)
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

        val id = db.insertPending(
            displayName = meta.displayName,
            mimeType = meta.mimeType,
            localPath = destFile.absolutePath,
            byteSize = bytesCopied,
        )
        return db.getById(id) ?: throw IOException("キュー登録に失敗しました")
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

        val localFile = File(item.localPath)
        if (item.localPath.isBlank() || !localFile.exists()) {
            val reason = "一時キャッシュが見つかりません"
            db.markPermanentFailure(id, reason)
            val updated = db.getById(id) ?: item
            return UploadOutcome.FailedPermanent(updated, reason)
        }

        db.markUploading(id)
        return when (
            val result = apiClient.uploadFile(
                serverUrl = serverUrl,
                file = localFile,
                displayName = item.displayName,
                mimeType = item.mimeType,
            )
        ) {
            is ApiResult.Success -> {
                val summary = IngestSummaryFormatter.format(result.data)
                val hasShortfall = result.data.hasShortfall == true
                localFile.delete()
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
                localFile.delete()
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
        if (item != null && item.localPath.isNotBlank()) {
            File(item.localPath).delete()
        }
        db.deleteById(id)
    }

    fun clearCompleted() {
        db.clearCompleted()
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

    companion object {
        private const val MAX_UPLOAD_BYTES = 50L * 1024L * 1024L
    }
}
