// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate

/**
 * Locale-aware string lookup for code that has no Context (domain operations, utilities).
 * Respects the per-app language selected via [AppCompatDelegate.setApplicationLocales].
 * Initialised once from [sk.pdf.app.PdfApplication.onCreate].
 */
object AppStrings {
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun get(@StringRes id: Int, vararg args: Any?): String {
        val base = appContext ?: return ""
        val locales = AppCompatDelegate.getApplicationLocales()
        val ctx = if (!locales.isEmpty) {
            val cfg = Configuration(base.resources.configuration)
            cfg.setLocales(LocaleList.forLanguageTags(locales.toLanguageTags()))
            base.createConfigurationContext(cfg)
        } else base
        return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
    }
}
