package com.example.ui.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.agent.AgentRuntimeState
import com.example.agent.AgentWakeService
import com.example.data.local.AttachmentType
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.CloudProviderEntity
import com.example.data.local.ExecutionMode
import com.example.data.local.LocalModelEntity
import com.example.data.local.MessageRole
import com.example.data.local.ModelCapability
import com.example.data.local.TaskWorkflowEntity
import com.example.data.prefs.AppSettings
import com.example.data.prefs.BankCardEntry
import com.example.data.prefs.SpeechRecognitionMode
import com.example.engine.BancaRemotaPluginExecutor
import com.example.engine.BancaWorkflowPhase
import com.example.engine.ChatMediaAction
import com.example.engine.CloudConnectionStatus
import com.example.engine.CloudProbeLogic
import com.example.engine.CloudProviderHealthTracker
import com.example.engine.ConversationMemoryHelper
import com.example.engine.CustomInstructionsHelper
import com.example.engine.DeviceAdvisor
import com.example.engine.DeviceHardwareProfile
import com.example.engine.DocumentExportGenerator
import com.example.engine.DocumentExportHelper
import com.example.engine.DocumentExportRequest
import com.example.engine.DownloadProgressState
import com.example.engine.EtecsaPluginExecutor
import com.example.engine.HybridModelRouter
import com.example.engine.HybridRouteDecision
import com.example.engine.ImagePromptHelper
import com.example.engine.LoadedEngineState
import com.example.engine.MediaFileMatch
import com.example.engine.ParsedDocument
import com.example.engine.ToolTagSanitizer
import com.example.engine.WebSearchLogic
import com.example.ui.i18n.stringsForLanguage
import com.example.data.prefs.AgentVoiceGender
import com.example.ui.components.AssistantActivityKind
import com.example.ui.components.AssistantActivityState
import com.example.agent.AgentStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class ChatUiState(
    val activeSession: ChatSessionEntity? = null,
    val sessions: List<ChatSessionEntity> = emptyList(),
    val messages: List<ChatMessageEntity> = emptyList(),
    val workflows: List<TaskWorkflowEntity> = emptyList(),
    val executionMode: ExecutionMode = ExecutionMode.HYBRID,
    val downloadedLocalModels: List<LocalModelEntity> = emptyList(),
    val enabledCloudProviders: List<CloudProviderEntity> = emptyList(),
    val engineState: LoadedEngineState = LoadedEngineState(),
    val isOnline: Boolean = false,
    val isCheckingCloud: Boolean = false,
    val cloudStatusLabel: String = "Offline",
    val pendingImageUri: Uri? = null,
    val pendingDocument: ParsedDocument? = null,
    val isGenerating: Boolean = false,
    val streamingMessageId: String? = null,
    val liveTokensPerSec: Float = 0f,
    val imageGenerationMode: Boolean = false,
    val statusNotice: String? = null,
    val deviceProfile: DeviceHardwareProfile? = null,
    val agentEnabled: Boolean = true,
    val agentBackgroundEnabled: Boolean = false,
    val agentName: String = "Asistente",
    val agentVoiceGender: AgentVoiceGender = AgentVoiceGender.MALE,
    val assistantActivity: AssistantActivityState? = null,
    val agentRuntimeState: AgentRuntimeState = AgentRuntimeState(),
    val speechRecognitionMode: SpeechRecognitionMode = SpeechRecognitionMode.ANDROID_GOOGLE,
    val activeOfflineSttModel: LocalModelEntity? = null,
    val offlineSttDownloadProgress: DownloadProgressState? = null,
    val isRecordingOfflineDictation: Boolean = false,
    val isTranscribingOfflineDictation: Boolean = false,
    val offlineDictationAmplitude: Float = 0f,
    val offlineDictationPartial: String = "",
    val showInstallOfflineSttDialog: Boolean = false,
    val hasResolvedInitialSession: Boolean = false,
    val hasConfiguredModels: Boolean = false,
    val bancaWorkflowPhase: BancaWorkflowPhase = BancaWorkflowPhase.Idle,
    val mediaActions: Map<String, ChatMediaAction> = emptyMap(),
    val isFlashlightOn: Boolean = false
)

class ChatViewModel(
    private val context: Context,
    private val container: AppContainer
) : ViewModel() {

    private val chatDao = container.database.chatDao()
    private val modelDao = container.database.modelDao()
    private val cloudDao = container.database.cloudProviderDao()
    private val workflowDao = container.database.workflowDao()

    private val _activeSessionId = container.activeChatSessionId
    private val _localUi = MutableStateFlow(ChatUiState())

    private var generationJob: Job? = null
    private var dictationJob: Job? = null
    private val dictationStopSignal = AtomicBoolean(false)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val activeMessagesFlow = _activeSessionId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else chatDao.observeMessages(id)
    }

    val uiState: StateFlow<ChatUiState> = combine(
        chatDao.observeSessions(),
        activeMessagesFlow,
        modelDao.observeDownloadedModels(),
        cloudDao.observeProviders(),
        workflowDao.observeWorkflows(),
        container.localInferenceEngine.state,
        container.settingsStore.settings,
        container.agentManager.state,
        container.modelDownloadManager.downloads,
        container.bancaRemotaPluginExecutor.workflowPhase,
        container.devicePluginExecutor.mediaActionsByMessageId,
        container.devicePluginExecutor.isFlashlightOn,
        container.cloudConnectivityMonitor.status,
        _localUi
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val sessions = values[0] as List<ChatSessionEntity>
        @Suppress("UNCHECKED_CAST")
        val messages = values[1] as List<ChatMessageEntity>
        @Suppress("UNCHECKED_CAST")
        val downloadedModels = (values[2] as List<LocalModelEntity>).filter {
            it.isDownloaded && it.filePath.isNotBlank() && File(it.filePath).exists()
        }
        @Suppress("UNCHECKED_CAST")
        val providers = values[3] as List<CloudProviderEntity>
        @Suppress("UNCHECKED_CAST")
        val workflows = values[4] as List<TaskWorkflowEntity>
        val engineState = values[5] as LoadedEngineState
        val settings = values[6] as AppSettings
        val agentState = values[7] as AgentRuntimeState
        @Suppress("UNCHECKED_CAST")
        val downloads = values[8] as Map<String, DownloadProgressState>
        val bancaPhase = values[9] as BancaWorkflowPhase
        @Suppress("UNCHECKED_CAST")
        val mediaActions = values[10] as Map<String, ChatMediaAction>
        val isFlashlightOn = values[11] as Boolean
        val cloudStatus = values[12] as CloudConnectionStatus
        val local = values[13] as ChatUiState

        val enabledProviders = providers.filter { it.isEnabled && it.hasConfiguredParameters() }
        val activeSession = sessions.firstOrNull { it.id == _activeSessionId.value }

        val sherpaModels = downloadedModels.filter {
            (it.capability == ModelCapability.VOICE.name || it.capability == ModelCapability.AUDIO.name) &&
                it.runtimeEngine == "sherpa-onnx" &&
                container.sherpaOnnxSpeechEngine.isModelReady(it)
        }
        val activeSttModel = sherpaModels.firstOrNull { it.id == settings.activeOfflineSttModelId }
            ?: sherpaModels.firstOrNull()
        val sttDownload = downloads["sherpa_whisper_base"]
            ?: downloads.values.firstOrNull { it.modelId.startsWith("sherpa_") }

        val hasGenerativeLocal = downloadedModels.any {
            it.capability != ModelCapability.VOICE.name &&
                it.capability != ModelCapability.AUDIO.name &&
                it.capability != ModelCapability.IMAGE.name &&
                it.capability != ModelCapability.VISION.name
        } || engineState.loadedChatModel != null
        val hasConfiguredModels = hasGenerativeLocal || enabledProviders.isNotEmpty()
        val resolvedOnline = cloudStatus.isReachable ?: local.isOnline

        local.copy(
            activeSession = activeSession,
            sessions = sessions,
            messages = messages,
            downloadedLocalModels = downloadedModels,
            workflows = workflows,
            enabledCloudProviders = enabledProviders,
            engineState = engineState,
            isOnline = resolvedOnline,
            isCheckingCloud = cloudStatus.isChecking,
            cloudStatusLabel = if (cloudStatus.isReachable != null) {
                cloudStatus.sourceLabel
            } else if (resolvedOnline) {
                "Online"
            } else {
                "Offline"
            },
            agentEnabled = settings.agentEnabled,
            agentBackgroundEnabled = settings.agentBackgroundEnabled,
            agentName = settings.agentName,
            agentVoiceGender = settings.agentVoiceGender,
            agentRuntimeState = agentState,
            speechRecognitionMode = settings.speechRecognitionMode,
            activeOfflineSttModel = activeSttModel,
            offlineSttDownloadProgress = sttDownload,
            showInstallOfflineSttDialog = local.showInstallOfflineSttDialog || agentState.needsOfflineSttInstallPrompt,
            hasConfiguredModels = hasConfiguredModels,
            bancaWorkflowPhase = bancaPhase,
            mediaActions = mediaActions,
            isFlashlightOn = isFlashlightOn
        )
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = _localUi.value
        )

    init {
        registerConnectivityWatcher()
        viewModelScope.launch(Dispatchers.IO) {
            val profile = DeviceAdvisor.inspect(context)
            val online = HybridModelRouter.isNetworkConnected(context)
            val settings = container.settingsStore.settings.first()
            if (_activeSessionId.value == null) {
                val recent = chatDao.getMostRecentSession()
                if (recent != null) {
                    _activeSessionId.value = recent.id
                }
            }
            if (settings.agentEnabled && container.etecsaPluginExecutor.detectCubanNumberInfo(settings).isCubaDetected) {
                if (settings.etecsaPluginEnabled) {
                    container.etecsaPluginExecutor.ensureEtecsaChatSession(settings)
                }
                if (settings.bancaPluginEnabled) {
                    container.bancaRemotaPluginExecutor.ensureBancaChatSession(settings)
                }
            }
            _localUi.update {
                it.copy(
                    deviceProfile = profile,
                    executionMode = ExecutionMode.HYBRID,
                    isOnline = online,
                    hasResolvedInitialSession = true
                )
            }
            val enabledProviders = runCatching {
                cloudDao.getEnabledProvidersOnce().filter { it.hasConfiguredParameters() }
            }.getOrDefault(emptyList())
            val probedOnline = container.cloudConnectivityMonitor.probe(enabledProviders, force = true)
            _localUi.update { it.copy(isOnline = probedOnline) }
        }
    }

    fun refreshCloudConnection() {
        viewModelScope.launch(Dispatchers.IO) {
            container.cloudProviderHealthTracker.clearAll()
            val enabledProviders = runCatching {
                cloudDao.getEnabledProvidersOnce().filter { it.hasConfiguredParameters() }
            }.getOrDefault(emptyList())
            val reachable = container.cloudConnectivityMonitor.probe(enabledProviders, force = true)
            _localUi.update { it.copy(isOnline = reachable) }
        }
    }

    private fun registerConnectivityWatcher() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                viewModelScope.launch(Dispatchers.IO) {
                    val enabledProviders = runCatching {
                        cloudDao.getEnabledProvidersOnce().filter { it.hasConfiguredParameters() }
                    }.getOrDefault(emptyList())
                    val reachable = container.cloudConnectivityMonitor.probe(enabledProviders, force = true)
                    _localUi.update { it.copy(isOnline = reachable) }
                }
            }

            override fun onLost(network: Network) {
                if (!HybridModelRouter.isNetworkConnected(context)) {
                    container.cloudConnectivityMonitor.markUnreachable("Sin red")
                    _localUi.update { it.copy(isOnline = false) }
                } else {
                    refreshCloudConnection()
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    override fun onCleared() {
        super.onCleared()
        dictationStopSignal.set(true)
        dictationJob?.cancel()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        networkCallback?.let { cb -> runCatching { cm?.unregisterNetworkCallback(cb) } }
    }

    fun selectSession(sessionId: String) {
        _activeSessionId.value = sessionId
    }

    fun createNewSession() {
        _activeSessionId.value = null
        _localUi.update {
            it.copy(pendingImageUri = null, pendingDocument = null, statusNotice = null)
        }
    }

    fun toggleImageGenerationMode() {
        _localUi.update { it.copy(imageGenerationMode = !it.imageGenerationMode) }
    }

    fun attachImage(uri: Uri?) {
        _localUi.update { it.copy(pendingImageUri = uri) }
    }

    fun attachDocument(uri: Uri) {
        viewModelScope.launch {
            container.documentParser.parseUri(uri).fold(
                onSuccess = { doc ->
                    _localUi.update {
                        it.copy(
                            pendingDocument = doc,
                            statusNotice = "Attached ${doc.fileName} (${doc.charCount} chars)"
                        )
                    }
                },
                onFailure = { err ->
                    _localUi.update {
                        it.copy(statusNotice = "Failed to parse document: ${err.message}")
                    }
                }
            )
        }
    }

    fun clearPendingAttachments() {
        _localUi.update { it.copy(pendingImageUri = null, pendingDocument = null) }
    }

    fun clearStatusNotice() {
        _localUi.update { it.copy(statusNotice = null) }
    }

    fun togglePinSession(session: ChatSessionEntity) {
        viewModelScope.launch {
            chatDao.upsertSession(session.copy(isPinned = !session.isPinned))
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            chatDao.deleteSession(sessionId)
            if (_activeSessionId.value == sessionId) {
                _activeSessionId.value = null
            }
        }
    }

    fun renameSession(session: ChatSessionEntity, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch {
            chatDao.upsertSession(session.copy(title = newTitle.trim()))
        }
    }

    fun saveCustomWorkflow(title: String, description: String, systemPrompt: String, template: String) {
        if (title.isBlank() || template.isBlank()) return
        viewModelScope.launch {
            workflowDao.upsertWorkflow(
                TaskWorkflowEntity(
                    id = "wf_${UUID.randomUUID().toString().take(8)}",
                    title = title.trim(),
                    description = description.trim().ifBlank { "Custom prompt workflow" },
                    systemPrompt = systemPrompt.trim(),
                    promptTemplate = template,
                    category = "Custom",
                    isCustom = true
                )
            )
        }
    }

    fun onAgentOrbTapped(): Boolean {
        val state = uiState.value
        val status = state.agentRuntimeState.status
        if (status == AgentStatus.SPEAKING ||
            status == AgentStatus.GREETING ||
            status == AgentStatus.LISTENING_COMMAND ||
            status == AgentStatus.THINKING
        ) {
            container.agentManager.onOrbTapped()
            return true
        }
        if (!state.hasConfiguredModels) {
            container.agentManager.announceModelsRequired()
            return true
        }
        return false
    }

    fun startVoiceCommandFromOrb() {
        container.agentManager.startGreetingAndListen()
    }

    fun toggleAgentBackgroundListening(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(agentBackgroundEnabled = enabled) }
            if (enabled) {
                runCatching { AgentWakeService.start(context) }
            } else {
                AgentWakeService.stop(context)
                container.agentManager.stopListening()
            }
        }
    }

    fun pauseWakeWordForChatMic() {
        container.agentManager.pauseWakeWordForChatMic()
    }

    fun resumeWakeWordIfConfigured() {
        container.agentManager.resumeWakeWordIfConfigured()
    }

    fun requestShowInstallOfflineSttDialog() {
        _localUi.update { it.copy(showInstallOfflineSttDialog = true) }
    }

    fun dismissInstallOfflineSttDialog() {
        _localUi.update { it.copy(showInstallOfflineSttDialog = false) }
        container.agentManager.dismissOfflineSttPrompt()
    }

    fun confirmInstallOfflineStt() {
        dismissInstallOfflineSttDialog()
        viewModelScope.launch {
            val target = modelDao.observeAllModels().first().firstOrNull { it.id == "sherpa_whisper_base" }
                ?: return@launch
            val settings = container.settingsStore.settings.first()
            val str = stringsForLanguage(settings.languageCode)
            if (target.isDownloaded && container.sherpaOnnxSpeechEngine.isModelReady(target)) {
                container.sherpaOnnxSpeechEngine.ensureLoaded(target, settings.languageCode)
                container.settingsStore.update {
                    it.copy(
                        speechRecognitionMode = SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX,
                        activeOfflineSttModelId = target.id
                    )
                }
                _localUi.update { it.copy(statusNotice = "${str.readyBadge}: ${target.name}") }
                return@launch
            }
            container.modelDownloadManager.startDownload(target)
            var sawActiveDownload = false
            val installed = combine(
                modelDao.observeDownloadedModels(),
                container.modelDownloadManager.downloads
            ) { list, dlMap ->
                val ready = list.any {
                    it.id == target.id &&
                        it.isDownloaded &&
                        container.sherpaOnnxSpeechEngine.isModelReady(it)
                }
                val dl = dlMap[target.id]
                if (dl != null && !dl.statusLabel.startsWith("Error:")) {
                    sawActiveDownload = true
                }
                when {
                    ready -> true
                    dl?.statusLabel?.startsWith("Error:") == true -> false
                    sawActiveDownload && dl == null -> false
                    else -> null
                }
            }.first { it != null } == true

            if (installed) {
                val readyTarget = modelDao.getModelById(target.id) ?: target
                container.sherpaOnnxSpeechEngine.ensureLoaded(readyTarget, settings.languageCode)
                container.settingsStore.update {
                    it.copy(
                        speechRecognitionMode = SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX,
                        activeOfflineSttModelId = readyTarget.id
                    )
                }
                _localUi.update { it.copy(statusNotice = "${str.readyBadge}: ${readyTarget.name}") }
            }
        }
    }

    fun cancelOfflineSttDownload() {
        val id = uiState.value.offlineSttDownloadProgress?.modelId ?: "sherpa_whisper_base"
        container.modelDownloadManager.cancelDownload(id)
    }

    fun startOfflineDictation(onResult: (String) -> Unit) {
        if (_localUi.value.isRecordingOfflineDictation || _localUi.value.isTranscribingOfflineDictation) return
        val model = uiState.value.activeOfflineSttModel
        if (model == null) {
            requestShowInstallOfflineSttDialog()
            return
        }
        dictationStopSignal.set(false)
        container.agentManager.pauseWakeWordForChatMic()
        dictationJob = viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            _localUi.update {
                it.copy(
                    isRecordingOfflineDictation = true,
                    isTranscribingOfflineDictation = false,
                    offlineDictationAmplitude = 0f,
                    offlineDictationPartial = "",
                    statusNotice = null
                )
            }
            try {
                val res = container.sherpaOnnxSpeechEngine.captureAndTranscribeOnce(
                    model = model,
                    languageCode = settings.languageCode,
                    stopSignal = dictationStopSignal,
                    autoStopOnSilence = true,
                    onAmplitude = { amp ->
                        _localUi.update { it.copy(offlineDictationAmplitude = amp) }
                    },
                    onPartialText = { partial ->
                        _localUi.update { it.copy(offlineDictationPartial = partial) }
                    },
                    onProcessingStarted = {
                        _localUi.update {
                            it.copy(
                                isRecordingOfflineDictation = false,
                                isTranscribingOfflineDictation = true,
                                offlineDictationAmplitude = 0f
                            )
                        }
                    }
                )
                res.fold(
                    onSuccess = { text ->
                        if (text.isNotBlank()) {
                            onResult(text)
                        }
                    },
                    onFailure = { err ->
                        _localUi.update { it.copy(statusNotice = "STT error: ${err.message}") }
                    }
                )
            } finally {
                _localUi.update {
                    it.copy(
                        isRecordingOfflineDictation = false,
                        isTranscribingOfflineDictation = false,
                        offlineDictationAmplitude = 0f,
                        offlineDictationPartial = ""
                    )
                }
                container.agentManager.resumeWakeWordIfConfigured()
            }
        }
    }

    fun stopOfflineDictation() {
        dictationStopSignal.set(true)
    }

    fun stopGeneration() {
        generationJob?.cancel()
        container.localInferenceEngine.cancelActiveGeneration()
        _localUi.update { it.copy(isGenerating = false, streamingMessageId = null, assistantActivity = null) }
    }

    private fun setAssistantActivity(
        kind: AssistantActivityKind,
        label: String,
        detail: String = ""
    ) {
        _localUi.update {
            it.copy(assistantActivity = AssistantActivityState(kind = kind, label = label, detail = detail))
        }
    }

    fun sendMessage(
        rawPrompt: String,
        overrideSystemPrompt: String? = null,
        speakReply: Boolean = false
    ) {
        val trimmed = rawPrompt.trim()
        val currentUi = uiState.value
        if (trimmed.isEmpty() && currentUi.pendingDocument == null && currentUi.pendingImageUri == null) return
        if (currentUi.isGenerating) return

        generationJob = viewModelScope.launch {
            var settings = container.settingsStore.settings.first()
            val detected = CustomInstructionsHelper.detectMemoryUpdates(trimmed)
            var savedMemoryNotice: String? = null
            if (detected.instructions.isNotEmpty() || detected.preferences.isNotEmpty()) {
                val newlySavedInstructions = mutableListOf<String>()
                val newlySavedPreferences = mutableListOf<String>()
                container.settingsStore.update { current ->
                    var nextInstructions = current.customInstructions
                    var nextInstEnabled = current.customInstructionsEnabled
                    for (inst in detected.instructions) {
                        val (merged, added) = CustomInstructionsHelper.mergeInstruction(nextInstructions, inst)
                        if (added) {
                            nextInstructions = merged
                            nextInstEnabled = true
                            newlySavedInstructions.add(inst)
                        }
                    }
                    var nextPrefs = current.userPreferences
                    var nextMemEnabled = current.userMemoryEnabled
                    for (pref in detected.preferences) {
                        val (merged, added) = CustomInstructionsHelper.mergePreference(nextPrefs, pref)
                        if (added) {
                            nextPrefs = merged
                            nextMemEnabled = true
                            newlySavedPreferences.add(pref)
                        }
                    }
                    current.copy(
                        customInstructionsEnabled = nextInstEnabled,
                        customInstructions = nextInstructions,
                        userMemoryEnabled = nextMemEnabled,
                        userPreferences = nextPrefs
                    )
                }
                settings = container.settingsStore.settings.first()
                val str = stringsForLanguage(settings.languageCode)
                val notices = buildList {
                    if (newlySavedPreferences.isNotEmpty()) {
                        add(String.format(str.preferenceSavedNotice, newlySavedPreferences.joinToString("; ")))
                    }
                    if (newlySavedInstructions.isNotEmpty()) {
                        add(String.format(str.instructionSavedNotice, newlySavedInstructions.joinToString("; ")))
                    }
                }
                if (notices.isNotEmpty()) {
                    savedMemoryNotice = notices.joinToString(" • ")
                }
            }

            val mode = currentUi.executionMode
            val doc = currentUi.pendingDocument
            val imgUri = currentUi.pendingImageUri
            var effectiveNotice = savedMemoryNotice
            val strLang = stringsForLanguage(settings.languageCode)

            val isPlainPrompt = doc == null &&
                imgUri == null &&
                !currentUi.imageGenerationMode &&
                !trimmed.startsWith("/imagine ")
            val isBancaRequest = isPlainPrompt &&
                container.bancaRemotaPluginExecutor.isServiceRequest(trimmed, settings)

            if (isBancaRequest) {
                container.bancaRemotaPluginExecutor.ensureBancaChatSession(settings)
                if (_activeSessionId.value != BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID) {
                    _activeSessionId.value = BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID
                    effectiveNotice = listOfNotNull(effectiveNotice, strLang.bancaMovedToChatNotice)
                        .joinToString(" • ")
                }
            } else if (_activeSessionId.value == BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID) {
                val lastAssistantMsg = chatDao.getMessagesOnce(BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID)
                    .lastOrNull { it.role == MessageRole.ASSISTANT.name }
                    ?.content
                val isRelatedToBanca = isPlainPrompt &&
                    container.bancaRemotaPluginExecutor.isPromptRelatedToBanca(trimmed, settings, lastAssistantMsg)
                if (!isRelatedToBanca) {
                    _activeSessionId.value = null
                    effectiveNotice = listOfNotNull(effectiveNotice, strLang.bancaRedirectNotice)
                        .joinToString(" • ")
                }
            } else if (_activeSessionId.value == EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID) {
                val lastAssistantMsg = chatDao.getMessagesOnce(EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID)
                    .lastOrNull { it.role == MessageRole.ASSISTANT.name }
                    ?.content
                val isRelatedToEtecsa = isPlainPrompt &&
                    container.etecsaPluginExecutor.isPromptRelatedToEtecsa(trimmed, settings, lastAssistantMsg)
                if (!isRelatedToEtecsa) {
                    _activeSessionId.value = null
                    effectiveNotice = listOfNotNull(effectiveNotice, strLang.etecsaRedirectNotice)
                        .joinToString(" • ")
                }
            }

            val sessionId = ensureSession(trimmed, mode, settings, overrideSystemPrompt)
            val session = chatDao.getSessionById(sessionId)

            val attachmentType = when {
                imgUri != null -> AttachmentType.IMAGE
                doc != null -> AttachmentType.DOCUMENT
                else -> AttachmentType.NONE
            }
            val attachmentName = when {
                imgUri != null -> "Image attached"
                doc != null -> doc.fileName
                else -> ""
            }

            val promptWithDocument = if (doc != null) {
                buildString {
                    append(trimmed.ifBlank { "Summarize and analyze the attached document." })
                    append("\n\n--- Attached Document: ${doc.fileName} ---\n")
                    append(doc.extractedText)
                }
            } else {
                trimmed
            }

            val userMsg = ChatMessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
                role = MessageRole.USER.name,
                content = trimmed.ifBlank { "Analyze ${doc?.fileName ?: "attachment"}" },
                attachmentName = attachmentName,
                attachmentType = attachmentType.name,
                attachmentUri = imgUri?.toString().orEmpty(),
                timestamp = System.currentTimeMillis()
            )
            chatDao.upsertMessage(userMsg)
            _localUi.update {
                it.copy(
                    pendingImageUri = null,
                    pendingDocument = null,
                    isGenerating = true,
                    liveTokensPerSec = 0f,
                    statusNotice = effectiveNotice,
                    assistantActivity = when {
                        doc != null -> AssistantActivityState(AssistantActivityKind.ANALYZING_MEDIA, "Leyendo documento", doc.fileName)
                        imgUri != null -> AssistantActivityState(AssistantActivityKind.ANALYZING_MEDIA, "Analizando imagen")
                        currentUi.imageGenerationMode || trimmed.startsWith("/imagine ") ->
                            AssistantActivityState(AssistantActivityKind.PAINTING_IMAGE, "Preparando lienzo")
                        else -> AssistantActivityState(AssistantActivityKind.THINKING_READING, "Pensando")
                    }
                )
            }

            val assistantMsgId = UUID.randomUUID().toString()
            val modelLabel = resolveModelLabel(mode, currentUi)
            val assistantMsg = ChatMessageEntity(
                id = assistantMsgId,
                sessionId = sessionId,
                role = MessageRole.ASSISTANT.name,
                content = "",
                modelLabel = modelLabel,
                timestamp = System.currentTimeMillis() + 1L
            )
            chatDao.upsertMessage(assistantMsg)
            _localUi.update { it.copy(streamingMessageId = assistantMsgId) }

            val history = chatDao.getMessagesOnce(sessionId)
                .filter { it.id != assistantMsgId }
                .map { if (it.id == userMsg.id) it.copy(content = promptWithDocument) else it }

            runAssistantInference(
                sessionId = sessionId,
                session = session,
                promptForModel = promptWithDocument,
                imgUri = imgUri,
                hasDocument = doc != null,
                wantsImageGen = currentUi.imageGenerationMode || trimmed.startsWith("/imagine "),
                assistantMsg = assistantMsg,
                history = history,
                mode = mode,
                currentUi = currentUi,
                settings = settings,
                overrideSystemPrompt = overrideSystemPrompt,
                speakReply = speakReply
            )
        }
    }

    fun editMessageAndRegenerate(message: ChatMessageEntity, newRawText: String) {
        val trimmed = newRawText.trim()
        val currentUi = uiState.value
        val hasImg = message.attachmentType == AttachmentType.IMAGE.name && message.attachmentUri.isNotBlank()
        val hasDoc = message.attachmentType == AttachmentType.DOCUMENT.name
        if (trimmed.isEmpty() && !hasImg && !hasDoc) return
        if (currentUi.isGenerating) return
        if (message.role != MessageRole.USER.name) return

        generationJob = viewModelScope.launch {
            var settings = container.settingsStore.settings.first()
            val detected = CustomInstructionsHelper.detectMemoryUpdates(trimmed)
            if (detected.instructions.isNotEmpty() || detected.preferences.isNotEmpty()) {
                container.settingsStore.update { current ->
                    var nextInst = current.customInstructions
                    var nextInstEnabled = current.customInstructionsEnabled
                    for (inst in detected.instructions) {
                        val (merged, added) = CustomInstructionsHelper.mergeInstruction(nextInst, inst)
                        if (added) {
                            nextInst = merged
                            nextInstEnabled = true
                        }
                    }
                    var nextPrefs = current.userPreferences
                    var nextMemEnabled = current.userMemoryEnabled
                    for (pref in detected.preferences) {
                        val (merged, added) = CustomInstructionsHelper.mergePreference(nextPrefs, pref)
                        if (added) {
                            nextPrefs = merged
                            nextMemEnabled = true
                        }
                    }
                    current.copy(
                        customInstructionsEnabled = nextInstEnabled,
                        customInstructions = nextInst,
                        userMemoryEnabled = nextMemEnabled,
                        userPreferences = nextPrefs
                    )
                }
                settings = container.settingsStore.settings.first()
            }
            val sessionId = message.sessionId
            val session = chatDao.getSessionById(sessionId)

            val updatedUserMsg = message.copy(content = trimmed)
            chatDao.upsertMessage(updatedUserMsg)

            val allMsgs = chatDao.getMessagesOnce(sessionId)
            val userIdx = allMsgs.indexOfFirst { it.id == message.id }
            val prefixMsgs = if (userIdx >= 0) allMsgs.take(userIdx) else allMsgs
            val history = prefixMsgs + updatedUserMsg

            val nextMsg = if (userIdx >= 0) allMsgs.getOrNull(userIdx + 1) else null
            val mode = currentUi.executionMode
            val modelLabel = resolveModelLabel(mode, currentUi)

            val assistantMsg = if (nextMsg != null && nextMsg.role == MessageRole.ASSISTANT.name) {
                nextMsg.copy(
                    content = "",
                    modelLabel = modelLabel,
                    tokensPerSec = 0f,
                    latencyMs = 0L,
                    tokenCount = 0,
                    isError = false
                )
            } else {
                val ts = if (nextMsg != null && nextMsg.timestamp > message.timestamp + 1L) {
                    message.timestamp + ((nextMsg.timestamp - message.timestamp) / 2L)
                } else {
                    System.currentTimeMillis().coerceAtLeast(message.timestamp + 1L)
                }
                ChatMessageEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT.name,
                    content = "",
                    modelLabel = modelLabel,
                    timestamp = ts
                )
            }
            chatDao.upsertMessage(assistantMsg)

            _localUi.update {
                it.copy(
                    isGenerating = true,
                    liveTokensPerSec = 0f,
                    streamingMessageId = assistantMsg.id,
                    statusNotice = null,
                    assistantActivity = AssistantActivityState(AssistantActivityKind.THINKING_READING, "Pensando")
                )
            }

            if (userIdx == 0 && session != null && trimmed.isNotBlank()) {
                chatDao.upsertSession(session.copy(title = trimmed.take(36)))
            }

            val imgUri = message.attachmentUri.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
            runAssistantInference(
                sessionId = sessionId,
                session = chatDao.getSessionById(sessionId) ?: session,
                promptForModel = trimmed,
                imgUri = imgUri,
                hasDocument = hasDoc,
                wantsImageGen = trimmed.startsWith("/imagine "),
                assistantMsg = assistantMsg,
                history = history,
                mode = mode,
                currentUi = currentUi,
                settings = settings,
                overrideSystemPrompt = null
            )
        }
    }

    private suspend fun runAssistantInference(
        sessionId: String,
        session: ChatSessionEntity?,
        promptForModel: String,
        imgUri: Uri?,
        hasDocument: Boolean,
        wantsImageGen: Boolean,
        assistantMsg: ChatMessageEntity,
        history: List<ChatMessageEntity>,
        mode: ExecutionMode,
        currentUi: ChatUiState,
        settings: AppSettings,
        overrideSystemPrompt: String?,
        speakReply: Boolean = false
    ) {
        val startMs = System.currentTimeMillis()
        var modelLabel = assistantMsg.modelLabel
        val baseSystemPrompt = overrideSystemPrompt
            ?: session?.systemPrompt?.takeIf { it.isNotBlank() }
            ?: settings.defaultSystemPrompt
        val previousMessages = history.filterNot { it.id == assistantMsg.id }
        val lastAssistantMsg = previousMessages.lastOrNull { it.role == MessageRole.ASSISTANT.name }
        val lastAssistantWasImage = lastAssistantMsg != null && !lastAssistantMsg.generatedImagePath.isNullOrBlank()
        val lastImagePrompt = ImagePromptHelper.extractLastImagePrompt(previousMessages)
        val imagePlan = if (imgUri == null && !hasDocument) {
            ImagePromptHelper.resolve(
                rawPrompt = promptForModel,
                explicitModeToggle = wantsImageGen,
                lastImagePrompt = lastImagePrompt,
                lastAssistantWasImage = lastAssistantWasImage
            )
        } else null
        val effectiveWantsImageGen = wantsImageGen || imagePlan != null
        val resolvedImagePrompt = imagePlan?.finalPrompt ?: promptForModel.removePrefix("/imagine ").trim()
        val isVisionToImageEdit = imgUri != null &&
            !hasDocument &&
            ImagePromptHelper.isImageModificationRequest(promptForModel)
        val exportRequest = if (!effectiveWantsImageGen && !isVisionToImageEdit && imgUri == null) {
            DocumentExportHelper.detectRequest(promptForModel, hasAttachedDocument = hasDocument)
        } else null

        val isEtecsaChatSession = sessionId == EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID
        val isBancaChatSession = sessionId == BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID
        val isDevicePluginReq = imgUri == null && !hasDocument && !effectiveWantsImageGen && exportRequest == null &&
            container.devicePluginExecutor.isServiceRequest(promptForModel, settings)
        val isGooglePluginReq = imgUri == null && !hasDocument && !effectiveWantsImageGen && exportRequest == null &&
            container.googleWorkspacePluginExecutor.isServiceRequest(promptForModel, settings)
        val isEtecsaPluginReq = imgUri == null && !hasDocument && !effectiveWantsImageGen && exportRequest == null &&
            (isEtecsaChatSession || container.etecsaPluginExecutor.isServiceRequest(promptForModel, settings))
        val isBancaPluginReq = imgUri == null && !hasDocument && !effectiveWantsImageGen && exportRequest == null &&
            (isBancaChatSession || container.bancaRemotaPluginExecutor.isServiceRequest(promptForModel, settings))
        val isPluginServiceReq = isDevicePluginReq || isGooglePluginReq || isEtecsaPluginReq || isBancaPluginReq

        // Inject ONLY the relevant plugin capability block so ordinary chat never distracts small local models into hallucinating [TOOL:...] tags
        val pluginBlock = buildList {
            if (isDevicePluginReq) add(container.devicePluginExecutor.buildPromptCapabilitiesBlock(settings))
            if (isGooglePluginReq) add(container.googleWorkspacePluginExecutor.buildPromptCapabilitiesBlock(settings))
            if (isEtecsaPluginReq) add(container.etecsaPluginExecutor.buildPromptCapabilitiesBlock(settings))
            if (isBancaPluginReq) add(container.bancaRemotaPluginExecutor.buildPromptCapabilitiesBlock(settings))
        }.filter { it.isNotBlank() }.joinToString("\n\n")
        val localSystemPrompt = CustomInstructionsHelper.composeSystemPrompt(
            baseSystemPrompt = baseSystemPrompt,
            settings = settings,
            sessionTopicSummary = session?.topicSummary.orEmpty(),
            pluginCapabilitiesBlock = pluginBlock
        )
        val appStrings = stringsForLanguage(settings.languageCode)

        try {
            if (isVisionToImageEdit && imgUri != null) {
                runVisionToImageRecreation(
                    imgUri = imgUri,
                    userInstruction = promptForModel,
                    assistantMsg = assistantMsg,
                    currentUi = currentUi,
                    settings = settings,
                    startMs = startMs,
                    speakReply = speakReply
                )
                return
            }
            val directPlugin = if (imgUri == null && !hasDocument && !effectiveWantsImageGen && exportRequest == null) {
                if (isPluginServiceReq) {
                    setAssistantActivity(AssistantActivityKind.RUNNING_PLUGIN, "Ejecutando plugin")
                }
                val devRes = container.devicePluginExecutor.tryHandleDirectCommand(promptForModel, settings)
                when {
                    devRes.handled -> devRes
                    else -> {
                        val etecsaRes = container.etecsaPluginExecutor.tryHandleDirectCommand(promptForModel, settings)
                        if (etecsaRes.handled) etecsaRes
                        else {
                            val bancaRes = container.bancaRemotaPluginExecutor.tryHandleDirectCommand(promptForModel, settings)
                            if (bancaRes.handled) bancaRes
                            else container.googleWorkspacePluginExecutor.tryHandleDirectCommand(promptForModel, settings)
                        }
                    }
                }
            } else {
                com.example.engine.PluginExecutionResult(false, "")
            }
            if (directPlugin.handled) {
                val pluginLabel = "${settings.agentName} • ${directPlugin.toolUsed}"
                val elapsed = System.currentTimeMillis() - startMs
                directPlugin.mediaAction?.let { action ->
                    container.devicePluginExecutor.recordMediaAction(assistantMsg.id, action)
                }
                chatDao.upsertMessage(
                    assistantMsg.copy(
                        content = directPlugin.message,
                        modelLabel = pluginLabel,
                        latencyMs = elapsed
                    )
                )
                if (directPlugin.toolUsed.startsWith("ETECSA") &&
                    sessionId != EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID
                ) {
                    container.etecsaPluginExecutor.logServiceActionToEtecsaChat(
                        userActionText = promptForModel,
                        assistantResultText = directPlugin.message,
                        toolUsed = directPlugin.toolUsed,
                        settings = settings
                    )
                } else if (directPlugin.toolUsed.startsWith("BANCA") &&
                    sessionId != BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID
                ) {
                    container.bancaRemotaPluginExecutor.logServiceActionToBancaChat(
                        userActionText = promptForModel,
                        assistantResultText = directPlugin.message,
                        toolUsed = directPlugin.toolUsed,
                        settings = settings
                    )
                }
                if (speakReply) {
                    container.agentManager.speakAssistantReply(
                        rawText = directPlugin.message,
                        forceSpeak = true,
                        userPrompt = promptForModel,
                        isTimeResponse = directPlugin.toolUsed == "TIME"
                    )
                }
            } else {
                val loadedChatModelId = container.localInferenceEngine.state.value.loadedChatModel?.id
                val cloudReachable = if (currentUi.enabledCloudProviders.isNotEmpty() || settings.autoWebSearchEnabled) {
                    container.cloudConnectivityMonitor.probe(
                        enabledProviders = currentUi.enabledCloudProviders,
                        force = false
                    )
                } else {
                    HybridModelRouter.isNetworkConnected(context)
                }
                val activeLocalVoiceModel = if (
                    settings.speechRecognitionMode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX ||
                    container.sherpaOnnxSpeechEngine.isLoaded.value
                ) {
                    currentUi.activeOfflineSttModel
                } else {
                    null
                }
                val liveDeviceProfile = runCatching { DeviceAdvisor.inspect(context) }.getOrNull()
                    ?: currentUi.deviceProfile
                val decision = HybridModelRouter.route(
                    context = context,
                    prompt = promptForModel,
                    hasImage = imgUri != null,
                    hasDocument = hasDocument,
                    wantsImageGen = effectiveWantsImageGen,
                    downloadedLocalModels = currentUi.downloadedLocalModels,
                    cloudProviders = currentUi.enabledCloudProviders,
                    loadedChatModelId = loadedChatModelId,
                    cloudReachable = cloudReachable,
                    pausedProviderIds = container.cloudProviderHealthTracker.getPausedProviderIds(),
                    deviceProfile = liveDeviceProfile,
                    activeVoiceModel = activeLocalVoiceModel
                )

                val webSearchContext = if (
                    (decision is HybridRouteDecision.UseCloud || decision is HybridRouteDecision.UseLocal) &&
                    settings.autoWebSearchEnabled &&
                    !isPluginServiceReq &&
                    !effectiveWantsImageGen &&
                    imgUri == null &&
                    !hasDocument &&
                    cloudReachable &&
                    WebSearchLogic.needsWebSearch(promptForModel)
                ) {
                    setAssistantActivity(
                        kind = AssistantActivityKind.WEB_SEARCHING,
                        label = "Buscando en Internet",
                        detail = promptForModel.take(48)
                    )
                    chatDao.upsertMessage(
                        assistantMsg.copy(
                            content = "Buscando información actualizada en internet...",
                            modelLabel = settings.agentName
                        )
                    )
                    val searchResults = runCatching {
                        container.webSearchService.search(
                            query = promptForModel,
                            languageCode = settings.languageCode,
                            maxResults = 4
                        )
                    }.getOrDefault(emptyList())
                    val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                    WebSearchLogic.formatResultsForPrompt(promptForModel, searchResults, todayIso)
                } else {
                    ""
                }
                val liveClockBlock = buildLiveClockBlock(settings.languageCode)
                val exportBlock = exportRequest?.systemInstruction.orEmpty()
                val effectiveLocalSystemPrompt = buildString {
                    append(localSystemPrompt)
                    append("\n\n").append(liveClockBlock)
                    if (webSearchContext.isNotBlank()) append("\n\n").append(webSearchContext)
                    if (exportBlock.isNotBlank()) append("\n\n").append(exportBlock)
                }

                when (decision) {
                    is HybridRouteDecision.Unavailable -> {
                        val guidanceText = when {
                            isPluginServiceReq -> decision.reason
                            decision.missingImageModel || effectiveWantsImageGen ->
                                if (decision.cloudConnectionFailed && decision.reason.isNotBlank()) decision.reason
                                else appStrings.noLocalImageModelMsg
                            decision.needsAnyModels -> appStrings.assistantNeedsModelsMessage
                            decision.cloudConnectionFailed -> appStrings.cloudUnavailableMessage
                            else -> appStrings.cloudUnavailableMessage
                        }
                        modelLabel = settings.agentName
                        val elapsed = System.currentTimeMillis() - startMs
                        chatDao.upsertMessage(
                            assistantMsg.copy(
                                content = guidanceText,
                                modelLabel = modelLabel,
                                isError = false,
                                latencyMs = elapsed
                            )
                        )
                        if (speakReply || settings.agentEnabled) {
                            container.agentManager.speakAssistantReply(guidanceText, forceSpeak = true)
                        }
                    }
                    is HybridRouteDecision.UseCloud -> {
                        if (decision.intent == com.example.engine.PromptIntent.IMAGE_GENERATION) {
                            modelLabel = runCloudImageGeneration(
                                decision = decision,
                                resolvedImagePrompt = resolvedImagePrompt,
                                assistantMsg = assistantMsg,
                                currentUi = currentUi,
                                settings = settings,
                                appStrings = appStrings,
                                startMs = startMs,
                                speakReply = speakReply
                            )
                        } else {
                            val (cloudTopicSummary, cloudHistory) = ConversationMemoryHelper.buildCloudHistory(session, history)
                            val cloudSystemPrompt = CustomInstructionsHelper.composeSystemPrompt(
                                baseSystemPrompt = baseSystemPrompt,
                                settings = settings,
                                sessionTopicSummary = cloudTopicSummary,
                                pluginCapabilitiesBlock = ""
                            )
                            val effectiveCloudSystemPrompt = buildString {
                                append(cloudSystemPrompt)
                                append("\n\n").append(liveClockBlock)
                                if (webSearchContext.isNotBlank()) append("\n\n").append(webSearchContext)
                                if (exportBlock.isNotBlank()) append("\n\n").append(exportBlock)
                            }

                            var cloudSucceeded = false
                            for ((candidateProvider, candidateModelId) in decision.candidates) {
                                val chosenProvider = candidateProvider.copy(selectedModel = candidateModelId)
                                val candidateLabel = "${chosenProvider.displayName} • $candidateModelId"
                                try {
                                    val cloudFlow = container.cloudInferenceService.streamChat(
                                        provider = chosenProvider,
                                        history = cloudHistory,
                                        systemPrompt = effectiveCloudSystemPrompt,
                                        attachedImageUri = imgUri,
                                        settings = settings
                                    )
                                    val cloudReply = collectAndPersistStream(
                                        tokenFlow = cloudFlow,
                                        assistantMsg = assistantMsg.copy(modelLabel = candidateLabel),
                                        startMs = startMs,
                                        speakReply = speakReply && exportRequest == null,
                                        allowPluginExecution = false,
                                        userPromptForLog = promptForModel
                                    )
                                    modelLabel = candidateLabel
                                    if (exportRequest != null) {
                                        attachGeneratedDocument(
                                            exportRequest = exportRequest,
                                            rawReply = cloudReply,
                                            assistantMsg = assistantMsg.copy(modelLabel = candidateLabel),
                                            startMs = startMs,
                                            speakReply = speakReply
                                        )
                                    }
                                    cloudSucceeded = true
                                    container.cloudProviderHealthTracker.recordSuccess(chosenProvider.id)
                                    container.cloudConnectivityMonitor.markReachable(chosenProvider.displayName)
                                    break
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (ex: Exception) {
                                    val msg = ex.message.orEmpty()
                                    val statusCode = CloudProviderHealthTracker.extractHttpStatus(msg)
                                    container.cloudProviderHealthTracker.recordFailure(
                                        providerId = chosenProvider.id,
                                        errorMessage = msg,
                                        httpStatus = statusCode
                                    )
                                    val shouldReprobe = CloudProbeLogic.isConnectivityThrowable(ex) ||
                                        CloudProbeLogic.shouldReprobeAfterCloudError(msg, statusCode)
                                    if (shouldReprobe) {
                                        val stillOnline = container.cloudConnectivityMonitor.probe(
                                            enabledProviders = currentUi.enabledCloudProviders,
                                            force = true
                                        )
                                        if (!stillOnline) {
                                            break
                                        }
                                    }
                                }
                            }

                            if (!cloudSucceeded) {
                                val fallbackLocal = decision.fallbackLocalModel
                                if (fallbackLocal != null) {
                                    modelLabel = fallbackLocal.name
                                    chatDao.upsertMessage(assistantMsg.copy(modelLabel = modelLabel))
                                    try {
                                        val fallbackReply = executeLocalModelInference(
                                            model = fallbackLocal,
                                            session = session,
                                            prompt = promptForModel,
                                            imgUri = imgUri,
                                            systemPrompt = effectiveLocalSystemPrompt,
                                            history = history,
                                            assistantMsg = assistantMsg.copy(modelLabel = modelLabel),
                                            settings = settings,
                                            startMs = startMs,
                                            speakReply = speakReply && exportRequest == null,
                                            allowPluginExecution = isPluginServiceReq
                                        )
                                        if (exportRequest != null) {
                                            attachGeneratedDocument(
                                                exportRequest = exportRequest,
                                                rawReply = fallbackReply,
                                                assistantMsg = assistantMsg.copy(modelLabel = modelLabel),
                                                startMs = startMs,
                                                speakReply = speakReply
                                            )
                                        }
                                    } catch (ce: kotlinx.coroutines.CancellationException) {
                                        throw ce
                                    } catch (_: Exception) {
                                        saveCloudUnavailableResponse(assistantMsg, settings, appStrings.cloudUnavailableMessage, startMs, speakReply)
                                        modelLabel = settings.agentName
                                    }
                                } else {
                                    saveCloudUnavailableResponse(assistantMsg, settings, appStrings.cloudUnavailableMessage, startMs, speakReply)
                                    modelLabel = settings.agentName
                                }
                            }
                        }
                    }
                    is HybridRouteDecision.UseLocal -> {
                        val canEscalateLocally = !isPluginServiceReq &&
                            !effectiveWantsImageGen &&
                            imgUri == null
                        val escalationLevel = if (canEscalateLocally && history.size > 1) {
                            HybridModelRouter.classifyEscalationLevel(promptForModel)
                        } else {
                            com.example.engine.LocalEscalationLevel.NONE
                        }
                        val wantsMoreContext = escalationLevel != com.example.engine.LocalEscalationLevel.NONE
                        val isDeepEscalation = escalationLevel == com.example.engine.LocalEscalationLevel.DEEP
                        val devProfileBefore = if (canEscalateLocally) {
                            runCatching { com.example.engine.DeviceAdvisor.inspect(context) }.getOrNull()
                        } else null
                        val readyLocalCandidates = if (canEscalateLocally) {
                            currentUi.downloadedLocalModels.filter { candidate ->
                                candidate.isDownloaded &&
                                    candidate.filePath.isNotBlank() &&
                                    java.io.File(candidate.filePath).exists() &&
                                    (isDeepEscalation || settings.allowIncompatibleModels ||
                                        com.example.engine.DeviceAdvisor.assessCompatibility(
                                            candidate,
                                            devProfileBefore,
                                            activeLocalVoiceModel
                                        ) != com.example.engine.ModelCompatibilityTier.INCOMPATIBLE)
                            }
                        } else emptyList()

                        val previousChatModel = container.localInferenceEngine.state.value.loadedChatModel ?: decision.model
                        val hadExtraLoadedModels = container.localInferenceEngine.state.value.loadedVisionModel != null ||
                            container.localInferenceEngine.state.value.loadedImageModel != null

                        // Level 1 & Level 2: unload FIRST, then measure real available RAM before choosing the largest model
                        var measuredFreeRamProfile = devProfileBefore
                        val selectedEscalationModel = when (escalationLevel) {
                            com.example.engine.LocalEscalationLevel.DEEP -> {
                                setAssistantActivity(AssistantActivityKind.LOADING_MODEL, "Liberando memoria", "Buscando el modelo más amplio")
                                chatDao.upsertMessage(
                                    assistantMsg.copy(
                                        content = "Liberando memoria temporalmente para buscar el modelo más grande disponible...",
                                        modelLabel = settings.agentName
                                    )
                                )
                                measuredFreeRamProfile = container.localInferenceEngine.unloadAllForDeepEscalation()
                                HybridModelRouter.pickBestModelForFreeRam(
                                    currentModel = decision.model,
                                    readyModels = readyLocalCandidates,
                                    freeRamProfile = measuredFreeRamProfile,
                                    intent = decision.intent,
                                    tightMargin = true,
                                    activeVoiceModel = activeLocalVoiceModel
                                )
                            }
                            com.example.engine.LocalEscalationLevel.STANDARD -> {
                                setAssistantActivity(AssistantActivityKind.LOADING_MODEL, "Revisando memoria libre")
                                chatDao.upsertMessage(
                                    assistantMsg.copy(
                                        content = "Claro, revisando la memoria libre para darte una explicación más amplia...",
                                        modelLabel = settings.agentName
                                    )
                                )
                                measuredFreeRamProfile = container.localInferenceEngine.unloadChatAndMeasureFreeRam()
                                HybridModelRouter.pickBestModelForFreeRam(
                                    currentModel = decision.model,
                                    readyModels = readyLocalCandidates,
                                    freeRamProfile = measuredFreeRamProfile,
                                    intent = decision.intent,
                                    tightMargin = false,
                                    activeVoiceModel = activeLocalVoiceModel
                                ) ?: HybridModelRouter.pickBestModelForFreeRam(
                                    currentModel = decision.model,
                                    readyModels = readyLocalCandidates,
                                    freeRamProfile = measuredFreeRamProfile,
                                    intent = decision.intent,
                                    tightMargin = true,
                                    activeVoiceModel = activeLocalVoiceModel
                                )
                            }
                            com.example.engine.LocalEscalationLevel.NONE -> null
                        }

                        val passiveLargerModel = if (!wantsMoreContext && canEscalateLocally) {
                            HybridModelRouter.pickBestModelForFreeRam(
                                currentModel = decision.model,
                                readyModels = readyLocalCandidates,
                                freeRamProfile = devProfileBefore,
                                intent = decision.intent,
                                tightMargin = false,
                                activeVoiceModel = activeLocalVoiceModel
                            )
                        } else null

                        val isHowToPrompt = Regex(
                            """\b(paso|pasos|como|cómo|guia|guía|detallad|steps|how to|detailed)\b""",
                            RegexOption.IGNORE_CASE
                        ).containsMatchIn(promptForModel)
                        val detailedLocalSystemPrompt = buildString {
                            append(effectiveLocalSystemPrompt)
                            if (wantsMoreContext) {
                                append("\n\n[MANDATORY BROAD EXPLANATION RULE - NO CLARIFYING QUESTIONS]\n")
                                append("The user explicitly asked for a broader explanation, more context, or to know more about the previous topic in this conversation.\n")
                                append("- NEVER ask if they want to know something specific, which aspect interests them, or any clarifying question before answering.\n")
                                append("- Immediately provide a substantially broader, richer, well-structured explanation in the same language as the user.\n")
                                append("- Cover background/context, how it works or why it happens, key concepts and nuances, concrete examples, and practical takeaways.\n")
                                append("- Do NOT repeat a short summary or end with a question instead of explaining.")
                            }
                            if (isHowToPrompt) {
                                append("\n\n[DETAILED STEP-BY-STEP RULE]\n")
                                append("Give a complete, concrete, numbered step-by-step guide (1., 2., 3., ...) with exact menu names/actions/options. Do NOT reply with a one-sentence summary or vague phrases like 'sigue los pasos de seguridad'.")
                            }
                        }

                        val effectiveLocalSettings = if (wantsMoreContext) {
                            settings.copy(maxTokens = settings.maxTokens.coerceAtLeast(1024))
                        } else {
                            settings
                        }
                        val previousUserTopic = if (wantsMoreContext) {
                            history.dropLast(1)
                                .lastOrNull { it.role == MessageRole.USER.name && it.content.isNotBlank() }
                                ?.content
                                ?.trim()
                                ?.take(220)
                                .orEmpty()
                        } else ""
                        val promptForLocalExecution = when {
                            decision.intent == com.example.engine.PromptIntent.IMAGE_GENERATION ||
                                (selectedEscalationModel ?: decision.model).capability == ModelCapability.IMAGE.name ->
                                resolvedImagePrompt
                            wantsMoreContext && previousUserTopic.isNotBlank() ->
                                "$promptForModel\n(Sin preguntarme qué aspecto específico quiero: dame directamente una explicación más amplia y completa sobre «$previousUserTopic» con contexto, detalles y ejemplos.)"
                            else -> promptForModel
                        }

                        val initialModel = selectedEscalationModel ?: decision.model
                        val usedTightDeepMode = isDeepEscalation && selectedEscalationModel != null
                        val isImageTask = decision.intent == com.example.engine.PromptIntent.IMAGE_GENERATION ||
                            initialModel.capability == ModelCapability.IMAGE.name
                        modelLabel = initialModel.name
                        val statusText = when {
                            isImageTask -> {
                                setAssistantActivity(AssistantActivityKind.LOADING_MODEL, "Preparando ${initialModel.name}")
                                "Liberando memoria y preparando **${initialModel.name}** para crear: **$promptForLocalExecution**..."
                            }
                            usedTightDeepMode -> {
                                setAssistantActivity(AssistantActivityKind.LOADING_MODEL, "Cargando ${initialModel.name}", "Modo profundo")
                                "Cargando **${initialModel.name}** en modo profundo (memoria justa) para una respuesta amplia..."
                            }
                            wantsMoreContext && selectedEscalationModel != null -> {
                                setAssistantActivity(AssistantActivityKind.LOADING_MODEL, "Cargando ${initialModel.name}")
                                "Claro, usando **${initialModel.name}** para darte una explicación más amplia..."
                            }
                            else -> ""
                        }
                        if (statusText.isNotBlank()) {
                            chatDao.upsertMessage(
                                assistantMsg.copy(
                                    content = statusText,
                                    modelLabel = modelLabel
                                )
                            )
                        } else {
                            chatDao.upsertMessage(assistantMsg.copy(modelLabel = modelLabel))
                        }
                        try {
                            val canEscalateAfterFirstReply = !wantsMoreContext && passiveLargerModel != null
                            val firstReply = executeLocalModelInference(
                                model = initialModel,
                                session = session,
                                prompt = promptForLocalExecution,
                                imgUri = imgUri,
                                systemPrompt = detailedLocalSystemPrompt,
                                history = history,
                                assistantMsg = assistantMsg.copy(modelLabel = modelLabel),
                                settings = effectiveLocalSettings,
                                startMs = startMs,
                                speakReply = speakReply && !usedTightDeepMode && !wantsMoreContext,
                                suppressTts = canEscalateAfterFirstReply || usedTightDeepMode || wantsMoreContext,
                                allowPluginExecution = isPluginServiceReq,
                                tightMemoryMode = usedTightDeepMode
                            )
                            val postReplyLargerCandidate = when {
                                canEscalateAfterFirstReply -> passiveLargerModel
                                wantsMoreContext && HybridModelRouter.indicatesInsufficientContext(firstReply) -> {
                                    HybridModelRouter.pickBestModelForFreeRam(
                                        currentModel = initialModel,
                                        readyModels = readyLocalCandidates,
                                        freeRamProfile = measuredFreeRamProfile ?: devProfileBefore,
                                        intent = decision.intent,
                                        tightMargin = true,
                                        activeVoiceModel = activeLocalVoiceModel
                                    )
                                }
                                else -> null
                            }
                            val finalLocalReply = if (postReplyLargerCandidate != null &&
                                HybridModelRouter.indicatesInsufficientContext(firstReply)
                            ) {
                                modelLabel = postReplyLargerCandidate.name
                                chatDao.upsertMessage(
                                    assistantMsg.copy(
                                        content = "Cambiando a **${postReplyLargerCandidate.name}** para darte una explicación más amplia...",
                                        modelLabel = modelLabel
                                    )
                                )
                                try {
                                    executeLocalModelInference(
                                        model = postReplyLargerCandidate,
                                        session = session,
                                        prompt = promptForLocalExecution,
                                        imgUri = imgUri,
                                        systemPrompt = detailedLocalSystemPrompt,
                                        history = history,
                                        assistantMsg = assistantMsg.copy(modelLabel = modelLabel),
                                        settings = effectiveLocalSettings,
                                        startMs = startMs,
                                        speakReply = speakReply && exportRequest == null,
                                        suppressTts = exportRequest != null,
                                        allowPluginExecution = false,
                                        tightMemoryMode = wantsMoreContext
                                    )
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    modelLabel = initialModel.name
                                    chatDao.upsertMessage(
                                        assistantMsg.copy(
                                            content = firstReply,
                                            modelLabel = modelLabel,
                                            latencyMs = System.currentTimeMillis() - startMs
                                        )
                                    )
                                    if (speakReply && exportRequest == null) {
                                        container.agentManager.speakAssistantReply(firstReply, forceSpeak = true)
                                    }
                                    firstReply
                                }
                            } else if (wantsMoreContext &&
                                HybridModelRouter.asksClarifyingQuestionInsteadOfAnswering(firstReply)
                            ) {
                                // No larger local model fits in RAM, so retry once with a direct non-question expansion prompt
                                val retryTopic = previousUserTopic.ifBlank { "el tema anterior" }
                                val retryPrompt = "Explica con amplio detalle, contexto, ejemplos y conceptos clave sobre: «$retryTopic». PROHIBIDO hacer preguntas o pedirme que especifique."
                                val retried = try {
                                    executeLocalModelInference(
                                        model = initialModel,
                                        session = session,
                                        prompt = retryPrompt,
                                        imgUri = imgUri,
                                        systemPrompt = detailedLocalSystemPrompt,
                                        history = history,
                                        assistantMsg = assistantMsg.copy(modelLabel = modelLabel),
                                        settings = effectiveLocalSettings,
                                        startMs = startMs,
                                        speakReply = speakReply && exportRequest == null,
                                        suppressTts = exportRequest != null,
                                        allowPluginExecution = false,
                                        tightMemoryMode = usedTightDeepMode
                                    )
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    null
                                }
                                val bestReply = if (!retried.isNullOrBlank() &&
                                    !HybridModelRouter.asksClarifyingQuestionInsteadOfAnswering(retried) &&
                                    retried.length >= firstReply.length
                                ) retried else firstReply
                                chatDao.upsertMessage(
                                    assistantMsg.copy(
                                        content = bestReply,
                                        modelLabel = modelLabel,
                                        latencyMs = System.currentTimeMillis() - startMs
                                    )
                                )
                                if (speakReply && exportRequest == null && bestReply.isNotBlank()) {
                                    container.agentManager.speakAssistantReply(bestReply, forceSpeak = true)
                                }
                                bestReply
                            } else {
                                if (usedTightDeepMode && firstReply.isNotBlank() && exportRequest == null) {
                                    val extraNote = if (hadExtraLoadedModels) {
                                        "visión/imagen se recargarán cuando los uses"
                                    } else {
                                        "modelo de chat anterior restaurado"
                                    }
                                    val annotated = "$firstReply\n\n_Respuesta ampliada con **${initialModel.name}** ($extraNote)._"
                                    chatDao.upsertMessage(
                                        assistantMsg.copy(
                                            content = annotated,
                                            modelLabel = modelLabel,
                                            latencyMs = System.currentTimeMillis() - startMs
                                        )
                                    )
                                    if (speakReply) {
                                        container.agentManager.speakAssistantReply(firstReply, forceSpeak = true)
                                    }
                                    annotated
                                } else {
                                    if ((canEscalateAfterFirstReply || wantsMoreContext) && speakReply && exportRequest == null && firstReply.isNotBlank()) {
                                        container.agentManager.speakAssistantReply(firstReply, forceSpeak = true)
                                    }
                                    firstReply
                                }
                            }
                            if (exportRequest != null && finalLocalReply.isNotBlank()) {
                                attachGeneratedDocument(
                                    exportRequest = exportRequest,
                                    rawReply = finalLocalReply,
                                    assistantMsg = assistantMsg.copy(modelLabel = modelLabel),
                                    startMs = startMs,
                                    speakReply = speakReply
                                )
                            }
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (localErr: Throwable) {
                            if (wantsMoreContext && selectedEscalationModel != null && initialModel.id == selectedEscalationModel.id) {
                                modelLabel = decision.model.name
                                chatDao.upsertMessage(
                                    assistantMsg.copy(
                                        content = "No alcanzó la memoria RAM para cambiar a ${selectedEscalationModel.name}; respondiendo con ${decision.model.name}...",
                                        modelLabel = modelLabel
                                    )
                                )
                                try {
                                    val fallbackReply = executeLocalModelInference(
                                        model = decision.model,
                                        session = session,
                                        prompt = promptForModel,
                                        imgUri = imgUri,
                                        systemPrompt = detailedLocalSystemPrompt,
                                        history = history,
                                        assistantMsg = assistantMsg.copy(modelLabel = modelLabel),
                                        settings = settings,
                                        startMs = startMs,
                                        speakReply = speakReply && exportRequest == null,
                                        allowPluginExecution = isPluginServiceReq
                                    )
                                    if (exportRequest != null && fallbackReply.isNotBlank()) {
                                        attachGeneratedDocument(
                                            exportRequest = exportRequest,
                                            rawReply = fallbackReply,
                                            assistantMsg = assistantMsg.copy(modelLabel = modelLabel),
                                            startMs = startMs,
                                            speakReply = speakReply
                                        )
                                    }
                                } catch (ce2: kotlinx.coroutines.CancellationException) {
                                    throw ce2
                                } catch (fallbackErr: Throwable) {
                                    val msg = "No se pudo completar la respuesta local (${fallbackErr.message ?: "error de memoria o del modelo"})."
                                    chatDao.upsertMessage(
                                        assistantMsg.copy(
                                            content = msg,
                                            modelLabel = modelLabel,
                                            isError = true,
                                            latencyMs = System.currentTimeMillis() - startMs
                                        )
                                    )
                                }
                            } else {
                                val msg = "No se pudo ejecutar el modelo local ${initialModel.name}: ${localErr.message ?: "memoria RAM insuficiente o error interno"}."
                                chatDao.upsertMessage(
                                    assistantMsg.copy(
                                        content = msg,
                                        modelLabel = modelLabel,
                                        isError = true,
                                        latencyMs = System.currentTimeMillis() - startMs
                                    )
                                )
                            }
                        } finally {
                            // After Level 2 deep escalation, unload the giant model and restore only the previous chat model
                            if (usedTightDeepMode && previousChatModel.id != initialModel.id) {
                                runCatching {
                                    container.localInferenceEngine.unloadChatAndMeasureFreeRam()
                                    container.localInferenceEngine.loadModel(
                                        model = previousChatModel,
                                        settings = settings,
                                        forceCapability = ModelCapability.CHAT
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            val totalMs = System.currentTimeMillis() - startMs
            chatDao.upsertMessage(
                assistantMsg.copy(
                    content = "Error: ${e.message ?: "Inference failed"}",
                    modelLabel = modelLabel,
                    isError = true,
                    latencyMs = totalMs
                )
            )
        } finally {
            (chatDao.getSessionById(sessionId) ?: session)?.let { currentSession ->
                val latestMessages = chatDao.getMessagesOnce(sessionId)
                val updatedSession = ConversationMemoryHelper.updateSessionWithTopicSummary(
                    session = currentSession,
                    allMessages = latestMessages,
                    modeName = mode.name,
                    modelLabel = modelLabel
                )
                chatDao.upsertSession(updatedSession)
            }
            _localUi.update {
                it.copy(
                    isGenerating = false,
                    streamingMessageId = null,
                    assistantActivity = null,
                    imageGenerationMode = false,
                    isOnline = HybridModelRouter.isNetworkConnected(context)
                )
            }
        }
    }

    private suspend fun attachGeneratedDocument(
        exportRequest: DocumentExportRequest,
        rawReply: String,
        assistantMsg: ChatMessageEntity,
        startMs: Long,
        speakReply: Boolean
    ) {
        val cleanedReply = ToolTagSanitizer.strip(rawReply).trim()
        if (cleanedReply.isBlank()) return
        val generated = kotlinx.coroutines.withContext(Dispatchers.IO) {
            DocumentExportGenerator(context).generate(exportRequest, cleanedReply)
        }
        val summary = DocumentExportHelper.buildSummaryReply(exportRequest, generated.fileName, cleanedReply)
        val elapsed = System.currentTimeMillis() - startMs
        chatDao.upsertMessage(
            assistantMsg.copy(
                content = summary,
                attachmentType = AttachmentType.DOCUMENT.name,
                attachmentName = generated.fileName,
                attachmentUri = generated.file.absolutePath,
                latencyMs = elapsed,
                isError = false
            )
        )
        if (speakReply) {
            container.agentManager.speakAssistantReply(
                "Listo, generé el archivo ${generated.fileName}.",
                forceSpeak = true
            )
        }
    }

    private suspend fun runVisionToImageRecreation(
        imgUri: Uri,
        userInstruction: String,
        assistantMsg: ChatMessageEntity,
        currentUi: ChatUiState,
        settings: AppSettings,
        startMs: Long,
        speakReply: Boolean
    ) {
        val appStrings = stringsForLanguage(settings.languageCode)
        val imageModel = currentUi.downloadedLocalModels.firstOrNull {
            it.isDownloaded &&
                it.capability == ModelCapability.IMAGE.name &&
                it.filePath.isNotBlank() &&
                File(it.filePath).exists()
        }
        if (imageModel == null) {
            val msg = "Para recrear o modificar una imagen necesitas descargar un modelo local de **Imagen** en **Modelos → Catálogo**.\n\n(Por ahora, sin modelo de imagen solo puedo analizar la foto con texto.)"
            chatDao.upsertMessage(
                assistantMsg.copy(
                    content = msg,
                    modelLabel = settings.agentName,
                    isError = false,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            )
            if (speakReply || settings.agentEnabled) {
                container.agentManager.speakAssistantReply(msg, forceSpeak = true)
            }
            return
        }

        val visionDecision = HybridModelRouter.route(
            context = context,
            prompt = userInstruction,
            hasImage = true,
            hasDocument = false,
            wantsImageGen = false,
            downloadedLocalModels = currentUi.downloadedLocalModels,
            cloudProviders = currentUi.enabledCloudProviders,
            loadedChatModelId = container.localInferenceEngine.state.value.loadedChatModel?.id,
            cloudReachable = container.cloudConnectivityMonitor.probe(
                enabledProviders = currentUi.enabledCloudProviders,
                force = false
            ),
            pausedProviderIds = container.cloudProviderHealthTracker.getPausedProviderIds()
        )
        if (visionDecision is HybridRouteDecision.Unavailable) {
            chatDao.upsertMessage(
                assistantMsg.copy(
                    content = appStrings.visionUnsupportedHint,
                    modelLabel = settings.agentName,
                    isError = false,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            )
            return
        }

        setAssistantActivity(AssistantActivityKind.ANALYZING_MEDIA, "Analizando tu foto")
        chatDao.upsertMessage(
            assistantMsg.copy(
                content = "Analizando tu foto para aplicar los cambios...",
                modelLabel = settings.agentName
            )
        )

        val visionPrompt = ImagePromptHelper.buildVisionEditPrompt(userInstruction)
        var visionLabel = ""
        var combinedPrompt = ""

        when (visionDecision) {
            is HybridRouteDecision.UseCloud -> {
                val visionMsg = listOf(
                    ChatMessageEntity(
                        id = "vision_edit_tmp",
                        sessionId = assistantMsg.sessionId,
                        role = MessageRole.USER.name,
                        content = visionPrompt,
                        attachmentType = AttachmentType.IMAGE.name,
                        attachmentUri = imgUri.toString()
                    )
                )
                for ((candidateProvider, candidateModelId) in visionDecision.candidates) {
                    val chosenProvider = candidateProvider.copy(selectedModel = candidateModelId)
                    try {
                        val sb = StringBuilder()
                        container.cloudInferenceService.streamChat(
                            provider = chosenProvider,
                            history = visionMsg,
                            systemPrompt = "You are a precise visual prompt engineer. Describe the attached image applying the requested change, outputting only the final image generation prompt.",
                            attachedImageUri = imgUri,
                            settings = settings
                        ).collect { delta -> sb.append(delta) }
                        val cleaned = ToolTagSanitizer.strip(sb.toString()).replace("```", "").trim()
                        if (cleaned.isNotBlank()) {
                            combinedPrompt = cleaned
                            visionLabel = "${chosenProvider.displayName} • $candidateModelId"
                            break
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        // Try next candidate or local vision fallback
                    }
                }
                if (combinedPrompt.isBlank()) {
                    val fallbackVision = visionDecision.fallbackLocalModel
                        ?.takeIf { it.supportsCapability(ModelCapability.VISION) }
                    if (fallbackVision != null) {
                        if (container.localInferenceEngine.state.value.loadedVisionModel?.id != fallbackVision.id) {
                            container.localInferenceEngine.loadModel(
                                fallbackVision,
                                settings,
                                forceCapability = ModelCapability.VISION
                            ).getOrThrow()
                        }
                        combinedPrompt = ToolTagSanitizer.strip(
                            container.localInferenceEngine.analyzeImageLocally(imgUri, visionPrompt).getOrThrow()
                        ).trim()
                        visionLabel = fallbackVision.name
                    }
                }
            }
            is HybridRouteDecision.UseLocal -> {
                val localVision = visionDecision.model
                if (!localVision.supportsCapability(ModelCapability.VISION)) {
                    chatDao.upsertMessage(
                        assistantMsg.copy(
                            content = appStrings.visionUnsupportedHint,
                            modelLabel = settings.agentName,
                            isError = false,
                            latencyMs = System.currentTimeMillis() - startMs
                        )
                    )
                    return
                }
                if (container.localInferenceEngine.state.value.loadedVisionModel?.id != localVision.id) {
                    container.localInferenceEngine.loadModel(
                        localVision,
                        settings,
                        forceCapability = ModelCapability.VISION
                    ).getOrThrow()
                }
                combinedPrompt = ToolTagSanitizer.strip(
                    container.localInferenceEngine.analyzeImageLocally(imgUri, visionPrompt).getOrThrow()
                ).trim()
                visionLabel = localVision.name
            }
            is HybridRouteDecision.Unavailable -> return
        }

        if (combinedPrompt.isBlank()) {
            chatDao.upsertMessage(
                assistantMsg.copy(
                    content = "No pude analizar la foto con el modelo de visión actual. Verifica tu conexión o el modelo de visión descargado.",
                    modelLabel = settings.agentName,
                    isError = true,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            )
            return
        }

        val chainLabel = if (visionLabel.isNotBlank()) "$visionLabel → ${imageModel.name}" else imageModel.name
        chatDao.upsertMessage(
            assistantMsg.copy(
                content = "Recreando la imagen con tus cambios: **$userInstruction**...",
                modelLabel = chainLabel
            )
        )

        if (container.localInferenceEngine.state.value.loadedImageModel?.id != imageModel.id) {
            container.localInferenceEngine.loadModel(
                imageModel,
                settings,
                forceCapability = ModelCapability.IMAGE
            ).getOrThrow()
        }

        val outputPath = runLocalImageGenerationWithProgress(
            imagePrompt = combinedPrompt,
            displayLabel = userInstruction,
            assistantMsg = assistantMsg.copy(modelLabel = chainLabel),
            modelName = imageModel.name,
            startMs = startMs
        )
        val elapsed = System.currentTimeMillis() - startMs
        val finalText = "Imagen recreada a partir de tu foto para: **$userInstruction**\n\n_Nota: es una recreación generada desde el análisis visual de tu foto (no edición píxel a píxel)._"
        chatDao.upsertMessage(
            assistantMsg.copy(
                content = finalText,
                generatedImagePath = outputPath,
                modelLabel = chainLabel,
                latencyMs = elapsed,
                isError = false
            )
        )
        if (speakReply) {
            container.agentManager.speakAssistantReply(
                "Listo, recreé la imagen a partir de tu foto.",
                forceSpeak = true
            )
        }
    }

    private suspend fun executeLocalModelInference(
        model: LocalModelEntity,
        session: ChatSessionEntity?,
        prompt: String,
        imgUri: Uri?,
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        assistantMsg: ChatMessageEntity,
        settings: AppSettings,
        startMs: Long,
        speakReply: Boolean = false,
        suppressTts: Boolean = false,
        allowPluginExecution: Boolean = false,
        tightMemoryMode: Boolean = false
    ): String {
        val baseCap = runCatching { ModelCapability.valueOf(model.capability) }
            .getOrDefault(ModelCapability.CHAT)
        val targetCap = when {
            baseCap == ModelCapability.IMAGE -> ModelCapability.IMAGE
            imgUri != null && model.supportsCapability(ModelCapability.VISION) -> ModelCapability.VISION
            model.supportsCapability(ModelCapability.CHAT) -> ModelCapability.CHAT
            else -> baseCap
        }
        val engineState = container.localInferenceEngine.state.value
        val needsLoad = when (targetCap) {
            ModelCapability.CHAT -> engineState.loadedChatModel?.id != model.id
            ModelCapability.VISION -> engineState.loadedVisionModel?.id != model.id
            ModelCapability.IMAGE -> engineState.loadedImageModel?.id != model.id
            ModelCapability.AUDIO, ModelCapability.VOICE -> false
        }
        if (needsLoad) {
            setAssistantActivity(AssistantActivityKind.LOADING_MODEL, "Cargando ${model.name}")
            container.localInferenceEngine.loadModel(
                model = model,
                settings = settings,
                forceCapability = targetCap,
                tightMemoryMode = tightMemoryMode
            ).getOrThrow()
            if (targetCap == ModelCapability.CHAT) {
                setAssistantActivity(AssistantActivityKind.THINKING_READING, "Pensando")
            }
        }

        return when {
            targetCap == ModelCapability.IMAGE -> {
                val imgPrompt = prompt.removePrefix("/imagine ").trim()
                val path = runLocalImageGenerationWithProgress(
                    imagePrompt = imgPrompt,
                    displayLabel = imgPrompt,
                    assistantMsg = assistantMsg,
                    modelName = model.name,
                    startMs = startMs
                )
                val elapsed = System.currentTimeMillis() - startMs
                val txt = "Imagen generada para: **$imgPrompt**"
                chatDao.upsertMessage(
                    assistantMsg.copy(
                        content = txt,
                        generatedImagePath = path,
                        latencyMs = elapsed
                    )
                )
                txt
            }
            imgUri != null && targetCap == ModelCapability.VISION -> {
                setAssistantActivity(AssistantActivityKind.ANALYZING_MEDIA, "Analizando imagen", model.name)
                val text = container.localInferenceEngine.analyzeImageLocally(
                    imageUri = imgUri,
                    prompt = prompt.ifBlank { "Describe this image in detail." }
                ).getOrThrow()
                val elapsed = System.currentTimeMillis() - startMs
                val stripped = ToolTagSanitizer.strip(text)
                chatDao.upsertMessage(
                    assistantMsg.copy(content = stripped, latencyMs = elapsed)
                )
                stripped
            }
            else -> {
                val contextBlock = ConversationMemoryHelper.buildLocalConversationContext(
                    session = session,
                    previousMessages = history.dropLast(1),
                    settings = settings,
                    currentUserPrompt = prompt
                )
                val tokenFlow = container.localInferenceEngine.streamChat(
                    systemPrompt = systemPrompt,
                    conversationContext = contextBlock,
                    userPrompt = prompt,
                    settings = settings,
                    tightMemoryMode = tightMemoryMode
                )
                try {
                    collectAndPersistStream(
                        tokenFlow = tokenFlow,
                        assistantMsg = assistantMsg,
                        startMs = startMs,
                        speakReply = speakReply && !suppressTts,
                        allowPluginExecution = allowPluginExecution,
                        userPromptForLog = prompt
                    )
                } catch (emptyErr: IllegalStateException) {
                    if (allowPluginExecution || emptyErr.message != "Empty model response") throw emptyErr
                    // Retry once with lower temperature when the small model emitted only hallucinated tool tags
                    val retryFlow = container.localInferenceEngine.streamChat(
                        systemPrompt = systemPrompt,
                        conversationContext = contextBlock,
                        userPrompt = prompt,
                        settings = settings.copy(temperature = settings.temperature.coerceAtMost(0.35f)),
                        tightMemoryMode = tightMemoryMode
                    )
                    collectAndPersistStream(
                        tokenFlow = retryFlow,
                        assistantMsg = assistantMsg,
                        startMs = startMs,
                        speakReply = speakReply && !suppressTts,
                        allowPluginExecution = false,
                        userPromptForLog = prompt
                    )
                }
            }
        }
    }

    private suspend fun runLocalImageGenerationWithProgress(
        imagePrompt: String,
        displayLabel: String,
        assistantMsg: ChatMessageEntity,
        modelName: String,
        startMs: Long
    ): String = coroutineScope {
        val paramsRef = java.util.concurrent.atomic.AtomicReference<com.example.engine.ImageGenRuntimeParams?>(null)
        setAssistantActivity(AssistantActivityKind.PAINTING_IMAGE, "Pintando imagen", modelName)
        val tickerJob = launch(Dispatchers.IO) {
            while (true) {
                delay(4_000L)
                val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(1L)
                val p = paramsRef.get()
                val spec = if (p != null) {
                    "${p.width}×${p.height}, ${p.steps} pasos, CPU (${p.threads} hilos)"
                } else {
                    "CPU"
                }
                setAssistantActivity(
                    kind = AssistantActivityKind.PAINTING_IMAGE,
                    label = "Pintando imagen",
                    detail = "$spec • ${elapsedSec} s"
                )
                chatDao.upsertMessage(
                    assistantMsg.copy(
                        content = "Generando imagen con **$modelName** para: **$displayLabel**\n\n_Modo seguro: $spec • ${elapsedSec} s transcurridos..._"
                    )
                )
            }
        }
        try {
            container.localInferenceEngine.generateImageLocally(
                prompt = imagePrompt,
                onParamsSelected = { selected ->
                    paramsRef.set(selected)
                    setAssistantActivity(
                        kind = AssistantActivityKind.PAINTING_IMAGE,
                        label = "Pintando imagen",
                        detail = "${selected.width}×${selected.height}, ${selected.steps} pasos • CPU"
                    )
                }
            ).getOrThrow()
        } finally {
            tickerJob.cancel()
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                tickerJob.join()
            }
        }
    }

    private suspend fun runCloudImageGeneration(
        decision: HybridRouteDecision.UseCloud,
        resolvedImagePrompt: String,
        assistantMsg: ChatMessageEntity,
        currentUi: ChatUiState,
        settings: AppSettings,
        appStrings: com.example.ui.i18n.AppStrings,
        startMs: Long,
        speakReply: Boolean
    ): String {
        var lastFreeImageError: String? = null
        var lastCloudImageError: String? = null
        for ((candidateProvider, candidateModelId) in decision.candidates) {
            val isFreeEngine = candidateProvider.id == HybridModelRouter.FREE_IMAGE_PROVIDER_ID
            val chosenProvider = candidateProvider.copy(selectedModel = candidateModelId)
            try {
                setAssistantActivity(
                    kind = AssistantActivityKind.PAINTING_IMAGE,
                    label = "Generando imagen",
                    detail = if (isFreeEngine) "IA gratis en la nube" else chosenProvider.displayName
                )
                chatDao.upsertMessage(
                    assistantMsg.copy(
                        content = if (isFreeEngine) {
                            "Generando imagen gratis en la nube para: **$resolvedImagePrompt**..."
                        } else {
                            "Generando imagen en la nube con **${chosenProvider.displayName}** para: **$resolvedImagePrompt**..."
                        },
                        modelLabel = if (isFreeEngine) "IA Gratis (Nube)" else chosenProvider.displayName
                    )
                )
                val (imagePath, usedModel) = if (isFreeEngine) {
                    container.cloudInferenceService
                        .generateFreeImage(resolvedImagePrompt)
                        .getOrThrow()
                } else {
                    container.cloudInferenceService
                        .generateImage(chosenProvider, resolvedImagePrompt)
                        .getOrThrow()
                }
                val usedLabel = if (isFreeEngine) usedModel else "${chosenProvider.displayName} • $usedModel"
                val finalText = "Imagen generada para: **$resolvedImagePrompt**"
                chatDao.upsertMessage(
                    assistantMsg.copy(
                        content = finalText,
                        generatedImagePath = imagePath,
                        modelLabel = usedLabel,
                        latencyMs = System.currentTimeMillis() - startMs
                    )
                )
                if (speakReply) {
                    container.agentManager.speakAssistantReply(
                        rawText = if (settings.languageCode.lowercase().startsWith("es")) "Imagen lista." else "Image ready.",
                        forceSpeak = true
                    )
                }
                if (!isFreeEngine) {
                    container.cloudProviderHealthTracker.recordSuccess(chosenProvider.id)
                }
                container.cloudConnectivityMonitor.markReachable(if (isFreeEngine) usedModel else chosenProvider.displayName)
                return usedLabel
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (ex: Exception) {
                val msg = ex.message.orEmpty()
                val statusCode = CloudProviderHealthTracker.extractHttpStatus(msg)
                if (isFreeEngine) {
                    lastFreeImageError = msg.take(200)
                } else {
                    lastCloudImageError = "${chosenProvider.displayName}: ${msg.take(180)}"
                    if (statusCode == 401 || statusCode == 429 || CloudProbeLogic.isConnectivityThrowable(ex)) {
                        container.cloudProviderHealthTracker.recordFailure(
                            providerId = chosenProvider.id,
                            errorMessage = msg,
                            httpStatus = statusCode
                        )
                    }
                }
                val shouldReprobe = CloudProbeLogic.isConnectivityThrowable(ex) ||
                    (!isFreeEngine && CloudProbeLogic.shouldReprobeAfterCloudError(msg, statusCode))
                if (shouldReprobe) {
                    val stillOnline = container.cloudConnectivityMonitor.probe(
                        enabledProviders = currentUi.enabledCloudProviders,
                        force = true
                    )
                    if (!stillOnline) {
                        break
                    }
                }
            }
        }

        val errMsg = when {
            !lastFreeImageError.isNullOrBlank() ->
                "No se pudo generar la imagen gratis en la nube ($lastFreeImageError). Intenta de nuevo en unos momentos."
            !lastCloudImageError.isNullOrBlank() ->
                "No se pudo generar la imagen en la nube ($lastCloudImageError)."
            else -> appStrings.noLocalImageModelMsg
        }
        saveCloudUnavailableResponse(assistantMsg, settings, errMsg, startMs, speakReply)
        return settings.agentName
    }

    private suspend fun saveCloudUnavailableResponse(
        assistantMsg: ChatMessageEntity,
        settings: AppSettings,
        message: String,
        startMs: Long,
        speakReply: Boolean
    ) {
        val elapsed = System.currentTimeMillis() - startMs
        chatDao.upsertMessage(
            assistantMsg.copy(
                content = message,
                modelLabel = settings.agentName,
                isError = false,
                latencyMs = elapsed
            )
        )
        if (speakReply || settings.agentEnabled) {
            container.agentManager.speakAssistantReply(message, forceSpeak = true)
        }
    }

    private suspend fun collectAndPersistStream(
        tokenFlow: kotlinx.coroutines.flow.Flow<String>,
        assistantMsg: ChatMessageEntity,
        startMs: Long,
        speakReply: Boolean = false,
        allowPluginExecution: Boolean = true,
        userPromptForLog: String = ""
    ): String {
        val buffer = StringBuilder()
        var chunkCount = 0
        var lastDbFlush = 0L

        tokenFlow.collect { delta ->
            buffer.append(delta)
            chunkCount++
            if (chunkCount == 1) {
                setAssistantActivity(AssistantActivityKind.WRITING, "Escribiendo respuesta")
            }
            val now = System.currentTimeMillis()
            val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000f
            val tps = chunkCount / elapsedSec
            _localUi.update { it.copy(liveTokensPerSec = tps) }

            if (now - lastDbFlush >= 90L && buffer.isNotBlank()) {
                val preview = ToolTagSanitizer.strip(buffer.toString())
                if (preview.isNotBlank()) {
                    chatDao.upsertMessage(
                        assistantMsg.copy(
                            content = preview,
                            tokensPerSec = tps,
                            latencyMs = now - startMs,
                            tokenCount = chunkCount
                        )
                    )
                    lastDbFlush = now
                }
            }
        }

        val totalMs = System.currentTimeMillis() - startMs
        val finalTps = chunkCount / (totalMs.coerceAtLeast(1L) / 1000f)
        val settings = container.settingsStore.settings.first()
        val rawContent = buffer.toString().trim()
        if (rawContent.isBlank()) {
            throw IllegalStateException("Empty model response")
        }
        val finalContent = if (allowPluginExecution) {
            val (afterDevice, deviceAction) = container.devicePluginExecutor.executeToolTagsWithActions(rawContent, settings)
            if (deviceAction != null) {
                container.devicePluginExecutor.recordMediaAction(assistantMsg.id, deviceAction)
            }
            val afterEtecsa = container.etecsaPluginExecutor.executeToolTagsIfPresent(afterDevice, settings)
            if (afterEtecsa != afterDevice &&
                assistantMsg.sessionId != EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID
            ) {
                container.etecsaPluginExecutor.logServiceActionToEtecsaChat(
                    userActionText = userPromptForLog,
                    assistantResultText = afterEtecsa,
                    toolUsed = "ETECSA_AI",
                    settings = settings
                )
            }
            val afterBanca = container.bancaRemotaPluginExecutor.executeToolTagsIfPresent(afterEtecsa, settings)
            if (afterBanca != afterEtecsa &&
                assistantMsg.sessionId != BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID
            ) {
                container.bancaRemotaPluginExecutor.logServiceActionToBancaChat(
                    userActionText = userPromptForLog,
                    assistantResultText = afterBanca,
                    toolUsed = "BANCA_AI",
                    settings = settings
                )
            }
            val afterGoogle = container.googleWorkspacePluginExecutor.executeToolTagsIfPresent(afterBanca, settings)
            ToolTagSanitizer.strip(afterGoogle)
                .ifBlank { throw IllegalStateException("Empty model response") }
        } else {
            ToolTagSanitizer.strip(rawContent)
                .ifBlank { throw IllegalStateException("Empty model response") }
        }
        chatDao.upsertMessage(
            assistantMsg.copy(
                content = finalContent,
                tokensPerSec = finalTps,
                latencyMs = totalMs,
                tokenCount = chunkCount
            )
        )
        if (speakReply) {
            container.agentManager.speakAssistantReply(
                rawText = finalContent,
                forceSpeak = true,
                userPrompt = userPromptForLog
            )
        }
        return finalContent
    }

    fun regenerateLastResponse() {
        val current = uiState.value
        val msgs = current.messages
        val lastUser = msgs.lastOrNull { it.role == MessageRole.USER.name } ?: return
        val sessionId = current.activeSession?.id ?: return
        viewModelScope.launch {
            chatDao.deleteMessagesFrom(sessionId, lastUser.timestamp + 1L)
            sendMessage(lastUser.content)
        }
    }

    fun exportActiveSessionMarkdown(): String {
        val current = uiState.value
        val title = current.activeSession?.title ?: "AsistenteAI Chat"
        return buildString {
            append("# ").append(title).append("\n\n")
            current.messages.forEach { msg ->
                val sender = if (msg.role == MessageRole.USER.name) "User" else "Assistant (${msg.modelLabel})"
                append("### ").append(sender).append("\n")
                append(msg.content).append("\n\n")
            }
        }
    }

    private suspend fun ensureSession(
        firstPrompt: String,
        mode: ExecutionMode,
        settings: AppSettings,
        overrideSystem: String?
    ): String {
        val existingId = _activeSessionId.value
        if (existingId != null && chatDao.getSessionById(existingId) != null) return existingId

        val newId = UUID.randomUUID().toString()
        val title = firstPrompt.take(36).ifBlank { "New Private Chat" }
        val modelLabel = resolveModelLabel(mode, uiState.value)
        chatDao.upsertSession(
            ChatSessionEntity(
                id = newId,
                title = title,
                mode = mode.name,
                modelName = modelLabel,
                systemPrompt = overrideSystem ?: settings.defaultSystemPrompt
            )
        )
        _activeSessionId.value = newId
        return newId
    }

    private fun resolveModelLabel(mode: ExecutionMode, state: ChatUiState): String {
        return state.agentName
    }



    fun selectBancaPersonalCard(card: BankCardEntry) {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            container.bancaRemotaPluginExecutor.ensureBancaChatSession(settings)
            _activeSessionId.value = BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID
            val res = container.bancaRemotaPluginExecutor.selectPersonalCardForPendingOperation(card.id, settings)
            container.bancaRemotaPluginExecutor.logServiceActionToBancaChat(
                userActionText = "${card.alias} (${card.bank})",
                assistantResultText = res.message,
                toolUsed = res.toolUsed,
                settings = settings
            )
        }
    }

    fun confirmBancaAlreadyAuthenticated() {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val res = container.bancaRemotaPluginExecutor.confirmAlreadyAuthenticatedAndExecute(settings)
            if (res.handled && res.message.isNotBlank()) {
                container.bancaRemotaPluginExecutor.logServiceActionToBancaChat(
                    userActionText = "",
                    assistantResultText = res.message,
                    toolUsed = res.toolUsed,
                    settings = settings
                )
            }
        }
    }

    fun cancelBancaWorkflow() {
        container.bancaRemotaPluginExecutor.cancelPendingWorkflow()
    }

    fun playMediaItem(item: MediaFileMatch) {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            val result = container.devicePluginExecutor.openMediaExternally(item, isEs)
            if (result.message.isNotBlank()) {
                _localUi.update { it.copy(statusNotice = result.message) }
            }
        }
    }

    fun openYouTubeSearch(query: String) {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            val result = container.devicePluginExecutor.openYouTubeSearch(query, isEs)
            if (result.message.isNotBlank()) {
                _localUi.update { it.copy(statusNotice = result.message) }
            }
        }
    }

    fun toggleFlashlight() {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            val result = container.devicePluginExecutor.toggleFlashlight(isEs)
            if (result.message.isNotBlank()) {
                _localUi.update { it.copy(statusNotice = result.message) }
            }
        }
    }

    fun openConnectivityPanel() {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            val result = container.devicePluginExecutor.openConnectivityPanel(isEs)
            if (result.message.isNotBlank()) {
                _localUi.update { it.copy(statusNotice = result.message) }
            }
        }
    }

    fun openAppByName(name: String) {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            val result = container.devicePluginExecutor.openAppByName(name, isEs)
            if (result.message.isNotBlank()) {
                _localUi.update { it.copy(statusNotice = result.message) }
            }
        }
    }

    private fun buildLiveClockBlock(languageCode: String): String {
        val now = Date()
        val isEs = languageCode.lowercase().startsWith("es")
        val locale = if (isEs) Locale("es", "ES") else Locale.getDefault()
        val timeFmt = SimpleDateFormat("HH:mm", locale)
        val dateFmt = if (isEs) {
            SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", locale)
        } else {
            SimpleDateFormat("EEEE, MMM d, yyyy", locale)
        }
        val zoneId = java.util.TimeZone.getDefault().id
        return "[CURRENT DEVICE DATE & TIME]\n" +
            "Local device clock right now: ${timeFmt.format(now)}, ${dateFmt.format(now)} ($zoneId).\n" +
            "If the user asks for the current time, date, or day of the week, answer directly with this exact clock value. Do NOT claim you lack a clock or cannot check the time."
    }

    class Factory(
        private val context: Context,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ChatViewModel(context, container) as T
        }
    }
}
