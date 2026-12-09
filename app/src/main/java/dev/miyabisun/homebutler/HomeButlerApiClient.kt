package dev.miyabisun.homebutler

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>
    data class TransientError(val message: String) : ApiResult<Nothing>
    data class PermanentError(val message: String) : ApiResult<Nothing>
}

data class UploadPart(
    val file: File,
    val displayName: String,
    val mimeType: String,
)

class HomeButlerApiClient(
    private val httpClient: OkHttpClient = defaultClient(),
) {
    fun checkHealth(serverUrl: String): ApiResult<Unit> {
        val base = normalizeServerUrl(serverUrl)
            ?: return ApiResult.PermanentError("サーバー URL の形式が不正です")
        val request = Request.Builder()
            .url("$base/api/health")
            .get()
            .build()
        return execute(request) { body ->
            val obj = runCatching { JSONObject(body) }.getOrNull()
            if (obj?.optString("status") == "ok") {
                ApiResult.Success(Unit)
            } else {
                ApiResult.TransientError("応答形式が想定と異なります")
            }
        }
    }

    fun uploadFile(
        serverUrl: String,
        file: File,
        displayName: String,
        mimeType: String,
        source: String = "android_share",
    ): ApiResult<IngestApiResponse> = uploadFiles(
        serverUrl = serverUrl,
        parts = listOf(UploadPart(file = file, displayName = displayName, mimeType = mimeType)),
        explicitFilename = displayName,
        source = source,
    )

    fun uploadFiles(
        serverUrl: String,
        parts: List<UploadPart>,
        explicitFilename: String = parts.firstOrNull()?.displayName.orEmpty(),
        source: String = "android_share",
    ): ApiResult<IngestApiResponse> {
        val base = normalizeServerUrl(serverUrl)
            ?: return ApiResult.PermanentError("サーバー URL の形式が不正です")
        if (parts.isEmpty()) {
            return ApiResult.PermanentError("送信対象ファイルが見つかりません")
        }
        if (parts.size > IngestBatchPlanner.MAX_DOCUMENT_IMAGE_PAGES) {
            return ApiResult.PermanentError(
                "一度に送信できるファイル数は ${IngestBatchPlanner.MAX_DOCUMENT_IMAGE_PAGES} 件までです",
            )
        }
        for (part in parts) {
            if (!part.file.exists() || !part.file.isFile) {
                return ApiResult.PermanentError("送信対象ファイルが見つかりません")
            }
        }

        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
        for (part in parts) {
            val mediaType = part.mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
            multipart.addFormDataPart("file", part.displayName, part.file.asRequestBody(mediaType))
        }
        val filename = explicitFilename.ifBlank { parts.first().displayName }
        multipart.addFormDataPart("filename", filename)
        multipart.addFormDataPart("source", source)

        val request = Request.Builder()
            .url("$base/api/ingest/file")
            .post(multipart.build())
            .build()

        return execute(request) { responseBody ->
            parseIngestResponse(responseBody)?.let { ApiResult.Success(it) }
                ?: ApiResult.TransientError("取り込み結果の解析に失敗しました")
        }
    }

    fun sendNotification(
        serverUrl: String,
        payload: NotificationPayload,
    ): ApiResult<Long> {
        val base = normalizeServerUrl(serverUrl)
            ?: return ApiResult.PermanentError("サーバー URL の形式が不正です")
        val json = JSONObject().apply {
            put("package_name", payload.packageName)
            if (payload.appName != null) put("app_name", payload.appName)
            put("title", payload.title)
            put("body", payload.body)
            put("received_at", payload.receivedAt)
        }
        val request = Request.Builder()
            .url("$base/api/ingest/notification")
            .post(json.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return execute(request) { responseBody ->
            val obj = runCatching { JSONObject(responseBody) }.getOrNull()
            val eventId = obj?.optLong("event_id", -1L) ?: -1L
            if (eventId >= 0L) {
                ApiResult.Success(eventId)
            } else {
                ApiResult.TransientError("通知送信の応答解析に失敗しました")
            }
        }
    }

    fun fetchBriefing(
        serverUrl: String,
        sinceSeq: Long = 0L,
    ): ApiResult<BriefingSnapshot> {
        val base = normalizeServerUrl(serverUrl)
            ?: return ApiResult.PermanentError("サーバー URL の形式が不正です")
        val safeSince = sinceSeq.coerceAtLeast(0L)
        val request = Request.Builder()
            .url("$base/api/briefing?since_seq=$safeSince")
            .get()
            .build()
        return execute(request) { responseBody ->
            BriefingJsonParser.parseBriefing(responseBody)?.let { ApiResult.Success(it) }
                ?: ApiResult.TransientError("ブリーフィングの解析に失敗しました")
        }
    }

    fun completeTodo(
        serverUrl: String,
        todoId: String,
    ): ApiResult<TodoCompleteResult> {
        val base = normalizeServerUrl(serverUrl)
            ?: return ApiResult.PermanentError("サーバー URL の形式が不正です")
        val trimmedId = todoId.trim()
        if (trimmedId.isEmpty()) {
            return ApiResult.PermanentError("ToDo ID が不正です")
        }
        val baseHttpUrl = base.toHttpUrlOrNull()
            ?: return ApiResult.PermanentError("サーバー URL の形式が不正です")
        val targetUrl = baseHttpUrl.newBuilder()
            .addPathSegments("api/todos")
            .addPathSegment(trimmedId)
            .addPathSegment("complete")
            .build()
        val request = Request.Builder()
            .url(targetUrl)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        return execute(request) { responseBody ->
            BriefingJsonParser.parseTodoCompleteResponse(responseBody)?.let { ApiResult.Success(it) }
                ?: ApiResult.TransientError("完了結果の解析に失敗しました")
        }
    }

    private fun <T> execute(
        request: Request,
        onSuccess: (String) -> ApiResult<T>,
    ): ApiResult<T> {
        return try {
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                when {
                    response.isSuccessful -> onSuccess(rawBody)
                    response.code == 408 || response.code == 429 || response.code >= 500 -> {
                        ApiResult.TransientError(extractErrorMessage(response.code, rawBody))
                    }
                    else -> {
                        ApiResult.PermanentError(extractErrorMessage(response.code, rawBody))
                    }
                }
            }
        } catch (e: IOException) {
            ApiResult.TransientError("通信エラー: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun extractErrorMessage(code: Int, rawBody: String): String {
        val parsed = runCatching { JSONObject(rawBody).optString("message").takeIf { it.isNotBlank() } }.getOrNull()
        return parsed?.let { "HTTP $code: $it" } ?: "HTTP $code"
    }

    private fun parseIngestResponse(rawBody: String): IngestApiResponse? {
        val obj = runCatching { JSONObject(rawBody) }.getOrNull() ?: return null
        val importReport = obj.optJSONObject("import_report")
        val runway = obj.optJSONObject("runway_summary")
        val document = obj.optJSONObject("document")
        val docLabel = document?.let { doc ->
            doc.optString("issuer").takeIf { it.isNotBlank() }
                ?: doc.optString("display_name").takeIf { it.isNotBlank() }
                ?: doc.optString("source_filename").takeIf { it.isNotBlank() }
        }
        return IngestApiResponse(
            eventId = obj.optLong("event_id", 0L),
            detectedKind = obj.optString("detected_kind", ""),
            status = obj.optString("status", ""),
            totalRows = importReport?.optIntOrNull("total_rows"),
            imported = importReport?.optIntOrNull("imported"),
            deduplicated = importReport?.optIntOrNull("deduplicated"),
            reconciledTentative = importReport?.optIntOrNull("reconciled_tentative"),
            needsReview = importReport?.optIntOrNull("needs_review"),
            settledBills = importReport?.optIntOrNull("settled_bills"),
            moneytreeSyncTodoClosed = obj.optBoolean("moneytree_sync_todo_closed", false),
            hasShortfall = runway?.optBooleanOrNull("has_shortfall"),
            shortfallCount = runway?.optIntOrNull("shortfall_count"),
            freeCashYen = runway?.optLongOrNull("free_cash_yen"),
            documentLabel = docLabel,
        )
    }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null

    private fun JSONObject.optLongOrNull(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key) else null

    private fun JSONObject.optBooleanOrNull(key: String): Boolean? =
        if (has(key) && !isNull(key)) optBoolean(key) else null

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .build()
    }
}
