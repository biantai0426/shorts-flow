package com.shortsflow.app.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.shortsflow.app.data.local.SubscribedChannelEntity
import com.shortsflow.app.data.repository.ShortsRepository
import com.shortsflow.app.domain.model.ShortVideo
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(
    private val repository: ShortsRepository
) : ViewModel() {

    val favorites: StateFlow<List<ShortVideo>> = repository.favoritesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val history: StateFlow<List<ShortVideo>> = repository.watchHistoryFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val channels: StateFlow<List<SubscribedChannelEntity>> = repository.subscribedChannelsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    fun removeFavorite(videoId: String) {
        viewModelScope.launch { repository.removeFavorite(videoId) }
    }

    fun removeHistory(videoId: String) {
        viewModelScope.launch { repository.removeHistoryItem(videoId) }
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearHistory() }
    }

    fun unsubscribe(channel: SubscribedChannelEntity) {
        viewModelScope.launch {
            repository.toggleSubscription(
                channelUrl = channel.channelUrl,
                name = channel.name,
                avatarUrl = channel.avatarUrl,
                subscriberCount = channel.subscriberCount
            )
        }
    }

    class Factory(private val repository: ShortsRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LibraryViewModel(repository) as T
        }
    }
}
