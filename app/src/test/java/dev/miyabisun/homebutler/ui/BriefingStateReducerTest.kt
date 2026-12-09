package dev.miyabisun.homebutler.ui

import dev.miyabisun.homebutler.BriefingSnapshot
import dev.miyabisun.homebutler.BriefingTodoItem
import dev.miyabisun.homebutler.TodoCompleteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefingStateReducerTest {

    private fun sampleSnapshot(
        todos: List<BriefingTodoItem> = listOf(
            BriefingTodoItem(id = "todo-1", title = "自動車税の納付", due = "2026-12-14"),
            BriefingTodoItem(id = "todo-2", title = "歯医者予約"),
        ),
        dueThisWeek: List<BriefingTodoItem> = todos.filter { it.due != null },
        latestSeq: Long = 10L,
    ): BriefingSnapshot = BriefingSnapshot(
        date = "2026-12-09",
        latestSeq = latestSeq,
        count = todos.size,
        openTodos = todos,
        dueThisWeek = dueThisWeek,
        unreadReminders = emptyList(),
        notifications = emptyList(),
    )

    @Test
    fun pullToRefresh_setsRefreshing_rejectsDuplicate_andUpdatesSnapshot() {
        val initial = BriefingUiState(
            snapshot = sampleSnapshot(),
            errorMessage = "HTTP 502: bad gateway",
            completedBannerMessage = "完了しました: 古い項目",
        )

        val started = BriefingStateReducer.startRefresh(initial, isPullToRefresh = true)
        assertTrue(started.accepted)
        assertTrue(started.state.loading)
        assertTrue(started.state.refreshing)
        assertNull(started.state.errorMessage)
        assertNull(started.state.completedBannerMessage)

        val duplicate = BriefingStateReducer.startRefresh(started.state, isPullToRefresh = true)
        assertFalse(duplicate.accepted)
        assertEquals(started.state, duplicate.state)

        val updatedSnapshot = sampleSnapshot(
            todos = listOf(BriefingTodoItem(id = "todo-2", title = "歯医者予約")),
            latestSeq = 12L,
        )
        val finished = BriefingStateReducer.finishRefreshSuccess(started.state, updatedSnapshot)
        assertFalse(finished.loading)
        assertFalse(finished.refreshing)
        assertNull(finished.errorMessage)
        assertEquals(updatedSnapshot, finished.snapshot)
    }

    @Test
    fun retryAfterError_transitionsLoadingAndRecoversOrRetainsError() {
        val initial = BriefingUiState()
        val firstStart = BriefingStateReducer.startRefresh(initial, isPullToRefresh = false)
        assertTrue(firstStart.accepted)
        assertTrue(firstStart.state.loading)
        assertFalse(firstStart.state.refreshing)

        val failed = BriefingStateReducer.finishRefreshError(firstStart.state, "通信エラー: timeout")
        assertFalse(failed.loading)
        assertFalse(failed.refreshing)
        assertEquals("通信エラー: timeout", failed.errorMessage)
        assertNull(failed.snapshot)

        val retryStart = BriefingStateReducer.startRefresh(failed, isPullToRefresh = false)
        assertTrue(retryStart.accepted)
        assertTrue(retryStart.state.loading)
        assertFalse(retryStart.state.refreshing)
        assertNull(retryStart.state.errorMessage)

        val recovered = BriefingStateReducer.finishRefreshSuccess(retryStart.state, sampleSnapshot())
        assertFalse(recovered.loading)
        assertNull(recovered.errorMessage)
        assertEquals(2, recovered.snapshot?.count)
    }

    @Test
    fun forceRefresh_isAcceptedEvenWhileRefreshInProgress() {
        val inFlight = BriefingStateReducer.startRefresh(BriefingUiState(), isPullToRefresh = false).state
        val forced = BriefingStateReducer.startRefresh(inFlight, isPullToRefresh = false, force = true)
        assertTrue(forced.accepted)
        assertTrue(forced.state.loading)
    }

    @Test
    fun completeTodo_preventsDoubleSubmit_andUpdatesBriefingOnSuccess() {
        val initialSnapshot = sampleSnapshot()
        val initial = BriefingUiState(snapshot = initialSnapshot)

        // Blank id is rejected
        val blankAttempt = BriefingStateReducer.startCompleteTodo(initial, "   ")
        assertFalse(blankAttempt.accepted)

        // First tap accepted
        val firstTap = BriefingStateReducer.startCompleteTodo(initial, "todo-1")
        assertTrue(firstTap.accepted)
        assertTrue("todo-1" in firstTap.state.completingTodoIds)

        // Second tap on same todo while in flight is rejected
        val doubleTap = BriefingStateReducer.startCompleteTodo(firstTap.state, "todo-1")
        assertFalse(doubleTap.accepted)
        assertEquals(firstTap.state, doubleTap.state)

        // Tapping a different todo is allowed independently
        val otherTap = BriefingStateReducer.startCompleteTodo(firstTap.state, "todo-2")
        assertTrue(otherTap.accepted)
        assertEquals(setOf("todo-1", "todo-2"), otherTap.state.completingTodoIds)

        // Completing todo-1 updates snapshot and shows completion banner while preserving todo-2 in-flight
        val remaining = listOf(BriefingTodoItem(id = "todo-2", title = "歯医者予約"))
        val result = TodoCompleteResult(
            todo = BriefingTodoItem(id = "todo-1", title = "自動車税の納付", due = "2026-12-14"),
            briefing = sampleSnapshot(todos = remaining, latestSeq = 15L),
            seq = 15L,
        )
        val afterSuccess = BriefingStateReducer.finishCompleteTodoSuccess(otherTap.state, "todo-1", result)
        assertFalse("todo-1" in afterSuccess.completingTodoIds)
        assertTrue("todo-2" in afterSuccess.completingTodoIds)
        assertEquals(1, afterSuccess.snapshot?.count)
        assertEquals(listOf("todo-2"), afterSuccess.snapshot?.openTodos?.map { it.id })
        assertEquals("完了しました: 自動車税の納付", afterSuccess.completedBannerMessage)

        val dismissed = BriefingStateReducer.dismissCompletedBanner(afterSuccess)
        assertNull(dismissed.completedBannerMessage)
    }

    @Test
    fun completeTodo_recordsErrorOnFailure_andAllowsRetryAfterward() {
        val initial = BriefingUiState(snapshot = sampleSnapshot())
        val started = BriefingStateReducer.startCompleteTodo(initial, "todo-1")
        assertTrue(started.accepted)

        val failed = BriefingStateReducer.finishCompleteTodoError(
            state = started.state,
            todoId = "todo-1",
            message = "HTTP 502: upstream error",
        )
        assertFalse("todo-1" in failed.completingTodoIds)
        assertEquals("HTTP 502: upstream error", failed.todoErrors["todo-1"])
        assertEquals(2, failed.snapshot?.count)

        // Retrying clears the previous per-item error and re-enters in-flight state
        val retried = BriefingStateReducer.startCompleteTodo(failed, "todo-1")
        assertTrue(retried.accepted)
        assertTrue("todo-1" in retried.state.completingTodoIds)
        assertNull(retried.state.todoErrors["todo-1"])
    }

    @Test
    fun refreshSuccess_prunesErrorsForRemovedTodos() {
        val initial = BriefingUiState(
            snapshot = sampleSnapshot(),
            todoErrors = mapOf("todo-1" to "HTTP 502", "todo-2" to "HTTP 500"),
        )
        val nextSnapshot = sampleSnapshot(
            todos = listOf(BriefingTodoItem(id = "todo-2", title = "歯医者予約")),
            latestSeq = 11L,
        )
        val refreshed = BriefingStateReducer.finishRefreshSuccess(initial, nextSnapshot)
        assertFalse("todo-1" in refreshed.todoErrors)
        assertEquals("HTTP 500", refreshed.todoErrors["todo-2"])
    }
}
