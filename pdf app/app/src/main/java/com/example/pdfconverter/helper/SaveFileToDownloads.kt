package com.example.pdfconverter.helper

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import okhttp3.ResponseBody
import java.io.File
import java.io.OutputStream

@RequiresApi(Build.VERSION_CODES.Q)
fun saveFileToDownloads(context: Context, desiredName: String, body: ResponseBody): File? {
    return try {
        val ext = desiredName.substringAfterLast('.', "").lowercase()
        val mimeType = when (ext) {
            "txt" -> "text/plain"
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "rtf" -> "application/rtf"
            "html" -> "text/html"
            else -> "application/octet-stream"
        }

        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, desiredName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
        }

        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return null

        resolver.openOutputStream(uri).use { stream: OutputStream? ->
            if (stream != null) {
                stream.write(body.bytes())
                stream.flush()
            } else return null
        }

        // Return File for compatibility with your FileProvider logic
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), desiredName)
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }
}
