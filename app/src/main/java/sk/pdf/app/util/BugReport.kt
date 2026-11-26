// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import java.util.Locale
import sk.pdf.app.BuildConfig
import sk.pdf.app.R

/**
 * "Report a bug": opens a new GitHub issue in the browser with the app version and device
 * details already filled in. The app itself needs no network permission for this - the
 * browser does the work. No personal data and no file contents are included.
 */
object BugReport {

    const val ISSUES_URL = "https://github.com/MOD3123/PDF-android/issues/new"

    /** Technical details the maintainer needs to reproduce a problem. */
    fun deviceInfo(): String = buildString {
        appendLine("- App: PDF ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
        appendLine("- Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("- Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("- ABI: ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
        append("- Locale: ${Locale.getDefault().toLanguageTag()}")
    }

    /** At most this many characters of the stack trace go into the pre-filled issue (URL length limit). */
    private const val MAX_CRASH_CHARS = 1800

    fun issueBody(context: Context? = null): String = buildString {
        appendLine("**What happened?**")
        appendLine()
        appendLine()
        appendLine("**Steps to reproduce**")
        appendLine("1. ")
        appendLine("2. ")
        appendLine()
        appendLine("**Expected behaviour**")
        appendLine()
        appendLine()
        appendLine("---")
        appendLine("**App and device info**")
        append(deviceInfo())

        val crash = context?.let { CrashLogger.lastCrash(it) }
        if (crash != null) {
            appendLine()
            appendLine()
            appendLine("<details><summary>Last crash log</summary>")
            appendLine()
            appendLine("```")
            appendLine(crash.take(MAX_CRASH_CHARS).trimEnd())
            appendLine("```")
            append("</details>")
        }
    }

    fun issueUri(context: Context? = null): Uri =
        Uri.parse(ISSUES_URL).buildUpon()
            .appendQueryParameter("title", "[Bug] ")
            .appendQueryParameter("body", issueBody(context))
            .build()

    /** Opens the prefilled issue; if there is no browser, copies the report to the clipboard. */
    fun open(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, issueUri(context)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Bug report", issueBody(context)))
            Toast.makeText(context, context.getString(R.string.bug_report_copied), Toast.LENGTH_LONG).show()
        }
    }
}
