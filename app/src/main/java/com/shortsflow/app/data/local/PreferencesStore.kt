package com.shortsflow.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.shortsflow.app.domain.model.AppPreferences
import com.shortsflow.app.domain.model.ContentRegion
import com.shortsflow.app.domain.model.DisguiseConfig
import com.shortsflow.app.domain.model.PreferredQuality
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "shorts_flow_prefs")

class PreferencesStore(private val context: Context) {

    private object Keys {
        val PREFERRED_QUALITY = stringPreferencesKey("preferred_quality")
        val DEFAULT_SPEED = floatPreferencesKey("default_speed")
        val AUTO_ADVANCE = booleanPreferencesKey("auto_advance")
        val REGION = stringPreferencesKey("region")
        val SHOW_SEEK_BAR = booleanPreferencesKey("show_seek_bar")
        val VOLUME_KEY_NAV = booleanPreferencesKey("volume_key_nav")
        val CAMERA_FLASH_ALLOWED = booleanPreferencesKey("camera_flash_allowed")
        val CAMERA_TYPO_CHECK = booleanPreferencesKey("camera_typo_check")
        val CAMERA_PASSPHRASE_VERIFIER = stringPreferencesKey("camera_passphrase_verifier")
        val VAULT_BIOMETRIC_LOCK = booleanPreferencesKey("vault_biometric_lock")
        val LAST_CAMERA_ADDRESS = stringPreferencesKey("last_camera_address")
        val CAMERA_DISGUISE_CONFIG = stringPreferencesKey("camera_disguise_config")
    }

    val preferencesFlow: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        val quality = prefs[Keys.PREFERRED_QUALITY]
            ?.let { name -> PreferredQuality.entries.firstOrNull { it.name == name } }
            ?: PreferredQuality.P720
        val speed = prefs[Keys.DEFAULT_SPEED] ?: 1.0f
        val autoAdvance = prefs[Keys.AUTO_ADVANCE] ?: false
        val region = prefs[Keys.REGION]
            ?.let { name -> ContentRegion.entries.firstOrNull { it.name == name } }
            ?: ContentRegion.JP
        val showSeekBar = prefs[Keys.SHOW_SEEK_BAR] ?: true
        val volumeKeyNav = prefs[Keys.VOLUME_KEY_NAV] ?: true
        val cameraFlashAllowed = prefs[Keys.CAMERA_FLASH_ALLOWED] ?: true
        val cameraTypoCheck = prefs[Keys.CAMERA_TYPO_CHECK] ?: true
        val cameraVerifier = prefs[Keys.CAMERA_PASSPHRASE_VERIFIER] ?: ""
        val vaultBiometric = prefs[Keys.VAULT_BIOMETRIC_LOCK] ?: true
        val lastCameraAddr = prefs[Keys.LAST_CAMERA_ADDRESS] ?: ""
        val disguise = DisguiseConfig.fromJson(prefs[Keys.CAMERA_DISGUISE_CONFIG])

        AppPreferences(
            preferredQuality = quality,
            defaultPlaybackSpeed = speed,
            autoAdvanceNext = autoAdvance,
            region = region,
            showSeekBarAlways = showSeekBar,
            volumeKeyNavigationEnabled = volumeKeyNav,
            cameraFlashAllowed = cameraFlashAllowed,
            cameraTypoCheckEnabled = cameraTypoCheck,
            cameraPassphraseVerifier = cameraVerifier,
            vaultBiometricLockEnabled = vaultBiometric,
            lastCameraAddress = lastCameraAddr,
            cameraDisguise = disguise
        )
    }

    suspend fun setPreferredQuality(quality: PreferredQuality) {
        context.dataStore.edit { it[Keys.PREFERRED_QUALITY] = quality.name }
    }

    suspend fun setDefaultSpeed(speed: Float) {
        context.dataStore.edit { it[Keys.DEFAULT_SPEED] = speed }
    }

    suspend fun setAutoAdvanceNext(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_ADVANCE] = enabled }
    }

    suspend fun setRegion(region: ContentRegion) {
        context.dataStore.edit { it[Keys.REGION] = region.name }
    }

    suspend fun setShowSeekBarAlways(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_SEEK_BAR] = enabled }
    }

    suspend fun setVolumeKeyNavigationEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VOLUME_KEY_NAV] = enabled }
    }

    suspend fun setCameraFlashAllowed(enabled: Boolean) {
        context.dataStore.edit { it[Keys.CAMERA_FLASH_ALLOWED] = enabled }
    }

    suspend fun setCameraTypoCheckEnabled(enabled: Boolean) {
        context.dataStore.edit {
            it[Keys.CAMERA_TYPO_CHECK] = enabled
            if (!enabled) it[Keys.CAMERA_PASSPHRASE_VERIFIER] = ""
        }
    }

    suspend fun setCameraPassphraseVerifier(token: String) {
        context.dataStore.edit { it[Keys.CAMERA_PASSPHRASE_VERIFIER] = token }
    }

    suspend fun setVaultBiometricLockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VAULT_BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setLastCameraAddress(address: String) {
        context.dataStore.edit { it[Keys.LAST_CAMERA_ADDRESS] = address }
    }

    suspend fun setCameraDisguiseConfig(json: String) {
        context.dataStore.edit { it[Keys.CAMERA_DISGUISE_CONFIG] = json }
    }
}
