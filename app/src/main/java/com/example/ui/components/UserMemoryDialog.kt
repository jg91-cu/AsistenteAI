package com.example.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.i18n.LocalAppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserMemoryDialog(
    userMemoryEnabled: Boolean,
    userPreferences: List<String>,
    onToggleUserMemory: (Boolean) -> Unit,
    onAddPreference: (String) -> Unit,
    onUpdatePreference: (Int, String) -> Unit,
    onRemovePreference: (Int) -> Unit,
    onClearPreferences: () -> Unit,
    instructionsEnabled: Boolean,
    instructions: List<String>,
    onToggleInstructions: (Boolean) -> Unit,
    onAddInstruction: (String) -> Unit,
    onUpdateInstruction: (Int, String) -> Unit,
    onRemoveInstruction: (Int) -> Unit,
    onClearInstructions: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Likes & Memory, 1 = Instructions
    var draft by remember(selectedTab) { mutableStateOf("") }
    var editingIndex by remember(selectedTab) { mutableStateOf<Int?>(null) }
    var editingText by remember(selectedTab) { mutableStateOf("") }

    val activeItems = if (selectedTab == 0) userPreferences else instructions
    val activeEnabled = if (selectedTab == 0) userMemoryEnabled else instructionsEnabled

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (selectedTab == 0) Icons.Rounded.Favorite else Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = strings.userMemoryTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = activeEnabled,
                    onCheckedChange = { checked ->
                        if (selectedTab == 0) onToggleUserMemory(checked) else onToggleInstructions(checked)
                    },
                    modifier = Modifier.testTag(
                        if (selectedTab == 0) "user_memory_switch" else "custom_instructions_switch"
                    )
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                        modifier = Modifier.testTag("memory_tab_likes")
                    ) {
                        Text(
                            text = "${strings.userLikesTabLabel} (${userPreferences.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    SegmentedButton(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                        modifier = Modifier.testTag("memory_tab_instructions")
                    ) {
                        Text(
                            text = "${strings.instructionsTabLabel} (${instructions.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Text(
                    text = if (selectedTab == 0) strings.userLikesSubtitle else strings.customInstructionsSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = {
                            Text(
                                text = if (selectedTab == 0) strings.addLikeHint else strings.addInstructionHint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        maxLines = 2,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("memory_entry_input")
                    )
                    Button(
                        onClick = {
                            if (draft.isNotBlank()) {
                                if (selectedTab == 0) onAddPreference(draft) else onAddInstruction(draft)
                                draft = ""
                            }
                        },
                        enabled = draft.isNotBlank(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("add_memory_entry_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add entry")
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                if (activeItems.isEmpty()) {
                    Text(
                        text = if (selectedTab == 0) strings.noUserLikes else strings.noCustomInstructions,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(activeItems.size) { index ->
                            val itemText = activeItems[index]
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(12.dp)
                                    )
                            ) {
                                if (editingIndex == index) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = editingText,
                                            onValueChange = { editingText = it },
                                            maxLines = 3,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            TextButton(onClick = { editingIndex = null }) {
                                                Text(strings.cancelBtnLabel)
                                            }
                                            Button(onClick = {
                                                if (selectedTab == 0) {
                                                    onUpdatePreference(index, editingText)
                                                } else {
                                                    onUpdateInstruction(index, editingText)
                                                }
                                                editingIndex = null
                                            }) {
                                                Text("OK")
                                            }
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = itemText,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = {
                                                editingIndex = index
                                                editingText = itemText
                                            },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Edit,
                                                contentDescription = strings.editBtnLabel,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                if (selectedTab == 0) onRemovePreference(index)
                                                else onRemoveInstruction(index)
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("delete_memory_entry_$index")
                                        ) {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = "Delete entry",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("OK")
            }
        },
        dismissButton = {
            if (activeItems.isNotEmpty()) {
                TextButton(
                    onClick = {
                        if (selectedTab == 0) onClearPreferences() else onClearInstructions()
                    },
                    modifier = Modifier.testTag("clear_memory_entries_button")
                ) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    )
}
