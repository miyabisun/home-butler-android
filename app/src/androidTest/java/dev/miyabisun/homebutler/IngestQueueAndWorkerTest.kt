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
}
