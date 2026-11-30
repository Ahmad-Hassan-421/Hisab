package com.example.hisab.features.groups.presentation.create

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.hisab.features.groups.domain.GroupRepository
import com.example.hisab.util.SessionManager
import com.example.hisab.util.FailureReporter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CreateHisabUiState(
    val hisabName: String = "",
    val isLoading: Boolean = false,
    val successGroupId: String? = null,
    val error: String? = null
)

@HiltViewModel
class CreateHisabViewModel @Inject constructor(
    private val groupRepository: GroupRepository,
    private val sessionManager: SessionManager,
    private val failures: FailureReporter
) : ViewModel() {

    private val _uiState = MutableStateFlow(CreateHisabUiState())
    val uiState: StateFlow<CreateHisabUiState> = _uiState.asStateFlow()
    private var creation: kotlinx.coroutines.Job? = null
    private var owner = sessionManager.currentUserId.value
    init { viewModelScope.launch {
        sessionManager.currentUserId.collect { actor ->
            if (actor != owner) { owner = actor; creation?.cancel(); _uiState.value = CreateHisabUiState() }
        }
    } }

    fun onHisabNameChange(name: String) {
        _uiState.update { it.copy(hisabName = name, error = null) }
    }

    fun clearMessages() {
        _uiState.update { it.copy(error = null, successGroupId = null) }
    }

    fun createHisab() {
        val state = _uiState.value
        if (state.isLoading) return
        if (state.hisabName.isBlank()) {
            _uiState.update { it.copy(error = "Please enter a Hisab name") }
            return
        }

        val userId = sessionManager.currentUserId.value ?: return

        _uiState.update { it.copy(isLoading = true, error = null, successGroupId = null) }

        creation = viewModelScope.launch(com.example.hisab.util.AccountOperation(userId)) {
            try {
                val group = groupRepository.createGroup(state.hisabName, listOf(userId))
                if (sessionManager.currentUserId.value != userId) return@launch
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        successGroupId = group.id,
                        hisabName = ""
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (e: Exception) {
                if (sessionManager.currentUserId.value != userId) return@launch
                val failure = failures.report("Create Hisab", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = failure.message
                    )
                }
            }
        }
    }
}
