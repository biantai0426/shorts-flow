package com.shortsflow.app.ui.settings

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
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
    onOpenGoogleLogin: () -> Unit,
    onLoggedOut: () -> Unit,
    onRegionChanged: () -> Unit,
    modifier: Modifier = Modifier
) {
    val authState by viewModel.authState.collectAsState()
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

        // Google / YouTube Account section
        SettingsCard(title = "Google / YouTube アカウント") {
            if (authState.isLoggedIn) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (authState.accountAvatarUrl.isNotBlank()) {
                            AsyncImage(
                                model = authState.accountAvatarUrl,
                                contentDescription = authState.accountName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF282834))
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                tint = ShortsCrimson,
                                modifier = Modifier.size(48.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = authState.accountName.ifBlank { "ログイン済み" },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (authState.accountHandle.isNotBlank()) {
                                Text(
                                    text = authState.accountHandle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "パーソナライズおすすめ・登録チャンネル・高評価が有効",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF64D2FF)
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.logoutGoogle()
                            onLoggedOut()
                            scope.launch { snackbarHostState.showSnackbar("ログアウトしました") }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Logout,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("ログアウト")
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Google / YouTube アカウントでログインすると、自分の好みに最適化されたおすすめ Shorts・登録チャンネル・高評価同期が利用できます。（非公式方式のためサブアカウント推奨）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onOpenGoogleLogin,
                        colors = ButtonDefaults.buttonColors(containerColor = ShortsCrimson),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Login,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Google / YouTube にログイン")
                    }
                }
            }
        }

        // Playback & Controls section
        SettingsCard(title = "再生・操作設定") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsSwitchRow(
                    title = "音量ボタンで前後の動画に移動",
                    subtitle = "短押し：音量上＝前の動画 / 音量下＝次の動画、長押し：通常の音量調整",
                    checked = prefs.volumeKeyNavigationEnabled,
                    onCheckedChange = { viewModel.setVolumeKeyNavigationEnabled(it) }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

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

        // Monitoring Camera safety toggles
        SettingsCard(title = "見守りカメラ設定") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsSwitchRow(
                    title = "外カメのフラッシュ（LED）点灯を許可",
                    subtitle = "OFFにすると誤操作やリモコン操作でも背面LEDフラッシュが点灯しません",
                    checked = prefs.cameraFlashAllowed,
                    onCheckedChange = { viewModel.setCameraFlashAllowed(it) }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                SettingsSwitchRow(
                    title = "録画一覧の生体認証 / 端末ロック",
                    subtitle = "暗号化録画（.sfenc）一覧を開く際に指紋・顔認証または端末PINを要求します",
                    checked = prefs.vaultBiometricLockEnabled,
                    onCheckedChange = { viewModel.setVaultBiometricLockEnabled(it) }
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
                        scope.launch { snackbarHostState.showSnackbar("動画・ストリームキャッシュを削除しました") }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("動画・ストリームキャッシュをクリア (最大 200MB)")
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
                    text = "YouTube Shorts 向けのオープンソース非公式 Android ネイティブクライアントです。3スロット ExoPlayer プールと先頭チャンクキャッシュにより高速な縦スワイプ再生を実現しています。",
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
