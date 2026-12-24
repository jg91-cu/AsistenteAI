package com.example.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.UserMemoryDialog
import com.example.ui.i18n.LocalAppStrings
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParametersOptimizationScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings
    val snackbarHostState = remember { SnackbarHostState() }
    val strings = LocalAppStrings.current

    var systemPromptDraft by remember(settings.defaultSystemPrompt) {
        mutableStateOf(settings.defaultSystemPrompt)
    }
    var showUserMemoryDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("parameters_optimization_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                title = { Text("Parámetros y Optimización") }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Device Compatibility Advisor
            uiState.deviceProfile?.let { dev ->
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.Memory, contentDescription = "Device Advisor", tint = MaterialTheme.colorScheme.secondary)
                                Column {
                                    Text(strings.deviceAdvisorTitle, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${dev.deviceName} • ${dev.socName} (${dev.primaryAbi})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            val usedRamRatio = ((dev.totalRamGb - dev.availableRamGb) / dev.totalRamGb.coerceAtLeast(1f)).coerceIn(0f, 1f)
                            LinearProgressIndicator(progress = { usedRamRatio }, modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "RAM: ${String.format("%.1f", dev.availableRamGb)} GB free / ${String.format("%.1f", dev.totalRamGb)} GB total • ${dev.cpuCores} CPU cores • ${if (dev.supportsVulkan) "Vulkan GPU Supported" else "CPU NEON"}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "Recommended: ${dev.recommendedQuantization} up to ${dev.recommendedMaxParamsB}B • Context ${dev.recommendedContextSize}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Button(
                                onClick = viewModel::applyAdvisorOptimalSettings,
                                modifier = Modifier.testTag("apply_optimal_hardware_button")
                            ) {
                                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(strings.applyOptimalBtn)
                            }
                        }
                    }
                }
            }

            // 2. Chat & Generation
            item {
                SettingsSectionCard(title = strings.chatGenerationTitle, icon = Icons.Rounded.Tune) {
                    OutlinedTextField(
                        value = systemPromptDraft,
                        onValueChange = { systemPromptDraft = it },
                        label = { Text("Default System Prompt") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (systemPromptDraft != settings.defaultSystemPrompt) {
                        TextButton(
                            onClick = { viewModel.updateSettings { it.copy(defaultSystemPrompt = systemPromptDraft) } },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Save System Prompt")
                        }
                    }

                    FilledTonalButton(
                        onClick = { showUserMemoryDialog = true },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_user_memory_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = strings.userMemoryBtn,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = strings.userMemoryBtn,
                            modifier = Modifier.weight(1f)
                        )
                        val totalMem =
                            (if (settings.userMemoryEnabled) settings.userPreferences.size else 0) +
                                (if (settings.customInstructionsEnabled) settings.customInstructions.size else 0)
                        val memActive = settings.userMemoryEnabled || settings.customInstructionsEnabled
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (memActive && totalMem > 0) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            }
                        ) {
                            Text(
                                text = if (!memActive) "OFF" else "$totalMem",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (memActive && totalMem > 0) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }

                    SliderRow(
                        label = "Temperature",
                        valueText = String.format("%.2f", settings.temperature),
                        value = settings.temperature,
                        range = 0f..1.5f,
                        onChange = { v -> viewModel.updateSettings { it.copy(temperature = v) } }
                    )
                    SliderRow(
                        label = "Top-P",
                        valueText = String.format("%.2f", settings.topP),
                        value = settings.topP,
                        range = 0.1f..1.0f,
                        onChange = { v -> viewModel.updateSettings { it.copy(topP = v) } }
                    )
                    SliderRow(
                        label = "Max Tokens",
                        valueText = "${settings.maxTokens}",
                        value = settings.maxTokens.toFloat(),
                        range = 128f..4096f,
                        onChange = { v -> viewModel.updateSettings { it.copy(maxTokens = (v / 64f).roundToInt() * 64) } }
                    )
                    SliderRow(
                        label = "Repeat Penalty",
                        valueText = String.format("%.2f", settings.repeatPenalty),
                        value = settings.repeatPenalty,
                        range = 1.0f..1.5f,
                        onChange = { v -> viewModel.updateSettings { it.copy(repeatPenalty = v) } }
                    )

                    Text("Context Window (n_ctx)", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(1024, 2048, 4096, 8192).forEach { ctx ->
                            FilterChip(
                                selected = settings.contextSize == ctx,
                                onClick = { viewModel.updateSettings { it.copy(contextSize = ctx) } },
                                label = { Text("$ctx") }
                            )
                        }
                    }

                    SwitchRow(
                        title = "Stream Token Responses",
                        subtitle = "Render tokens live as they are generated",
                        checked = settings.streamResponses,
                        onCheckedChange = { v -> viewModel.updateSettings { it.copy(streamResponses = v) } }
                    )

                    SwitchRow(
                        title = "Búsqueda web automática",
                        subtitle = "Consulta internet solo cuando haya conexión y la pregunta necesite datos recientes (desactivada por defecto)",
                        checked = settings.autoWebSearchEnabled,
                        switchTag = "auto_web_search_switch",
                        onCheckedChange = { v -> viewModel.updateSettings { it.copy(autoWebSearchEnabled = v) } }
                    )
                }
            }

            // 3. Performance & Hardware
            item {
                val maxCores = (uiState.deviceProfile?.cpuCores ?: 8).toFloat().coerceAtLeast(4f)
                SettingsSectionCard(title = strings.performanceHardwareTitle, icon = Icons.Rounded.Speed) {
                    SliderRow(
                        label = "CPU Inference Threads",
                        valueText = "${settings.threadCount}",
                        value = settings.threadCount.toFloat(),
                        range = 1f..maxCores,
                        onChange = { v -> viewModel.updateSettings { it.copy(threadCount = v.roundToInt()) } }
                    )
                    SliderRow(
                        label = "GPU / Vulkan Offload Layers",
                        valueText = "${settings.gpuOffloadLayers}",
                        value = settings.gpuOffloadLayers.toFloat(),
                        range = 0f..32f,
                        onChange = { v -> viewModel.updateSettings { it.copy(gpuOffloadLayers = v.roundToInt()) } }
                    )
                }
            }
        }
    }

    if (showUserMemoryDialog) {
        UserMemoryDialog(
            userMemoryEnabled = settings.userMemoryEnabled,
            userPreferences = settings.userPreferences,
            onToggleUserMemory = viewModel::toggleUserMemory,
            onAddPreference = viewModel::addUserPreference,
            onUpdatePreference = viewModel::updateUserPreference,
            onRemovePreference = viewModel::removeUserPreference,
            onClearPreferences = viewModel::clearUserPreferences,
            instructionsEnabled = settings.customInstructionsEnabled,
            instructions = settings.customInstructions,
            onToggleInstructions = viewModel::toggleCustomInstructions,
            onAddInstruction = viewModel::addCustomInstruction,
            onUpdateInstruction = viewModel::updateCustomInstruction,
            onRemoveInstruction = viewModel::removeCustomInstruction,
            onClearInstructions = viewModel::clearCustomInstructions,
            onDismiss = { showUserMemoryDialog = false }
        )
    }
}
