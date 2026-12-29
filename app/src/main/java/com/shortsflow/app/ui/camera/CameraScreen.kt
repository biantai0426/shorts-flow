package com.shortsflow.app.ui.camera

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.NightlightRound
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.shortsflow.app.camera.CameraMode
import com.shortsflow.app.camera.CameraQuality
import com.shortsflow.app.camera.NetworkIpUtils
import com.shortsflow.app.ui.theme.ShortsCrimson

@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    val prefs by viewModel.preferences.collectAsState()
    val pendingTargetMode by viewModel.pendingTargetMode.collectAsState()
    val isVerifying by viewModel.isVerifyingPassphrase.collectAsState()
    val passphraseError by viewModel.passphraseError.collectAsState()

    var pendingPermissionMode by remember { mutableStateOf<CameraMode?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val mode = pendingPermissionMode
        pendingPermissionMode = null
        val cameraGranted = results[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (cameraGranted && mode != null) {
            viewModel.requestModeEntry(mode)
        }
    }

    fun requestModeWithPermissions(target: CameraMode) {
        if (target == CameraMode.STANDALONE || target == CameraMode.BROADCAST) {
            val needed = buildList {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.CAMERA)
                }
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.RECORD_AUDIO)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (needed.isNotEmpty()) {
                pendingPermissionMode = target
                permissionLauncher.launch(needed.toTypedArray())
                return
            }
        }
        viewModel.requestModeEntry(target)
    }

    Box(modifier = modifier.fillMaxSize()) {
        when (state.activeMode) {
            CameraMode.NONE -> {
                CameraHubView(
                    viewModel = viewModel,
                    onSelectMode = { requestModeWithPermissions(it) }
                )
            }

            CameraMode.STANDALONE,
            CameraMode.BROADCAST -> {
                CameraBroadcasterView(
                    viewModel = viewModel,
                    isBroadcast = state.activeMode == CameraMode.BROADCAST
                )
            }

            CameraMode.CLIENT -> {
                CameraClientView(viewModel = viewModel)
            }

            CameraMode.RECORDINGS -> {
                VaultRecordingsView(
                    viewModel = viewModel,
                    onBack = { viewModel.exitCurrentModeToHub() }
                )
            }
        }

        // Option B: Passphrase verification dialog whenever entering any Camera tab mode while locked
        if (pendingTargetMode != null) {
            val isFirstSetup = prefs.cameraTypoCheckEnabled && prefs.cameraPassphraseVerifier.isBlank()
            PassphraseGateDialog(
                targetMode = pendingTargetMode!!,
                isFirstSetup = isFirstSetup,
                hasMasterPubKey = state.hasMasterPublicKey,
                isVerifying = isVerifying,
                errorMessage = passphraseError,
                onDismiss = { viewModel.cancelModeEntry() },
                onSubmit = { pass, confirm -> viewModel.submitPassphrase(pass, confirm) }
            )
        }
    }
}

@Composable
private fun CameraHubView(
    viewModel: CameraViewModel,
    onSelectMode: (CameraMode) -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val prefs by viewModel.preferences.collectAsState()
    val feedback by viewModel.vaultFeedback.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "見守りカメラ",
                style = MaterialTheme.typography.titleLarge
            )
            if (state.isSessionUnlocked) {
                OutlinedButton(onClick = { viewModel.lockCameraSession() }) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("ロック", style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = Color(0xFF8E8E9E),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "開始時にパスフレーズ入力",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (!state.errorMessage.isNullOrBlank()) {
            Surface(
                color = ShortsCrimson.copy(alpha = 0.2f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = state.errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.controller.clearError() }) {
                        Text("閉じる")
                    }
                }
            }
        }

        if (!feedback.isNullOrBlank()) {
            Surface(
                color = Color(0xFF1E3A2F),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = feedback!!,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.clearVaultFeedback() }) {
                        Text("OK")
                    }
                }
            }
        }

        // Mode cards
        ModeActionCard(
            icon = Icons.Rounded.CastConnected,
            title = "カメラモード（配信）",
            subtitle = "テザリング／同一Wi-Fiでライブ配信＋クライアントから遠隔操作・暗号化録画",
            accent = ShortsCrimson,
            onClick = { onSelectMode(CameraMode.BROADCAST) }
        )

        ModeActionCard(
            icon = Icons.Rounded.Videocam,
            title = "カメラモード（単体）",
            subtitle = "この端末だけで撮影・ナイト省電力表示・ハイブリッド暗号化録画",
            accent = Color(0xFF64D2FF),
            onClick = { onSelectMode(CameraMode.STANDALONE) }
        )

        ModeActionCard(
            icon = Icons.Rounded.Tv,
            title = "クライアントモード（視聴＆リモコン）",
            subtitle = "カメラ側へ接続してライブ視聴・カメラ切替・画質・音声・ライト・録画を操作",
            accent = Color(0xFF4CD964),
            onClick = { onSelectMode(CameraMode.CLIENT) }
        )

        ModeActionCard(
            icon = Icons.Rounded.Folder,
            title = "録画一覧（アプリ内復号再生）",
            subtitle = "ギャラリー非表示の暗号化録画（.sfenc）をメモリ上で復号再生・書き出し",
            accent = Color(0xFFFFB340),
            onClick = { onSelectMode(CameraMode.RECORDINGS) }
        )

        // Camera & Encryption Safety Settings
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
                    text = "見守りカメラ・暗号化設定",
                    style = MaterialTheme.typography.titleMedium
                )

                CameraSwitchRow(
                    title = "外カメのフラッシュ（LED）を許可",
                    subtitle = "OFFにすると誤操作やリモコン操作でも背面LEDが点灯しません",
                    checked = prefs.cameraFlashAllowed,
                    onCheckedChange = { viewModel.setCameraFlashAllowed(it) }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                CameraSwitchRow(
                    title = "パスフレーズ誤入力チェック",
                    subtitle = "平文は保存せず一方向ハッシュのみで打ち間違いを防ぎます",
                    checked = prefs.cameraTypoCheckEnabled,
                    onCheckedChange = { viewModel.setCameraTypoCheckEnabled(it) }
                )

                CameraSwitchRow(
                    title = "録画一覧の生体認証 / 端末ロック",
                    subtitle = "録画一覧を開く際に指紋・顔認証または端末PINを要求します",
                    checked = prefs.vaultBiometricLockEnabled,
                    onCheckedChange = { viewModel.setVaultBiometricLockEnabled(it) }
                )

                if (prefs.cameraPassphraseVerifier.isNotBlank()) {
                    OutlinedButton(
                        onClick = { viewModel.resetPassphraseVerifier() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("パスフレーズ照合用ハッシュをリセット")
                    }
                }
            }
        }

        // Transparent encryption & recovery disclosure (required by SFENC spec)
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "録画暗号化方式と復元についての明示",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
                Text(
                    text = "• 本文: 分割 XChaCha20-Poly1305（改ざん・並べ替え・途中切れ検知）\n" +
                        "• パスフレーズ鍵: Argon2id（平文は端末に保存せずメモリ上でのみ保持）\n" +
                        "• 復旧用公開鍵枠: X25519 + ML-KEM-768（常に4枠構成・ダミー枠と同一形式）\n" +
                        "• 復元の明示: 運営者（オフライン保管のマスター秘密鍵の保持者）が将来のクラウドバックアップ等から復元できる仕組みを含みます（現在のビルドの公開鍵: ${if (state.hasMasterPublicKey) "設定済み" else "未設定・パスフレーズ専用"}）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CameraBroadcasterView(
    viewModel: CameraViewModel,
    isBroadcast: Boolean
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    val localTrack by viewModel.localVideoTrack.collectAsState()
    val status = state.cameraStatus

    val prefs by viewModel.preferences.collectAsState()
    val disguise = prefs.cameraDisguise
    var disguiseEditMode by remember { mutableStateOf(false) }
    val disguiseImagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val path = copyDisguiseImage(context, uri)
            if (path != null) {
                viewModel.updateDisguiseConfig(
                    viewModel.preferences.value.cameraDisguise.copy(imagePath = path)
                )
            }
        }
    }

    var showQrCard by remember { mutableStateOf(isBroadcast) }
    val primaryEndpoint = state.serverEndpoints.firstOrNull().orEmpty()
    val qrBitmap = remember(primaryEndpoint) {
        if (primaryEndpoint.isNotBlank()) NetworkIpUtils.generateQrBitmap(primaryEndpoint, 420) else null
    }

    val isFrontWhiteLightActive = status.isFrontCamera && status.lightEnabled

    // Keep screen awake while monitoring camera is active & manage window brightness cleanly
    DisposableEffect(state.nightModeEnabled, isFrontWhiteLightActive, state.frontLightBrightness, disguise.enabled) {
        val activity = context.findActivity()
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (window != null) {
            val lp = window.attributes
            lp.screenBrightness = when {
                disguise.enabled -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                isFrontWhiteLightActive -> state.frontLightBrightness
                state.nightModeEnabled -> 0.02f
                else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = lp
        }
        onDispose {
            val w = context.findActivity()?.window
            w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (w != null) {
                val lp = w.attributes
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                w.attributes = lp
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Live local camera preview
        WebRtcVideoView(
            videoTrack = localTrack,
            eglBaseContext = viewModel.eglBaseContext,
            mirror = status.isFrontCamera,
            modifier = Modifier.fillMaxSize()
        )

        // Camouflage ("lock-screen風") overlay — recording keeps running underneath
        if (disguise.enabled) {
            CameraDisguiseOverlay(
                config = disguise,
                editMode = disguiseEditMode,
                onConfigChange = { viewModel.updateDisguiseConfig(it) },
                onPickImage = {
                    disguiseImagePicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onToggleEdit = { disguiseEditMode = !disguiseEditMode },
                onDisableDisguise = {
                    disguiseEditMode = false
                    viewModel.updateDisguiseConfig(
                        viewModel.preferences.value.cameraDisguise.copy(enabled = false)
                    )
                },
                onExitToHub = { viewModel.exitCurrentModeToHub() }
            )
        } else if (isFrontWhiteLightActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = 0.94f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(16.dp)
                        .align(Alignment.TopCenter),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.78f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "画面ライト明るさ: ${(state.frontLightBrightness * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                            Slider(
                                value = state.frontLightBrightness,
                                onValueChange = { viewModel.controller.setFrontLightBrightness(it) },
                                valueRange = 0.2f..1.0f,
                                modifier = Modifier.width(220.dp)
                            )
                            Button(
                                onClick = { viewModel.controller.setCameraLightEnabled(false) },
                                colors = ButtonDefaults.buttonColors(containerColor = ShortsCrimson)
                            ) {
                                Text("画面ライトを OFF にする")
                            }
                        }
                    }
                }
            }
        } else if (state.nightModeEnabled) {
            // Transparent OLED Night Power-Saving Overlay:
            // Pure black background + low brightness, while ALWAYS clearly displaying dim-red status & stop controls
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .padding(24.dp)
            ) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF7F3333))
                        )
                        Text(
                            text = if (isBroadcast) {
                                "見守りカメラ 配信稼働中（接続: ${status.connectedClients}）"
                            } else {
                                "見守りカメラ 稼働中"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = Color(0xFF9E3B3B)
                        )
                    }

                    Text(
                        text = "ナイト省電力表示中",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF6B2A2A)
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { viewModel.controller.setNightMode(false) }) {
                            Icon(Icons.Rounded.Visibility, contentDescription = null, tint = Color(0xFF9E3B3B))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("通常表示へ戻す", color = Color(0xFF9E3B3B))
                        }
                        OutlinedButton(onClick = { viewModel.exitCurrentModeToHub() }) {
                            Text("終了", color = Color(0xFF9E3B3B))
                        }
                    }
                }
            }
        } else {
            // Normal transparent foreground camera HUD
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(12.dp)
                    .align(Alignment.TopCenter),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = { viewModel.exitCurrentModeToHub() },
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), CircleShape)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "終了", tint = Color.White)
                    }

                    IconButton(
                        onClick = {
                            viewModel.updateDisguiseConfig(
                                viewModel.preferences.value.cameraDisguise.copy(enabled = true)
                            )
                        },
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), CircleShape)
                    ) {
                        Icon(Icons.Rounded.Lock, contentDescription = "カモフラ表示", tint = Color.White)
                    }

                    if (isBroadcast) {
                        IconButton(
                            onClick = { showQrCard = !showQrCard },
                            modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), CircleShape)
                        ) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = "接続情報", tint = Color.White)
                        }
                    } else {
                        Spacer(modifier = Modifier.size(40.dp))
                    }
                }

                if (isBroadcast && showQrCard) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.78f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = "接続QRコード",
                                    modifier = Modifier
                                        .size(88.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color.White)
                                        .padding(4.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "テザリング / ローカルWi-Fi 接続先",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF64D2FF)
                                )
                                if (state.serverEndpoints.isEmpty()) {
                                    Text(
                                        text = "IP取得中（テザリングまたはWi-FiをONにしてください）",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White
                                    )
                                } else {
                                    state.serverEndpoints.forEach { ep ->
                                        Text(
                                            text = ep,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = Color.White
                                        )
                                    }
                                }
                                Text(
                                    text = "クライアント側の入力欄に上記アドレスを入力して接続",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFB5B5C5)
                                )
                            }
                        }
                    }
                }

                if (status.statusNote.isNotBlank()) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text(
                            text = status.statusNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Bottom local control panel
            Surface(
                color = Color.Black.copy(alpha = 0.78f),
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        CameraQuality.entries.forEach { q ->
                            FilterChip(
                                selected = status.quality == q,
                                onClick = { viewModel.controller.setCameraQuality(q) },
                                label = { Text(q.label, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ShortsCrimson,
                                    selectedLabelColor = Color.White
                                )
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HudIconAction(
                            icon = Icons.Rounded.Cameraswitch,
                            label = if (status.isFrontCamera) "内カメ" else "外カメ",
                            active = status.isFrontCamera,
                            onClick = { viewModel.controller.setFrontCamera(!status.isFrontCamera) }
                        )
                        HudIconAction(
                            icon = if (status.audioEnabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                            label = if (status.audioEnabled) "音声ON" else "音声OFF",
                            active = status.audioEnabled,
                            onClick = { viewModel.controller.setCameraAudioEnabled(!status.audioEnabled) }
                        )
                        HudIconAction(
                            icon = if (status.lightEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                            label = if (status.isFrontCamera) "画面ライト" else "フラッシュ",
                            active = status.lightEnabled,
                            onClick = { viewModel.controller.setCameraLightEnabled(!status.lightEnabled) }
                        )
                        HudIconAction(
                            icon = Icons.Rounded.NightlightRound,
                            label = "暗所強化",
                            active = status.lowLightBoost,
                            onClick = { viewModel.controller.setLowLightBoost(!status.lowLightBoost) }
                        )
                        HudIconAction(
                            icon = Icons.Rounded.Bedtime,
                            label = "ナイト表示",
                            active = state.nightModeEnabled,
                            onClick = { viewModel.controller.setNightMode(true) }
                        )
                    }

                    Button(
                        onClick = {
                            if (status.isRecording) {
                                viewModel.controller.stopRecordingAndEncrypt()
                            } else {
                                viewModel.controller.startRecording()
                            }
                        },
                        enabled = !status.isEncrypting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (status.isRecording) Color(0xFFB71C1C) else ShortsCrimson
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (status.isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            when {
                                status.isEncrypting -> "ハイブリッド暗号化中..."
                                status.isRecording -> "録画停止＆暗号化保存 (${formatCameraElapsed(status.recordingElapsedSec)})"
                                else -> "暗号化録画を開始"
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CameraClientView(
    viewModel: CameraViewModel
) {
    val state by viewModel.uiState.collectAsState()
    val prefs by viewModel.preferences.collectAsState()
    val remoteTrack by viewModel.remoteVideoTrack.collectAsState()
    val status = state.cameraStatus

    var addressInput by remember(prefs.lastCameraAddress) {
        mutableStateOf(
            state.clientTargetAddress.ifBlank {
                prefs.lastCameraAddress.ifBlank { "192.168.43.1:8765" }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
    ) {
        // Top header & connection bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = { viewModel.exitCurrentModeToHub() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "戻る", tint = Color.White)
            }
            OutlinedTextField(
                value = addressInput,
                onValueChange = { addressInput = it },
                placeholder = { Text("例: 192.168.43.1:8765") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            if (state.isClientConnected) {
                Button(
                    onClick = { viewModel.controller.disconnectClientOnly() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF454556))
                ) {
                    Icon(Icons.Rounded.LinkOff, contentDescription = "切断", modifier = Modifier.size(18.dp))
                }
            } else {
                Button(
                    onClick = { viewModel.connectClient(addressInput) },
                    enabled = !state.isClientConnecting,
                    colors = ButtonDefaults.buttonColors(containerColor = ShortsCrimson)
                ) {
                    if (state.isClientConnecting) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(Icons.Rounded.Link, contentDescription = "接続", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        if (!state.errorMessage.isNullOrBlank()) {
            Surface(
                color = ShortsCrimson.copy(alpha = 0.25f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = state.errorMessage!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.controller.clearError() }) {
                        Text("OK")
                    }
                }
            }
        }

        // Live WebRTC Video Preview area
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF0A0A0F))
        ) {
            if (state.isClientConnected && remoteTrack != null) {
                WebRtcVideoView(
                    videoTrack = remoteTrack,
                    eglBaseContext = viewModel.eglBaseContext,
                    mirror = false,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tv,
                        contentDescription = null,
                        tint = Color(0xFF555566),
                        modifier = Modifier.size(56.dp)
                    )
                    Text(
                        text = when {
                            state.isClientConnecting -> "カメラ端末へ接続中..."
                            state.isClientConnected -> "映像ストリームを待機中..."
                            else -> "カメラ端末の IP:ポート を入力して接続してください"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFB5B5C5)
                    )
                }
            }

            if (state.isClientConnected) {
                StatusBadgePill(
                    isRecording = status.isRecording,
                    isEncrypting = status.isEncrypting,
                    elapsedSec = status.recordingElapsedSec,
                    label = "LIVE ・ ${if (status.isFrontCamera) "内カメ" else "外カメ"} ${status.quality.label}",
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                )
            }
        }

        // Remote Controls Footer
        Surface(
            color = Color(0xFF14141B),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CameraQuality.entries.forEach { q ->
                        FilterChip(
                            selected = status.quality == q,
                            enabled = state.isClientConnected,
                            onClick = { viewModel.controller.sendSetQuality(q) },
                            label = { Text(q.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ShortsCrimson,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    HudIconAction(
                        icon = Icons.Rounded.Cameraswitch,
                        label = if (status.isFrontCamera) "内カメ" else "外カメ",
                        active = status.isFrontCamera,
                        enabled = state.isClientConnected,
                        onClick = { viewModel.controller.sendSwitchCamera() }
                    )
                    HudIconAction(
                        icon = if (status.audioEnabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        label = if (status.audioEnabled) "収録音ON" else "収録音OFF",
                        active = status.audioEnabled,
                        enabled = state.isClientConnected,
                        onClick = { viewModel.controller.sendToggleCameraAudio() }
                    )
                    HudIconAction(
                        icon = if (state.clientAudioMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        label = if (state.clientAudioMuted) "聴取ミュート" else "聴取ON",
                        active = !state.clientAudioMuted,
                        enabled = state.isClientConnected,
                        onClick = { viewModel.controller.setClientAudioMuted(!state.clientAudioMuted) }
                    )
                    HudIconAction(
                        icon = if (status.lightEnabled) Icons.Rounded.LightMode else Icons.Rounded.FlashOff,
                        label = if (status.isFrontCamera) "画面ライト" else "フラッシュ",
                        active = status.lightEnabled,
                        enabled = state.isClientConnected,
                        onClick = { viewModel.controller.sendToggleLight() }
                    )
                    HudIconAction(
                        icon = Icons.Rounded.NightlightRound,
                        label = "暗所強化",
                        active = status.lowLightBoost,
                        enabled = state.isClientConnected,
                        onClick = { viewModel.controller.sendToggleLowLightBoost() }
                    )
                }

                Button(
                    onClick = { viewModel.controller.sendToggleRecording() },
                    enabled = state.isClientConnected && !status.isEncrypting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (status.isRecording) Color(0xFFB71C1C) else ShortsCrimson
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = if (status.isRecording) Icons.Rounded.Stop else Icons.Rounded.RadioButtonChecked,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        when {
                            status.isEncrypting -> "カメラ側で暗号化保存中..."
                            status.isRecording -> "遠隔録画を停止 (${formatCameraElapsed(status.recordingElapsedSec)})"
                            else -> "遠隔録画を開始"
                        }
                    )
                }

                Text(
                    text = "この画面の表示中: 音量上＝録画開始/停止 ・ 音量下＝ライトON/OFF ・ フィードタブ長押し＝ショート視聴中にライブ確認",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF9E9EB0)
                )
            }
        }
    }
}

@Composable
private fun PassphraseGateDialog(
    targetMode: CameraMode,
    isFirstSetup: Boolean,
    hasMasterPubKey: Boolean,
    isVerifying: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSubmit: (String, String?) -> Unit
) {
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isVerifying) onDismiss() },
        icon = { Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = ShortsCrimson) },
        title = {
            Text(
                if (isFirstSetup) "パスフレーズを初回設定" else "${targetMode.label} のロック解除"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "パスフレーズは端末に保存せず、セッション中のみメモリ上で保持します。" +
                        "（目安: 20文字以上推奨）\n" +
                        "録画は XChaCha20-Poly1305 + Argon2id + X25519/ML-KEM-768 で保護され、" +
                        "パスフレーズまたはオフライン保管の運営者マスターキーで復元可能です" +
                        if (hasMasterPubKey) "。" else "（現在マスター公開鍵未設定）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("パスフレーズ") },
                    singleLine = true,
                    enabled = !isVerifying,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )

                if (isFirstSetup) {
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        label = { Text("パスフレーズ（確認用）") },
                        singleLine = true,
                        enabled = !isVerifying,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(pass, if (isFirstSetup) confirm else null) },
                enabled = !isVerifying && pass.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = ShortsCrimson)
            ) {
                if (isVerifying) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Argon2id 計算中...")
                } else {
                    Text("進む")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isVerifying) {
                Text("キャンセル")
            }
        }
    )
}

@Composable
private fun ModeActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StatusBadgePill(
    isRecording: Boolean,
    isEncrypting: Boolean,
    elapsedSec: Long,
    label: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = when {
            isRecording -> Color(0xFFD32F2F)
            isEncrypting -> Color(0xFF1565C0)
            else -> Color.Black.copy(alpha = 0.7f)
        },
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (isRecording) Color.White else Color(0xFF4CD964))
            )
            Text(
                text = when {
                    isEncrypting -> "暗号化保存中..."
                    isRecording -> "REC ${formatCameraElapsed(elapsedSec)}"
                    else -> label
                },
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = Color.White
            )
        }
    }
}

@Composable
private fun HudIconAction(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(
                    when {
                        !enabled -> Color(0xFF22222C)
                        active -> ShortsCrimson
                        else -> Color(0xFF2B2B38)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (enabled) Color.White else Color(0xFF666677),
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) Color.White else Color(0xFF666677)
        )
    }
}

@Composable
private fun CameraSwitchRow(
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

internal fun formatCameraElapsed(sec: Long): String {
    val m = sec / 60
    val s = sec % 60
    return "%02d:%02d".format(m, s)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
