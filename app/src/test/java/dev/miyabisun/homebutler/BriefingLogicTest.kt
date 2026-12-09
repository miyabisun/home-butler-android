package dev.miyabisun.homebutler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class BriefingLogicTest {

    @Test
    fun sseEventParser_parsesCommentsAndMultiEventFrames() {
        val parser = SseEventParser()
        assertNull(parser.feedLine(": keep-alive"))
        assertNull(parser.feedLine("id: 12"))
        assertNull(parser.feedLine("event: calendar_lead"))
        assertNull(parser.feedLine("""data: {"seq":12,"kind":"calendar_lead","title":"t","body":"b"}"""))
        val first = parser.feedLine("")
        assertNotNull(first)
        assertEquals("12", first!!.id)
        assertEquals("calendar_lead", first.event)
        assertTrue(first.data.contains("\"seq\":12"))

        // Second frame with multi-line data
        assertNull(parser.feedLine("id: 13"))
        assertNull(parser.feedLine("event: morning_briefing"))
        assertNull(parser.feedLine("data: line1"))
        assertNull(parser.feedLine("data: line2"))
        val second = parser.feedLine("")
        assertNotNull(second)
        assertEquals("13", second!!.id)
        assertEquals("morning_briefing", second.event)
        assertEquals("line1\nline2", second.data)
    }

    @Test
    fun sseBackoffPolicy_growsExponentiallyAndCapsAtMax() {
        assertEquals(2_000L, SseBackoffPolicy.nextDelayMs(0))
        assertEquals(4_000L, SseBackoffPolicy.nextDelayMs(1))
        assertEquals(8_000L, SseBackoffPolicy.nextDelayMs(2))
        assertEquals(16_000L, SseBackoffPolicy.nextDelayMs(3))
        assertEquals(32_000L, SseBackoffPolicy.nextDelayMs(4))
        assertEquals(60_000L, SseBackoffPolicy.nextDelayMs(5))
        assertEquals(60_000L, SseBackoffPolicy.nextDelayMs(20))
    }

    @Test
    fun filter_deduplicatesBySeq_suppressesZeroCountMorning_andFiltersStaleDays() {
        val jst = ZoneId.of("Asia/Tokyo")
        val items = listOf(
            // Already notified (seq <= 10)
            PushNotificationItem(
                seq = 10,
                kind = "calendar_lead",
                title = "old seq",
                body = "already shown",
                createdAt = "2026-12-08T01:00:00Z",
            ),
            // Stale yesterday notification (seq 11)
            PushNotificationItem(
                seq = 11,
                kind = "morning_briefing",
                title = "昨日のブリーフィング",
                body = "・昨日の用事",
                payloadDate = "2026-12-07",
                payloadCount = 1,
                createdAt = "2026-12-07T00:00:00Z",
            ),
            // Today's 0-count morning briefing -> must NOT notify
            PushNotificationItem(
                seq = 12,
                kind = "morning_briefing",
                title = "おはようブリーフィング（未完了 ToDo 0 件）",
                body = "",
                payloadDate = "2026-12-08",
                payloadCount = 0,
                createdAt = "2026-12-08T00:00:00Z",
            ),
            // Today's calendar lead reminder -> MUST notify
            PushNotificationItem(
                seq = 13,
                kind = "calendar_lead",
                title = "今週やったほうがよくないですか？（2026-12-14: 自動車税の納付）",
                body = "納付書を確認する",
                url = "http://homeserver:5020/docs/42",
                payloadDueDate = "2026-12-14",
                payloadSummary = "自動車税の納付",
                createdAt = "2026-12-08T01:00:00Z",
            ),
            // Today's non-empty morning briefing -> MUST notify
            PushNotificationItem(
                seq = 14,
                kind = "morning_briefing",
                title = "おはようブリーフィング（未完了 ToDo 2 件）",
                body = "今週期限: 1 件\n・自動車税の納付（期限: 2026-12-14）\n・歯医者予約",
                payloadDate = "2026-12-08",
                payloadCount = 2,
                createdAt = "2026-12-08T01:30:00Z",
            ),
        )

        val selection = BriefingNotificationFilter.selectForDisplay(
            notifications = items,
            lastNotifiedSeq = 10L,
            todayDate = "2026-12-08",
            latestSeqHint = 14L,
            zoneId = jst,
        )

        assertEquals(listOf(13L, 14L), selection.toDisplay.map { it.seq })
        assertEquals(14L, selection.newLastNotifiedSeq)

        // Second pass with updated lastNotifiedSeq produces zero duplicates
        val secondPass = BriefingNotificationFilter.selectForDisplay(
            notifications = items,
            lastNotifiedSeq = selection.newLastNotifiedSeq,
            todayDate = "2026-12-08",
            latestSeqHint = 14L,
            zoneId = jst,
        )
        assertTrue(secondPass.toDisplay.isEmpty())
        assertEquals(14L, secondPass.newLastNotifiedSeq)
    }

    @Test
    fun formatter_formatsCalendarLeadAndMorningBriefingInboxStyle() {
        val lead = PushNotificationItem(
            seq = 21,
            kind = "calendar_lead",
            title = "今週やったほうがよくないですか？（2026-12-14: 自動車税の納付）",
            body = "shoebox に納付書あり",
            url = "http://homeserver:5020/docs/42",
            payloadDueDate = "2026-12-14",
            payloadSummary = "自動車税の納付",
        )
        val leadSpec = ButlerNotificationFormatter.format(lead)
        assertEquals(ButlerNotificationFormatter.CHANNEL_REMINDERS, leadSpec.channelId)
        assertTrue(leadSpec.title.contains("今週やったほうがよくないですか？"))
        assertTrue(leadSpec.contentText.contains("2026-12-14"))
        assertTrue(leadSpec.bigText.orEmpty().contains("shoebox に納付書あり"))
        assertEquals("http://homeserver:5020/docs/42", leadSpec.url)

        val morning = PushNotificationItem(
            seq = 22,
            kind = "morning_briefing",
            title = "おはようブリーフィング（未完了 ToDo 3 件）",
            body = "今週期限: 1 件\n・自動車税の納付（期限: 2026-12-14）\n・クリーニング受け取り",
            payloadDate = "2026-12-08",
            payloadCount = 3,
        )
        val morningSpec = ButlerNotificationFormatter.format(morning)
        assertEquals(ButlerNotificationFormatter.CHANNEL_BRIEFING, morningSpec.channelId)
        assertEquals("おはようブリーフィング（未完了 ToDo 3 件）", morningSpec.title)
        assertEquals(3, morningSpec.inboxLines.size)
        assertEquals("今週期限: 1 件", morningSpec.inboxLines[0])
        assertEquals("・自動車税の納付（期限: 2026-12-14）", morningSpec.inboxLines[1])
    }

    @Test
    fun filter_suppressesBriefingUpdatedSystemNotificationWhileAdvancingSeq() {
        val items = listOf(
            PushNotificationItem(
                seq = 31,
                kind = BriefingNotificationFilter.KIND_BRIEFING_UPDATED,
                title = "ToDo 完了: 自動車税の納付",
                body = "未完了 ToDo: 残り 1 件",
                createdAt = "2026-12-09T01:00:00Z",
            ),
        )
        val selection = BriefingNotificationFilter.selectForDisplay(
            notifications = items,
            lastNotifiedSeq = 30L,
            todayDate = "2026-12-09",
            latestSeqHint = 31L,
            zoneId = ZoneId.of("Asia/Tokyo"),
        )
        assertTrue(selection.toDisplay.isEmpty())
        assertEquals(31L, selection.newLastNotifiedSeq)
    }
}
