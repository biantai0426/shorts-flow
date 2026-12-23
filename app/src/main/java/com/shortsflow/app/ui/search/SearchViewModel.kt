package com.shortsflow.app.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.shortsflow.app.data.repository.ShortsRepository
import com.shortsflow.app.domain.model.ShortVideo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val results: List<ShortVideo> = emptyList(),
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val errorMessage: String? = null
)

class SearchViewModel(
    private val repository: ShortsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    val searchHistory: StateFlow<List<String>> = repository.searchHistoryFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    fun onQueryChange(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
    }

    fun submitSearch(queryOverride: String? = null) {
        val target = (queryOverride ?: _uiState.value.query).trim()
        if (target.isBlank()) return

        _uiState.update {
            it.copy(
                query = target,
                isSearching = true,
                hasSearched = true,
                errorMessage = null
            )
        }
        viewModelScope.launch {
            runCatching {
                repository.searchShorts(target)
            }.onSuccess { items ->
                _uiState.update {
                    it.copy(
                        results = items,
                        isSearching = false,
                        errorMessage = if (items.isEmpty()) "該当する Shorts が見つかりませんでした" else null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        errorMessage = err.localizedMessage ?: "検索に失敗しました"
                    )
                }
            }
        }
    }

    fun clearQuery() {
        _uiState.update {
            SearchUiState()
        }
    }

    fun deleteHistoryItem(query: String) {
        viewModelScope.launch {
            repository.deleteSearchHistory(query)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearSearchHistory()
        }
    }

    class Factory(private val repository: ShortsRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SearchViewModel(repository) as T
        }
    }
}
