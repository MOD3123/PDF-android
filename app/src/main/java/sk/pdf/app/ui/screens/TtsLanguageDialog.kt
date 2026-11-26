// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import sk.pdf.app.R
import java.util.Locale

/** Asks which language the current PDF should be read in. [resume] runs once a language is chosen. */
class TtsLangRequest(val resume: (() -> Unit)?)

@Composable
fun TtsLanguageDialog(
    languages: List<Locale>,
    selected: Locale,
    onSelect: (Locale) -> Unit,
    onInstallVoices: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tts_reading_language)) },
        text = {
            if (languages.isEmpty()) {
                Text(stringResource(R.string.no_voice_installed_for_the))
            } else {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(languages, key = { it.toLanguageTag() }) { locale ->
                        val isSelected = locale.toLanguageTag() == selected.toLanguageTag() ||
                            (languages.none { it.toLanguageTag() == selected.toLanguageTag() } &&
                                locale.language == selected.language && locale.country.isEmpty())
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(locale) }
                                .padding(vertical = 4.dp)
                        ) {
                            RadioButton(selected = isSelected, onClick = { onSelect(locale) })
                            Text(locale.displayName, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onInstallVoices) { Text(stringResource(R.string.tts_install_voices)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
