package dev.miyabisun.homebutler

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class HomeButlerApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: HomeButlerApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = HomeButlerApiClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun checkHealth_succeedsOnOkJson() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok"}"""))
        val res = client.checkHealth(server.url("/").toString().trimEnd('/'))
        assertTrue(res is ApiResult.Success)
        val req = server.takeRequest()
        assertEquals("/api/health", req.path)
        assertEquals("GET", req.method)
    }

    @Test
    fun uploadFile_sendsMultipartAndParsesSummaryResponse() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "event_id": 77,
                  "detected_kind": "moneytree_csv",
                  "status": "succeeded",
                  "import_report": {
                    "provider": "moneytree",
                    "dry_run": false,
                    "total_rows": 10,
                    "imported": 6,
                    "deduplicated": 4,
                    "reconciled_tentative": 1,
                    "needs_review": 0,
                    "settled_bills": 1
                  },
                  "moneytree_sync_todo_closed": true,
                  "runway_summary": {
                    "has_shortfall": false,
                    "shortfall_count": 0,
                    "free_cash_yen": 95000
                  },
                  "document": null
                }
                """.trimIndent(),
            ),
        )

        val tempFile = File.createTempFile("moneytree_", ".csv")
        try {
            tempFile.writeText("日付,金額,内容\n2026-12-07,-1200,スーパー\n")
            val res = client.uploadFile(
                serverUrl = server.url("/").toString().trimEnd('/'),
                file = tempFile,
                displayName = "moneytree_202612.csv",
                mimeType = "text/csv",
            )
            assertTrue("Expected success, got $res", res is ApiResult.Success)
            val data = (res as ApiResult.Success).data
            assertEquals(77L, data.eventId)
            assertEquals("moneytree_csv", data.detectedKind)
            assertEquals(10, data.totalRows)
            assertEquals(6, data.imported)
            assertTrue(data.moneytreeSyncTodoClosed)
            assertEquals(false, data.hasShortfall)

            val req = server.takeRequest()
            assertEquals("/api/ingest/file", req.path)
            assertEquals("POST", req.method)
            val body = req.body.readUtf8()
            assertTrue(body.contains("name=\"file\"; filename=\"moneytree_202612.csv\""))
            assertTrue(body.contains("name=\"filename\""))
            assertTrue(body.contains("name=\"source\""))
            assertTrue(body.contains("android_share"))
            assertTrue(body.contains("日付,金額,内容"))
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun uploadFile_returnsTransientOn503AndPermanentOn400() {
        val tempFile = File.createTempFile("test_", ".csv")
        try {
            tempFile.writeText("date,amount\n2026-12-07,100\n")

            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"message":"upstream down"}"""))
            val transientRes = client.uploadFile(
                serverUrl = server.url("/").toString().trimEnd('/'),
                file = tempFile,
                displayName = "test.csv",
                mimeType = "text/csv",
            )
            assertTrue(transientRes is ApiResult.TransientError)

            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"message":"unsupported file format"}"""))
            val permanentRes = client.uploadFile(
                serverUrl = server.url("/").toString().trimEnd('/'),
                file = tempFile,
                displayName = "test.csv",
                mimeType = "text/csv",
            )
            assertTrue(permanentRes is ApiResult.PermanentError)
            assertTrue((permanentRes as ApiResult.PermanentError).message.contains("unsupported file format"))
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun sendNotification_postsExpectedJsonPayload() {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"event_id":91,"stale_balance_flagged":false}"""))
        val payload = NotificationPayload(
            packageName = "jp.ne.paypay.android.app",
            appName = "PayPay",
            title = "お支払い完了",
            body = "500円支払いました",
            receivedAt = "2026-12-07T10:00:00Z",
        )
        val res = client.sendNotification(server.url("/").toString().trimEnd('/'), payload)
        assertTrue(res is ApiResult.Success)
        assertEquals(91L, (res as ApiResult.Success).data)

        val req = server.takeRequest()
        assertEquals("/api/ingest/notification", req.path)
        assertEquals("POST", req.method)
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"package_name\":\"jp.ne.paypay.android.app\""))
        assertTrue(body.contains("\"title\":\"お支払い完了\""))
    }

    @Test
    fun uploadFiles_sendsMultipleFilePartsInOrderAndParsesImageDocument() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "event_id": 88,
                  "detected_kind": "image_document",
                  "status": "succeeded",
                  "document": {
                    "issuer": "東京電力",
                    "display_name": "電気料金請求書"
                  }
                }
                """.trimIndent(),
            ),
        )

        val p1 = File.createTempFile("page1_", ".jpg")
        val p2 = File.createTempFile("page2_", ".png")
        try {
            p1.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
            p2.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

            val res = client.uploadFiles(
                serverUrl = server.url("/").toString().trimEnd('/'),
                parts = listOf(
                    UploadPart(p1, "invoice_p1.jpg", "image/jpeg"),
                    UploadPart(p2, "invoice_p2.png", "image/png"),
                ),
                explicitFilename = "invoice_p1.jpg",
            )
            assertTrue("Expected success, got $res", res is ApiResult.Success)
            val data = (res as ApiResult.Success).data
            assertEquals(88L, data.eventId)
            assertEquals("image_document", data.detectedKind)
            assertEquals("東京電力", data.documentLabel)

            val req = server.takeRequest()
            assertEquals("/api/ingest/file", req.path)
            assertEquals("POST", req.method)
            val body = req.body.readUtf8()
            val idx1 = body.indexOf("name=\"file\"; filename=\"invoice_p1.jpg\"")
            val idx2 = body.indexOf("name=\"file\"; filename=\"invoice_p2.png\"")
            assertTrue("Expected first file part", idx1 >= 0)
            assertTrue("Expected second file part after first", idx2 > idx1)
            assertTrue(body.contains("name=\"filename\""))
            assertTrue(body.contains("name=\"source\""))
        } finally {
            p1.delete()
            p2.delete()
        }
    }

    @Test
    fun defaultClient_readTimeoutIsAtLeast90Seconds() {
        val defaultClient = HomeButlerApiClient.defaultClient()
        assertTrue(
            "Expected readTimeout >= 90s, got ${defaultClient.readTimeoutMillis}ms",
            defaultClient.readTimeoutMillis >= 90_000,
        )
    }
}
