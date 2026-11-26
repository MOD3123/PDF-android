// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.pdf.app.R
import sk.pdf.app.elementeditor.engine.FormFieldItem
import sk.pdf.app.elementeditor.engine.FormFieldKind
import sk.pdf.app.ui.theme.ExpressiveShapes

@Composable
fun formKindLabel(kind: FormFieldKind): String = stringResource(
    when (kind) {
        FormFieldKind.TEXT -> R.string.form_kind_text
        FormFieldKind.CHECK -> R.string.form_kind_check
        FormFieldKind.RADIO -> R.string.form_kind_radio
        FormFieldKind.CHOICE -> R.string.form_kind_choice
        FormFieldKind.BUTTON -> R.string.form_kind_button
        FormFieldKind.SIGNATURE -> R.string.form_kind_signature
        FormFieldKind.OTHER -> R.string.form_kind_other
    },
)

/**
 * The form fields of the current page. Form fields are not drawing elements, so the element
 * tree cannot select or delete them; this is where they can be removed, one by one or all at
 * once. Deleting is undoable from the editor's Undo button.
 */
@Composable
fun FormFieldsDialog(
    fields: List<FormFieldItem>,
    focusIndex: Int?,
    onDelete: (Set<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmAll by remember { mutableStateOf(false) }
    // Nothing left to show once the last field is gone.
    LaunchedEffect(fields.isEmpty()) { if (fields.isEmpty()) onDismiss() }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = ExpressiveShapes.ContainerLarge,
        icon = { Icon(Icons.Filled.CheckBox, contentDescription = null) },
        title = { Text(stringResource(R.string.form_fields_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.form_fields_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(fields, key = { it.index }) { f ->
                        val focused = f.index == focusIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (focused) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    RoundedCornerShape(14.dp),
                                )
                                .padding(start = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                Text(
                                    f.name.ifEmpty { stringResource(R.string.form_field_unnamed) },
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    formKindLabel(f.kind),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            IconButton(onClick = { onDelete(setOf(f.index)) }) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
        dismissButton = {
            if (fields.size > 1) {
                TextButton(onClick = { confirmAll = true }) {
                    Text(stringResource(R.string.form_fields_delete_all), color = MaterialTheme.colorScheme.error)
                }
            }
        },
    )

    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text(stringResource(R.string.form_fields_delete_all_title)) },
            text = { Text(stringResource(R.string.form_fields_delete_all_text, fields.size)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmAll = false
                    onDelete(fields.map { it.index }.toSet())
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmAll = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
