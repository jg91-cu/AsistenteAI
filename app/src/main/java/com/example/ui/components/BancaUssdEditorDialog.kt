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
import com.example.data.prefs.BancaUssdEntry
import com.example.ui.i18n.LocalAppStrings

@Composable
fun BancaUssdEditorDialog(
    ussdCodes: List<BancaUssdEntry>,
    isEs: Boolean,
    onExecuteUssd: (String, String) -> Unit,
    onSaveUssd: (existingId: String?, functionName: String, code: String, keyword: String, category: String) -> Unit,
    onDeleteUssd: (String) -> Unit,
    onRestoreDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    var showFormDialog by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<BancaUssdEntry?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("banca_ussd_editor_dialog"),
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
                    text = if (isEs) "Códigos USSD Bancarios" else "Bank USSD Codes",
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
                        "Añade códigos bancarios con su función y palabra clave para ejecutarlos desde el chat, o ejecuta, edita y elimina los actuales."
                    } else {
                        "Add bank codes with their function and trigger keyword to run them from chat, or execute, edit, and delete existing ones."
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
                        .testTag("banca_ussd_add_new_btn")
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
                                "No hay códigos USSD bancarios guardados. Añade uno nuevo o restaura los predeterminados."
                            } else {
                                "No bank USSD codes saved. Add a new one or restore defaults."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ussdCodes.forEach { entry ->
                            BancaUssdRowCard(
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
                modifier = Modifier.testTag("banca_ussd_restore_defaults_btn")
            ) {
                Text(if (isEs) "Restaurar" else "Restore")
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("banca_ussd_editor_close_btn")
            ) {
                Text(strings.workflowCloseBtn)
            }
        }
    )

    if (showFormDialog) {
        BancaUssdFormDialog(
            initialEntry = editingEntry,
            isEs = isEs,
            onSave = { functionName, code, keyword, category ->
                onSaveUssd(editingEntry?.id, functionName, code, keyword, category)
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
private fun BancaUssdRowCard(
    entry: BancaUssdEntry,
    isEs: Boolean,
    onExecute: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val categoryLabel = when (entry.category.lowercase()) {
        "menu" -> if (isEs) "Menú" else "Menu"
        "auth" -> if (isEs) "Autenticación" else "Auth"
        "ops" -> if (isEs) "Consulta" else "Inquiry"
        "pay" -> if (isEs) "Pago" else "Payment"
        else -> if (isEs) "Personalizado" else "Custom"
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("banca_ussd_row_${entry.id}")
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
                if (entry.keyword.isNotBlank()) {
                    Text(
                        text = if (isEs) "Palabra clave: ${entry.keyword}" else "Keyword: ${entry.keyword}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(
                onClick = onExecute,
                modifier = Modifier.testTag("banca_ussd_run_${entry.id}")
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
                modifier = Modifier.testTag("banca_ussd_edit_${entry.id}")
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
                modifier = Modifier.testTag("banca_ussd_delete_${entry.id}")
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
private fun BancaUssdFormDialog(
    initialEntry: BancaUssdEntry?,
    isEs: Boolean,
    onSave: (functionName: String, code: String, keyword: String, category: String) -> Unit,
    onDismiss: () -> Unit
) {
    var functionName by remember(initialEntry) { mutableStateOf(initialEntry?.functionName.orEmpty()) }
    var code by remember(initialEntry) { mutableStateOf(initialEntry?.code.orEmpty()) }
    var keyword by remember(initialEntry) { mutableStateOf(initialEntry?.keyword.orEmpty()) }
    var category by remember(initialEntry) { mutableStateOf(initialEntry?.category ?: "custom") }

    val categories = remember(isEs) {
        listOf(
            "menu" to (if (isEs) "Menú" else "Menu"),
            "auth" to (if (isEs) "Auth" else "Auth"),
            "ops" to (if (isEs) "Consulta" else "Inquiry"),
            "pay" to (if (isEs) "Pago" else "Payment"),
            "custom" to (if (isEs) "Otro" else "Custom")
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("banca_ussd_form_dialog"),
        title = {
            Text(
                text = if (initialEntry == null) {
                    if (isEs) "Nuevo USSD bancario" else "New bank USSD"
                } else {
                    if (isEs) "Editar USSD bancario" else "Edit bank USSD"
                }
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = functionName,
                    onValueChange = { functionName = it },
                    label = { Text(if (isEs) "Función o nombre" else "Function or name") },
                    placeholder = { Text(if (isEs) "Ej: Pago de agua" else "Ex: Water bill") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("banca_ussd_form_name_input")
                )

                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.trim() },
                    label = { Text(if (isEs) "Código USSD" else "USSD code") },
                    placeholder = { Text(if (isEs) "Ej: *444*53#" else "Ex: *444*53#") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("banca_ussd_form_code_input")
                )

                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    label = { Text(if (isEs) "Palabra clave para ejecutarlo" else "Trigger keyword") },
                    placeholder = { Text(if (isEs) "Ej: pagar agua, agua" else "Ex: pay water, water") },
                    supportingText = {
                        Text(
                            if (isEs) "Separa varias palabras clave con coma (,)"
                            else "Separate multiple keywords with commas (,)"
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("banca_ussd_form_keyword_input")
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
                onClick = { onSave(functionName, code, keyword, category) },
                enabled = functionName.isNotBlank() && code.isNotBlank(),
                modifier = Modifier.testTag("banca_ussd_form_save_btn")
            ) {
                Text(if (isEs) "Guardar" else "Save")
            }
        }
    )
}
