package dev.miyabisun.homebutler

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface SseStreamResult {
    data object Completed : SseStreamResult
    data object Cancelled : SseStreamResult
    data class Failed(val message: String) : SseStreamResult
}

/**
 * Lightweight OkHttp-based SSE subscriber for `GET <serverUrl>/api/events?stream=true`.
 */
class BriefingSseClient(
    private val httpClient: OkHttpClient = defaultSseClient(),
) {
    /**
     * Opens an SSE stream starting after [sinceSeq] and invokes [onNotification] for each parsed event.
     * Registers the active [Call] via [onCallCreated] so callers can cancel immediately on network loss.
     */
    fun stream(
        serverUrl: String,
        sinceSeq: Long,
        onCallCreated: (Call) -> Unit = {},
        onConnected: () -> Unit = {},
        onNotification: (PushNotificationItem) -> Unit,
    ): SseStreamResult {
        val base = normalizeServerUrl(serverUrl)
            ?: return SseStreamResult.Failed("サーバー URL の形式が不正です")
        val url = "$base/api/events?stream=true&since_seq=${sinceSeq.coerceAtLeast(0L)}"
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .get()
        if (sinceSeq > 0L) {
            reqBuilder.header("Last-Event-ID", sinceSeq.toString())
        }
        val call = httpClient.newCall(reqBuilder.build())
        onCallCreated(call)

        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return SseStreamResult.Failed("HTTP ${response.code}")
                }
                val body = response.body
                    ?: return SseStreamResult.Failed("空のストリーム応答")
                onConnected()

                val parser = SseEventParser()
                body.charStream().buffered().use { reader ->
                    while (!call.isCanceled()) {
                        val line = reader.readLine() ?: break
                        val frame = parser.feedLine(line) ?: continue
                        val item = BriefingJsonParser.parsePushNotification(frame.data) ?: continue
                        onNotification(item)
                    }
                    parser.flush()?.let { frame ->
                        BriefingJsonParser.parsePushNotification(frame.data)?.let(onNotification)
                    }
                }
                if (call.isCanceled()) SseStreamResult.Cancelled else SseStreamResult.Completed
            }
        } catch (e: IOException) {
            if (call.isCanceled()) {
                SseStreamResult.Cancelled
            } else {
                SseStreamResult.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    companion object {
        fun defaultSseClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            // Server sends keep-alive every 15s; 45s read timeout detects silent TCP drops.
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}
