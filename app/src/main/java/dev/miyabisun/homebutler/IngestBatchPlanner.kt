package dev.miyabisun.homebutler

import java.util.Locale

sealed interface BatchPlan {
    data class ImageBundle(val metas: List<ResolvedFileMeta>) : BatchPlan
    data class IndividualFiles(val metas: List<ResolvedFileMeta>) : BatchPlan
    data class Rejected(val message: String) : BatchPlan
}

object IngestBatchPlanner {
    const val MAX_DOCUMENT_IMAGE_PAGES = 20
    const val MAX_UPLOAD_BYTES = 50L * 1024L * 1024L

    val SUPPORTED_DOCUMENT_IMAGE_MIMES: Set<String> = setOf(
        "image/jpeg",
        "image/png",
        "image/webp",
    )

    fun isSupportedDocumentImageMime(mimeType: String): Boolean =
        mimeType.trim().lowercase(Locale.US) in SUPPORTED_DOCUMENT_IMAGE_MIMES

    fun planBatch(metas: List<ResolvedFileMeta>): BatchPlan {
        if (metas.isEmpty()) {
            return BatchPlan.Rejected("共有ファイルが見つかりません")
        }
        val allSupportedImages = metas.all { isSupportedDocumentImageMime(it.mimeType) }
        if (allSupportedImages) {
            if (metas.size > MAX_DOCUMENT_IMAGE_PAGES) {
                return BatchPlan.Rejected(
                    "書類画像は一度に $MAX_DOCUMENT_IMAGE_PAGES 枚まで送信できます（選択: ${metas.size} 枚）",
                )
            }
            return BatchPlan.ImageBundle(metas)
        }
        return BatchPlan.IndividualFiles(metas)
    }

    fun formatBundleDisplayName(metas: List<ResolvedFileMeta>): String {
        val first = metas.firstOrNull()?.displayName ?: "document.jpg"
        return if (metas.size <= 1) {
            first
        } else {
            "$first（${metas.size} ページ）"
        }
    }
}
