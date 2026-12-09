package dev.miyabisun.homebutler

import android.content.Context

data class BriefingCatchUpOutcome(
    val snapshot: BriefingSnapshot,
    val postedCount: Int,
)

/**
 * Coordinates SSE real-time notifications and `/api/briefing` catch-up under a shared lock
 * so that `lastNotifiedSeq` is strictly monotonic and the same `seq` is never notified twice.
 */
object BriefingSyncCoordinator {
    private val syncLock = Any()

    fun recordKnownSeq(context: Context, seq: Long) {
        if (seq <= 0L) return
        val store = ButlerConfigStore(context)
        synchronized(syncLock) {
            store.advanceLastNotifiedSeq(seq)
        }
    }

    fun handleRealtimeNotification(
        context: Context,
        item: PushNotificationItem,
        poster: ButlerNotificationPoster = AndroidButlerNotifier(context),
    ): Int {
        val store = ButlerConfigStore(context)
        val config = store.load()
        if (!config.briefingNotificationsEnabled) {
            return 0
        }
        return synchronized(syncLock) {
            val lastSeq = store.getLastNotifiedSeq()
            val selection = BriefingNotificationFilter.selectForDisplay(
                notifications = listOf(item),
                lastNotifiedSeq = lastSeq,
                todayDate = null,
                latestSeqHint = item.seq,
            )
            var posted = 0
            for (notif in selection.toDisplay) {
                val spec = ButlerNotificationFormatter.format(notif)
                if (poster.post(spec)) {
                    posted++
                }
            }
            store.advanceLastNotifiedSeq(selection.newLastNotifiedSeq)
            posted
        }
    }

    fun syncBriefingCatchUp(
        context: Context,
        apiClient: HomeButlerApiClient = HomeButlerApiClient(),
        poster: ButlerNotificationPoster = AndroidButlerNotifier(context),
        notifyEnabledOverride: Boolean? = null,
    ): ApiResult<BriefingCatchUpOutcome> {
        val store = ButlerConfigStore(context)
        val config = store.load()
        val lastSeqBeforeFetch = store.getLastNotifiedSeq()
        val fetchResult = apiClient.fetchBriefing(
            serverUrl = config.serverUrl,
            sinceSeq = lastSeqBeforeFetch,
        )
        return when (fetchResult) {
            is ApiResult.Success -> {
                val snapshot = fetchResult.data
                val notifyEnabled = notifyEnabledOverride ?: config.briefingNotificationsEnabled
                val postedCount = if (notifyEnabled) {
                    synchronized(syncLock) {
                        val currentSeq = store.getLastNotifiedSeq()
                        val selection = BriefingNotificationFilter.selectForDisplay(
                            notifications = snapshot.notifications,
                            lastNotifiedSeq = currentSeq,
                            todayDate = snapshot.date,
                            latestSeqHint = snapshot.latestSeq,
                        )
                        var posted = 0
                        for (notif in selection.toDisplay) {
                            val spec = ButlerNotificationFormatter.format(notif)
                            if (poster.post(spec)) {
                                posted++
                            }
                        }
                        store.advanceLastNotifiedSeq(selection.newLastNotifiedSeq)
                        posted
                    }
                } else {
                    0
                }
                ApiResult.Success(
                    BriefingCatchUpOutcome(
                        snapshot = snapshot,
                        postedCount = postedCount,
                    ),
                )
            }
            is ApiResult.TransientError -> fetchResult
            is ApiResult.PermanentError -> fetchResult
        }
    }
}
