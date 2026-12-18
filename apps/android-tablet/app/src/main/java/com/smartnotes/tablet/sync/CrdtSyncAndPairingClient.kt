package com.smartnotes.tablet.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

@Serializable
data class IncomingPairingEnvelope(
    val type: String,
    val tool: String? = null,
    val color: String? = null,
    val base_width: Float? = null,
    val opacity: Float? = null,
    val active_layer_id: String? = null,
    val action: String? = null,
    val asset_id: String? = null,
    val auto_hide_tablet_chrome: Boolean? = null,
)

/**
 * Native Android OkHttp WebSocket client for:
 * 1. Offline-first Yjs binary CRDT delta sync (/ws/sync/:documentId)
 * 2. Live 2-Device Pairing (/ws/pair/:sessionId) for Companion Dock & Desktop Mirror.
 */
class CrdtSyncAndPairingClient(
    private val httpClient: OkHttpClient = OkHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var syncSocket: WebSocket? = null
    private var pairSocket: WebSocket? = null

    fun connectDocumentSync(
        wsBaseUrl: String,
        documentId: String,
        jwtToken: String,
        localStateVector: ByteArray,
        onRemoteDelta: (ByteArray) -> Unit,
    ) {
        val req = Request.Builder()
            .url("$wsBaseUrl/ws/sync/$documentId?token=$jwtToken")
            .build()

        syncSocket = httpClient.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    // Frame 0x01 = SYNC_STATE_VECTOR
                    val frame = ByteArray(1 + localStateVector.size)
                    frame[0] = 0x01
                    localStateVector.copyInto(frame, destinationOffset = 1)
                    webSocket.send(frame.toByteString())
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val raw = bytes.toByteArray()
                    if (raw.isEmpty()) return
                    if (raw[0].toInt() == 0x02) {
                        onRemoteDelta(raw.copyOfRange(1, raw.size))
                    }
                }
            },
        )
    }

    fun sendCrdtDeltaUpdate(updateBlob: ByteArray) {
        val frame = ByteArray(1 + updateBlob.size)
        frame[0] = 0x02 // WS_MSG_UPDATE
        updateBlob.copyInto(frame, destinationOffset = 1)
        syncSocket?.send(frame.toByteString())
    }

    fun connectPairingSession(
        wsBaseUrl: String,
        sessionId: String,
        jwtToken: String,
        onEnvelope: (IncomingPairingEnvelope) -> Unit,
    ) {
        val req = Request.Builder()
            .url("$wsBaseUrl/ws/pair/$sessionId?token=$jwtToken&role=tablet")
            .build()

        pairSocket = httpClient.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching { json.decodeFromString<IncomingPairingEnvelope>(text) }
                        .onSuccess(onEnvelope)
                }
            },
        )
    }

    fun broadcastLaserPointer(x: Float, y: Float, ttlMs: Int = 2000) {
        val payload = json.encodeToString(
            mapOf(
                "type" to "laser_pointer",
                "x" to x.toString(),
                "y" to y.toString(),
                "ttl_ms" to ttlMs.toString(),
            ),
        )
        pairSocket?.send(payload)
    }

    fun disconnectAll() {
        syncSocket?.close(1000, "client_shutdown")
        pairSocket?.close(1000, "client_shutdown")
    }
}
