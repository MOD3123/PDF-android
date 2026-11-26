// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Remembers, per document, where text-to-speech stopped reading (page + sentence).
 *
 * - Stored in SharedPreferences (app data, NOT the cache dir), so "Clear cache" never touches it.
 * - Documents are identified by a fingerprint of their content ([documentKey]), not by their URI,
 *   so the position is still found when the same file is opened through a different URI / path.
 */
class TtsProgressStore(context: Context) {

    data class Progress(val page: Int, val sentence: Int)

    private val prefs = context.applicationContext
        .getSharedPreferences("tts_progress", Context.MODE_PRIVATE)

    fun load(key: String): Progress? {
        val parts = prefs.getString(key, null)?.split(':') ?: return null
        val page = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val sentence = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return Progress(page, sentence)
    }

    fun save(key: String, page: Int, sentence: Int) {
        prefs.edit().putString(key, "$page:$sentence").apply()
    }

    fun clear(key: String) {
        prefs.edit().remove(key).apply()
    }

    private val langPrefs = context.applicationContext
        .getSharedPreferences("tts_language", Context.MODE_PRIVATE)

    /** Reading language the user picked for this document, or null if never chosen. */
    fun loadLanguage(key: String): java.util.Locale? =
        langPrefs.getString(key, null)?.takeIf { it.isNotBlank() }
            ?.let { java.util.Locale.forLanguageTag(it) }

    fun saveLanguage(key: String, locale: java.util.Locale) {
        langPrefs.edit().putString(key, locale.toLanguageTag()).apply()
    }

    companion object {
        private const val SAMPLE = 64 * 1024

        /**
         * Stable id of the document: SHA-256 over its size + first and last 64 KB.
         * Falls back to the URI string if the file cannot be read.
         */
        suspend fun documentKey(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    FileInputStream(afd.fileDescriptor).channel.use { ch ->
                        val base = afd.startOffset
                        val len = if (afd.length >= 0) afd.length else ch.size() - base
                        val md = MessageDigest.getInstance("SHA-256")
                        md.update(len.toString().toByteArray())
                        fun readAt(offset: Long, size: Int) {
                            val buf = java.nio.ByteBuffer.allocate(size)
                            ch.position(base + offset)
                            while (buf.hasRemaining() && ch.read(buf) > 0) { /* fill */ }
                            md.update(buf.array(), 0, buf.position())
                        }
                        readAt(0, minOf(SAMPLE.toLong(), len).toInt())
                        if (len > SAMPLE) readAt(maxOf(len - SAMPLE, SAMPLE.toLong()), minOf(SAMPLE.toLong(), len - SAMPLE).toInt())
                        "doc_" + md.digest().joinToString("") { "%02x".format(it) }
                    }
                } ?: uri.toString()
            } catch (_: Exception) {
                uri.toString()
            }
        }
    }
}
