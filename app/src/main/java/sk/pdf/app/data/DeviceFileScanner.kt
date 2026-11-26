// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.data

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Finds every PDF and Word document on the device - internal storage plus SD cards / USB
 * volumes - by walking the file system. Requires "All files access" (API 30+) or
 * READ_EXTERNAL_STORAGE (older versions); without it the walk simply finds nothing.
 *
 * The last result is kept in memory so switching tabs does not trigger a new scan.
 */
object DeviceFileScanner {

    data class DeviceFile(
        val path: String,
        val name: String,
        val size: Long,
        val modified: Long,
        /** Folder relative to the storage volume root, e.g. "/Download". */
        val folder: String,
        val isRemovable: Boolean,
        val isPdf: Boolean
    )

    private val EXTENSIONS = setOf("pdf", "docx", "doc")
    private const val MAX_DEPTH = 24

    @Volatile
    private var cache: List<DeviceFile>? = null

    fun cached(): List<DeviceFile>? = cache

    fun invalidate() {
        cache = null
    }

    @Suppress("DEPRECATION")
    /** Storage volume roots paired with "is removable" (SD card / USB). Primary storage first. */
    fun storageRoots(context: Context): List<Pair<File, Boolean>> {
        val roots = LinkedHashMap<String, Pair<File, Boolean>>()

        fun add(dir: File, removable: Boolean) {
            val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (key !in roots) roots[key] = dir to removable
        }

        add(Environment.getExternalStorageDirectory(), false)

        // App-specific dirs exist on every mounted volume; the part before /Android/data is the root.
        context.getExternalFilesDirs(null)?.filterNotNull()?.forEach { dir ->
            val path = dir.absolutePath
            val idx = path.indexOf("/Android/data")
            if (idx > 0) add(File(path.substring(0, idx)), true)
        }
        return roots.values.toList()
    }

    suspend fun scan(context: Context, force: Boolean = false): List<DeviceFile> =
        withContext(Dispatchers.IO) {
            if (!force) cache?.let { return@withContext it }

            val found = ArrayList<DeviceFile>()
            for ((root, removable) in storageRoots(context)) {
                if (!root.exists() || !root.canRead()) continue
                val rootPath = root.absolutePath

                val walker = root.walkTopDown()
                    .maxDepth(MAX_DEPTH)
                    .onEnter { dir -> dir == root || shouldEnter(root, dir) }

                for (file in walker) {
                    currentCoroutineContext().ensureActive()
                    if (!file.isFile) continue
                    val name = file.name
                    if (name.startsWith(".") || name.startsWith("~$")) continue
                    val ext = file.extension.lowercase()
                    if (ext !in EXTENSIONS) continue
                    val size = file.length()
                    if (size <= 0L) continue

                    val folder = file.parentFile?.absolutePath
                        ?.removePrefix(rootPath)
                        ?.ifEmpty { "/" }
                        ?: "/"

                    found.add(
                        DeviceFile(
                            path = file.absolutePath,
                            name = name,
                            size = size,
                            modified = file.lastModified(),
                            folder = folder,
                            isRemovable = removable,
                            isPdf = ext == "pdf"
                        )
                    )
                }
            }

            val result = found.distinctBy { it.path }.sortedByDescending { it.modified }
            cache = result
            result
        }

    /** Skips hidden folders and Android/ (app-private data, not readable on API 33+ anyway). */
    private fun shouldEnter(root: File, dir: File): Boolean {
        val name = dir.name
        if (name.startsWith(".")) return false
        if (dir.parentFile == root && name.equals("Android", ignoreCase = true)) return false
        return true
    }
}
