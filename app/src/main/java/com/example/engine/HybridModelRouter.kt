package com.example.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.data.local.CloudProviderEntity
import com.example.data.local.CloudProviderType
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelCapability
import java.io.File

enum class PromptIntent {
    IMAGE_GENERATION,
    VISION,
    CODING_AND_MATH,
    DOCUMENT_LONG_CONTEXT,
    QUICK_CHAT,
    GENERAL_REASONING
}

sealed interface HybridRouteDecision {
    data class UseCloud(
        val candidates: List<Pair<CloudProviderEntity, String>>,
        val intent: PromptIntent,
        val fallbackLocalModel: LocalModelEntity?
    ) : HybridRouteDecision {
        val provider: CloudProviderEntity get() = candidates.first().first
        val modelId: String get() = candidates.first().second
    }

    data class UseLocal(
        val model: LocalModelEntity,
        val intent: PromptIntent,
        val reason: String,
        val hasConfiguredCloudButUnreachable: Boolean = false
    ) : HybridRouteDecision

    data class Unavailable(
        val reason: String,
        val cloudConnectionFailed: Boolean = false,
        val needsAnyModels: Boolean = false,
        val missingImageModel: Boolean = false
    ) : HybridRouteDecision
}

object HybridModelRouter {

    fun isNetworkConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    fun hasValidatedInternet(context: Context): Boolean {
        return isNetworkConnected(context)
    }

    fun classifyIntent(
        prompt: String,
        hasImage: Boolean,
        hasDocument: Boolean,
        wantsImageGen: Boolean
    ): PromptIntent {
        val lower = prompt.lowercase()
        if (wantsImageGen || ImagePromptHelper.isExplicitImageRequest(prompt)) {
            return PromptIntent.IMAGE_GENERATION
        }
        if (hasImage) return PromptIntent.VISION
        if (hasDocument || prompt.length > 600 ||
            containsAny(
                lower,
                "resumen", "resume", "summarize", "summary", "documento", "document",
                "pdf", "docx", "contrato", "contract", "extract", "extrae", "analiza el texto"
            )
        ) {
            return PromptIntent.DOCUMENT_LONG_CONTEXT
        }
        if (containsAny(
                lower,
                "code", "código", "codigo", "kotlin", "python", "java", "javascript", "typescript",
                "sql", "html", "css", "json", "regex", "bug", "error", "stacktrace", "compile",
                "function", "función", "funcion", "clase", "class", "algoritmo", "algorithm",
                "math", "matemática", "matematicas", "ecuación", "ecuacion", "calcula", "solve"
            )
        ) {
            return PromptIntent.CODING_AND_MATH
        }
        if (prompt.length <= 75) return PromptIntent.QUICK_CHAT
        return PromptIntent.GENERAL_REASONING
    }

    fun route(
        context: Context,
        prompt: String,
        hasImage: Boolean,
        hasDocument: Boolean,
        wantsImageGen: Boolean,
        downloadedLocalModels: List<LocalModelEntity>,
        cloudProviders: List<CloudProviderEntity>,
        loadedChatModelId: String? = null,
        cloudReachable: Boolean? = null,
        pausedProviderIds: Set<String> = emptySet(),
        deviceProfile: DeviceHardwareProfile? = null,
        activeVoiceModel: LocalModelEntity? = null
    ): HybridRouteDecision {
        val intent = classifyIntent(prompt, hasImage, hasDocument, wantsImageGen)
        val readyLocalModels = downloadedLocalModels.filter {
            it.isDownloaded &&
                it.filePath.isNotBlank() &&
                it.capability != ModelCapability.AUDIO.name &&
                it.capability != ModelCapability.VOICE.name &&
                it.capability != ModelCapability.IMAGE.name &&
                it.capability != ModelCapability.VISION.name &&
                File(it.filePath).exists()
        }
        val bestLocal = pickBestLocalModel(
            intent = intent,
            readyModels = readyLocalModels,
            loadedChatModelId = loadedChatModelId,
            isPluginRequest = false,
            deviceProfile = deviceProfile,
            activeVoiceModel = activeVoiceModel
        )
        val enabledCloudProviders = cloudProviders.filter {
            it.isEnabled && it.hasConfiguredParameters()
        }
        val hasLanOrWifi = isNetworkConnected(context)
        val hasInternet = cloudReachable ?: hasLanOrWifi

        val reachableCloudProviders = enabledCloudProviders.filter { provider ->
            val type = runCatching { CloudProviderType.valueOf(provider.type) }
                .getOrDefault(CloudProviderType.CUSTOM)
            when (type) {
                CloudProviderType.OLLAMA, CloudProviderType.LM_STUDIO, CloudProviderType.CUSTOM -> {
                    if (CloudProbeLogic.isLanProvider(provider)) hasLanOrWifi else hasInternet
                }
                else -> hasInternet
            }
        }

        // Image generation uses free cloud AI first (Cloudflare Workers AI / Pollinations.ai),
        // with configured Google Gemini / OpenAI as optional fallbacks when online.
        if (intent == PromptIntent.IMAGE_GENERATION) {
            if (!hasInternet) {
                return HybridRouteDecision.Unavailable(
                    reason = "Sin conexión para generar imágenes en la nube.",
                    cloudConnectionFailed = true,
                    needsAnyModels = false,
                    missingImageModel = true
                )
            }
            val freeCandidate = freeImageProvider() to "free-auto"
            val imageCapableReachable = reachableCloudProviders.filter { supportsCloudImageGeneration(it) }
            val extraCandidates = rankCloudModels(intent, imageCapableReachable, pausedProviderIds)
            val orderedCandidates = buildList {
                add(freeCandidate)
                addAll(extraCandidates)
            }
            return HybridRouteDecision.UseCloud(
                candidates = orderedCandidates,
                intent = intent,
                fallbackLocalModel = null
            )
        }

        if (reachableCloudProviders.isNotEmpty()) {
            val cloudCandidates = rankCloudModels(intent, reachableCloudProviders, pausedProviderIds)
            if (cloudCandidates.isNotEmpty()) {
                return HybridRouteDecision.UseCloud(
                    candidates = cloudCandidates,
                    intent = intent,
                    fallbackLocalModel = bestLocal
                )
            }
        }

        if (bestLocal != null) {
            val reason = when {
                !hasInternet && !hasLanOrWifi -> "Offline mode"
                enabledCloudProviders.isEmpty() -> "Local model selected"
                else -> "Cloud unreachable"
            }
            return HybridRouteDecision.UseLocal(
                model = bestLocal,
                intent = intent,
                reason = reason,
                hasConfiguredCloudButUnreachable = enabledCloudProviders.isNotEmpty()
            )
        }

        val hasNoModelsAtAll = readyLocalModels.isEmpty() && enabledCloudProviders.isEmpty()
        val cloudUnreachable = enabledCloudProviders.isNotEmpty() &&
            (!hasInternet || reachableCloudProviders.isEmpty())
        return HybridRouteDecision.Unavailable(
            reason = when {
                cloudUnreachable -> "Offline and could not connect to cloud models."
                hasNoModelsAtAll -> "No local models downloaded and no cloud APIs configured."
                else -> "No compatible local or cloud model available for this request."
            },
            cloudConnectionFailed = cloudUnreachable,
            needsAnyModels = hasNoModelsAtAll
        )
    }

    fun pickBestLocalModel(
        intent: PromptIntent,
        readyModels: List<LocalModelEntity>,
        loadedChatModelId: String? = null,
        isPluginRequest: Boolean = false,
        deviceProfile: DeviceHardwareProfile? = null,
        activeVoiceModel: LocalModelEntity? = null
    ): LocalModelEntity? {
        val generativeModels = readyModels.filter {
            it.capability != ModelCapability.AUDIO.name &&
                it.capability != ModelCapability.VOICE.name &&
                it.capability != ModelCapability.IMAGE.name &&
                it.capability != ModelCapability.VISION.name &&
                DeviceAdvisor.canChatModelFitWithVoice(it, deviceProfile, activeVoiceModel)
        }
        val compatibleModels = when (intent) {
            PromptIntent.IMAGE_GENERATION,
            PromptIntent.VISION -> emptyList()
            PromptIntent.CODING_AND_MATH,
            PromptIntent.DOCUMENT_LONG_CONTEXT,
            PromptIntent.QUICK_CHAT,
            PromptIntent.GENERAL_REASONING -> generativeModels.filter {
                it.supportsCapability(ModelCapability.CHAT)
            }
        }
        if (compatibleModels.isEmpty()) return null

        return compatibleModels.maxByOrNull { model ->
            var score = 0f
            val cap = runCatching { ModelCapability.valueOf(model.capability) }
                .getOrDefault(ModelCapability.CHAT)
            val supportsChat = model.supportsCapability(ModelCapability.CHAT)
            val nameLower = model.name.lowercase()
            val familyLower = model.family.lowercase()
            val chatBaseBonus = when {
                cap == ModelCapability.CHAT -> 500f
                supportsChat -> 440f
                else -> 0f
            }
            val warmRamBonus = if (loadedChatModelId != null && model.id == loadedChatModelId && supportsChat) {
                if (isPluginRequest) 240f else 180f
            } else {
                0f
            }

            if (isPluginRequest && intent != PromptIntent.VISION && intent != PromptIntent.IMAGE_GENERATION) {
                score += chatBaseBonus + warmRamBonus
                // Prefer agile, reliable lightweight instruction models (0.6B–2.2B) for plugin tasks
                score += when {
                    model.parameterBillions in 0.6f..2.2f -> 180f
                    model.parameterBillions in 2.21f..3.8f -> 110f
                    model.parameterBillions < 0.6f -> 70f
                    else -> -80f
                }
                if ("qwen" in familyLower || "gemma" in familyLower || "llama" in familyLower || "lfm" in familyLower) {
                    score += 25f
                }
                score
            } else {
                when (intent) {
                    PromptIntent.IMAGE_GENERATION -> {
                        score += 1000f + model.parameterBillions * 25f +
                            (if ("Q8" in model.quantization || "FLUX" in nameLower) 10f else 0f)
                    }
                    PromptIntent.VISION -> {
                        score += 1000f + model.parameterBillions * 25f
                    }
                    PromptIntent.CODING_AND_MATH -> {
                        score += chatBaseBonus + (warmRamBonus * 0.65f)
                        if ("qwen" in familyLower || "coder" in nameLower || "deepseek" in familyLower) score += 120f
                        if ("gemma" in familyLower || "llama" in familyLower) score += 60f
                        score += model.parameterBillions * 25f
                    }
                    PromptIntent.DOCUMENT_LONG_CONTEXT -> {
                        score += chatBaseBonus + (warmRamBonus * 0.7f)
                        score += (model.contextLimit / 1024f) * 35f
                        score += model.parameterBillions * 20f
                    }
                    PromptIntent.QUICK_CHAT -> {
                        score += chatBaseBonus + (warmRamBonus * 1.25f)
                        score += (5f - model.parameterBillions.coerceAtMost(4.5f)) * 20f
                    }
                    PromptIntent.GENERAL_REASONING -> {
                        score += chatBaseBonus + (warmRamBonus * 0.75f)
                        score += model.parameterBillions * 22f
                        if (model.isRecommended) score += 15f
                    }
                }
                score
            }
        }
    }

    fun rankCloudModels(
        intent: PromptIntent,
        providers: List<CloudProviderEntity>,
        pausedProviderIds: Set<String> = emptySet()
    ): List<Pair<CloudProviderEntity, String>> {
        if (providers.isEmpty()) return emptyList()
        val activeProviders = if (pausedProviderIds.isEmpty()) {
            providers
        } else {
            providers.filterNot { it.id in pausedProviderIds }
        }
        if (activeProviders.isEmpty()) return emptyList()
        val scored = mutableListOf<Pair<Float, Pair<CloudProviderEntity, String>>>()

        for (provider in activeProviders) {
            val type = runCatching { CloudProviderType.valueOf(provider.type) }
                .getOrDefault(CloudProviderType.CUSTOM)
            val candidateModels = (listOf(provider.selectedModel) +
                provider.availableModelsCsv.split(',').map { it.trim() })
                .filter { it.isNotBlank() }
                .distinct()

            for (modelId in candidateModels) {
                var score = 0f
                val m = modelId.lowercase()
                if (modelId == provider.selectedModel) score += 15f
                when (provider.lastTestedOk) {
                    true -> score += 25f
                    false -> score -= 20f
                    null -> Unit
                }

                when (intent) {
                    PromptIntent.VISION -> {
                        val supportsVision = type in setOf(
                            CloudProviderType.OPENAI,
                            CloudProviderType.ANTHROPIC,
                            CloudProviderType.GEMINI,
                            CloudProviderType.OPENROUTER
                        ) || "vision" in m || "vl" in m || "4o" in m || "gemini" in m || "claude" in m
                        if (!supportsVision) continue
                        score += 500f
                        if ("4o" in m || "2.5" in m || "sonnet" in m) score += 60f
                    }
                    PromptIntent.CODING_AND_MATH -> {
                        if (type == CloudProviderType.DEEPSEEK || "reasoner" in m || "o3" in m || "o1" in m) score += 160f
                        if ("sonnet" in m || "claude" in m || "gpt-4o" in m || "2.5-pro" in m || "qwen" in m || "coder" in m) score += 130f
                        if ("mini" in m || "flash" in m || "haiku" in m) score += 70f
                    }
                    PromptIntent.DOCUMENT_LONG_CONTEXT -> {
                        if ("gemini" in m || "128k" in m || "32k" in m || "sonnet" in m || "gpt-4" in m) score += 150f
                        if (type == CloudProviderType.GEMINI || type == CloudProviderType.KIMI || type == CloudProviderType.ANTHROPIC) score += 80f
                    }
                    PromptIntent.QUICK_CHAT -> {
                        if ("flash" in m || "mini" in m || "haiku" in m || "chat" in m || "3.2" in m) score += 140f
                        if (type == CloudProviderType.GEMINI || type == CloudProviderType.OPENAI || type == CloudProviderType.OLLAMA) score += 40f
                    }
                    PromptIntent.GENERAL_REASONING -> {
                        if ("gpt-4o" in m || "sonnet" in m || "gemini-2.5" in m || "70b" in m || "deepseek" in m) score += 120f
                        else score += 60f
                    }
                    PromptIntent.IMAGE_GENERATION -> {
                        if (!supportsCloudImageGeneration(provider)) continue
                        score += 300f
                        if ("gpt-image" in m || "dall-e" in m || "flash-image" in m || "image-generation" in m || "imagen" in m) {
                            score += 180f
                        }
                        if (type == CloudProviderType.GEMINI) score += 20f
                        if (type == CloudProviderType.OPENAI) score += 15f
                    }
                }

                scored += score to (provider to modelId)
            }
        }

        val sorted = scored
            .sortedByDescending { it.first }
            .map { it.second }
        return if (intent == PromptIntent.IMAGE_GENERATION) {
            sorted.distinctBy { it.first.id }
        } else {
            sorted
        }
    }

    const val FREE_IMAGE_PROVIDER_ID = "free_cloud_image"

    fun freeImageProvider(): CloudProviderEntity = CloudProviderEntity(
        id = FREE_IMAGE_PROVIDER_ID,
        type = CloudProviderType.CUSTOM.name,
        displayName = "IA Gratis (Nube)",
        baseUrl = "https://image.pollinations.ai",
        selectedModel = "free-auto",
        availableModelsCsv = "free-auto",
        isEnabled = true,
        isConfigured = true,
        lastTestedOk = true
    )

    fun supportsCloudImageGeneration(provider: CloudProviderEntity): Boolean {
        val type = runCatching { CloudProviderType.valueOf(provider.type) }
            .getOrDefault(CloudProviderType.CUSTOM)
        return type == CloudProviderType.OPENAI || type == CloudProviderType.GEMINI
    }

    fun pickBestCloudModel(
        intent: PromptIntent,
        verifiedProviders: List<CloudProviderEntity>
    ): Pair<CloudProviderEntity, String>? = rankCloudModels(intent, verifiedProviders).firstOrNull()

    fun isMoreContextRequest(prompt: String): Boolean {
        val norm = normalizeText(prompt)
        if (norm.isBlank()) return false
        val phrases = listOf(
            "mas contexto",
            "mas detalle",
            "mas detalles",
            "mas informacion",
            "mas info",
            "dame mas",
            "dime mas",
            "cuentame mas",
            "explica mas",
            "explicame mas",
            "explica mejor",
            "explicame mejor",
            "amplia",
            "ampliar",
            "amplia la respuesta",
            "explicacion mas amplia",
            "respuesta mas amplia",
            "mas amplia",
            "mas amplio",
            "mas extens",
            "mas larga",
            "mas largo",
            "quiero saber mas",
            "saber mas",
            "aprender mas",
            "conocer mas",
            "puedes ampliar",
            "podrias ampliar",
            "puedes detallar",
            "no me convence",
            "mejor respuesta",
            "respuesta mejor",
            "no me quedo claro",
            "explica con mas",
            "profundiza",
            "profundizar",
            "a fondo",
            "mas completo",
            "mas profunda",
            "mas profundo",
            "detalla",
            "detallame",
            "desarrolla mas",
            "more context",
            "more detail",
            "more details",
            "more info",
            "more information",
            "tell me more",
            "want to know more",
            "know more",
            "explain more",
            "broader explanation",
            "wider explanation",
            "longer explanation",
            "more thorough",
            "not convinced",
            "better answer",
            "go deeper",
            "elaborate",
            "expand on"
        )
        return phrases.any { it in norm }
    }

    fun asksClarifyingQuestionInsteadOfAnswering(response: String): Boolean {
        val norm = normalizeText(response)
        if (norm.isBlank() || norm.length > 520) return false
        val evasivePhrases = listOf(
            "algo especifico",
            "algo en especifico",
            "algo en particular",
            "algo concreto",
            "algo en concreto",
            "aspecto especifico",
            "punto especifico",
            "parte especifica",
            "tema especifico",
            "en que aspecto",
            "que aspecto quieres",
            "que aspecto te gustaria",
            "que parte quieres",
            "que parte te gustaria",
            "que tema quieres",
            "que tema te gustaria",
            "sobre que quieres",
            "en que te gustaria profundizar",
            "que te gustaria saber",
            "que deseas saber",
            "quieres saber algo",
            "te gustaria saber algo",
            "necesitas saber algo",
            "te interesa algun",
            "dime que aspecto",
            "dime que parte",
            "dime exactamente que",
            "especificame",
            "se mas especifico",
            "puedes ser mas especifico",
            "something specific",
            "anything specific",
            "particular aspect",
            "specific aspect",
            "what would you like to know",
            "which part would you like",
            "what specifically",
            "tell me which part",
            "would you like me to focus",
            "could you be more specific"
        )
        if (evasivePhrases.any { it in norm }) return true
        return norm.length < 360 &&
            "?" in norm &&
            containsAny(norm, "especific", "particular", "concret", "profundiz", "enfoq", "specific")
    }

    fun indicatesInsufficientContext(response: String): Boolean {
        val norm = normalizeText(response)
        if (norm.isBlank()) return false
        if (asksClarifyingQuestionInsteadOfAnswering(response)) return true
        val phrases = listOf(
            "no tengo mas informacion",
            "no tengo informacion suficiente",
            "no tengo suficiente informacion",
            "no tengo suficiente contexto",
            "no tengo mas contexto",
            "no dispongo de mas informacion",
            "no dispongo de suficiente informacion",
            "no cuento con suficiente informacion",
            "no cuento con mas informacion",
            "no puedo proporcionar mas",
            "no puedo dar mas detalles",
            "no puedo ampliar",
            "necesito mas contexto",
            "necesito mas informacion",
            "falta contexto",
            "no hay suficiente informacion",
            "no se exactamente",
            "mi conocimiento es limitado",
            "i don't have more information",
            "i do not have more information",
            "i don't have enough context",
            "i don't have enough information",
            "insufficient context",
            "insufficient information",
            "cannot provide more details",
            "can't provide more details",
            "unable to elaborate",
            "need more context",
            "sigue los pasos de seguridad",
            "sigue los pasos indicados",
            "sigue los pasos correspondientes",
            "sigue las instrucciones de seguridad",
            "follow the security steps",
            "follow the steps for your account"
        )
        return phrases.any { it in norm }
    }

    fun findLargerLocalModel(
        currentModel: LocalModelEntity,
        readyModels: List<LocalModelEntity>,
        intent: PromptIntent
    ): LocalModelEntity? {
        val eligible = readyModels.filter { candidate ->
            if (candidate.id == currentModel.id) return@filter false
            if (!candidate.isDownloaded) return@filter false
            if (candidate.capability == ModelCapability.AUDIO.name ||
                candidate.capability == ModelCapability.VOICE.name ||
                candidate.capability == ModelCapability.IMAGE.name
            ) {
                return@filter false
            }
            val matchesCap = when (intent) {
                PromptIntent.VISION -> candidate.supportsCapability(ModelCapability.VISION)
                PromptIntent.IMAGE_GENERATION -> false
                else -> candidate.supportsCapability(ModelCapability.CHAT)
            }
            if (!matchesCap) return@filter false
            val biggerParams = candidate.parameterBillions > currentModel.parameterBillions + 0.15f
            val biggerContextSameSize =
                candidate.parameterBillions >= currentModel.parameterBillions - 0.1f &&
                    candidate.contextLimit > currentModel.contextLimit
            biggerParams || biggerContextSameSize
        }
        return eligible.maxWithOrNull(
            compareBy<LocalModelEntity> { it.parameterBillions }
                .thenBy { it.contextLimit }
        )
    }

    fun classifyEscalationLevel(prompt: String): LocalEscalationLevel {
        val norm = normalizeText(prompt)
        if (norm.isBlank()) return LocalEscalationLevel.NONE
        val deepPhrases = listOf(
            "aun mas contexto",
            "todavia mas contexto",
            "aun mas detalle",
            "todavia mas detalle",
            "mucho mas contexto",
            "mucho mas detalle",
            "mucho mas detallad",
            "maximo detalle",
            "maxima profundidad",
            "mas a fondo",
            "muy detallad",
            "exhaustiv",
            "completo y detallado",
            "modo profundo",
            "usa el modelo mas grande",
            "modelo mas grande",
            "sin recortar",
            "even more context",
            "even more detail",
            "much more context",
            "much more detail",
            "maximum detail",
            "deep dive",
            "exhaustive",
            "use the largest model",
            "in full detail"
        )
        if (deepPhrases.any { it in norm }) return LocalEscalationLevel.DEEP
        return if (isMoreContextRequest(prompt)) {
            LocalEscalationLevel.STANDARD
        } else {
            LocalEscalationLevel.NONE
        }
    }

    fun pickBestModelForFreeRam(
        currentModel: LocalModelEntity,
        readyModels: List<LocalModelEntity>,
        freeRamProfile: DeviceHardwareProfile?,
        intent: PromptIntent,
        tightMargin: Boolean,
        activeVoiceModel: LocalModelEntity? = null
    ): LocalModelEntity? {
        val candidates = readyModels.filter { candidate ->
            if (candidate.id == currentModel.id) return@filter false
            if (!candidate.isDownloaded) return@filter false
            if (candidate.capability == ModelCapability.AUDIO.name ||
                candidate.capability == ModelCapability.VOICE.name ||
                candidate.capability == ModelCapability.IMAGE.name ||
                candidate.capability == ModelCapability.VISION.name
            ) {
                return@filter false
            }
            if (!DeviceAdvisor.canChatModelFitWithVoice(candidate, freeRamProfile, activeVoiceModel)) {
                return@filter false
            }
            val matchesCap = when (intent) {
                PromptIntent.VISION -> candidate.supportsCapability(ModelCapability.VISION)
                PromptIntent.IMAGE_GENERATION -> false
                else -> candidate.supportsCapability(ModelCapability.CHAT)
            }
            if (!matchesCap) return@filter false
            val biggerParams = candidate.parameterBillions > currentModel.parameterBillions + 0.15f
            val biggerContextSameSize =
                candidate.parameterBillions >= currentModel.parameterBillions - 0.1f &&
                    candidate.contextLimit > currentModel.contextLimit
            if (!(biggerParams || biggerContextSameSize)) return@filter false
            // Models are measured AFTER unloading previous model(s), so currentlyLoadedModelSizeBytes = 0
            DeviceAdvisor.hasSafeFreeRamToLoad(
                model = candidate,
                profile = freeRamProfile,
                currentlyLoadedModelSizeBytes = 0L,
                tightMargin = tightMargin
            )
        }
        return candidates.maxWithOrNull(
            compareBy<LocalModelEntity> { it.parameterBillions }
                .thenBy { it.contextLimit }
                .thenBy { it.sizeBytes }
        )
    }

    private fun normalizeText(text: String): String {
        val decomposed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").lowercase().trim()
    }

    private fun containsAny(text: String, vararg terms: String): Boolean =
        terms.any { it in text }
}

enum class LocalEscalationLevel {
    NONE,
    STANDARD,
    DEEP
}
