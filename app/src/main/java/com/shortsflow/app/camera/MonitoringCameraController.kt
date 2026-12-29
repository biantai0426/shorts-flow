package com.shortsflow.app.camera

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.java_websocket.WebSocket
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.io.File
import java.net.URI

/**
 * Central orchestrator for ShortsFlow Monitoring Camera (Standalone, Broadcast, Client)
 * and RAM-only passphrase session management.
 */
class MonitoringCameraController(
    private val appContext: Context,
    val vaultRepository: VaultRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _uiState = MutableStateFlow(
        CameraMonitorUiState(
            hasMasterPublicKey = vaultRepository.masterPublicKey != null
        )
    )
    val uiState: StateFlow<CameraMonitorUiState> = _uiState.asStateFlow()

    private val _localVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val localVideoTrackFlow: StateFlow<VideoTrack?> = _localVideoTrack.asStateFlow()

    private val _remoteVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val remoteVideoTrackFlow: StateFlow<VideoTrack?> = _remoteVideoTrack.asStateFlow()

    private var remoteAudioTrack: AudioTrack? = null

    // Session passphrase held ONLY in RAM, wiped on lock/exit
    private var sessionPassphrase: CharArray? = null

    private var webRtcInitialized = false
    private var eglBase: EglBase? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null

    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var cameraCapturer: ShortsCamera2Capturer? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null

    private var signalingServer: LocalSignalingServer? = null
    private var activeClientSocket: WebSocket? = null
    private var broadcasterPeerConnection: PeerConnection? = null

    private var signalingClient: LocalSignalingClient? = null
    private var viewerPeerConnection: PeerConnection? = null

    private var mediaRecorder: EncryptedMediaRecorder? = null
    private var currentTempMp4: File? = null
    private var recordingTimerJob: Job? = null

    private val _currentQuality = MutableStateFlow(CameraQuality.P720)
    val currentQualityFlow: StateFlow<CameraQuality> = _currentQuality.asStateFlow()

    val eglBaseContext: EglBase.Context
        @Synchronized
        get() {
            ensureWebRtcInitialized()
            return eglBase!!.eglBaseContext
        }

    init {
        vaultRepository.cleanupLeftoverTempFiles()
    }

    @Synchronized
    fun unlockSession(passphrase: CharArray) {
        sessionPassphrase?.fill('\u0000')
        sessionPassphrase = passphrase.copyOf()
        _uiState.update { it.copy(isSessionUnlocked = true, errorMessage = null) }
    }

    @Synchronized
    fun lockSession() {
        stopActiveMode()
        sessionPassphrase?.fill('\u0000')
        sessionPassphrase = null
        _uiState.update {
            it.copy(
                isSessionUnlocked = false,
                activeMode = CameraMode.NONE,
                errorMessage = null
            )
        }
    }

    @Synchronized
    fun copySessionPassphraseOrNull(): CharArray? = sessionPassphrase?.copyOf()

    fun setFlashAllowed(allowed: Boolean) {
        _uiState.update { state ->
            val turnOffRearLight = !allowed && !state.cameraStatus.isFrontCamera && state.cameraStatus.lightEnabled
            if (turnOffRearLight) {
                cameraCapturer?.setTorchEnabled(false)
            }
            state.copy(
                cameraStatus = state.cameraStatus.copy(
                    flashAllowed = allowed,
                    lightEnabled = if (turnOffRearLight) false else state.cameraStatus.lightEnabled
                )
            )
        }
        broadcastStatusIfHosting()
    }

    fun setNightMode(enabled: Boolean) {
        _uiState.update { it.copy(nightModeEnabled = enabled) }
    }

    fun setFrontLightBrightness(brightness: Float) {
        _uiState.update { it.copy(frontLightBrightness = brightness.coerceIn(0.2f, 1.0f)) }
    }

    fun setClientAudioMuted(muted: Boolean) {
        _uiState.update { it.copy(clientAudioMuted = muted) }
        runCatching { remoteAudioTrack?.setEnabled(!muted) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun openRecordingsMode() {
        stopActiveMode()
        _uiState.update { it.copy(activeMode = CameraMode.RECORDINGS, errorMessage = null) }
    }

    fun openClientModeSetup() {
        if (_uiState.value.activeMode != CameraMode.CLIENT) {
            stopActiveMode()
            _uiState.update { it.copy(activeMode = CameraMode.CLIENT, errorMessage = null) }
        }
    }

    fun startStandaloneCamera() {
        startCameraInternal(broadcast = false)
    }

    fun startBroadcastCamera() {
        startCameraInternal(broadcast = true)
    }

    private fun startCameraInternal(broadcast: Boolean) {
        stopActiveMode()
        ensureWebRtcInitialized()

        val hasAudioPerm = ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val currentStatus = _uiState.value.cameraStatus
        val initialQuality = currentStatus.quality
        val initialFps = if (currentStatus.lowLightBoost) 15 else 30

        try {
            val factory = peerConnectionFactory!!
            val helper = SurfaceTextureHelper.create("SfCamTexture", eglBase!!.eglBaseContext)
            surfaceTextureHelper = helper

            val capturer = ShortsCamera2Capturer(appContext, initialFrontCamera = currentStatus.isFrontCamera)
            cameraCapturer = capturer

            val vSource = factory.createVideoSource(false)
            videoSource = vSource
            capturer.initialize(helper, appContext, vSource.capturerObserver)
            capturer.setLowLightBoost(currentStatus.lowLightBoost)
            capturer.startCapture(initialQuality.width, initialQuality.height, initialFps)

            val vTrack = factory.createVideoTrack("SF_LOCAL_VIDEO", vSource)
            vTrack.setEnabled(true)
            _localVideoTrack.value = vTrack

            if (hasAudioPerm) {
                val aSource = factory.createAudioSource(MediaConstraints())
                audioSource = aSource
                val aTrack = factory.createAudioTrack("SF_LOCAL_AUDIO", aSource)
                aTrack.setEnabled(currentStatus.audioEnabled)
                localAudioTrack = aTrack
            }

            val endpoints = if (broadcast) {
                startSignalingServerInternal()
                val ips = NetworkIpUtils.getLocalIpv4Addresses()
                ips.map { ip -> "ws://$ip:${SignalingProtocol.DEFAULT_PORT}" }
            } else {
                emptyList()
            }

            _uiState.update { state ->
                state.copy(
                    activeMode = if (broadcast) CameraMode.BROADCAST else CameraMode.STANDALONE,
                    serverEndpoints = endpoints,
                    nightModeEnabled = false,
                    cameraStatus = state.cameraStatus.copy(
                        isRecording = false,
                        isEncrypting = false,
                        recordingElapsedSec = 0L,
                        connectedClients = 0,
                        statusNote = if (broadcast) "クライアント接続待機中" else "単体カメラ稼働中"
                    ),
                    errorMessage = null
                )
            }

            updateForegroundNotification()
        } catch (t: Throwable) {
            stopActiveMode()
            _uiState.update { it.copy(errorMessage = "カメラの起動に失敗しました: ${t.message}") }
        }
    }

    private fun startSignalingServerInternal() {
        val server = LocalSignalingServer(
            port = SignalingProtocol.DEFAULT_PORT,
            onClientCountChanged = { count ->
                _uiState.update { state ->
                    state.copy(cameraStatus = state.cameraStatus.copy(connectedClients = count))
                }
            },
            onClientConnected = { socket ->
                activeClientSocket = socket
                runCatching { socket.send(_uiState.value.cameraStatus.toJson().toString()) }
                startBroadcasterPeerConnection(socket)
            },
            onMessageReceived = { socket, json ->
                handleBroadcasterMessage(socket, json)
            },
            onServerError = { msg ->
                _uiState.update { it.copy(errorMessage = msg) }
            }
        )
        signalingServer = server
        server.start()
    }

    private fun startBroadcasterPeerConnection(clientSocket: WebSocket) {
        broadcasterPeerConnection?.close()
        broadcasterPeerConnection = null

        val factory = peerConnectionFactory ?: return
        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }

        val pc = factory.createPeerConnection(rtcConfig, object : SimplePeerConnectionObserver() {
            override fun onIceCandidate(candidate: IceCandidate) {
                val msg = SignalingProtocol.buildIceCandidate(
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex,
                    candidate = candidate.sdp
                )
                runCatching { clientSocket.send(msg) }
            }
        }) ?: return

        broadcasterPeerConnection = pc
        _localVideoTrack.value?.let { pc.addTrack(it, listOf("SF_STREAM")) }
        localAudioTrack?.let { pc.addTrack(it, listOf("SF_STREAM")) }

        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
        }
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                pc.setLocalDescription(SimpleSdpObserver(), sdp)
                runCatching { clientSocket.send(SignalingProtocol.buildOffer(sdp.description)) }
            }
        }, constraints)
    }

    private fun handleBroadcasterMessage(socket: WebSocket, json: JSONObject) {
        when (json.optString("type")) {
            SignalingProtocol.TYPE_ANSWER -> {
                val sdp = json.optString("sdp")
                if (sdp.isNotBlank()) {
                    broadcasterPeerConnection?.setRemoteDescription(
                        SimpleSdpObserver(),
                        SessionDescription(SessionDescription.Type.ANSWER, sdp)
                    )
                }
            }

            SignalingProtocol.TYPE_ICE -> {
                val candidate = IceCandidate(
                    json.optString("sdpMid"),
                    json.optInt("sdpMLineIndex"),
                    json.optString("candidate")
                )
                broadcasterPeerConnection?.addIceCandidate(candidate)
            }

            SignalingProtocol.TYPE_COMMAND -> {
                val action = json.optString("action")
                executeCameraCommand(action, json.opt("value"))
                runCatching { socket.send(_uiState.value.cameraStatus.toJson().toString()) }
            }
        }
    }

    fun executeCameraCommand(action: String, value: Any? = null) {
        when (action) {
            SignalingProtocol.CMD_SWITCH_CAMERA -> {
                val nextFront = (value as? Boolean) ?: !_uiState.value.cameraStatus.isFrontCamera
                setFrontCamera(nextFront)
            }

            SignalingProtocol.CMD_SET_QUALITY -> {
                val q = CameraQuality.fromNameOrDefault(value?.toString())
                setCameraQuality(q)
            }

            SignalingProtocol.CMD_SET_AUDIO -> {
                val enabled = (value as? Boolean) ?: !_uiState.value.cameraStatus.audioEnabled
                setCameraAudioEnabled(enabled)
            }

            SignalingProtocol.CMD_SET_LIGHT -> {
                val enabled = (value as? Boolean) ?: !_uiState.value.cameraStatus.lightEnabled
                setCameraLightEnabled(enabled)
            }

            SignalingProtocol.CMD_TOGGLE_LIGHT -> {
                setCameraLightEnabled(!_uiState.value.cameraStatus.lightEnabled)
            }

            SignalingProtocol.CMD_SET_LOW_LIGHT -> {
                val enabled = (value as? Boolean) ?: !_uiState.value.cameraStatus.lowLightBoost
                setLowLightBoost(enabled)
            }

            SignalingProtocol.CMD_TOGGLE_RECORDING -> {
                if (_uiState.value.cameraStatus.isRecording) {
                    stopRecordingAndEncrypt()
                } else {
                    startRecording()
                }
            }

            SignalingProtocol.CMD_SET_RECORDING -> {
                val rec = (value as? Boolean) ?: false
                if (rec) startRecording() else stopRecordingAndEncrypt()
            }

            SignalingProtocol.CMD_REQUEST_STATUS -> {
                broadcastStatusIfHosting()
            }

            SignalingProtocol.CMD_SHOW_NOTIFICATION -> {
                CameraMonitorService.notifyFromClient(appContext)
            }
        }
    }

    fun setFrontCamera(front: Boolean) {
        if (_uiState.value.cameraStatus.isRecording) {
            _uiState.update { state ->
                state.copy(
                    cameraStatus = state.cameraStatus.copy(
                        statusNote = "録画中はカメラ切替できません（録画を停止してから切替してください）"
                    )
                )
            }
            broadcastStatusIfHosting()
            return
        }
        cameraCapturer?.switchCamera(front)
        _uiState.update { state ->
            // Turn off rear LED torch when switching to front camera
            val nextLight = if (front) false else state.cameraStatus.lightEnabled
            state.copy(
                cameraStatus = state.cameraStatus.copy(
                    isFrontCamera = front,
                    lightEnabled = nextLight,
                    statusNote = if (front) "内カメに切替" else "外カメに切替"
                )
            )
        }
        broadcastStatusIfHosting()
    }

    fun setCameraQuality(quality: CameraQuality) {
        if (_uiState.value.cameraStatus.isRecording) {
            _uiState.update { state ->
                state.copy(
                    cameraStatus = state.cameraStatus.copy(
                        statusNote = "録画中は画質変更できません（録画を停止してから変更してください）"
                    )
                )
            }
            broadcastStatusIfHosting()
            return
        }
        val fps = if (_uiState.value.cameraStatus.lowLightBoost) 15 else 30
        cameraCapturer?.changeCaptureFormat(quality.width, quality.height, fps)
        _uiState.update { state ->
            state.copy(
                cameraStatus = state.cameraStatus.copy(
                    quality = quality,
                    statusNote = "画質を ${quality.label} に変更"
                )
            )
        }
        broadcastStatusIfHosting()
    }

    fun setCameraAudioEnabled(enabled: Boolean) {
        val hasAudioPerm = ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val actual = enabled && hasAudioPerm
        localAudioTrack?.setEnabled(actual)
        _uiState.update { state ->
            state.copy(
                cameraStatus = state.cameraStatus.copy(
                    audioEnabled = actual,
                    statusNote = if (actual) "音声 ON" else "音声 OFF"
                )
            )
        }
        updateForegroundNotification()
        broadcastStatusIfHosting()
    }

    fun setCameraLightEnabled(enabled: Boolean) {
        val status = _uiState.value.cameraStatus
        if (enabled && !status.isFrontCamera && !status.flashAllowed) {
            _uiState.update { state ->
                state.copy(
                    cameraStatus = state.cameraStatus.copy(
                        lightEnabled = false,
                        statusNote = "外カメのフラッシュは設定でOFFになっています"
                    )
                )
            }
            broadcastStatusIfHosting()
            return
        }

        if (!status.isFrontCamera) {
            cameraCapturer?.setTorchEnabled(enabled)
            CameraMonitorService.cancelFrontScreenLightNotification(appContext)
        } else {
            // Front camera uses standard visible white screen light in CameraBroadcasterScreen
            cameraCapturer?.setTorchEnabled(false)
            if (enabled) {
                CameraMonitorService.notifyFrontScreenLightOn(appContext, status.isRecording)
            } else {
                CameraMonitorService.cancelFrontScreenLightNotification(appContext)
            }
        }

        _uiState.update { state ->
            val note = when {
                !enabled -> "ライト OFF"
                status.isFrontCamera -> "内カメ白い画面ライト ON（ステータス通知送信）"
                else -> "外カメLEDフラッシュ ON"
            }
            state.copy(
                cameraStatus = state.cameraStatus.copy(
                    lightEnabled = enabled,
                    statusNote = note
                )
            )
        }
        broadcastStatusIfHosting()
    }

    fun setLowLightBoost(enabled: Boolean) {
        cameraCapturer?.setLowLightBoost(enabled)
        _uiState.update { state ->
            state.copy(
                cameraStatus = state.cameraStatus.copy(
                    lowLightBoost = enabled,
                    statusNote = if (enabled) "暗所ブースト ON (高露出 + 15fps)" else "暗所ブースト OFF"
                )
            )
        }
        broadcastStatusIfHosting()
    }

    fun startRecording() {
        val status = _uiState.value.cameraStatus
        if (status.isRecording || status.isEncrypting) return
        val capturer = cameraCapturer ?: return
        if (sessionPassphrase == null) {
            _uiState.update { it.copy(errorMessage = "録画暗号化用のパスフレーズが未ロック解除です") }
            return
        }

        val hasAudioPerm = ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        scope.launch(Dispatchers.IO) {
            var recorder: EncryptedMediaRecorder? = null
            var tmpFile: File? = null
            try {
                val createdTmp = vaultRepository.createTempRecordingFile()
                tmpFile = createdTmp
                val recConfig = capturer.resolveRecordingConfig(
                    preferredWidth = status.quality.width,
                    preferredHeight = status.quality.height
                )
                val fps = if (status.lowLightBoost) 15 else 30
                val newRecorder = EncryptedMediaRecorder(
                    context = appContext,
                    outputMp4File = createdTmp,
                    width = recConfig.width,
                    height = recConfig.height,
                    bitrateBps = status.quality.bitrateBps,
                    fps = fps,
                    orientationHint = recConfig.orientationHint,
                    recordAudio = status.audioEnabled && hasAudioPerm
                )
                recorder = newRecorder
                val recSurface = newRecorder.prepare()

                val attached = capturer.setRecordingSurfaceSync(recSurface)
                if (!attached) {
                    newRecorder.abortAndRelease()
                    _uiState.update { it.copy(errorMessage = "カメラの録画セッション切替に失敗しました") }
                    return@launch
                }

                newRecorder.startRecording()
                currentTempMp4 = createdTmp
                mediaRecorder = newRecorder

                _uiState.update { state ->
                    state.copy(
                        cameraStatus = state.cameraStatus.copy(
                            isRecording = true,
                            recordingElapsedSec = 0L,
                            statusNote = "高画質録画中 (${recConfig.width}x${recConfig.height})..."
                        )
                    )
                }
                updateForegroundNotification()
                broadcastStatusIfHosting()

                recordingTimerJob?.cancel()
                recordingTimerJob = scope.launch {
                    var sec = 0L
                    while (isActive && _uiState.value.cameraStatus.isRecording) {
                        delay(1000L)
                        sec += 1L
                        _uiState.update { state ->
                            state.copy(
                                cameraStatus = state.cameraStatus.copy(recordingElapsedSec = sec)
                            )
                        }
                        updateForegroundNotification()
                        broadcastStatusIfHosting()
                    }
                }
            } catch (t: Throwable) {
                capturer.setRecordingSurfaceSync(null)
                recorder?.abortAndRelease()
                tmpFile?.delete()
                _uiState.update { it.copy(errorMessage = "録画の開始に失敗しました: ${t.message}") }
            }
        }
    }

    fun stopRecordingAndEncrypt() {
        val recorder = mediaRecorder ?: return
        val tmpFile = currentTempMp4
        mediaRecorder = null
        currentTempMp4 = null
        recordingTimerJob?.cancel()
        recordingTimerJob = null

        _uiState.update { state ->
            state.copy(
                cameraStatus = state.cameraStatus.copy(
                    isRecording = false,
                    isEncrypting = true,
                    statusNote = "録画をハイブリッド暗号化中..."
                )
            )
        }
        updateForegroundNotification()
        broadcastStatusIfHosting()

        val passCopy = copySessionPassphraseOrNull()
        val capturer = cameraCapturer
        val currentQuality = currentQualityFlow.value
        scope.launch(Dispatchers.IO) {
            try {
                // CRITICAL: detach recording Surface from Camera2 BEFORE stopping MediaRecorder
                capturer?.setRecordingSurfaceSync(null)
                val finalized = recorder.stopAndFinalize()
                if (finalized && tmpFile != null && passCopy != null) {
                    val saved = vaultRepository.encryptAndSaveRecording(tmpFile, passCopy, currentQuality)
                    _uiState.update { state ->
                        state.copy(
                            lastSavedRecordingName = saved.fileName,
                            cameraStatus = state.cameraStatus.copy(
                                isEncrypting = false,
                                recordingElapsedSec = 0L,
                                statusNote = "暗号化保存完了: ${saved.fileName}"
                            )
                        )
                    }
                } else {
                    tmpFile?.delete()
                    _uiState.update { state ->
                        state.copy(
                            cameraStatus = state.cameraStatus.copy(
                                isEncrypting = false,
                                recordingElapsedSec = 0L,
                                statusNote = "録画が短すぎるため保存をスキップしました"
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                tmpFile?.delete()
                _uiState.update { state ->
                    state.copy(
                        cameraStatus = state.cameraStatus.copy(
                            isEncrypting = false,
                            recordingElapsedSec = 0L,
                            statusNote = "暗号化保存エラー"
                        ),
                        errorMessage = "録画の暗号化保存に失敗しました: ${t.message}"
                    )
                }
            } finally {
                passCopy?.fill('\u0000')
                broadcastStatusIfHosting()
            }
        }
    }

    // --- Client Mode ---

    fun connectClient(rawAddress: String) {
        val wsUrl = SignalingProtocol.normalizeWebSocketUrl(rawAddress)
        if (wsUrl.isBlank()) {
            _uiState.update { it.copy(errorMessage = "カメラ端末のIPアドレスを入力してください") }
            return
        }

        disconnectClientOnly()
        ensureWebRtcInitialized()

        _uiState.update {
            it.copy(
                activeMode = CameraMode.CLIENT,
                clientTargetAddress = rawAddress.trim(),
                isClientConnecting = true,
                isClientConnected = false,
                errorMessage = null
            )
        }

        try {
            val client = LocalSignalingClient(
                serverUri = URI(wsUrl),
                onConnected = {
                    _uiState.update {
                        it.copy(
                            isClientConnecting = false,
                            isClientConnected = true,
                            errorMessage = null
                        )
                    }
                    sendRawToCamera(SignalingProtocol.buildCommand(SignalingProtocol.CMD_REQUEST_STATUS))
                },
                onDisconnected = { reason ->
                    _remoteVideoTrack.value = null
                    remoteAudioTrack = null
                    runCatching { viewerPeerConnection?.close() }
                    viewerPeerConnection = null
                    _uiState.update { state ->
                        state.copy(
                            isClientConnecting = false,
                            isClientConnected = false,
                            errorMessage = reason?.let { "カメラとの接続が切れました: $it" }
                        )
                    }
                },
                onMessageReceived = { json ->
                    handleClientMessage(json)
                }
            )
            signalingClient = client
            client.connect()
        } catch (t: Throwable) {
            _uiState.update {
                it.copy(
                    isClientConnecting = false,
                    isClientConnected = false,
                    errorMessage = "接続に失敗しました: ${t.message}"
                )
            }
        }
    }

    private fun handleClientMessage(json: JSONObject) {
        when (json.optString("type")) {
            SignalingProtocol.TYPE_STATUS -> {
                val status = CameraStatusPayload.fromJson(json)
                _uiState.update { it.copy(cameraStatus = status) }
            }

            SignalingProtocol.TYPE_OFFER -> {
                val sdp = json.optString("sdp")
                if (sdp.isNotBlank()) {
                    setupViewerPeerConnectionAndAnswer(sdp)
                }
            }

            SignalingProtocol.TYPE_ICE -> {
                val candidate = IceCandidate(
                    json.optString("sdpMid"),
                    json.optInt("sdpMLineIndex"),
                    json.optString("candidate")
                )
                viewerPeerConnection?.addIceCandidate(candidate)
            }
        }
    }

    private fun setupViewerPeerConnectionAndAnswer(offerSdp: String) {
        viewerPeerConnection?.close()
        viewerPeerConnection = null

        val factory = peerConnectionFactory ?: return
        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }

        val pc = factory.createPeerConnection(rtcConfig, object : SimplePeerConnectionObserver() {
            override fun onIceCandidate(candidate: IceCandidate) {
                val msg = SignalingProtocol.buildIceCandidate(
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex,
                    candidate = candidate.sdp
                )
                sendRawToCamera(msg)
            }

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track()
                when (track) {
                    is VideoTrack -> {
                        track.setEnabled(true)
                        _remoteVideoTrack.value = track
                    }
                    is AudioTrack -> {
                        remoteAudioTrack = track
                        track.setEnabled(!_uiState.value.clientAudioMuted)
                    }
                }
            }

            override fun onAddStream(stream: MediaStream) {
                stream.videoTracks?.firstOrNull()?.let { track ->
                    track.setEnabled(true)
                    _remoteVideoTrack.value = track
                }
                stream.audioTracks?.firstOrNull()?.let { track ->
                    remoteAudioTrack = track
                    track.setEnabled(!_uiState.value.clientAudioMuted)
                }
            }
        }) ?: return

        viewerPeerConnection = pc
        pc.setRemoteDescription(
            object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    val constraints = MediaConstraints().apply {
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    }
                    pc.createAnswer(object : SimpleSdpObserver() {
                        override fun onCreateSuccess(answer: SessionDescription) {
                            pc.setLocalDescription(SimpleSdpObserver(), answer)
                            sendRawToCamera(SignalingProtocol.buildAnswer(answer.description))
                        }
                    }, constraints)
                }
            },
            SessionDescription(SessionDescription.Type.OFFER, offerSdp)
        )
    }

    fun sendSwitchCamera() {
        val nextFront = !_uiState.value.cameraStatus.isFrontCamera
        sendRawToCamera(SignalingProtocol.buildCommand(SignalingProtocol.CMD_SWITCH_CAMERA, nextFront))
    }

    fun sendSetQuality(quality: CameraQuality) {
        sendRawToCamera(SignalingProtocol.buildCommand(SignalingProtocol.CMD_SET_QUALITY, quality.name))
    }

    fun sendToggleCameraAudio() {
        val next = !_uiState.value.cameraStatus.audioEnabled
        sendRawToCamera(SignalingProtocol.buildCommand(SignalingProtocol.CMD_SET_AUDIO, next))
    }

    fun sendToggleLight() {
        val status = _uiState.value.cameraStatus
        // Respect client-side & camera-side flash safety toggle on rear camera
        if (!status.lightEnabled && !status.isFrontCamera && !status.flashAllowed) {
            _uiState.update { it.copy(errorMessage = "外カメのフラッシュは設定で無効になっています") }
            return
        }
        sendRawToCamera(SignalingProtocol.buildCommand(SignalingProtocol.CMD_TOGGLE_LIGHT))
    }

    fun sendToggleLowLightBoost() {
        val next = !_uiState.value.cameraStatus.lowLightBoost
        sendRawToCamera(SignalingProtocol.buildCommand(SignalingProtocol.CMD_SET_LOW_LIGHT, next))
    }

    fun sendToggleRecording() {
        sendRawToCamera(SignalingProtocol.buildCommand(SignalingProtocol.CMD_TOGGLE_RECORDING))
    }

    /**
     * Tell the connected camera device to post a notification on its own screen.
     */
    fun sendShowNotification() {
        sendRawToCamera(SignalingProtocol.buildCommand(SignalingProtocol.CMD_SHOW_NOTIFICATION))
    }

    /**
     * Hardware Volume Up while connected as a client: toggle remote recording.
     */
    fun handleClientVolumeUp() {
        if (_uiState.value.activeMode == CameraMode.CLIENT && _uiState.value.isClientConnected) {
            sendToggleRecording()
        }
    }

    /**
     * Hardware Volume Down while connected as a client: make the camera device show a notification.
     */
    fun handleClientVolumeDown() {
        if (_uiState.value.activeMode == CameraMode.CLIENT && _uiState.value.isClientConnected) {
            sendShowNotification()
        }
    }

    private fun sendRawToCamera(text: String) {
        val client = signalingClient ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (client.isOpen) client.send(text)
            }
        }
    }

    private fun broadcastStatusIfHosting() {
        if (_uiState.value.activeMode == CameraMode.BROADCAST) {
            signalingServer?.broadcastJson(_uiState.value.cameraStatus.toJson())
        }
    }

    private fun updateForegroundNotification() {
        val state = _uiState.value
        val mode = state.activeMode
        if (mode == CameraMode.STANDALONE || mode == CameraMode.BROADCAST) {
            CameraMonitorService.startOrUpdate(
                context = appContext,
                isRecording = state.cameraStatus.isRecording,
                isBroadcast = mode == CameraMode.BROADCAST,
                includeAudio = state.cameraStatus.audioEnabled,
                elapsedSec = state.cameraStatus.recordingElapsedSec
            )
        } else {
            CameraMonitorService.stop(appContext)
        }
    }

    fun disconnectClientOnly() {
        runCatching { signalingClient?.close() }
        signalingClient = null
        runCatching { viewerPeerConnection?.close() }
        viewerPeerConnection = null
        _remoteVideoTrack.value = null
        remoteAudioTrack = null
        _uiState.update {
            it.copy(isClientConnected = false, isClientConnecting = false)
        }
    }

    fun stopActiveMode() {
        val wasRecording = _uiState.value.cameraStatus.isRecording && mediaRecorder != null
        recordingTimerJob?.cancel()
        recordingTimerJob = null

        // Stop Camera2 first if we are tearing down the whole mode so MediaRecorder's Surface is cleanly idle
        if (wasRecording) {
            cameraCapturer?.let { runCatching { it.dispose() } }
            cameraCapturer = null
            stopRecordingAndEncrypt()
        }

        disconnectClientOnly()

        runCatching { broadcasterPeerConnection?.close() }
        broadcasterPeerConnection = null
        activeClientSocket = null

        runCatching { signalingServer?.stop(500) }
        signalingServer = null

        _localVideoTrack.value?.let { track ->
            runCatching { track.dispose() }
        }
        _localVideoTrack.value = null

        localAudioTrack?.let { runCatching { it.dispose() } }
        localAudioTrack = null

        cameraCapturer?.let { runCatching { it.dispose() } }
        cameraCapturer = null

        videoSource?.let { runCatching { it.dispose() } }
        videoSource = null

        audioSource?.let { runCatching { it.dispose() } }
        audioSource = null

        surfaceTextureHelper?.let { runCatching { it.dispose() } }
        surfaceTextureHelper = null

        CameraMonitorService.stop(appContext)

        _uiState.update { state ->
            state.copy(
                activeMode = CameraMode.NONE,
                serverEndpoints = emptyList(),
                nightModeEnabled = false,
                cameraStatus = state.cameraStatus.copy(
                    lightEnabled = false,
                    isRecording = false,
                    recordingElapsedSec = 0L,
                    connectedClients = 0,
                    statusNote = ""
                )
            )
        }
    }

    @Synchronized
    private fun ensureWebRtcInitialized() {
        if (webRtcInitialized) return
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        val egl = EglBase.create()
        eglBase = egl
        val encoderFactory = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(egl.eglBaseContext)
        peerConnectionFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
        webRtcInitialized = true
    }

    private open class SimplePeerConnectionObserver : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidate(candidate: IceCandidate) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
        override fun onTrack(transceiver: RtpTransceiver?) = Unit
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }
}
