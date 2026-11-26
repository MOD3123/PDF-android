// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - package/namespace renamed.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import java.io.IOException

object MemoryGuard {
    private const val MIN_FREE_MB = 40L

    fun checkMemory(operationName: String) {
        val runtime = Runtime.getRuntime()
        val freeMb = (runtime.maxMemory() - runtime.totalMemory()
                      + runtime.freeMemory()) / (1024 * 1024)
        if (freeMb < MIN_FREE_MB) {
            throw OutOfMemoryError(
                "Insufficient memory for $operationName: ${freeMb}MB available"
            )
        }
    }

    fun freeMemoryMb(): Long {
        val rt = Runtime.getRuntime()
        return (rt.maxMemory() - rt.totalMemory() + rt.freeMemory()) / (1024 * 1024)
    }
}
