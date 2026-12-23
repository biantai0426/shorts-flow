package com.shortsflow.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.shortsflow.app.BuildConfig
import com.shortsflow.app.domain.model.ContentRegion
import com.shortsflow.app.domain.model.PreferredQuality
import com.shortsflow.app.ui.components.Formatters
import com.shortsflow.app.ui.theme.ShortsCrimson
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onRegionChanged: () -> Unit,
    modifier: Modifier = Modifier
) {
    val prefs by viewModel.preferences.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "設定",
            style = MaterialTheme.typography.titleLarge
        )

        // Playback section
        SettingsCard(title = "再生設定") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "優先画質",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PreferredQuality.entries.forEach { quality ->
                        FilterChip(
                            selected = prefs.preferredQuality == quality,
                            onClick = { viewModel.setPreferredQuality(quality) },
                            label = { Text(quality.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ShortsCrimson,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                Text(
                    text = "デフォルト再生速度",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    speeds.forEach { speed ->
                        FilterChip(
                            selected = kotlin.math.abs(prefs.defaultPlaybackSpeed - speed) < 0.01f,
                            onClick = { viewModel.setDefaultSpeed(speed) },
                            label = { Text(Formatters.formatSpeed(speed)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ShortsCrimson,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                SettingsSwitchRow(
                    title = "再生終了後に自動で次の動画へ",
                    subtitle = "OFF の場合は同じ Short をループ再生します",
                    checked = prefs.autoAdvanceNext,
                    onCheckedChange = { viewModel.setAutoAdvance(it) }
                )

                SettingsSwitchRow(
                    title = "シークバーを常に表示",
                    subtitle = "画面下部に再生位置スライダーを常時表示します",
                    checked = prefs.showSeekBarAlways,
                    onCheckedChange = { viewModel.setShowSeekBarAlways(it) }
                )
            }
        }

        // Content region
        SettingsCard(title = "コンテンツ地域") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "フィードと検索の地域・言語設定",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ContentRegion.entries.forEach { region ->
                        FilterChip(
                            selected = prefs.region == region,
                            onClick = {
                                viewModel.setRegion(region)
                                onRegionChanged()
                                scope.launch {
                                    snackbarHostState.showSnackbar("地域を ${region.label} に変更しました")
                                }
                            },
                            label = { Text(region.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ShortsCrimson,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }
        }

        // Data & Cache
        SettingsCard(title = "データ・キャッシュ管理") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        viewModel.clearStreamCache()
                        scope.launch { snackbarHostState.showSnackbar("ストリームキャッシュを削除しました") }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("ストリームキャッシュをクリア")
                }

                OutlinedButton(
                    onClick = {
                        viewModel.clearHistory()
                        scope.launch { snackbarHostState.showSnackbar("視聴履歴を削除しました") }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("視聴履歴をすべて削除")
                }
            }
        }

        // About
        SettingsCard(title = "ShortsFlow について") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "バージョン ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "YouTube Shorts 向けのオープンソース非公式 Android ネイティブクライアントです。Google アカウント不要で、NewPipeExtractor と Media3 ExoPlayer を利用して広告なし再生・シーク・倍速・ローカル保存に対応しています。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        SnackbarHost(hostState = snackbarHostState)
        Spacer(modifier = Modifier.height(20.dp))
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = ShortsCrimson
            )
        )
    }
}
