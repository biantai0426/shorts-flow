package com.shortsflow.app.ui.channel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.shortsflow.app.data.repository.ShortsRepository
import com.shortsflow.app.domain.model.ChannelProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler

data class ChannelUiState(
    val profile: ChannelProfile? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val hasMore: Boolean = false
)

class ChannelViewModel(
    private val repository: ShortsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChannelUiState())
    val uiState: StateFlow<ChannelUiState> = _uiState.asStateFlow()

    val subscribedUrls: StateFlow<Set<String>> = repository.subscribedUrlsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptySet()
    )

    private var currentUrl: String? = null
    private var tabHandler: ListLinkHandler? = null
    private var nextPage: Page? = null

    fun loadChannel(channelUrl: String) {
        if (channelUrl.isBlank()) return
        if (currentUrl == channelUrl && _uiState.value.profile != null) return

        currentUrl = channelUrl
        tabHandler = null
        nextPage = null
        _uiState.value = ChannelUiState(isLoading = true)

        viewModelScope.launch {
            runCatching {
                repository.fetchChannelShorts(channelUrl)
            }.onSuccess { result ->
                tabHandler = result.tabHandler
                nextPage = result.nextPage
                _uiState.value = ChannelUiState(
                    profile = result.profile,
                    isLoading = false,
                    hasMore = result.nextPage != null && result.tabHandler != null
                )
            }.onFailure { err ->
                _uiState.value = ChannelUiState(
                    isLoading = false,
                    errorMessage = err.localizedMessage ?: "チャンネル情報を取得できませんでした"
                )
            }
        }
    }

    fun loadMoreShorts() {
        val profile = _uiState.value.profile ?: return
        val handler = tabHandler ?: return
        val page = nextPage ?: return
        if (_uiState.value.isLoadingMore) return

        _uiState.update { it.copy(isLoadingMore = true) }
        viewModelScope.launch {
            runCatching {
                repository.fetchMoreChannelShorts(
                    tabHandler = handler,
                    nextPage = page,
                    channelName = profile.name,
                    channelUrl = profile.url,
                    channelAvatar = profile.avatarUrl
                )
            }.onSuccess { (moreItems, next) ->
                nextPage = next
                _uiState.update { state ->
                    val currentProfile = state.profile ?: return@update state
                    val merged = (currentProfile.shorts + moreItems).distinctBy { it.id }
                    state.copy(
                        profile = currentProfile.copy(shorts = merged),
                        isLoadingMore = false,
                        hasMore = next != null
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    fun toggleSubscribe() {
        val profile = _uiState.value.profile ?: return
        viewModelScope.launch {
            repository.toggleSubscription(
                channelUrl = profile.url,
                name = profile.name,
                avatarUrl = profile.avatarUrl,
                subscriberCount = profile.subscriberCount
            )
        }
    }

    class Factory(private val repository: ShortsRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ChannelViewModel(repository) as T
        }
    }
}
