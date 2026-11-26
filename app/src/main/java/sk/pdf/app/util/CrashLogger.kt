// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import sk.pdf.app.BuildConfig

/**
 * Saves the stack trace of the last crash to a file in the app's private storage, so it can be
 * attached to a bug report ([BugReport]). Nothing is sent anywhere: the file stays on the device
 * until the user chooses to report a bug (and even then the report opens in the browser, where
 * the user can read and edit it before submitting).
 */
object CrashLogger {

    private const val FILE_NAME = "last_crash.txt"
    private const val MAX_BYTES = 64 * 1024

    /** Call once from Application.onCreate(). The previous handler still runs afterwards. */
    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                write(appContext, thread, throwable)
            } catch (e: Throwable) {
                Log.e("CrashLogger", "Could not save crash log", e)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun write(context: Context, thread: Thread, throwable: Throwable) {
        val trace = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        val text = buildString {
            appendLine("Time: $time")
            appendLine("App: ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(trace)
        }.take(MAX_BYTES)
        file(context).writeText(text)
    }

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    /** Text of the last saved crash, or null if the app has not crashed since the file was cleared. */
    fun lastCrash(context: Context): String? =
        try {
            file(context).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }

    fun clear(context: Context) {
        try {
            file(context).delete()
        } catch (_: Exception) {
        }
    }
}
