package dev.miyabisun.homebutler.ui

import dev.miyabisun.homebutler.BriefingSnapshot
import dev.miyabisun.homebutler.TodoCompleteResult

data class BriefingUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val snapshot: BriefingSnapshot? = null,
    val errorMessage: String? = null,
    val completingTodoIds: Set<String> = emptySet(),
    val todoErrors: Map<String, String> = emptyMap(),
    val completedBannerMessage: String? = null,
    val highlightedUrl: String? = null,
    val highlightedTitle: String? = null,
)

data class BriefingStateTransition(
    val state: BriefingUiState,
    val accepted: Boolean,
)

object BriefingStateReducer {
    fun startRefresh(
        state: BriefingUiState,
        isPullToRefresh: Boolean,
        force: Boolean = false,
    ): BriefingStateTransition {
        if (!force && (state.loading || state.refreshing)) {
            return BriefingStateTransition(state = state, accepted = false)
        }
        val next = state.copy(
            loading = true,
            refreshing = isPullToRefresh,
            errorMessage = null,
            completedBannerMessage = if (isPullToRefresh) null else state.completedBannerMessage,
        )
        return BriefingStateTransition(state = next, accepted = true)
    }

    fun finishRefreshSuccess(
        state: BriefingUiState,
        snapshot: BriefingSnapshot,
    ): BriefingUiState {
        val visibleIds = buildVisibleTodoIds(snapshot)
        return state.copy(
            loading = false,
            refreshing = false,
            snapshot = snapshot,
            errorMessage = null,
            todoErrors = state.todoErrors.filterKeys { it in visibleIds },
        )
    }

    fun finishRefreshError(
        state: BriefingUiState,
        message: String,
    ): BriefingUiState = state.copy(
        loading = false,
        refreshing = false,
        errorMessage = message,
    )

    fun startCompleteTodo(
        state: BriefingUiState,
        todoId: String,
    ): BriefingStateTransition {
        val normalizedId = todoId.trim()
        if (normalizedId.isEmpty() || normalizedId in state.completingTodoIds) {
            return BriefingStateTransition(state = state, accepted = false)
        }
        val next = state.copy(
            completingTodoIds = state.completingTodoIds + normalizedId,
            todoErrors = state.todoErrors - normalizedId,
            completedBannerMessage = null,
        )
        return BriefingStateTransition(state = next, accepted = true)
    }

    fun finishCompleteTodoSuccess(
        state: BriefingUiState,
        todoId: String,
        result: TodoCompleteResult,
    ): BriefingUiState {
        val visibleIds = buildVisibleTodoIds(result.briefing)
        return state.copy(
            snapshot = result.briefing,
            errorMessage = null,
            completingTodoIds = state.completingTodoIds - todoId,
            todoErrors = (state.todoErrors - todoId).filterKeys { it in visibleIds },
            completedBannerMessage = "完了しました: ${result.todo.title}",
        )
    }

    fun finishCompleteTodoError(
        state: BriefingUiState,
        todoId: String,
        message: String,
    ): BriefingUiState = state.copy(
        completingTodoIds = state.completingTodoIds - todoId,
        todoErrors = state.todoErrors + (todoId to message),
    )

    fun dismissCompletedBanner(state: BriefingUiState): BriefingUiState =
        state.copy(completedBannerMessage = null)

    private fun buildVisibleTodoIds(snapshot: BriefingSnapshot): Set<String> = buildSet {
        snapshot.openTodos.forEach { add(it.id) }
        snapshot.dueThisWeek.forEach { add(it.id) }
    }
}
