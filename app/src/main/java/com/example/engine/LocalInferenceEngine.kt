package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelCapability
import com.example.data.prefs.AppSettings
import com.llamatik.library.platform.GenStream
import com.llamatik.library.platform.LlamaBridge
import com.llamatik.library.platform.MultimodalBridge
import com.llamatik.library.platform.StableDiffusionBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.UUID

data class LoadedEngineState(
    val loadedChatModel: LocalModelEntity? = null,
    val loadedVisionModel: LocalModelEntity? = null,
    val loadedImageModel: LocalModelEntity? = null,
    val isLoading: Boolean = false,
    val loadingModelName: String = "",
    val lastError: String? = null
)

class LocalInferenceEngine(private val context: Context) {

    private val engineMutex = Mutex()
    private val _state = MutableStateFlow(LoadedEngineState())
    val state: StateFlow<LoadedEngineState> = _state.asStateFlow()

    private val generatedImagesDir: File by lazy {
        File(context.filesDir, "generated_images").apply { mkdirs() }
    }

    suspend fun loadModel(
        model: LocalModelEntity,
        settings: AppSettings,
        forceCapability: ModelCapability? = null,
        tightMemoryMode: Boolean = false
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            engineMutex.withLock {
                runCatching {
                    val file = File(model.filePath)
                    if (!file.exists()) {
                        error("Model file missing at ${model.filePath}")
                    }
                    _state.value = _state.value.copy(
                        isLoading = true,
                        loadingModelName = model.name,
                        lastError = null
                    )

                    val capability = forceCapability ?: runCatching {
                        ModelCapability.valueOf(model.capability)
                    }.getOrDefault(ModelCapability.CHAT)

                    when (capability) {
                        ModelCapability.CHAT -> {
                            val prevChatBytes = _state.value.loadedChatModel?.sizeBytes ?: 0L
                            val profileBefore = runCatching { DeviceAdvisor.inspect(context) }.getOrNull()
                            val modelSizeGb = model.sizeBytes.toFloat() / (1024f * 1024f * 1024f)
                            val hadLoadedImage = _state.value.loadedImageModel != null
                            val releaseOtherModels = tightMemoryMode || hadLoadedImage || (profileBefore != null &&
                                profileBefore.availableRamGb < (modelSizeGb * 1.8f + 0.8f))
                            val reclaimableOtherBytes = if (releaseOtherModels) {
                                (_state.value.loadedVisionModel?.sizeBytes ?: 0L) +
                                    (_state.value.loadedImageModel?.sizeBytes ?: 0L)
                            } else 0L

                            if (!DeviceAdvisor.hasSafeFreeRamToLoad(
                                    model = model,
                                    profile = profileBefore,
                                    currentlyLoadedModelSizeBytes = prevChatBytes + reclaimableOtherBytes,
                                    tightMargin = tightMemoryMode
                                )
                            ) {
                                val availStr = profileBefore?.let { String.format("%.1f GB", it.availableRamGb) } ?: "poca"
                                error("RAM libre insuficiente ($availStr) para cargar ${model.name} sin cerrar la app.")
                            }

                            _state.value = _state.value.copy(loadedChatModel = null)
                            runCatching { LlamaBridge.shutdown() }
                            if (releaseOtherModels) {
                                _state.value = _state.value.copy(
                                    loadedVisionModel = null,
                                    loadedImageModel = null
                                )
                                runCatching { MultimodalBridge.release() }
                                runCatching { StableDiffusionBridge.release() }
                            }
                            if (prevChatBytes > 0L || reclaimableOtherBytes > 0L) {
                                System.gc()
                                delay(180L)
                            }

                            val profileAfter = runCatching { DeviceAdvisor.inspect(context) }.getOrNull()
                            val (safeCtx, safeBatch) = DeviceAdvisor.safeRuntimeParams(
                                desiredContextSize = settings.contextSize,
                                desiredBatchSize = 512,
                                profile = profileAfter,
                                tightMemoryMode = tightMemoryMode
                            )
                            LlamaBridge.updateGenerateParams(
                                temperature = settings.temperature,
                                maxTokens = settings.maxTokens,
                                topP = settings.topP,
                                topK = settings.topK,
                                repeatPenalty = settings.repeatPenalty,
                                contextLength = safeCtx,
                                numThreads = settings.threadCount,
                                batchSize = safeBatch,
                                useMmap = true,
                                flashAttention = !tightMemoryMode && safeCtx >= 2048
                            )
                            val ok = LlamaBridge.initGenerateModel(model.filePath)
                            if (!ok) error("LlamaBridge failed to initialize ${model.name}")
                            _state.value = _state.value.copy(
                                loadedChatModel = model,
                                isLoading = false,
                                loadingModelName = ""
                            )
                        }

                    ModelCapability.VISION -> {
                        val mmproj = model.mmprojPath.takeIf { it.isNotBlank() && File(it).exists() }
                            ?: error("Vision projector (mmproj.gguf) not found for ${model.name}")
                        runCatching { MultimodalBridge.release() }
                        val ok = MultimodalBridge.initModel(
                            modelPath = model.filePath,
                            mmprojPath = mmproj
                        )
                        if (!ok) error("MultimodalBridge failed to initialize ${model.name}")
                        _state.value = _state.value.copy(
                            loadedVisionModel = model,
                            isLoading = false,
                            loadingModelName = ""
                        )
                    }

                    ModelCapability.IMAGE -> {
                        if (file.length() < 10_000_000L) {
                            error("El archivo del modelo de imagen está incompleto o dañado (${file.length()} bytes).")
                        }
                        val hadAnyLoaded = _state.value.loadedChatModel != null ||
                            _state.value.loadedVisionModel != null ||
                            _state.value.loadedImageModel != null
                        _state.value = _state.value.copy(
                            loadedChatModel = null,
                            loadedVisionModel = null,
                            loadedImageModel = null
                        )
                        runCatching { LlamaBridge.shutdown() }
                        runCatching { MultimodalBridge.release() }
                        runCatching { StableDiffusionBridge.release() }
                        if (hadAnyLoaded) {
                            System.gc()
                            delay(240L)
                        }
                        val profileAfter = runCatching { DeviceAdvisor.inspect(context) }.getOrNull()
                        if (!DeviceAdvisor.hasSafeFreeRamForImageModel(model, profileAfter)) {
                            val availStr = profileAfter?.let { String.format("%.1f GB", it.availableRamGb) } ?: "poca"
                            error(
                                "RAM libre insuficiente ($availStr) para cargar ${model.name} sin cerrar la app. " +
                                    "Cierra otras apps o usa Stable Diffusion 1.5 (Q4) / SD-Turbo."
                            )
                        }
                        val safeThreads = DeviceAdvisor.safeImageThreads(settings.threadCount, profileAfter)
                        val ok = StableDiffusionBridge.initModel(
                            modelPath = model.filePath,
                            threads = safeThreads
                        )
                        if (!ok) error("StableDiffusionBridge no pudo inicializar ${model.name}.")
                        _state.value = _state.value.copy(
                            loadedImageModel = model,
                            isLoading = false,
                            loadingModelName = ""
                        )
                    }

                    ModelCapability.AUDIO, ModelCapability.VOICE -> {
                        // Audio/Voice Sherpa-ONNX model registered as ready for speech workflows
                        _state.value = _state.value.copy(
                            isLoading = false,
                            loadingModelName = ""
                        )
                    }
                }
                }.onFailure { err ->
                    _state.value = _state.value.copy(
                        isLoading = false,
                        loadingModelName = "",
                        lastError = err.message
                    )
                }
            }
        }

    fun unloadChatModel() {
        runCatching { LlamaBridge.shutdown() }
        _state.value = _state.value.copy(loadedChatModel = null)
    }

    fun unloadAll() {
        runCatching { LlamaBridge.shutdown() }
        runCatching { MultimodalBridge.release() }
        runCatching { StableDiffusionBridge.release() }
        _state.value = LoadedEngineState()
    }

    suspend fun unloadChatAndMeasureFreeRam(): DeviceHardwareProfile? = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            _state.value = _state.value.copy(loadedChatModel = null)
            runCatching { LlamaBridge.shutdown() }
            System.gc()
            delay(180L)
            runCatching { DeviceAdvisor.inspect(context) }.getOrNull()
        }
    }

    suspend fun unloadAllForDeepEscalation(): DeviceHardwareProfile? = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            _state.value = LoadedEngineState()
            runCatching { LlamaBridge.shutdown() }
            runCatching { MultimodalBridge.release() }
            runCatching { StableDiffusionBridge.release() }
            System.gc()
            delay(240L)
            runCatching { DeviceAdvisor.inspect(context) }.getOrNull()
        }
    }

    fun streamChat(
        systemPrompt: String,
        conversationContext: String,
        userPrompt: String,
        settings: AppSettings,
        tightMemoryMode: Boolean = false
    ): Flow<String> = callbackFlow {
        val loaded = _state.value.loadedChatModel
        if (loaded == null) {
            close(IllegalStateException("No local GGUF model loaded. Load one in Models."))
            return@callbackFlow
        }

        val profile = runCatching { DeviceAdvisor.inspect(context) }.getOrNull()
        val (safeCtx, safeBatch) = DeviceAdvisor.safeRuntimeParams(
            desiredContextSize = settings.contextSize,
            desiredBatchSize = 512,
            profile = profile,
            tightMemoryMode = tightMemoryMode
        )
        LlamaBridge.updateGenerateParams(
            temperature = settings.temperature,
            maxTokens = settings.maxTokens,
            topP = settings.topP,
            topK = settings.topK,
            repeatPenalty = settings.repeatPenalty,
            contextLength = safeCtx,
            numThreads = settings.threadCount,
            batchSize = safeBatch,
            useMmap = true,
            flashAttention = !tightMemoryMode && safeCtx >= 2048
        )

        LlamaBridge.generateStreamWithContext(
            systemPrompt = systemPrompt,
            contextBlock = conversationContext,
            userPrompt = userPrompt,
            callback = object : GenStream {
                override fun onDelta(text: String) {
                    trySend(text)
                }

                override fun onComplete() {
                    close()
                }

                override fun onError(message: String) {
                    close(IllegalStateException(message))
                }
            }
        )

        awaitClose {
            runCatching { LlamaBridge.nativeCancelGenerate() }
        }
    }.flowOn(Dispatchers.IO)

    suspend fun analyzeImageLocally(
        imageUri: Uri,
        prompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val loaded = _state.value.loadedVisionModel
                ?: error("No local Vision (VLM) model loaded. Load SmolVLM in Models.")
            val bytes = context.contentResolver.openInputStream(imageUri)?.use { it.readBytes() }
                ?: error("Cannot read image from URI")
            val output = StringBuilder()
            var streamError: String? = null
            MultimodalBridge.analyzeImageBytesStream(
                imageBytes = bytes,
                prompt = "$prompt (Model: ${loaded.name})",
                callback = object : GenStream {
                    override fun onDelta(text: String) {
                        output.append(text)
                    }

                    override fun onComplete() = Unit

                    override fun onError(message: String) {
                        streamError = message
                    }
                }
            )
            streamError?.let { error(it) }
            output.toString()
        }
    }

    suspend fun generateImageLocally(
        prompt: String,
        negativePrompt: String = "blurry, distorted, low quality, deformed",
        width: Int? = null,
        height: Int? = null,
        steps: Int? = null,
        cfgScale: Float? = null,
        onParamsSelected: ((ImageGenRuntimeParams) -> Unit)? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            runCatching {
                val loaded = _state.value.loadedImageModel
                    ?: error("No hay modelo Stable Diffusion cargado. Descárgalo o selecciónalo en Modelos.")
                val profile = runCatching { DeviceAdvisor.inspect(context) }.getOrNull()
                val recommended = DeviceAdvisor.recommendedImageGenParams(loaded, profile)
                val targetWidth = width ?: recommended.width
                val targetHeight = height ?: recommended.height
                val targetSteps = steps ?: recommended.steps
                val targetCfg = cfgScale ?: recommended.cfgScale
                val effectiveParams = recommended.copy(
                    width = targetWidth,
                    height = targetHeight,
                    steps = targetSteps,
                    cfgScale = targetCfg
                )
                onParamsSelected?.invoke(effectiveParams)

                val cleanPrompt = prompt.trim().ifBlank { "scenic landscape" }
                val rawBytes: ByteArray? = StableDiffusionBridge.txt2img(
                    prompt = cleanPrompt,
                    negativePrompt = negativePrompt,
                    width = targetWidth,
                    height = targetHeight,
                    steps = targetSteps,
                    cfgScale = targetCfg,
                    seed = -1L
                )
                val expectedBytes = targetWidth * targetHeight * 4
                if (rawBytes == null || rawBytes.size < expectedBytes) {
                    val got = rawBytes?.size ?: 0
                    error("Stable Diffusion devolvió una imagen vacía o incompleta ($got/$expectedBytes bytes). Prueba SD 1.5 (Q4) o SD-Turbo.")
                }

                val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rawBytes, 0, expectedBytes))
                    val outFile = File(generatedImagesDir, "sd_${UUID.randomUUID()}.png")
                    FileOutputStream(outFile).use { fos ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }
                    outFile.absolutePath
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    fun cancelActiveGeneration() {
        runCatching { LlamaBridge.nativeCancelGenerate() }
    }
}
