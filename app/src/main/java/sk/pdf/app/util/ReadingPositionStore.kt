// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.Context

/**
 * Remembers the page the user stopped at in each document, so reopening a PDF continues there.
 *
 * Documents are identified by [TtsProgressStore.documentKey] (content fingerprint), the same key
 * the read-aloud position uses. Stored in SharedPreferences, so "Clear cache" does not touch it.
 * Only the most recent [MAX_ENTRIES] documents are kept.
 */
class ReadingPositionStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("reading_position", Context.MODE_PRIVATE)

    /** Zero-based index of the last page the user was on, or null if unknown. */
    fun load(key: String): Int? =
        prefs.getString(key, null)?.substringBefore(':')?.toIntOrNull()

    fun save(key: String, pageIndex: Int) {
        val editor = prefs.edit()
        editor.putString(key, "$pageIndex:${System.currentTimeMillis()}")

        val all = prefs.all
        if (all.size >= MAX_ENTRIES) {
            all.entries
                .sortedBy { (it.value as? String)?.substringAfter(':', "")?.toLongOrNull() ?: 0L }
                .take(all.size - MAX_ENTRIES + TRIM_BATCH)
                .forEach { editor.remove(it.key) }
        }
        editor.apply()
    }

    private companion object {
        const val MAX_ENTRIES = 300
        const val TRIM_BATCH = 50
    }
}
