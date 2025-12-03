package com.example.pdfconverter.screens.webConntectionScreens

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.example.pdfconverter.screens.PortraitCaptureActivity
import com.example.pdfconverter.viewmodels.ConnectToWebViewModel
import com.example.pdfconverter.viewmodels.ConnectToWebViewModel.ConnectionState
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay


@SuppressLint("CoroutineCreationDuringComposition")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectToWebScreen(
    navController: NavController,
    connectToWebViewModel: ConnectToWebViewModel
) {
    var code by remember { mutableStateOf("") }
    val connectionState by connectToWebViewModel.connectionState.collectAsState()
    val buttonColor by connectToWebViewModel.buttonColor.collectAsState()
    val receivedAction by connectToWebViewModel.receivedAction.collectAsState()
    var shouldNavigateOn by remember { mutableStateOf(false) }

    // Collect the real-time reconnection countdown
    val reconnectCountdown by connectToWebViewModel.reconnectCountdown.collectAsState()

    val context = LocalContext.current


    // QR Scanner
    val barcodeLauncher = rememberLauncherForActivityResult(
        contract = ScanContract()
    ) { result ->
        if (result.contents != null) {
            val scannedCode = result.contents
            code = scannedCode
            connectToWebViewModel.connect(scannedCode)
            shouldNavigateOn = true
        } else {
            Toast.makeText(context, "Scan failed. Try again.", Toast.LENGTH_SHORT).show()
        }
    }

    // Navigate when connected
    LaunchedEffect(connectionState, shouldNavigateOn) {
        if (shouldNavigateOn && connectionState == ConnectionState.CONNECTED) {
            delay(1200)
            navController.navigate("mainScreen") {
                popUpTo("webConnect") { inclusive = true }
            }
        }
    }

    // Handle received actions from the web
    LaunchedEffect(receivedAction) {
        receivedAction?.let { (action, fileName) ->
            when (action) {
                "convert" -> navController.navigate("webConvertScreen/$fileName")
                "merge" -> navController.navigate("webMergingScreen")
                "split" -> navController.navigate("webPdfSplitScreen/$fileName")
            }
            connectToWebViewModel.clearReceivedAction()
        }
    }

    val buttonColorValue = when (buttonColor) {
        "green" -> Color(0xFF388E3C)
        "blue" -> Color(0xFF1976D2)
        "orange" -> Color(0xFFFFA000)
        else -> Color(0xFFD32F2F)
    }

    // Updated statusText to include the reconnection timer
    val statusText = when (connectionState) {
        ConnectionState.CONNECTED -> "Device connected ✅"
        ConnectionState.CONNECTING -> "Connecting..."
        ConnectionState.RECONNECTING ->
            if (reconnectCountdown > 0)
                "Reconnecting... Time remaining: ${reconnectCountdown}s"
            else
                "Reconnecting..."
        ConnectionState.ROOM_EXPIRED -> "Room expired ❌"
        ConnectionState.DISCONNECTED -> "Disconnected ⚠️"
        ConnectionState.WAITING_FOR_PEER -> "Waiting for device..."
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Connect to Web",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 60.dp)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navController.navigate("mainScreen") }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFFD32F2F))
            )
        },
        containerColor = Color.White
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text(
                text = "Enter the 6-digit connection code or scan QR",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFD32F2F)
            )

            OutlinedTextField(
                value = code,
                onValueChange = {
                    if (it.length <= 6 && it.all { ch -> ch.isDigit() }) {
                        code = it
                    }
                },
                label = { Text("Enter Code", color = Color.Gray) },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.Black,
                    unfocusedTextColor = Color.Black,
                    focusedLabelColor = Color.Black,
                    unfocusedLabelColor = Color.Black,
                    cursorColor = Color.Black,
                    focusedBorderColor = Color.Black,
                    unfocusedBorderColor = Color.Gray
                )
            )

            // Main connect/disconnect button
            Button(
                onClick = {
                    when (connectionState) {
                        ConnectionState.CONNECTED -> {
                            connectToWebViewModel.disconnect()
                            shouldNavigateOn = false
                        }
                        ConnectionState.RECONNECTING,
                        ConnectionState.CONNECTING,
                        ConnectionState.WAITING_FOR_PEER -> {
                            Toast.makeText(context, "Please wait...", Toast.LENGTH_SHORT).show()
                        }
                        else -> {
                            connectToWebViewModel.connect(code)
                            shouldNavigateOn = true
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = buttonColorValue,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                when (connectionState) {
                    ConnectionState.CONNECTING,
                    ConnectionState.RECONNECTING,
                    ConnectionState.WAITING_FOR_PEER -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                when (connectionState) {
                                    ConnectionState.CONNECTING -> "Connecting..."
                                    ConnectionState.RECONNECTING -> "Reconnecting..."
                                    ConnectionState.WAITING_FOR_PEER -> "Waiting for device..."
                                    else -> ""
                                },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    ConnectionState.CONNECTED -> Text(
                        "Disconnect",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )

                    else -> Text(
                        "Connect",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // QR Scan button
            Button(
                onClick = {
                    val options = ScanOptions().apply {
                        setPrompt("Scan QR code from web")
                        setBeepEnabled(true)
                        captureActivity = PortraitCaptureActivity::class.java
                    }
                    barcodeLauncher.launch(options)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1976D2),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                Text("Scan QR Code", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }

            // Status Info
            Column {
                Text(
                    text = statusText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = when (connectionState) {
                        ConnectionState.CONNECTED -> Color(0xFF388E3C)
                        ConnectionState.CONNECTING -> Color(0xFF1976D2)
                        ConnectionState.RECONNECTING -> Color(0xFFFFA000)
                        ConnectionState.WAITING_FOR_PEER -> Color(0xFFFFA000)
                        ConnectionState.ROOM_EXPIRED -> Color.Red
                        else -> Color.Gray
                    }
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Note: App automatically reconnects for 30s if connection drops. After that, you’ll need a new code.",
                    fontSize = 12.sp,
                    color = Color.Gray
                )
            }
        }
    }
}