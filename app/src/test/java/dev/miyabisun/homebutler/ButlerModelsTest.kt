package dev.miyabisun.homebutler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ButlerModelsTest {

    @Test
    fun normalizeServerUrl_acceptsHttpAndHttpsAndStripsTrailingSlash() {
        assertEquals("http://homeserver:5022", normalizeServerUrl("http://homeserver:5022/"))
        assertEquals("http://homeserver:5022", normalizeServerUrl("  http://homeserver:5022///  "))
        assertEquals("https://butler.example.ts.net", normalizeServerUrl("https://butler.example.ts.net/"))
        assertEquals("http://100.64.0.5:5022", normalizeServerUrl("100.64.0.5:5022"))
    }

    @Test
    fun normalizeServerUrl_rejectsBlankAndInvalidSchemes() {
        assertNull(normalizeServerUrl(""))
        assertNull(normalizeServerUrl("   "))
        assertNull(normalizeServerUrl("ftp://homeserver:5022"))
        assertNull(normalizeServerUrl("javascript:alert(1)"))
    }

    @Test
    fun formatSummary_moneytreeNoShortfallAndTodoClosed() {
        val response = IngestApiResponse(
            eventId = 42L,
            detectedKind = "moneytree_csv",
            status = "succeeded",
            totalRows = 12,
            imported = 8,
            deduplicated = 4,
            reconciledTentative = 2,
            needsReview = 0,
            settledBills = 1,
            moneytreeSyncTodoClosed = true,
            hasShortfall = false,
            shortfallCount = 0,
            freeCashYen = 120_000L,
            documentLabel = null,
        )
        val summary = IngestSummaryFormatter.format(response)
        assertTrue(summary.contains("明細 12 件突合"))
        assertTrue(summary.contains("新規 8 件"))
        assertTrue(summary.contains("催促 ToDo 完了"))
        assertTrue(summary.contains("入金不足なし"))
    }

    @Test
    fun formatSummary_moneytreeWithShortfall() {
        val response = IngestApiResponse(
            eventId = 43L,
            detectedKind = "moneytree_xlsx",
            status = "succeeded",
            totalRows = 5,
            imported = 5,
            deduplicated = 0,
            reconciledTentative = 0,
            needsReview = 1,
            settledBills = 0,
            moneytreeSyncTodoClosed = false,
            hasShortfall = true,
            shortfallCount = 2,
            freeCashYen = -15_000L,
            documentLabel = null,
        )
        val summary = IngestSummaryFormatter.format(response)
        assertTrue(summary.contains("明細 5 件突合"))
        assertTrue(summary.contains("入金不足あり（2 件）"))
    }

    @Test
    fun formatSummary_pdfDocument() {
        val response = IngestApiResponse(
            eventId = 44L,
            detectedKind = "pdf_document",
            status = "succeeded",
            totalRows = null,
            imported = null,
            deduplicated = null,
            reconciledTentative = null,
            needsReview = null,
            settledBills = null,
            moneytreeSyncTodoClosed = false,
            hasShortfall = null,
            shortfallCount = null,
            freeCashYen = null,
            documentLabel = "東京ガス請求書",
        )
        val summary = IngestSummaryFormatter.format(response)
        assertEquals("書類を取り込みました（東京ガス請求書）", summary)
    }

    @Test
    fun formatSummary_imageDocumentWithAndWithoutLabel() {
        val withLabel = IngestApiResponse(
            eventId = 45L,
            detectedKind = "image_document",
            status = "succeeded",
            totalRows = null,
            imported = null,
            deduplicated = null,
            reconciledTentative = null,
            needsReview = null,
            settledBills = null,
            moneytreeSyncTodoClosed = false,
            hasShortfall = null,
            shortfallCount = null,
            freeCashYen = null,
            documentLabel = "水道局請求書",
        )
        assertEquals("書類を取り込みました（水道局請求書）", IngestSummaryFormatter.format(withLabel))

        val withoutLabel = withLabel.copy(documentLabel = null)
        assertEquals("書類を取り込みました", IngestSummaryFormatter.format(withoutLabel))
    }
}
