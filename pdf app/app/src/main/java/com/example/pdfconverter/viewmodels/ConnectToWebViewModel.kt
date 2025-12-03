package com.example.pdfconverter.viewmodels

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.pdfconverter.apiInstance.RetrofitClient
import com.example.pdfconverter.helper.createFileFromUri
import com.example.pdfconverter.manager.SocketManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File

class ConnectToWebViewModel : ViewModel() {

    enum class ConnectionState {
        DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, ROOM_EXPIRED, WAITING_FOR_PEER
    }

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _buttonColor = MutableStateFlow("red")
    val buttonColor = _buttonColor.asStateFlow()

    private val _currentCode = MutableStateFlow<String?>(null)
    val currentCode = _currentCode.asStateFlow()

    private val _receivedAction = MutableStateFlow<Pair<String, String>?>(null)
    val receivedAction: StateFlow<Pair<String, String>?> = _receivedAction.asStateFlow()

    private var waitingJob: Job? = null

    // Timer state for the UI, reflecting the server's 60s timeout
    private val _reconnectCountdown = MutableStateFlow(0)
    val reconnectCountdown: StateFlow<Int> = _reconnectCountdown.asStateFlow()
    private var reconnectTimerJob: Job? = null

    private val _mergeDownloadRequests = MutableStateFlow<List<String>>(emptyList())
    val mergeDownloadRequests: StateFlow<List<String>> = _mergeDownloadRequests.asStateFlow()



    fun onServerFilesReceived(fileNames: List<String>) {
        Log.e("MERGE_DEBUG", "📩 onServerFilesReceived called with: $fileNames")
        _mergeDownloadRequests.tryEmit(fileNames)
    }

    fun onServerFileReceived(fileName: String) {
        _mergeDownloadRequests.value = emptyList()
    }


    fun connect(code: String) {
        if (code.isBlank()) {
            setState(ConnectionState.DISCONNECTED, "Invalid Code")
            return
        }

        _currentCode.value = code
        setState(ConnectionState.CONNECTING)

        SocketManager.init("http://192.168.100.121:9000")
        SocketManager.connect()

        SocketManager.onConnected {
            Log.i("ConnectVM", "✅ Connected to socket")
            setState(ConnectionState.WAITING_FOR_PEER)
            SocketManager.emitJoinCode(code)

            startWaitingForPeer()
            setupActionListeners()
        }

        SocketManager.onDisconnected {
            Log.w("ConnectVM", "⚠️ Disconnected from server")
            stopTimers()
            if (SocketManager.isPaired) {
                setState(ConnectionState.RECONNECTING)
            } else {
                setState(ConnectionState.DISCONNECTED)
            }
        }

        SocketManager.onReconnecting { attempt ->
            Log.i("ConnectVM", "🔁 Reconnect attempt #$attempt")
            if (_connectionState.value != ConnectionState.CONNECTED)
                setState(ConnectionState.RECONNECTING)
        }

        SocketManager.onReconnected {
            Log.i("ConnectVM", "🔄 Reconnected successfully")
            stopTimers()
            val codeValue = _currentCode.value
            if (!codeValue.isNullOrEmpty()) {
                SocketManager.emitJoinCode(codeValue)
            }
        }
    }

    private fun setupActionListeners() {
        SocketManager.onEvent("waiting_for_reconnection") {
            viewModelScope.launch {
                Log.w("ConnectVM", "⚠️ Peer disconnected, waiting for reconnection...")
                waitingJob?.cancel()
                setState(ConnectionState.RECONNECTING)
                startReconnectCountdown()
            }
        }

        SocketManager.onEvent("paired") {
            viewModelScope.launch {
                Log.i("ConnectVM", "🔗 Paired with web")
                stopTimers()
                setState(ConnectionState.CONNECTED)
            }
        }

        SocketManager.onEvent("roomClosed") {
            viewModelScope.launch {
                Log.e("ConnectVM", "⛔ Room expired")
                stopTimers()
                setState(ConnectionState.ROOM_EXPIRED)
                SocketManager.disconnect()
            }
        }

        SocketManager.onEvent("invalid_code") {
            viewModelScope.launch {
                Log.e("ConnectVM", "⛔ Invalid code received")
                stopTimers()
                setState(ConnectionState.ROOM_EXPIRED)
                SocketManager.disconnect()
            }
        }

        // Generic action handler: supports merge (fileNames[]) and single-file actions (fileName)
        SocketManager.onEvent("action") { args ->
            if (args.isEmpty() || args[0] !is JSONObject) return@onEvent
            val json = args[0] as JSONObject
            val action = json.optString("action")

            when (action) {
                "merge" -> {
                    val fileArray = json.optJSONArray("fileNames") ?: return@onEvent
                    val fileNames = (0 until fileArray.length()).map { i -> fileArray.getString(i) }

                    onServerFilesReceived(fileNames)

                    _receivedAction.value = Pair("merge", "")

                }


                "convert", "split" -> {
                    val fileName = json.optString("fileName")
                    if (fileName.isNotEmpty()) {
                        _receivedAction.value = Pair(action, fileName)
                    }
                }

                else -> {
                    Log.w("ConnectVM", "Unknown action: $action")
                }
            }
        }

        SocketManager.onEvent("processed_ready") { args ->
            if (args.isNotEmpty() && args[0] is JSONObject) {
                val jsonObject = args[0] as JSONObject
                val fileName = jsonObject.optString("fileName")
                if (fileName.isNotEmpty()) {
                    onServerFileReceived(fileName)
                }
            }
        }
    }

    // --- Timer code (unchanged) ---
    private fun startReconnectCountdown() {
        reconnectTimerJob?.cancel()
        reconnectTimerJob = viewModelScope.launch {
            var remaining = 60
            _reconnectCountdown.value = remaining
            while (remaining > 0 && _connectionState.value == ConnectionState.RECONNECTING) {
                delay(1000)
                remaining -= 1
                _reconnectCountdown.value = remaining
            }
            if (_connectionState.value == ConnectionState.RECONNECTING) {
                setState(ConnectionState.ROOM_EXPIRED)
                SocketManager.disconnect()
            }
        }
    }

    private fun startWaitingForPeer() {
        waitingJob?.cancel()
        waitingJob = viewModelScope.launch {
            val timeoutMillis = 60_000L
            val startTime = System.currentTimeMillis()
            while (System.currentTimeMillis() - startTime < timeoutMillis) {
                if (_connectionState.value == ConnectionState.CONNECTED) return@launch
                delay(1000)
            }
            setState(ConnectionState.ROOM_EXPIRED)
            SocketManager.disconnect()
            Log.w("ConnectVM", "⛔ Waiting for peer timed out")
        }
    }

    private fun stopTimers() {
        waitingJob?.cancel()
        reconnectTimerJob?.cancel()
        _reconnectCountdown.value = 0
    }

    fun disconnect() {
        stopTimers()
        SocketManager.disconnect()
        setState(ConnectionState.DISCONNECTED)
    }

    fun clearReceivedAction() {
        _receivedAction.value = null
    }

    private fun setState(state: ConnectionState, msg: String? = null) {
        _connectionState.value = state
        _buttonColor.value = when (state) {
            ConnectionState.CONNECTED -> "green"
            ConnectionState.RECONNECTING -> "orange"
            ConnectionState.CONNECTING,
            ConnectionState.WAITING_FOR_PEER -> "blue"
            ConnectionState.DISCONNECTED,
            ConnectionState.ROOM_EXPIRED -> "red"
        }
        msg?.let { Log.w("ConnectVM", it) }
    }

    // ================= FILE OPERATIONS =================

    fun webDownloadAndSaveFile(context: Context, fileName: String, onResult: (Uri?) -> Unit) {
        val code = _currentCode.value ?: return onResult(null)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val response = RetrofitClient.apiServiceWeb.downloadFile(code, fileName)
                if (!response.isSuccessful) return@launch withContext(Dispatchers.Main) { onResult(null) }
                val body = response.body() ?: return@launch withContext(Dispatchers.Main) { onResult(null) }

                // Make a unique filename to avoid conflicts
                val uniqueFileName = "${System.currentTimeMillis()}_$fileName"

                val fileUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val contentValues = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, uniqueFileName)
                        put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                    uri?.let { context.contentResolver.openOutputStream(it)?.use { output -> body.byteStream().copyTo(output) } }
                    uri
                } else {
                    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    val file = File(downloads, uniqueFileName)
                    body.byteStream().use { input -> file.outputStream().use { output -> input.copyTo(output) } }
                    FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                }

                withContext(Dispatchers.Main) { onResult(fileUri) }

            } catch (e: Exception) {
                Log.e("DownloadDebug", "Exception: ${e.message}", e)
                withContext(Dispatchers.Main) { onResult(null) }
            }
        }
    }


    fun uploadProcessedFile(context: Context, fileUri: Uri, fileName: String, onResult: (Boolean) -> Unit) {
        val code = _currentCode.value ?: return onResult(false)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = createFileFromUri(context, fileUri)
                val mimeType = context.contentResolver.getType(fileUri) ?: "application/octet-stream"
                val body = file.asRequestBody(mimeType.toMediaTypeOrNull())
                val part = MultipartBody.Part.createFormData("file", fileName, body)

                val response = RetrofitClient.apiServiceWeb.uploadProcessedFile(code, part)
                withContext(Dispatchers.Main) { onResult(response.isSuccessful) }
            } catch (e: Exception) {
                Log.e("UploadDebug", "Error uploading file: ${e.message}")
                withContext(Dispatchers.Main) { onResult(false) }
            }
        }
    }

}
