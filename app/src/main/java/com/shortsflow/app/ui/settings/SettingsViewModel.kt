package com.shortsflow.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.shortsflow.app.data.auth.AuthState
import com.shortsflow.app.data.repository.ShortsRepository
import com.shortsflow.app.domain.model.AppPreferences
import com.shortsflow.app.domain.model.ContentRegion
import com.shortsflow.app.domain.model.PreferredQuality
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val repository: ShortsRepository
) : ViewModel() {

    val authState: StateFlow<AuthState> = repository.authStateFlow

    val preferences: StateFlow<AppPreferences> = repository.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppPreferences()
    )

    fun setPreferredQuality(quality: PreferredQuality) {
        viewModelScope.launch { repository.setPreferredQuality(quality) }
    }

    fun setDefaultSpeed(speed: Float) {
        viewModelScope.launch { repository.setDefaultSpeed(speed) }
    }

    fun setAutoAdvance(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoAdvanceNext(enabled) }
    }

    fun setRegion(region: ContentRegion) {
        viewModelScope.launch { repository.setRegion(region) }
    }

    fun setShowSeekBarAlways(enabled: Boolean) {
        viewModelScope.launch { repository.setShowSeekBarAlways(enabled) }
    }

    fun setVolumeKeyNavigationEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setVolumeKeyNavigationEnabled(enabled) }
    }

    fun setCameraFlashAllowed(enabled: Boolean) {
        viewModelScope.launch { repository.setCameraFlashAllowed(enabled) }
    }

    fun setVaultBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setVaultBiometricLockEnabled(enabled) }
    }

    fun logoutGoogle() {
        repository.logoutGoogle()
    }

    fun clearStreamCache() {
        repository.clearStreamCache()
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearHistory() }
    }

    fun clearFavorites() {
        viewModelScope.launch { repository.clearFavorites() }
    }

    class Factory(private val repository: ShortsRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(repository) as T
        }
    }
}
