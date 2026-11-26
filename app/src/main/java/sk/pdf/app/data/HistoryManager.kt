// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import androidx.annotation.StringRes
import sk.pdf.app.R
import sk.pdf.app.util.AppStrings

/**
 * Represents a single history entry for an operation.
 */
data class HistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val operationType: OperationType,
    val operationName: String,
    val timestamp: Long = System.currentTimeMillis(),
    val inputFileName: String?,
    val outputFileUri: String?,
    val outputFileUris: List<String> = emptyList(),
    val outputFileName: String?,
    val status: OperationStatus = OperationStatus.SUCCESS,
    val details: String? = null,
    val isImageOutput: Boolean = false  // True if the output is an image (for PDF to Image, Image Tools)
) {
    val formattedTimestamp: String
        get() {
            val sdf = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault())
            return sdf.format(Date(timestamp))
        }
    
    val relativeTime: String
        get() {
            val now = System.currentTimeMillis()
            val diff = now - timestamp
            return when {
                diff < 60_000 -> AppStrings.get(R.string.time_just_now)
                diff < 3600_000 -> AppStrings.get(R.string.time_minutes_ago, diff / 60_000)
                diff < 86400_000 -> AppStrings.get(R.string.time_hours_ago, diff / 3600_000)
                diff < 604800_000 -> AppStrings.get(R.string.time_days_ago, diff / 86400_000)
                else -> formattedTimestamp
            }
        }
    
    /**
     * Check if output file is an image based on file extension or operation type.
     */
    val isImage: Boolean
        get() = isImageOutput || 
                operationType == OperationType.PDF_TO_IMAGE ||
                operationType == OperationType.IMAGE_TOOLS ||
                outputFileName?.let { 
                    it.endsWith(".jpg", true) || 
                    it.endsWith(".jpeg", true) || 
                    it.endsWith(".png", true) ||
                    it.endsWith(".webp", true)
                } == true
}

/**
 * Types of operations tracked in history.
 */
enum class OperationType(@StringRes val displayNameRes: Int, val icon: String) {
    MERGE(R.string.op_merge, "merge_type"),
    SPLIT(R.string.op_split, "call_split"),
    COMPRESS(R.string.op_compress, "compress"),
    CONVERT(R.string.op_convert, "transform"),
    PDF_TO_IMAGE(R.string.op_pdf_to_image, "image"),
    EXTRACT(R.string.op_extract, "content_cut"),
    ROTATE(R.string.op_rotate, "rotate_right"),
    ADD_PASSWORD(R.string.op_add_password, "lock"),
    REMOVE_PASSWORD(R.string.op_remove_password, "lock_open"),
    METADATA(R.string.op_metadata, "info"),
    PAGE_NUMBER(R.string.op_page_number, "format_list_numbered"),
    ORGANIZE(R.string.op_organize, "reorder"),
    UNLOCK(R.string.op_unlock, "lock_open"),
    REPAIR(R.string.op_repair, "build"),
    HTML_TO_PDF(R.string.op_html_to_pdf, "code"),
    EXTRACT_TEXT(R.string.op_extract_text, "text_snippet"),
    WATERMARK(R.string.op_watermark, "water_drop"),
    FLATTEN(R.string.op_flatten, "layers_clear"),
    SIGN(R.string.op_sign, "draw"),
    FILL_FORMS(R.string.op_fill_forms, "edit_note"),
    ANNOTATE(R.string.op_annotate, "edit"),
    IMAGE_TOOLS(R.string.op_image_tools, "photo"),
    REORDER(R.string.op_reorder, "swap_vert"),
    OPEN_PDF(R.string.op_open_pdf, "picture_as_pdf"),
    VIEW_DOC(R.string.op_view_doc, "description"),
    DOC_TO_PDF(R.string.op_doc_to_pdf, "picture_as_pdf"),
    BLANK_PDF(R.string.op_blank_pdf, "note_add"),
    PDF_TO_WORD(R.string.op_pdf_to_word, "description"),
    OTHER(R.string.op_other, "more_horiz")
}

/**
 * Status of an operation.
 */
enum class OperationStatus {
    SUCCESS,
    FAILED,
    CANCELLED
}

/**
 * Manages operation history storage and retrieval.
 * Uses SharedPreferences for lightweight persistence.
 */
object HistoryManager {
    private const val PREFS_NAME = "pdf_history"
    private const val KEY_HISTORY = "operation_history"
    private const val MAX_HISTORY_ENTRIES = 100
    
    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    
    /**
     * Add a new entry to history.
     */
    suspend fun addEntry(context: Context, entry: HistoryEntry) = withContext(Dispatchers.IO) {
        val history = getHistory(context).toMutableList()
        history.add(0, entry) // Add at beginning (newest first)
        
        // Trim if necessary
        while (history.size > MAX_HISTORY_ENTRIES) {
            history.removeAt(history.lastIndex)
        }
        
        saveHistory(context, history)
    }
    
    /**
     * Record a successful operation.
     */
    suspend fun recordSuccess(
        context: Context,
        operationType: OperationType,
        inputFileName: String? = null,
        outputFileUri: Uri? = null,
        outputFileUris: List<Uri> = emptyList(),
        outputFileName: String? = null,
        details: String? = null,
        isImageOutput: Boolean = false
    ) {
        val uriStrings = outputFileUris.map { it.toString() }
        val primaryOutputUri = outputFileUri?.toString() ?: uriStrings.firstOrNull()
        addEntry(context, HistoryEntry(
            operationType = operationType,
            operationName = AppStrings.get(operationType.displayNameRes),
            inputFileName = inputFileName,
            outputFileUri = primaryOutputUri,
            outputFileUris = uriStrings,
            outputFileName = outputFileName,
            status = OperationStatus.SUCCESS,
            details = details,
            isImageOutput = isImageOutput
        ))
    }
    
    /**
     * Record a failed operation.
     */
    suspend fun recordFailure(
        context: Context,
        operationType: OperationType,
        inputFileName: String? = null,
        errorMessage: String? = null
    ) {
        addEntry(context, HistoryEntry(
            operationType = operationType,
            operationName = AppStrings.get(operationType.displayNameRes),
            inputFileName = inputFileName,
            outputFileUri = null,
            outputFileName = null,
            status = OperationStatus.FAILED,
            details = errorMessage
        ))
    }
    
    /**
     * Get all history entries.
     */
    suspend fun getHistory(context: Context): List<HistoryEntry> = withContext(Dispatchers.IO) {
        try {
            val prefs = getPrefs(context)
            val json = prefs.getString(KEY_HISTORY, null) ?: return@withContext emptyList()
            val jsonArray = JSONArray(json)
            
            val entries = mutableListOf<HistoryEntry>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                entries.add(parseEntry(obj))
            }
            entries
        } catch (e: Exception) {
            emptyList()
        }
    }
    
    /**
     * Clear all history.
     */
    suspend fun clearHistory(context: Context) = withContext(Dispatchers.IO) {
        getPrefs(context).edit().remove(KEY_HISTORY).apply()
    }
    
    /**
     * Delete a specific entry.
     */
    suspend fun deleteEntry(context: Context, entryId: String) = withContext(Dispatchers.IO) {
        val history = getHistory(context).filter { it.id != entryId }
        saveHistory(context, history)
    }
    
    /**
     * Get history filtered by operation type.
     */
    suspend fun getHistoryByType(context: Context, type: OperationType): List<HistoryEntry> {
        return getHistory(context).filter { it.operationType == type }
    }
    
    /**
     * Get recent history (last N entries).
     */
    suspend fun getRecentHistory(context: Context, limit: Int = 10): List<HistoryEntry> {
        return getHistory(context).take(limit)
    }
    
    private fun saveHistory(context: Context, history: List<HistoryEntry>) {
        val jsonArray = JSONArray()
        history.forEach { entry ->
            jsonArray.put(entryToJson(entry))
        }
        getPrefs(context).edit().putString(KEY_HISTORY, jsonArray.toString()).apply()
    }
    
    private fun entryToJson(entry: HistoryEntry): JSONObject {
        return JSONObject().apply {
            put("id", entry.id)
            put("operationType", entry.operationType.name)
            put("operationName", entry.operationName)
            put("timestamp", entry.timestamp)
            put("inputFileName", entry.inputFileName ?: JSONObject.NULL)
            put("outputFileUri", entry.outputFileUri ?: JSONObject.NULL)
            put("outputFileUris", JSONArray(entry.outputFileUris))
            put("outputFileName", entry.outputFileName ?: JSONObject.NULL)
            put("status", entry.status.name)
            put("details", entry.details ?: JSONObject.NULL)
            put("isImageOutput", entry.isImageOutput)
        }
    }
    
    private fun parseEntry(obj: JSONObject): HistoryEntry {
        return HistoryEntry(
            id = obj.optString("id", UUID.randomUUID().toString()),
            operationType = try {
                OperationType.valueOf(obj.getString("operationType"))
            } catch (e: Exception) {
                OperationType.OTHER
            },
            operationName = obj.getString("operationName"),
            timestamp = obj.getLong("timestamp"),
            inputFileName = obj.optString("inputFileName").takeIf { it.isNotEmpty() && it != "null" },
            outputFileUri = obj.optString("outputFileUri").takeIf { it.isNotEmpty() && it != "null" },
            outputFileUris = parseOutputUris(obj),
            outputFileName = obj.optString("outputFileName").takeIf { it.isNotEmpty() && it != "null" },
            status = try {
                OperationStatus.valueOf(obj.getString("status"))
            } catch (e: Exception) {
                OperationStatus.SUCCESS
            },
            details = obj.optString("details").takeIf { it.isNotEmpty() && it != "null" },
            isImageOutput = obj.optBoolean("isImageOutput", false)
        )
    }

    private fun parseOutputUris(obj: JSONObject): List<String> {
        val urisArray = obj.optJSONArray("outputFileUris")
        if (urisArray != null) {
            val uris = mutableListOf<String>()
            for (i in 0 until urisArray.length()) {
                val value = urisArray.optString(i)
                if (value.isNotEmpty() && value != "null") {
                    uris.add(value)
                }
            }
            if (uris.isNotEmpty()) return uris
        }

        val fallback = obj.optString("outputFileUri")
        return if (fallback.isNotEmpty() && fallback != "null") listOf(fallback) else emptyList()
    }
}
