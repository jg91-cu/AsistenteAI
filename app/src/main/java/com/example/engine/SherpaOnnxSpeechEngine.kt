package com.example.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.data.local.LocalModelEntity
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

data class SherpaModelFiles(
    val encoderPath: String,
    val decoderPath: String,
    val joinerPath: String?,
    val tokensPath: String,
    val vadPath: String?
) {
    val isStreamingTransducer: Boolean get() = !joinerPath.isNullOrBlank()
}

class SherpaOnnxSpeechEngine(private val context: Context) {

    private val lock = Any()
    private val vadLock = Any()
    private var loadedModelKey: String? = null
    private var offlineRecognizer: OfflineRecognizer? = null
    private var onlineRecognizer: OnlineRecognizer? = null
    private var sileroVad: Vad? = null
    private var isStreamingLoaded: Boolean = false

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    fun resolveModelFiles(modelDirPath: String): SherpaModelFiles? {
        if (modelDirPath.isBlank()) return null
        val root = File(modelDirPath)
        if (!root.exists() || !root.isDirectory) return null
        val files = root.walkTopDown().filter { it.isFile }.toList()

        val tokens = files.firstOrNull {
            it.name.equals("tokens.txt", ignoreCase = true) || it.name.endsWith("tokens.txt", ignoreCase = true)
        } ?: return null
        val encoder = files.firstOrNull {
            "encoder" in it.name.lowercase() && it.name.endsWith(".int8.onnx", ignoreCase = true)
        } ?: files.firstOrNull {
            "encoder" in it.name.lowercase() && it.name.endsWith(".onnx", ignoreCase = true)
        } ?: return null
        val decoder = files.firstOrNull {
            "decoder" in it.name.lowercase() && it.name.endsWith(".int8.onnx", ignoreCase = true)
        } ?: files.firstOrNull {
            "decoder" in it.name.lowercase() && it.name.endsWith(".onnx", ignoreCase = true)
        } ?: return null
        val joiner = files.firstOrNull {
            "joiner" in it.name.lowercase() && it.name.endsWith(".int8.onnx", ignoreCase = true)
        } ?: files.firstOrNull {
            "joiner" in it.name.lowercase() && it.name.endsWith(".onnx", ignoreCase = true)
        }
        val modelsRoot = File(context.filesDir, "models")
        val sharedVad = File(modelsRoot, "silero_vad.onnx")
            .takeIf { it.exists() && it.length() > 100_000L }
        val localVad = files.firstOrNull {
            it.name.equals("silero_vad.onnx", ignoreCase = true) ||
                ("vad" in it.name.lowercase() && it.name.endsWith(".onnx", ignoreCase = true))
        }
        val siblingVad = if (sharedVad == null && localVad == null && modelsRoot.exists()) {
            modelsRoot.walkTopDown().firstOrNull {
                it.isFile && it.name.equals("silero_vad.onnx", ignoreCase = true) && it.length() > 100_000L
            }
        } else null
        val vad = localVad ?: sharedVad ?: siblingVad

        return SherpaModelFiles(
            encoderPath = encoder.absolutePath,
            decoderPath = decoder.absolutePath,
            joinerPath = joiner?.absolutePath,
            tokensPath = tokens.absolutePath,
            vadPath = vad?.absolutePath
        )
    }

    fun isModelReady(model: LocalModelEntity?): Boolean {
        if (model == null || !model.isDownloaded) return false
        return resolveModelFiles(model.filePath) != null
    }

    suspend fun ensureLoaded(model: LocalModelEntity, languageCode: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val files = resolveModelFiles(model.filePath)
                    ?: error("Offline voice files not found in ${model.filePath}")
                val whisperLang = mapWhisperLanguage(languageCode)
                val key = "${model.filePath}|$whisperLang|${files.vadPath.orEmpty()}"

                synchronized(lock) {
                    if (loadedModelKey == key && (offlineRecognizer != null || onlineRecognizer != null)) {
                        return@runCatching
                    }
                    releaseInternal()

                    val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

                    if (files.isStreamingTransducer && files.joinerPath != null) {
                        val config = OnlineRecognizerConfig(
                            modelConfig = OnlineModelConfig(
                                transducer = OnlineTransducerModelConfig(
                                    encoder = files.encoderPath,
                                    decoder = files.decoderPath,
                                    joiner = files.joinerPath
                                ),
                                tokens = files.tokensPath,
                                numThreads = threads,
                                provider = "cpu",
                                debug = false
                            ),
                            endpointConfig = EndpointConfig(
                                rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 2.0f, minUtteranceLength = 0.0f),
                                rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = 1.1f, minUtteranceLength = 0.0f),
                                rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0.0f, minUtteranceLength = 20.0f)
                            ),
                            enableEndpoint = true
                        )
                        onlineRecognizer = OnlineRecognizer(assetManager = null, config = config)
                        isStreamingLoaded = true
                    } else {
                        val config = OfflineRecognizerConfig(
                            modelConfig = OfflineModelConfig(
                                whisper = OfflineWhisperModelConfig(
                                    encoder = files.encoderPath,
                                    decoder = files.decoderPath,
                                    language = whisperLang,
                                    task = "transcribe"
                                ),
                                tokens = files.tokensPath,
                                numThreads = threads,
                                provider = "cpu",
                                debug = false
                            ),
                            decodingMethod = "greedy_search"
                        )
                        offlineRecognizer = OfflineRecognizer(assetManager = null, config = config)
                        isStreamingLoaded = false
                    }

                    if (!files.vadPath.isNullOrBlank()) {
                        val vadConfig = VadModelConfig(
                            sileroVadModelConfig = SileroVadModelConfig(
                                model = files.vadPath,
                                threshold = 0.32f,
                                minSilenceDuration = 0.75f,
                                minSpeechDuration = 0.12f,
                                windowSize = 512,
                                maxSpeechDuration = 18.0f
                            ),
                            sampleRate = 16_000,
                            numThreads = 1,
                            provider = "cpu",
                            debug = false
                        )
                        sileroVad = Vad(assetManager = null, config = vadConfig)
                    }

                    loadedModelKey = key
                    _isLoaded.value = true
                }
            }
        }

    @SuppressLint("MissingPermission")
    suspend fun captureAndTranscribeOnce(
        model: LocalModelEntity,
        languageCode: String,
        stopSignal: AtomicBoolean,
        autoStopOnSilence: Boolean,
        maxDurationMs: Long = 20_000L,
        silenceAfterSpeechMs: Long = 1_350L,
        noSpeechTimeoutMs: Long = 6_500L,
        onAmplitude: (Float) -> Unit = {},
        onPartialText: (String) -> Unit = {},
        onProcessingStarted: () -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            ensureLoaded(model, languageCode).getOrThrow()

            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val recorder = createVoiceAudioRecord(sampleRate, minBuf * 2)
                ?: error("Could not initialize microphone recorder.")

            // 1024 samples = 64ms = 2 x 512 Silero VAD windows
            val shortChunk = ShortArray(1024)
            val capturedChunks = ArrayList<FloatArray>(250)
            val vadSegments = ArrayList<FloatArray>(4)
            var heardSpeech = false
            var lastSpeechMs = System.currentTimeMillis()
            val startMs = lastSpeechMs

            val activeVad = synchronized(lock) { sileroVad }
            if (activeVad != null) {
                synchronized(vadLock) { activeVad.reset() }
            }

            val streamOnline = synchronized(lock) {
                if (isStreamingLoaded) onlineRecognizer?.createStream() else null
            }

            try {
                recorder.startRecording()
                while (currentCoroutineContext().isActive && !stopSignal.get()) {
                    val readCount = recorder.read(shortChunk, 0, shortChunk.size)
                    if (readCount <= 0) continue

                    val floatChunk = FloatArray(readCount)
                    var sumSq = 0.0
                    for (i in 0 until readCount) {
                        val norm = shortChunk[i] / 32768.0f
                        floatChunk[i] = norm
                        sumSq += norm * norm
                    }
                    val rms = sqrt(sumSq / readCount).toFloat()
                    val uiAmp = (rms * 7.5f).coerceIn(0f, 1f)
                    onAmplitude(uiAmp)

                    val now = System.currentTimeMillis()

                    if (streamOnline != null) {
                        if (rms > 0.022f) {
                            heardSpeech = true
                            lastSpeechMs = now
                        }
                        val rec = synchronized(lock) { onlineRecognizer }
                        if (rec != null) {
                            streamOnline.acceptWaveform(floatChunk, sampleRate)
                            while (rec.isReady(streamOnline)) {
                                rec.decode(streamOnline)
                            }
                            val partial = rec.getResult(streamOnline).text.trim()
                            if (partial.isNotBlank()) {
                                onPartialText(partial)
                            }
                            if (autoStopOnSilence && heardSpeech && rec.isEndpoint(streamOnline)) {
                                break
                            }
                        }
                    } else if (activeVad != null) {
                        capturedChunks.add(floatChunk)
                        var finishedSpeechSegment = false
                        synchronized(vadLock) {
                            activeVad.acceptWaveform(floatChunk)
                            if (activeVad.isSpeechDetected()) {
                                heardSpeech = true
                                lastSpeechMs = now
                            }
                            while (!activeVad.empty()) {
                                val seg = activeVad.front().samples
                                if (seg.isNotEmpty()) {
                                    vadSegments.add(seg)
                                }
                                activeVad.pop()
                                finishedSpeechSegment = true
                            }
                        }
                        if (autoStopOnSilence && finishedSpeechSegment) {
                            break
                        }
                    } else {
                        if (rms > 0.015f) {
                            heardSpeech = true
                            lastSpeechMs = now
                        }
                        capturedChunks.add(floatChunk)
                    }

                    if (autoStopOnSilence) {
                        if (activeVad == null && heardSpeech && (now - lastSpeechMs) >= silenceAfterSpeechMs) {
                            break
                        }
                        if (!heardSpeech && (now - startMs) >= noSpeechTimeoutMs) {
                            break
                        }
                    }
                    if ((now - startMs) >= maxDurationMs) {
                        break
                    }
                }
            } finally {
                onAmplitude(0f)
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }

            onProcessingStarted()

            if (streamOnline != null) {
                val rec = synchronized(lock) { onlineRecognizer }
                val finalText = if (rec != null) {
                    val tailSilence = FloatArray(3200)
                    streamOnline.acceptWaveform(tailSilence, sampleRate)
                    while (rec.isReady(streamOnline)) {
                        rec.decode(streamOnline)
                    }
                    rec.getResult(streamOnline).text.trim()
                } else ""
                runCatching { streamOnline.release() }
                finalText
            } else {
                if (activeVad != null) {
                    synchronized(vadLock) {
                        activeVad.flush()
                        while (!activeVad.empty()) {
                            val seg = activeVad.front().samples
                            if (seg.isNotEmpty()) {
                                vadSegments.add(seg)
                            }
                            activeVad.pop()
                        }
                        activeVad.reset()
                    }
                }

                val combined: FloatArray = when {
                    vadSegments.isNotEmpty() -> {
                        val total = vadSegments.sumOf { it.size }
                        if (total < 3_200) return@runCatching ""
                        FloatArray(total).also { out ->
                            var pos = 0
                            for (seg in vadSegments) {
                                seg.copyInto(out, pos)
                                pos += seg.size
                            }
                        }
                    }
                    activeVad == null -> {
                        val totalSamples = capturedChunks.sumOf { it.size }
                        if (totalSamples < 4_800 || (!heardSpeech && totalSamples < 8_000)) {
                            return@runCatching ""
                        }
                        FloatArray(totalSamples).also { out ->
                            var offset = 0
                            for (c in capturedChunks) {
                                c.copyInto(out, offset)
                                offset += c.size
                            }
                        }
                    }
                    else -> {
                        // Manual quick stop before minSpeechDuration completed: fallback to captured audio if speech detected
                        val totalSamples = capturedChunks.sumOf { it.size }
                        if (!heardSpeech || totalSamples < 4_800) {
                            return@runCatching ""
                        }
                        FloatArray(totalSamples).also { out ->
                            var offset = 0
                            for (c in capturedChunks) {
                                c.copyInto(out, offset)
                                offset += c.size
                            }
                        }
                    }
                }

                val prepared = prepareAudioForWhisper(combined)
                val rec = synchronized(lock) { offlineRecognizer }
                    ?: error("Offline recognizer is not initialized.")
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(prepared, sampleRate)
                    rec.decode(stream)
                    cleanWhisperTranscript(rec.getResult(stream).text)
                } finally {
                    runCatching { stream.release() }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun listenForSpeechBurst(
        model: LocalModelEntity,
        languageCode: String,
        stopSignal: AtomicBoolean,
        onAmplitude: (Float) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            ensureLoaded(model, languageCode).getOrThrow()

            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val recorder = createVoiceAudioRecord(sampleRate, minBuf * 2)
                ?: error("Microphone unavailable")

            val shortChunk = ShortArray(1024)
            val preRoll = ArrayDeque<FloatArray>(4)
            val burstChunks = ArrayList<FloatArray>(50)
            val vadSegments = ArrayList<FloatArray>(2)
            var inSpeech = false
            var speechStartMs = 0L
            var lastVoiceMs = 0L

            val activeVad = synchronized(lock) { sileroVad }
            if (activeVad != null) {
                synchronized(vadLock) { activeVad.reset() }
            }

            try {
                recorder.startRecording()
                while (currentCoroutineContext().isActive && !stopSignal.get()) {
                    val readCount = recorder.read(shortChunk, 0, shortChunk.size)
                    if (readCount <= 0) continue

                    val floatChunk = FloatArray(readCount)
                    var sumSq = 0.0
                    for (i in 0 until readCount) {
                        val norm = shortChunk[i] / 32768.0f
                        floatChunk[i] = norm
                        sumSq += norm * norm
                    }
                    val rms = sqrt(sumSq / readCount).toFloat()
                    onAmplitude((rms * 7f).coerceIn(0f, 1f))

                    if (activeVad != null) {
                        var gotSegment = false
                        synchronized(vadLock) {
                            activeVad.acceptWaveform(floatChunk)
                            while (!activeVad.empty()) {
                                val seg = activeVad.front().samples
                                if (seg.isNotEmpty()) {
                                    vadSegments.add(seg)
                                    gotSegment = true
                                }
                                activeVad.pop()
                            }
                        }
                        if (gotSegment) {
                            break
                        }
                    } else {
                        val now = System.currentTimeMillis()
                        if (!inSpeech) {
                            if (preRoll.size >= 3) preRoll.removeFirst()
                            preRoll.addLast(floatChunk)
                            if (rms > 0.03f) {
                                inSpeech = true
                                speechStartMs = now
                                lastVoiceMs = now
                                burstChunks.addAll(preRoll)
                            }
                        } else {
                            burstChunks.add(floatChunk)
                            if (rms > 0.024f) {
                                lastVoiceMs = now
                            }
                            if ((now - lastVoiceMs) >= 750L || (now - speechStartMs) >= 4_200L) {
                                break
                            }
                        }
                    }
                }
            } finally {
                onAmplitude(0f)
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                if (activeVad != null) {
                    synchronized(vadLock) { activeVad.reset() }
                }
            }

            if (stopSignal.get()) return@runCatching ""

            val combined: FloatArray = if (activeVad != null) {
                if (vadSegments.isEmpty()) return@runCatching ""
                val total = vadSegments.sumOf { it.size }
                if (total < 3_200) return@runCatching ""
                FloatArray(total).also { out ->
                    var offset = 0
                    for (s in vadSegments) {
                        s.copyInto(out, offset)
                        offset += s.size
                    }
                }
            } else {
                if (burstChunks.isEmpty()) return@runCatching ""
                val totalSamples = burstChunks.sumOf { it.size }
                if (totalSamples < 4_800) return@runCatching ""
                FloatArray(totalSamples).also { out ->
                    var offset = 0
                    for (c in burstChunks) {
                        c.copyInto(out, offset)
                        offset += c.size
                    }
                }
            }

            if (synchronized(lock) { isStreamingLoaded }) {
                val rec = synchronized(lock) { onlineRecognizer } ?: return@runCatching ""
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(combined, sampleRate)
                    stream.acceptWaveform(FloatArray(3200), sampleRate)
                    while (rec.isReady(stream)) rec.decode(stream)
                    rec.getResult(stream).text.trim()
                } finally {
                    runCatching { stream.release() }
                }
            } else {
                val prepared = prepareAudioForWhisper(combined)
                val rec = synchronized(lock) { offlineRecognizer } ?: return@runCatching ""
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(prepared, sampleRate)
                    rec.decode(stream)
                    cleanWhisperTranscript(rec.getResult(stream).text)
                } finally {
                    runCatching { stream.release() }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createVoiceAudioRecord(sampleRate: Int, bufferSizeBytes: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val rec = runCatching {
                AudioRecord(
                    source,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes
                )
            }.getOrNull() ?: continue
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            runCatching { rec.release() }
        }
        return null
    }

    private fun prepareAudioForWhisper(rawSamples: FloatArray): FloatArray {
        if (rawSamples.isEmpty()) return rawSamples
        var peak = 0f
        for (s in rawSamples) {
            val a = kotlin.math.abs(s)
            if (a > peak) peak = a
        }
        val scaled = if (peak in 0.008f..0.42f) {
            val gain = (0.68f / peak).coerceAtMost(4.5f)
            FloatArray(rawSamples.size) { i -> (rawSamples[i] * gain).coerceIn(-0.98f, 0.98f) }
        } else {
            rawSamples
        }
        // Whisper benefits from short leading/trailing silence so edge plosives (P, F, T, K) are not clipped
        val maxSamples = 29 * 16_000
        val headPad = 4_800 // 300ms
        val tailPad = 8_000 // 500ms
        val availableHead = (maxSamples - scaled.size).coerceAtLeast(0).coerceAtMost(headPad)
        val availableTail = (maxSamples - scaled.size - availableHead).coerceAtLeast(0).coerceAtMost(tailPad)
        if (availableHead == 0 && availableTail == 0) return scaled
        return FloatArray(availableHead + scaled.size + availableTail).also { out ->
            scaled.copyInto(out, availableHead)
        }
    }

    private fun cleanWhisperTranscript(raw: String): String {
        val cleaned = raw
            .replace(Regex("\\[(?:BLANK_AUDIO|SILENCE|MUSIC|MÚSICA|NOISE|INAUDIBLE|APPLAUSE|LAUGHTER)[^\\]]*]", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\((?:music|música|silence|silencio|noise|inaudible)\\)", RegexOption.IGNORE_CASE), " ")
            .replace("♪", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned
    }

    fun release() {
        synchronized(lock) {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        runCatching { offlineRecognizer?.release() }
        runCatching { onlineRecognizer?.release() }
        synchronized(vadLock) {
            runCatching { sileroVad?.release() }
            sileroVad = null
        }
        offlineRecognizer = null
        onlineRecognizer = null
        loadedModelKey = null
        isStreamingLoaded = false
        _isLoaded.value = false
    }

    private fun mapWhisperLanguage(code: String): String {
        return when (code.lowercase()) {
            "es", "en", "fr", "de", "pt", "it", "zh", "ja" -> code.lowercase()
            else -> "en"
        }
    }

    companion object {
        fun isAndroidSpeechAvailable(context: Context): Boolean {
            val hasService = SpeechRecognizer.isRecognitionAvailable(context) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
            if (!hasService) return false
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            return intent.resolveActivity(context.packageManager) != null
        }

        fun isAndroidAgentSttAvailable(context: Context): Boolean {
            return SpeechRecognizer.isRecognitionAvailable(context) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
        }
    }
}
