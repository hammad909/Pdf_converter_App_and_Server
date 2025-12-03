package com.example.pdfconverter.manager

import android.util.Log
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONObject

object SocketManager {
    private var socket: Socket? = null
    private const val TAG = "SocketManager"

    var isPaired: Boolean = false
        private set

    // New flag to suppress automatic reconnection attempts after a terminal event (room closed/invalid code)
    private var isTerminalDisconnect: Boolean = false

    fun init(serverUrl: String) {
        socket?.disconnect()
        socket = null
        isPaired = false
        isTerminalDisconnect = false // Reset on initialization

        val opts = IO.Options().apply {
            transports = arrayOf("polling")
            reconnection = true // Keep this true to handle unexpected network drops
            reconnectionAttempts = 15
            reconnectionDelay = 2000
        }

        socket = IO.socket(serverUrl, opts)

        socket?.apply {
            on(Socket.EVENT_CONNECT) {
                Log.i(TAG, "🟢 Connected to server")
                isTerminalDisconnect = false // Reset on successful connect
            }

            on(Socket.EVENT_DISCONNECT) { args ->
                Log.w(TAG, "⚠️ Disconnected: ${args.joinToString()}")
                if (!isTerminalDisconnect) {
                    isPaired = false
                }
            }

            on(Socket.EVENT_CONNECT_ERROR) { args ->
                Log.e(TAG, "❌ Connection error: ${args.joinToString()}")
                isPaired = false
            }

            on("reconnect_attempt") { args ->
                val attempt = args.firstOrNull()?.toString()?.toIntOrNull() ?: "?"
                Log.i(TAG, "🔁 Reconnecting attempt $attempt")
            }

            on("reconnect") {
                Log.i(TAG, "🔄 Reconnected successfully")
            }

            on("reconnect_failed") {
                Log.e(TAG, "❌ Failed to reconnect after max attempts")
            }

            // SERVER EVENTS
            on("paired") {
                Log.i(TAG, "✅ Paired with peer")
                isPaired = true
            }

            on("waiting_for_reconnection") {
                Log.w(TAG, "⏳ Waiting for peer to reconnect")
                isPaired = false
            }

            on("roomClosed") { args ->
                val reason = if (args.isNotEmpty() && args[0] is JSONObject) (args[0] as JSONObject).optString("reason", "unknown") else "unknown"
                Log.e(TAG, "❌ Room closed by server (Reason: $reason)")
                isPaired = false
                isTerminalDisconnect = true // THIS IS THE FIX: Set terminal flag
            }

            on("invalid_code") {
                Log.e(TAG, "❌ Invalid code, cannot join room")
                isPaired = false
                isTerminalDisconnect = true // THIS IS THE FIX: Set terminal flag
            }

            on("file_ready") { args ->
                Log.i(TAG, "📄 File ready for processing: ${args.joinToString()}")
            }

            on("processed_ready") { args ->
                Log.i(TAG, "✅ Processed file ready: ${args.joinToString()}")
            }
        }
    }

    fun connect() {
        isTerminalDisconnect = false // Reset before connecting
        socket?.connect()
    }

    fun disconnect() {
        isTerminalDisconnect = true // Assume user-initiated disconnect is terminal
        socket?.disconnect()
        isPaired = false
    }

    /**
     * Emits the 'join_code' event with the room code and role to the Socket.IO server.
     * This is used for initial connection and re-establishing presence after a successful reconnect.
     */
    fun emitJoinCode(code: String) {
        if (socket?.connected() == true) {
            val data = JSONObject().apply {
                put("code", code)
                put("role", "mobile")
            }
            socket?.emit("join_code", data)
            Log.d(TAG, "Attempting to join room with code: $code")
        } else {
            Log.e(TAG, "Socket not connected. Cannot emit join code.")
        }
    }

    fun onEvent(event: String, callback: (Array<Any>) -> Unit) {
        socket?.on(event) { args -> callback(args) }
    }

    fun onConnected(callback: () -> Unit) {
        socket?.on(Socket.EVENT_CONNECT) { callback() }
    }

    fun onDisconnected(callback: () -> Unit) {
        socket?.on(Socket.EVENT_DISCONNECT) { callback() }
    }

    fun onReconnecting(callback: (Int) -> Unit) {
        socket?.on("reconnect_attempt") { args ->
            val attempt = args.firstOrNull()?.toString()?.toIntOrNull() ?: -1
            if (!isTerminalDisconnect) {
                callback(attempt)
            }
        }
    }

    fun onReconnected(callback: () -> Unit) {
        socket?.on("reconnect") { callback() }
    }
}