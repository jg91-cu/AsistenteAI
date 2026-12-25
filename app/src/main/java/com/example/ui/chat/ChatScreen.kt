package com.example.ui.chat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.agent.AgentRuntimeState
import com.example.agent.AgentStatus
import com.example.data.local.AttachmentType
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.CloudProviderEntity
import com.example.data.local.CloudProviderType
import com.example.data.local.MessageRole
import com.example.data.local.ModelCapability
import com.example.data.prefs.AgentVoiceGender
import com.example.ui.components.AssistantActivityBanner
import com.example.ui.components.AssistantActivityState
import com.example.data.prefs.SpeechRecognitionMode
import com.example.engine.BancaRemotaPluginExecutor
import com.example.engine.BancaWorkflowPhase
import com.example.engine.ChatMediaAction
import com.example.engine.DocumentExportHelper
import com.example.engine.EtecsaPluginExecutor
import com.example.engine.MediaFileMatch
import com.example.engine.SherpaOnnxSpeechEngine
import com.example.engine.ToolTagSanitizer
import com.example.ui.components.MarkdownMessageText
import com.example.ui.components.ModelFamilyBadge
import com.example.ui.components.VividAgentOrbCanvas
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

import com.example.ui.models.ModelsTab

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onNavigateToModels: () -> Unit,
    onNavigateToModelsTab: (ModelsTab) -> Unit = { onNavigateToModels() },
    onNavigateToSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val strings = LocalAppStrings.current

    var inputText by remember { mutableStateOf("") }
    var editingMessage by remember { mutableStateOf<ChatMessageEntity?>(null) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    var pendingCameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var showOverlayPermissionDialog by remember { mutableStateOf(false) }
    var missingAttachmentModelType by remember { mutableStateOf<String?>(null) }

    val copyMessageToClipboard: (String) -> Unit = { text ->
        clipboard.setText(AnnotatedString(text))
        scope.launch {
            snackbarHostState.showSnackbar(strings.copiedToClipboardMsg)
        }
    }

    var pendingSaveDocFile by remember { mutableStateOf<File?>(null) }

    val saveDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val destUri = result.data?.data
        val srcFile = pendingSaveDocFile
        pendingSaveDocFile = null
        if (result.resultCode == Activity.RESULT_OK && destUri != null && srcFile != null && srcFile.exists()) {
            scope.launch {
                val saved = runCatching {
                    context.contentResolver.openOutputStream(destUri)?.use { out ->
                        srcFile.inputStream().use { input -> input.copyTo(out) }
                    } ?: error("No output stream")
                }.isSuccess
                snackbarHostState.showSnackbar(
                    if (saved) "Archivo guardado: ${srcFile.name}" else "No se pudo guardar el archivo."
                )
            }
        }
    }

    val openGeneratedDocument: (String, String) -> Unit = { path, name ->
        val file = File(path)
        if (!file.exists()) {
            scope.launch { snackbarHostState.showSnackbar("El archivo ya no está disponible.") }
        } else {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val mime = DocumentExportHelper.mimeTypeForFileName(name)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val opened = runCatching { context.startActivity(viewIntent) }.isSuccess
            if (!opened) {
                val label = DocumentExportHelper.formatLabelForFileName(name)
                scope.launch {
                    snackbarHostState.showSnackbar("No hay una app instalada para abrir archivos $label. Usa Guardar o Compartir.")
                }
            }
        }
    }

    val saveGeneratedDocument: (String, String) -> Unit = { path, name ->
        val file = File(path)
        if (!file.exists()) {
            scope.launch { snackbarHostState.showSnackbar("El archivo ya no está disponible.") }
        } else {
            pendingSaveDocFile = file
            val createIntent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = DocumentExportHelper.mimeTypeForFileName(name)
                putExtra(Intent.EXTRA_TITLE, name)
            }
            saveDocLauncher.launch(createIntent)
        }
    }

    val shareGeneratedDocument: (String, String) -> Unit = { path, name ->
        val file = File(path)
        if (!file.exists()) {
            scope.launch { snackbarHostState.showSnackbar("El archivo ya no está disponible.") }
        } else {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val mime = DocumentExportHelper.mimeTypeForFileName(name)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Compartir $name"))
        }
    }

    val shareMessageText: (String) -> Unit = { text ->
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(shareIntent, strings.shareMessageTitle))
    }

    val supportsVision = remember(
        uiState.engineState.loadedVisionModel,
        uiState.downloadedLocalModels,
        uiState.enabledCloudProviders,
        uiState.isOnline
    ) {
        modelSupportsVision(uiState)
    }
    val supportsDocument = remember(
        uiState.engineState.loadedChatModel,
        uiState.downloadedLocalModels,
        uiState.enabledCloudProviders,
        uiState.isOnline
    ) {
        modelSupportsDocument(uiState)
    }
    val supportsLocalImageGen = uiState.engineState.loadedImageModel != null ||
        uiState.downloadedLocalModels.any { it.capability == ModelCapability.IMAGE.name }

    val listState = rememberLazyListState()
    LaunchedEffect(uiState.messages.size, uiState.messages.lastOrNull()?.content?.length) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.attachImage(uri)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val captured = pendingCameraUri
        if (success && captured != null) {
            viewModel.attachImage(captured)
        }
    }

    fun launchCameraCapture() {
        val cameraDir = File(context.cacheDir, "camera").apply { mkdirs() }
        val photoFile = File(cameraDir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            photoFile
        )
        pendingCameraUri = uri
        cameraLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCameraCapture()
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.attachDocument(uri)
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                showAttachmentSheet = false
                viewModel.sendMessage(spoken, speakReply = true)
            }
        } else if (!SherpaOnnxSpeechEngine.isAndroidAgentSttAvailable(context)) {
            viewModel.requestShowInstallOfflineSttDialog()
        }
        viewModel.resumeWakeWordIfConfigured()
    }

    fun triggerChatVoiceInput() {
        if (uiState.speechRecognitionMode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX) {
            when {
                uiState.isRecordingOfflineDictation -> viewModel.stopOfflineDictation()
                uiState.activeOfflineSttModel == null -> viewModel.requestShowInstallOfflineSttDialog()
                else -> viewModel.startOfflineDictation { spoken ->
                    showAttachmentSheet = false
                    viewModel.sendMessage(spoken, speakReply = true)
                }
            }
        } else {
            if (!SherpaOnnxSpeechEngine.isAndroidSpeechAvailable(context)) {
                viewModel.requestShowInstallOfflineSttDialog()
                return
            }
            viewModel.pauseWakeWordForChatMic()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to AsistenteAI")
            }
            runCatching { speechLauncher.launch(intent) }
                .onFailure {
                    viewModel.resumeWakeWordIfConfigured()
                    viewModel.requestShowInstallOfflineSttDialog()
                }
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            triggerChatVoiceInput()
        }
    }

    val orbVoicePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceCommandFromOrb()
        }
    }

    val agentOrbPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            viewModel.toggleAgentBackgroundListening(true)
            if (!Settings.canDrawOverlays(context)) {
                showOverlayPermissionDialog = true
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            ChatHistoryDrawerContent(
                sessions = uiState.sessions,
                activeSessionId = uiState.activeSession?.id,
                onNewChat = {
                    viewModel.createNewSession()
                    scope.launch { drawerState.close() }
                },
                onSelectSession = { id ->
                    viewModel.selectSession(id)
                    scope.launch { drawerState.close() }
                },
                onTogglePin = viewModel::togglePinSession,
                onDelete = viewModel::deleteSession
            )
        }
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = { scope.launch { drawerState.open() } },
                            modifier = Modifier.testTag("chat_drawer_button")
                        ) {
                            Icon(Icons.Rounded.Menu, contentDescription = "Open chat history")
                        }
                    },
                    title = {
                        Text(
                            text = "AsistenteAI",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        if (uiState.messages.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    val md = viewModel.exportActiveSessionMarkdown()
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, md)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Export AsistenteAI Chat"))
                                },
                                modifier = Modifier.testTag("export_chat_button")
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = "Export chat")
                            }
                        }
                        IconButton(
                            onClick = onNavigateToModels,
                            modifier = Modifier.testTag("chat_topbar_models_button")
                        ) {
                            Icon(Icons.Rounded.Memory, contentDescription = strings.navModels)
                        }
                        IconButton(
                            onClick = onNavigateToSettings,
                            modifier = Modifier.testTag("chat_topbar_settings_button")
                        ) {
                            Icon(Icons.Rounded.Settings, contentDescription = strings.navSettings)
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding()
            ) {
                uiState.statusNotice?.let { notice ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = viewModel::clearStatusNotice,
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss notice", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                val isFirstEntryEmptyChat = uiState.hasResolvedInitialSession &&
                    uiState.messages.isEmpty() &&
                    uiState.activeSession == null

                AnimatedVisibility(
                    visible = uiState.agentEnabled,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    AgentVoiceOrbPanel(
                        agentName = uiState.agentName,
                        agentState = uiState.agentRuntimeState,
                        agentBackgroundEnabled = uiState.agentBackgroundEnabled,
                        isFirstEntryEmptyChat = isFirstEntryEmptyChat,
                        hasConfiguredModels = uiState.hasConfiguredModels,
                        onNavigateToModels = onNavigateToModels,
                        onToggleBackgroundWake = { wantEnable ->
                            if (!wantEnable) {
                                viewModel.toggleAgentBackgroundListening(false)
                            } else {
                                val perms = buildList {
                                    add(Manifest.permission.RECORD_AUDIO)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }
                                val missing = perms.filter {
                                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                                }
                                if (missing.isEmpty()) {
                                    viewModel.toggleAgentBackgroundListening(true)
                                    if (!Settings.canDrawOverlays(context)) {
                                        showOverlayPermissionDialog = true
                                    }
                                } else {
                                    agentOrbPermissionLauncher.launch(missing.toTypedArray())
                                }
                            }
                        },
                        onTapOrb = {
                            if (!viewModel.onAgentOrbTapped()) {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    viewModel.startVoiceCommandFromOrb()
                                } else {
                                    orbVoicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        }
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (uiState.messages.isEmpty()) {
                        if (!uiState.hasConfiguredModels && uiState.hasResolvedInitialSession) {
                            FirstRunModelGuideCard(
                                onDownloadLocal = { onNavigateToModelsTab(ModelsTab.CATALOG) },
                                onImportModel = { onNavigateToModelsTab(ModelsTab.MY_MODELS) },
                                onConfigureCloud = { onNavigateToModelsTab(ModelsTab.CLOUD_APIS) }
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(uiState.messages, key = { it.id }) { msg ->
                                ChatMessageBubble(
                                    message = msg,
                                    isStreaming = uiState.streamingMessageId == msg.id,
                                    isGenerating = uiState.isGenerating,
                                    liveTps = if (uiState.streamingMessageId == msg.id) uiState.liveTokensPerSec else msg.tokensPerSec,
                                    assistantActivity = if (uiState.streamingMessageId == msg.id) uiState.assistantActivity else null,
                                    agentVoiceGender = uiState.agentVoiceGender,
                                    showGoToModelsAction = !uiState.hasConfiguredModels &&
                                        msg.role == MessageRole.ASSISTANT.name &&
                                        !msg.isError &&
                                        msg.content == strings.assistantNeedsModelsMessage,
                                    mediaAction = uiState.mediaActions[msg.id],
                                    isFlashlightOn = uiState.isFlashlightOn,
                                    onPlayMedia = viewModel::playMediaItem,
                                    onOpenYouTubeSearch = viewModel::openYouTubeSearch,
                                    onToggleFlashlight = viewModel::toggleFlashlight,
                                    onOpenConnectivityPanel = viewModel::openConnectivityPanel,
                                    onOpenApp = viewModel::openAppByName,
                                    onNavigateToModels = onNavigateToModels,
                                    onCopy = { copyMessageToClipboard(msg.content) },
                                    onShare = { shareMessageText(msg.content) },
                                    onOpenDocument = openGeneratedDocument,
                                    onSaveDocument = saveGeneratedDocument,
                                    onShareDocument = shareGeneratedDocument,
                                    onEdit = if (msg.role == MessageRole.USER.name) {
                                        { editingMessage = msg }
                                    } else null,
                                    onRegenerate = if (msg.id == uiState.messages.lastOrNull()?.id && msg.role == MessageRole.ASSISTANT.name && !uiState.isGenerating) {
                                        { viewModel.regenerateLastResponse() }
                                    } else null
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showAttachmentSheet,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 6.dp,
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                            )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = strings.attachTitle,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                IconButton(
                                    onClick = { showAttachmentSheet = false },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Close attachments",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            ListItem(
                                headlineContent = { Text(strings.attachCamera) },
                                supportingContent = {
                                    Text(if (supportsVision) strings.attachCameraSubtitle else strings.visionUnsupportedHint)
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.Rounded.CameraAlt,
                                        contentDescription = strings.attachCamera,
                                        tint = if (supportsVision) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        showAttachmentSheet = false
                                        if (!supportsVision) {
                                            missingAttachmentModelType = "photo"
                                        } else {
                                            val hasCam = ContextCompat.checkSelfPermission(
                                                context, Manifest.permission.CAMERA
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (hasCam) launchCameraCapture()
                                            else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                        }
                                    }
                                    .testTag("attach_sheet_camera")
                            )
                            ListItem(
                                headlineContent = { Text(strings.attachImages) },
                                supportingContent = {
                                    Text(if (supportsVision) strings.attachImagesSubtitle else strings.visionUnsupportedHint)
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.Rounded.Image,
                                        contentDescription = strings.attachImages,
                                        tint = if (supportsVision) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        showAttachmentSheet = false
                                        if (!supportsVision) {
                                            missingAttachmentModelType = "photo"
                                        } else {
                                            photoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        }
                                    }
                                    .testTag("attach_sheet_images")
                            )
                            ListItem(
                                headlineContent = { Text(strings.attachDocument) },
                                supportingContent = {
                                    Text(
                                        if (supportsDocument) strings.attachDocumentSubtitle
                                        else "Requiere un modelo local de Chat o una API en la nube"
                                    )
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.Rounded.Description,
                                        contentDescription = strings.attachDocument,
                                        tint = if (supportsDocument) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        showAttachmentSheet = false
                                        if (!supportsDocument) {
                                            missingAttachmentModelType = "document"
                                        } else {
                                            documentPickerLauncher.launch(
                                                arrayOf(
                                                    "application/pdf",
                                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                                    "text/*"
                                                )
                                            )
                                        }
                                    }
                                    .testTag("attach_sheet_document")
                            )
                            if (supportsLocalImageGen) {
                                ListItem(
                                    headlineContent = { Text(strings.attachImageGen) },
                                    supportingContent = { Text(strings.attachImageGenSubtitle) },
                                    leadingContent = {
                                        Icon(
                                            Icons.Rounded.Palette,
                                            contentDescription = strings.attachImageGen,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            showAttachmentSheet = false
                                            viewModel.toggleImageGenerationMode()
                                        }
                                        .testTag("attach_sheet_sd")
                                )
                            }
                        }
                    }
                }

                uiState.offlineSttDownloadProgress?.let { dl ->
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${dl.statusLabel} (${(dl.progress * 100).toInt()}%)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = viewModel::cancelOfflineSttDownload,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Cancel offline voice download",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = { dl.progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = uiState.isRecordingOfflineDictation || uiState.isTranscribingOfflineDictation,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (uiState.isTranscribingOfflineDictation) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.5.dp
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size((14 + (uiState.offlineDictationAmplitude * 10f)).dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                )
                            }
                            Text(
                                text = when {
                                    uiState.isTranscribingOfflineDictation -> strings.speechTranscribingOffline
                                    uiState.offlineDictationPartial.isNotBlank() -> uiState.offlineDictationPartial
                                    else -> strings.speechListeningOffline
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (uiState.isRecordingOfflineDictation) {
                                IconButton(
                                    onClick = viewModel::stopOfflineDictation,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Stop,
                                        contentDescription = "Finish dictation",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                if (uiState.activeSession?.id == BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID) {
                    when (val phase = uiState.bancaWorkflowPhase) {
                        is BancaWorkflowPhase.AwaitingAccountSelection -> {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .testTag("banca_account_picker_panel")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.AccountBalance,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = strings.bancaSelectAccountPromptTitle,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                        }
                                        TextButton(
                                            onClick = viewModel::cancelBancaWorkflow,
                                            modifier = Modifier.testTag("banca_cancel_workflow_btn")
                                        ) {
                                            Text(strings.bancaCancelPendingBtn)
                                        }
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        phase.cards.forEach { card ->
                                            FilledTonalButton(
                                                onClick = { viewModel.selectBancaPersonalCard(card) },
                                                modifier = Modifier.testTag("banca_pick_card_${card.id}")
                                            ) {
                                                Text(
                                                    text = "${card.alias} (${card.bank}) • ${BancaRemotaPluginExecutor.maskCardNumber(card.cardNumber)}",
                                                    style = MaterialTheme.typography.labelMedium
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        is BancaWorkflowPhase.WaitingPagoXMovilAuthSms -> {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .testTag("banca_waiting_sms_banner")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Text(
                                            text = String.format(strings.bancaWaitingSmsBanner, phase.bank),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        FilledTonalButton(
                                            onClick = viewModel::confirmBancaAlreadyAuthenticated,
                                            modifier = Modifier.testTag("banca_already_auth_btn")
                                        ) {
                                            Text(strings.bancaAlreadyAuthBtn, style = MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton(
                                            onClick = viewModel::cancelBancaWorkflow,
                                            modifier = Modifier.testTag("banca_cancel_waiting_btn")
                                        ) {
                                            Text(strings.bancaCancelPendingBtn, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                        BancaWorkflowPhase.Idle -> Unit
                    }
                }

                ChatComposerBar(
                    inputText = inputText,
                    onInputChange = { inputText = it },
                    uiState = uiState,
                    onOpenAttachments = { showAttachmentSheet = !showAttachmentSheet },
                    onVoiceInput = {
                        val hasAudio = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasAudio) {
                            triggerChatVoiceInput()
                        } else {
                            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onToggleImageGen = viewModel::toggleImageGenerationMode,
                    onClearAttachments = viewModel::clearPendingAttachments,
                    onSend = {
                        val textToSend = inputText
                        inputText = ""
                        showAttachmentSheet = false
                        viewModel.sendMessage(textToSend)
                    },
                    onStop = viewModel::stopGeneration
                )
            }
        }
    }

    if (uiState.showInstallOfflineSttDialog) {
        AlertDialog(
            onDismissRequest = viewModel::dismissInstallOfflineSttDialog,
            title = { Text(strings.speechInstallPromptTitle) },
            text = { Text(strings.speechInstallPromptBody) },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmInstallOfflineStt,
                    modifier = Modifier.testTag("confirm_install_offline_stt_button")
                ) {
                    Text(strings.speechInstallConfirmBtn)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissInstallOfflineSttDialog) {
                    Text("Cancel")
                }
            }
        )
    }

    editingMessage?.let { msgToEdit ->
        EditChatMessageDialog(
            initialText = msgToEdit.content,
            onConfirm = { newText ->
                editingMessage = null
                viewModel.editMessageAndRegenerate(msgToEdit, newText)
            },
            onDismiss = { editingMessage = null }
        )
    }

    if (showOverlayPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showOverlayPermissionDialog = false },
            title = { Text(strings.overlayPermissionTitle) },
            text = { Text(String.format(strings.overlayPermissionBody, uiState.agentName)) },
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
                    modifier = Modifier.testTag("confirm_overlay_permission_chat_button")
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

    missingAttachmentModelType?.let { type ->
        val isPhoto = type == "photo"
        AlertDialog(
            onDismissRequest = { missingAttachmentModelType = null },
            title = {
                Text(
                    if (isPhoto) "Se requiere un modelo de visión"
                    else "Se requiere un modelo para documentos"
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (isPhoto) {
                            "Para analizar una foto, primero descarga un modelo local de Visión o conecta una API en la nube compatible. Después podrás subir la foto."
                        } else {
                            "Para analizar un documento, primero descarga un modelo local de Chat o conecta una API en la nube. Después podrás subir el archivo."
                        }
                    )
                    Button(
                        onClick = {
                            missingAttachmentModelType = null
                            onNavigateToModelsTab(ModelsTab.CATALOG)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("missing_attachment_download_local_button")
                    ) {
                        Text("Descargar modelo local")
                    }
                    FilledTonalButton(
                        onClick = {
                            missingAttachmentModelType = null
                            onNavigateToModelsTab(ModelsTab.CLOUD_APIS)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("missing_attachment_connect_cloud_button")
                    ) {
                        Text("Conectar API en la nube")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { missingAttachmentModelType = null },
                    modifier = Modifier.testTag("missing_attachment_cancel_button")
                ) {
                    Text("Cancelar")
                }
            }
        )
    }
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessageEntity,
    isStreaming: Boolean,
    isGenerating: Boolean,
    liveTps: Float,
    assistantActivity: AssistantActivityState? = null,
    agentVoiceGender: AgentVoiceGender = AgentVoiceGender.MALE,
    showGoToModelsAction: Boolean = false,
    mediaAction: ChatMediaAction? = null,
    isFlashlightOn: Boolean = false,
    onPlayMedia: (MediaFileMatch) -> Unit = {},
    onOpenYouTubeSearch: (String) -> Unit = {},
    onToggleFlashlight: () -> Unit = {},
    onOpenConnectivityPanel: () -> Unit = {},
    onOpenApp: (String) -> Unit = {},
    onNavigateToModels: () -> Unit = {},
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onOpenDocument: (String, String) -> Unit = { _, _ -> },
    onSaveDocument: (String, String) -> Unit = { _, _ -> },
    onShareDocument: (String, String) -> Unit = { _, _ -> },
    onEdit: (() -> Unit)?,
    onRegenerate: (() -> Unit)?
) {
    val strings = LocalAppStrings.current
    val isUser = message.role == MessageRole.USER.name
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (!isUser) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 4.dp)
            ) {
                ModelFamilyBadge(family = message.modelLabel.ifBlank { "AI" }, size = 22.dp)
                Text(
                    text = message.modelLabel.ifBlank { "AsistenteAI" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (liveTps > 0.1f) {
                    Text(
                        text = String.format("%.1f tok/s", liveTps),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(
                topStart = if (isUser) 18.dp else 4.dp,
                topEnd = if (isUser) 4.dp else 18.dp,
                bottomStart = 18.dp,
                bottomEnd = 18.dp
            ),
            color = when {
                message.isError -> MaterialTheme.colorScheme.errorContainer
                isUser -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceContainer
            },
            modifier = Modifier.widthIn(max = 560.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (message.attachmentType == AttachmentType.IMAGE.name && message.attachmentUri.isNotBlank()) {
                    AsyncImage(
                        model = message.attachmentUri,
                        contentDescription = "Attached user image",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                } else if (isUser && message.attachmentType == AttachmentType.DOCUMENT.name && message.attachmentName.isNotBlank()) {
                    AssistChip(
                        onClick = {},
                        label = { Text(message.attachmentName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null) }
                    )
                }

                if (message.generatedImagePath.isNotBlank()) {
                    AsyncImage(
                        model = File(message.generatedImagePath),
                        contentDescription = "Locally generated image",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }

                if (isUser) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    AnimatedVisibility(
                        visible = isStreaming && assistantActivity != null,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        if (assistantActivity != null) {
                            AssistantActivityBanner(
                                activity = assistantActivity,
                                gender = agentVoiceGender,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                    }
                    val sanitized = remember(message.content) { ToolTagSanitizer.strip(message.content) }
                    if (sanitized.isNotBlank()) {
                        MarkdownMessageText(
                            markdown = sanitized,
                            isStreaming = isStreaming
                        )
                    }
                    if (message.attachmentType == AttachmentType.DOCUMENT.name &&
                        message.attachmentName.isNotBlank() &&
                        message.attachmentUri.isNotBlank()
                    ) {
                        GeneratedDocumentCard(
                            fileName = message.attachmentName,
                            filePath = message.attachmentUri,
                            onOpen = { onOpenDocument(message.attachmentUri, message.attachmentName) },
                            onSave = { onSaveDocument(message.attachmentUri, message.attachmentName) },
                            onShare = { onShareDocument(message.attachmentUri, message.attachmentName) }
                        )
                    }
                }
                if (showGoToModelsAction) {
                    FilledTonalButton(
                        onClick = onNavigateToModels,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("bubble_go_to_models_button")
                    ) {
                        Text(strings.goToModelsBtn)
                    }
                }
                if (mediaAction != null && !isUser) {
                    if (mediaAction.matches.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            mediaAction.matches.forEachIndexed { idx, item ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                            RoundedCornerShape(14.dp)
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 10.dp, top = 6.dp, bottom = 6.dp, end = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = if (item.isVideo) {
                                                MaterialTheme.colorScheme.tertiaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.secondaryContainer
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = if (item.isVideo) {
                                                        Icons.Rounded.Videocam
                                                    } else {
                                                        Icons.Rounded.MusicNote
                                                    },
                                                    contentDescription = null,
                                                    tint = if (item.isVideo) {
                                                        MaterialTheme.colorScheme.onTertiaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onSecondaryContainer
                                                    },
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${idx + 1}. ${item.name}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val sizeLabel = formatMediaBytes(item.sizeBytes)
                                            val meta = listOfNotNull(
                                                item.source.takeIf { it.isNotBlank() },
                                                sizeLabel.takeIf { it.isNotBlank() }
                                            ).joinToString(" • ")
                                            if (meta.isNotBlank()) {
                                                Text(
                                                    text = meta,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        FilledTonalIconButton(
                                            onClick = { onPlayMedia(item) },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("play_media_btn_${message.id}_$idx")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = "${strings.playExternalBtnLabel} ${item.name}",
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (mediaAction.showYouTubePrompt) {
                        FilledTonalButton(
                            onClick = { onOpenYouTubeSearch(mediaAction.query) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("open_youtube_search_btn_${message.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SmartDisplay,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(strings.openYouTubeBtnLabel)
                        }
                    }
                    if (mediaAction.pluginButtons.isNotEmpty()) {
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            mediaAction.pluginButtons.forEachIndexed { idx, btn ->
                                when (btn.type) {
                                    "TORCH" -> {
                                        if (isFlashlightOn) {
                                            Button(
                                                onClick = onToggleFlashlight,
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("plugin_torch_toggle_${message.id}_$idx")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.FlashlightOn,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(strings.torchOnBtnLabel)
                                            }
                                        } else {
                                            FilledTonalButton(
                                                onClick = onToggleFlashlight,
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("plugin_torch_toggle_${message.id}_$idx")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.FlashlightOff,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(strings.torchOffBtnLabel)
                                            }
                                        }
                                    }
                                    "NETWORK_PANEL" -> {
                                        FilledTonalButton(
                                            onClick = onOpenConnectivityPanel,
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("plugin_network_panel_${message.id}_$idx")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Wifi,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(strings.openNetworkPanelBtnLabel)
                                        }
                                    }
                                    "OPEN_APP" -> {
                                        if (btn.arg.isNotBlank()) {
                                            FilledTonalButton(
                                                onClick = { onOpenApp(btn.arg) },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("plugin_open_app_${message.id}_$idx")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(String.format(strings.openAppBtnLabel, btn.label.ifBlank { btn.arg }))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isUser) {
            Row(
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("copy_msg_${message.id}")
                ) {
                    Icon(
                        Icons.Rounded.ContentCopy,
                        contentDescription = strings.copyBtnLabel,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onShare,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("share_msg_${message.id}")
                ) {
                    Icon(
                        Icons.Rounded.Share,
                        contentDescription = strings.shareBtnLabel,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (onEdit != null) {
                    IconButton(
                        onClick = onEdit,
                        enabled = !isGenerating,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("edit_msg_${message.id}")
                    ) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = strings.editBtnLabel,
                            modifier = Modifier.size(18.dp),
                            tint = if (!isGenerating) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                            }
                        )
                    }
                }
            }
        } else if (!isStreaming) {
            Row(
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("copy_msg_${message.id}")
                ) {
                    Icon(
                        Icons.Rounded.ContentCopy,
                        contentDescription = strings.copyBtnLabel,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onShare,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("share_msg_${message.id}")
                ) {
                    Icon(
                        Icons.Rounded.Share,
                        contentDescription = strings.shareBtnLabel,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (onRegenerate != null) {
                    IconButton(
                        onClick = onRegenerate,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("regen_msg_${message.id}")
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = strings.regenerateBtnLabel,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (message.latencyMs > 0L) {
                    Text(
                        text = "${message.latencyMs} ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EditChatMessageDialog(
    initialText: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    var draft by remember(initialText) { mutableStateOf(initialText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.editMessageTitle) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                minLines = 2,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_message_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(draft) },
                enabled = draft.isNotBlank(),
                modifier = Modifier.testTag("confirm_edit_message_button")
            ) {
                Text(strings.saveAndUpdateBtn)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancelBtnLabel)
            }
        }
    )
}

@Composable
private fun ChatComposerBar(
    inputText: String,
    onInputChange: (String) -> Unit,
    uiState: ChatUiState,
    onOpenAttachments: () -> Unit,
    onVoiceInput: () -> Unit,
    onToggleImageGen: () -> Unit,
    onClearAttachments: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val strings = LocalAppStrings.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (uiState.pendingImageUri != null || uiState.pendingDocument != null || uiState.imageGenerationMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    uiState.pendingImageUri?.let {
                        FilterChip(
                            selected = true,
                            onClick = onClearAttachments,
                            label = { Text("Image attached") },
                            leadingIcon = { Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp)) }
                        )
                    }
                    uiState.pendingDocument?.let { doc ->
                        FilterChip(
                            selected = true,
                            onClick = onClearAttachments,
                            label = { Text(doc.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp)) }
                        )
                    }
                    if (uiState.imageGenerationMode) {
                        FilterChip(
                            selected = true,
                            onClick = onToggleImageGen,
                            label = { Text(strings.attachImageGen) },
                            leadingIcon = { Icon(Icons.Rounded.Palette, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = "Disable", modifier = Modifier.size(16.dp)) }
                        )
                    }
                }
            }

            val hasSendableContent = inputText.isNotBlank() ||
                uiState.pendingImageUri != null ||
                uiState.pendingDocument != null

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = onInputChange,
                    placeholder = {
                        Text(
                            if (uiState.imageGenerationMode) strings.describeImageHint
                            else strings.messageHint
                        )
                    },
                    leadingIcon = {
                        IconButton(
                            onClick = onOpenAttachments,
                            modifier = Modifier.testTag("attach_menu_button")
                        ) {
                            Icon(
                                Icons.Rounded.AttachFile,
                                contentDescription = strings.attachTitle,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    maxLines = 6,
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_message_input")
                )

                when {
                    uiState.isGenerating -> {
                        IconButton(
                            onClick = onStop,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .testTag("stop_generation_button")
                        ) {
                            Icon(
                                Icons.Rounded.Stop,
                                contentDescription = "Stop generation",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    hasSendableContent -> {
                        IconButton(
                            onClick = onSend,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .testTag("send_message_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Send message",
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                    else -> {
                        IconButton(
                            onClick = onVoiceInput,
                            enabled = !uiState.isTranscribingOfflineDictation,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(
                                    if (uiState.isRecordingOfflineDictation) {
                                        MaterialTheme.colorScheme.errorContainer
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                                .testTag("voice_input_button")
                        ) {
                            if (uiState.isTranscribingOfflineDictation) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = if (uiState.isRecordingOfflineDictation) {
                                        Icons.Rounded.Stop
                                    } else {
                                        Icons.Rounded.Mic
                                    },
                                    contentDescription = "Voice dictation",
                                    tint = if (uiState.isRecordingOfflineDictation) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onPrimary
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun modelSupportsVision(uiState: ChatUiState): Boolean {
    val hasCloudVision = uiState.isOnline && uiState.enabledCloudProviders.any {
        it.isEnabled && it.hasConfiguredParameters() && cloudProviderSupportsVision(it)
    }
    val hasLocalVision = uiState.engineState.loadedVisionModel != null ||
        uiState.downloadedLocalModels.any { it.supportsCapability(ModelCapability.VISION) }
    return hasCloudVision || hasLocalVision
}

private fun modelSupportsDocument(uiState: ChatUiState): Boolean {
    val hasLocalText = uiState.engineState.loadedChatModel != null ||
        uiState.downloadedLocalModels.any { it.supportsCapability(ModelCapability.CHAT) }
    val hasCloudConfigured = uiState.isOnline && uiState.enabledCloudProviders.any {
        it.isEnabled && it.hasConfiguredParameters()
    }
    return hasLocalText || hasCloudConfigured
}

private fun cloudProviderSupportsVision(provider: CloudProviderEntity?): Boolean {
    if (provider == null) return false
    val type = runCatching { CloudProviderType.valueOf(provider.type) }
        .getOrDefault(CloudProviderType.CUSTOM)
    val modelLower = provider.selectedModel.lowercase()
    return when (type) {
        CloudProviderType.OPENAI,
        CloudProviderType.ANTHROPIC,
        CloudProviderType.GEMINI,
        CloudProviderType.OPENROUTER -> true
        else -> "vision" in modelLower || "vl" in modelLower || "llava" in modelLower || "4o" in modelLower
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeneratedDocumentCard(
    fileName: String,
    filePath: String,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit
) {
    val file = remember(filePath) { File(filePath) }
    val sizeText = remember(filePath, fileName) {
        if (file.exists()) DocumentExportHelper.formatSize(file.length()) else "No disponible"
    }
    val formatLabel = remember(fileName) { DocumentExportHelper.formatLabelForFileName(fileName) }
    val badgeBg = when (formatLabel) {
        "XLSX", "CSV" -> MaterialTheme.colorScheme.tertiaryContainer
        "PPTX" -> MaterialTheme.colorScheme.secondaryContainer
        "HTML", "HTM" -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val badgeFg = when (formatLabel) {
        "XLSX", "CSV" -> MaterialTheme.colorScheme.onTertiaryContainer
        "PPTX" -> MaterialTheme.colorScheme.onSecondaryContainer
        "HTML", "HTM" -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                RoundedCornerShape(16.dp)
            )
            .testTag("generated_document_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = badgeBg,
                    modifier = Modifier.size(width = 52.dp, height = 42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = formatLabel.take(4),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = badgeFg
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$sizeText • Archivo listo para descargar",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpen,
                    enabled = file.exists(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("generated_doc_open_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Abrir archivo",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Abrir")
                }
                FilledTonalButton(
                    onClick = onSave,
                    enabled = file.exists(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("generated_doc_save_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "Guardar archivo",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Guardar")
                }
                TextButton(
                    onClick = onShare,
                    enabled = file.exists(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("generated_doc_share_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = "Compartir archivo",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Compartir")
                }
            }
        }
    }
}

@Composable
private fun ChatHistoryDrawerContent(
    sessions: List<ChatSessionEntity>,
    activeSessionId: String?,
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onTogglePin: (ChatSessionEntity) -> Unit,
    onDelete: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    val etecsaSession = remember(sessions) {
        sessions.firstOrNull { it.id == EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID }
    }
    val bancaSession = remember(sessions) {
        sessions.firstOrNull { it.id == BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID }
    }
    val pinnedServiceSessions = remember(etecsaSession, bancaSession) {
        listOfNotNull(etecsaSession, bancaSession)
    }
    val regularSessions = remember(sessions) {
        sessions.filterNot {
            it.id == EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID ||
                it.id == BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID
        }
    }

    ModalDrawerSheet(modifier = Modifier.widthIn(max = 310.dp)) {
        Column(modifier = Modifier.fillMaxHeight().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(strings.privateChats, style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onNewChat) {
                    Icon(Icons.Rounded.Add, contentDescription = strings.newChat)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (regularSessions.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Text(
                        text = strings.emptyChatsNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(regularSessions, key = { it.id }) { session ->
                        val selected = session.id == activeSessionId
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectSession(session.id) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = session.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${session.mode} • ${session.modelName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onTogglePin(session) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.PushPin,
                                        contentDescription = "Pin chat",
                                        tint = if (session.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onDelete(session.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete chat",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (pinnedServiceSessions.isNotEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("drawer_pinned_services_footer")
                ) {
                    pinnedServiceSessions.forEach { session ->
                        val selected = session.id == activeSessionId
                        val isEtecsa = session.id == EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID
                        val icon = if (isEtecsa) Icons.Rounded.CellTower else Icons.Rounded.AccountBalance
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectSession(session.id) }
                                .testTag(if (isEtecsa) "drawer_pinned_etecsa" else "drawer_pinned_banca")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = session.title,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = session.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = session.modelName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.PushPin,
                                    contentDescription = "Pinned",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentVoiceOrbPanel(
    agentName: String,
    agentState: AgentRuntimeState,
    agentBackgroundEnabled: Boolean,
    isFirstEntryEmptyChat: Boolean,
    hasConfiguredModels: Boolean,
    onNavigateToModels: () -> Unit,
    onToggleBackgroundWake: (Boolean) -> Unit,
    onTapOrb: () -> Unit
) {
    val strings = LocalAppStrings.current
    var isExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(isFirstEntryEmptyChat) {
        isExpanded = isFirstEntryEmptyChat
    }

    val orbSize by animateDpAsState(
        targetValue = if (isExpanded) 184.dp else 68.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "agent_orb_size"
    )
    val smoothedAmplitude by animateFloatAsState(
        targetValue = agentState.voiceAmplitude.coerceIn(0f, 1f),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "agent_voice_amp"
    )
    val infiniteTransition = rememberInfiniteTransition(label = "agent_orb_phase")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_phase"
    )
    val pulseProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_shockwave_pulse"
    )

    val idleWakeText = if (!hasConfiguredModels) {
        strings.assistantNeedsModelsTapHint
    } else if (agentBackgroundEnabled) {
        String.format(strings.agentListeningWake, agentName)
    } else {
        String.format(strings.agentTapToTalk, agentName)
    }
    val statusText = when (agentState.status) {
        AgentStatus.SPEAKING, AgentStatus.GREETING -> strings.agentSpeaking
        AgentStatus.LISTENING_COMMAND -> strings.agentListeningCommand
        AgentStatus.LISTENING_WAKE_WORD -> String.format(strings.agentListeningWake, agentName)
        AgentStatus.THINKING -> strings.agentThinking
        AgentStatus.ERROR -> agentState.errorMessage ?: idleWakeText
        AgentStatus.IDLE -> if (!hasConfiguredModels && agentState.lastTranscript.isNotBlank()) {
            agentState.lastTranscript
        } else {
            idleWakeText
        }
    }

    val isSpeakingOrGreeting = agentState.status == AgentStatus.SPEAKING || agentState.status == AgentStatus.GREETING
    val isListening = agentState.status == AgentStatus.LISTENING_COMMAND || agentState.status == AgentStatus.LISTENING_WAKE_WORD
    val canInterrupt = isSpeakingOrGreeting ||
        agentState.status == AgentStatus.LISTENING_COMMAND ||
        agentState.status == AgentStatus.THINKING
    val primaryColor = when (agentState.status) {
        AgentStatus.SPEAKING, AgentStatus.GREETING -> MaterialTheme.colorScheme.primary
        AgentStatus.LISTENING_COMMAND -> MaterialTheme.colorScheme.secondary
        AgentStatus.LISTENING_WAKE_WORD -> MaterialTheme.colorScheme.tertiary
        AgentStatus.THINKING -> MaterialTheme.colorScheme.primary
        AgentStatus.ERROR -> MaterialTheme.colorScheme.error
        AgentStatus.IDLE -> MaterialTheme.colorScheme.primary
    }
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            .border(
                1.dp,
                primaryColor.copy(alpha = 0.35f + smoothedAmplitude * 0.50f),
                RoundedCornerShape(22.dp)
            )
            .clip(RoundedCornerShape(22.dp))
            .clickable {
                if (canInterrupt || isExpanded) {
                    onTapOrb()
                } else {
                    isExpanded = true
                }
            }
            .testTag("agent_voice_orb")
    ) {
        if (isExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = agentName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryColor
                        )
                        if (agentState.isOfflineVoice) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = "Offline",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isSpeakingOrGreeting) {
                            IconButton(
                                onClick = onTapOrb,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Stop,
                                    contentDescription = "Stop $agentName",
                                    tint = primaryColor
                                )
                            }
                        }
                        IconButton(
                            onClick = { onToggleBackgroundWake(!agentBackgroundEnabled) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("agent_wake_mic_toggle")
                        ) {
                            Icon(
                                imageVector = if (agentBackgroundEnabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                                contentDescription = "$agentName background wake listening toggle",
                                tint = if (agentBackgroundEnabled) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { isExpanded = false },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("agent_orb_expand_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloseFullscreen,
                                contentDescription = "Collapse assistant orb",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(orbSize)
                        .clip(CircleShape)
                        .clickable(onClick = onTapOrb)
                        .testTag("agent_orb_circle_button"),
                    contentAlignment = Alignment.Center
                ) {
                    VividAgentOrbCanvas(
                        smoothedAmplitude = smoothedAmplitude,
                        phase = phase,
                        pulseProgress = pulseProgress,
                        isSpeakingOrGreeting = isSpeakingOrGreeting,
                        isListening = isListening,
                        isThinking = agentState.status == AgentStatus.THINKING,
                        primaryColor = primaryColor,
                        secondaryColor = secondaryColor,
                        tertiaryColor = tertiaryColor
                    )
                }

                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )

                if (!hasConfiguredModels) {
                    FilledTonalButton(
                        onClick = onNavigateToModels,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("assistant_go_to_models_button")
                    ) {
                        Text(strings.goToModelsBtn)
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier.size(orbSize),
                    contentAlignment = Alignment.Center
                ) {
                    VividAgentOrbCanvas(
                        smoothedAmplitude = smoothedAmplitude,
                        phase = phase,
                        pulseProgress = pulseProgress,
                        isSpeakingOrGreeting = isSpeakingOrGreeting,
                        isListening = isListening,
                        isThinking = agentState.status == AgentStatus.THINKING,
                        primaryColor = primaryColor,
                        secondaryColor = secondaryColor,
                        tertiaryColor = tertiaryColor
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = agentName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        val isOffline = agentState.isOfflineVoice
                        Surface(
                            shape = CircleShape,
                            color = if (isOffline) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                            modifier = Modifier
                                .size(22.dp)
                                .testTag("assistant_compact_connection_icon")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isOffline) {
                                        Icons.Rounded.CloudOff
                                    } else {
                                        Icons.Rounded.CloudDone
                                    },
                                    contentDescription = if (isOffline) strings.offlineStatus else strings.onlineStatus,
                                    tint = if (isOffline) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (isSpeakingOrGreeting) {
                    IconButton(
                        onClick = onTapOrb,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Stop $agentName",
                            tint = primaryColor
                        )
                    }
                }

                IconButton(
                    onClick = { onToggleBackgroundWake(!agentBackgroundEnabled) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("agent_wake_mic_toggle")
                ) {
                    Icon(
                        imageVector = if (agentBackgroundEnabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        contentDescription = "$agentName background wake listening toggle",
                        tint = if (agentBackgroundEnabled) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = { isExpanded = true },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("agent_orb_expand_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInFull,
                        contentDescription = "Expand assistant orb",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun FirstRunModelGuideCard(
    onDownloadLocal: () -> Unit,
    onImportModel: () -> Unit,
    onConfigureCloud: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 1.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(22.dp)
                )
                .testTag("first_run_model_guide_card")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Configura tu primer modelo",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Aún no tienes modelos listos. Elige una opción para empezar:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                GuideStepRow(
                    step = "1",
                    icon = Icons.Rounded.Download,
                    title = "Descargar modelo local",
                    subtitle = "Abre el Catálogo y baja un modelo compatible para usarlo sin internet.",
                    testTag = "guide_step_download_model",
                    onClick = onDownloadLocal
                )

                GuideStepRow(
                    step = "2",
                    icon = Icons.Rounded.FileUpload,
                    title = "Importar modelo propio",
                    subtitle = "Carga un archivo .gguf que ya tengas guardado en tu teléfono.",
                    testTag = "guide_step_import_model",
                    onClick = onImportModel
                )

                GuideStepRow(
                    step = "3",
                    icon = Icons.Rounded.Cloud,
                    title = "Usar modelo en la nube",
                    subtitle = "Agrega tu API key de Gemini, OpenAI, Claude, DeepSeek u otro.",
                    testTag = "guide_step_cloud_api",
                    onClick = onConfigureCloud
                )

                Text(
                    text = "Puedes combinar modelos locales y en la nube cuando quieras.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun GuideStepRow(
    step: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                shape = RoundedCornerShape(14.dp)
            )
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = step,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun formatMediaBytes(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024f)
    else -> "$bytes B"
}


