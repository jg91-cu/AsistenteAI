package com.example.ui.models

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import com.example.engine.CloudProxyHelper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.CloudProviderEntity
import com.example.data.local.CloudProviderType
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelCapability
import com.example.data.prefs.SpeechRecognitionMode
import com.example.engine.CloudKeyRotationHelper
import com.example.engine.CloudProviderPoolConfig
import com.example.engine.DeviceAdvisor
import com.example.engine.DeviceHardwareProfile
import com.example.engine.DownloadProgressState
import com.example.engine.ModelCompatibilityTier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.ui.components.ModelFamilyBadge
import com.example.ui.components.PluginsDialog
import com.example.ui.components.UserMemoryDialog
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.TierComfortableDarkBadgeBg
import com.example.ui.theme.TierComfortableDarkBadgeText
import com.example.ui.theme.TierComfortableDarkBorder
import com.example.ui.theme.TierComfortableDarkContainer
import com.example.ui.theme.TierComfortableLightBadgeBg
import com.example.ui.theme.TierComfortableLightBadgeText
import com.example.ui.theme.TierComfortableLightBorder
import com.example.ui.theme.TierComfortableLightContainer
import com.example.ui.theme.TierIncompatibleDarkBadgeBg
import com.example.ui.theme.TierIncompatibleDarkBadgeText
import com.example.ui.theme.TierIncompatibleDarkBorder
import com.example.ui.theme.TierIncompatibleDarkContainer
import com.example.ui.theme.TierIncompatibleLightBadgeBg
import com.example.ui.theme.TierIncompatibleLightBadgeText
import com.example.ui.theme.TierIncompatibleLightBorder
import com.example.ui.theme.TierIncompatibleLightContainer
import com.example.ui.theme.TierRecommendedDarkBadgeBg
import com.example.ui.theme.TierRecommendedDarkBadgeText
import com.example.ui.theme.TierRecommendedDarkBorder
import com.example.ui.theme.TierRecommendedDarkContainer
import com.example.ui.theme.TierRecommendedLightBadgeBg
import com.example.ui.theme.TierRecommendedLightBadgeText
import com.example.ui.theme.TierRecommendedLightBorder
import com.example.ui.theme.TierRecommendedLightContainer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(
    viewModel: ModelsViewModel,
    initialTab: ModelsTab? = null,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val strings = LocalAppStrings.current
    val context = LocalContext.current

    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingExportModel by remember { mutableStateOf<LocalModelEntity?>(null) }
    var editingProvider by remember { mutableStateOf<CloudProviderEntity?>(null) }
    var showAddCustomProvider by remember { mutableStateOf(false) }
    var showCustomInstructions by remember { mutableStateOf(false) }
    var showPluginsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(initialTab) {
        if (initialTab != null) {
            viewModel.selectTab(initialTab)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    val startDownloadWithPrompt: (LocalModelEntity) -> Unit = { model ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.downloadModel(model)
    }

    val importPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            if (viewModel.isArchiveImport(uri)) {
                viewModel.importLocalModel(uri, null)
            } else {
                pendingImportUri = uri
            }
        }
    }

    val exportBinaryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val target = pendingExportModel
        pendingExportModel = null
        if (uri != null && target != null) {
            viewModel.exportModelToUri(target, uri)
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val target = pendingExportModel
        pendingExportModel = null
        if (uri != null && target != null) {
            viewModel.exportModelToUri(target, uri)
        }
    }

    val triggerExportToPhone: (LocalModelEntity) -> Unit = { model ->
        pendingExportModel = model
        val (suggestedName, mimeType) = viewModel.recommendedExportTarget(model)
        if (mimeType == "application/zip") {
            exportZipLauncher.launch(suggestedName)
        } else {
            exportBinaryLauncher.launch(suggestedName)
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
                        modifier = Modifier.testTag("models_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                title = { Text(strings.modelsHeader) },
                actions = {
                    if (uiState.selectedTab == ModelsTab.CLOUD_APIS) {
                        IconButton(
                            onClick = { showAddCustomProvider = true },
                            modifier = Modifier.testTag("add_custom_provider_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add custom OpenAI endpoint")
                        }
                    } else {
                        IconButton(
                            onClick = { importPickerLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.testTag("import_gguf_button")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = "Import local GGUF model")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            ) {
                val tabs = listOf(
                    ModelsTab.MY_MODELS to strings.tabMyModels,
                    ModelsTab.CATALOG to strings.tabCatalog,
                    ModelsTab.CLOUD_APIS to strings.tabCloudApis
                )
                tabs.forEachIndexed { index, (tab, title) ->
                    SegmentedButton(
                        selected = uiState.selectedTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                        modifier = Modifier.testTag("models_tab_${tab.name.lowercase()}")
                    ) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            FilledTonalButton(
                onClick = { showCustomInstructions = true },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .testTag("models_custom_instructions_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = strings.userMemoryBtn,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = strings.userMemoryBtn,
                    modifier = Modifier.weight(1f)
                )
                val totalMemoryCount =
                    (if (uiState.userMemoryEnabled) uiState.userPreferences.size else 0) +
                        (if (uiState.customInstructionsEnabled) uiState.customInstructions.size else 0)
                val memoryActive = uiState.userMemoryEnabled || uiState.customInstructionsEnabled
                val countBadge = if (!memoryActive) "OFF" else "$totalMemoryCount"
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (memoryActive && totalMemoryCount > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                ) {
                    Text(
                        text = countBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (memoryActive && totalMemoryCount > 0) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }

            AnimatedVisibility(visible = uiState.agentEnabled) {
                FilledTonalButton(
                    onClick = {
                        viewModel.refreshCubaDetection()
                        showPluginsDialog = true
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                        .testTag("models_plugins_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Extension,
                        contentDescription = strings.pluginsBtn,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = strings.pluginsBtn,
                        modifier = Modifier.weight(1f)
                    )
                    val anyPluginEnabled = uiState.superPermissionsPluginEnabled ||
                        uiState.googlePluginEnabled ||
                        (uiState.isCubaDetected && (uiState.etecsaPluginEnabled || uiState.bancaPluginEnabled))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (anyPluginEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        }
                    ) {
                        Text(
                            text = if (anyPluginEnabled) strings.pluginOnBadge else strings.pluginOffBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (anyPluginEnabled) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (uiState.selectedTab == ModelsTab.MY_MODELS || uiState.selectedTab == ModelsTab.CATALOG) {
                CapabilityFilterRow(
                    selected = uiState.selectedCapabilityFilter,
                    onSelect = viewModel::setCapabilityFilter
                )
            }

            if (uiState.isImportingModel || uiState.exportingModelId != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = if (uiState.isImportingModel) strings.importingModelLabel else strings.exportingModelLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            val filterCap = uiState.selectedCapabilityFilter
            val filteredModels = remember(
                uiState.allModels,
                filterCap,
                uiState.selectedTab,
                uiState.deviceProfile
            ) {
                val base = if (uiState.selectedTab == ModelsTab.MY_MODELS) {
                    uiState.allModels.filter { it.isDownloaded }
                } else {
                    uiState.allModels
                }
                val capFiltered = if (filterCap == null) {
                    base
                } else {
                    base.filter { it.supportsCapability(filterCap) }
                }
                if (uiState.selectedTab == ModelsTab.CATALOG) {
                    capFiltered.sortedWith(
                        compareBy<LocalModelEntity>(
                            { DeviceAdvisor.assessCompatibility(it, uiState.deviceProfile).ordinal },
                            { it.recommendedMinRamGb },
                            { it.parameterBillions }
                        )
                    )
                } else {
                    capFiltered
                }
            }
            val recommendedForPhone = remember(filteredModels, uiState.deviceProfile, uiState.selectedTab) {
                if (uiState.selectedTab != ModelsTab.CATALOG) emptyList()
                else {
                    val compatible = filteredModels.filter {
                        DeviceAdvisor.assessCompatibility(it, uiState.deviceProfile) != ModelCompatibilityTier.INCOMPATIBLE
                    }
                    val bestTier = compatible.filter {
                        DeviceAdvisor.assessCompatibility(it, uiState.deviceProfile) == ModelCompatibilityTier.RECOMMENDED
                    }
                    if (bestTier.isNotEmpty()) bestTier else compatible.filter { it.isRecommended }.ifEmpty { compatible.take(4) }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (uiState.selectedTab) {
                    ModelsTab.MY_MODELS -> {
                        if (filteredModels.isEmpty()) {
                            item {
                                EmptyMyModelsCard(
                                    onBrowseCatalog = { viewModel.selectTab(ModelsTab.CATALOG) },
                                    onImportFile = { importPickerLauncher.launch(arrayOf("*/*")) }
                                )
                            }
                        } else {
                            items(filteredModels, key = { it.id }) { model ->
                                val isSherpa = (model.capability == ModelCapability.VOICE.name ||
                                    model.capability == ModelCapability.AUDIO.name) &&
                                    model.runtimeEngine == "sherpa-onnx"
                                val isLoaded = if (isSherpa) {
                                    uiState.speechRecognitionMode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX &&
                                        uiState.isOfflineSttLoaded &&
                                        (uiState.activeOfflineSttModelId == model.id ||
                                            (uiState.activeOfflineSttModelId.isBlank() && model.id == "sherpa_whisper_base"))
                                } else {
                                    model.id == uiState.engineState.loadedChatModel?.id ||
                                        model.id == uiState.engineState.loadedVisionModel?.id ||
                                        model.id == uiState.engineState.loadedImageModel?.id
                                }
                                LocalModelCard(
                                    model = model,
                                    isDownloaded = true,
                                    isLoaded = isLoaded,
                                    isExporting = uiState.exportingModelId == model.id,
                                    downloadProgress = uiState.downloads[model.id],
                                    compatibilityTier = DeviceAdvisor.assessCompatibility(model, uiState.deviceProfile),
                                    isDownloadBlocked = false,
                                    onDownload = {},
                                    onCancelDownload = {},
                                    onExport = { triggerExportToPhone(model) },
                                    onDelete = { viewModel.deleteModelFiles(model) }
                                )
                            }
                        }
                    }

                    ModelsTab.CATALOG -> {
                        if (recommendedForPhone.isNotEmpty()) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = strings.recommendedForPhone,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        uiState.deviceProfile?.let { dev ->
                                            Text(
                                                text = "${String.format("%.0f", dev.totalRamGb)} GB RAM • ${dev.recommendedQuantization}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                    }
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        contentPadding = PaddingValues(end = 4.dp),
                                        modifier = Modifier.testTag("recommended_models_carousel")
                                    ) {
                                        items(recommendedForPhone, key = { "rec_${it.id}" }) { model ->
                                            val isSherpa = (model.capability == ModelCapability.VOICE.name ||
                                                model.capability == ModelCapability.AUDIO.name) &&
                                                model.runtimeEngine == "sherpa-onnx"
                                            val isLoaded = if (isSherpa) {
                                                uiState.speechRecognitionMode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX &&
                                                    uiState.isOfflineSttLoaded &&
                                                    (uiState.activeOfflineSttModelId == model.id ||
                                                        (uiState.activeOfflineSttModelId.isBlank() && model.id == "sherpa_whisper_base"))
                                            } else {
                                                model.id == uiState.engineState.loadedChatModel?.id ||
                                                    model.id == uiState.engineState.loadedVisionModel?.id ||
                                                    model.id == uiState.engineState.loadedImageModel?.id
                                            }
                                            RecommendedCarouselCard(
                                                model = model,
                                                deviceProfile = uiState.deviceProfile,
                                                isLoaded = isLoaded,
                                                downloadProgress = uiState.downloads[model.id],
                                                downloadLabel = strings.downloadBtn,
                                                onDownload = { startDownloadWithPrompt(model) },
                                                onCancelDownload = { viewModel.cancelDownload(model.id) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            Text(
                                text = strings.allDownloadableModels,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }

                        items(filteredModels, key = { it.id }) { model ->
                            val isSherpa = (model.capability == ModelCapability.VOICE.name ||
                                model.capability == ModelCapability.AUDIO.name) &&
                                model.runtimeEngine == "sherpa-onnx"
                            val isLoaded = if (isSherpa) {
                                uiState.speechRecognitionMode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX &&
                                    uiState.isOfflineSttLoaded &&
                                    (uiState.activeOfflineSttModelId == model.id ||
                                        (uiState.activeOfflineSttModelId.isBlank() && model.id == "sherpa_whisper_base"))
                            } else {
                                model.id == uiState.engineState.loadedChatModel?.id ||
                                    model.id == uiState.engineState.loadedVisionModel?.id ||
                                    model.id == uiState.engineState.loadedImageModel?.id
                            }
                            val compatibilityTier = DeviceAdvisor.assessCompatibility(model, uiState.deviceProfile)
                            val isDownloadBlocked = !model.isDownloaded &&
                                compatibilityTier == ModelCompatibilityTier.INCOMPATIBLE &&
                                !uiState.allowIncompatibleModels
                            LocalModelCard(
                                model = model,
                                isDownloaded = model.isDownloaded,
                                isLoaded = isLoaded,
                                isExporting = uiState.exportingModelId == model.id,
                                downloadProgress = uiState.downloads[model.id],
                                compatibilityTier = compatibilityTier,
                                isDownloadBlocked = isDownloadBlocked,
                                onDownload = { startDownloadWithPrompt(model) },
                                onCancelDownload = { viewModel.cancelDownload(model.id) },
                                onExport = { triggerExportToPhone(model) },
                                onDelete = { viewModel.deleteModelFiles(model) }
                            )
                        }
                    }

                    ModelsTab.CLOUD_APIS -> {
                        item(key = "cloud_proxy_card") {
                            val isProxyConfigured = remember { CloudProxyHelper.isConfigured() }
                            CloudProxyCard(isConfigured = isProxyConfigured)
                        }
                        items(uiState.cloudProviders, key = { it.id }) { provider ->
                            val poolConfig = uiState.cloudPoolConfigs[provider.id] ?: CloudProviderPoolConfig()
                            CloudProviderCard(
                                provider = provider,
                                poolConfig = poolConfig,
                                isTesting = provider.id in uiState.testingProviderIds,
                                testStatus = uiState.testStatusMap[provider.id],
                                onToggleEnabled = { enabled -> viewModel.toggleCloudProvider(provider, enabled) },
                                onEdit = { editingProvider = provider },
                                onTest = { viewModel.testCloudProvider(provider) }
                            )
                        }
                    }
                }
            }
        }
    }

    pendingImportUri?.let { uri ->
        ImportCapabilityDialog(
            onConfirm = { cap ->
                pendingImportUri = null
                viewModel.importLocalModel(uri, cap)
            },
            onDismiss = { pendingImportUri = null }
        )
    }

    editingProvider?.let { editing ->
        val liveProvider = uiState.cloudProviders.firstOrNull { it.id == editing.id } ?: editing
        val poolConfig = uiState.cloudPoolConfigs[liveProvider.id] ?: CloudProviderPoolConfig()
        EditCloudProviderDialog(
            provider = liveProvider,
            poolConfig = poolConfig,
            isTestingBackupKey = uiState.testingBackupKeyProviderId == liveProvider.id,
            backupKeyError = uiState.backupKeyErrorMap[liveProvider.id],
            onToggleAutoSelectModel = { enabled ->
                viewModel.setProviderAutoSelectModel(liveProvider.id, enabled)
            },
            onAddBackupKey = { key, label ->
                viewModel.addAndVerifyBackupApiKey(liveProvider, key, label)
            },
            onRemoveBackupKey = { keyId ->
                viewModel.removeBackupApiKey(liveProvider.id, keyId)
            },
            onReactivateKey = { keyIdOrPrimary ->
                viewModel.reactivateExhaustedKey(liveProvider.id, keyIdOrPrimary)
            },
            onClearBackupKeyError = {
                viewModel.clearBackupKeyError(liveProvider.id)
            },
            onSave = { updated ->
                viewModel.saveCloudProvider(updated)
                editingProvider = null
            },
            onDismiss = {
                viewModel.clearBackupKeyError(liveProvider.id)
                editingProvider = null
            }
        )
    }

    if (showAddCustomProvider) {
        AddCustomProviderDialog(
            onSave = { name, url, key, model ->
                viewModel.addCustomProvider(name, url, key, model)
                showAddCustomProvider = false
            },
            onDismiss = { showAddCustomProvider = false }
        )
    }

    if (showCustomInstructions) {
        UserMemoryDialog(
            userMemoryEnabled = uiState.userMemoryEnabled,
            userPreferences = uiState.userPreferences,
            onToggleUserMemory = viewModel::toggleUserMemory,
            onAddPreference = viewModel::addUserPreference,
            onUpdatePreference = viewModel::updateUserPreference,
            onRemovePreference = viewModel::removeUserPreference,
            onClearPreferences = viewModel::clearUserPreferences,
            instructionsEnabled = uiState.customInstructionsEnabled,
            instructions = uiState.customInstructions,
            onToggleInstructions = viewModel::toggleCustomInstructions,
            onAddInstruction = viewModel::addCustomInstruction,
            onUpdateInstruction = viewModel::updateCustomInstruction,
            onRemoveInstruction = viewModel::removeCustomInstruction,
            onClearInstructions = viewModel::clearCustomInstructions,
            onDismiss = { showCustomInstructions = false }
        )
    }

    if (showPluginsDialog) {
        PluginsDialog(
            googlePluginEnabled = uiState.googlePluginEnabled,
            googleClientId = uiState.googleClientId,
            googleClientSecret = uiState.googleClientSecret,
            googleAccountEmail = uiState.googleAccountEmail,
            googleHasToken = uiState.googleHasToken,
            googleGmailEnabled = uiState.googleGmailEnabled,
            googleDriveEnabled = uiState.googleDriveEnabled,
            googleCalendarEnabled = uiState.googleCalendarEnabled,
            isGoogleAuthInProgress = uiState.isGoogleAuthInProgress,
            onToggleGooglePlugin = viewModel::toggleGooglePlugin,
            onUpdateGoogleCapabilities = viewModel::updateGoogleCapabilities,
            onConnectGoogleOAuth = viewModel::connectGoogleOAuth,
            onSaveGoogleManualToken = viewModel::saveGoogleManualToken,
            onDisconnectGoogle = viewModel::disconnectGoogleAccount,
            superPermissionsEnabled = uiState.superPermissionsPluginEnabled,
            searchFolders = uiState.superPermSearchFolders,
            onToggleSuperPermissions = viewModel::toggleSuperPermissionsPlugin,
            onAddSearchFolder = viewModel::addSuperPermSearchFolder,
            onRemoveSearchFolder = viewModel::removeSuperPermSearchFolder,
            isCubaDetected = uiState.isCubaDetected,
            cubaDetectedNumber = uiState.cubaDetectedNumber,
            cubaCarrierLabel = uiState.cubaCarrierLabel,
            etecsaPluginEnabled = uiState.etecsaPluginEnabled,
            etecsaMyNumber = uiState.etecsaMyNumber,
            etecsaSpecialNumbers = uiState.etecsaSpecialNumbers,
            onToggleEtecsaPlugin = viewModel::toggleEtecsaPlugin,
            onSaveEtecsaMyNumber = viewModel::saveEtecsaMyNumber,
            onAddEtecsaSpecialNumber = viewModel::addEtecsaSpecialNumber,
            onRemoveEtecsaSpecialNumber = viewModel::removeEtecsaSpecialNumber,
            onLaunchEtecsaUssd = viewModel::launchEtecsaUssd,
            onOpenEtecsaChat = {
                showPluginsDialog = false
                viewModel.openEtecsaChat()
            },
            onRefreshCubaDetection = viewModel::refreshCubaDetection,
            bancaPluginEnabled = uiState.bancaPluginEnabled,
            bancaSelectedBank = uiState.bancaSelectedBank,
            bancaPersonalCards = uiState.bancaPersonalCards,
            bancaTrustedCards = uiState.bancaTrustedCards,
            onToggleBancaPlugin = viewModel::toggleBancaPlugin,
            onSetBancaSelectedBank = viewModel::setBancaSelectedBank,
            onAddBancaPersonalCard = viewModel::addBancaPersonalCard,
            onRemoveBancaPersonalCard = viewModel::removeBancaPersonalCard,
            onAddBancaTrustedCard = viewModel::addBancaTrustedCard,
            onRemoveBancaTrustedCard = viewModel::removeBancaTrustedCard,
            onLaunchBancaUssd = viewModel::launchBancaUssd,
            onCheckBancaCardBalance = viewModel::checkBancaPersonalCardBalance,
            onOpenBancaChat = {
                showPluginsDialog = false
                viewModel.openBancaChat()
            },
            onDismiss = { showPluginsDialog = false }
        )
    }
}

@Composable
private fun CapabilityFilterRow(
    selected: ModelCapability?,
    onSelect: (ModelCapability?) -> Unit
) {
    val strings = LocalAppStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(strings.capAll) },
            modifier = Modifier.testTag("cap_chip_all")
        )
        ModelCapability.entries.filter { it != ModelCapability.AUDIO }.forEach { cap ->
            val label = when (cap) {
                ModelCapability.CHAT -> strings.capChat
                ModelCapability.VISION -> strings.capVision
                ModelCapability.IMAGE -> strings.capImage
                ModelCapability.AUDIO -> strings.capAudio
                ModelCapability.VOICE -> strings.capVoice
            }
            FilterChip(
                selected = selected == cap,
                onClick = { onSelect(cap) },
                label = { Text(label) },
                modifier = Modifier.testTag("cap_chip_${cap.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun EmptyMyModelsCard(
    onBrowseCatalog: () -> Unit,
    onImportFile: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("No Offline Models Installed", style = MaterialTheme.typography.titleLarge)
            Text(
                text = "Download a quantized GGUF model from the Catalog or import your own .gguf / .safetensors / .bin model file.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onBrowseCatalog, modifier = Modifier.testTag("browse_catalog_button")) {
                    Text("Browse Catalog")
                }
                OutlinedButton(onClick = onImportFile) {
                    Text("Import File")
                }
            }
        }
    }
}

@Composable
private fun compatibilityColors(tier: ModelCompatibilityTier): CompatibilityCardColors {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when (tier) {
        ModelCompatibilityTier.COMFORTABLE -> if (isDark) {
            CompatibilityCardColors(
                container = TierComfortableDarkContainer,
                border = TierComfortableDarkBorder,
                badgeBg = TierComfortableDarkBadgeBg,
                badgeText = TierComfortableDarkBadgeText
            )
        } else {
            CompatibilityCardColors(
                container = TierComfortableLightContainer,
                border = TierComfortableLightBorder,
                badgeBg = TierComfortableLightBadgeBg,
                badgeText = TierComfortableLightBadgeText
            )
        }
        ModelCompatibilityTier.RECOMMENDED -> if (isDark) {
            CompatibilityCardColors(
                container = TierRecommendedDarkContainer,
                border = TierRecommendedDarkBorder,
                badgeBg = TierRecommendedDarkBadgeBg,
                badgeText = TierRecommendedDarkBadgeText
            )
        } else {
            CompatibilityCardColors(
                container = TierRecommendedLightContainer,
                border = TierRecommendedLightBorder,
                badgeBg = TierRecommendedLightBadgeBg,
                badgeText = TierRecommendedLightBadgeText
            )
        }
        ModelCompatibilityTier.INCOMPATIBLE -> if (isDark) {
            CompatibilityCardColors(
                container = TierIncompatibleDarkContainer,
                border = TierIncompatibleDarkBorder,
                badgeBg = TierIncompatibleDarkBadgeBg,
                badgeText = TierIncompatibleDarkBadgeText
            )
        } else {
            CompatibilityCardColors(
                container = TierIncompatibleLightContainer,
                border = TierIncompatibleLightBorder,
                badgeBg = TierIncompatibleLightBadgeBg,
                badgeText = TierIncompatibleLightBadgeText
            )
        }
    }
}

private data class CompatibilityCardColors(
    val container: Color,
    val border: Color,
    val badgeBg: Color,
    val badgeText: Color
)

@Composable
private fun LocalModelCard(
    model: LocalModelEntity,
    isDownloaded: Boolean,
    isLoaded: Boolean,
    isExporting: Boolean = false,
    downloadProgress: DownloadProgressState?,
    compatibilityTier: ModelCompatibilityTier,
    isDownloadBlocked: Boolean,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onExport: () -> Unit = {},
    onDelete: () -> Unit
) {
    val strings = LocalAppStrings.current
    val tierColors = compatibilityColors(compatibilityTier)
    val tierBadgeLabel = when (compatibilityTier) {
        ModelCompatibilityTier.COMFORTABLE -> strings.compatBadgeComfortable
        ModelCompatibilityTier.RECOMMENDED -> strings.compatBadgeRecommended
        ModelCompatibilityTier.INCOMPATIBLE -> strings.compatBadgeIncompatible
    }
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = tierColors.container),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isLoaded) 2.dp else 1.25.dp,
                color = if (isLoaded) MaterialTheme.colorScheme.secondary else tierColors.border.copy(alpha = 0.72f),
                shape = RoundedCornerShape(18.dp)
            )
            .testTag("model_card_${model.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ModelFamilyBadge(family = model.family, size = 38.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = model.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            color = tierColors.badgeBg,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = tierBadgeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = tierColors.badgeText,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    val secondaryTag = if (model.secondaryCapabilities.isNotBlank()) {
                        " • +${model.secondaryCapabilities}"
                    } else {
                        ""
                    }
                    Text(
                        text = "${model.quantization} • ${model.runtimeEngine} • ${formatSizeGb(model.sizeBytes)} • ${model.recommendedMinRamGb}GB+ RAM$secondaryTag",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isLoaded) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = strings.modelInMemoryBadge,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            if (model.description.isNotBlank()) {
                Text(
                    text = model.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isDownloadBlocked) {
                Text(
                    text = strings.incompatibleLockedHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = tierColors.badgeText
                )
            }

            if (downloadProgress != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { downloadProgress.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val statusText = if (!downloadProgress.isQueued && downloadProgress.speedMbPerSec > 0.05f) {
                            "${downloadProgress.statusLabel} (${String.format("%.1f", downloadProgress.speedMbPerSec)} MB/s)"
                        } else {
                            downloadProgress.statusLabel
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (downloadProgress.isQueued) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onCancelDownload,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel download", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            } else if (isDownloaded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (isLoaded) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (isLoaded) strings.modelInMemoryBadge else strings.modelInstalledBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isLoaded) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = onExport,
                            enabled = !isExporting,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("export_model_${model.id}")
                        ) {
                            if (isExporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.SaveAlt,
                                    contentDescription = strings.saveModelToPhoneDesc
                                )
                            }
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("delete_model_${model.id}")
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete model")
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onDownload,
                        enabled = !isDownloadBlocked,
                        modifier = Modifier.testTag("download_model_${model.id}")
                    ) {
                        Icon(
                            imageVector = if (isDownloadBlocked) Icons.Rounded.Lock else Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(strings.downloadBtn)
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudProviderCard(
    provider: CloudProviderEntity,
    poolConfig: CloudProviderPoolConfig,
    isTesting: Boolean,
    testStatus: String?,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val providerType = remember(provider.type) {
        runCatching { CloudProviderType.valueOf(provider.type) }.getOrDefault(CloudProviderType.CUSTOM)
    }
    val apiPortalUrl = remember(providerType) { apiKeyPortalUrlFor(providerType) }
    val canEnable = provider.hasConfiguredParameters()
    val isActive = provider.isEnabled && canEnable
    val now = System.currentTimeMillis()
    val isPrimaryPaused = poolConfig.primaryExhaustedUntilMs > now
    val backupCount = poolConfig.backupKeys.size

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isActive) 1.5.dp else 1.dp,
                color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(18.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ModelFamilyBadge(family = provider.displayName, size = 36.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(provider.displayName, style = MaterialTheme.typography.titleMedium)
                        if (provider.lastTestedOk == true && canEnable) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Verified,
                                        contentDescription = strings.hybridTestedBadge,
                                        modifier = Modifier.size(12.dp),
                                        tint = MaterialTheme.colorScheme.secondary
                                    )
                                    Text(
                                        text = strings.hybridTestedBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        if (canEnable && poolConfig.autoSelectModel) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "Auto",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (backupCount > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "+$backupCount respaldo",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (isPrimaryPaused) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "Pausada",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = if (canEnable) {
                            "${provider.selectedModel} • ${provider.baseUrl}"
                        } else {
                            strings.configureParamsHint
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (canEnable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = isActive,
                    enabled = canEnable,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("provider_switch_${provider.id}")
                )
            }
            if (testStatus != null) {
                Text(
                    text = testStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (testStatus.startsWith("Error")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (apiPortalUrl != null) {
                    FilledTonalIconButton(
                        onClick = {
                            runCatching {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(apiPortalUrl)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("provider_api_link_${provider.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = "Obtener API key de ${provider.displayName}",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                }
                OutlinedButton(onClick = onEdit) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Configure")
                }
                Spacer(modifier = Modifier.size(8.dp))
                Button(onClick = onTest, enabled = !isTesting && canEnable) {
                    if (isTesting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(Icons.Rounded.Cloud, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Test")
                }
            }
        }
    }
}

private fun apiKeyPortalUrlFor(type: CloudProviderType): String? = when (type) {
    CloudProviderType.OPENAI -> "https://platform.openai.com/api-keys"
    CloudProviderType.ANTHROPIC -> "https://console.anthropic.com/settings/keys"
    CloudProviderType.GEMINI -> "https://aistudio.google.com/app/apikey"
    CloudProviderType.DEEPSEEK -> "https://platform.deepseek.com/api_keys"
    CloudProviderType.KIMI -> "https://platform.moonshot.ai/console/api-keys"
    CloudProviderType.OPENROUTER -> "https://openrouter.ai/settings/keys"
    CloudProviderType.OLLAMA -> "https://ollama.com/download"
    CloudProviderType.LM_STUDIO -> "https://lmstudio.ai/"
    CloudProviderType.CUSTOM -> null
}

@Composable
private fun ImportCapabilityDialog(
    onConfirm: (ModelCapability) -> Unit,
    onDismiss: () -> Unit
) {
    var selected by remember { mutableStateOf(ModelCapability.CHAT) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Model Type") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Choose the engine runtime for your imported model file:")
                ModelCapability.entries.filter { it != ModelCapability.AUDIO }.forEach { cap ->
                    FilterChip(
                        selected = selected == cap,
                        onClick = { selected = cap },
                        label = { Text("${cap.name} (${engineHint(cap)})") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selected) }) { Text("Import") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun EditCloudProviderDialog(
    provider: CloudProviderEntity,
    poolConfig: CloudProviderPoolConfig,
    isTestingBackupKey: Boolean,
    backupKeyError: String?,
    onToggleAutoSelectModel: (Boolean) -> Unit,
    onAddBackupKey: (String, String) -> Unit,
    onRemoveBackupKey: (String) -> Unit,
    onReactivateKey: (String) -> Unit,
    onClearBackupKeyError: () -> Unit,
    onSave: (CloudProviderEntity) -> Unit,
    onDismiss: () -> Unit
) {
    var baseUrl by remember(provider.id) { mutableStateOf(provider.baseUrl) }
    var apiKey by remember(provider.id) { mutableStateOf(provider.apiKey) }
    var selectedModel by remember(provider.id, provider.selectedModel) { mutableStateOf(provider.selectedModel) }
    var showKey by remember { mutableStateOf(false) }

    var newBackupKey by remember { mutableStateOf("") }
    var newBackupLabel by remember { mutableStateOf("") }
    var showNewBackupKey by remember { mutableStateOf(false) }

    val providerType = remember(provider.type) {
        runCatching { CloudProviderType.valueOf(provider.type) }.getOrDefault(CloudProviderType.CUSTOM)
    }
    val requiresApiKey = providerType !in setOf(
        CloudProviderType.OLLAMA,
        CloudProviderType.LM_STUDIO,
        CloudProviderType.CUSTOM
    )
    val paramsValid = baseUrl.trim().startsWith("http") &&
        selectedModel.trim().isNotBlank() &&
        (!requiresApiKey || apiKey.trim().isNotBlank())
    val canAddBackupKeys = provider.lastTestedOk == true && provider.apiKey.isNotBlank()
    val now = System.currentTimeMillis()
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configure ${provider.displayName}") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(if (requiresApiKey) "API Key *" else "API Key (optional)") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Toggle key visibility"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Selección automática del mejor modelo",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = if (poolConfig.autoSelectModel) {
                                "La app elige automáticamente la mejor versión disponible con tu API."
                            } else {
                                "Modo manual: se usará el ID de modelo que indiques abajo."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = poolConfig.autoSelectModel,
                        onCheckedChange = onToggleAutoSelectModel,
                        modifier = Modifier.testTag("auto_model_switch_${provider.id}")
                    )
                }

                OutlinedTextField(
                    value = selectedModel,
                    onValueChange = { selectedModel = it },
                    enabled = !poolConfig.autoSelectModel,
                    label = {
                        Text(if (poolConfig.autoSelectModel) "Modelo activo (automático)" else "Model ID (manual)")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                val presets = provider.availableModelsCsv.split(',').filter { it.isNotBlank() }
                if (presets.isNotEmpty() && !poolConfig.autoSelectModel) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presets.forEach { m ->
                            FilterChip(
                                selected = selectedModel == m,
                                onClick = { selectedModel = m },
                                label = { Text(m) }
                            )
                        }
                    }
                }

                HorizontalDivider()

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "APIs de respaldo (rotación diaria)",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }

                    if (!canAddBackupKeys) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Prueba y verifica primero la API principal para añadir APIs de respaldo.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    } else {
                        val primaryPaused = poolConfig.primaryExhaustedUntilMs > now
                        Surface(
                            color = if (primaryPaused) {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Principal • ${CloudKeyRotationHelper.maskApiKey(provider.apiKey)}",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Text(
                                        text = if (primaryPaused) {
                                            "Pausada hasta mañana (${timeFormatter.format(Date(poolConfig.primaryExhaustedUntilMs))})"
                                        } else {
                                            "Verificada y activa"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (primaryPaused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                                    )
                                }
                                if (primaryPaused) {
                                    TextButton(
                                        onClick = { onReactivateKey(CloudKeyRotationHelper.PRIMARY_KEY_ID) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Reactivar")
                                    }
                                }
                            }
                        }

                        poolConfig.backupKeys.forEachIndexed { idx, entry ->
                            val isPaused = entry.exhaustedUntilMs > now
                            Surface(
                                color = if (isPaused) {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${entry.label.ifBlank { "Respaldo ${idx + 1}" }} • ${CloudKeyRotationHelper.maskApiKey(entry.apiKey)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isPaused) Icons.Rounded.Schedule else Icons.Rounded.Verified,
                                                contentDescription = null,
                                                modifier = Modifier.size(12.dp),
                                                tint = if (isPaused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                                            )
                                            Text(
                                                text = if (isPaused) {
                                                    "Pausada hasta mañana (${timeFormatter.format(Date(entry.exhaustedUntilMs))})"
                                                } else {
                                                    "Verificada"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isPaused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                    }
                                    if (isPaused) {
                                        TextButton(
                                            onClick = { onReactivateKey(entry.id) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Reactivar")
                                        }
                                    }
                                    IconButton(
                                        onClick = { onRemoveBackupKey(entry.id) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Eliminar API de respaldo",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = newBackupKey,
                            onValueChange = {
                                newBackupKey = it
                                if (backupKeyError != null) onClearBackupKeyError()
                            },
                            label = { Text("Nueva API key de respaldo") },
                            singleLine = true,
                            visualTransformation = if (showNewBackupKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showNewBackupKey = !showNewBackupKey }) {
                                    Icon(
                                        if (showNewBackupKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = "Mostrar u ocultar clave"
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("backup_api_key_input_${provider.id}")
                        )
                        OutlinedTextField(
                            value = newBackupLabel,
                            onValueChange = { newBackupLabel = it },
                            label = { Text("Etiqueta opcional (ej: Cuenta 2)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (backupKeyError != null) {
                            Text(
                                text = backupKeyError,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        var previousBackupCount by remember(provider.id) { mutableStateOf(poolConfig.backupKeys.size) }
                        LaunchedEffect(poolConfig.backupKeys.size) {
                            if (poolConfig.backupKeys.size > previousBackupCount) {
                                newBackupKey = ""
                                newBackupLabel = ""
                            }
                            previousBackupCount = poolConfig.backupKeys.size
                        }
                        FilledTonalButton(
                            onClick = {
                                onAddBackupKey(newBackupKey.trim(), newBackupLabel.trim())
                            },
                            enabled = !isTestingBackupKey && newBackupKey.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("add_backup_key_button_${provider.id}")
                        ) {
                            if (isTestingBackupKey) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(if (isTestingBackupKey) "Verificando..." else "Probar y añadir")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = paramsValid,
                onClick = {
                    val trimmedUrl = baseUrl.trim()
                    val trimmedKey = apiKey.trim()
                    val trimmedModel = selectedModel.trim()
                    val changed = trimmedUrl != provider.baseUrl ||
                        trimmedKey != provider.apiKey ||
                        (!poolConfig.autoSelectModel && trimmedModel != provider.selectedModel)
                    onSave(
                        provider.copy(
                            baseUrl = trimmedUrl,
                            apiKey = trimmedKey,
                            selectedModel = trimmedModel,
                            isConfigured = true,
                            isEnabled = true,
                            lastTestedOk = if (changed) null else provider.lastTestedOk
                        )
                    )
                }
            ) { Text("Save & Enable") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AddCustomProviderDialog(
    onSave: (String, String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("http://192.168.1.100:11434/v1") }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("llama3.2") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add OpenAI-Compatible Endpoint") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Provider Name") })
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Base URL (/v1)") })
                OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("API Key (optional for LAN)") })
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Model ID") })
            }
        },
        confirmButton = {
            Button(onClick = { onSave(name, url, key, model) }) { Text("Add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun RecommendedCarouselCard(
    model: LocalModelEntity,
    deviceProfile: DeviceHardwareProfile?,
    isLoaded: Boolean,
    downloadProgress: DownloadProgressState?,
    downloadLabel: String,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit
) {
    val tier = DeviceAdvisor.assessCompatibility(model, deviceProfile)
    val tierColors = compatibilityColors(tier)
    val strings = LocalAppStrings.current
    val tierLabel = when (tier) {
        ModelCompatibilityTier.COMFORTABLE -> strings.compatBadgeComfortable
        ModelCompatibilityTier.RECOMMENDED -> strings.compatBadgeRecommended
        ModelCompatibilityTier.INCOMPATIBLE -> strings.compatBadgeIncompatible
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = tierColors.container),
        modifier = Modifier
            .width(268.dp)
            .border(
                width = if (isLoaded) 2.dp else 1.25.dp,
                color = if (isLoaded) MaterialTheme.colorScheme.secondary else tierColors.border.copy(alpha = 0.72f),
                shape = RoundedCornerShape(18.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ModelFamilyBadge(family = model.family, size = 34.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${model.quantization} • ${formatSizeGb(model.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    color = tierColors.badgeBg,
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = tierLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = tierColors.badgeText,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Text(
                text = model.description.ifBlank { "${model.runtimeEngine} • ${model.capability}" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.height(34.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${model.recommendedMinRamGb.toInt()}+ GB RAM",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )

                if (downloadProgress != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CircularProgressIndicator(
                            progress = { downloadProgress.progress },
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp
                        )
                        Text(
                            text = if (downloadProgress.isQueued) {
                                strings.queuedStatusLabel
                            } else {
                                "${(downloadProgress.progress * 100).toInt()}%"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (downloadProgress.isQueued) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        )
                        IconButton(onClick = onCancelDownload, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel download", modifier = Modifier.size(16.dp))
                        }
                    }
                } else if (model.isDownloaded) {
                    Surface(
                        color = if (isLoaded) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            if (isLoaded) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = strings.modelInMemoryBadge,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                text = if (isLoaded) strings.modelInMemoryBadge else strings.modelInstalledBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isLoaded) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                } else {
                    Button(
                        onClick = onDownload,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("carousel_download_${model.id}")
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(4.dp))
                        Text(downloadLabel, maxLines = 1)
                    }
                }
            }
        }
    }
}

private fun formatSizeGb(bytes: Long): String {
    return if (bytes >= 1_000_000_000L) {
        String.format("%.2f GB", bytes / (1024f * 1024f * 1024f))
    } else {
        String.format("%.0f MB", bytes / (1024f * 1024f))
    }
}

private fun engineHint(cap: ModelCapability): String = when (cap) {
    ModelCapability.CHAT -> "llama.cpp"
    ModelCapability.VISION -> "llama.cpp VLM"
    ModelCapability.IMAGE -> "stable-diffusion.cpp"
    ModelCapability.AUDIO -> "Audio / Sherpa-ONNX"
    ModelCapability.VOICE -> "Sherpa-ONNX + Silero VAD"
}

@Composable
private fun CloudProxyCard(isConfigured: Boolean) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isConfigured) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (isConfigured) {
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = RoundedCornerShape(18.dp)
            )
            .testTag("cloud_proxy_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cloud,
                    contentDescription = null,
                    tint = if (isConfigured) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
                Text(
                    text = "Acceso automático para países restringidos",
                    style = MaterialTheme.typography.titleSmall
                )
            }
            Text(
                text = "Funciona de forma automática sin que tengas que activar nada: las APIs con bloqueo regional (OpenAI, Claude, Gemini, OpenRouter, etc.) usan el Cloudflare Worker del proyecto; DeepSeek, Kimi y modelos locales van directos (y solo usan el Worker si detectan un bloqueo por país). Tu API key y tus mensajes no se guardan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isConfigured) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                }
            ) {
                Text(
                    text = if (isConfigured) {
                        "Automático • Solo APIs con bloqueo regional"
                    } else {
                        "Pendiente de configurar en GitHub Secrets"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isConfigured) {
                        MaterialTheme.colorScheme.onSecondary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

