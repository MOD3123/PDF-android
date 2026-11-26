// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import sk.pdf.app.R

/**
 * Safely launches an [ActivityResultLauncher], catching [ActivityNotFoundException] if the device
 * lacks a compatible Activity/Provider (e.g. missing DocumentsUI / Document Provider on debloated ROMs).
 *
 * @param input Input parameter for the launcher contract.
 * @param context Android [Context] used to display user notification if handler activity is missing.
 * @param onNotFound Optional custom handler for [ActivityNotFoundException]. If null, a Toast is shown.
 */
fun <I> ActivityResultLauncher<I>.safeLaunch(
    input: I,
    context: Context,
    onNotFound: (() -> Unit)? = null
) {
    try {
        launch(input)
    } catch (e: ActivityNotFoundException) {
        if (onNotFound != null) {
            onNotFound()
        } else {
            Toast.makeText(
                context,
                AppStrings.get(R.string.err_no_compatible_document_provider_or),
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
