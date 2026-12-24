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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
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

    private val _state = MutableStateFlow(LoadedEngineState())
    val state: StateFlow<LoadedEngineState> = _state.asStateFlow()

    private val generatedImagesDir: File by lazy {
        File(context.filesDir, "generated_images").apply { mkdirs() }
    }

    suspend fun loadModel(
        model: LocalModelEntity,
        settings: AppSettings,
        forceCapability: ModelCapability? = null
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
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
                        LlamaBridge.shutdown()
                        LlamaBridge.updateGenerateParams(
                            temperature = settings.temperature,
                            maxTokens = settings.maxTokens,
                            topP = settings.topP,
                            topK = settings.topK,
                            repeatPenalty = settings.repeatPenalty,
                            contextLength = settings.contextSize,
                            numThreads = settings.threadCount,
                            batchSize = 512,
                            useMmap = true,
                            flashAttention = true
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
                        runCatching { StableDiffusionBridge.release() }
                        val ok = StableDiffusionBridge.initModel(
                            modelPath = model.filePath,
                            threads = settings.threadCount
                        )
                        if (!ok) error("StableDiffusionBridge failed to initialize ${model.name}")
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

    fun streamChat(
        systemPrompt: String,
        conversationContext: String,
        userPrompt: String,
        settings: AppSettings
    ): Flow<String> = callbackFlow {
        val loaded = _state.value.loadedChatModel
        if (loaded == null) {
            close(IllegalStateException("No local GGUF model loaded. Load one in Models."))
            return@callbackFlow
        }

        LlamaBridge.updateGenerateParams(
            temperature = settings.temperature,
            maxTokens = settings.maxTokens,
            topP = settings.topP,
            topK = settings.topK,
            repeatPenalty = settings.repeatPenalty,
            contextLength = settings.contextSize,
            numThreads = settings.threadCount,
            batchSize = 512,
            useMmap = true,
            flashAttention = true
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
        negativePrompt: String = "blurry, distorted, low quality",
        width: Int = 512,
        height: Int = 512,
        steps: Int = 4
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val loaded = _state.value.loadedImageModel
                ?: error("No local Stable Diffusion model loaded. Load SD-Turbo in Models.")
            val rgbaBytes = StableDiffusionBridge.txt2img(
                prompt = prompt,
                negativePrompt = negativePrompt,
                width = width,
                height = height,
                steps = steps
            )
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgbaBytes))
            val outFile = File(generatedImagesDir, "sd_${UUID.randomUUID()}.png")
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            outFile.absolutePath
        }
    }

    fun cancelActiveGeneration() {
        runCatching { LlamaBridge.nativeCancelGenerate() }
    }
}
