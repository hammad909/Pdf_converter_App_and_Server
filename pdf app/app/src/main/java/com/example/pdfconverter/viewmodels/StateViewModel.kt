package com.example.pdfconverter.viewmodels

import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModel
import com.example.pdfconverter.dataClasses.PageGroup
import com.example.pdfconverter.dataClasses.TempGroup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.plus

class StateViewModel: ViewModel(){


    private val _selectedPdfUri = MutableStateFlow<Uri?>(null)
    val selectedPdfUri: StateFlow<Uri?> = _selectedPdfUri

    private val _selectedPdfFileName = MutableStateFlow<String?>(null)
    val selectedPdfFileName: StateFlow<String?> = _selectedPdfFileName

    private val _selectedPdfUris = MutableStateFlow<List<Uri>>(emptyList())
    val selectedPdfUris: StateFlow<List<Uri>> = _selectedPdfUris

    private val _availableFormats = MutableStateFlow<List<String>>(emptyList())
    val availableFormats: StateFlow<List<String>> = _availableFormats

    fun removePdfUri(uri: Uri) {
        _selectedPdfUris.value = _selectedPdfUris.value.toMutableList().apply { remove(uri) }
    }

    fun addPdfUris(newUris: List<Uri>) {
        val updated = (_selectedPdfUris.value + newUris).distinct()
        _selectedPdfUris.value = updated
    }

    fun clearSelectedPdfUris() {
        _selectedPdfUris.value = emptyList()
    }

    fun setSelectedPdf(uri: Uri, name: String) {
        _selectedPdfUri.value = uri
        _selectedPdfFileName.value = name
    }

    fun clearSelectedPdf() {
        _selectedPdfUri.value = null
        _selectedPdfFileName.value = null
    }

    fun addSinglePdfUri(newUri: Uri) {
        val updated = (this.selectedPdfUris.value + newUri).distinct()
        this._selectedPdfUris.value = updated
    }


    fun setAvailableFormats(formats: List<String>) {
        _availableFormats.value = formats
    }

    // ---------------- Download counter ----------------
    private val _downloadTotal = MutableStateFlow(0)
    val downloadTotal: StateFlow<Int> = _downloadTotal

    private val _downloadCompleted = MutableStateFlow(0)
    val downloadCompleted: StateFlow<Int> = _downloadCompleted

    private val _isDownloading = MutableStateFlow(false)
    val isDownloading: StateFlow<Boolean> = _isDownloading
    // ---------------------------------------------------

    // ----------------- Download helpers -----------------
    fun setDownloading(downloading: Boolean) {
        _isDownloading.value = downloading
    }

    fun setDownloadProgress(total: Int, done: Int) {
        _downloadTotal.value = total
        _downloadCompleted.value = done
    }

    fun resetDownloadProgress() {
        _downloadTotal.value = 0
        _downloadCompleted.value = 0
    }
    // -------------------------------------------------
}