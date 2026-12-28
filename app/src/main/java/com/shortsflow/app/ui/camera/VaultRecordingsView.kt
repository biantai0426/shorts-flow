package com.shortsflow.app.ui.camera

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.shortsflow.app.camera.SfEncDataSource
import com.shortsflow.app.camera.VaultRecordingItem
import com.shortsflow.app.ui.theme.ShortsCrimson
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VaultRecordingsView(
    viewModel: CameraViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val prefs by viewModel.preferences.collectAsState()
    val recordings by viewModel.recordings.collectAsState()
    val feedback by viewModel.vaultFeedback.collectAsState()

    var biometricUnlocked by remember(prefs.vaultBiometricLockEnabled) {
        mutableStateOf(!prefs.vaultBiometricLockEnabled)
    }
    var biometricMessage by remember { mutableStateOf<String?>(null) }

    var playingItem by remember { mutableStateOf<VaultRecordingItem?>(null) }
    var customPlaybackPass by remember { mutableStateOf<String?>(null) }
    var promptCustomPassFor by remember { mutableStateOf<VaultRecordingItem?>(null) }
    var deletingItem by remember { mutableStateOf<VaultRecordingItem?>(null) }
    var exportingItem by remember { mutableStateOf<VaultRecordingItem?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri: Uri? ->
        val item = exportingItem
        exportingItem = null
        if (uri != null && item != null) {
            viewModel.exportRecording(item, uri)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshRecordings()
    }

    fun triggerBiometricAuth() {
        val activity = context.findFragmentActivity()
        if (activity == null) {
            biometricUnlocked = true
            return
        }
        val biometricManager = BiometricManager.from(activity)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val canAuth = biometricManager.canAuthenticate(authenticators)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            // Device has no biometric/PIN configured — allow access since passphrase already verified
            biometricUnlocked = true
            return
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("録画一覧のロック解除")
            .setSubtitle("暗号化された録画ライブラリを開くには認証してください")
            .setAllowedAuthenticators(authenticators)
            .build()
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    biometricUnlocked = true
                    biometricMessage = null
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    biometricMessage = errString.toString()
                }
            }
        )
        prompt.authenticate(promptInfo)
    }

    LaunchedEffect(biometricUnlocked) {
        if (!biometricUnlocked) {
            triggerBiometricAuth()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "戻る")
                }
                Text(
                    text = "暗号化録画一覧 (.sfenc)",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
            IconButton(onClick = { viewModel.refreshRecordings() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "更新")
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = Color(0xFF4CD964),
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "録画はギャラリー非表示のアプリ専用領域に XChaCha20-Poly1305 + Argon2id + X25519/ML-KEM-768 で保存され、再生時も平文ファイルを書き出さずメモリ上で復号再生します。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (feedback != null) {
            Surface(
                color = ShortsCrimson.copy(alpha = 0.2f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = feedback!!,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.clearVaultFeedback() }) {
                        Text("閉じる")
                    }
                }
            }
        }

        if (!biometricUnlocked) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fingerprint,
                        contentDescription = null,
                        tint = ShortsCrimson,
                        modifier = Modifier.size(56.dp)
                    )
                    Text("端末ロックで保護されています", style = MaterialTheme.typography.titleMedium)
                    if (!biometricMessage.isNullOrBlank()) {
                        Text(
                            text = biometricMessage!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Button(
                        onClick = { triggerBiometricAuth() },
                        colors = ButtonDefaults.buttonColors(containerColor = ShortsCrimson)
                    ) {
                        Text("生体認証 / 端末PINで解除")
                    }
                }
            }
        } else if (recordings.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暗号化された録画はまだありません",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(recordings, key = { it.filePath }) { item ->
                    VaultRecordingCard(
                        item = item,
                        onPlay = {
                            customPlaybackPass = null
                            playingItem = item
                        },
                        onPlayWithOtherPassphrase = {
                            promptCustomPassFor = item
                        },
                        onExport = {
                            exportingItem = item
                            val suggestedName = item.fileName.removeSuffix(".sfenc") + ".mp4"
                            exportLauncher.launch(suggestedName)
                        },
                        onDelete = { deletingItem = item }
                    )
                }
            }
        }
    }

    val activePlay = playingItem
    if (activePlay != null) {
        EncryptedVideoPlayerDialog(
            item = activePlay,
            passphraseProvider = {
                customPlaybackPass?.toCharArray()
                    ?: viewModel.controller.copySessionPassphraseOrNull()
                    ?: CharArray(0)
            },
            onDismiss = {
                playingItem = null
                customPlaybackPass = null
            }
        )
    }

    val customPassTarget = promptCustomPassFor
    if (customPassTarget != null) {
        var inputPass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { promptCustomPassFor = null },
            title = { Text("別のパスフレーズで復号再生") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "過去の別パスフレーズで暗号化された録画を再生する場合に入力してください。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = inputPass,
                        onValueChange = { inputPass = it },
                        label = { Text("パスフレーズ") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        customPlaybackPass = inputPass
                        promptCustomPassFor = null
                        playingItem = customPassTarget
                    },
                    enabled = inputPass.isNotEmpty()
                ) {
                    Text("復号して再生")
                }
            },
            dismissButton = {
                TextButton(onClick = { promptCustomPassFor = null }) {
                    Text("キャンセル")
                }
            }
        )
    }

    val toDelete = deletingItem
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { deletingItem = null },
            title = { Text("録画を削除しますか？") },
            text = { Text("${toDelete.fileName} を完全に削除します。元に戻せません。") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteRecording(toDelete)
                        deletingItem = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ShortsCrimson)
                ) {
                    Text("削除")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingItem = null }) {
                    Text("キャンセル")
                }
            }
        )
    }
}

@Composable
private fun VaultRecordingCard(
    item: VaultRecordingItem,
    onPlay: () -> Unit,
    onPlayWithOtherPassphrase: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val dateStr = remember(item.lastModifiedMs) {
        SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault()).format(Date(item.lastModifiedMs))
    }
    val sizeStr = remember(item.sizeBytes) {
        val mb = item.sizeBytes / (1024.0 * 1024.0)
        if (mb >= 1.0) "%.2f MB".format(mb) else "${item.sizeBytes / 1024} KB"
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = Color(0xFF64D2FF),
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.fileName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = "$dateStr ・ $sizeStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onPlay,
                    colors = ButtonDefaults.buttonColors(containerColor = ShortsCrimson),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("再生")
                }
                OutlinedButton(onClick = onExport) {
                    Icon(Icons.Rounded.Download, contentDescription = "書き出し", modifier = Modifier.size(18.dp))
                }
                OutlinedButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = "削除", modifier = Modifier.size(18.dp))
                }
            }

            TextButton(
                onClick = onPlayWithOtherPassphrase,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("別のパスフレーズで開く", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun EncryptedVideoPlayerDialog(
    item: VaultRecordingItem,
    passphraseProvider: () -> CharArray,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isBuffering by remember { mutableStateOf(true) }

    val dataSourceFactory = remember(item.filePath) {
        SfEncDataSource.Factory(File(item.filePath), passphraseProvider)
    }

    val exoPlayer = remember(item.filePath) {
        val file = File(item.filePath)
        val mediaSource = ProgressiveMediaSource.Factory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(Uri.fromFile(file)))
        ExoPlayer.Builder(context).build().apply {
            videoScalingMode = androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            setMediaSource(mediaSource)
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                }

                override fun onPlayerError(error: PlaybackException) {
                    isBuffering = false
                    errorMessage = error.cause?.message ?: error.message ?: "復号または再生に失敗しました"
                }
            })
            playWhenReady = true
            prepare()
        }
    }

    DisposableEffect(exoPlayer, dataSourceFactory) {
        onDispose {
            exoPlayer.release()
            dataSourceFactory.close()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .padding(bottom = 0.dp)
        ) {
            if (errorMessage != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "復号エラー",
                        style = MaterialTheme.typography.titleMedium,
                        color = ShortsCrimson
                    )
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White
                    )
                    Button(onClick = onDismiss) {
                        Text("閉じる")
                    }
                }
            } else {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 56.dp),
                    factory = { ctx ->
                        (android.view.LayoutInflater.from(ctx).inflate(
                            com.shortsflow.app.R.layout.vault_player_view,
                            null
                        ) as PlayerView).apply {
                            player = exoPlayer
                            useController = true
                            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    update = { view ->
                        if (view.player !== exoPlayer) {
                            view.player = exoPlayer
                        }
                    }
                )
                if (isBuffering) {
                    CircularProgressIndicator(
                        color = ShortsCrimson,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "メモリ復号再生: ${item.fileName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(50))
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "閉じる", tint = Color.White)
                }
            }
        }
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
