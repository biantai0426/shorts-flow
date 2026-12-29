package com.shortsflow.app.camera

import org.json.JSONObject

enum class CameraMode(val label: String) {
    NONE("待機中"),
    STANDALONE("カメラモード（単体）"),
    BROADCAST("カメラモード（配信）"),
    CLIENT("クライアントモード"),
    RECORDINGS("録画一覧")
}

enum class CameraQuality(
    val label: String,
    val width: Int,
    val height: Int,
    val bitrateBps: Int
) {
    P360("360p", 640, 360, 2_000_000),
    P480("480p", 854, 480, 4_000_000),
    P720("720p", 1280, 720, 8_000_000),
    P1080("1080p", 1920, 1080, 14_000_000);

    companion object {
        fun fromNameOrDefault(name: String?): CameraQuality =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: P720
    }
}

data class CameraStatusPayload(
    val isFrontCamera: Boolean = false,
    val quality: CameraQuality = CameraQuality.P720,
    val audioEnabled: Boolean = false,
    val lightEnabled: Boolean = false,
    val flashAllowed: Boolean = true,
    val lowLightBoost: Boolean = false,
    val isRecording: Boolean = false,
    val isEncrypting: Boolean = false,
    val recordingElapsedSec: Long = 0L,
    val connectedClients: Int = 0,
    val statusNote: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", SignalingProtocol.TYPE_STATUS)
        put("isFrontCamera", isFrontCamera)
        put("quality", quality.name)
        put("audioEnabled", audioEnabled)
        put("lightEnabled", lightEnabled)
        put("flashAllowed", flashAllowed)
        put("lowLightBoost", lowLightBoost)
        put("isRecording", isRecording)
        put("isEncrypting", isEncrypting)
        put("recordingElapsedSec", recordingElapsedSec)
        put("connectedClients", connectedClients)
        put("statusNote", statusNote)
    }

    companion object {
        fun fromJson(json: JSONObject): CameraStatusPayload = CameraStatusPayload(
            isFrontCamera = json.optBoolean("isFrontCamera", false),
            quality = CameraQuality.fromNameOrDefault(json.optString("quality")),
            audioEnabled = json.optBoolean("audioEnabled", false),
            lightEnabled = json.optBoolean("lightEnabled", false),
            flashAllowed = json.optBoolean("flashAllowed", true),
            lowLightBoost = json.optBoolean("lowLightBoost", false),
            isRecording = json.optBoolean("isRecording", false),
            isEncrypting = json.optBoolean("isEncrypting", false),
            recordingElapsedSec = json.optLong("recordingElapsedSec", 0L),
            connectedClients = json.optInt("connectedClients", 0),
            statusNote = json.optString("statusNote", "")
        )
    }
}

data class CameraMonitorUiState(
    val activeMode: CameraMode = CameraMode.NONE,
    val isSessionUnlocked: Boolean = false,
    val hasMasterPublicKey: Boolean = false,
    val serverEndpoints: List<String> = emptyList(),
    val serverPort: Int = SignalingProtocol.DEFAULT_PORT,
    val clientTargetAddress: String = "",
    val isClientConnected: Boolean = false,
    val isClientConnecting: Boolean = false,
    val clientAudioMuted: Boolean = true,
    val nightModeEnabled: Boolean = false,
    val frontLightBrightness: Float = 1.0f,
    val cameraStatus: CameraStatusPayload = CameraStatusPayload(),
    val lastSavedRecordingName: String? = null,
    val errorMessage: String? = null
)

data class VaultRecordingItem(
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

/**
 * JSON protocol for Local WebSocket signaling (SDP / ICE) and transparent remote camera controls.
 */
object SignalingProtocol {
    const val DEFAULT_PORT = 8765

    const val TYPE_STATUS = "status"
    const val TYPE_COMMAND = "command"
    const val TYPE_OFFER = "offer"
    const val TYPE_ANSWER = "answer"
    const val TYPE_ICE = "ice"

    const val CMD_SWITCH_CAMERA = "switch_camera"
    const val CMD_SET_QUALITY = "set_quality"
    const val CMD_SET_AUDIO = "set_audio"
    const val CMD_SET_LIGHT = "set_light"
    const val CMD_TOGGLE_LIGHT = "toggle_light"
    const val CMD_SET_LOW_LIGHT = "set_low_light"
    const val CMD_TOGGLE_RECORDING = "toggle_recording"
    const val CMD_SET_RECORDING = "set_recording"
    const val CMD_REQUEST_STATUS = "request_status"
    const val CMD_SHOW_NOTIFICATION = "show_notification"

    fun buildCommand(action: String, value: Any? = null): String = JSONObject().apply {
        put("type", TYPE_COMMAND)
        put("action", action)
        if (value != null) put("value", value)
    }.toString()

    fun buildOffer(sdp: String): String = JSONObject().apply {
        put("type", TYPE_OFFER)
        put("sdp", sdp)
    }.toString()

    fun buildAnswer(sdp: String): String = JSONObject().apply {
        put("type", TYPE_ANSWER)
        put("sdp", sdp)
    }.toString()

    fun buildIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String): String =
        JSONObject().apply {
            put("type", TYPE_ICE)
            put("sdpMid", sdpMid ?: "")
            put("sdpMLineIndex", sdpMLineIndex)
            put("candidate", candidate)
        }.toString()

    fun normalizeWebSocketUrl(rawInput: String, defaultPort: Int = DEFAULT_PORT): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""
        val withoutScheme = trimmed
            .removePrefix("ws://")
            .removePrefix("wss://")
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore("/")
        val withPort = if (withoutScheme.contains(":")) {
            withoutScheme
        } else {
            "$withoutScheme:$defaultPort"
        }
        return "ws://$withPort"
    }
}
