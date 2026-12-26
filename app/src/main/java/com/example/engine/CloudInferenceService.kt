package com.example.engine

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.example.data.local.ChatMessageEntity
import com.example.data.local.CloudProviderEntity
import com.example.data.local.CloudProviderType
import com.example.data.local.MessageRole
import com.example.data.prefs.AppSettings
import com.example.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CloudInferenceService(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val keyPoolStore: CloudApiKeyPoolStore,
    private val settingsStore: SettingsStore
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    companion object {
        fun alternateMoonshotHost(host: String): String? = when (host.trim().lowercase()) {
            "api.moonshot.ai" -> "api.moonshot.cn"
            "api.moonshot.cn" -> "api.moonshot.ai"
            else -> null
        }

        fun alternateKimiBaseUrl(baseUrl: String): String? {
            val normalized = baseUrl.trim().trimEnd('/')
            val uri = runCatching { java.net.URI(normalized) }.getOrNull() ?: return null
            val targetHost = alternateMoonshotHost(uri.host.orEmpty()) ?: return null
            return java.net.URI(
                uri.scheme,
                uri.userInfo,
                targetHost,
                uri.port,
                uri.rawPath,
                uri.rawQuery,
                uri.rawFragment
            ).toString().trimEnd('/')
        }

        fun swapRequestHost(request: Request, targetHost: String): Request {
            val newUrl = request.url.newBuilder().host(targetHost).build()
            return request.newBuilder().url(newUrl).build()
        }
    }

    private data class ProxyCallResult(
        val response: okhttp3.Response,
        val prefetchedErrorBody: String? = null
    )

    private fun executeWithAutoProxy(originalRequest: Request): ProxyCallResult {
        val targetUrl = originalRequest.url.toString()
        val useProxyInitially = CloudProxyHelper.shouldAutoUseProxy(targetUrl)
        val initialRequest = if (useProxyInitially) {
            CloudProxyHelper.rewriteRequest(originalRequest, proxyEnabled = true)
        } else {
            originalRequest
        }

        val firstResponse = okHttpClient.newCall(initialRequest).execute()
        // Passively keep UTC clock offset synced from any Worker/Cloudflare response header.
        CloudProxyHelper.calibrateClockFromResponse(
            dateHeader = firstResponse.header("Date"),
            serverTimeHeader = firstResponse.header("X-Proxy-Server-Time")
        )

        if (firstResponse.isSuccessful) {
            return ProxyCallResult(firstResponse)
        }

        // Auto-recover from HTTP 401 expired timestamp (e.g. device clock off by 1h in Cuba).
        if (useProxyInitially && firstResponse.code == 401) {
            val errBody = firstResponse.body?.string().orEmpty()
            if (CloudProxyHelper.isExpiredTimestampError(firstResponse.code, errBody)) {
                val calibrated = CloudProxyHelper.calibrateClockFromResponse(
                    dateHeader = firstResponse.header("Date"),
                    serverTimeHeader = firstResponse.header("X-Proxy-Server-Time"),
                    responseBody = errBody
                )
                if (calibrated) {
                    firstResponse.close()
                    val reSigned = CloudProxyHelper.rewriteRequest(originalRequest, proxyEnabled = true)
                    val retryResp = okHttpClient.newCall(reSigned).execute()
                    CloudProxyHelper.calibrateClockFromResponse(
                        dateHeader = retryResp.header("Date"),
                        serverTimeHeader = retryResp.header("X-Proxy-Server-Time")
                    )
                    return ProxyCallResult(retryResp)
                }
            }
            return ProxyCallResult(firstResponse, prefetchedErrorBody = errBody)
        }

        if (useProxyInitially ||
            !CloudProxyHelper.isConfigured() ||
            !CloudProxyHelper.isAllowedHost(targetUrl) ||
            (firstResponse.code != 403 && firstResponse.code != 451)
        ) {
            return ProxyCallResult(firstResponse)
        }

        val errBody = firstResponse.body?.string().orEmpty()
        if (!CloudProxyHelper.isGeoBlockedError(firstResponse.code, errBody)) {
            return ProxyCallResult(firstResponse, prefetchedErrorBody = errBody)
        }

        // Regional block detected on a normally direct provider: remember it and retry via Worker.
        firstResponse.close()
        CloudProxyHelper.markHostGeoBlocked(originalRequest.url.host)
        val proxiedRequest = CloudProxyHelper.rewriteRequest(originalRequest, proxyEnabled = true)
        val proxiedResp = okHttpClient.newCall(proxiedRequest).execute()
        CloudProxyHelper.calibrateClockFromResponse(
            dateHeader = proxiedResp.header("Date"),
            serverTimeHeader = proxiedResp.header("X-Proxy-Server-Time")
        )
        if (proxiedResp.code == 401) {
            val proxyErrBody = proxiedResp.body?.string().orEmpty()
            if (CloudProxyHelper.isExpiredTimestampError(401, proxyErrBody) &&
                CloudProxyHelper.calibrateClockFromResponse(
                    dateHeader = proxiedResp.header("Date"),
                    serverTimeHeader = proxiedResp.header("X-Proxy-Server-Time"),
                    responseBody = proxyErrBody
                )
            ) {
                proxiedResp.close()
                val reSigned = CloudProxyHelper.rewriteRequest(originalRequest, proxyEnabled = true)
                return ProxyCallResult(okHttpClient.newCall(reSigned).execute())
            }
            return ProxyCallResult(proxiedResp, prefetchedErrorBody = proxyErrBody)
        }
        return ProxyCallResult(proxiedResp)
    }

    private fun executeWithKimiHostFallback(
        type: CloudProviderType,
        request: Request
    ): Pair<ProxyCallResult, String?> {
        val firstResult = executeWithAutoProxy(request)
        if (type != CloudProviderType.KIMI || firstResult.response.code != 401) {
            return firstResult to null
        }
        val errBody = firstResult.prefetchedErrorBody
            ?: runCatching { firstResult.response.body?.string().orEmpty() }.getOrDefault("")
        if (CloudProxyHelper.isExpiredTimestampError(401, errBody)) {
            return ProxyCallResult(firstResult.response, prefetchedErrorBody = errBody) to null
        }
        val altHost = alternateMoonshotHost(request.url.host)
            ?: return ProxyCallResult(firstResult.response, prefetchedErrorBody = errBody) to null
        val altResult = executeWithAutoProxy(swapRequestHost(request, altHost))
        if (altResult.response.isSuccessful) {
            firstResult.response.close()
            return altResult to altHost
        }
        val altErrBody = altResult.prefetchedErrorBody
            ?: runCatching { altResult.response.body?.string().orEmpty() }.getOrDefault("")
        return if (altResult.response.code == 401) {
            altResult.response.close()
            ProxyCallResult(firstResult.response, prefetchedErrorBody = errBody) to null
        } else {
            firstResult.response.close()
            ProxyCallResult(altResult.response, prefetchedErrorBody = altErrBody) to altHost
        }
    }

    suspend fun testConnection(provider: CloudProviderEntity): Result<String> =
        testSingleKey(provider, null).map { it.message }

    suspend fun testSingleKey(
        provider: CloudProviderEntity,
        apiKeyOverride: String? = null
    ): Result<CloudConnectionTestResult> = withContext(Dispatchers.IO) {
        runCatching {
            val start = System.currentTimeMillis()
            val type = runCatching { CloudProviderType.valueOf(provider.type) }
                .getOrDefault(CloudProviderType.CUSTOM)
            val cleanBase = provider.baseUrl.trimEnd('/')
            val effectiveKey = (apiKeyOverride ?: provider.apiKey).trim()

            val requestBuilder = Request.Builder()
            when (type) {
                CloudProviderType.GEMINI -> {
                    if (effectiveKey.isBlank()) error("API key is required for Gemini.")
                    requestBuilder.url("$cleanBase/models?key=$effectiveKey")
                }
                CloudProviderType.ANTHROPIC -> {
                    if (effectiveKey.isBlank()) error("API key is required for Anthropic.")
                    requestBuilder.url("$cleanBase/models")
                        .addHeader("x-api-key", effectiveKey)
                        .addHeader("anthropic-version", "2023-06-01")
                }
                else -> {
                    requestBuilder.url("$cleanBase/models")
                    if (effectiveKey.isNotBlank()) {
                        requestBuilder.addHeader("Authorization", "Bearer $effectiveKey")
                    }
                }
            }

            val (callResult, resolvedKimiHost) = executeWithKimiHostFallback(type, requestBuilder.get().build())
            callResult.response.use { resp ->
                val elapsed = System.currentTimeMillis() - start
                val rawBody = callResult.prefetchedErrorBody ?: resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errSnippet = rawBody.take(220)
                    error("HTTP ${resp.code}: ${errSnippet.ifBlank { resp.message }}")
                }
                val discovered = parseModelsList(type, rawBody)
                val rankedBest = if (discovered.isNotEmpty()) {
                    CloudKeyRotationHelper.rankModelsForProvider(type, discovered, needsVision = false).firstOrNull()
                } else null
                val modelShown = if (keyPoolStore.getConfig(provider.id).autoSelectModel && !rankedBest.isNullOrBlank()) {
                    rankedBest
                } else {
                    provider.selectedModel
                }
                val resolvedBaseUrl = if (resolvedKimiHost != null) {
                    alternateKimiBaseUrl(cleanBase)
                } else null
                val suffix = if (discovered.isNotEmpty()) " (${discovered.size} modelos)" else ""
                CloudConnectionTestResult(
                    message = "Connected (${elapsed} ms) • $modelShown$suffix",
                    elapsedMs = elapsed,
                    discoveredModels = discovered,
                    resolvedBaseUrl = resolvedBaseUrl
                )
            }
        }
    }

    private fun parseModelsList(type: CloudProviderType, body: String): List<String> {
        if (body.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        return when (type) {
            CloudProviderType.GEMINI -> {
                val modelsArr = root["models"]?.jsonArray ?: return emptyList()
                modelsArr.mapNotNull { el ->
                    val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/")?.trim()
                        ?: return@mapNotNull null
                    val methods = obj["supportedGenerationMethods"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    if (methods != null && methods.none { it == "generateContent" || it == "streamGenerateContent" }) {
                        return@mapNotNull null
                    }
                    name.takeIf { it.isNotEmpty() }
                }.distinct()
            }
            else -> {
                val dataArr = root["data"]?.jsonArray ?: return emptyList()
                dataArr.mapNotNull { el ->
                    val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
                    obj["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                }.distinct()
            }
        }
    }

    fun streamChat(
        provider: CloudProviderEntity,
        history: List<ChatMessageEntity>,
        systemPrompt: String,
        attachedImageUri: Uri?,
        settings: AppSettings
    ): Flow<String> = flow {
        val type = runCatching { CloudProviderType.valueOf(provider.type) }
            .getOrDefault(CloudProviderType.CUSTOM)
        val requiresApiKey = type !in setOf(
            CloudProviderType.OLLAMA,
            CloudProviderType.LM_STUDIO,
            CloudProviderType.CUSTOM
        )

        val now = System.currentTimeMillis()
        keyPoolStore.clearExpiredCooldowns(now)
        val poolConfig = keyPoolStore.getConfig(provider.id)

        val candidateKeys = buildList {
            addAll(CloudKeyRotationHelper.buildOrderedKeys(provider.apiKey, poolConfig, now))
            if (isEmpty() && !requiresApiKey && !CloudKeyRotationHelper.hasAnyConfiguredKey(provider.apiKey, poolConfig)) {
                add(
                    ResolvedApiKey(
                        id = CloudKeyRotationHelper.PRIMARY_KEY_ID,
                        apiKey = "",
                        label = "Local",
                        isPrimary = true
                    )
                )
            }
        }

        if (candidateKeys.isEmpty()) {
            val resetMs = CloudKeyRotationHelper.earliestResetTimeMs(poolConfig, now)
            if (resetMs != null) {
                val fmt = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(resetMs))
                error("Todas las API keys de ${provider.displayName} alcanzaron su límite diario. Se reactivarán mañana ($fmt) o puedes reactivarlas en Configuración.")
            } else {
                error("API key is required for ${provider.displayName}.")
            }
        }

        val imageBase64 = attachedImageUri?.let { encodeImageToBase64(it) }
        val knownModels = (
            provider.availableModelsCsv.split(',') + listOf(provider.selectedModel)
            ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        val candidateModels = if (poolConfig.autoSelectModel) {
            CloudKeyRotationHelper.rankModelsForProvider(
                type = type,
                candidates = knownModels,
                needsVision = imageBase64 != null
            ).ifEmpty { listOf(provider.selectedModel) }
        } else {
            listOf(provider.selectedModel)
        }

        var lastError: Throwable? = null
        for (resolvedKey in candidateKeys) {
            var rotatedToNextKey = false
            for ((modelIdx, modelId) in candidateModels.withIndex()) {
                val request = when (type) {
                    CloudProviderType.ANTHROPIC -> buildAnthropicRequest(
                        provider, resolvedKey.apiKey, modelId, history, systemPrompt, imageBase64, settings
                    )
                    CloudProviderType.GEMINI -> buildGeminiRequest(
                        provider, resolvedKey.apiKey, modelId, history, systemPrompt, imageBase64, settings
                    )
                    else -> buildOpenAiCompatibleRequest(
                        provider, resolvedKey.apiKey, modelId, history, systemPrompt, imageBase64, settings
                    )
                }

                var emittedAny = false
                var shouldContinueModel = false
                var shouldBreakToNextKey = false

                val (callResult, _) = executeWithKimiHostFallback(type, request)
                callResult.response.use { response ->
                    if (!response.isSuccessful) {
                        val err = (callResult.prefetchedErrorBody ?: response.body?.string().orEmpty())
                            .take(350)
                            .ifBlank { response.message }
                        val ex = IllegalStateException("API Error (${response.code}): $err")
                        lastError = ex

                        if (resolvedKey.apiKey.isNotBlank() &&
                            CloudKeyRotationHelper.isQuotaExhaustedError(response.code, err)
                        ) {
                            keyPoolStore.markKeyExhausted(
                                providerId = provider.id,
                                keyValue = resolvedKey.apiKey,
                                primaryKey = provider.apiKey,
                                untilMs = CloudKeyRotationHelper.nextLocalMidnightMs()
                            )
                            shouldBreakToNextKey = true
                        } else if (poolConfig.autoSelectModel &&
                            modelIdx < candidateModels.lastIndex &&
                            CloudKeyRotationHelper.isModelUnavailableError(response.code, err)
                        ) {
                            shouldContinueModel = true
                        } else {
                            throw ex
                        }
                    } else {
                        val source = response.body?.source() ?: error("Empty streaming body")
                        while (currentCoroutineContext().isActive && !source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (line.isBlank() || !line.startsWith("data:")) continue
                            val payload = line.removePrefix("data:").trim()
                            if (payload == "[DONE]") break

                            val chunkText = extractDelta(type, payload)
                            if (!chunkText.isNullOrEmpty()) {
                                emittedAny = true
                                emit(chunkText)
                            }
                        }
                    }
                }

                if (shouldBreakToNextKey) {
                    rotatedToNextKey = true
                    break
                }
                if (shouldContinueModel) {
                    continue
                }
                if (emittedAny || lastError == null) {
                    return@flow
                }
            }
            if (!rotatedToNextKey && lastError != null) {
                throw lastError
            }
        }

        throw (lastError ?: IllegalStateException(
            "Todas las API keys de ${provider.displayName} alcanzaron su límite diario hasta mañana."
        ))
    }.flowOn(Dispatchers.IO)

    private fun buildOpenAiCompatibleRequest(
        provider: CloudProviderEntity,
        apiKey: String,
        modelId: String,
        history: List<ChatMessageEntity>,
        systemPrompt: String,
        imageBase64: Pair<String, String>?,
        settings: AppSettings
    ): Request {
        val cleanBase = provider.baseUrl.trimEnd('/')
        val messagesArray = buildJsonArray {
            if (systemPrompt.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
            }
            history.forEachIndexed { idx, msg ->
                val role = if (msg.role == MessageRole.USER.name) "user" else "assistant"
                val isLastUser = idx == history.lastIndex && role == "user" && imageBase64 != null
                if (isLastUser && imageBase64 != null) {
                    add(buildJsonObject {
                        put("role", role)
                        put("content", buildJsonArray {
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", msg.content)
                            })
                            add(buildJsonObject {
                                put("type", "image_url")
                                put("image_url", buildJsonObject {
                                    put("url", "data:${imageBase64.first};base64,${imageBase64.second}")
                                })
                            })
                        })
                    })
                } else {
                    add(buildJsonObject {
                        put("role", role)
                        put("content", msg.content)
                    })
                }
            }
        }

        val bodyJson = buildJsonObject {
            put("model", modelId)
            put("messages", messagesArray)
            put("stream", true)
            put("temperature", settings.temperature.toDouble())
            put("top_p", settings.topP.toDouble())
            put("max_tokens", settings.maxTokens)
        }.toString()

        val builder = Request.Builder()
            .url("$cleanBase/chat/completions")
            .post(bodyJson.toRequestBody(jsonMediaType))
        if (apiKey.isNotBlank()) {
            builder.addHeader("Authorization", "Bearer $apiKey")
        }
        return builder.build()
    }

    private fun buildAnthropicRequest(
        provider: CloudProviderEntity,
        apiKey: String,
        modelId: String,
        history: List<ChatMessageEntity>,
        systemPrompt: String,
        imageBase64: Pair<String, String>?,
        settings: AppSettings
    ): Request {
        val cleanBase = provider.baseUrl.trimEnd('/')
        val messagesArray = buildJsonArray {
            history.forEachIndexed { idx, msg ->
                val role = if (msg.role == MessageRole.USER.name) "user" else "assistant"
                val isLastUser = idx == history.lastIndex && role == "user" && imageBase64 != null
                if (isLastUser && imageBase64 != null) {
                    add(buildJsonObject {
                        put("role", role)
                        put("content", buildJsonArray {
                            add(buildJsonObject {
                                put("type", "image")
                                put("source", buildJsonObject {
                                    put("type", "base64")
                                    put("media_type", imageBase64.first)
                                    put("data", imageBase64.second)
                                })
                            })
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", msg.content)
                            })
                        })
                    })
                } else {
                    add(buildJsonObject {
                        put("role", role)
                        put("content", msg.content)
                    })
                }
            }
        }

        val bodyJson = buildJsonObject {
            put("model", modelId)
            if (systemPrompt.isNotBlank()) put("system", systemPrompt)
            put("messages", messagesArray)
            put("max_tokens", settings.maxTokens)
            put("temperature", settings.temperature.toDouble())
            put("stream", true)
        }.toString()

        return Request.Builder()
            .url("$cleanBase/messages")
            .addHeader("x-api-key", apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()
    }

    private fun buildGeminiRequest(
        provider: CloudProviderEntity,
        apiKey: String,
        modelId: String,
        history: List<ChatMessageEntity>,
        systemPrompt: String,
        imageBase64: Pair<String, String>?,
        settings: AppSettings
    ): Request {
        val cleanBase = provider.baseUrl.trimEnd('/')
        val contentsArray = buildJsonArray {
            history.forEachIndexed { idx, msg ->
                val role = if (msg.role == MessageRole.USER.name) "user" else "model"
                val isLastUser = idx == history.lastIndex && role == "user" && imageBase64 != null
                add(buildJsonObject {
                    put("role", role)
                    put("parts", buildJsonArray {
                        if (isLastUser && imageBase64 != null) {
                            add(buildJsonObject {
                                put("inlineData", buildJsonObject {
                                    put("mimeType", imageBase64.first)
                                    put("data", imageBase64.second)
                                })
                            })
                        }
                        add(buildJsonObject {
                            put("text", msg.content)
                        })
                    })
                })
            }
        }

        val bodyJson = buildJsonObject {
            if (systemPrompt.isNotBlank()) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", systemPrompt) })
                    })
                })
            }
            put("contents", contentsArray)
            put("generationConfig", buildJsonObject {
                put("temperature", settings.temperature.toDouble())
                put("topP", settings.topP.toDouble())
                put("topK", settings.topK)
                put("maxOutputTokens", settings.maxTokens)
            })
        }.toString()

        return Request.Builder()
            .url("$cleanBase/models/$modelId:streamGenerateContent?alt=sse&key=$apiKey")
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()
    }

    private fun extractDelta(type: CloudProviderType, payload: String): String? {
        val root = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        return when (type) {
            CloudProviderType.ANTHROPIC -> {
                val eventType = root["type"]?.jsonPrimitive?.contentOrNull
                if (eventType == "content_block_delta") {
                    root["delta"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                } else null
            }
            CloudProviderType.GEMINI -> {
                val candidates = root["candidates"]?.jsonArray ?: return null
                val first = candidates.firstOrNull()?.jsonObject ?: return null
                val parts = first["content"]?.jsonObject?.get("parts")?.jsonArray ?: return null
                parts.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }.joinToString("")
            }
            else -> {
                val choices = root["choices"]?.jsonArray ?: return null
                val first = choices.firstOrNull()?.jsonObject ?: return null
                first["delta"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                    ?: first["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
            }
        }
    }

    private fun encodeImageToBase64(uri: Uri): Pair<String, String>? {
        return runCatching {
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            mime to Base64.encodeToString(bytes, Base64.NO_WRAP)
        }.getOrNull()
    }

    /**
     * Generates an image via a compatible Cloud AI provider (OpenAI or Google Gemini)
     * and saves it inside `filesDir/generated_images`. Returns `(localFilePath, modelUsed)`.
     */
    suspend fun generateImage(
        provider: CloudProviderEntity,
        prompt: String
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val type = runCatching { CloudProviderType.valueOf(provider.type) }
                .getOrDefault(CloudProviderType.CUSTOM)
            if (type != CloudProviderType.OPENAI && type != CloudProviderType.GEMINI) {
                error("${provider.displayName} no soporta generación de imágenes en la nube.")
            }

            val now = System.currentTimeMillis()
            keyPoolStore.clearExpiredCooldowns(now)
            val poolConfig = keyPoolStore.getConfig(provider.id)
            val candidateKeys = CloudKeyRotationHelper.buildOrderedKeys(provider.apiKey, poolConfig, now)
            if (candidateKeys.isEmpty()) {
                if (CloudKeyRotationHelper.hasAnyConfiguredKey(provider.apiKey, poolConfig)) {
                    error("La API key de ${provider.displayName} alcanzó temporalmente su límite gratuito o cuota diaria.")
                }
                error("No hay una API key configurada para ${provider.displayName}.")
            }

            val knownModels = (provider.availableModelsCsv.split(',') + listOf(provider.selectedModel))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

            var lastError: Throwable? = null
            for (resolvedKey in candidateKeys) {
                val res = when (type) {
                    CloudProviderType.OPENAI -> generateOpenAiImage(provider, resolvedKey.apiKey, prompt, knownModels)
                    CloudProviderType.GEMINI -> generateGeminiImage(provider, resolvedKey.apiKey, prompt, knownModels)
                    else -> Result.failure(IllegalStateException("Proveedor no compatible para imágenes."))
                }
                if (res.isSuccess) return@runCatching res.getOrThrow()
                val err = res.exceptionOrNull()!!
                lastError = err
                val statusCode = CloudProviderHealthTracker.extractHttpStatus(err.message.orEmpty()) ?: 0
                if (CloudKeyRotationHelper.isQuotaExhaustedError(statusCode, err.message.orEmpty())) {
                    keyPoolStore.markKeyExhausted(
                        providerId = provider.id,
                        keyValue = resolvedKey.apiKey,
                        primaryKey = provider.apiKey,
                        untilMs = CloudKeyRotationHelper.nextLocalMidnightMs()
                    )
                    continue
                }
                throw err
            }
            throw (lastError ?: IllegalStateException("No se pudo generar la imagen en ${provider.displayName}."))
        }
    }

    private fun generateOpenAiImage(
        provider: CloudProviderEntity,
        apiKey: String,
        prompt: String,
        knownModels: List<String>
    ): Result<Pair<String, String>> = runCatching {
        val cleanBase = provider.baseUrl.trimEnd('/')
        val discoveredImageModels = knownModels.filter { m ->
            val l = m.lowercase()
            "gpt-image" in l || "dall-e" in l
        }
        val candidateModels = (discoveredImageModels + listOf("gpt-image-1", "dall-e-3")).distinct()
        var lastError: Throwable? = null

        for (modelId in candidateModels) {
            val isDallE = modelId.lowercase().startsWith("dall-e")
            val bodyJson = buildJsonObject {
                put("model", modelId)
                put("prompt", prompt)
                put("n", 1)
                put("size", "1024x1024")
                if (isDallE) {
                    put("response_format", "b64_json")
                }
            }.toString()
            val req = Request.Builder()
                .url("$cleanBase/images/generations")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            val callResult = executeWithAutoProxy(req)
            val outcome = callResult.response.use { resp ->
                val raw = callResult.prefetchedErrorBody ?: resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Result.failure<Pair<String, String>>(
                        IllegalStateException("HTTP ${resp.code}: ${raw.take(260).ifBlank { resp.message }}")
                    )
                } else {
                    val dataArr = runCatching { json.parseToJsonElement(raw).jsonObject["data"]?.jsonArray }
                        .getOrNull()
                    val firstObj = dataArr?.firstOrNull()?.jsonObject
                    val b64 = firstObj?.get("b64_json")?.jsonPrimitive?.contentOrNull
                    val imgUrl = firstObj?.get("url")?.jsonPrimitive?.contentOrNull
                    val bytes = when {
                        !b64.isNullOrBlank() -> Base64.decode(b64, Base64.DEFAULT)
                        !imgUrl.isNullOrBlank() -> downloadImageBytes(imgUrl)
                        else -> null
                    }
                    if (bytes == null || bytes.isEmpty()) {
                        Result.failure(IllegalStateException("La respuesta de ${provider.displayName} no incluyó ninguna imagen."))
                    } else {
                        Result.success(saveCloudImageBytes(bytes, "png") to modelId)
                    }
                }
            }
            if (outcome.isSuccess) return@runCatching outcome.getOrThrow()
            val err = outcome.exceptionOrNull()!!
            lastError = err
            val msg = err.message.orEmpty()
            val code = CloudProviderHealthTracker.extractHttpStatus(msg) ?: 0
            if (code !in listOf(400, 403, 404) && !CloudKeyRotationHelper.isModelUnavailableError(code, msg)) {
                throw err
            }
        }
        throw (lastError ?: IllegalStateException("Ningún modelo de imagen de OpenAI respondió."))
    }

    private fun generateGeminiImage(
        provider: CloudProviderEntity,
        apiKey: String,
        prompt: String,
        knownModels: List<String>
    ): Result<Pair<String, String>> = runCatching {
        val cleanBase = provider.baseUrl.trimEnd('/').removeSuffix("/openai").trimEnd('/')
        val discoveredImageModels = knownModels.filter { m ->
            val l = m.lowercase()
            "image" in l && "imagen" !in l
        }
        val candidateModels = (
            discoveredImageModels + listOf(
                "gemini-2.5-flash-image",
                "gemini-2.5-flash-image-preview",
                "gemini-2.0-flash-preview-image-generation",
                "gemini-2.0-flash-exp-image-generation"
            )
            ).distinct()
        var lastError: Throwable? = null

        for (modelId in candidateModels) {
            val bodyJson = buildJsonObject {
                put("contents", buildJsonArray {
                    add(buildJsonObject {
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", prompt) })
                        })
                    })
                })
                put("generationConfig", buildJsonObject {
                    put("responseModalities", buildJsonArray {
                        add(kotlinx.serialization.json.JsonPrimitive("TEXT"))
                        add(kotlinx.serialization.json.JsonPrimitive("IMAGE"))
                    })
                })
            }.toString()
            val req = Request.Builder()
                .url("$cleanBase/models/$modelId:generateContent?key=$apiKey")
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            val callResult = executeWithAutoProxy(req)
            val outcome = callResult.response.use { resp ->
                val raw = callResult.prefetchedErrorBody ?: resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Result.failure<Pair<String, String>>(
                        IllegalStateException("HTTP ${resp.code}: ${raw.take(260).ifBlank { resp.message }}")
                    )
                } else {
                    val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    val parts = root?.get("candidates")?.jsonArray?.firstOrNull()
                        ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
                    var imgData: String? = null
                    var imgMime = "image/png"
                    if (parts != null) {
                        for (partEl in parts) {
                            val inline = runCatching { partEl.jsonObject["inlineData"]?.jsonObject }.getOrNull()
                                ?: runCatching { partEl.jsonObject["inline_data"]?.jsonObject }.getOrNull()
                            val data = inline?.get("data")?.jsonPrimitive?.contentOrNull
                            if (!data.isNullOrBlank()) {
                                imgData = data
                                imgMime = inline["mimeType"]?.jsonPrimitive?.contentOrNull
                                    ?: inline["mime_type"]?.jsonPrimitive?.contentOrNull
                                    ?: "image/png"
                                break
                            }
                        }
                    }
                    if (imgData.isNullOrBlank()) {
                        Result.failure(IllegalStateException("Gemini no devolvió imagen para este prompt."))
                    } else {
                        val ext = when {
                            "jpeg" in imgMime || "jpg" in imgMime -> "jpg"
                            "webp" in imgMime -> "webp"
                            else -> "png"
                        }
                        val bytes = Base64.decode(imgData, Base64.DEFAULT)
                        Result.success(saveCloudImageBytes(bytes, ext) to modelId)
                    }
                }
            }
            if (outcome.isSuccess) return@runCatching outcome.getOrThrow()
            val err = outcome.exceptionOrNull()!!
            lastError = err
            val msg = err.message.orEmpty()
            val code = CloudProviderHealthTracker.extractHttpStatus(msg) ?: 0
            if (code !in listOf(400, 403, 404) && !CloudKeyRotationHelper.isModelUnavailableError(code, msg)) {
                throw err
            }
        }
        throw (lastError ?: IllegalStateException("Ningún modelo de imagen de Google Gemini respondió."))
    }

    /**
     * Generates an image using genuinely free cloud endpoints without requiring a paid API key:
     * 1. Cloudflare Workers AI (`POST /image` on the configured Worker, free 10k neurons/day, optional `AI` binding).
     * 2. Pollinations.ai (`https://image.pollinations.ai/prompt/...`, free, no API key required).
     */
    suspend fun generateFreeImage(
        prompt: String
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPrompt = prompt.trim().take(1200)
            if (cleanPrompt.isEmpty()) {
                error("Describe la imagen que quieres generar.")
            }

            // 1) Try Cloudflare Workers AI if the shared Worker is configured.
            if (CloudProxyHelper.isConfigured()) {
                val workerResult = generateWorkersAiImage(cleanPrompt)
                if (workerResult.isSuccess) {
                    return@runCatching workerResult.getOrThrow()
                }
            }

            // 2) Fallback to Pollinations.ai (100% free, no API key required).
            generatePollinationsImage(cleanPrompt).getOrThrow()
        }
    }

    private fun generateWorkersAiImage(prompt: String): Result<Pair<String, String>> = runCatching {
        val bodyJson = buildJsonObject {
            put("prompt", prompt)
        }.toString()
        val req = CloudProxyHelper.buildSignedWorkerPostRequest(
            path = "/image",
            body = bodyJson.toRequestBody(jsonMediaType)
        ) ?: error("Worker no configurado.")

        val firstResp = okHttpClient.newCall(req).execute()
        CloudProxyHelper.calibrateClockFromResponse(
            dateHeader = firstResp.header("Date"),
            serverTimeHeader = firstResp.header("X-Proxy-Server-Time")
        )

        var activeResp = firstResp
        if (firstResp.code == 401) {
            val errBody = firstResp.body?.string().orEmpty()
            if (CloudProxyHelper.isExpiredTimestampError(401, errBody) &&
                CloudProxyHelper.calibrateClockFromResponse(
                    dateHeader = firstResp.header("Date"),
                    serverTimeHeader = firstResp.header("X-Proxy-Server-Time"),
                    responseBody = errBody
                )
            ) {
                firstResp.close()
                val reSigned = CloudProxyHelper.buildSignedWorkerPostRequest(
                    path = "/image",
                    body = bodyJson.toRequestBody(jsonMediaType)
                ) ?: error("Worker no configurado.")
                activeResp = okHttpClient.newCall(reSigned).execute()
            } else {
                firstResp.close()
                error("HTTP 401: $errBody")
            }
        }

        activeResp.use { resp ->
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}: ${resp.message}")
            }
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            val ext = detectImageExtension(bytes, resp.header("Content-Type"))
                ?: error("Workers AI no devolvió una imagen válida.")
            saveCloudImageBytes(bytes, ext) to "Cloudflare AI (FLUX gratis)"
        }
    }

    private fun generatePollinationsImage(prompt: String): Result<Pair<String, String>> = runCatching {
        val encodedPrompt = java.net.URLEncoder.encode(prompt, Charsets.UTF_8.name())
            .replace("+", "%20")
        val seed = (System.currentTimeMillis() % 1_000_000L).toInt().coerceAtLeast(1)
        val url = "https://image.pollinations.ai/prompt/$encodedPrompt?width=768&height=768&seed=$seed&nologo=true"
        val req = Request.Builder()
            .url(url)
            .addHeader("Accept", "image/*")
            .get()
            .build()

        val callResult = executeWithAutoProxy(req)
        callResult.response.use { resp ->
            if (!resp.isSuccessful) {
                val raw = callResult.prefetchedErrorBody ?: resp.body?.string().orEmpty()
                if (resp.code == 402 || resp.code == 429) {
                    error("HTTP ${resp.code}: El servicio gratuito de imágenes alcanzó el límite temporal (espera unos 45 segundos e inténtalo de nuevo).")
                }
                if (resp.code == 503 || resp.code == 502 || resp.code == 504) {
                    error("HTTP ${resp.code}: El servicio gratuito de imágenes está saturado temporalmente.")
                }
                error("HTTP ${resp.code}: ${raw.take(180).ifBlank { resp.message }}")
            }
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            val ext = detectImageExtension(bytes, resp.header("Content-Type"))
                ?: error("El servicio gratuito no devolvió una imagen válida.")
            saveCloudImageBytes(bytes, ext) to "Pollinations.ai (Gratis)"
        }
    }

    private fun detectImageExtension(bytes: ByteArray, contentType: String?): String? {
        if (bytes.size < 16) return null
        // PNG: 89 50 4E 47
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) {
            return "png"
        }
        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return "jpg"
        }
        // WebP: RIFF....WEBP
        if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            return "webp"
        }
        // GIF: GIF8
        if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte()
        ) {
            return "gif"
        }
        val mime = contentType?.lowercase().orEmpty()
        return when {
            "image/png" in mime -> "png"
            "image/jpeg" in mime || "image/jpg" in mime -> "jpg"
            "image/webp" in mime -> "webp"
            else -> null
        }
    }

    private fun downloadImageBytes(url: String): ByteArray? = runCatching {
        val req = Request.Builder().url(url).get().build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.bytes() else null
        }
    }.getOrNull()

    private fun saveCloudImageBytes(bytes: ByteArray, ext: String): String {
        val dir = java.io.File(context.filesDir, "generated_images").apply { mkdirs() }
        val file = java.io.File(dir, "cloud_${System.currentTimeMillis()}.$ext")
        file.writeBytes(bytes)
        return file.absolutePath
    }
}
