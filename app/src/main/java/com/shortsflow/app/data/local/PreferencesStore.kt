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

        AppPreferences(
            preferredQuality = quality,
            defaultPlaybackSpeed = speed,
            autoAdvanceNext = autoAdvance,
            region = region,
            showSeekBarAlways = showSeekBar,
            volumeKeyNavigationEnabled = volumeKeyNav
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
}
