package dev.miyabisun.homebutler

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class IngestQueueAndWorkerTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var server: MockWebServer
    private lateinit var testDir: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        testDir = File(context.cacheDir, "android_test_inputs").apply {
            deleteRecursively()
            mkdirs()
        }
        // Clean default queue DB before each test
        context.deleteDatabase(IngestQueueDbHelper.DEFAULT_DB_NAME)
        File(context.filesDir, "ingest_queue").deleteRecursively()
    }

    @After
    fun tearDown() {
        server.shutdown()
        testDir.deleteRecursively()
        context.deleteDatabase(IngestQueueDbHelper.DEFAULT_DB_NAME)
        File(context.filesDir, "ingest_queue").deleteRecursively()
    }

    @Test
    fun shareIntentExtractor_handlesSendAndSendMultiple() {
        val csvUri = Uri.fromFile(File(testDir, "moneytree.csv"))
        val xlsxUri = Uri.fromFile(File(testDir, "moneytree.xlsx"))
        val pdfUri = Uri.fromFile(File(testDir, "bill.pdf"))

        val single = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, csvUri)
        }
        assertEquals(listOf(csvUri), ShareIntentExtractor.extractUris(single))

        val multi = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(
                Intent.EXTRA_STREAM,
                arrayListOf(csvUri, xlsxUri, pdfUri),
            )
        }
        assertEquals(listOf(csvUri, xlsxUri, pdfUri), ShareIntentExtractor.extractUris(multi))
    }

    @Test
    fun offlineQueueThenWorkManagerRetrySucceedsAndDeletesCache() = runBlocking {
        val csvFile = File(testDir, "moneytree_202612.csv").apply {
            writeText("日付,金額,内容\n2026-12-07,-2480,ドラッグストア\n")
        }
        val xlsxFile = File(testDir, "moneytree_202612.xlsx").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00))
        }
        val pdfFile = File(testDir, "electricity_bill.pdf").apply {
            writeText("%PDF-1.4\n%fake\n")
        }

        val repo = IngestQueueRepository(context)
        val csvItem = repo.enqueueFromUri(Uri.fromFile(csvFile), "text/csv")
        val xlsxItem = repo.enqueueFromUri(
            Uri.fromFile(xlsxFile),
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        )
        val pdfItem = repo.enqueueFromUri(Uri.fromFile(pdfFile), "application/pdf")

        assertEquals("moneytree_202612.csv", csvItem.displayName)
        assertEquals("text/csv", csvItem.mimeType)
        assertEquals("moneytree_202612.xlsx", xlsxItem.displayName)
        assertEquals("electricity_bill.pdf", pdfItem.displayName)
        assertEquals("application/pdf", pdfItem.mimeType)

        assertTrue(File(csvItem.localPath).exists())
        assertTrue(File(xlsxItem.localPath).exists())
        assertTrue(File(pdfItem.localPath).exists())

        // Simulate offline / server error on first attempt
        val baseUrl = server.url("/").toString().trimEnd('/')
        ButlerConfigStore(context).save(ButlerConfig(serverUrl = baseUrl))

        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"message":"offline"}"""))
        val firstOutcome = repo.uploadItem(csvItem.id, baseUrl)
        assertTrue(firstOutcome is UploadOutcome.QueuedForRetry)
        assertTrue("Cache must remain on retryable failure", File(csvItem.localPath).exists())
        assertEquals(3, repo.listPending().size)

        // Now server recovers; enqueue 3 responses for WorkManager drain
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "event_id": 101,
                  "detected_kind": "moneytree_csv",
                  "status": "succeeded",
                  "import_report": {"total_rows": 14, "imported": 9},
                  "moneytree_sync_todo_closed": true,
                  "runway_summary": {"has_shortfall": false, "shortfall_count": 0}
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "event_id": 102,
                  "detected_kind": "moneytree_xlsx",
                  "status": "succeeded",
                  "import_report": {"total_rows": 3, "imported": 3},
                  "moneytree_sync_todo_closed": false,
                  "runway_summary": {"has_shortfall": true, "shortfall_count": 1}
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "event_id": 103,
                  "detected_kind": "pdf_document",
                  "status": "succeeded",
                  "document": {"issuer": "東京電力"}
                }
                """.trimIndent(),
            ),
        )

        val worker = TestListenableWorkerBuilder<IngestUploadWorker>(context).build()
        val workResult = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), workResult)

        // Verify queue drained, summaries saved, and cached files deleted
        assertTrue(repo.listPending().isEmpty())
        assertFalse(File(csvItem.localPath).exists())
        assertFalse(File(xlsxItem.localPath).exists())
        assertFalse(File(pdfItem.localPath).exists())

        val all = repo.listAll().associateBy { it.id }
        assertEquals(QueueStatus.SUCCEEDED, all.getValue(csvItem.id).status)
        assertTrue(all.getValue(csvItem.id).summary.orEmpty().contains("明細 14 件突合"))
        assertTrue(all.getValue(csvItem.id).summary.orEmpty().contains("催促 ToDo 完了"))
        assertEquals(QueueStatus.SUCCEEDED, all.getValue(xlsxItem.id).status)
        assertTrue(all.getValue(xlsxItem.id).hasShortfall)
        assertEquals("書類を取り込みました（東京電力）", all.getValue(pdfItem.id).summary)
    }

    @Test
    fun notificationForwardingDefaultsOffAndBlocksOtp() {
        context.getSharedPreferences("home_butler_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val config = ButlerConfigStore(context).load()
        assertFalse("Notification forwarding must default to OFF", config.notificationForwardingEnabled)

        val blocked = PaymentNotificationFilter.evaluate(
            enabled = true,
            allowlist = config.notificationAllowlist.toSet(),
            packageName = "jp.ne.paypay.android.app",
            appName = "PayPay",
            title = "本人確認",
            body = "ワンタイム認証コードは 641920 です",
            receivedAtIso = "2026-12-07T12:00:00Z",
        )
        assertEquals(FilterDecision.Drop(DropReason.OTP_BLOCKED), blocked)
    }

    @Test
    fun singleAndMultiPageImageBundle_offlineRetryAndCleanup() = runBlocking {
        val page1 = File(testDir, "invoice_p1.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x01, 0x02))
        }
        val page2 = File(testDir, "invoice_p2.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x03))
        }
        val page3 = File(testDir, "invoice_p3.webp").apply {
            writeBytes("RIFF\u0024\u0000\u0000\u0000WEBPdata".toByteArray())
        }

        val repo = IngestQueueRepository(context)
        val batch = repo.enqueueBatch(
            uris = listOf(Uri.fromFile(page1), Uri.fromFile(page2), Uri.fromFile(page3)),
            intentMime = "image/*",
        )
        assertEquals(null, batch.rejectionError)
        assertTrue(batch.readErrors.isEmpty())
        assertEquals(1, batch.entries.size)

        val bundleItem = batch.entries.single().item
        assertEquals("invoice_p1.jpg（3 ページ）", bundleItem.displayName)
        assertEquals(3, bundleItem.effectiveParts().size)
        bundleItem.effectiveParts().forEach { part ->
            assertTrue("Cached part must exist: ${part.localPath}", File(part.localPath).exists())
        }

        // First attempt hits 503 -> all 3 cached files must remain for WorkManager retry
        val baseUrl = server.url("/").toString().trimEnd('/')
        ButlerConfigStore(context).save(ButlerConfig(serverUrl = baseUrl))
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"message":"offline"}"""))

        val retryOutcome = repo.uploadItem(bundleItem.id, baseUrl)
        assertTrue(retryOutcome is UploadOutcome.QueuedForRetry)
        bundleItem.effectiveParts().forEach { part ->
            assertTrue("Cached part must survive retryable failure", File(part.localPath).exists())
        }
        // Consume the failed request
        server.takeRequest()

        // Second attempt via WorkManager succeeds -> multipart contains all 3 file parts in order, caches deleted
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "event_id": 201,
                  "detected_kind": "image_document",
                  "status": "succeeded",
                  "document": {"issuer": "NTTドコモ"}
                }
                """.trimIndent(),
            ),
        )
        val worker = TestListenableWorkerBuilder<IngestUploadWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())

        val req = server.takeRequest()
        assertEquals("/api/ingest/file", req.path)
        val body = req.body.readUtf8()
        val idx1 = body.indexOf("name=\"file\"; filename=\"invoice_p1.jpg\"")
        val idx2 = body.indexOf("name=\"file\"; filename=\"invoice_p2.png\"")
        val idx3 = body.indexOf("name=\"file\"; filename=\"invoice_p3.webp\"")
        assertTrue("Expected part 1 in multipart", idx1 >= 0)
        assertTrue("Expected part 2 after part 1", idx2 > idx1)
        assertTrue("Expected part 3 after part 2", idx3 > idx2)

        bundleItem.effectiveParts().forEach { part ->
            assertFalse("Cached part must be deleted after success", File(part.localPath).exists())
        }
        val stored = repo.listAll().first { it.id == bundleItem.id }
        assertEquals(QueueStatus.SUCCEEDED, stored.status)
        assertEquals("image_document", stored.detectedKind)
        assertEquals("書類を取り込みました（NTTドコモ）", stored.summary)
    }

    @Test
    fun permanentFailure_deletesAllBundleCacheFiles() {
        val page1 = File(testDir, "bad1.jpg").apply { writeBytes(byteArrayOf(0x01, 0x02)) }
        val page2 = File(testDir, "bad2.jpg").apply { writeBytes(byteArrayOf(0x03, 0x04)) }
        val repo = IngestQueueRepository(context)
        val bundle = repo.enqueueBatch(
            uris = listOf(Uri.fromFile(page1), Uri.fromFile(page2)),
            intentMime = "image/jpeg",
        ).entries.single().item

        val baseUrl = server.url("/").toString().trimEnd('/')
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"message":"invalid image"}"""))
        val outcome = repo.uploadItem(bundle.id, baseUrl)
        assertTrue(outcome is UploadOutcome.FailedPermanent)
        bundle.effectiveParts().forEach { part ->
            assertFalse("Cached part must be deleted on permanent failure", File(part.localPath).exists())
        }
    }

    @Test
    fun moreThan20Images_rejectedWithExplicitErrorAndNoQueueEntries() {
        val uris = (1..21).map { i ->
            val f = File(testDir, "p$i.jpg").apply {
                writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
            }
            Uri.fromFile(f)
        }
        val repo = IngestQueueRepository(context)
        val batch = repo.enqueueBatch(uris, "image/jpeg")
        assertTrue(batch.entries.isEmpty())
        assertTrue(batch.rejectionError.orEmpty().contains("20"))
        assertTrue(repo.listAll().isEmpty())
    }

    @Test
    fun mediaStoreUriResolver_andShareOutcomeEvaluator_protectOriginalPhotos() {
        val direct = Uri.parse("content://media/external/images/media/12345")
        assertEquals(direct, MediaStoreUriResolver.resolveForImage(context, direct, "image/jpeg"))

        val photosWrapper = Uri.parse(
            "content://com.google.android.apps.photos.contentprovider/-1/1/" +
                "content%3A%2F%2Fmedia%2Fexternal%2Fimages%2Fmedia%2F67890/ORIGINAL/NONE/image%2Fjpeg/123",
        )
        assertEquals(
            Uri.parse("content://media/external/images/media/67890"),
            MediaStoreUriResolver.resolveForImage(context, photosWrapper, "image/jpeg"),
        )

        // Non-image MIME or unresolvable URI must safely return null
        assertEquals(null, MediaStoreUriResolver.resolveForImage(context, direct, "application/pdf"))
        assertEquals(
            null,
            MediaStoreUriResolver.resolveForImage(
                context,
                Uri.parse("content://com.example.unknown/cache/x.jpg"),
                "image/jpeg",
            ),
        )
        assertEquals(
            null,
            MediaStoreUriResolver.resolveForImage(context, Uri.fromFile(File(testDir, "a.jpg")), "image/jpeg"),
        )

        // QueuedOffline and Failed must never expose delete actions or auto-prompt
        val offlineState = ShareOutcomeEvaluator.buildState(
            fileNames = listOf("a.jpg"),
            summaries = emptyList(),
            anyShortfall = false,
            isDocumentOnly = true,
            queuedOffline = 1,
            pendingTotal = 1,
            lastRetryReason = "offline",
            permanentErrors = emptyList(),
            resolvedDeletablePhotoUris = listOf(direct),
        )
        assertTrue(offlineState is ShareSheetState.QueuedOffline)
        assertFalse(ShareOutcomeEvaluator.shouldAutoPromptDelete(offlineState, autoPromptSettingEnabled = true))

        val failedState = ShareOutcomeEvaluator.buildState(
            fileNames = listOf("a.jpg"),
            summaries = emptyList(),
            anyShortfall = false,
            isDocumentOnly = true,
            queuedOffline = 0,
            pendingTotal = 0,
            lastRetryReason = "",
            permanentErrors = listOf("HTTP 400"),
            resolvedDeletablePhotoUris = listOf(direct),
        )
        assertTrue(failedState is ShareSheetState.Failed)
        assertFalse(ShareOutcomeEvaluator.shouldAutoPromptDelete(failedState, autoPromptSettingEnabled = true))

        val completedState = ShareOutcomeEvaluator.buildState(
            fileNames = listOf("a.jpg"),
            summaries = listOf("書類を取り込みました"),
            anyShortfall = false,
            isDocumentOnly = true,
            queuedOffline = 0,
            pendingTotal = 0,
            lastRetryReason = "",
            permanentErrors = emptyList(),
            resolvedDeletablePhotoUris = listOf(direct),
        )
        assertTrue(completedState is ShareSheetState.Completed)
        assertEquals(listOf(direct), (completedState as ShareSheetState.Completed).deletablePhotoUris)
        assertFalse(ShareOutcomeEvaluator.shouldAutoPromptDelete(completedState, autoPromptSettingEnabled = false))
        assertTrue(ShareOutcomeEvaluator.shouldAutoPromptDelete(completedState, autoPromptSettingEnabled = true))
    }

    @Test
    fun configStore_persistsAutoPromptDeleteToggle() {
        context.getSharedPreferences("home_butler_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        val store = ButlerConfigStore(context)
        assertFalse(store.load().autoPromptDeleteAfterImageUpload)
        store.save(store.load().copy(autoPromptDeleteAfterImageUpload = true))
        assertTrue(store.load().autoPromptDeleteAfterImageUpload)
    }

    @Test
    fun mediaStoreUriResolver_resolvesSafMediaDocumentsUri() {
        val resolver = context.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "hb_saf_test_${System.currentTimeMillis()}.jpg")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HomeButlerTest")
        }
        val inserted = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        requireNotNull(inserted) { "Failed to insert test MediaStore image" }
        try {
            resolver.openOutputStream(inserted)?.use { out ->
                out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            }
            val mediaId = android.content.ContentUris.parseId(inserted)
            val safUri = android.provider.DocumentsContract.buildDocumentUri(
                "com.android.providers.media.documents",
                "image:$mediaId",
            )
            val resolved = MediaStoreUriResolver.resolveForImage(context, safUri, "image/jpeg")
            assertTrue("Expected resolved MediaStore URI for SAF URI, got $resolved", resolved != null)
            assertEquals(android.provider.MediaStore.AUTHORITY, resolved!!.authority)
            assertEquals(mediaId, android.content.ContentUris.parseId(resolved))
        } finally {
            resolver.delete(inserted, null, null)
        }
    }
}
