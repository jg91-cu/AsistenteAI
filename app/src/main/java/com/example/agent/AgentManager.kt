package com.example.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.core.content.ContextCompat
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.ExecutionMode
import com.example.data.local.LocalModelEntity
import com.example.data.local.MessageRole
import com.example.data.local.ModelCapability
import com.example.data.local.AsistenteAiDatabase
import com.example.data.prefs.AgentVoiceGender
import com.example.data.prefs.AppSettings
import com.example.data.prefs.SettingsStore
import com.example.data.prefs.SpeechRecognitionMode
import com.example.engine.BancaRemotaPluginExecutor
import com.example.engine.CloudConnectivityMonitor
import com.example.engine.CloudInferenceService
import com.example.engine.CloudProbeLogic
import com.example.engine.CloudProviderHealthTracker
import com.example.engine.ConversationMemoryHelper
import com.example.engine.CustomInstructionsHelper
import com.example.engine.DevicePluginExecutor
import com.example.engine.EtecsaPluginExecutor
import com.example.engine.GoogleWorkspacePluginExecutor
import com.example.engine.HybridModelRouter
import com.example.engine.HybridRouteDecision
import com.example.engine.LocalInferenceEngine
import com.example.engine.SherpaOnnxSpeechEngine
import com.example.engine.ToolTagSanitizer
import com.example.ui.i18n.stringsForLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

enum class AgentStatus {
    IDLE,
    LISTENING_WAKE_WORD,
    GREETING,
    LISTENING_COMMAND,
    THINKING,
    SPEAKING,
    ERROR
}

data class AgentRuntimeState(
    val status: AgentStatus = AgentStatus.IDLE,
    val voiceAmplitude: Float = 0f,
    val lastTranscript: String = "",
    val isBackgroundRunning: Boolean = false,
    val isOfflineVoice: Boolean = true,
    val isCloudConnected: Boolean = false,
    val cloudStatusLabel: String = "Offline",
    val activeTtsEngineLabel: String = "",
    val activeTtsEnginePackage: String = "",
    val needsOfflineSttInstallPrompt: Boolean = false,
    val errorMessage: String? = null,
    val showBackgroundOverlay: Boolean = false,
    val overlayUserQuery: String = "",
    val overlayResponseText: String = ""
)

class AgentManager(
    private val context: Context,
    private val database: AsistenteAiDatabase,
    private val settingsStore: SettingsStore,
    private val localInferenceEngine: LocalInferenceEngine,
    private val cloudInferenceService: CloudInferenceService,
    private val cloudConnectivityMonitor: CloudConnectivityMonitor,
    private val cloudProviderHealthTracker: CloudProviderHealthTracker,
    private val sherpaOnnxSpeechEngine: SherpaOnnxSpeechEngine,
    private val devicePluginExecutor: DevicePluginExecutor,
    private val googleWorkspacePluginExecutor: GoogleWorkspacePluginExecutor,
    private val etecsaPluginExecutor: EtecsaPluginExecutor,
    private val bancaRemotaPluginExecutor: BancaRemotaPluginExecutor,
    private val activeChatSessionId: MutableStateFlow<String?>,
    private val isAppInForeground: StateFlow<Boolean>,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(AgentRuntimeState())
    val state: StateFlow<AgentRuntimeState> = _state.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false
    private var speechRecognizer: SpeechRecognizer? = null

    private var currentSettings: AppSettings = AppSettings()
    private var amplitudeEnvelopeJob: Job? = null
    private var pendingRestartRunnable: Runnable? = null
    private var delayedGreetingTimeoutRunnable: Runnable? = null
    private var activeQueryJob: Job? = null
    private var sherpaListenJob: Job? = null
    private var wakeChimeJob: Job? = null
    private val sherpaStopSignal = AtomicBoolean(false)
    @Volatile
    private var lastAudioCallbackMs: Long = 0L
    @Volatile
    private var listenCommandAfterUtteranceId: String? = null
    @Volatile
    private var wakeWordActive: Boolean = false
    @Volatile
    private var isListeningCommand: Boolean = false
    @Volatile
    private var awaitingDelayedGreetingFollowUp: Boolean = false
    @Volatile
    private var hasUserSpokenInCommand: Boolean = false
    @Volatile
    private var greetingPhraseIndex: Int = 0
    @Volatile
    private var attemptedOfflineModelDownload: Boolean = false

    fun dismissOfflineSttPrompt() {
        _state.update { it.copy(needsOfflineSttInstallPrompt = false) }
    }

    fun start() {
        initTts()
        scope.launch {
            settingsStore.settings.collect { settings ->
                val prevLang = currentSettings.languageCode
                val prevGender = currentSettings.agentVoiceGender
                val prevEnabled = currentSettings.agentEnabled
                val prevBackground = currentSettings.agentBackgroundEnabled
                currentSettings = settings
                if (ttsReady && (prevLang != settings.languageCode || prevGender != settings.agentVoiceGender)) {
                    mainHandler.post { applyVoiceProfile(settings) }
                }
                if (prevEnabled && !settings.agentEnabled) {
                    stopAll()
                } else if (prevBackground && !settings.agentBackgroundEnabled) {
                    stopListening()
                }
            }
        }
        scope.launch {
            cloudConnectivityMonitor.status.collect { cloudStatus ->
                _state.update { current ->
                    current.copy(
                        isCloudConnected = cloudStatus.isReachable == true,
                        cloudStatusLabel = cloudStatus.sourceLabel
                    )
                }
            }
        }
    }

    fun refreshTtsEngine() {
        mainHandler.post {
            val current = tts
            if (current == null) {
                initTts()
                return@post
            }
            val currentDefault = runCatching { current.defaultEngine.orEmpty() }.getOrDefault("")
            val knownPkg = _state.value.activeTtsEnginePackage
            if (currentDefault.isNotBlank() && knownPkg.isNotBlank() && currentDefault != knownPkg) {
                runCatching { current.stop() }
                runCatching { current.shutdown() }
                tts = null
                ttsReady = false
                initTts()
            } else if (ttsReady) {
                applyVoiceProfile(currentSettings)
            }
        }
    }

    private fun initTts() {
        if (tts != null) return
        mainHandler.post {
            if (tts != null) return@post
            runCatching {
                tts = TextToSpeech(context) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        applyVoiceProfile(currentSettings)
                        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                val isGreeting = utteranceId == listenCommandAfterUtteranceId
                                _state.update {
                                    it.copy(
                                        status = if (isGreeting) AgentStatus.GREETING else AgentStatus.SPEAKING,
                                        errorMessage = null
                                    )
                                }
                                startVoiceRhythmTicker()
                            }

                            override fun onAudioAvailable(utteranceId: String?, audio: ByteArray?) {
                                if (audio == null || audio.size < 2) return
                                lastAudioCallbackMs = System.currentTimeMillis()
                                val rms = computePcm16Rms(audio)
                                val normalized = (rms / 6500f).coerceIn(0.08f, 1f)
                                _state.update { prev ->
                                    val smoothed = prev.voiceAmplitude * 0.42f + normalized * 0.58f
                                    prev.copy(voiceAmplitude = smoothed)
                                }
                            }

                            override fun onDone(utteranceId: String?) {
                                onUtteranceFinished(utteranceId)
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                onUtteranceFinished(utteranceId)
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                onUtteranceFinished(utteranceId)
                            }
                        })
                    } else {
                        ttsReady = false
                        _state.update {
                            it.copy(errorMessage = "TTS engine initialization failed")
                        }
                    }
                }
            }.onFailure {
                ttsReady = false
            }
        }
    }

    private fun onUtteranceFinished(utteranceId: String?) {
        stopVoiceRhythmTicker()
        val shouldListenCommand = utteranceId != null && utteranceId == listenCommandAfterUtteranceId
        if (shouldListenCommand) {
            listenCommandAfterUtteranceId = null
            _state.update { it.copy(voiceAmplitude = 0f, status = AgentStatus.LISTENING_COMMAND) }
            startCommandListeningInternal()
        } else {
            val nextStatus = if (wakeWordActive && _state.value.isBackgroundRunning) {
                AgentStatus.LISTENING_WAKE_WORD
            } else {
                AgentStatus.IDLE
            }
            _state.update { it.copy(voiceAmplitude = 0f, status = nextStatus) }
            if (wakeWordActive && _state.value.isBackgroundRunning) {
                scheduleWakeWordRestart(450L)
            }
        }
    }

    private fun startVoiceRhythmTicker() {
        amplitudeEnvelopeJob?.cancel()
        amplitudeEnvelopeJob = scope.launch(Dispatchers.Default) {
            var phase = 0.0
            while (isActive) {
                delay(45L)
                val now = System.currentTimeMillis()
                // If TTS engine isn't sending PCM frames via onAudioAvailable, synthesize natural speech cadence
                if (now - lastAudioCallbackMs > 90L) {
                    phase += 0.42
                    val cadence = (0.35 + 0.35 * sin(phase) + 0.22 * sin(phase * 2.3 + 0.7)).toFloat()
                    _state.update { it.copy(voiceAmplitude = cadence.coerceIn(0.12f, 0.92f)) }
                }
            }
        }
    }

    private fun stopVoiceRhythmTicker() {
        amplitudeEnvelopeJob?.cancel()
        amplitudeEnvelopeJob = null
    }

    private fun computePcm16Rms(pcmBytes: ByteArray): Float {
        var sumSq = 0.0
        var samples = 0
        var i = 0
        while (i + 1 < pcmBytes.size) {
            val low = pcmBytes[i].toInt() and 0xFF
            val high = pcmBytes[i + 1].toInt()
            val sample = ((high shl 8) or low).toDouble()
            sumSq += sample * sample
            samples++
            i += 2
        }
        if (samples == 0) return 0f
        return sqrt(sumSq / samples).toFloat()
    }

    private fun applyVoiceProfile(settings: AppSettings) {
        val engine = tts ?: return
        val enginePkg = runCatching { engine.defaultEngine.orEmpty() }.getOrDefault("")
        val engineLabel = runCatching {
            engine.engines.firstOrNull { it.name == enginePkg }?.label?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: enginePkg.substringAfterLast('.').ifBlank { "System TTS" }

        val locale = localeForCode(settings.languageCode)
        val langSupport = runCatching { engine.isLanguageAvailable(locale) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (langSupport >= TextToSpeech.LANG_AVAILABLE) {
            runCatching { engine.language = locale }
        }

        val desiredGender = settings.agentVoiceGender
        val allVoices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        // Prefer offline voices when the engine exposes Voice metadata, without breaking third-party engines
        val offlineVoices = allVoices.filter { !it.isNetworkConnectionRequired }
        val poolSource = offlineVoices.ifEmpty { allVoices }
        val langMatches = poolSource.filter {
            it.locale?.language.equals(locale.language, ignoreCase = true)
        }
        val pool = langMatches.ifEmpty { poolSource }
        val matchedGenderVoice = pickExplicitGenderVoice(pool, desiredGender)
        if (matchedGenderVoice != null) {
            runCatching { engine.voice = matchedGenderVoice }
        }

        val activeVoice = matchedGenderVoice ?: runCatching { engine.voice ?: engine.defaultVoice }.getOrNull()
        val usingOfflineTts = if (activeVoice != null) {
            !activeVoice.isNetworkConnectionRequired
        } else {
            // Third-party/unofficial TTS engines often omit Voice metadata and run locally
            true
        }
        _state.update {
            it.copy(
                isOfflineVoice = usingOfflineTts,
                activeTtsEnginePackage = enginePkg,
                activeTtsEngineLabel = engineLabel
            )
        }

        if (matchedGenderVoice != null) {
            if (desiredGender == AgentVoiceGender.MALE) {
                engine.setPitch(0.92f)
                engine.setSpeechRate(0.99f)
            } else {
                engine.setPitch(1.04f)
                engine.setSpeechRate(1.01f)
            }
        } else {
            // Preserve third-party engine's chosen voice while applying subtle pitch distinction
            if (desiredGender == AgentVoiceGender.MALE) {
                engine.setPitch(0.82f)
                engine.setSpeechRate(0.98f)
            } else {
                engine.setPitch(1.10f)
                engine.setSpeechRate(1.02f)
            }
        }
    }

    private fun pickExplicitGenderVoice(voices: List<Voice>, gender: AgentVoiceGender): Voice? {
        if (voices.isEmpty()) return null
        val offlineFirst = voices.sortedBy { if (it.isNetworkConnectionRequired) 1 else 0 }
        val femaleTokens = listOf("female", "woman", "mujer", "-f-", "-esf", "-enf", "iof", "sfb", "sfg", "tpf", "eef")
        val maleTokens = listOf("male", "man", "hombre", "-m-", "-esm", "-enm", "iom", "iol", "esd", "eed")
        val targetTokens = if (gender == AgentVoiceGender.FEMALE) femaleTokens else maleTokens
        return offlineFirst.firstOrNull { voice ->
            val n = voice.name.lowercase()
            val features = runCatching { voice.features?.joinToString(" ")?.lowercase().orEmpty() }.getOrDefault("")
            targetTokens.any { token -> token in n || token in features }
        }
    }

    fun setBackgroundServiceRunning(running: Boolean) {
        _state.update { it.copy(isBackgroundRunning = running) }
        if (!running && _state.value.status == AgentStatus.LISTENING_WAKE_WORD) {
            wakeWordActive = false
            destroyRecognizerOnMain()
            _state.update { it.copy(status = AgentStatus.IDLE, voiceAmplitude = 0f) }
        }
    }

    fun startWakeWordLoop() {
        if (!hasAudioPermission()) {
            _state.update {
                it.copy(
                    status = AgentStatus.ERROR,
                    errorMessage = "Microphone permission required"
                )
            }
            return
        }
        wakeWordActive = true
        isListeningCommand = false
        startRecognizerOnMain(forCommand = false)
    }

    fun stopListening() {
        wakeWordActive = false
        isListeningCommand = false
        awaitingDelayedGreetingFollowUp = false
        wakeChimeJob?.cancel()
        wakeChimeJob = null
        stopSherpaCapture()
        mainHandler.post {
            pendingRestartRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingRestartRunnable = null
            delayedGreetingTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            delayedGreetingTimeoutRunnable = null
            runCatching { speechRecognizer?.stopListening() }
            runCatching { speechRecognizer?.cancel() }
        }
        _state.update { it.copy(status = AgentStatus.IDLE, voiceAmplitude = 0f) }
    }

    fun stopSpeaking() {
        stopVoiceRhythmTicker()
        listenCommandAfterUtteranceId = null
        awaitingDelayedGreetingFollowUp = false
        mainHandler.post { runCatching { tts?.stop() } }
        val next = if (wakeWordActive && _state.value.isBackgroundRunning) {
            AgentStatus.LISTENING_WAKE_WORD
        } else {
            AgentStatus.IDLE
        }
        _state.update { it.copy(status = next, voiceAmplitude = 0f) }
        if (wakeWordActive && _state.value.isBackgroundRunning) {
            scheduleWakeWordRestart(400L)
        }
    }

    fun stopAll() {
        activeQueryJob?.cancel()
        wakeChimeJob?.cancel()
        wakeChimeJob = null
        stopSherpaCapture()
        stopVoiceRhythmTicker()
        listenCommandAfterUtteranceId = null
        wakeWordActive = false
        isListeningCommand = false
        awaitingDelayedGreetingFollowUp = false
        mainHandler.post {
            pendingRestartRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingRestartRunnable = null
            delayedGreetingTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            delayedGreetingTimeoutRunnable = null
            runCatching { tts?.stop() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        _state.update {
            it.copy(
                status = AgentStatus.IDLE,
                voiceAmplitude = 0f,
                isBackgroundRunning = false,
                showBackgroundOverlay = false,
                overlayUserQuery = "",
                overlayResponseText = ""
            )
        }
    }

    fun hideBackgroundOverlayOnly() {
        _state.update { it.copy(showBackgroundOverlay = false) }
    }

    fun dismissBackgroundOverlayAndContinueListening() {
        activeQueryJob?.cancel()
        activeQueryJob = null
        wakeChimeJob?.cancel()
        wakeChimeJob = null
        listenCommandAfterUtteranceId = null
        isListeningCommand = false
        awaitingDelayedGreetingFollowUp = false
        stopVoiceRhythmTicker()
        stopSherpaCapture()
        destroyRecognizerOnMain()
        mainHandler.post { runCatching { tts?.stop() } }

        val keepListening = currentSettings.agentEnabled &&
            currentSettings.agentBackgroundEnabled &&
            _state.value.isBackgroundRunning &&
            hasAudioPermission()
        wakeWordActive = keepListening
        _state.update {
            it.copy(
                status = if (keepListening) AgentStatus.LISTENING_WAKE_WORD else AgentStatus.IDLE,
                voiceAmplitude = 0f,
                showBackgroundOverlay = false,
                overlayUserQuery = "",
                overlayResponseText = ""
            )
        }
        if (keepListening) {
            scheduleWakeWordRestart(350L)
        }
    }

    fun pauseWakeWordForChatMic() {
        if (!wakeWordActive && !isListeningCommand) return
        stopSherpaCapture()
        destroyRecognizerOnMain()
    }

    fun resumeWakeWordIfConfigured() {
        if (currentSettings.agentEnabled &&
            currentSettings.agentBackgroundEnabled &&
            hasAudioPermission() &&
            !isListeningCommand &&
            _state.value.status != AgentStatus.SPEAKING &&
            _state.value.status != AgentStatus.GREETING
        ) {
            wakeWordActive = true
            startRecognizerOnMain(forCommand = false)
        }
    }

    fun onOrbTapped() {
        val currentStatus = _state.value.status
        when (currentStatus) {
            AgentStatus.SPEAKING, AgentStatus.GREETING -> stopSpeaking()
            AgentStatus.LISTENING_COMMAND -> {
                isListeningCommand = false
                awaitingDelayedGreetingFollowUp = false
                wakeChimeJob?.cancel()
                wakeChimeJob = null
                stopSherpaCapture()
                destroyRecognizerOnMain()
                val resumeWake = currentSettings.agentBackgroundEnabled && _state.value.isBackgroundRunning
                wakeWordActive = resumeWake
                _state.update {
                    it.copy(
                        status = if (resumeWake) AgentStatus.LISTENING_WAKE_WORD else AgentStatus.IDLE,
                        voiceAmplitude = 0f
                    )
                }
                if (resumeWake) {
                    scheduleWakeWordRestart(400L)
                }
            }
            AgentStatus.THINKING -> {
                activeQueryJob?.cancel()
                awaitingDelayedGreetingFollowUp = false
                val resumeWake = currentSettings.agentBackgroundEnabled && _state.value.isBackgroundRunning
                _state.update {
                    it.copy(
                        status = if (resumeWake) AgentStatus.LISTENING_WAKE_WORD else AgentStatus.IDLE,
                        voiceAmplitude = 0f
                    )
                }
                if (resumeWake) {
                    scheduleWakeWordRestart(400L)
                }
            }
            else -> Unit
        }
    }

    private fun stopSherpaCapture() {
        sherpaStopSignal.set(true)
        sherpaListenJob?.cancel()
        sherpaListenJob = null
    }

    fun announceModelsRequired() {
        val msg = stringsForLanguage(currentSettings.languageCode).assistantNeedsModelsMessage
        _state.update {
            it.copy(
                lastTranscript = msg,
                errorMessage = null
            )
        }
        speakAssistantReply(msg, forceSpeak = true)
    }

    fun startGreetingAndListen() {
        playWakeChimeAndListen()
    }

    fun playWakeChimeAndListen() {
        if (!hasAudioPermission()) {
            _state.update {
                it.copy(
                    status = AgentStatus.ERROR,
                    errorMessage = "Microphone permission required"
                )
            }
            return
        }
        wakeChimeJob?.cancel()
        stopSherpaCapture()
        destroyRecognizerOnMain()
        awaitingDelayedGreetingFollowUp = true
        hasUserSpokenInCommand = false
        isListeningCommand = true
        _state.update {
            it.copy(
                status = AgentStatus.LISTENING_COMMAND,
                lastTranscript = "",
                errorMessage = null
            )
        }
        wakeChimeJob = scope.launch(Dispatchers.IO) {
            playShortListeningChimeBlocking()
            delay(55L)
            if (isActive && isListeningCommand) {
                startCommandListeningInternal()
            }
        }
    }

    private fun speakDelayedWakeGreetingAndListen() {
        if (!hasAudioPermission()) return
        destroyRecognizerOnMain()
        stopSherpaCapture()
        awaitingDelayedGreetingFollowUp = false
        isListeningCommand = false
        val strings = stringsForLanguage(currentSettings.languageCode)
        val options = strings.agentDelayedGreetings.ifEmpty { listOf(strings.agentGreetingPhrase) }
        val idx = greetingPhraseIndex++
        val greeting = options[idx % options.size]
        val utteranceId = "greet_${UUID.randomUUID()}"
        listenCommandAfterUtteranceId = utteranceId
        _state.update {
            it.copy(
                status = AgentStatus.GREETING,
                lastTranscript = greeting,
                errorMessage = null
            )
        }
        speakInternal(greeting, utteranceId)
    }

    private fun playShortListeningChimeBlocking() {
        val sampleRate = 24_000
        val note1Samples = (sampleRate * 0.075).toInt()
        val gapSamples = (sampleRate * 0.015).toInt()
        val note2Samples = (sampleRate * 0.095).toInt()
        val totalSamples = note1Samples + gapSamples + note2Samples
        val pcm = ShortArray(totalSamples)

        fun fillTone(offset: Int, count: Int, freqHz: Double) {
            val attack = (count * 0.14).toInt().coerceAtLeast(1)
            for (i in 0 until count) {
                val t = i.toDouble() / sampleRate
                val envIn = if (i < attack) i.toDouble() / attack else 1.0
                val envOut = 1.0 - (i.toDouble() / count)
                val envelope = envIn * envOut * envOut
                val sample = sin(2.0 * PI * freqHz * t) * 0.36 * envelope
                pcm[offset + i] = (sample * Short.MAX_VALUE).toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }

        fillTone(0, note1Samples, 784.0)
        fillTone(note1Samples + gapSamples, note2Samples, 1046.5)

        val played = runCatching {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(pcm.size * 2)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            try {
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(195L)
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }.isSuccess

        if (!played) {
            runCatching {
                val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                try {
                    tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 160)
                    Thread.sleep(170L)
                } finally {
                    runCatching { tg.release() }
                }
            }
        }
    }

    fun speakAssistantReply(
        rawText: String,
        forceSpeak: Boolean = false,
        userPrompt: String? = null,
        isTimeResponse: Boolean = false
    ) {
        if (!forceSpeak && !currentSettings.agentEnabled) return
        val cleaned = SpeechTextNormalizer.formatForSpeech(
            rawText = rawText,
            userPrompt = userPrompt,
            languageCode = currentSettings.languageCode,
            isTimeResponse = isTimeResponse
        )
        if (cleaned.isBlank()) return
        listenCommandAfterUtteranceId = null
        speakInternal(cleaned, "reply_${UUID.randomUUID()}")
    }

    private fun speakInternal(text: String, utteranceId: String) {
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        if (!ttsReady) {
            initTts()
            mainHandler.postDelayed({
                if (ttsReady) {
                    applyVoiceProfile(currentSettings)
                    val delayedResult = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
                    if (delayedResult != TextToSpeech.SUCCESS) {
                        onUtteranceFinished(utteranceId)
                    }
                } else {
                    onUtteranceFinished(utteranceId)
                }
            }, 450L)
            return
        }
        mainHandler.post {
            applyVoiceProfile(currentSettings)
            val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            if (result != TextToSpeech.SUCCESS) {
                onUtteranceFinished(utteranceId)
            }
        }
    }

    private fun startCommandListeningInternal() {
        isListeningCommand = true
        startRecognizerOnMain(forCommand = true)
    }

    private fun startRecognizerOnMain(forCommand: Boolean) {
        if (currentSettings.speechRecognitionMode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX) {
            startSherpaRecognizer(forCommand)
            return
        }
        mainHandler.post {
            pendingRestartRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingRestartRunnable = null
            if (!hasAudioPermission()) return@post
            val hasOnDeviceStt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            val hasAnyStt = hasOnDeviceStt || SpeechRecognizer.isRecognitionAvailable(context)
            if (!hasAnyStt) {
                isListeningCommand = false
                _state.update {
                    it.copy(
                        status = AgentStatus.IDLE,
                        isOfflineVoice = false,
                        needsOfflineSttInstallPrompt = true,
                        errorMessage = "Google Speech Recognition unavailable"
                    )
                }
                return@post
            }

            runCatching { speechRecognizer?.destroy() }
            val recognizer = if (hasOnDeviceStt) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            speechRecognizer = recognizer

            val langTag = localeForCode(currentSettings.languageCode).toLanguageTag()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                if (!forCommand) {
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
                }
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.update {
                        it.copy(
                            status = if (forCommand) AgentStatus.LISTENING_COMMAND else AgentStatus.LISTENING_WAKE_WORD,
                            isOfflineVoice = hasOnDeviceStt || it.isOfflineVoice,
                            needsOfflineSttInstallPrompt = false,
                            errorMessage = null
                        )
                    }
                    if (forCommand && awaitingDelayedGreetingFollowUp) {
                        delayedGreetingTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                        val timeoutTask = Runnable {
                            if (isListeningCommand && awaitingDelayedGreetingFollowUp && !hasUserSpokenInCommand) {
                                isListeningCommand = false
                                awaitingDelayedGreetingFollowUp = false
                                destroyRecognizerOnMain()
                                speakDelayedWakeGreetingAndListen()
                            }
                        }
                        delayedGreetingTimeoutRunnable = timeoutTask
                        mainHandler.postDelayed(timeoutTask, 3_000L)
                    }
                }

                override fun onBeginningOfSpeech() {
                    if (forCommand) {
                        hasUserSpokenInCommand = true
                        delayedGreetingTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                        delayedGreetingTimeoutRunnable = null
                    }
                }

                override fun onRmsChanged(rmsdB: Float) {
                    // Android RMS typically spans -2 dB (quiet) to 12 dB (loud)
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    _state.update { it.copy(voiceAmplitude = normalized) }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _state.update { it.copy(voiceAmplitude = 0f) }
                }

                override fun onError(error: Int) {
                    _state.update { it.copy(voiceAmplitude = 0f) }
                    if (forCommand) {
                        delayedGreetingTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                        delayedGreetingTimeoutRunnable = null
                    }
                    if ((error == 12 || error == 13) &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !attemptedOfflineModelDownload
                    ) {
                        attemptedOfflineModelDownload = true
                        runCatching { recognizer.triggerModelDownload(intent) }
                    }
                    val missingGoogleEngine = error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_SERVER ||
                        !SherpaOnnxSpeechEngine.isAndroidAgentSttAvailable(context)
                    if (missingGoogleEngine && forCommand) {
                        isListeningCommand = false
                        awaitingDelayedGreetingFollowUp = false
                        _state.update {
                            it.copy(
                                status = AgentStatus.IDLE,
                                needsOfflineSttInstallPrompt = true,
                                errorMessage = "Google Speech Recognition unavailable"
                            )
                        }
                        return
                    }
                    if (forCommand) {
                        if (awaitingDelayedGreetingFollowUp && !hasUserSpokenInCommand) {
                            isListeningCommand = false
                            awaitingDelayedGreetingFollowUp = false
                            destroyRecognizerOnMain()
                            speakDelayedWakeGreetingAndListen()
                            return
                        }
                        isListeningCommand = false
                        val hideEmptyOverlay = _state.value.overlayUserQuery.isBlank() &&
                            _state.value.overlayResponseText.isBlank()
                        if (wakeWordActive && _state.value.isBackgroundRunning) {
                            _state.update {
                                it.copy(
                                    status = AgentStatus.LISTENING_WAKE_WORD,
                                    showBackgroundOverlay = if (hideEmptyOverlay) false else it.showBackgroundOverlay
                                )
                            }
                            scheduleWakeWordRestart(450L)
                        } else {
                            _state.update {
                                it.copy(
                                    status = AgentStatus.IDLE,
                                    showBackgroundOverlay = if (hideEmptyOverlay) false else it.showBackgroundOverlay
                                )
                            }
                        }
                    } else if (wakeWordActive) {
                        val backoff = when (error) {
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 800L
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                                wakeWordActive = false
                                _state.update {
                                    it.copy(status = AgentStatus.ERROR, errorMessage = "Microphone permission required")
                                }
                                return
                            }
                            else -> 350L
                        }
                        scheduleWakeWordRestart(backoff)
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (forCommand) {
                        delayedGreetingTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                        delayedGreetingTimeoutRunnable = null
                    }
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    handleSpeechResult(text, isPartial = false, forCommand = forCommand)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!forCommand) {
                        val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (text.isNotBlank()) {
                            handleSpeechResult(text, isPartial = true, forCommand = false)
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            runCatching { recognizer.startListening(intent) }.onFailure { err ->
                isListeningCommand = false
                _state.update {
                    it.copy(
                        status = AgentStatus.IDLE,
                        needsOfflineSttInstallPrompt = true,
                        errorMessage = err.message ?: "Speech error"
                    )
                }
            }
        }
    }

    private fun startSherpaRecognizer(forCommand: Boolean) {
        stopSherpaCapture()
        sherpaStopSignal.set(false)
        sherpaListenJob = scope.launch(Dispatchers.IO) {
            val settings = settingsStore.settings.first()
            val model = resolveReadySherpaModel(settings)
            if (model == null) {
                isListeningCommand = false
                _state.update {
                    it.copy(
                        status = AgentStatus.IDLE,
                        needsOfflineSttInstallPrompt = true,
                        errorMessage = "Offline Sherpa-ONNX model not downloaded"
                    )
                }
                return@launch
            }

            if (forCommand) {
                _state.update {
                    it.copy(
                        status = AgentStatus.LISTENING_COMMAND,
                        isOfflineVoice = true,
                        needsOfflineSttInstallPrompt = false,
                        errorMessage = null
                    )
                }
                val noSpeechMs = if (awaitingDelayedGreetingFollowUp) 2_800L else 6_500L
                val text = sherpaOnnxSpeechEngine.captureAndTranscribeOnce(
                    model = model,
                    languageCode = settings.languageCode,
                    stopSignal = sherpaStopSignal,
                    autoStopOnSilence = true,
                    noSpeechTimeoutMs = noSpeechMs,
                    onAmplitude = { amp ->
                        _state.update { it.copy(voiceAmplitude = amp) }
                    }
                ).getOrElse { "" }
                handleSpeechResult(text, isPartial = false, forCommand = true)
            } else {
                _state.update {
                    it.copy(
                        status = AgentStatus.LISTENING_WAKE_WORD,
                        isOfflineVoice = true,
                        needsOfflineSttInstallPrompt = false,
                        errorMessage = null
                    )
                }
                while (isActive && wakeWordActive && !isListeningCommand && !sherpaStopSignal.get()) {
                    val heard = sherpaOnnxSpeechEngine.listenForSpeechBurst(
                        model = model,
                        languageCode = settings.languageCode,
                        stopSignal = sherpaStopSignal,
                        onAmplitude = { amp ->
                            _state.update { it.copy(voiceAmplitude = amp * 0.65f) }
                        }
                    ).getOrElse { "" }
                    if (heard.isNotBlank()) {
                        val wakeWord = normalizeText(currentSettings.agentName).ifBlank { "asistente" }
                        val normalizedHeard = normalizeText(heard)
                        if (containsWakeWord(normalizedHeard, wakeWord)) {
                            handleSpeechResult(heard, isPartial = false, forCommand = false)
                            break
                        }
                    }
                }
            }
        }
    }

    private suspend fun resolveReadySherpaModel(settings: AppSettings): LocalModelEntity? {
        val downloaded = database.modelDao().observeDownloadedModels().first()
            .filter {
                it.isDownloaded &&
                    (it.capability == ModelCapability.VOICE.name || it.capability == ModelCapability.AUDIO.name) &&
                    it.runtimeEngine == "sherpa-onnx" &&
                    sherpaOnnxSpeechEngine.isModelReady(it)
            }
        if (downloaded.isEmpty()) return null
        return downloaded.firstOrNull { it.id == settings.activeOfflineSttModelId } ?: downloaded.first()
    }

    private fun handleSpeechResult(text: String, isPartial: Boolean, forCommand: Boolean) {
        if (forCommand) {
            isListeningCommand = false
            destroyRecognizerOnMain()
            if (text.isBlank()) {
                if (awaitingDelayedGreetingFollowUp) {
                    awaitingDelayedGreetingFollowUp = false
                    speakDelayedWakeGreetingAndListen()
                    return
                }
                val hideEmptyOverlay = _state.value.overlayUserQuery.isBlank() &&
                    _state.value.overlayResponseText.isBlank()
                if (wakeWordActive && _state.value.isBackgroundRunning) {
                    _state.update {
                        it.copy(
                            status = AgentStatus.LISTENING_WAKE_WORD,
                            showBackgroundOverlay = if (hideEmptyOverlay) false else it.showBackgroundOverlay
                        )
                    }
                    scheduleWakeWordRestart(400L)
                } else {
                    _state.update {
                        it.copy(
                            status = AgentStatus.IDLE,
                            showBackgroundOverlay = if (hideEmptyOverlay) false else it.showBackgroundOverlay
                        )
                    }
                }
                return
            }
            awaitingDelayedGreetingFollowUp = false
            _state.update {
                it.copy(
                    lastTranscript = text,
                    overlayUserQuery = text,
                    overlayResponseText = ""
                )
            }
            processAgentPrompt(text)
            return
        }

        // Wake-word mode
        val wakeWord = normalizeText(currentSettings.agentName).ifBlank { "asistente" }
        val normalizedHeard = normalizeText(text)
        if (containsWakeWord(normalizedHeard, wakeWord)) {
            destroyRecognizerOnMain()
            val shouldShowOverlay = !isAppInForeground.value && currentSettings.agentBackgroundEnabled
            val remainder = stripWakeWord(text, currentSettings.agentName).trim()
            if (remainder.length >= 6) {
                awaitingDelayedGreetingFollowUp = false
                _state.update {
                    it.copy(
                        lastTranscript = remainder,
                        showBackgroundOverlay = shouldShowOverlay || it.showBackgroundOverlay,
                        overlayUserQuery = remainder,
                        overlayResponseText = ""
                    )
                }
                processAgentPrompt(remainder)
            } else {
                if (shouldShowOverlay) {
                    _state.update {
                        it.copy(
                            showBackgroundOverlay = true,
                            overlayUserQuery = "",
                            overlayResponseText = ""
                        )
                    }
                }
                playWakeChimeAndListen()
            }
        } else if (!isPartial && wakeWordActive) {
            scheduleWakeWordRestart(300L)
        }
    }

    private fun scheduleWakeWordRestart(delayMs: Long) {
        mainHandler.post {
            pendingRestartRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable {
                if (wakeWordActive && !isListeningCommand &&
                    _state.value.status != AgentStatus.SPEAKING &&
                    _state.value.status != AgentStatus.GREETING &&
                    _state.value.status != AgentStatus.THINKING
                ) {
                    startRecognizerOnMain(forCommand = false)
                }
            }
            pendingRestartRunnable = r
            mainHandler.postDelayed(r, delayMs)
        }
    }

    private fun destroyRecognizerOnMain() {
        mainHandler.post {
            pendingRestartRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingRestartRunnable = null
            delayedGreetingTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            delayedGreetingTimeoutRunnable = null
            runCatching { speechRecognizer?.stopListening() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
    }

    private fun processAgentPrompt(prompt: String) {
        activeQueryJob?.cancel()
        activeQueryJob = scope.launch {
            _state.update {
                it.copy(
                    status = AgentStatus.THINKING,
                    voiceAmplitude = 0f,
                    overlayUserQuery = prompt,
                    overlayResponseText = ""
                )
            }
            var settings = settingsStore.settings.first()
            val detected = CustomInstructionsHelper.detectMemoryUpdates(prompt)
            if (detected.instructions.isNotEmpty() || detected.preferences.isNotEmpty()) {
                settingsStore.update { current ->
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
                settings = settingsStore.settings.first()
            }
            val chatDao = database.chatDao()
            val modelDao = database.modelDao()
            val cloudDao = database.cloudProviderDao()

            var existingSession = activeChatSessionId.value?.let { chatDao.getSessionById(it) }
            if (bancaRemotaPluginExecutor.isServiceRequest(prompt, settings)) {
                existingSession = bancaRemotaPluginExecutor.ensureBancaChatSession(settings)
                activeChatSessionId.value = bancaRemotaPluginExecutor.let {
                    com.example.engine.BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID
                }
            } else if (existingSession?.id == BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID) {
                val lastAssistantMsg = chatDao.getMessagesOnce(BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID)
                    .lastOrNull { it.role == MessageRole.ASSISTANT.name }
                    ?.content
                val isRelated = bancaRemotaPluginExecutor.isPromptRelatedToBanca(prompt, settings, lastAssistantMsg)
                if (!isRelated) {
                    activeChatSessionId.value = null
                    existingSession = null
                }
            } else if (existingSession?.id == EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID) {
                val lastAssistantMsg = chatDao.getMessagesOnce(EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID)
                    .lastOrNull { it.role == MessageRole.ASSISTANT.name }
                    ?.content
                val isRelated = etecsaPluginExecutor.isPromptRelatedToEtecsa(prompt, settings, lastAssistantMsg)
                if (!isRelated) {
                    activeChatSessionId.value = null
                    existingSession = null
                }
            }
            val session = existingSession ?: ChatSessionEntity(
                id = UUID.randomUUID().toString(),
                title = prompt.take(36).ifBlank { settings.agentName },
                mode = ExecutionMode.HYBRID.name,
                modelName = settings.agentName,
                systemPrompt = settings.defaultSystemPrompt
            ).also {
                chatDao.upsertSession(it)
                activeChatSessionId.value = it.id
            }

            val nowMs = System.currentTimeMillis()
            val userMsg = ChatMessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = session.id,
                role = MessageRole.USER.name,
                content = prompt,
                timestamp = nowMs
            )
            chatDao.upsertMessage(userMsg)

            val assistantMsgId = UUID.randomUUID().toString()
            val assistantMsg = ChatMessageEntity(
                id = assistantMsgId,
                sessionId = session.id,
                role = MessageRole.ASSISTANT.name,
                content = "",
                modelLabel = settings.agentName,
                timestamp = nowMs + 1L
            )
            chatDao.upsertMessage(assistantMsg)

            val downloadedLocal = modelDao.observeDownloadedModels().first()
                .filter { it.isDownloaded && it.filePath.isNotBlank() && File(it.filePath).exists() }
            val providers = cloudDao.observeProviders().first()
                .filter { it.isEnabled && it.hasConfiguredParameters() }

            val startMs = System.currentTimeMillis()
            var responseText = ""
            var modelLabel = settings.agentName
            var etecsaExecutedViaVoice = false
            var isTimeDirectReply = false

            suspend fun flushStreamingAssistant(content: String, label: String) {
                _state.update { it.copy(overlayResponseText = content) }
                chatDao.upsertMessage(
                    assistantMsg.copy(
                        content = content,
                        modelLabel = label,
                        latencyMs = System.currentTimeMillis() - startMs
                    )
                )
            }

            try {
                val isDevicePluginReq = devicePluginExecutor.isServiceRequest(prompt, settings)
                val isGooglePluginReq = googleWorkspacePluginExecutor.isServiceRequest(prompt, settings)
                val isEtecsaPluginReq = session.id == EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID ||
                    etecsaPluginExecutor.isServiceRequest(prompt, settings)
                val isBancaPluginReq = session.id == BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID ||
                    bancaRemotaPluginExecutor.isServiceRequest(prompt, settings)
                val isPluginServiceReq = isDevicePluginReq || isGooglePluginReq || isEtecsaPluginReq || isBancaPluginReq

                val pluginBlock = buildList {
                    if (isDevicePluginReq) add(devicePluginExecutor.buildPromptCapabilitiesBlock(settings))
                    if (isGooglePluginReq) add(googleWorkspacePluginExecutor.buildPromptCapabilitiesBlock(settings))
                    if (isEtecsaPluginReq) add(etecsaPluginExecutor.buildPromptCapabilitiesBlock(settings))
                    if (isBancaPluginReq) add(bancaRemotaPluginExecutor.buildPromptCapabilitiesBlock(settings))
                }.filter { it.isNotBlank() }.joinToString("\n\n")
                val liveClockBlock = buildLiveClockContext(settings.languageCode)
                val effectiveLocalSystemPrompt = CustomInstructionsHelper.composeSystemPrompt(
                    baseSystemPrompt = settings.defaultSystemPrompt,
                    settings = settings,
                    sessionTopicSummary = session.topicSummary,
                    pluginCapabilitiesBlock = pluginBlock
                ) + "\n\n$liveClockBlock"

                run {
                    val directDevice = devicePluginExecutor.tryHandleDirectCommand(prompt, settings)
                    val directPlugin = when {
                        directDevice.handled -> directDevice
                        else -> {
                            val directEtecsa = etecsaPluginExecutor.tryHandleDirectCommand(prompt, settings)
                            if (directEtecsa.handled) directEtecsa
                            else {
                                val directBanca = bancaRemotaPluginExecutor.tryHandleDirectCommand(prompt, settings)
                                if (directBanca.handled) directBanca
                                else googleWorkspacePluginExecutor.tryHandleDirectCommand(prompt, settings)
                            }
                        }
                    }
                    if (directPlugin.handled) {
                        if (directPlugin.toolUsed.startsWith("ETECSA")) {
                            etecsaExecutedViaVoice = true
                        }
                        if (directPlugin.toolUsed == "TIME") {
                            isTimeDirectReply = true
                        }
                        directPlugin.mediaAction?.let { action ->
                            devicePluginExecutor.recordMediaAction(assistantMsgId, action)
                        }
                        modelLabel = "${settings.agentName} • ${directPlugin.toolUsed}"
                        responseText = directPlugin.message
                        flushStreamingAssistant(responseText, modelLabel)
                    } else {
                        val history = chatDao.getMessagesOnce(session.id).filter { it.id != assistantMsgId }
                        val (cloudTopicSummary, cloudHistory) = ConversationMemoryHelper.buildCloudHistory(session, history)
                        // Plugins NEVER run on Cloud models — omit pluginBlock from Cloud system prompt
                        val effectiveCloudSystemPrompt = CustomInstructionsHelper.composeSystemPrompt(
                            baseSystemPrompt = settings.defaultSystemPrompt,
                            settings = settings,
                            sessionTopicSummary = cloudTopicSummary,
                            pluginCapabilitiesBlock = ""
                        ) + "\n\n$liveClockBlock"

                        val appStrings = stringsForLanguage(settings.languageCode)
                        val loadedChatModelId = localInferenceEngine.state.value.loadedChatModel?.id
                        val cloudReachable = if (providers.isNotEmpty()) {
                            cloudConnectivityMonitor.probe(providers, force = false)
                        } else {
                            HybridModelRouter.isNetworkConnected(context)
                        }
                        val activeLocalVoiceModel = if (
                            settings.speechRecognitionMode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX ||
                            sherpaOnnxSpeechEngine.isLoaded.value
                        ) {
                            resolveReadySherpaModel(settings)
                        } else {
                            null
                        }
                        val liveDeviceProfile = runCatching {
                            com.example.engine.DeviceAdvisor.inspect(context)
                        }.getOrNull()
                        val decision = HybridModelRouter.route(
                            context = context,
                            prompt = prompt,
                            hasImage = false,
                            hasDocument = false,
                            wantsImageGen = false,
                            downloadedLocalModels = downloadedLocal,
                            cloudProviders = providers,
                            loadedChatModelId = loadedChatModelId,
                            cloudReachable = cloudReachable,
                            pausedProviderIds = cloudProviderHealthTracker.getPausedProviderIds(),
                            deviceProfile = liveDeviceProfile,
                            activeVoiceModel = activeLocalVoiceModel
                        )

                        var executedOnLocalModel = false
                        responseText = when (decision) {
                            is HybridRouteDecision.UseCloud -> {
                                var cloudAnswer = ""
                                var cloudSucceeded = false
                                for ((candidateProvider, candidateModelId) in decision.candidates) {
                                    val chosen = candidateProvider.copy(selectedModel = candidateModelId)
                                    val candidateLabel = "${settings.agentName} • $candidateModelId"
                                    val buf = StringBuilder()
                                    var lastFlush = 0L
                                    try {
                                        cloudInferenceService.streamChat(
                                            provider = chosen,
                                            history = cloudHistory,
                                            systemPrompt = effectiveCloudSystemPrompt,
                                            attachedImageUri = null,
                                            settings = settings
                                        ).collect { delta ->
                                            buf.append(delta)
                                            val t = System.currentTimeMillis()
                                            if (t - lastFlush >= 90L && buf.isNotBlank()) {
                                                flushStreamingAssistant(buf.toString(), candidateLabel)
                                                lastFlush = t
                                            }
                                        }
                                        val candidateResult = buf.toString().trim()
                                        if (candidateResult.isNotBlank()) {
                                            modelLabel = candidateLabel
                                            cloudAnswer = candidateResult
                                            cloudSucceeded = true
                                            cloudProviderHealthTracker.recordSuccess(chosen.id)
                                            cloudConnectivityMonitor.markReachable(chosen.displayName)
                                            break
                                        }
                                    } catch (ce: kotlinx.coroutines.CancellationException) {
                                        throw ce
                                    } catch (ex: Exception) {
                                        val msg = ex.message.orEmpty()
                                        val statusCode = CloudProviderHealthTracker.extractHttpStatus(msg)
                                        cloudProviderHealthTracker.recordFailure(
                                            providerId = chosen.id,
                                            errorMessage = msg,
                                            httpStatus = statusCode
                                        )
                                        val shouldReprobe = CloudProbeLogic.isConnectivityThrowable(ex) ||
                                            CloudProbeLogic.shouldReprobeAfterCloudError(msg, statusCode)
                                        if (shouldReprobe) {
                                            val stillOnline = cloudConnectivityMonitor.probe(providers, force = true)
                                            if (!stillOnline) {
                                                break
                                            }
                                        }
                                    }
                                }

                                if (cloudSucceeded) {
                                    cloudAnswer
                                } else {
                                    val localFallback = decision.fallbackLocalModel
                                    if (localFallback != null) {
                                        executedOnLocalModel = true
                                        modelLabel = "${settings.agentName} • ${localFallback.name}"
                                        try {
                                            val localRes = runLocalChat(
                                                localFallback,
                                                session,
                                                prompt,
                                                history,
                                                effectiveLocalSystemPrompt,
                                                settings
                                            ) { partial ->
                                                flushStreamingAssistant(partial, modelLabel)
                                            }.trim()
                                            if (localRes.isNotBlank()) {
                                                localRes
                                            } else {
                                                executedOnLocalModel = false
                                                modelLabel = settings.agentName
                                                appStrings.cloudUnavailableMessage
                                            }
                                        } catch (ce: kotlinx.coroutines.CancellationException) {
                                            throw ce
                                        } catch (_: Exception) {
                                            executedOnLocalModel = false
                                            modelLabel = settings.agentName
                                            appStrings.cloudUnavailableMessage
                                        }
                                    } else {
                                        modelLabel = settings.agentName
                                        appStrings.cloudUnavailableMessage
                                    }
                                }
                            }
                            is HybridRouteDecision.UseLocal -> {
                                executedOnLocalModel = true
                                modelLabel = "${settings.agentName} • ${decision.model.name}"
                                try {
                                    val localRes = runLocalChat(
                                        decision.model,
                                        session,
                                        prompt,
                                        history,
                                        effectiveLocalSystemPrompt,
                                        settings
                                    ) { partial ->
                                        flushStreamingAssistant(partial, modelLabel)
                                    }.trim()
                                    if (localRes.isNotBlank()) {
                                        localRes
                                    } else {
                                        executedOnLocalModel = false
                                        modelLabel = settings.agentName
                                        appStrings.cloudUnavailableMessage
                                    }
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (localErr: Exception) {
                                    executedOnLocalModel = false
                                    val noCloudConnection = !cloudReachable ||
                                        decision.hasConfiguredCloudButUnreachable ||
                                        providers.isEmpty()
                                    if (noCloudConnection) {
                                        modelLabel = settings.agentName
                                        appStrings.cloudUnavailableMessage
                                    } else {
                                        throw localErr
                                    }
                                }
                            }
                            is HybridRouteDecision.Unavailable -> {
                                modelLabel = settings.agentName
                                when {
                                    isPluginServiceReq -> decision.reason
                                    decision.needsAnyModels -> appStrings.assistantNeedsModelsMessage
                                    decision.cloudConnectionFailed -> appStrings.cloudUnavailableMessage
                                    else -> appStrings.cloudUnavailableMessage
                                }
                            }
                        }
                        if (executedOnLocalModel && isPluginServiceReq) {
                            val (afterDevice, deviceAction) = devicePluginExecutor.executeToolTagsWithActions(responseText, settings)
                            if (deviceAction != null) {
                                devicePluginExecutor.recordMediaAction(assistantMsgId, deviceAction)
                            }
                            responseText = afterDevice
                            val afterEtecsa = etecsaPluginExecutor.executeToolTagsIfPresent(responseText, settings)
                            if (afterEtecsa != responseText) {
                                etecsaExecutedViaVoice = true
                            }
                            responseText = afterEtecsa
                            responseText = bancaRemotaPluginExecutor.executeToolTagsIfPresent(responseText, settings)
                            responseText = googleWorkspacePluginExecutor.executeToolTagsIfPresent(responseText, settings)
                        }
                        responseText = ToolTagSanitizer.strip(responseText)
                        if (responseText.isBlank()) {
                            responseText = appStrings.cloudUnavailableMessage
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                responseText = stringsForLanguage(settings.languageCode).cloudUnavailableMessage
            }

            val finalResponse = responseText.ifBlank {
                stringsForLanguage(settings.languageCode).cloudUnavailableMessage
            }
            chatDao.upsertMessage(
                assistantMsg.copy(
                    content = finalResponse,
                    modelLabel = modelLabel,
                    latencyMs = System.currentTimeMillis() - startMs
                )
            )
            if (etecsaExecutedViaVoice && session.id != EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID) {
                etecsaPluginExecutor.logServiceActionToEtecsaChat(
                    userActionText = prompt,
                    assistantResultText = finalResponse,
                    toolUsed = "ETECSA_VOICE",
                    settings = settings
                )
            }
            val allMsgs = chatDao.getMessagesOnce(session.id)
            val updatedSession = ConversationMemoryHelper.updateSessionWithTopicSummary(
                session = session,
                allMessages = allMsgs,
                modelLabel = modelLabel
            )
            chatDao.upsertSession(updatedSession)
            _state.update {
                it.copy(
                    lastTranscript = finalResponse,
                    overlayResponseText = finalResponse
                )
            }
            speakAssistantReply(
                rawText = finalResponse,
                userPrompt = prompt,
                isTimeResponse = isTimeDirectReply
            )
        }
    }

    private suspend fun runLocalChat(
        model: com.example.data.local.LocalModelEntity,
        session: ChatSessionEntity,
        prompt: String,
        history: List<ChatMessageEntity>,
        effectiveSystemPrompt: String,
        settings: AppSettings,
        onPartialFlush: suspend (String) -> Unit
    ): String {
        val engineState = localInferenceEngine.state.value
        val targetCap = if (model.supportsCapability(ModelCapability.CHAT)) {
            ModelCapability.CHAT
        } else {
            runCatching { ModelCapability.valueOf(model.capability) }.getOrDefault(ModelCapability.CHAT)
        }
        if (targetCap == ModelCapability.CHAT && engineState.loadedChatModel?.id != model.id) {
            localInferenceEngine.loadModel(model, settings, forceCapability = ModelCapability.CHAT).getOrThrow()
        }
        val contextBlock = ConversationMemoryHelper.buildLocalConversationContext(
            session = session,
            previousMessages = history.dropLast(1),
            settings = settings,
            currentUserPrompt = prompt
        )
        suspend fun collectOnce(runSettings: AppSettings): String {
            val buf = StringBuilder()
            var lastFlush = 0L
            localInferenceEngine.streamChat(
                systemPrompt = effectiveSystemPrompt,
                conversationContext = contextBlock,
                userPrompt = prompt,
                settings = runSettings
            ).collect { delta ->
                buf.append(delta)
                val now = System.currentTimeMillis()
                if (now - lastFlush >= 90L) {
                    val sanitized = ToolTagSanitizer.strip(buf.toString())
                    if (sanitized.isNotBlank()) {
                        onPartialFlush(sanitized)
                        lastFlush = now
                    }
                }
            }
            return buf.toString()
        }
        val firstRaw = collectOnce(settings)
        if (firstRaw.isNotBlank() && ToolTagSanitizer.strip(firstRaw).isBlank()) {
            // Retry once with lower temperature if the small model emitted only hallucinated tool tags
            return collectOnce(settings.copy(temperature = settings.temperature.coerceAtMost(0.35f)))
        }
        return firstRaw
    }

    private fun hasAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun localeForCode(code: String): Locale {
        return when (code.lowercase()) {
            "es" -> Locale("es", "ES")
            "fr" -> Locale.FRENCH
            "de" -> Locale.GERMAN
            "pt" -> Locale("pt", "BR")
            "it" -> Locale.ITALIAN
            "zh" -> Locale.SIMPLIFIED_CHINESE
            "ja" -> Locale.JAPANESE
            else -> Locale.US
        }
    }

    private fun normalizeText(input: String): String {
        val decomposed = Normalizer.normalize(input.lowercase(), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun containsWakeWord(normalizedText: String, normalizedWake: String): Boolean {
        if (normalizedText.isBlank() || normalizedWake.isBlank()) return false
        val pattern = Regex("(^|\\s)${Regex.escape(normalizedWake)}($|\\s)")
        if (pattern.containsMatchIn(normalizedText)) return true

        val wakeTokens = normalizedWake.split(' ').filter { it.isNotBlank() }
        val textTokens = normalizedText.split(' ').filter { it.isNotBlank() }
        if (wakeTokens.size == 1 && textTokens.isNotEmpty()) {
            val target = wakeTokens.first()
            val targetPhonetic = phoneticKey(target)
            for (word in textTokens) {
                if (phoneticKey(word) == targetPhonetic) return true
                val maxDist = if (target.length >= 5) 2 else if (target.length >= 4) 1 else 0
                if (maxDist > 0 && levenshteinDistance(word, target) <= maxDist) return true
            }
        }
        return normalizedWake == "asistente" &&
            (normalizedText.contains("asistente") || normalizedText.contains("assistant"))
    }

    private fun phoneticKey(word: String): String {
        return word.lowercase()
            .replace("ph", "f")
            .replace("qu", "k")
            .replace("ce", "se")
            .replace("ci", "si")
            .replace("ge", "je")
            .replace("gi", "ji")
            .replace("z", "s")
            .replace("v", "b")
            .replace("y", "i")
            .replace("h", "")
            .replace("ee", "i")
            .replace("oo", "u")
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            curr.copyInto(prev)
        }
        return prev[b.length]
    }

    private fun stripWakeWord(original: String, wakeName: String): String {
        val escaped = Regex.escape(wakeName.trim())
        val exactRemoved = original.replace(Regex("(?i)\\b$escaped\\b[,:.!?]*"), "").trim()
        if (exactRemoved != original.trim()) return exactRemoved
        val wakeTokens = normalizeText(wakeName).split(' ').filter { it.isNotBlank() }
        if (wakeTokens.size == 1) {
            val target = wakeTokens.first()
            val words = original.trim().split(Regex("\\s+")).toMutableList()
            if (words.isNotEmpty()) {
                val firstNorm = normalizeText(words.first())
                val maxDist = if (target.length >= 5) 2 else if (target.length >= 4) 1 else 0
                if (phoneticKey(firstNorm) == phoneticKey(target) ||
                    (maxDist > 0 && levenshteinDistance(firstNorm, target) <= maxDist)
                ) {
                    words.removeAt(0)
                    return words.joinToString(" ").trimStart(',', '.', ':', ';', '!', '?', ' ')
                }
            }
        }
        return exactRemoved
    }

    private fun buildLiveClockContext(languageCode: String): String {
        val now = java.util.Date()
        val isEs = languageCode.lowercase().startsWith("es")
        val locale = if (isEs) Locale("es", "ES") else Locale.getDefault()
        val timeFmt = java.text.SimpleDateFormat("HH:mm", locale)
        val dateFmt = if (isEs) {
            java.text.SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", locale)
        } else {
            java.text.SimpleDateFormat("EEEE, MMM d, yyyy", locale)
        }
        val zoneId = java.util.TimeZone.getDefault().id
        return "[CURRENT DEVICE DATE & TIME]\n" +
            "Local device clock right now: ${timeFmt.format(now)}, ${dateFmt.format(now)} ($zoneId).\n" +
            "If the user asks for the time without naming another location, use this phone clock value directly. Do NOT claim you lack a clock."
    }
}
