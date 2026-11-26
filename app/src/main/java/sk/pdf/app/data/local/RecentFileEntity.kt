// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - package/namespace renamed.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import sk.pdf.app.data.PersistedFile

@Entity(tableName = "recent_files")
data class RecentFileEntity(
    @PrimaryKey val uriString: String,
    val name: String,
    val mimeType: String,
    val size: Long,
    val lastAccessed: Long
) {
    fun toPersistedFile(): PersistedFile {
        return PersistedFile(uriString, name, mimeType, size, lastAccessed)
    }

    companion object {
        fun fromPersistedFile(file: PersistedFile): RecentFileEntity {
            return RecentFileEntity(
                uriString = file.uriString,
                name = file.name,
                mimeType = file.mimeType,
                size = file.size,
                lastAccessed = file.lastAccessed
            )
        }
    }
}
