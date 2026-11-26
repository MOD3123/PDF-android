// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.Context
import android.widget.Toast
import java.io.FileNotFoundException
import java.io.IOException
import java.security.Permission
import sk.pdf.app.R

/**
 * Utility object for handling common exceptions in PDF operations.
 * Provides user-friendly error messages and centralized error handling.
 */
object ExceptionHandler {

    /**
     * Get a user-friendly error message for common exceptions.
     */
    fun getErrorMessage(exception: Throwable): String {
        return when (exception) {
            is FileNotFoundException -> AppStrings.get(R.string.err_file_not_found_it_may)
            is SecurityException -> AppStrings.get(R.string.err_permission_denied_please_grant_access)
            is IOException -> {
                when {
                    exception.message?.contains("Permission denied", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_permission_denied_please_grant_storage)
                    exception.message?.contains("No space", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_not_enough_storage_space_please)
                    exception.message?.contains("Read-only", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_cannot_write_to_this_location)
                    else -> AppStrings.get(R.string.err_i_o_error, exception.message ?: "Unknown file operation error")
                }
            }
            is OutOfMemoryError -> AppStrings.get(R.string.err_not_enough_memory_to_process)
            is IllegalArgumentException -> {
                when {
                    exception.message?.contains("password", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_invalid_password_please_enter_the)
                    exception.message?.contains("encrypted", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_this_pdf_is_encrypted_please)
                    exception.message?.contains("corrupted", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_the_pdf_file_appears_to)
                    else -> exception.message ?: AppStrings.get(R.string.err_invalid_input_provided)
                }
            }
            is UnsupportedOperationException -> AppStrings.get(R.string.err_this_operation_is_not_supported)
            is IllegalStateException -> {
                when {
                    exception.message?.contains("closed", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_file_was_closed_unexpectedly_please)
                    else -> exception.message ?: AppStrings.get(R.string.err_invalid_state_please_try_again)
                }
            }
            else -> exception.message ?: AppStrings.get(R.string.err_an_unexpected_error_occurred_please)
        }
    }

    /**
     * Handle an exception and show a toast message.
     */
    fun handleWithToast(context: Context, exception: Throwable) {
        val message = getErrorMessage(exception)
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    /**
     * Check if the exception is recoverable (user can try again).
     */
    fun isRecoverable(exception: Throwable): Boolean {
        return when (exception) {
            is SecurityException -> true // User can grant permission
            is FileNotFoundException -> false // File is gone
            is OutOfMemoryError -> false // Need smaller file
            is IOException -> {
                // Some IO exceptions are recoverable
                exception.message?.contains("Permission denied", ignoreCase = true) == true ||
                exception.message?.contains("No space", ignoreCase = true) == true
            }
            else -> true
        }
    }

    /**
     * Get a suggested action for the user based on the exception.
     */
    fun getSuggestedAction(exception: Throwable): String? {
        return when (exception) {
            is SecurityException -> AppStrings.get(R.string.err_try_selecting_the_file_again)
            is FileNotFoundException -> AppStrings.get(R.string.err_please_select_a_different_file)
            is OutOfMemoryError -> AppStrings.get(R.string.err_try_with_a_smaller_pdf)
            is IOException -> {
                when {
                    exception.message?.contains("No space", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_free_up_storage_space_and)
                    exception.message?.contains("Permission denied", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_check_app_permissions_in_settings)
                    else -> null
                }
            }
            is IllegalArgumentException -> {
                when {
                    exception.message?.contains("password", ignoreCase = true) == true ->
                        AppStrings.get(R.string.err_enter_the_correct_password_and)
                    else -> null
                }
            }
            else -> null
        }
    }

    /**
     * Check if the file type is supported.
     */
    fun isFiletypeSupported(mimeType: String?, fileName: String?): Boolean {
        if (mimeType == "application/pdf") return true
        if (fileName?.endsWith(".pdf", ignoreCase = true) == true) return true
        return false
    }

    /**
     * Get error message for unsupported file type.
     */
    fun getUnsupportedFileTypeMessage(fileName: String?): String {
        return AppStrings.get(R.string.err_unsupported_file_type) +
            (fileName?.let { AppStrings.get(R.string.err_selected_file, it) } ?: "")
    }
}

/**
 * Extension function to safely execute a block and handle exceptions.
 */
inline fun <T> safeExecute(
    block: () -> T,
    onError: (Throwable) -> T
): T {
    return try {
        block()
    } catch (e: Exception) {
        onError(e)
    }
}

/**
 * Extension function to safely execute a suspend block and handle exceptions.
 */
suspend inline fun <T> safeSuspendExecute(
    crossinline block: suspend () -> T,
    crossinline onError: (Throwable) -> T
): T {
    return try {
        block()
    } catch (e: Exception) {
        onError(e)
    }
}
