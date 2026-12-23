package com.shortsflow.app.camera

import org.java_websocket.WebSocket
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.handshake.ServerHandshake
import org.java_websocket.server.WebSocketServer
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.URI

/**
 * Embedded LAN/tethering WebSocket server hosted by Broadcast Camera Mode for WebRTC signaling
 * and transparent remote control commands.
 */
class LocalSignalingServer(
    port: Int,
    private val onClientCountChanged: (Int) -> Unit,
    private val onClientConnected: (WebSocket) -> Unit,
    private val onMessageReceived: (WebSocket, JSONObject) -> Unit,
    private val onServerError: (String) -> Unit
) : WebSocketServer(InetSocketAddress(port)) {

    init {
        isReuseAddr = true
    }

    override fun onOpen(conn: WebSocket, handshake: ClientHandshake?) {
        onClientCountChanged(connections.size)
        onClientConnected(conn)
    }

    override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) {
        onClientCountChanged(connections.size)
    }

    override fun onMessage(conn: WebSocket, message: String?) {
        val text = message ?: return
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        onMessageReceived(conn, json)
    }

    override fun onError(conn: WebSocket?, ex: Exception?) {
        onServerError(ex?.message ?: "ローカル通信サーバーエラー")
    }

    override fun onStart() {
        connectionLostTimeout = 15
    }

    fun broadcastJson(json: JSONObject) {
        val payload = json.toString()
        runCatching { broadcast(payload) }
    }
}

/**
 * Local WebSocket client used by Client Mode to connect to Broadcast Camera Mode over LAN/tethering.
 */
class LocalSignalingClient(
    serverUri: URI,
    private val onConnected: () -> Unit,
    private val onDisconnected: (String?) -> Unit,
    private val onMessageReceived: (JSONObject) -> Unit
) : WebSocketClient(serverUri) {

    init {
        connectionLostTimeout = 15
    }

    override fun onOpen(handshakedata: ServerHandshake?) {
        onConnected()
    }

    override fun onMessage(message: String?) {
        val text = message ?: return
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        onMessageReceived(json)
    }

    override fun onClose(code: Int, reason: String?, remote: Boolean) {
        onDisconnected(reason?.takeIf { it.isNotBlank() })
    }

    override fun onError(ex: Exception?) {
        onDisconnected(ex?.message ?: "接続エラー")
    }
}
