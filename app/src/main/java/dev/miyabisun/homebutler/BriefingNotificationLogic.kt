package dev.miyabisun.homebutler

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class NotificationSelection(
    val toDisplay: List<PushNotificationItem>,
    val newLastNotifiedSeq: Long,
)

object BriefingNotificationFilter {
    const val KIND_CALENDAR_LEAD = "calendar_lead"
    const val KIND_MORNING_BRIEFING = "morning_briefing"
    const val KIND_TODO_REMIND = "todo_remind"
    const val KIND_BRIEFING_UPDATED = "briefing_updated"

    /**
     * Selects unseen notifications for display while enforcing:
     * - Strict seq > lastNotifiedSeq deduplication
     * - No notification for 0-item morning briefings
     * - Same-day filtering when [todayDate] is provided (prevents stale backlog storms)
     *
     * Always advances [NotificationSelection.newLastNotifiedSeq] to at least the highest seen seq.
     */
    fun selectForDisplay(
        notifications: List<PushNotificationItem>,
        lastNotifiedSeq: Long,
        todayDate: String? = null,
        latestSeqHint: Long = 0L,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): NotificationSelection {
        val sorted = notifications.sortedBy { it.seq }
        val today = todayDate?.let { parseIsoDate(it) }
        val selected = mutableListOf<PushNotificationItem>()
        var maxSeq = maxOf(lastNotifiedSeq, latestSeqHint)

        for (item in sorted) {
            if (item.seq > maxSeq) {
                maxSeq = item.seq
            }
            if (item.seq <= lastNotifiedSeq) {
                continue
            }
            if (!shouldDisplay(item, today, zoneId)) {
                continue
            }
            selected += item
        }
        return NotificationSelection(
            toDisplay = selected,
            newLastNotifiedSeq = maxSeq,
        )
    }

    private fun shouldDisplay(
        item: PushNotificationItem,
        today: LocalDate?,
        zoneId: ZoneId,
    ): Boolean {
        if (item.kind == KIND_BRIEFING_UPDATED) {
            return false
        }
        if (item.kind == KIND_MORNING_BRIEFING) {
            if (item.payloadCount != null && item.payloadCount <= 0) {
                return false
            }
            if (today != null) {
                val payloadDate = item.payloadDate?.let { parseIsoDate(it) }
                if (payloadDate != null && payloadDate != today) {
                    return false
                }
            }
        }
        if (today != null && item.createdAt.isNotBlank()) {
            val createdDate = parseCreatedDate(item.createdAt, zoneId)
            if (createdDate != null && createdDate.isBefore(today)) {
                return false
            }
        }
        return true
    }

    private fun parseIsoDate(raw: String): LocalDate? {
        val prefix = raw.trim().take(10)
        return runCatching { LocalDate.parse(prefix) }.getOrNull()
    }

    private fun parseCreatedDate(createdAt: String, zoneId: ZoneId): LocalDate? {
        val instant = runCatching { Instant.parse(createdAt.trim()) }.getOrNull()
        if (instant != null) {
            return instant.atZone(zoneId).toLocalDate()
        }
        return parseIsoDate(createdAt)
    }
}

data class ButlerNotificationSpec(
    val notificationId: Int,
    val channelId: String,
    val title: String,
    val contentText: String,
    val bigText: String?,
    val inboxLines: List<String>,
    val seq: Long,
    val kind: String,
    val url: String?,
)

object ButlerNotificationFormatter {
    const val CHANNEL_REMINDERS = "butler_reminders"
    const val CHANNEL_BRIEFING = "butler_briefing"
    private const val NOTIF_ID_BASE = 20_000

    fun format(item: PushNotificationItem): ButlerNotificationSpec {
        val notificationId = NOTIF_ID_BASE + (item.seq % 10_000L).toInt()
        return when (item.kind) {
            BriefingNotificationFilter.KIND_CALENDAR_LEAD -> formatCalendarLead(notificationId, item)
            BriefingNotificationFilter.KIND_MORNING_BRIEFING -> formatMorningBriefing(notificationId, item)
            else -> formatGeneralReminder(notificationId, item)
        }
    }

    private fun formatCalendarLead(
        notificationId: Int,
        item: PushNotificationItem,
    ): ButlerNotificationSpec {
        val heading = if (item.title.contains("今週やったほうがよくないですか")) {
            item.title.trim()
        } else {
            val suffix = buildString {
                if (!item.payloadDueDate.isNullOrBlank()) append(item.payloadDueDate)
                if (!item.payloadSummary.isNullOrBlank()) {
                    if (isNotEmpty()) append(": ")
                    append(item.payloadSummary)
                }
            }
            if (suffix.isNotEmpty()) {
                "今週やったほうがよくないですか？（$suffix）"
            } else {
                "今週やったほうがよくないですか？"
            }
        }
        val bodyLines = item.body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val metaLine = buildString {
            if (!item.payloadDueDate.isNullOrBlank()) append("期限: ${item.payloadDueDate}")
            if (!item.payloadSummary.isNullOrBlank()) {
                if (isNotEmpty()) append(" ・ ")
                append(item.payloadSummary)
            }
        }
        val contentText = when {
            metaLine.isNotEmpty() -> metaLine
            bodyLines.isNotEmpty() -> bodyLines.first()
            else -> "期限が近づいている予定があります"
        }
        val bigText = buildString {
            if (metaLine.isNotEmpty()) {
                append(metaLine)
                if (bodyLines.isNotEmpty()) append("\n")
            }
            if (bodyLines.isNotEmpty()) {
                append(bodyLines.joinToString("\n"))
            }
        }.ifBlank { contentText }

        return ButlerNotificationSpec(
            notificationId = notificationId,
            channelId = CHANNEL_REMINDERS,
            title = heading,
            contentText = contentText,
            bigText = bigText,
            inboxLines = emptyList(),
            seq = item.seq,
            kind = item.kind,
            url = item.url,
        )
    }

    private fun formatMorningBriefing(
        notificationId: Int,
        item: PushNotificationItem,
    ): ButlerNotificationSpec {
        val title = item.title.trim().ifEmpty {
            val count = item.payloadCount
            if (count != null && count > 0) {
                "今日のやること（未完了 $count 件）"
            } else {
                "今日のやること"
            }
        }
        val lines = item.body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val contentText = when {
            lines.isNotEmpty() -> lines.first()
            item.payloadCount != null -> "未完了の ToDo が ${item.payloadCount} 件あります"
            else -> "今日のやること一覧を確認できます"
        }
        val inboxLines = if (lines.size >= 2) lines.take(7) else emptyList()
        val bigText = if (inboxLines.isEmpty()) lines.joinToString("\n").ifBlank { contentText } else null

        return ButlerNotificationSpec(
            notificationId = notificationId,
            channelId = CHANNEL_BRIEFING,
            title = title,
            contentText = contentText,
            bigText = bigText,
            inboxLines = inboxLines,
            seq = item.seq,
            kind = item.kind,
            url = item.url,
        )
    }

    private fun formatGeneralReminder(
        notificationId: Int,
        item: PushNotificationItem,
    ): ButlerNotificationSpec {
        val title = item.title.trim().ifEmpty { "Home Butler リマインド" }
        val body = item.body.trim().ifEmpty {
            item.payloadDueDate?.let { "期限: $it" } ?: "予定のお知らせがあります"
        }
        val firstLine = body.lines().firstOrNull { it.isNotBlank() }?.trim() ?: body
        return ButlerNotificationSpec(
            notificationId = notificationId,
            channelId = CHANNEL_REMINDERS,
            title = title,
            contentText = firstLine,
            bigText = body,
            inboxLines = emptyList(),
            seq = item.seq,
            kind = item.kind,
            url = item.url,
        )
    }
}
