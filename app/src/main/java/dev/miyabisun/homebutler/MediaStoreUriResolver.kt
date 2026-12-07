package dev.miyabisun.homebutler

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure-JVM URI parser for extracting `content://media/...` URIs from direct MediaStore URIs
 * and wrapper URIs (such as Google Photos contentprovider URIs).
 */
object MediaStoreUriParser {
    private const val MEDIA_PREFIX = "content://media/"
    private const val MEDIA_DOCUMENTS_AUTHORITY = "com.android.providers.media.documents"
    private val EMBEDDED_MEDIA_REGEX = Regex("""content://media/[A-Za-z0-9_./%-]+""")
    private val MEDIA_DOC_IMAGE_ID_REGEX = Regex("""^image:(\d+)$""")

    fun extractMediaStoreUriString(rawUri: String): String? {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) return null
        if (!trimmed.startsWith("content://")) return null

        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (parsed.authority == "media") {
            return trimmed.takeIf { it.startsWith(MEDIA_PREFIX) && it.length > MEDIA_PREFIX.length }
        }

        // Standard SAF MediaDocumentsProvider URI: content://com.android.providers.media.documents/document/image%3A123
        if (parsed.authority == MEDIA_DOCUMENTS_AUTHORITY) {
            val segments = parsed.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
            if (segments.size >= 2 && segments[segments.size - 2] == "document") {
                val decodedDocId = decodePercent(segments.last())
                val match = MEDIA_DOC_IMAGE_ID_REGEX.matchEntire(decodedDocId)
                if (match != null) {
                    return "content://media/external/images/media/${match.groupValues[1]}"
                }
            }
        }

        // Check each raw path segment after URL decoding (Google Photos puts encoded media URI in one segment).
        val rawPath = parsed.rawPath.orEmpty()
        for (segment in rawPath.split('/')) {
            if (segment.isEmpty()) continue
            val decoded = decodePercent(segment)
            if (isValidMediaStoreUri(decoded)) {
                return decoded
            }
        }

        // Check query parameter values after URL decoding.
        val rawQuery = parsed.rawQuery.orEmpty()
        if (rawQuery.isNotEmpty()) {
            for (pair in rawQuery.split('&')) {
                val value = pair.substringAfter('=', missingDelimiterValue = "")
                if (value.isEmpty()) continue
                val decoded = decodePercent(value)
                if (isValidMediaStoreUri(decoded)) {
                    return decoded
                }
            }
        }

        // Fallback: look for an embedded media URI inside the fully decoded URI string.
        val fullDecoded = decodePercent(trimmed)
        val match = EMBEDDED_MEDIA_REGEX.find(fullDecoded)?.value
        if (match != null && isValidMediaStoreUri(match)) {
            return match
        }
        return null
    }

    fun isWrapperUri(rawUri: String): Boolean {
        val trimmed = rawUri.trim()
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return false
        return parsed.scheme == "content" && parsed.authority != "media" && extractMediaStoreUriString(trimmed) != null
    }

    private fun isValidMediaStoreUri(candidate: String): Boolean {
        if (!candidate.startsWith(MEDIA_PREFIX) || candidate.length <= MEDIA_PREFIX.length) return false
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return false
        return uri.scheme == "content" && uri.authority == "media" && !uri.path.isNullOrBlank()
    }

    private fun decodePercent(raw: String): String =
        runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)
}

/**
 * Android-layer resolver turning shared image URIs into MediaStore `content://media/...` URIs
 * eligible for `MediaStore.createDeleteRequest`.
 */
object MediaStoreUriResolver {
    fun resolveForImage(context: Context, uri: Uri, mimeType: String): Uri? {
        if (!IngestBatchPlanner.isSupportedDocumentImageMime(mimeType)) {
            return null
        }
        if (uri.scheme != "content") {
            return null
        }
        if (uri.authority == MediaStore.AUTHORITY) {
            return uri
        }
        val viaMediaStore = runCatching {
            MediaStore.getMediaUri(context, uri)
        }.getOrNull()
        if (viaMediaStore != null && viaMediaStore.authority == MediaStore.AUTHORITY) {
            return viaMediaStore
        }
        return MediaStoreUriParser.extractMediaStoreUriString(uri.toString())?.let(Uri::parse)
    }

    fun resolveAllForImages(context: Context, items: List<Pair<Uri, String>>): List<Uri> =
        items.mapNotNull { (uri, mime) -> resolveForImage(context, uri, mime) }.distinct()
}
