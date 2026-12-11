package dev.boozie.archive.data

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the last crash (or caught background error) on the phone, so a crash
 * that can't be reproduced later can still be read in Settings and copied.
 * Nothing is sent anywhere: the member decides whether to share it.
 */
object CrashLog {
    private var file: File? = null
    private var version = "?"
    private val _report = MutableStateFlow<String?>(null)
    val report: StateFlow<String?> = _report.asStateFlow()

    fun init(context: Context) {
        val f = File(context.filesDir, "last-crash.txt")
        file = f
        version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
        _report.value = runCatching { f.takeIf { it.exists() }?.readText() }.getOrNull()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            write("Crash on thread ${thread.name}", error)
            previous?.uncaughtException(thread, error)
        }
    }

    /** A background job failed; the app carries on, but keep the trace. */
    fun caught(error: Throwable) {
        Log.e("Boozie", "Background job failed", error)
        write("Caught in the background (the app kept running)", error)
    }

    fun clear() {
        runCatching { file?.delete() }
        _report.value = null
    }

    private fun write(heading: String, error: Throwable) {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
        val text = "$heading\n$stamp · app $version · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}\n\n$trace"
        // Plain synchronous write: the process may be about to die.
        runCatching { file?.writeText(text) }
        _report.value = text
    }
}
