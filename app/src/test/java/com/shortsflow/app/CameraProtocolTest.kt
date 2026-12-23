package com.shortsflow.app

import com.shortsflow.app.camera.CameraQuality
import com.shortsflow.app.camera.CameraStatusPayload
import com.shortsflow.app.camera.SignalingProtocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraProtocolTest {

    @Test
    fun normalizeWebSocketUrlHandlesBareIpPortAndSchemes() {
        assertEquals("ws://192.168.43.1:8765", SignalingProtocol.normalizeWebSocketUrl("192.168.43.1"))
        assertEquals("ws://192.168.43.1:9000", SignalingProtocol.normalizeWebSocketUrl("192.168.43.1:9000"))
        assertEquals("ws://192.168.43.1:8765", SignalingProtocol.normalizeWebSocketUrl("ws://192.168.43.1:8765"))
        assertEquals("ws://10.0.0.5:8765", SignalingProtocol.normalizeWebSocketUrl("http://10.0.0.5/path"))
        assertEquals("", SignalingProtocol.normalizeWebSocketUrl("   "))
    }

    @Test
    fun cameraStatusPayloadRoundTripsThroughJson() {
        val original = CameraStatusPayload(
            isFrontCamera = true,
            quality = CameraQuality.P1080,
            audioEnabled = true,
            lightEnabled = true,
            flashAllowed = false,
            lowLightBoost = true,
            isRecording = true,
            isEncrypting = false,
            recordingElapsedSec = 125L,
            connectedClients = 1,
            statusNote = "録画中"
        )
        val json = original.toJson()
        val parsed = CameraStatusPayload.fromJson(json)
        assertEquals(original, parsed)
    }

    @Test
    fun buildCommandAndSignalingMessagesSerializeCleanly() {
        val cmdJson = JSONObject(SignalingProtocol.buildCommand(SignalingProtocol.CMD_SET_QUALITY, "P720"))
        assertEquals(SignalingProtocol.TYPE_COMMAND, cmdJson.getString("type"))
        assertEquals(SignalingProtocol.CMD_SET_QUALITY, cmdJson.getString("action"))
        assertEquals("P720", cmdJson.getString("value"))

        val offerJson = JSONObject(SignalingProtocol.buildOffer("v=0..."))
        assertEquals(SignalingProtocol.TYPE_OFFER, offerJson.getString("type"))
        assertEquals("v=0...", offerJson.getString("sdp"))

        val iceJson = JSONObject(SignalingProtocol.buildIceCandidate("0", 0, "candidate:1"))
        assertEquals(SignalingProtocol.TYPE_ICE, iceJson.getString("type"))
        assertEquals("0", iceJson.getString("sdpMid"))
        assertEquals(0, iceJson.getInt("sdpMLineIndex"))
        assertEquals("candidate:1", iceJson.getString("candidate"))

        assertEquals(CameraQuality.P720, CameraQuality.fromNameOrDefault("unknown"))
        assertFalse(CameraStatusPayload().isRecording)
        assertTrue(CameraStatusPayload().flashAllowed)
    }
}
