package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.prefs.EtecsaUssdEntry
import com.example.ui.i18n.LocalAppStrings

@Composable
fun EtecsaUssdEditorDialog(
    ussdCodes: List<EtecsaUssdEntry>,
    isEs: Boolean,
    onExecuteUssd: (String, String) -> Unit,
    onSaveUssd: (existingId: String?, functionName: String, code: String, category: String) -> Unit,
    onDeleteUssd: (String) -> Unit,
    onRestoreDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    var showFormDialog by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<EtecsaUssdEntry?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("etecsa_ussd_editor_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Dialpad,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (isEs) "Códigos USSD de ETECSA" else "ETECSA USSD Codes",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (isEs) {
                        "Añade nuevos códigos con su función, ejecútalos al instante, o edita y elimina los actuales."
                    } else {
                        "Add new codes with their function, run them immediately, or edit and delete existing ones."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FilledTonalButton(
                    onClick = {
                        editingEntry = null
                        showFormDialog = true
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("etecsa_ussd_add_new_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(if (isEs) "Añadir nuevo USSD" else "Add new USSD")
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                if (ussdCodes.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (isEs) {
                                "No hay códigos USSD guardados. Añade uno nuevo o restaura los predeterminados."
                            } else {
                                "No USSD codes saved. Add a new one or restore the defaults."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ussdCodes.forEach { entry ->
                            EtecsaUssdRowCard(
                                entry = entry,
                                isEs = isEs,
                                onExecute = { onExecuteUssd(entry.code, entry.functionName) },
                                onEdit = {
                                    editingEntry = entry
                                    showFormDialog = true
                                },
                                onDelete = { onDeleteUssd(entry.id) }
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onRestoreDefaults,
                modifier = Modifier.testTag("etecsa_ussd_restore_defaults_btn")
            ) {
                Text(if (isEs) "Restaurar" else "Restore")
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("etecsa_ussd_editor_close_btn")
            ) {
                Text(strings.workflowCloseBtn)
            }
        }
    )

    if (showFormDialog) {
        EtecsaUssdFormDialog(
            initialEntry = editingEntry,
            isEs = isEs,
            onSave = { functionName, code, category ->
                onSaveUssd(editingEntry?.id, functionName, code, category)
                showFormDialog = false
                editingEntry = null
            },
            onDismiss = {
                showFormDialog = false
                editingEntry = null
            }
        )
    }
}

@Composable
private fun EtecsaUssdRowCard(
    entry: EtecsaUssdEntry,
    isEs: Boolean,
    onExecute: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val categoryLabel = when (entry.category.lowercase()) {
        "balance" -> if (isEs) "Saldo" else "Balance"
        "plans" -> if (isEs) "Planes" else "Plans"
        "transfer" -> if (isEs) "Transferencia" else "Transfer"
        else -> if (isEs) "Personalizado" else "Custom"
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("etecsa_ussd_row_${entry.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.functionName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = entry.code,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "• $categoryLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(
                onClick = onExecute,
                modifier = Modifier.testTag("etecsa_ussd_run_${entry.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = if (isEs) "Ejecutar ${entry.functionName}" else "Run ${entry.functionName}",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(
                onClick = onEdit,
                modifier = Modifier.testTag("etecsa_ussd_edit_${entry.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = if (isEs) "Editar ${entry.functionName}" else "Edit ${entry.functionName}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("etecsa_ussd_delete_${entry.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = if (isEs) "Eliminar ${entry.functionName}" else "Delete ${entry.functionName}",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EtecsaUssdFormDialog(
    initialEntry: EtecsaUssdEntry?,
    isEs: Boolean,
    onSave: (functionName: String, code: String, category: String) -> Unit,
    onDismiss: () -> Unit
) {
    var functionName by remember(initialEntry) { mutableStateOf(initialEntry?.functionName.orEmpty()) }
    var code by remember(initialEntry) { mutableStateOf(initialEntry?.code.orEmpty()) }
    var category by remember(initialEntry) { mutableStateOf(initialEntry?.category ?: "custom") }

    val categories = remember(isEs) {
        listOf(
            "balance" to (if (isEs) "Saldo" else "Balance"),
            "plans" to (if (isEs) "Planes" else "Plans"),
            "transfer" to (if (isEs) "Transferencia" else "Transfer"),
            "custom" to (if (isEs) "Otro" else "Custom")
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("etecsa_ussd_form_dialog"),
        title = {
            Text(
                text = if (initialEntry == null) {
                    if (isEs) "Nuevo código USSD" else "New USSD code"
                } else {
                    if (isEs) "Editar código USSD" else "Edit USSD code"
                }
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = functionName,
                    onValueChange = { functionName = it },
                    label = { Text(if (isEs) "Función o nombre" else "Function or name") },
                    placeholder = { Text(if (isEs) "Ej: Consultar bono LTE" else "Ex: Check LTE bonus") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("etecsa_ussd_form_name_input")
                )

                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.trim() },
                    label = { Text(if (isEs) "Código USSD" else "USSD code") },
                    placeholder = { Text(if (isEs) "Ej: *222*266#" else "Ex: *222*266#") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("etecsa_ussd_form_code_input")
                )

                Text(
                    text = if (isEs) "Categoría" else "Category",
                    style = MaterialTheme.typography.labelLarge
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    categories.forEach { (key, label) ->
                        FilterChip(
                            selected = category == key,
                            onClick = { category = key },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isEs) "Cancelar" else "Cancel")
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(functionName, code, category) },
                enabled = functionName.isNotBlank() && code.isNotBlank(),
                modifier = Modifier.testTag("etecsa_ussd_form_save_btn")
            ) {
                Text(if (isEs) "Guardar" else "Save")
            }
        }
    )
}
