package dev.miyabisun.homebutler

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BriefingClientAndSseTest {

    private lateinit var server: MockWebServer
    private lateinit var apiClient: HomeButlerApiClient
    private lateinit var sseClient: BriefingSseClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        apiClient = HomeButlerApiClient()
        sseClient = BriefingSseClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun fetchBriefing_parsesSnapshotAndSendsSinceSeqQuery() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "date": "2026-12-08",
                  "latest_seq": 15,
                  "count": 2,
                  "open_todos": [
                    {
                      "id": "todo-1",
                      "title": "自動車税の納付",
                      "url": "http://homeserver:5020/docs/42",
                      "due": "2026-12-14",
                      "body": "納付書あり"
                    },
                    {
                      "id": "todo-2",
                      "title": "歯医者予約",
                      "body": ""
                    }
                  ],
                  "due_this_week": [
                    {
                      "id": "todo-1",
                      "title": "自動車税の納付",
                      "url": "http://homeserver:5020/docs/42",
                      "due": "2026-12-14",
                      "body": "納付書あり"
                    }
                  ],
                  "unread_reminders": [],
                  "notifications": [
                    {
                      "seq": 14,
                      "kind": "calendar_lead",
                      "dedup_key": "calendar_lead:ev1",
                      "title": "今週やったほうがよくないですか？（2026-12-14: 自動車税の納付）",
                      "body": "納付書あり",
                      "url": "http://homeserver:5020/docs/42",
                      "payload_json": {
                        "due_date": "2026-12-14",
                        "summary": "自動車税の納付",
                        "todo_id": "todo-1"
                      },
                      "created_at": "2026-12-08T00:05:00Z"
                    },
                    {
                      "seq": 15,
                      "kind": "morning_briefing",
                      "title": "おはようブリーフィング（未完了 ToDo 2 件）",
                      "body": "今週期限: 1 件\n・自動車税の納付（期限: 2026-12-14）\n・歯医者予約",
                      "payload_json": {
                        "date": "2026-12-08",
                        "count": 2,
                        "due_this_week_count": 1
                      },
                      "created_at": "2026-12-08T00:10:00Z"
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )

        val res = apiClient.fetchBriefing(server.url("/").toString().trimEnd('/'), sinceSeq = 13L)
        assertTrue("Expected success, got $res", res is ApiResult.Success)
        val snapshot = (res as ApiResult.Success).data
        assertEquals("2026-12-08", snapshot.date)
        assertEquals(15L, snapshot.latestSeq)
        assertEquals(2, snapshot.count)
        assertEquals(2, snapshot.openTodos.size)
        assertEquals(1, snapshot.dueThisWeek.size)
        assertEquals(2, snapshot.notifications.size)
        assertEquals("http://homeserver:5020/docs/42", snapshot.notifications[0].url)
        assertEquals(2, snapshot.notifications[1].payloadCount)

        val req = server.takeRequest()
        assertEquals("/api/briefing?since_seq=13", req.path)
        assertEquals("GET", req.method)
    }

    @Test
    fun sseClient_receivesCalendarLeadAndMorningBriefingEventsImmediately() {
        val ssePayload = buildString {
            append(": keep-alive\n\n")
            append("id: 21\n")
            append("event: calendar_lead\n")
            append(
                """data: {"seq":21,"kind":"calendar_lead","title":"今週やったほうがよくないですか？（2026-12-14: 車検）","body":"予約確認","url":"http://homeserver:5020/docs/99","payload_json":{"due_date":"2026-12-14","summary":"車検"},"created_at":"2026-12-08T01:00:00Z"}""",
            )
            append("\n\n")
            append("id: 22\n")
            append("event: morning_briefing\n")
            append(
                """data: {"seq":22,"kind":"morning_briefing","title":"おはようブリーフィング（未完了 ToDo 1 件）","body":"今週期限: 1 件\n・車検（期限: 2026-12-14）","payload_json":{"date":"2026-12-08","count":1},"created_at":"2026-12-08T01:05:00Z"}""",
            )
            append("\n\n")
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(ssePayload),
        )

        val received = mutableListOf<PushNotificationItem>()
        var connected = false
        val result = sseClient.stream(
            serverUrl = server.url("/").toString().trimEnd('/'),
            sinceSeq = 20L,
            onConnected = { connected = true },
            onNotification = { received += it },
        )

        assertEquals(SseStreamResult.Completed, result)
        assertTrue(connected)
        assertEquals(2, received.size)
        assertEquals(21L, received[0].seq)
        assertEquals("calendar_lead", received[0].kind)
        assertEquals("http://homeserver:5020/docs/99", received[0].url)
        assertEquals(22L, received[1].seq)
        assertEquals("morning_briefing", received[1].kind)
        assertEquals(1, received[1].payloadCount)

        val req = server.takeRequest()
        assertEquals("/api/events?stream=true&since_seq=20", req.path)
        assertEquals("text/event-stream", req.getHeader("Accept"))
        assertEquals("20", req.getHeader("Last-Event-ID"))
    }

    @Test
    fun completeTodo_postsToCompleteEndpointAndParsesTodoBriefingAndSeq() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "todo": {
                    "id": "todo/1 2",
                    "title": "自動車税の納付",
                    "due": "2026-12-14",
                    "body": "納付書あり"
                  },
                  "briefing": {
                    "date": "2026-12-09",
                    "latest_seq": 31,
                    "count": 1,
                    "open_todos": [
                      {
                        "id": "todo-2",
                        "title": "歯医者予約",
                        "body": ""
                      }
                    ],
                    "due_this_week": [],
                    "unread_reminders": [],
                    "notifications": []
                  },
                  "seq": 31
                }
                """.trimIndent(),
            ),
        )

        val res = apiClient.completeTodo(server.url("/").toString().trimEnd('/'), "todo/1 2")
        assertTrue("Expected success, got $res", res is ApiResult.Success)
        val data = (res as ApiResult.Success).data
        assertEquals("todo/1 2", data.todo.id)
        assertEquals("自動車税の納付", data.todo.title)
        assertEquals(31L, data.seq)
        assertEquals(31L, data.briefing.latestSeq)
        assertEquals(1, data.briefing.count)
        assertEquals(listOf("todo-2"), data.briefing.openTodos.map { it.id })

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/todos/todo%2F1%202/complete", req.path)
    }

    @Test
    fun completeTodo_maps404And400ToPermanentErrorAnd502ToTransientError() {
        val baseUrl = server.url("/").toString().trimEnd('/')

        server.enqueue(
            MockResponse().setResponseCode(404).setBody("""{"error":"not_found","message":"todo not found"}"""),
        )
        val res404 = apiClient.completeTodo(baseUrl, "missing-id")
        assertTrue("Expected PermanentError, got $res404", res404 is ApiResult.PermanentError)
        assertEquals("HTTP 404: todo not found", (res404 as ApiResult.PermanentError).message)

        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":"invalid","message":"invalid todo id"}"""),
        )
        val res400 = apiClient.completeTodo(baseUrl, "bad-id")
        assertTrue("Expected PermanentError, got $res400", res400 is ApiResult.PermanentError)
        assertEquals("HTTP 400: invalid todo id", (res400 as ApiResult.PermanentError).message)

        server.enqueue(
            MockResponse().setResponseCode(502).setBody("""{"error":"upstream","message":"todo-list unavailable"}"""),
        )
        val res502 = apiClient.completeTodo(baseUrl, "todo-1")
        assertTrue("Expected TransientError, got $res502", res502 is ApiResult.TransientError)
        assertEquals("HTTP 502: todo-list unavailable", (res502 as ApiResult.TransientError).message)

        // Blank id fails fast without sending a request
        val blankRes = apiClient.completeTodo(baseUrl, "   ")
        assertTrue(blankRes is ApiResult.PermanentError)
        assertEquals(3, server.requestCount)
    }
}
