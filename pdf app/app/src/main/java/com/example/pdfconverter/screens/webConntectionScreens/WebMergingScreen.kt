package com.example.pdfconverter.screens.webConntectionScreens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import androidx.navigation.NavController
import com.example.pdfconverter.screens.overlay.ReconnectingOverlay
import com.example.pdfconverter.viewmodels.ConnectToWebViewModel
import com.example.pdfconverter.viewmodels.ConnectToWebViewModel.ConnectionState
import com.example.pdfconverter.viewmodels.PdfConverterViewModel
import com.example.pdfconverter.viewmodels.StateViewModel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@RequiresApi(Build.VERSION_CODES.Q)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebMergingScreen(
    navController: NavController,
    pdfConverterViewModel: PdfConverterViewModel,
    stateViewModel: StateViewModel,
    connectToWebViewModel: ConnectToWebViewModel,
    fileName: String // keep param for compatibility, but merge uses SharedFlow list
) {
    val context = LocalContext.current
    val connectionState by connectToWebViewModel.connectionState.collectAsState()
    val countdown by connectToWebViewModel.reconnectCountdown.collectAsState()
    val selectedUris by stateViewModel.selectedPdfUris.collectAsState()
    val mergedPdfUri by pdfConverterViewModel.mergedPdfUri.collectAsState()
    val loading by pdfConverterViewModel.isMerging.collectAsState()
    val receivedAction by connectToWebViewModel.receivedAction.collectAsState()
    val mergeDownloadRequests = connectToWebViewModel.mergeDownloadRequests
    val scope = rememberCoroutineScope()

    var outputFileName by remember { mutableStateOf("merged_output.pdf") }
    var downloadProgress by remember { mutableStateOf(0) }
    var totalDownloads by remember { mutableStateOf(0) }
    var isDownloading by remember { mutableStateOf(false) }

    val backgroundColor = Color(0xFFF5F5F5)
    val buttonColor = Color(0xFFD32F2F)

    // Handle single-file actions
    LaunchedEffect(receivedAction) {
        receivedAction?.let { (action, fname) ->
            when (action) {
                "convert" -> navController.navigate("webConvertScreen/$fname")
                "split" -> navController.navigate("webPdfSplitScreen/$fname")
                "merge" -> navController.navigate("webMergingScreen")
            }
            connectToWebViewModel.clearReceivedAction()
        }
    }

    LaunchedEffect(connectionState) {
        if (connectionState == ConnectionState.DISCONNECTED || connectionState == ConnectionState.ROOM_EXPIRED) {
            Toast.makeText(context, "Connection expired. Returning to Connect screen.", Toast.LENGTH_LONG).show()
            navController.navigate("webConnect") {
                popUpTo("webMergingScreen") { inclusive = true }
            }
        }
    }

    BackHandler {
        stateViewModel.clearSelectedPdfUris()
        navController.navigate("mainScreen")
    }

    LaunchedEffect(Unit) {
        mergeDownloadRequests.collectLatest { fileNames ->
            stateViewModel.clearSelectedPdfUris()
            if (fileNames.isEmpty()) return@collectLatest
            totalDownloads = fileNames.size
            downloadProgress = 0
            isDownloading = true

            fileNames.forEach { name ->
                connectToWebViewModel.webDownloadAndSaveFile(context, name) { uri ->
                    uri?.let { stateViewModel.addPdfUris(listOf(it)) }
                    downloadProgress += 1
                }
            }

            isDownloading = false
        }
    }

    // File picker for manual PDFs
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            val newUris = uris.filterNot { selectedUris.contains(it) }
            if (newUris.isEmpty()) {
                Toast.makeText(context, "Selected files are already added.", Toast.LENGTH_SHORT).show()
            } else {
                newUris.forEach { uri ->
                    try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                }
                stateViewModel.addPdfUris(newUris)
            }
        }
    )

    val selectInstruction = when {
        selectedUris.isEmpty() -> "Pick one or more PDF files to merge"
        selectedUris.size == 1 -> "You have 1 PDF — you can merge it or pick more"
        else -> "Ready to merge ${selectedUris.size} PDFs"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(text = "Merge PDFs", fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = Color.White, modifier = Modifier.padding(end = 40.dp))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        stateViewModel.clearSelectedPdfUris()
                        navController.navigate("mainScreen")
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = buttonColor)
            )
        },
        containerColor = backgroundColor
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Top, horizontalAlignment = Alignment.CenterHorizontally) {

                Text(text = selectInstruction, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.Black)
                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = { launcher.launch(arrayOf("application/pdf")) },
                    colors = ButtonDefaults.buttonColors(containerColor = buttonColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = if (selectedUris.isEmpty()) "Select PDF(s)" else "Add more PDFs", color = Color.White)
                }

                Spacer(modifier = Modifier.height(24.dp))

                if (isDownloading) {
                    Text("Downloading PDFs: $downloadProgress / $totalDownloads", fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    CircularProgressIndicator(color = buttonColor)
                    Spacer(modifier = Modifier.height(16.dp))
                }

                if (selectedUris.isNotEmpty()) {
                    Text(text = "Selected: ${selectedUris.size} PDF${if (selectedUris.size > 1) "s" else ""}", fontWeight = FontWeight.SemiBold, color = Color.Black)
                    Spacer(modifier = Modifier.height(8.dp))

                    Column(modifier = Modifier.fillMaxWidth()) {
                        selectedUris.forEach { uri ->
                            val name = DocumentFile.fromSingleUri(context, uri)?.name ?: uri.lastPathSegment ?: "Unknown File"
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { navController.navigate("view_pdf?uri=${Uri.encode(uri.toString())}") },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Description, contentDescription = null, tint = Color.Red)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(name, modifier = Modifier.weight(1f), color = Color.Black)
                                IconButton(onClick = { stateViewModel.removePdfUri(uri) }) { Icon(Icons.Default.Close, contentDescription = null, tint = Color.Red) }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    OutlinedTextField(value = outputFileName, onValueChange = { outputFileName = it }, label = { Text("Output File Name", color = Color.Black) }, modifier = Modifier.fillMaxWidth())

                    Spacer(modifier = Modifier.height(24.dp))

                    Button(
                        onClick = {
                            pdfConverterViewModel.webMergeAndUpload(
                                context,
                                selectedUris,
                                code = connectToWebViewModel.currentCode.value ?: ""
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = buttonColor),
                        modifier = Modifier.fillMaxWidth(),
                        enabled = selectedUris.isNotEmpty() && !loading && !isDownloading
                    ) {
                        Text(text = if (selectedUris.size == 1) "Merge 1 PDF" else "Merge ${selectedUris.size} PDFs", color = Color.White)
                    }
                }

                mergedPdfUri?.let { uri ->
                    val mergedFileName = DocumentFile.fromSingleUri(context, uri)?.name ?: "Merged PDF"
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), elevation = CardDefaults.cardElevation(defaultElevation = 8.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Description, contentDescription = "Merged PDF", tint = Color.Red)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(mergedFileName, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.Black)
                        }
                    }
                }

                if (loading) {
                    CircularProgressIndicator(color = buttonColor, modifier = Modifier.padding(16.dp).size(48.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            if (connectionState == ConnectionState.RECONNECTING) {
                ReconnectingOverlay(reconnectCountdown = countdown, onGoBackClicked = {
                    navController.navigate("webConnect")
                    connectToWebViewModel.disconnect()
                })
            }
        }
    }
}
