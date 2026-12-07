package dev.miyabisun.homebutler

import java.util.Locale

data class NotificationPayload(
    val packageName: String,
    val appName: String?,
    val title: String,
    val body: String,
    val receivedAt: String,
)

enum class DropReason {
    DISABLED,
    NOT_ALLOWLISTED,
    EMPTY,
    OTP_BLOCKED,
}

sealed interface FilterDecision {
    data class Forward(val payload: NotificationPayload) : FilterDecision
    data class Drop(val reason: DropReason) : FilterDecision
}

object PaymentNotificationFilter {
    private val japaneseOtpKeywords = listOf(
        "認証コード",
        "ワンタイム",
        "確認コード",
        "パスコード",
        "セキュリティコード",
        "暗証番号",
        "本人確認コード",
        "ログインコード",
        "二段階認証",
        "2段階認証",
        "２段階認証",
        "仮パスワード",
        "承認コード",
        "合言葉",
    )

    private val asciiOtpRegexes = listOf(
        Regex("""\botp\b""", RegexOption.IGNORE_CASE),
        Regex("""\bone[-\s]?time(\s+pass(word|code))?\b""", RegexOption.IGNORE_CASE),
        Regex("""\bverification\s+code\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpasscode\b""", RegexOption.IGNORE_CASE),
        Regex("""\bsecurity\s+code\b""", RegexOption.IGNORE_CASE),
        Regex("""\bauth(entication)?\s+code\b""", RegexOption.IGNORE_CASE),
        Regex("""\blogin\s+code\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(2fa|mfa)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpin\s+code\b""", RegexOption.IGNORE_CASE),
    )

    private val codeWithDigitsRegex = Regex(
        """(コード|code|pin|番号)\s*[:：はis\s]*[0-9]{4,8}""",
        RegexOption.IGNORE_CASE,
    )

    fun evaluate(
        enabled: Boolean,
        allowlist: Set<String>,
        packageName: String,
        appName: String?,
        title: String?,
        body: String?,
        receivedAtIso: String,
    ): FilterDecision {
        if (!enabled) return FilterDecision.Drop(DropReason.DISABLED)
        val trimmedPkg = packageName.trim()
        if (trimmedPkg.isEmpty() || !allowlist.contains(trimmedPkg)) {
            return FilterDecision.Drop(DropReason.NOT_ALLOWLISTED)
        }
        val cleanTitle = title.orEmpty().trim()
        val cleanBody = body.orEmpty().trim()
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) {
            return FilterDecision.Drop(DropReason.EMPTY)
        }
        val combined = "$cleanTitle\n$cleanBody"
        if (containsSensitiveAuthCode(combined)) {
            return FilterDecision.Drop(DropReason.OTP_BLOCKED)
        }
        return FilterDecision.Forward(
            NotificationPayload(
                packageName = trimmedPkg,
                appName = appName?.trim()?.takeIf { it.isNotEmpty() },
                title = cleanTitle.ifEmpty { appName?.trim().orEmpty().ifEmpty { trimmedPkg } },
                body = cleanBody,
                receivedAt = receivedAtIso,
            ),
        )
    }

    fun containsSensitiveAuthCode(text: String): Boolean {
        if (text.isBlank()) return false
        val normalized = text.lowercase(Locale.US)
        if (japaneseOtpKeywords.any { normalized.contains(it.lowercase(Locale.US)) }) {
            return true
        }
        if (asciiOtpRegexes.any { it.containsMatchIn(text) }) {
            return true
        }
        if (codeWithDigitsRegex.containsMatchIn(text)) {
            return true
        }
        return false
    }
}
