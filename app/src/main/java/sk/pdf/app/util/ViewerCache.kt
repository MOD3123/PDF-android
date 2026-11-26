// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Copies a document into the app cache and returns a file:// URI for the viewers.
 * Picker/SAF URIs lose their permission quickly, and copying also keeps viewers away from
 * the user's original file. Returns null when the source can't be read.
 */
suspend fun copyDocumentToViewerCache(context: Context, uri: Uri, fileName: String?): Uri? =
    withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, "viewer_cache").apply { mkdirs() }
            val ext = fileName?.substringAfterLast('.', "")?.lowercase()
                ?.takeIf { it == "pdf" || it == "docx" || it == "doc" } ?: "pdf"
            val prefix = if (ext == "pdf") "pdf" else "doc"
            val target = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            } ?: return@withContext null
            Uri.fromFile(target)
        } catch (e: Exception) {
            android.util.Log.e("ViewerCache", "Failed to copy URI to cache", e)
            null
        }
    }
