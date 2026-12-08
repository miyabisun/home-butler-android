package dev.miyabisun.homebutler

import android.app.NotificationManager
import android.content.Context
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

@RunWith(AndroidJUnit4::class)
class BriefingNotificationInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        context.getSharedPreferences("home_butler_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun tearDown() {
        server.shutdown()
        context.getSharedPreferences("home_butler_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.getSystemService(NotificationManager::class.java)?.cancelAll()
    }

    @Test
    fun configStore_defaultsBriefingNotificationsOnAndPreservesLastSeq() {
        val store = ButlerConfigStore(context)
        assertTrue("Briefing notifications must default to ON", store.load().briefingNotificationsEnabled)
        assertEquals(0L, store.getLastNotifiedSeq())

        store.advanceLastNotifiedSeq(42L)
        assertEquals(42L, store.getLastNotifiedSeq())

        // Saving unrelated config must not reset lastNotifiedSeq
        store.save(store.load().copy(briefingNotificationsEnabled = false))
        assertFalse(store.load().briefingNotificationsEnabled)
        assertEquals(42L, store.getLastNotifiedSeq())
    }

    @Test
    fun sseImmediateDelivery_postsOnceAndSuppressesDuplicateSeq() {
        val baseUrl = server.url("/").toString().trimEnd('/')
        ButlerConfigStore(context).save(ButlerConfig(serverUrl = baseUrl, briefingNotificationsEnabled = true))

        val ssePayload = buildString {
            append("id: 101\n")
            append("event: calendar_lead\n")
            append(
                """data: {"seq":101,"kind":"calendar_lead","title":"今週やったほうがよくないですか？（2026-12-14: 自動車税の納付）","body":"shoebox に納付書あり","url":"http://homeserver:5020/docs/42","payload_json":{"due_date":"2026-12-14","summary":"自動車税の納付"},"created_at":"2026-12-08T01:00:00Z"}""",
            )
            append("\n\n")
            append("id: 102\n")
            append("event: morning_briefing\n")
            append(
                """data: {"seq":102,"kind":"morning_briefing","title":"おはようブリーフィング（未完了 ToDo 2 件）","body":"今週期限: 1 件\n・自動車税の納付（期限: 2026-12-14）\n・歯医者予約","payload_json":{"date":"2026-12-08","count":2},"created_at":"2026-12-08T01:10:00Z"}""",
            )
            append("\n\n")
            // Duplicate seq 102 replayed
            append("id: 102\n")
            append("event: morning_briefing\n")
            append(
                """data: {"seq":102,"kind":"morning_briefing","title":"おはようブリーフィング（未完了 ToDo 2 件）","body":"今週期限: 1 件\n・自動車税の納付（期限: 2026-12-14）\n・歯医者予約","payload_json":{"date":"2026-12-08","count":2},"created_at":"2026-12-08T01:10:00Z"}""",
            )
            append("\n\n")
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(ssePayload),
        )

        val posted = mutableListOf<ButlerNotificationSpec>()
        val recordingPoster = object : ButlerNotificationPoster {
            override fun post(spec: ButlerNotificationSpec): Boolean {
                posted += spec
                return true
            }
        }

        val sseClient = BriefingSseClient()
        val result = sseClient.stream(
            serverUrl = baseUrl,
            sinceSeq = 0L,
            onNotification = { item ->
                BriefingSyncCoordinator.handleRealtimeNotification(context, item, recordingPoster)
            },
        )
        assertEquals(SseStreamResult.Completed, result)
        assertEquals(2, posted.size)
        assertEquals(101L, posted[0].seq)
        assertTrue(posted[0].title.contains("今週やったほうがよくないですか？"))
        assertEquals("http://homeserver:5020/docs/42", posted[0].url)
        assertEquals(102L, posted[1].seq)
        assertEquals(3, posted[1].inboxLines.size)
        assertEquals(102L, ButlerConfigStore(context).getLastNotifiedSeq())
    }

    @Test
    fun briefingCatchUpAndWorker_deduplicatesSeqAndSuppressesZeroTodoMorning() = runBlocking {
        val baseUrl = server.url("/").toString().trimEnd('/')
        ButlerConfigStore(context).save(ButlerConfig(serverUrl = baseUrl, briefingNotificationsEnabled = true))

        // First catch-up: 0-todo morning (seq 5) + real calendar_lead (seq 6)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "date": "2026-12-08",
                  "latest_seq": 6,
                  "count": 1,
                  "open_todos": [
                    {"id":"t1","title":"車検予約","due":"2026-12-13","url":"http://homeserver:5020/docs/7"}
                  ],
                  "due_this_week": [
                    {"id":"t1","title":"車検予約","due":"2026-12-13","url":"http://homeserver:5020/docs/7"}
                  ],
                  "unread_reminders": [],
                  "notifications": [
                    {
                      "seq": 5,
                      "kind": "morning_briefing",
                      "title": "おはようブリーフィング（未完了 ToDo 0 件）",
                      "body": "",
                      "payload_json": {"date": "2026-12-08", "count": 0},
                      "created_at": "2026-12-08T00:00:00Z"
                    },
                    {
                      "seq": 6,
                      "kind": "calendar_lead",
                      "title": "今週やったほうがよくないですか？（2026-12-13: 車検予約）",
                      "body": "ディーラーへ電話",
                      "url": "http://homeserver:5020/docs/7",
                      "payload_json": {"due_date": "2026-12-13", "summary": "車検予約"},
                      "created_at": "2026-12-08T00:30:00Z"
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )

        val posted = mutableListOf<ButlerNotificationSpec>()
        val recordingPoster = object : ButlerNotificationPoster {
            override fun post(spec: ButlerNotificationSpec): Boolean {
                posted += spec
                return true
            }
        }

        val firstRes = BriefingSyncCoordinator.syncBriefingCatchUp(
            context = context,
            poster = recordingPoster,
        )
        assertTrue(firstRes is ApiResult.Success)
        assertEquals(1, posted.size)
        assertEquals(6L, posted.single().seq)
        assertEquals(6L, ButlerConfigStore(context).getLastNotifiedSeq())

        // Second catch-up via WorkManager with same seq 6 -> zero duplicates
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "date": "2026-12-08",
                  "latest_seq": 6,
                  "count": 1,
                  "open_todos": [],
                  "due_this_week": [],
                  "unread_reminders": [],
                  "notifications": []
                }
                """.trimIndent(),
            ),
        )
        val worker = TestListenableWorkerBuilder<BriefingSyncWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())

        val req1 = server.takeRequest()
        assertEquals("/api/briefing?since_seq=0", req1.path)
        val req2 = server.takeRequest()
        assertEquals("/api/briefing?since_seq=6", req2.path)
    }

    @Test
    fun androidNotifier_createsChannelsAndPostsSystemNotificationsWhenPermitted() {
        AndroidButlerNotifier.ensureChannels(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        assertTrue(nm != null)
        assertTrue(nm!!.getNotificationChannel(ButlerNotificationFormatter.CHANNEL_REMINDERS) != null)
        assertTrue(nm.getNotificationChannel(ButlerNotificationFormatter.CHANNEL_BRIEFING) != null)

        if (!AndroidButlerNotifier.hasPostNotificationPermission(context)) {
            return
        }

        val notifier = AndroidButlerNotifier(context)
        val leadSpec = ButlerNotificationFormatter.format(
            PushNotificationItem(
                seq = 301,
                kind = "calendar_lead",
                title = "今週やったほうがよくないですか？（2026-12-14: 自動車税の納付）",
                body = "shoebox に納付書あり",
                url = "http://homeserver:5020/docs/42",
                payloadDueDate = "2026-12-14",
                payloadSummary = "自動車税の納付",
            ),
        )
        val morningSpec = ButlerNotificationFormatter.format(
            PushNotificationItem(
                seq = 302,
                kind = "morning_briefing",
                title = "おはようブリーフィング（未完了 ToDo 2 件）",
                body = "今週期限: 1 件\n・自動車税の納付（期限: 2026-12-14）\n・歯医者予約",
                payloadDate = "2026-12-08",
                payloadCount = 2,
            ),
        )
        assertTrue(notifier.post(leadSpec))
        assertTrue(notifier.post(morningSpec))

        val activeIds = nm.activeNotifications.map { it.id }.toSet()
        assertTrue("Expected calendar_lead notification in shade", leadSpec.notificationId in activeIds)
        assertTrue("Expected morning_briefing notification in shade", morningSpec.notificationId in activeIds)
    }
}
