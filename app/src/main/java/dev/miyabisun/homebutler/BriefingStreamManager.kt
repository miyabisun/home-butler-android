package dev.miyabisun.homebutler

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import okhttp3.Call
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Manages the lightweight SSE subscription tied to [ConnectivityManager.NetworkCallback].
 * Closes the socket and pauses reconnect timers whenever the device goes offline.
 */
object BriefingStreamManager {
    private val started = AtomicBoolean(false)
    private val online = AtomicBoolean(false)
    private val activeCall = AtomicReference<Call?>(null)
    private val reconnectFuture = AtomicReference<ScheduledFuture<*>?>(null)
    private val streamExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "butler-sse-stream").apply { isDaemon = true }
    }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "butler-sse-timer").apply { isDaemon = true }
    }
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var generation: Long = 0L

    @Volatile
    private var attempt: Int = 0

    private val sseClient = BriefingSseClient()
    private val apiClient = HomeButlerApiClient()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val wasOffline = !online.getAndSet(true)
            val ctx = appContext ?: return
            if (wasOffline) {
                attempt = 0
                restartStreamAndCatchUp(ctx)
            }
        }

        override fun onLost(network: Network) {
            val ctx = appContext ?: return
            if (!isNetworkConnected(ctx)) {
                online.set(false)
                stopActiveStream()
            }
        }
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!started.compareAndSet(false, true)) {
            return
        }
        online.set(isNetworkConnected(ctx))
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            runCatching { cm.registerNetworkCallback(request, networkCallback) }
        }
        if (online.get()) {
            restartStreamAndCatchUp(ctx)
        }
    }

    fun onConfigChanged(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        BriefingSyncScheduler.syncSchedule(ctx)
        val config = ButlerConfigStore(ctx).load()
        if (!config.briefingNotificationsEnabled) {
            stopActiveStream()
            return
        }
        if (isNetworkConnected(ctx)) {
            online.set(true)
            attempt = 0
            restartStreamAndCatchUp(ctx)
        }
    }

    fun addUpdateListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeUpdateListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun stopActiveStream() {
        generation++
        reconnectFuture.getAndSet(null)?.cancel(false)
        activeCall.getAndSet(null)?.cancel()
    }

    private fun restartStreamAndCatchUp(ctx: Context) {
        stopActiveStream()
        val config = ButlerConfigStore(ctx).load()
        if (!config.briefingNotificationsEnabled) {
            return
        }
        val myGen = generation
        streamExecutor.execute {
            if (myGen != generation || !online.get()) return@execute
            // Catch up any notifications missed during offline / Doze before streaming.
            val catchUp = BriefingSyncCoordinator.syncBriefingCatchUp(ctx, apiClient)
            if (catchUp is ApiResult.Success && catchUp.data.postedCount > 0) {
                notifyListeners()
            }
            if (myGen != generation || !online.get()) return@execute
            runStreamOnce(ctx, myGen)
        }
    }

    private fun runStreamOnce(ctx: Context, myGen: Long) {
        if (myGen != generation || !online.get()) return
        val store = ButlerConfigStore(ctx)
        val config = store.load()
        if (!config.briefingNotificationsEnabled) return
        val sinceSeq = store.getLastNotifiedSeq()

        val result = sseClient.stream(
            serverUrl = config.serverUrl,
            sinceSeq = sinceSeq,
            onCallCreated = { call ->
                if (myGen != generation || !online.get()) {
                    call.cancel()
                } else {
                    activeCall.set(call)
                }
            },
            onConnected = {
                attempt = 0
            },
            onNotification = { item ->
                val posted = BriefingSyncCoordinator.handleRealtimeNotification(ctx, item)
                if (posted > 0 || item.kind == BriefingNotificationFilter.KIND_BRIEFING_UPDATED) {
                    notifyListeners()
                }
            },
        )
        activeCall.set(null)

        if (myGen != generation || !online.get()) {
            return
        }
        if (!ButlerConfigStore(ctx).load().briefingNotificationsEnabled) {
            return
        }
        val delayMs = when (result) {
            is SseStreamResult.Cancelled -> return
            is SseStreamResult.Completed -> SseBackoffPolicy.nextDelayMs(0)
            is SseStreamResult.Failed -> SseBackoffPolicy.nextDelayMs(attempt++)
        }
        val future = scheduler.schedule(
            {
                if (myGen == generation && online.get()) {
                    streamExecutor.execute { runStreamOnce(ctx, myGen) }
                }
            },
            delayMs,
            TimeUnit.MILLISECONDS,
        )
        reconnectFuture.getAndSet(future)?.cancel(false)
    }

    private fun notifyListeners() {
        for (listener in listeners) {
            runCatching { listener() }
        }
    }

    private fun isNetworkConnected(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
