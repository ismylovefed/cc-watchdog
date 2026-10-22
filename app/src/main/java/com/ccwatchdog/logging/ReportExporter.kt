package com.ccwatchdog.logging

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/**
 * Экспорт текстовых отчётов без системного окна выбора файла:
 * на головных устройствах (Teyes) DocumentsUI может отсутствовать, и SAF-диалог роняет приложение.
 */
object ReportExporter {

    /** Сохраняет в «Загрузки/CCWatchdog» (API 29+, без разрешений) или в папку приложения (API < 29). Возвращает путь для показа. */
    fun saveToDownloads(context: Context, fileName: String, text: String, mime: String = "text/plain"): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/CCWatchdog")
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore не создал файл")
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("нет потока записи")
            return "Загрузки/CCWatchdog/$fileName"
        }
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "exports").apply { mkdirs() }
        val f = File(dir, fileName).apply { writeBytes(bytes) }
        return f.absolutePath
    }

    /** Интент «Отправить» с файлом через FileProvider (Telegram, почта и т. п.). */
    fun shareIntent(context: Context, fileName: String, text: String, mime: String = "text/plain", title: String = "Отправить журнал"): Intent {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, fileName).apply { writeText(text, Charsets.UTF_8) }
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
