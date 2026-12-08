package dev.miyabisun.homebutler

data class SseFrame(
    val id: String? = null,
    val event: String? = null,
    val data: String,
)

/**
 * Stateful line-by-line parser for Server-Sent Events (text/event-stream).
 */
class SseEventParser {
    private var currentId: String? = null
    private var currentEvent: String? = null
    private val dataLines = mutableListOf<String>()

    /**
     * Feeds a single line (without trailing CR/LF).
     * Returns a completed [SseFrame] when an empty line dispatches a frame with data.
     */
    fun feedLine(rawLine: String): SseFrame? {
        val line = rawLine.trimEnd('\r')
        if (line.isEmpty()) {
            return dispatch()
        }
        // Comment / keep-alive line (e.g. ": keep-alive")
        if (line.startsWith(":")) {
            return null
        }
        val colonIdx = line.indexOf(':')
        val field: String
        val value: String
        if (colonIdx == -1) {
            field = line
            value = ""
        } else {
            field = line.substring(0, colonIdx)
            val afterColon = line.substring(colonIdx + 1)
            value = if (afterColon.startsWith(" ")) afterColon.substring(1) else afterColon
        }
        when (field) {
            "id" -> if (!value.contains('\u0000')) currentId = value
            "event" -> currentEvent = value
            "data" -> dataLines += value
        }
        return null
    }

    /**
     * Flushes any buffered event at EOF.
     */
    fun flush(): SseFrame? = dispatch()

    private fun dispatch(): SseFrame? {
        if (dataLines.isEmpty()) {
            currentEvent = null
            return null
        }
        val frame = SseFrame(
            id = currentId,
            event = currentEvent,
            data = dataLines.joinToString("\n"),
        )
        currentEvent = null
        dataLines.clear()
        return frame
    }
}

object SseBackoffPolicy {
    const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 60_000L

    /**
     * Computes exponential backoff delay in milliseconds for 0-based retry [attempt].
     */
    fun nextDelayMs(attempt: Int): Long {
        if (attempt <= 0) return BASE_DELAY_MS
        val clampedAttempt = attempt.coerceAtMost(10)
        val factor = 1L shl clampedAttempt
        return (BASE_DELAY_MS * factor).coerceAtMost(MAX_DELAY_MS)
    }
}
