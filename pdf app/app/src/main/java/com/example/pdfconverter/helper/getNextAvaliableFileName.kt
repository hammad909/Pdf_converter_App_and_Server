package com.example.pdfconverter.helper

import android.os.Environment

fun getNextAvailableFileName(extension: String): String {
    val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val baseName = "conv"

    if (!downloadsDir.exists()) downloadsDir.mkdirs()

    val pattern = Regex("^${Regex.escape(baseName)}_(\\d+)(\\..+)?$")

    val usedNumbers = downloadsDir.listFiles()
        ?.mapNotNull { file ->
            pattern.find(file.name)?.groupValues?.get(1)?.toIntOrNull()
        } ?: emptyList()

    val nextNumber = if (usedNumbers.isEmpty()) 1 else (usedNumbers.maxOrNull()!! + 1)

    val ext = if (extension.startsWith(".")) extension else if (extension.isNotBlank()) ".$extension" else ""

    return "${baseName}_${nextNumber}$ext"
}



