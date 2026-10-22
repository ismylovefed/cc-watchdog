package com.ccwatchdog.logging

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Сохраняет текст необработанного исключения в файл, чтобы после перезапуска показать его
 * в журнале обмена и включить в экспорт. Логи только локальные, никуда не отправляются.
 */
class CrashRecorder(private val file: File) {

    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                file.writeText("поток ${thread.name}\n$sw")
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Возвращает сохранённый сбой (первые строки) и удаляет файл. */
    fun takeLast(maxLines: Int = 25): String? {
        if (!file.exists()) return null
        val text = runCatching { file.readLines().take(maxLines).joinToString("\n") }.getOrNull()
        file.delete()
        return text
    }
}
