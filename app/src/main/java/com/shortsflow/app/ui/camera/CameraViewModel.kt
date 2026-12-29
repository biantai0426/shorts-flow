package com.shortsflow.app.ui.camera

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.shortsflow.app.camera.CameraMode
import com.shortsflow.app.camera.CameraMonitorUiState
import com.shortsflow.app.camera.CameraQuality
import com.shortsflow.app.camera.MonitoringCameraController
import com.shortsflow.app.camera.VaultRecordingItem
import com.shortsflow.app.data.local.ShortsDatabase
import com.shortsflow.app.data.repository.ShortsRepository
import com.shortsflow.app.domain.model.AppPreferences
import com.shortsflow.app.domain.model.DisguiseConfig
import com.shortsflow.crypto.Argon2Config
import com.shortsflow.crypto.PassphraseVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.webrtc.EglBase
import org.webrtc.VideoTrack
import java.io.File

class CameraViewModel(
    private val repository: ShortsRepository,
    val controller: MonitoringCameraController
) : ViewModel() {

    val uiState: StateFlow<CameraMonitorUiState> = controller.uiState
    val localVideoTrack: StateFlow<VideoTrack?> = controller.localVideoTrackFlow
    val remoteVideoTrack: StateFlow<VideoTrack?> = controller.remoteVideoTrackFlow

    val preferences: StateFlow<AppPreferences> = repository.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppPreferences()
    )

    private val _recordings = MutableStateFlow<List<VaultRecordingItem>>(emptyList())
    val recordings: StateFlow<List<VaultRecordingItem>> = _recordings.asStateFlow()

    private val _isVerifyingPassphrase = MutableStateFlow(false)
    val isVerifyingPassphrase: StateFlow<Boolean> = _isVerifyingPassphrase.asStateFlow()

    private val _passphraseError = MutableStateFlow<String?>(null)
    val passphraseError: StateFlow<String?> = _passphraseError.asStateFlow()

    private val _pendingTargetMode = MutableStateFlow<CameraMode?>(null)
    val pendingTargetMode: StateFlow<CameraMode?> = _pendingTargetMode.asStateFlow()

    private val _vaultFeedback = MutableStateFlow<String?>(null)
    val vaultFeedback: StateFlow<String?> = _vaultFeedback.asStateFlow()

    private val _dbRecordings = MutableStateFlow<List<VaultRecordingItem>>(emptyList())
    val dbRecordings: StateFlow<List<VaultRecordingItem>> = _dbRecordings.asStateFlow()

    val eglBaseContext: EglBase.Context
        get() = controller.eglBaseContext

    private val vaultRecordingDao get() = controller.vaultRepository.database.vaultRecordingDao()

    init {
        viewModelScope.launch {
            repository.preferencesFlow.collect { prefs ->
                controller.setFlashAllowed(prefs.cameraFlashAllowed)
            }
        }
        viewModelScope.launch {
            vaultRecordingDao.observeAll().collect { entities ->
                _dbRecordings.value = entities.map { it.toVaultRecordingItem() }
            }
        }
    }

    fun requestModeEntry(targetMode: CameraMode) {
        _passphraseError.value = null
        if (uiState.value.isSessionUnlocked) {
            enterModeNow(targetMode)
        } else {
            _pendingTargetMode.value = targetMode
        }
    }

    fun cancelModeEntry() {
        _pendingTargetMode.value = null
        _passphraseError.value = null
    }

    /**
     * Option B: Verifies passphrase before entering ANY mode in the Camera tab.
     * - Plaintext passphrase is NEVER persisted to disk; kept only in RAM inside [controller].
     * - If typo-check is enabled and no verifier exists yet, requires double entry on first setup
     *   and stores only a one-way Argon2id verifier token.
     */
    fun submitPassphrase(
        passphrase: String,
        confirmPassphrase: String? = null
    ) {
        if (passphrase.length < 8) {
            _passphraseError.value = "パスフレーズは8文字以上（推奨20文字以上）にしてください"
            return
        }

        val prefs = preferences.value
        val needsInitialSetup = prefs.cameraTypoCheckEnabled && prefs.cameraPassphraseVerifier.isBlank()
        if (needsInitialSetup && passphrase != confirmPassphrase) {
            _passphraseError.value = "確認用パスフレーズが一致しません"
            return
        }

        val targetMode = _pendingTargetMode.value ?: CameraMode.NONE
        val passChars = passphrase.toCharArray()
        _isVerifyingPassphrase.value = true
        _passphraseError.value = null

        viewModelScope.launch {
            try {
                if (prefs.cameraTypoCheckEnabled) {
                    if (prefs.cameraPassphraseVerifier.isBlank()) {
                        val token = withContext(Dispatchers.Default) {
                            PassphraseVerifier.createVerifierToken(passChars, Argon2Config())
                        }
                        repository.setCameraPassphraseVerifier(token)
                    } else {
                        val ok = withContext(Dispatchers.Default) {
                            PassphraseVerifier.verify(passChars, prefs.cameraPassphraseVerifier)
                        }
                        if (!ok) {
                            _passphraseError.value = "パスフレーズが一致しません（誤入力チェックによりブロック）"
                            return@launch
                        }
                    }
                }

                controller.unlockSession(passChars)
                _pendingTargetMode.value = null
                if (targetMode != CameraMode.NONE) {
                    enterModeNow(targetMode)
                }
            } finally {
                passChars.fill('\u0000')
                _isVerifyingPassphrase.value = false
            }
        }
    }

    private fun enterModeNow(mode: CameraMode) {
        when (mode) {
            CameraMode.STANDALONE -> controller.startStandaloneCamera()
            CameraMode.BROADCAST -> controller.startBroadcastCamera()
            CameraMode.CLIENT -> controller.openClientModeSetup()
            CameraMode.RECORDINGS -> {
                controller.openRecordingsMode()
                refreshRecordings()
            }
            CameraMode.NONE -> controller.stopActiveMode()
        }
    }

    fun exitCurrentModeToHub() {
        controller.stopActiveMode()
    }

    fun lockCameraSession() {
        _pendingTargetMode.value = null
        controller.lockSession()
    }

    fun setCameraFlashAllowed(allowed: Boolean) {
        viewModelScope.launch {
            repository.setCameraFlashAllowed(allowed)
            controller.setFlashAllowed(allowed)
        }
    }

    fun setCameraTypoCheckEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setCameraTypoCheckEnabled(enabled)
        }
    }

    fun setVaultBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setVaultBiometricLockEnabled(enabled)
        }
    }

    fun resetPassphraseVerifier() {
        viewModelScope.launch {
            repository.setCameraPassphraseVerifier("")
            controller.lockSession()
            _vaultFeedback.value = "照合用ハッシュをリセットしました（既存録画は元のパスフレーズで復号できます）"
        }
    }

    fun connectClient(address: String) {
        viewModelScope.launch {
            repository.setLastCameraAddress(address.trim())
        }
        controller.connectClient(address)
    }

    fun refreshRecordings() {
        viewModelScope.launch {
            val repoRecordings = controller.vaultRepository.listRecordings()
            val dbRecordings = vaultRecordingDao.getAllNow()
            val dbMap = dbRecordings.associateBy { it.filePath }
            val updatedRepo = repoRecordings.map { item ->
                dbMap[item.filePath]?.toVaultRecordingItem() ?: item
            }
            _recordings.value = updatedRepo
        }
    }

    fun deleteRecording(item: VaultRecordingItem) {
        viewModelScope.launch {
            controller.vaultRepository.deleteRecording(item.filePath)
            vaultRecordingDao.deleteByFilePath(item.filePath)
            refreshRecordings()
            _vaultFeedback.value = "削除しました: ${item.fileName}"
        }
    }

    fun exportRecording(item: VaultRecordingItem, destUri: Uri) {
        val passCopy = controller.copySessionPassphraseOrNull()
        if (passCopy == null) {
            _vaultFeedback.value = "セッションがロックされています"
            return
        }
        viewModelScope.launch {
            try {
                _vaultFeedback.value = "復号して書き出し中..."
                controller.vaultRepository.exportDecryptedToUri(
                    encryptedFile = File(item.filePath),
                    destinationUri = destUri,
                    passphrase = passCopy
                )
                _vaultFeedback.value = "書き出しが完了しました"
            } catch (t: Throwable) {
                _vaultFeedback.value = "書き出し失敗: ${t.message}"
            } finally {
                passCopy.fill('\u0000')
            }
        }
    }

    fun clearVaultFeedback() {
        _vaultFeedback.value = null
    }

    fun updateDisguiseConfig(config: DisguiseConfig) {
        viewModelScope.launch {
            repository.setCameraDisguiseConfig(config.toJson())
        }
    }

    fun setQuality(quality: CameraQuality) {
        if (uiState.value.activeMode == CameraMode.CLIENT) {
            controller.sendSetQuality(quality)
        } else {
            controller.setCameraQuality(quality)
        }
    }

    class Factory(
        private val repository: ShortsRepository,
        private val controller: MonitoringCameraController
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CameraViewModel(repository, controller) as T
        }
    }
}
