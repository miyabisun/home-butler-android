package dev.miyabisun.homebutler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentNotificationFilterTest {

    private val allowlist = setOf(
        "jp.ne.paypay.android.app",
        "jp.co.rakuten.pay",
    )

    @Test
    fun dropsWhenFeatureDisabled() {
        val result = PaymentNotificationFilter.evaluate(
            enabled = false,
            allowlist = allowlist,
            packageName = "jp.ne.paypay.android.app",
            appName = "PayPay",
            title = "お支払い完了",
            body = "スーパーで1,280円お支払いしました",
            receivedAtIso = "2026-12-07T10:00:00Z",
        )
        assertEquals(FilterDecision.Drop(DropReason.DISABLED), result)
    }

    @Test
    fun dropsWhenPackageNotAllowlisted() {
        val result = PaymentNotificationFilter.evaluate(
            enabled = true,
            allowlist = allowlist,
            packageName = "com.example.other",
            appName = "Other",
            title = "お支払い完了",
            body = "1,000円",
            receivedAtIso = "2026-12-07T10:00:00Z",
        )
        assertEquals(FilterDecision.Drop(DropReason.NOT_ALLOWLISTED), result)
    }

    @Test
    fun blocksJapaneseAndEnglishOtpMessages() {
        val otpSamples = listOf(
            "認証コード" to "認証コードは 482910 です。他人に教えないでください。",
            "ワンタイムパスワード" to "ワンタイムパスワード: 123456",
            "ログイン確認" to "確認コード 884120 を入力してください",
            "PayPay" to "Your OTP is 559201 for login.",
            "Security" to "Verification code: 910234",
            "Passcode" to "パスコードは 4920 です",
            "2FA" to "2段階認証コード: 771122",
            "本人確認" to "セキュリティコード 334455",
            "SMS" to "暗証番号を入力してください",
        )
        for ((title, body) in otpSamples) {
            val result = PaymentNotificationFilter.evaluate(
                enabled = true,
                allowlist = allowlist,
                packageName = "jp.ne.paypay.android.app",
                appName = "PayPay",
                title = title,
                body = body,
                receivedAtIso = "2026-12-07T10:00:00Z",
            )
            assertEquals("Expected OTP drop for '$title' / '$body'", FilterDecision.Drop(DropReason.OTP_BLOCKED), result)
        }
    }

    @Test
    fun forwardsNormalPaymentNotificationFromAllowlistedApp() {
        val result = PaymentNotificationFilter.evaluate(
            enabled = true,
            allowlist = allowlist,
            packageName = "jp.ne.paypay.android.app",
            appName = "PayPay",
            title = "お支払い完了",
            body = "セブン-イレブンで 648円 支払いました",
            receivedAtIso = "2026-12-07T10:00:00Z",
        )
        assertTrue(result is FilterDecision.Forward)
        val payload = (result as FilterDecision.Forward).payload
        assertEquals("jp.ne.paypay.android.app", payload.packageName)
        assertEquals("PayPay", payload.appName)
        assertEquals("お支払い完了", payload.title)
        assertEquals("セブン-イレブンで 648円 支払いました", payload.body)
    }
}
