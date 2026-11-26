// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - package/namespace renamed.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * DataStore for persisting language preferences.
 * Uses the same DataStore instance as ThemeManager for consistency.
 */
object LanguageDataStore {
    
    private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "app_preferences")
    
    private val SELECTED_LANGUAGE_KEY = stringPreferencesKey("app_language")
    private const val DEFAULT_LANGUAGE = LanguageCodes.ENGLISH
    
    /**
     * Save the selected language to DataStore.
     *
     * @param context Application context
     * @param languageCode Language code to save (en, hi, zh, pt-BR, de)
     */
    suspend fun saveSelectedLanguage(context: Context, languageCode: String) {
        context.dataStore.edit { preferences ->
            preferences[SELECTED_LANGUAGE_KEY] = languageCode
        }
    }
    
    /**
     * Get the selected language as a Flow.
     * Emits the saved language or default (English) if not set.
     *
     * @param context Application context
     * @return Flow of language code
     */
    fun getSelectedLanguage(context: Context): Flow<String> {
        return context.dataStore.data.map { preferences ->
            preferences[SELECTED_LANGUAGE_KEY] ?: DEFAULT_LANGUAGE
        }
    }
    
}
