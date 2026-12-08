package dev.miyabisun.homebutler

import org.json.JSONArray
import org.json.JSONObject

data class PushNotificationItem(
    val seq: Long,
    val kind: String,
    val dedupKey: String? = null,
    val title: String,
    val body: String,
    val url: String? = null,
    val payloadDate: String? = null,
    val payloadCount: Int? = null,
    val payloadDueDate: String? = null,
    val payloadSummary: String? = null,
    val payloadTodoId: String? = null,
    val createdAt: String = "",
)

data class BriefingTodoItem(
    val id: String,
    val title: String,
    val url: String? = null,
    val due: String? = null,
    val remindAt: String? = null,
    val source: String? = null,
    val body: String = "",
)

data class BriefingSnapshot(
    val date: String,
    val latestSeq: Long,
    val count: Int,
    val openTodos: List<BriefingTodoItem>,
    val dueThisWeek: List<BriefingTodoItem>,
    val unreadReminders: List<PushNotificationItem>,
    val notifications: List<PushNotificationItem>,
)

object BriefingJsonParser {
    fun parsePushNotification(rawJson: String): PushNotificationItem? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        return parsePushNotification(obj)
    }

    fun parsePushNotification(obj: JSONObject): PushNotificationItem? {
        val seq = obj.optLong("seq", -1L)
        if (seq <= 0L) return null
        val kind = obj.optString("kind", "").trim()
        if (kind.isEmpty()) return null
        val payload = obj.optJSONObject("payload_json")
        val payloadCount = payload?.let {
            if (it.has("count") && !it.isNull("count")) it.optInt("count") else null
        }
        return PushNotificationItem(
            seq = seq,
            kind = kind,
            dedupKey = obj.optNullableString("dedup_key"),
            title = obj.optString("title", ""),
            body = obj.optString("body", ""),
            url = obj.optNullableString("url"),
            payloadDate = payload?.optNullableString("date"),
            payloadCount = payloadCount,
            payloadDueDate = payload?.optNullableString("due_date")
                ?: payload?.optNullableString("due"),
            payloadSummary = payload?.optNullableString("summary")
                ?: payload?.optNullableString("title"),
            payloadTodoId = payload?.optNullableString("todo_id"),
            createdAt = obj.optString("created_at", ""),
        )
    }

    fun parseBriefing(rawJson: String): BriefingSnapshot? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val date = obj.optString("date", "")
        val latestSeq = obj.optLong("latest_seq", 0L)
        val count = obj.optInt("count", 0)
        val openTodos = parseTodoList(obj.optJSONArray("open_todos"))
        val dueThisWeek = parseTodoList(obj.optJSONArray("due_this_week"))
        val unreadReminders = parseNotificationList(obj.optJSONArray("unread_reminders"))
        val notifications = parseNotificationList(obj.optJSONArray("notifications"))
        return BriefingSnapshot(
            date = date,
            latestSeq = latestSeq,
            count = count,
            openTodos = openTodos,
            dueThisWeek = dueThisWeek,
            unreadReminders = unreadReminders,
            notifications = notifications,
        )
    }

    private fun parseTodoList(arr: JSONArray?): List<BriefingTodoItem> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val title = obj.optString("title", "").trim()
                if (id.isEmpty() || title.isEmpty()) continue
                add(
                    BriefingTodoItem(
                        id = id,
                        title = title,
                        url = obj.optNullableString("url"),
                        due = obj.optNullableString("due"),
                        remindAt = obj.optNullableString("remind_at"),
                        source = obj.optNullableString("source"),
                        body = obj.optString("body", ""),
                    ),
                )
            }
        }
    }

    private fun parseNotificationList(arr: JSONArray?): List<PushNotificationItem> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parsePushNotification(obj)?.let(::add)
            }
        }
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").trim().takeIf { it.isNotEmpty() }
    }
}
