// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app

import android.app.Application
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import sk.pdf.app.review.ReviewIntegration
import sk.pdf.app.util.CacheManager
import sk.pdf.app.util.ThemeManager
import sk.pdf.app.util.LanguageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Application class for PDF.
 * Initializes PdfBox-Android on startup and manages cache cleanup.
 */
class PdfApplication : Application() {
    
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    
    override fun onCreate() {
        super.onCreate()
        
        sk.pdf.app.util.AppStrings.init(applicationContext)

        // Keep the stack trace of a crash locally so it can be added to a bug report
        sk.pdf.app.util.CrashLogger.install(applicationContext)

        // Initialize PdfBox-Android
        PDFBoxResourceLoader.init(applicationContext)
        
        // Initialize In-App Review system for session tracking
        ReviewIntegration.initialize(this)
        
        // Initialize theme synchronously to avoid flicker
        runBlocking {
            val themeMode = ThemeManager.getThemeMode(applicationContext).first()
            ThemeManager.applyTheme(themeMode)
            Log.d("PdfApp", "Theme initialized: $themeMode")
        }
        
        // Initialize language (uses AppCompatDelegate for per-app locale)
        LanguageManager.initializeLanguage(applicationContext)
        Log.d("PdfApp", "Language initialized: ${LanguageManager.getCurrentLanguage()}")
        
        // Auto-clean cache on startup (runs in background)
        applicationScope.launch {
            try {
                // Clean old cache files (older than 24 hours)
                val cleanedBytes = CacheManager.clearOldCache(applicationContext)
                if (cleanedBytes > 0) {
                    Log.d("PdfApp", "Auto-cleaned ${cleanedBytes / 1024} KB from cache")
                }
                
                // Also clean PDF operation temp files
                CacheManager.clearPdfOperationsCache(applicationContext)
            } catch (e: Exception) {
                Log.e("PdfApp", "Cache cleanup failed", e)
            }
        }
    }
}