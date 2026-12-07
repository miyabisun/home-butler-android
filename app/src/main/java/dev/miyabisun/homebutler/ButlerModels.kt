package dev.miyabisun.homebutler

import java.net.URI
import java.util.Locale

enum class ThemeMode(val wireValue: String) {
    SYSTEM("system"),
    DARK("dark"),
    LIGHT("light");

    companion object {
        fun fromWire(value: String?): ThemeMode =
            entries.firstOrNull { it.wireValue == value } ?: SYSTEM
    }
}

enum class QueueStatus(val wireValue: String) {
    PENDING("pending"),
    UPLOADING("uploading"),
    SUCCEEDED("succeeded"),
    FAILED_PERMANENT("failed_permanent");

    companion object {
        fun fromWire(value: String?): QueueStatus =
            entries.firstOrNull { it.wireValue == value } ?: PENDING
    }
}

data class ButlerConfig(
    val serverUrl: String = DEFAULT_SERVER_URL,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val notificationForwardingEnabled: Boolean = false,
    val notificationAllowlist: List<String> = DEFAULT_NOTIFICATION_ALLOWLIST,
) {
    companion object {
        const val DEFAULT_SERVER_URL = "http://homeserver:5022"

        val DEFAULT_NOTIFICATION_ALLOWLIST = listOf(
            "jp.ne.paypay.android.app",
            "jp.co.rakuten.pay",
            "com.nttdocomo.android.dpayment",
            "jp.auone.wallet",
        )
    }
}

data class IngestQueueItem(
    val id: Long,
    val displayName: String,
    val mimeType: String,
    val localPath: String,
    val byteSize: Long,
    val status: QueueStatus,
    val attemptCount: Int,
    val lastError: String?,
    val summary: String?,
    val detectedKind: String?,
    val hasShortfall: Boolean,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

data class IngestApiResponse(
    val eventId: Long,
    val detectedKind: String,
    val status: String,
    val totalRows: Int?,
    val imported: Int?,
    val deduplicated: Int?,
    val reconciledTentative: Int?,
    val needsReview: Int?,
    val settledBills: Int?,
    val moneytreeSyncTodoClosed: Boolean,
    val hasShortfall: Boolean?,
    val shortfallCount: Int?,
    val freeCashYen: Long?,
    val documentLabel: String?,
)

fun normalizeServerUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if (trimmed.contains("://")) {
        trimmed
    } else {
        "http://$trimmed"
    }
    val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
    val portPart = if (uri.port != -1) ":${uri.port}" else ""
    val pathPart = uri.rawPath.orEmpty().trimEnd('/')
    return "$scheme://$host$portPart$pathPart"
}

object IngestSummaryFormatter {
    fun format(response: IngestApiResponse): String {
        if (response.detectedKind == "pdf_document" || response.documentLabel != null) {
            val label = response.documentLabel?.takeIf { it.isNotBlank() }
            return if (label != null) {
                "書類を取り込みました（$label）"
            } else {
                "書類を取り込みました"
            }
        }

        val parts = mutableListOf<String>()
        val total = response.totalRows
        val imported = response.imported
        if (total != null) {
            val detail = if (imported != null && imported != total) {
                "明細 $total 件突合（新規 $imported 件）"
            } else {
                "明細 $total 件突合"
            }
            parts += detail
        } else {
            parts += "明細を取り込みました"
        }

        if (response.moneytreeSyncTodoClosed) {
            parts += "催促 ToDo 完了"
        }

        when (response.hasShortfall) {
            true -> {
                val count = response.shortfallCount ?: 1
                parts += "入金不足あり（$count 件）"
            }
            false -> parts += "入金不足なし"
            null -> {}
        }
        return parts.joinToString("・")
    }
}
