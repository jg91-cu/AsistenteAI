package com.example.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.prefs.AgentVoiceGender
import com.example.data.prefs.SpeechRecognitionMode
import com.example.ui.components.UserMemoryDialog
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.ThemeMode
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val systemLangCode = remember { Locale.getDefault().language.lowercase() }

    var systemPromptDraft by remember(settings.defaultSystemPrompt) {
        mutableStateOf(settings.defaultSystemPrompt)
    }
    var agentNameDraft by remember(settings.agentName) {
        mutableStateOf(settings.agentName)
    }
    var languageDropdownExpanded by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showUserMemoryDialog by remember { mutableStateOf(false) }
    var showOverlayPermissionDialog by remember { mutableStateOf(false) }
    var showIncompatibleConfirmDialog by remember { mutableStateOf(false) }
    var canDrawOverlays by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canDrawOverlays = Settings.canDrawOverlays(context)
    }

    val backgroundPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            viewModel.setAgentBackgroundEnabled(true)
            if (!Settings.canDrawOverlays(context)) {
                showOverlayPermissionDialog = true
            }
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("Microphone permission is required for background wake word.")
            }
        }
    }

    val ttsSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshTtsEngine()
    }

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
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                title = { Text(strings.settingsHeader) }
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
                                    Text("${dev.deviceName} • ${dev.socName} (${dev.primaryAbi})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

            // 2. General
            item {
                SettingsSectionCard(title = strings.generalSection, icon = Icons.Rounded.Security) {
                    Text(strings.languageLabel, style = MaterialTheme.typography.labelMedium)
                    val selectedLang = uiState.supportedLanguages.firstOrNull {
                        it.code.equals(settings.languageCode, ignoreCase = true)
                    }
                    val selectedLangDisplay = if (selectedLang != null) {
                        val isPhone = systemLangCode == selectedLang.code.lowercase()
                        if (isPhone) "${selectedLang.nativeName} (${strings.autoDetectedTag})"
                        else selectedLang.nativeName
                    } else {
                        settings.languageCode.uppercase()
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                if (languageDropdownExpanded) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(14.dp)
                            )
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { languageDropdownExpanded = !languageDropdownExpanded }
                            .testTag("language_dropdown_button")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Translate,
                                    contentDescription = strings.languageLabel,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = selectedLangDisplay,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                            Icon(
                                if (languageDropdownExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.ArrowDropDown,
                                contentDescription = strings.languageLabel,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    AnimatedVisibility(
                        visible = languageDropdownExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        ) {
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                uiState.supportedLanguages.forEachIndexed { idx, lang ->
                                    val isSelected = settings.languageCode.equals(lang.code, ignoreCase = true)
                                    val isPhoneLocale = systemLangCode == lang.code.lowercase()
                                    ListItem(
                                        headlineContent = {
                                            Text(
                                                if (isPhoneLocale) "${lang.nativeName} (${strings.autoDetectedTag})"
                                                else lang.nativeName
                                            )
                                        },
                                        trailingContent = {
                                            if (isSelected) {
                                                Icon(
                                                    Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        },
                                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                        modifier = Modifier
                                            .clickable {
                                                viewModel.setLanguage(lang.code)
                                                languageDropdownExpanded = false
                                            }
                                            .testTag("lang_option_${lang.code}")
                                    )
                                    if (idx < uiState.supportedLanguages.lastIndex) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    }
                                }
                            }
                        }
                    }

                    Text(strings.appearanceLabel, style = MaterialTheme.typography.labelMedium)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = settings.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, ThemeMode.entries.size)
                            ) {
                                Text(mode.name.lowercase().replaceFirstChar { it.uppercase() })
                            }
                        }
                    }
                }
            }

            // 2a. Speech Recognition
            item {
                val readyOfflineModels = uiState.downloadedOfflineSttModels
                val hasIntegratedModel = readyOfflineModels.isNotEmpty()
                val downloadProgress = uiState.offlineSttDownloadProgress
                val isLocalActive = settings.speechRecognitionMode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX
                val isReady = isLocalActive && hasIntegratedModel && uiState.isOfflineSttLoaded
                SettingsSectionCard(
                    title = strings.speechRecognitionSectionTitle,
                    icon = Icons.Rounded.Mic
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = settings.speechRecognitionMode == SpeechRecognitionMode.ANDROID_GOOGLE,
                            onClick = { viewModel.setSpeechRecognitionMode(SpeechRecognitionMode.ANDROID_GOOGLE) },
                            shape = SegmentedButtonDefaults.itemShape(0, 2),
                            modifier = Modifier.testTag("speech_mode_android_button")
                        ) {
                            Text(
                                text = strings.speechModeAndroidLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        SegmentedButton(
                            selected = isLocalActive,
                            enabled = true,
                            onClick = { viewModel.setSpeechRecognitionMode(SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX) },
                            shape = SegmentedButtonDefaults.itemShape(1, 2),
                            modifier = Modifier.testTag("speech_mode_integrated_button")
                        ) {
                            Text(
                                text = strings.speechModeIntegratedLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (downloadProgress != null) {
                        LinearProgressIndicator(
                            progress = { downloadProgress.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${downloadProgress.statusLabel} (${(downloadProgress.progress * 100).toInt()}%)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            IconButton(
                                onClick = viewModel::cancelOfflineSttDownload,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Cancel download")
                            }
                        }
                    } else if (uiState.isLoadingOfflineStt) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = strings.loadingSttLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else if (!hasIntegratedModel) {
                        Text(
                            text = strings.speechIntegratedNeedsModelHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilledTonalButton(
                            onClick = viewModel::downloadRecommendedOfflineStt,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_download_offline_stt_button")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("${strings.downloadBtn} ${strings.offlineSpeechModelName} (~152 MB)")
                        }
                    } else if (isLocalActive) {
                        val activeId = readyOfflineModels.firstOrNull { it.id == settings.activeOfflineSttModelId }?.id
                            ?: readyOfflineModels.first().id
                        val activeModel = readyOfflineModels.firstOrNull { it.id == activeId } ?: readyOfflineModels.first()
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = strings.readyBadge,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = activeModel.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isReady) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    }
                                ) {
                                    Text(
                                        text = if (isReady) strings.readyBadge else strings.loadBtn,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isReady) {
                                            MaterialTheme.colorScheme.onSecondary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                        if (readyOfflineModels.size > 1) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                readyOfflineModels.forEach { model ->
                                    FilterChip(
                                        selected = activeId == model.id,
                                        onClick = { viewModel.selectActiveOfflineSttModel(model.id) },
                                        label = { Text(model.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2b. Voice Agent
            item {
                SettingsSectionCard(title = strings.agentSectionTitle, icon = Icons.Rounded.GraphicEq) {
                    SwitchRow(
                        title = strings.enableAgentTitle,
                        subtitle = strings.enableAgentSubtitle,
                        checked = settings.agentEnabled,
                        onCheckedChange = viewModel::setAgentEnabled,
                        switchTag = "agent_enable_switch"
                    )
                    AnimatedVisibility(
                        visible = settings.agentEnabled,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                            OutlinedTextField(
                                value = agentNameDraft,
                                onValueChange = { draft ->
                                    agentNameDraft = draft
                                    if (draft.isNotBlank()) {
                                        viewModel.setAgentName(draft)
                                    }
                                },
                                label = { Text(strings.agentNameLabel) },
                                placeholder = { Text("Asistente") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("agent_name_input")
                            )

                            Text(strings.agentVoiceLabel, style = MaterialTheme.typography.labelMedium)
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                SegmentedButton(
                                    selected = settings.agentVoiceGender == AgentVoiceGender.MALE,
                                    onClick = { viewModel.setAgentVoiceGender(AgentVoiceGender.MALE) },
                                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                                    modifier = Modifier.testTag("agent_voice_male")
                                ) {
                                    Text(strings.voiceMale)
                                }
                                SegmentedButton(
                                    selected = settings.agentVoiceGender == AgentVoiceGender.FEMALE,
                                    onClick = { viewModel.setAgentVoiceGender(AgentVoiceGender.FEMALE) },
                                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                                    modifier = Modifier.testTag("agent_voice_female")
                                ) {
                                    Text(strings.voiceFemale)
                                }
                            }

                            SwitchRow(
                                title = strings.agentBackgroundTitle,
                                subtitle = strings.agentBackgroundSubtitle,
                                checked = settings.agentBackgroundEnabled,
                                onCheckedChange = { wantEnable ->
                                    if (!wantEnable) {
                                        viewModel.setAgentBackgroundEnabled(false)
                                    } else {
                                        val needed = buildList {
                                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                                                != PackageManager.PERMISSION_GRANTED
                                            ) {
                                                add(Manifest.permission.RECORD_AUDIO)
                                            }
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                                                != PackageManager.PERMISSION_GRANTED
                                            ) {
                                                add(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }
                                        if (needed.isEmpty()) {
                                            viewModel.setAgentBackgroundEnabled(true)
                                            if (!Settings.canDrawOverlays(context)) {
                                                showOverlayPermissionDialog = true
                                            }
                                        } else {
                                            backgroundPermissionLauncher.launch(needed.toTypedArray())
                                        }
                                    }
                                },
                                switchTag = "agent_background_switch"
                            )

                            if (settings.agentBackgroundEnabled && !canDrawOverlays) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            val overlayIntent = Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                            runCatching { context.startActivity(overlayIntent) }
                                        }
                                        .testTag("settings_overlay_permission_banner")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Layers,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = strings.overlayPermissionMissingHint,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = strings.agentTtsEngineLabel,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = uiState.activeTtsEngineLabel.ifBlank { "System TTS" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        val ttsIntent = Intent("com.android.settings.TTS_SETTINGS")
                                        if (ttsIntent.resolveActivity(context.packageManager) != null) {
                                            ttsSettingsLauncher.launch(ttsIntent)
                                        } else {
                                            val fallback = Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                            runCatching { ttsSettingsLauncher.launch(fallback) }
                                        }
                                    },
                                    modifier = Modifier.testTag("open_phone_tts_settings_button")
                                ) {
                                    Text("TTS")
                                }
                            }
                        }
                    }
                }
            }

            // 3. Chat & Generation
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
                }
            }

            // 4. Performance & Hardware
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

            // 5. Privacy & Storage
            item {
                SettingsSectionCard(title = strings.privacyStorageTitle, icon = Icons.Rounded.Security) {
                    Text(
                        text = "Downloaded Models Storage: ${String.format("%.1f", uiState.modelsDiskMb)} MB (Private App Sandbox)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val jsonExport = viewModel.exportAllChatsJson()
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/json"
                                        putExtra(Intent.EXTRA_TEXT, jsonExport)
                                    }
                                    context.startActivity(Intent.createChooser(intent, "Export AsistenteAI History"))
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("export_all_chats_button")
                        ) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Export JSON")
                        }
                        Button(
                            onClick = { showClearConfirm = true },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.weight(1f).testTag("clear_history_button")
                        ) {
                            Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Clear Chats")
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    SwitchRow(
                        title = strings.allowIncompatibleModelsTitle,
                        subtitle = strings.allowIncompatibleModelsSubtitle,
                        checked = settings.allowIncompatibleModels,
                        switchTag = "allow_incompatible_models_switch",
                        onCheckedChange = { wantEnable ->
                            if (wantEnable) {
                                showIncompatibleConfirmDialog = true
                            } else {
                                viewModel.setAllowIncompatibleModels(false)
                            }
                        }
                    )
                }
            }

            // 6. About
            item {
                SettingsSectionCard(title = strings.aboutTitle, icon = Icons.Rounded.Info) {
                    Text(
                        text = "AsistenteAI Android v1.0 • Hybrid On-Device & Cloud Client",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "Local Engine: llama.cpp / multimodal / stable-diffusion.cpp (via Llamatik) • Storage: Local Room + DataStore • Zero telemetry.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (uiState.showDownloadOfflineSttPrompt) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDownloadOfflineSttPrompt,
            title = { Text(strings.speechLocalDownloadPromptTitle) },
            text = { Text(strings.speechLocalDownloadPromptBody) },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmDownloadOfflineSttPrompt,
                    modifier = Modifier.testTag("confirm_settings_offline_stt_download")
                ) {
                    Text(strings.speechInstallConfirmBtn)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDownloadOfflineSttPrompt) {
                    Text("Cancelar")
                }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear All Chat History?") },
            text = { Text("This permanently deletes all saved local conversations on this device. Downloaded models will be kept.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearAllChats()
                        showClearConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete All") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showOverlayPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showOverlayPermissionDialog = false },
            title = { Text(strings.overlayPermissionTitle) },
            text = { Text(String.format(strings.overlayPermissionBody, settings.agentName.ifBlank { "Asistente" })) },
            confirmButton = {
                Button(
                    onClick = {
                        showOverlayPermissionDialog = false
                        val overlayIntent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        runCatching { context.startActivity(overlayIntent) }
                    },
                    modifier = Modifier.testTag("confirm_overlay_permission_settings_button")
                ) {
                    Text(strings.overlayPermissionEnableBtn)
                }
            },
            dismissButton = {
                TextButton(onClick = { showOverlayPermissionDialog = false }) {
                    Text(strings.overlayPermissionLaterBtn)
                }
            }
        )
    }

    if (showIncompatibleConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showIncompatibleConfirmDialog = false },
            title = { Text(strings.allowIncompatibleDialogTitle) },
            text = { Text(strings.allowIncompatibleDialogBody) },
            confirmButton = {
                Button(
                    onClick = {
                        showIncompatibleConfirmDialog = false
                        viewModel.setAllowIncompatibleModels(true)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_allow_incompatible_button")
                ) {
                    Text(strings.allowIncompatibleConfirmBtn)
                }
            },
            dismissButton = {
                TextButton(onClick = { showIncompatibleConfirmDialog = false }) {
                    Text(strings.cancelBtnLabel)
                }
            }
        )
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

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTag: String = ""
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (switchTag.isNotEmpty()) Modifier.testTag(switchTag) else Modifier
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range
        )
    }
}
