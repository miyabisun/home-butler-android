package dev.miyabisun.homebutler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IngestBatchPlannerTest {

    @Test
    fun singleSupportedImage_plansImageBundle() {
        val plan = IngestBatchPlanner.planBatch(
            listOf(ResolvedFileMeta("invoice_p1.jpg", "image/jpeg")),
        )
        assertTrue(plan is BatchPlan.ImageBundle)
        val bundle = plan as BatchPlan.ImageBundle
        assertEquals(1, bundle.metas.size)
        assertEquals("invoice_p1.jpg", IngestBatchPlanner.formatBundleDisplayName(bundle.metas))
    }

    @Test
    fun multipleSupportedImagesUpTo20_plansSingleImageBundle() {
        val metas = (1..20).map { i ->
            val (ext, mime) = when (i % 3) {
                0 -> "webp" to "image/webp"
                1 -> "jpg" to "image/jpeg"
                else -> "png" to "image/png"
            }
            ResolvedFileMeta("page_$i.$ext", mime)
        }
        val plan = IngestBatchPlanner.planBatch(metas)
        assertTrue(plan is BatchPlan.ImageBundle)
        val bundle = plan as BatchPlan.ImageBundle
        assertEquals(20, bundle.metas.size)
        assertEquals("page_1.jpg（20 ページ）", IngestBatchPlanner.formatBundleDisplayName(bundle.metas))
    }

    @Test
    fun moreThan20Images_returnsExplicitRejection() {
        val metas = (1..21).map { i ->
            ResolvedFileMeta("page_$i.jpg", "image/jpeg")
        }
        val plan = IngestBatchPlanner.planBatch(metas)
        assertTrue(plan is BatchPlan.Rejected)
        val rejected = plan as BatchPlan.Rejected
        assertTrue(rejected.message.contains("20"))
        assertTrue(rejected.message.contains("21"))
    }

    @Test
    fun mixedImagesAndNonImages_plansIndividualFiles() {
        val metas = listOf(
            ResolvedFileMeta("page_1.jpg", "image/jpeg"),
            ResolvedFileMeta("bill.pdf", "application/pdf"),
        )
        val plan = IngestBatchPlanner.planBatch(metas)
        assertTrue(plan is BatchPlan.IndividualFiles)
        assertEquals(2, (plan as BatchPlan.IndividualFiles).metas.size)
    }

    @Test
    fun unsupportedImageMimeLikeGif_plansIndividualFiles() {
        assertFalse(IngestBatchPlanner.isSupportedDocumentImageMime("image/gif"))
        assertFalse(IngestBatchPlanner.isSupportedDocumentImageMime("application/pdf"))
        assertTrue(IngestBatchPlanner.isSupportedDocumentImageMime("image/jpeg"))
        assertTrue(IngestBatchPlanner.isSupportedDocumentImageMime("image/png"))
        assertTrue(IngestBatchPlanner.isSupportedDocumentImageMime("image/webp"))
        assertTrue(IngestBatchPlanner.isSupportedDocumentImageMime("IMAGE/JPEG"))

        val metas = listOf(
            ResolvedFileMeta("page_1.jpg", "image/jpeg"),
            ResolvedFileMeta("anim.gif", "image/gif"),
        )
        val plan = IngestBatchPlanner.planBatch(metas)
        assertTrue(plan is BatchPlan.IndividualFiles)
    }

    @Test
    fun csvXlsxPdf_plansIndividualFiles() {
        val metas = listOf(
            ResolvedFileMeta("moneytree.csv", "text/csv"),
            ResolvedFileMeta("moneytree.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            ResolvedFileMeta("bill.pdf", "application/pdf"),
        )
        val plan = IngestBatchPlanner.planBatch(metas)
        assertTrue(plan is BatchPlan.IndividualFiles)
        assertEquals(3, (plan as BatchPlan.IndividualFiles).metas.size)
    }

    @Test
    fun emptyList_returnsRejection() {
        val plan = IngestBatchPlanner.planBatch(emptyList())
        assertTrue(plan is BatchPlan.Rejected)
    }
}
