package com.nuvio.app.features.reports

import android.content.Context
import android.os.Build
import com.nuvio.app.core.build.AppVersionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Crash reports: when the app crashes, what happened is written to the phone, and the next time
 * the app starts it's sent to the owner (saved on the backup service and emailed).
 */
object CrashReports {
    private const val FILE = "kk_last_crash.txt"
    private var file: File? = null

    fun install(context: Context) {
        val crashFile = File(context.applicationContext.filesDir, FILE)
        file = crashFile
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                crashFile.writeText(
                    buildString {
                        append("The app crashed.\n")
                        append("When: ").append(java.util.Date()).append('\n')
                        append("App version: ").append(AppVersionConfig.VERSION_NAME).append('\n')
                        append("Phone: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                            .append(" (Android ").append(Build.VERSION.RELEASE).append(")\n")
                        append("Thread: ").append(thread.name).append("\n\n")
                        append(trace.take(60_000))
                    }
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Sends a crash saved last time (once the phone is linked to the backup), then forgets it. */
    fun sendPending() {
        val crashFile = file ?: return
        if (!crashFile.exists()) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            // Give the app a moment to start and link to the backup.
            delay(15_000)
            repeat(3) { attempt ->
                val text = runCatching { crashFile.readText() }.getOrNull() ?: return@launch
                val sent = ProblemReports.send("crash", "", text).isSuccess
                if (sent) {
                    crashFile.delete()
                    return@launch
                }
                delay(60_000L * (attempt + 1))
            }
        }
    }
}
