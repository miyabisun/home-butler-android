package dev.miyabisun.homebutler

import java.util.Locale

data class ResolvedFileMeta(
    val displayName: String,
    val mimeType: String,
)

object ShareFileMetaResolver {
    private const val OCTET_STREAM = "application/octet-stream"

    private val mimeToExtension = mapOf(
        "text/csv" to "csv",
        "text/comma-separated-values" to "csv",
        "application/csv" to "csv",
        "text/plain" to "csv",
        "application/vnd.ms-excel" to "xls",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/pdf" to "pdf",
        "image/png" to "png",
        "image/jpeg" to "jpg",
        "image/webp" to "webp",
    )

    private val extensionToMime = mapOf(
        "csv" to "text/csv",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "xls" to "application/vnd.ms-excel",
        "pdf" to "application/pdf",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "webp" to "image/webp",
        "txt" to "text/plain",
    )

    fun resolve(
        displayName: String?,
        uriLastSegment: String?,
        resolverMime: String?,
        intentMime: String?,
    ): ResolvedFileMeta {
        val rawCandidate = displayName?.takeIf { it.isNotBlank() }
            ?: uriLastSegment?.takeIf { it.isNotBlank() }
            ?: "shared_file"

        var safeName = sanitizeFilename(rawCandidate)
        val rawMime = chooseRawMime(resolverMime, intentMime)
        val ext = safeName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.US)

        val resolvedMime = when {
            ext.isNotEmpty() && extensionToMime.containsKey(ext) &&
                (rawMime == null || rawMime == OCTET_STREAM || rawMime.endsWith("/*") || rawMime == "text/plain") -> {
                extensionToMime.getValue(ext)
            }
            rawMime != null && !rawMime.endsWith("/*") -> rawMime
            ext.isNotEmpty() && extensionToMime.containsKey(ext) -> extensionToMime.getValue(ext)
            rawMime != null -> rawMime
            else -> OCTET_STREAM
        }

        if (ext.isEmpty()) {
            val inferredExt = mimeToExtension[resolvedMime.lowercase(Locale.US)]
            if (inferredExt != null) {
                safeName = "$safeName.$inferredExt"
            }
        }

        return ResolvedFileMeta(
            displayName = safeName,
            mimeType = resolvedMime,
        )
    }

    fun sanitizeFilename(raw: String): String {
        val leaf = raw
            .replace('\\', '/')
            .substringAfterLast('/')
            .trim()
            .replace(Regex("""[\u0000-\u001F\u007F]"""), "")
            .replace("..", "_")
        val cleaned = leaf.trim('.', ' ')
        return if (cleaned.isEmpty()) "shared_file" else cleaned.take(160)
    }

    private fun chooseRawMime(resolverMime: String?, intentMime: String?): String? {
        val normalizedResolver = resolverMime?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
        val normalizedIntent = intentMime?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
        return when {
            normalizedResolver != null && normalizedResolver != OCTET_STREAM && !normalizedResolver.endsWith("/*") -> normalizedResolver
            normalizedIntent != null && normalizedIntent != OCTET_STREAM && !normalizedIntent.endsWith("/*") -> normalizedIntent
            normalizedResolver != null -> normalizedResolver
            else -> normalizedIntent
        }
    }
}
