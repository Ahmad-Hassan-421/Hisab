package com.example.hisab.features.groups.presentation.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.hisab.features.groups.domain.HisabGroup
import com.example.hisab.features.groups.domain.GroupRepository
import com.example.hisab.features.groups.domain.DashboardSummary
import com.example.hisab.util.SessionManager
import com.example.hisab.util.AppFailure
import com.example.hisab.util.FailureReporter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DashboardUiState(
    val groups: List<HisabGroup> = emptyList(),
    val isLoading: Boolean = true,
    val hasLoaded: Boolean = false,
    val isRefreshing: Boolean = false,
    val failure: AppFailure? = null,
    val actionError: String? = null,
    val nextCursor: String? = null,
    val isLoadingMore: Boolean = false,
    val pageFailure: AppFailure? = null,
    val deletingIds: Set<String> = emptySet(),
    val successMessage: String? = null,
    val summary: DashboardSummary? = null,
    val summaryLoading: Boolean = false,
    val summaryFailure: AppFailure? = null
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val groupRepository: GroupRepository,
    private val sessionManager: SessionManager,
    private val failures: FailureReporter
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()
    private var refreshJob: Job? = null
    private var summaryJob: Job? = null

    init {
        startPollingGroups()
        viewModelScope.launch { sessionManager.activityUpdates.collectLatest {
            if (_uiState.subscriptionCount.value > 0) refreshGroups(userInitiated = false)
        } }
    }

    private fun startPollingGroups() {
        viewModelScope.launch {
            sessionManager.currentUserId.collectLatest { userId ->
                refreshJob?.cancel()
                summaryJob?.cancel()
                _uiState.value = DashboardUiState()
                if (userId == null) return@collectLatest
                while (isActive) {
                    if (!_uiState.value.hasLoaded || _uiState.subscriptionCount.value > 0) refreshGroups(userInitiated = false)
                    refreshJob?.join()
                    delay(15_000)
                }
            }
        }
    }

    fun refreshGroups(userInitiated: Boolean = true) {
        val userId = sessionManager.currentUserId.value ?: return
        if (refreshJob?.isActive == true) return
        refreshSummary()
        if (userInitiated && _uiState.value.hasLoaded) _uiState.update { it.copy(isRefreshing = true) }
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val page = groupRepository.getGroupsPage(userId)
                if (sessionManager.currentUserId.value == userId) {
                    _uiState.update {
                        val preserveTail = !userInitiated && it.groups.size > page.items.size
                        it.copy(groups = (page.items + if (preserveTail) it.groups else emptyList()).distinctBy { group -> group.id }.filterNot { group -> group.id in it.deletingIds },
                            nextCursor = if (preserveTail) it.nextCursor else page.nextCursor,
                            isLoading = false, isRefreshing = false, hasLoaded = true, failure = null, pageFailure = null)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = failures.report("Load Hisabs", e)
                if (sessionManager.currentUserId.value == userId) {
                    _uiState.update { it.copy(isLoading = false, isRefreshing = false, failure = failure) }
                }
            }
        }
    }

    fun loadNextPage() {
        val userId = sessionManager.currentUserId.value ?: return
        val cursor = _uiState.value.nextCursor ?: return
        if (refreshJob?.isActive == true) return
        _uiState.update { it.copy(isLoadingMore = true, pageFailure = null) }
        refreshJob = viewModelScope.launch {
            try {
                val page = groupRepository.getGroupsPage(userId, cursor)
                if (sessionManager.currentUserId.value == userId) _uiState.update {
                    it.copy(groups = (it.groups + page.items).distinctBy { group -> group.id }.filterNot { group -> group.id in it.deletingIds }, nextCursor = page.nextCursor,
                        isLoadingMore = false, pageFailure = null)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val failure = failures.report("Load more Hisabs", error)
                if (sessionManager.currentUserId.value == userId) _uiState.update {
                    it.copy(isLoadingMore = false, pageFailure = failure)
                }
            }
        }
    }

    fun refreshSummary() {
        val actor = sessionManager.currentUserId.value ?: return
        if (summaryJob?.isActive == true) return
        _uiState.update { it.copy(summaryLoading = true) }
        summaryJob = viewModelScope.launch {
            try {
                val summary = groupRepository.getSummary()
                if (sessionManager.currentUserId.value == actor) _uiState.update { it.copy(summary = summary, summaryFailure = null) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (sessionManager.currentUserId.value == actor) _uiState.update {
                    it.copy(summaryFailure = failures.report("Load balance summary", error))
                }
            } finally {
                if (sessionManager.currentUserId.value == actor) _uiState.update { it.copy(summaryLoading = false) }
            }
        }
    }

    fun deleteGroup(groupId: String) {
        val actor = sessionManager.currentUserId.value ?: return
        if (groupId in _uiState.value.deletingIds) return
        val original = _uiState.value.groups.firstOrNull { it.id == groupId } ?: return
        refreshJob?.cancel()
        _uiState.update { it.copy(groups = it.groups.filterNot { row -> row.id == groupId }, deletingIds = it.deletingIds + groupId) }
        viewModelScope.launch(com.example.hisab.util.AccountOperation(actor)) {
            try {
                groupRepository.deleteGroup(groupId)
                if (sessionManager.currentUserId.value != actor) return@launch
                _uiState.update { it.copy(groups = it.groups.filterNot { group -> group.id == groupId }, successMessage = "Hisab deleted. A private copy is recoverable for two months.") }
                refreshJob?.cancel()
                refreshGroups(userInitiated = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = failures.report("Delete Hisab", e)
                if (sessionManager.currentUserId.value == actor) _uiState.update { it.copy(actionError = failure.message,
                    groups = (it.groups + original).distinctBy { group -> group.id }.sortedByDescending { group -> group.createdAt }) }
            } finally {
                if (sessionManager.currentUserId.value == actor) _uiState.update { it.copy(deletingIds = it.deletingIds - groupId) }
            }
        }
    }

    fun clearActionError() = _uiState.update { it.copy(actionError = null) }
    fun clearSuccess() = _uiState.update { it.copy(successMessage = null) }
}
