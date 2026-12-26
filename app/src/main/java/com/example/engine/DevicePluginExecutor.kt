package com.example.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.data.prefs.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class PluginExecutionResult(
    val handled: Boolean,
    val message: String,
    val toolUsed: String = "",
    val mediaAction: ChatMediaAction? = null
)

data class ContactMatch(
    val name: String,
    val phone: String
)

data class FoundFileMatch(
    val name: String,
    val source: String,
    val sizeBytes: Long
)

class DevicePluginExecutor(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val jsonParser = Json { ignoreUnknownKeys = true }
    private val mediaActionsFile by lazy { File(context.filesDir, "media_actions_cache.json") }
    private val _mediaActionsByMessageId = MutableStateFlow<Map<String, ChatMediaAction>>(loadMediaActionsCache())
    val mediaActionsByMessageId: StateFlow<Map<String, ChatMediaAction>> = _mediaActionsByMessageId.asStateFlow()

    @Volatile
    private var pendingYouTubeQuery: String? = null
    @Volatile
    private var pendingMediaMatches: List<MediaFileMatch> = emptyList()
    @Volatile
    private var pendingStateTimestampMs: Long = 0L

    private val _isFlashlightOn = MutableStateFlow(false)
    val isFlashlightOn: StateFlow<Boolean> = _isFlashlightOn.asStateFlow()

    @Volatile
    private var trackedTorchCameraId: String? = null

    private val youtubeHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    init {
        registerTorchCallbackSafe()
    }

    private fun registerTorchCallbackSafe() {
        runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return@runCatching
            trackedTorchCameraId = resolveTorchCameraId(cm)
            cm.registerTorchCallback(
                object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (trackedTorchCameraId == null || trackedTorchCameraId == cameraId) {
                            trackedTorchCameraId = cameraId
                            _isFlashlightOn.value = enabled
                        }
                    }

                    override fun onTorchModeUnavailable(cameraId: String) {
                        if (trackedTorchCameraId == cameraId) {
                            _isFlashlightOn.value = false
                        }
                    }
                },
                Handler(Looper.getMainLooper())
            )
        }
    }

    companion object {
        private val TOOL_TAG_REGEX = Regex(
            """\[{1,2}\s*TOOL\s*:\s*([A-Za-z_]+)(?:\s*\|\s*([^\]]*))?\s*]{1,2}""",
            RegexOption.IGNORE_CASE
        )
        private const val PENDING_TIMEOUT_MS = 5 * 60 * 1000L
        private const val MAX_SAF_DEPTH = 8
        private const val MAX_SAF_VISITED = 2500
        private const val MAX_MEDIA_RESULTS = 20
        private const val MAX_FILE_RESULTS = 20
        private const val MAX_PERSISTED_MEDIA_ACTIONS = 60
    }

    private fun loadMediaActionsCache(): Map<String, ChatMediaAction> = runCatching {
        if (!mediaActionsFile.exists()) return@runCatching emptyMap()
        val raw = mediaActionsFile.readText()
        if (raw.isBlank()) return@runCatching emptyMap()
        jsonParser.decodeFromString<Map<String, ChatMediaAction>>(raw)
    }.getOrDefault(emptyMap())

    fun recordMediaAction(messageId: String, action: ChatMediaAction) {
        if (messageId.isBlank()) return
        val updated = LinkedHashMap(_mediaActionsByMessageId.value)
        updated[messageId] = action
        while (updated.size > MAX_PERSISTED_MEDIA_ACTIONS) {
            val firstKey = updated.keys.firstOrNull() ?: break
            updated.remove(firstKey)
        }
        _mediaActionsByMessageId.value = updated
        runCatching {
            mediaActionsFile.writeText(jsonParser.encodeToString<Map<String, ChatMediaAction>>(updated))
        }
    }

    private fun isPendingStateActive(): Boolean {
        val ts = pendingStateTimestampMs
        if (ts == 0L || System.currentTimeMillis() - ts > PENDING_TIMEOUT_MS) {
            if (ts != 0L) clearPendingMediaState()
            return false
        }
        return true
    }

    private fun clearPendingMediaState() {
        pendingYouTubeQuery = null
        pendingMediaMatches = emptyList()
        pendingStateTimestampMs = 0L
    }

    private fun setPendingYouTube(query: String) {
        pendingMediaMatches = emptyList()
        pendingYouTubeQuery = query
        pendingStateTimestampMs = System.currentTimeMillis()
    }

    private fun setPendingMatches(matches: List<MediaFileMatch>) {
        pendingYouTubeQuery = null
        pendingMediaMatches = matches
        pendingStateTimestampMs = System.currentTimeMillis()
    }

    fun buildPromptCapabilitiesBlock(settings: AppSettings): String {
        if (!settings.agentEnabled || !settings.superPermissionsPluginEnabled) return ""
        return """
[ACTIVE PLUGIN: SUPER PERMISSIONS]
You can execute real actions on the user's phone by outputting ONE tool tag anywhere in your reply when the user asks for any of these actions:
- Flashlight: [[TOOL:TORCH|on]] or [[TOOL:TORCH|off]]
- Call someone (Dialer): [[TOOL:CALL|contact name or phone number]]
- Send SMS (Messages): [[TOOL:SMS|recipient name or phone|message text]]
- Find contact: [[TOOL:CONTACT|name]]
- Open installed app: [[TOOL:OPEN_APP|app name]]
- List installed apps: [[TOOL:LIST_APPS]]
- Play YouTube music/video: [[TOOL:YOUTUBE|song or search query]]
- Play local music file: [[TOOL:MUSIC_LOCAL|song or artist]]
- Search device files by name: [[TOOL:FIND_FILE|filename query]]
- Current time & date: [[TOOL:TIME]]
- Wi-Fi & mobile data status (use |panel to open connectivity controls): [[TOOL:NETWORK|status]] or [[TOOL:NETWORK|panel]]
- Local weather from device location: [[TOOL:WEATHER]]
When using a tool tag, keep your surrounding reply brief; the system executes the tag and appends the real result.
""".trim()
    }

    fun isServiceRequest(rawPrompt: String, settings: AppSettings): Boolean {
        if (!settings.agentEnabled || !settings.superPermissionsPluginEnabled) return false
        val norm = normalize(rawPrompt)
        if (norm.isBlank()) return false
        if (isPendingStateActive()) {
            if (pendingYouTubeQuery != null && (MediaSearchHelper.isAffirmativeReply(rawPrompt) || MediaSearchHelper.isNegativeReply(rawPrompt))) {
                return true
            }
            if (pendingMediaMatches.isNotEmpty() &&
                (MediaSearchHelper.findSelectedMediaMatch(rawPrompt, pendingMediaMatches) != null ||
                    MediaSearchHelper.isNegativeReply(rawPrompt))
            ) {
                return true
            }
        }
        val isTorchReq = MediaSearchHelper.parseTorchCommand(rawPrompt) != null
        val isLocalMediaReq = extractLocalPlayQuery(rawPrompt) != null
        val isYouTubeReq = extractYouTubePlayQuery(rawPrompt) != null
        return isTorchReq ||
            isLocalMediaReq || isYouTubeReq ||
            Regex("""\b(sms|sma|mensajito)\b""").containsMatchIn(norm) ||
            Regex("""^(?:por favor )?(?:llama|llamar|hazme una llamada|ponme una llamada|quiero llamar|marca|marcar|call |dial )\b""").containsMatchIn(norm) ||
            Regex("""^(?:por favor )?(?:envia|enviar|manda|mandar|escribe|escribir|prepara|preparar|redacta|redactar|send |write |compose ).*\b(?:mensaje|sms|sma)\b""").containsMatchIn(norm) ||
            norm.contains("en youtube") || norm.contains("de youtube") || norm.contains("on youtube") ||
            norm.contains("musica local") || norm.contains("local music") ||
            norm.contains("apps instaladas") || norm.contains("installed apps") || norm.contains("list apps") ||
            norm.contains("que aplicaciones") || norm.contains("lista de aplicaciones") ||
            Regex("""^(?:abre|abrir|ejecuta|ejecutar|inicia|iniciar|lanza|open|launch|start) (?:la app |la aplicacion |the app )?.+""").containsMatchIn(norm) ||
            Regex("""(?:busca|buscar|encuentra|localiza|find|search|locate).*\b(?:archivo|archivos|fichero|documento|pdf|file|files|contacto|contact)\b""").containsMatchIn(norm) ||
            isTimeOrDateQuery(norm) ||
            norm.contains("clima") || norm.contains("pronostico") || norm.contains("weather") || norm.contains("forecast") ||
            ((norm.contains("wifi") || norm.contains("datos moviles") || norm.contains("mobile data")) &&
                (norm.contains("enciende") || norm.contains("apaga") || norm.contains("activa") || norm.contains("desactiva") ||
                    norm.contains("abre") || norm.contains("estado") || norm.contains("conectado") || norm.contains("turn ") ||
                    norm.contains("open ") || norm.contains("status")))
    }

    private fun extractYouTubePlayQuery(trimmed: String): String? {
        val patterns = listOf(
            Regex("""^(?:por\s+favor\s+)?(?:ponme|pon|reproduce|reproducir|busca|buscar|abre|abrir|escucha|escuchar|mira|ver)\s+(?:la\s+canci[oó]n\s+|el\s+video\s+|el\s+v[ií]deo\s+|un\s+video\s+|un\s+v[ií]deo\s+|m[uú]sica\s+)?(.+?)\s+(?:en|de|desde)\s+youtube$""", RegexOption.IGNORE_CASE),
            Regex("""^(?:please\s+)?(?:play|search|watch|listen\s+to|open)\s+(?:the\s+song\s+|the\s+video\s+)?(.+?)\s+(?:on|from)\s+youtube$""", RegexOption.IGNORE_CASE),
            Regex("""^(?:por\s+favor\s+)?(?:ponme|pon|reproduce|reproducir|play)\s+(?:m[uú]sica|music|video|v[ií]deo|una\s+canci[oó]n|la\s+canci[oó]n)\s+(?:en|de|on|from)\s+youtube\s+(?:de\s+|sobre\s+|called\s+|of\s+)?(.+)$""", RegexOption.IGNORE_CASE),
            Regex("""^(?:por\s+favor\s+)?(?:ponme|pon|reproduce|reproducir|play)\s+(?:en|on)\s+youtube\s+(.+)$""", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val m = p.find(trimmed.trim().trimEnd('.', '!', '?'))
            if (m != null) {
                val q = m.groupValues[1].trim().trim('"', '\'')
                if (q.isNotBlank()) return q
            }
        }
        return null
    }

    private fun extractLocalPlayQuery(trimmed: String): String? {
        val clean = trimmed.trim().trimEnd('.', '!', '?')
        val norm = normalize(clean)
        if (norm.contains("youtube")) return null
        if (norm.contains("llamada")) return null

        val explicitLocal = Regex(
            """^(?:por\s+favor\s+)?(?:ponme|pon|reproduce|reproducir|escucha|escuchar|play)\s+(?:m[uú]sica\s+local(?:\s+de)?|local\s+music(?:\s+of)?|mi\s+m[uú]sica(?:\s+de)?|my\s+music(?:\s+of)?|la\s+canci[oó]n(?:\s+local)?(?:\s+de)?|el\s+audio(?:\s+de)?|el\s+video(?:\s+de)?|el\s+v[ií]deo(?:\s+de)?|the\s+song|the\s+video)\s*(.*)$""",
            RegexOption.IGNORE_CASE
        ).find(clean)
        if (explicitLocal != null) {
            return explicitLocal.groupValues[1].trim().trim('"', '\'')
        }

        val generalPlay = Regex(
            """^(?:por\s+favor\s+)?(?:reproducir|reproduce|reprod[uú]ceme|escuchar|escucha|ponme|pon|play)\s+(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(clean) ?: return null

        val candidate = generalPlay.groupValues[1].trim().trim('"', '\'')
        val normCandidate = normalize(candidate)
        if (normCandidate.isBlank() || normCandidate.length > 80) return null

        // Avoid hijacking everyday Spanish/English idioms with "pon" / "play"
        val nonMediaPhrases = listOf(
            "ejemplo", "un ejemplo", "atencion", "cuidado", "en claro", "en duda",
            "en practica", "a prueba", "en marcha", "en contexto", "alarma", "una alarma",
            "temporizador", "un temporizador", "cronometro", "recordatorio", "una nota",
            "llama", "una llamada", "musica en youtube", "en modo", "el modo",
            "a game", "chess", "trivia"
        )
        val isPonVerb = Regex("""^(?:por favor )?pon(?:me)?\b""").containsMatchIn(norm)
        if (isPonVerb && nonMediaPhrases.any { normCandidate == it || normCandidate.startsWith("$it ") }) {
            return null
        }
        return candidate
    }

    suspend fun tryHandleDirectCommand(
        rawPrompt: String,
        settings: AppSettings
    ): PluginExecutionResult {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return PluginExecutionResult(handled = false, message = "")
        val norm = normalize(trimmed)
        val isEs = settings.languageCode.lowercase().startsWith("es")

        // Reading the device clock requires zero special permissions, so answer directly even if plugins are toggled off.
        if (isTimeOrDateQuery(norm)) {
            return getDeviceTime(settings.languageCode)
        }

        if (!settings.agentEnabled || !settings.superPermissionsPluginEnabled) {
            return PluginExecutionResult(handled = false, message = "")
        }

        // 0. Follow-up replies for pending YouTube prompt or local media list selection
        if (isPendingStateActive()) {
            val ytQuery = pendingYouTubeQuery
            if (ytQuery != null) {
                if (MediaSearchHelper.isAffirmativeReply(trimmed)) {
                    clearPendingMediaState()
                    return openYouTubeSearch(ytQuery, isEs)
                }
                if (MediaSearchHelper.isNegativeReply(trimmed)) {
                    clearPendingMediaState()
                    return PluginExecutionResult(
                        handled = true,
                        message = if (isEs) "De acuerdo, no abriré YouTube." else "Okay, I won't open YouTube.",
                        toolUsed = "YOUTUBE"
                    )
                }
            }
            val matches = pendingMediaMatches
            if (matches.isNotEmpty()) {
                if (MediaSearchHelper.isNegativeReply(trimmed)) {
                    clearPendingMediaState()
                    return PluginExecutionResult(
                        handled = true,
                        message = if (isEs) "Entendido, cancelé la selección." else "Got it, selection canceled.",
                        toolUsed = "MUSIC_LOCAL"
                    )
                }
                val chosen = MediaSearchHelper.findSelectedMediaMatch(trimmed, matches)
                if (chosen != null) {
                    clearPendingMediaState()
                    return openMediaExternally(chosen, isEs)
                }
            }
        }

        // 1. Flashlight ON / OFF / TOGGLE (handles infinitives like "encender linterna")
        when (MediaSearchHelper.parseTorchCommand(trimmed)) {
            TorchCommand.ON -> return setFlashlight(enabled = true, isEs = isEs)
            TorchCommand.OFF -> return setFlashlight(enabled = false, isEs = isEs)
            TorchCommand.TOGGLE -> return toggleFlashlight(isEs = isEs)
            null -> Unit
        }

        // 2. Current time / date (handled above without permission gate)
        if (isTimeOrDateQuery(norm)) {
            return getDeviceTime(settings.languageCode)
        }

        // 3. Weather
        val asksWeather = (norm.contains("clima") || norm.contains("tiempo hace") || norm.contains("pronostico") ||
            norm.contains("temperatura") || norm.contains("weather") || norm.contains("forecast")) &&
            (norm.contains("que") || norm.contains("como") || norm.contains("cual") || norm.contains("dime") ||
                norm.contains("what") || norm.contains("how") || norm.contains("check") || norm.contains("hoy") ||
                norm.contains("actual") || norm.contains("celular") || norm.contains("aqui") || norm.length < 48)
        if (asksWeather) {
            return getDeviceWeather(settings.languageCode)
        }

        // 4. Wi-Fi / Mobile Data status or panel
        val mentionsNet = norm.contains("wifi") || norm.contains("wi fi") || norm.contains("datos moviles") ||
            norm.contains("mobile data") || norm.contains("internet")
        if (mentionsNet) {
            val wantsAction = norm.contains("enciende") || norm.contains("apaga") || norm.contains("activa") ||
                norm.contains("desactiva") || norm.contains("abre") || norm.contains("configura") ||
                norm.contains("turn on") || norm.contains("turn off") || norm.contains("enable") ||
                norm.contains("disable") || norm.contains("open") || norm.contains("toggle") ||
                norm.contains("settings") || norm.contains("ajustes")
            val asksStatus = norm.contains("estado") || norm.contains("como esta") || norm.contains("conectado") ||
                norm.contains("tengo") || norm.contains("status") || norm.contains("connected") || norm.contains("check")
            if (wantsAction || asksStatus) {
                return handleConnectivity(openPanel = wantsAction, isEs = isEs)
            }
        }

        // 5. SMS (opens SMS app prefilled with phone number & message ready to send)
        val smsRegexEs = Regex("""^(?:por\s+favor\s+)?(?:env[ií]a(?:me|le)?|enviar|manda(?:me|le)?|mandar|escribe(?:me|le)?|escribir|prepara(?:me|le)?|preparar|redacta(?:me|le)?|redactar)\s+(?:un\s+|el\s+)?(?:sms|sma|mensaje(?:\s+de\s+texto)?|mensajito)\s+(?:a|para)\s+(.+?)(?:\s+(?:diciendo|que\s+diga|con\s+el\s+mensaje|con\s+tal\s+mensaje|con\s+el\s+texto|con\s+texto|texto|mensaje|dile|:\s*)\s+(.+))?$""", RegexOption.IGNORE_CASE)
        val smsRegexEn = Regex("""^(?:please\s+)?(?:send|write|compose|prepare)\s+(?:an?\s+)?(?:sms|sma|text(?:\s+message)?)\s+to\s+(.+?)(?:\s+(?:saying|that\s+says|with\s+(?:the\s+)?message|with\s+text|:\s*)\s+(.+))?$""", RegexOption.IGNORE_CASE)
        val smsMatch = smsRegexEs.find(trimmed) ?: smsRegexEn.find(trimmed)
        if (smsMatch != null) {
            val recipient = smsMatch.groupValues[1].trim()
            val body = smsMatch.groupValues.getOrNull(2)?.trim().orEmpty()
            return prepareSms(recipient, body, settings, isEs)
        }

        // 6. Phone call (opens Phone dialer prefilled with resolved number ready to call)
        val callRegexEs = Regex("""^(?:por\s+favor\s+)?(?:llama(?:r|me)?|haz(?:me)?\s+una\s+llamada|pon(?:me)?\s+una\s+llamada|quiero\s+llamar|marca(?:r|me)?)\s+(?:a\s+|al\s+|para\s+)?(.+)$""", RegexOption.IGNORE_CASE)
        val callRegexEn = Regex("""^(?:please\s+)?(?:call|dial|phone|make\s+a\s+call\s+to)\s+(.+)$""", RegexOption.IGNORE_CASE)
        val callMatch = callRegexEs.find(trimmed) ?: callRegexEn.find(trimmed)
        if (callMatch != null && !norm.contains("llamada falsa") && !norm.contains("como llamar")) {
            val target = callMatch.groupValues[1].trim()
            if (target.isNotBlank()) {
                return makeCall(target, settings, isEs)
            }
        }

        // 7. Find Contact
        val contactRegex = Regex("""^(?:busca(?:r)?|dime\s+el\s+n[uú]mero\s+de|cu[aá]l\s+es\s+el\s+tel[eé]fono\s+de|find|search|look\s+up)\s+(?:el\s+contacto\s+|a\s+|contact\s+)?(.+?)(?:\s+en\s+(?:mis\s+)?contactos)?$""", RegexOption.IGNORE_CASE)
        if (norm.contains("contacto") || norm.contains("contact") || norm.contains("numero de") || norm.contains("telefono de")) {
            val cm = contactRegex.find(trimmed)
            if (cm != null && cm.groupValues[1].isNotBlank()) {
                return findContactAction(cm.groupValues[1].trim(), isEs)
            }
        }

        // 8. YouTube Music / Video (smart best-match + highest views)
        val ytQuery = extractYouTubePlayQuery(trimmed)
        if (ytQuery != null) {
            clearPendingMediaState()
            return playYouTube(ytQuery, isEs)
        }

        // 9. Local Audio / Video Search across all added SAF folders (+ subfolders) & MediaStore
        val localPlayQuery = extractLocalPlayQuery(trimmed)
        if (localPlayQuery != null) {
            return handleLocalMediaRequest(localPlayQuery, settings, isEs)
        }

        // 10. Search files by name
        val fileSearchRegexEs = Regex("""^(?:busca|buscar|encuentra|localiza)\s+(?:el\s+|los\s+|un\s+)?(?:archivo|archivos|fichero|ficheros|documento|pdf)s?(?:\s+(?:llamado|con\s+nombre|por\s+nombre))?\s+(.+)$""", RegexOption.IGNORE_CASE)
        val fileSearchRegexEn = Regex("""^(?:find|search|locate)\s+(?:the\s+|a\s+)?(?:file|files|document|pdf)s?(?:\s+named)?\s+(.+)$""", RegexOption.IGNORE_CASE)
        val fsMatch = fileSearchRegexEs.find(trimmed) ?: fileSearchRegexEn.find(trimmed)
        if (fsMatch != null && fsMatch.groupValues[1].isNotBlank()) {
            return searchFilesAction(fsMatch.groupValues[1].trim().trim('"', '\''), settings, isEs)
        }

        // 11. List / Open installed apps
        if (norm.contains("que aplicaciones") || norm.contains("lista de aplicaciones") ||
            norm.contains("apps instaladas") || norm.contains("installed apps") || norm.contains("list apps")
        ) {
            return listAppsAction(isEs)
        }
        val openAppRegexEs = Regex("""^(?:abre|abrir|ejecuta|ejecutar|inicia|iniciar|lanza)\s+(?:la\s+app\s+|la\s+aplicaci[oó]n\s+)?(.+)$""", RegexOption.IGNORE_CASE)
        val openAppRegexEn = Regex("""^(?:open|launch|start|run)\s+(?:the\s+app\s+)?(.+)$""", RegexOption.IGNORE_CASE)
        val oaMatch = openAppRegexEs.find(trimmed) ?: openAppRegexEn.find(trimmed)
        if (oaMatch != null) {
            val candidate = oaMatch.groupValues[1].trim().trimEnd('.', '!', '?')
            if (candidate.length in 2..40 && !norm.contains("archivo") && !norm.contains("file")) {
                val apps = queryLauncherApps()
                if (findBestAppMatch(apps, candidate) != null) {
                    return openAppAction(candidate, isEs)
                }
            }
        }

        return PluginExecutionResult(handled = false, message = "")
    }

    suspend fun executeToolTagsWithActions(
        llmOutput: String,
        settings: AppSettings
    ): Pair<String, ChatMediaAction?> {
        if (!settings.agentEnabled || !settings.superPermissionsPluginEnabled) return llmOutput to null
        val matches = TOOL_TAG_REGEX.findAll(llmOutput).toList()
        if (matches.isEmpty()) return llmOutput to null

        val isEs = settings.languageCode.lowercase().startsWith("es")
        val results = mutableListOf<String>()
        var combinedMedia: ChatMediaAction? = null
        val collectedButtons = mutableListOf<ChatPluginButton>()
        for (m in matches) {
            val cmd = m.groupValues[1].trim().uppercase(Locale.US)
            val args = m.groupValues.getOrNull(2)?.split('|')?.map { it.trim() }.orEmpty()
            val exec = when (cmd) {
                "TORCH" -> {
                    val rawArg = args.firstOrNull()?.lowercase(Locale.ROOT).orEmpty()
                    when (rawArg) {
                        "off", "apagar", "0", "false" -> setFlashlight(false, isEs)
                        "toggle" -> toggleFlashlight(isEs)
                        else -> setFlashlight(true, isEs)
                    }
                }
                "CALL" -> makeCall(args.firstOrNull().orEmpty(), settings, isEs)
                "SMS" -> prepareSms(args.firstOrNull().orEmpty(), args.getOrNull(1).orEmpty(), settings, isEs)
                "CONTACT" -> findContactAction(args.firstOrNull().orEmpty(), isEs)
                "OPEN_APP" -> openAppAction(args.firstOrNull().orEmpty(), isEs)
                "LIST_APPS" -> listAppsAction(isEs)
                "YOUTUBE" -> playYouTube(args.firstOrNull().orEmpty(), isEs)
                "MUSIC_LOCAL" -> handleLocalMediaRequest(args.firstOrNull().orEmpty(), settings, isEs)
                "FIND_FILE" -> searchFilesAction(args.firstOrNull().orEmpty(), settings, isEs)
                "TIME" -> getDeviceTime(settings.languageCode)
                "NETWORK" -> handleConnectivity(args.firstOrNull()?.equals("panel", ignoreCase = true) == true, isEs)
                "WEATHER" -> getDeviceWeather(settings.languageCode)
                else -> PluginExecutionResult(false, "")
            }
            if (exec.handled && exec.message.isNotBlank()) {
                results.add(exec.message)
            }
            exec.mediaAction?.let { act ->
                if (act.matches.isNotEmpty() || act.showYouTubePrompt) {
                    combinedMedia = act
                }
                collectedButtons.addAll(act.pluginButtons)
            }
        }
        val stripped = llmOutput.replace(TOOL_TAG_REGEX, "").trim()
        val finalText = when {
            results.isEmpty() -> stripped
            stripped.isBlank() -> results.joinToString("\n\n")
            else -> "$stripped\n\n${results.joinToString("\n")}"
        }
        val finalAction = when {
            combinedMedia != null -> combinedMedia?.copy(
                pluginButtons = (combinedMedia?.pluginButtons.orEmpty() + collectedButtons).distinctBy { "${it.type}|${it.arg}" }
            )
            collectedButtons.isNotEmpty() -> ChatMediaAction(
                pluginButtons = collectedButtons.distinctBy { "${it.type}|${it.arg}" }
            )
            else -> null
        }
        return finalText to finalAction
    }

    suspend fun executeToolTagsIfPresent(
        llmOutput: String,
        settings: AppSettings
    ): String = executeToolTagsWithActions(llmOutput, settings).first

    private fun resolveTorchCameraId(cm: CameraManager): String? {
        val rearWithFlash = cm.cameraIdList.firstOrNull { id ->
            runCatching {
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }.getOrDefault(false)
        }
        if (rearWithFlash != null) return rearWithFlash
        return cm.cameraIdList.firstOrNull { id ->
            runCatching {
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }.getOrDefault(false)
        }
    }

    fun toggleFlashlight(isEs: Boolean = true): PluginExecutionResult {
        return setFlashlight(enabled = !_isFlashlightOn.value, isEs = isEs)
    }

    fun openConnectivityPanel(isEs: Boolean = true): PluginExecutionResult {
        return handleConnectivity(openPanel = true, isEs = isEs)
    }

    fun openAppByName(query: String, isEs: Boolean = true): PluginExecutionResult {
        return openAppAction(query, isEs)
    }

    private fun setFlashlight(enabled: Boolean, isEs: Boolean): PluginExecutionResult {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return PluginExecutionResult(
                handled = true,
                message = if (isEs) "No se pudo acceder al servicio de cámara para la linterna." else "Unable to access camera service for flashlight.",
                toolUsed = "TORCH"
            )
        val torchButtonAction = ChatMediaAction(
            pluginButtons = listOf(ChatPluginButton(type = "TORCH"))
        )
        return try {
            val torchCameraId = resolveTorchCameraId(cm)
            if (torchCameraId == null) {
                PluginExecutionResult(
                    handled = true,
                    message = if (isEs) "Este dispositivo no reporta un flash disponible." else "This device does not report a camera flash.",
                    toolUsed = "TORCH"
                )
            } else {
                trackedTorchCameraId = torchCameraId
                cm.setTorchMode(torchCameraId, enabled)
                _isFlashlightOn.value = enabled
                PluginExecutionResult(
                    handled = true,
                    message = if (enabled) {
                        if (isEs) "Linterna encendida." else "Flashlight turned on."
                    } else {
                        if (isEs) "Linterna apagada." else "Flashlight turned off."
                    },
                    toolUsed = "TORCH",
                    mediaAction = torchButtonAction
                )
            }
        } catch (e: Exception) {
            PluginExecutionResult(
                handled = true,
                message = if (isEs) {
                    "No se pudo controlar la linterna (${e.message}). Verifica el permiso de Cámara en Modelos → Plugins."
                } else {
                    "Could not toggle flashlight (${e.message}). Check Camera permission in Models → Plugins."
                },
                toolUsed = "TORCH",
                mediaAction = torchButtonAction
            )
        }
    }

    private fun lookupContacts(query: String): Result<List<ContactMatch>> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return Result.failure(SecurityException("READ_CONTACTS"))
        }
        val normQuery = normalize(query)
        val matches = mutableListOf<ContactMatch>()
        val seen = HashSet<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                    val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                    if (name.isBlank() || num.isBlank()) continue
                    val normName = normalize(name)
                    if (normQuery.isBlank() || normName.contains(normQuery) ||
                        normQuery.split(' ').all { tok -> tok.length < 2 || normName.contains(tok) }
                    ) {
                        val key = "$normName|${num.filter { it.isDigit() || it == '+' }}"
                        if (seen.add(key)) {
                            matches.add(ContactMatch(name, num))
                        }
                    }
                    if (matches.size >= 15) break
                }
            }
        }.onFailure { return Result.failure(it) }
        return Result.success(matches)
    }

    private fun findContactAction(query: String, isEs: Boolean): PluginExecutionResult {
        val res = lookupContacts(query)
        return res.fold(
            onSuccess = { list ->
                val msg = if (list.isEmpty()) {
                    if (isEs) "No encontré ningún contacto que coincida con \"$query\"."
                    else "No contacts found matching \"$query\"."
                } else {
                    val formatted = list.take(5).joinToString("\n") { "• ${it.name}: ${it.phone}" }
                    if (isEs) "Contactos encontrados para \"$query\":\n$formatted"
                    else "Contacts found for \"$query\":\n$formatted"
                }
                PluginExecutionResult(handled = true, message = msg, toolUsed = "CONTACT")
            },
            onFailure = {
                PluginExecutionResult(
                    handled = true,
                    message = if (isEs) "Falta el permiso de Contactos. Actívalo en Modelos → Plugins → Super Permisos."
                    else "Contacts permission is required. Grant it in Models → Plugins → Super Permissions.",
                    toolUsed = "CONTACT"
                )
            }
        )
    }

    private fun extractPhoneLiteral(raw: String): String? {
        val cleaned = raw.trim()
        val digits = cleaned.count { it.isDigit() }
        val letters = cleaned.count { it.isLetter() }
        return if (digits >= 3 && letters == 0) {
            cleaned.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        } else null
    }

    private fun findEtecsaSpecialMatch(target: String, settings: AppSettings): ContactMatch? {
        if (!settings.etecsaPluginEnabled) return null
        val q = normalize(target)
        if (q.isBlank()) return null
        val hit = settings.etecsaSpecialNumbers.firstOrNull { normalize(it.alias) == q }
            ?: settings.etecsaSpecialNumbers.firstOrNull { normalize(it.alias).contains(q) }
        return hit?.let { ContactMatch(name = it.alias, phone = it.phoneNumber) }
    }

    private fun makeCall(target: String, settings: AppSettings, isEs: Boolean): PluginExecutionResult {
        val directPhone = extractPhoneLiteral(target)
        val specialMatch = if (directPhone == null) findEtecsaSpecialMatch(target, settings) else null
        var resolvedName = specialMatch?.name ?: target
        var phone = directPhone ?: specialMatch?.phone

        if (phone == null) {
            val res = lookupContacts(target)
            res.onFailure {
                return PluginExecutionResult(
                    handled = true,
                    message = if (isEs) {
                        "Para buscar a \"$target\" en tus contactos necesito el permiso de Contactos (Modelos → Plugins → Super Permisos)."
                    } else {
                        "To look up \"$target\" in your contacts, grant Contacts permission in Models → Plugins → Super Permissions."
                    },
                    toolUsed = "CALL"
                )
            }
            val match = res.getOrNull()?.firstOrNull()
            if (match == null) {
                return PluginExecutionResult(
                    handled = true,
                    message = if (isEs) "No encontré a \"$target\" en tus contactos ni en números especiales."
                    else "I couldn't find \"$target\" in your contacts or special numbers.",
                    toolUsed = "CALL"
                )
            }
            resolvedName = match.name
            phone = match.phone
        }

        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(dialIntent)
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "Enseguida te lo preparo. Abriendo la aplicación de llamadas con $resolvedName ($phone) listo para marcar."
                else "Preparing it now. Opening your phone dialer with $resolvedName ($phone) ready to call.",
                toolUsed = "CALL"
            )
        } catch (e: Exception) {
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "No se pudo abrir la app de Teléfono: ${e.message}"
                else "Could not open the Phone dialer: ${e.message}",
                toolUsed = "CALL"
            )
        }
    }

    private fun prepareSms(recipient: String, body: String, settings: AppSettings, isEs: Boolean): PluginExecutionResult {
        val directPhone = extractPhoneLiteral(recipient)
        val specialMatch = if (directPhone == null) findEtecsaSpecialMatch(recipient, settings) else null
        var resolvedName = specialMatch?.name ?: recipient
        var phone = directPhone ?: specialMatch?.phone

        if (phone == null) {
            val res = lookupContacts(recipient)
            res.onFailure {
                return PluginExecutionResult(
                    handled = true,
                    message = if (isEs) {
                        "Para buscar a \"$recipient\" en tus contactos y redactar el SMS, activa el permiso de Contactos en Modelos → Plugins → Super Permisos."
                    } else {
                        "To look up \"$recipient\" in contacts for SMS, grant Contacts permission in Models → Plugins → Super Permissions."
                    },
                    toolUsed = "SMS"
                )
            }
            val match = res.getOrNull()?.firstOrNull()
            if (match == null) {
                return PluginExecutionResult(
                    handled = true,
                    message = if (isEs) "No encontré el contacto \"$recipient\"."
                    else "Could not find contact \"$recipient\".",
                    toolUsed = "SMS"
                )
            }
            resolvedName = match.name
            phone = match.phone
        }

        val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(phone)}")).apply {
            if (body.isNotBlank()) {
                putExtra("sms_body", body)
                putExtra(Intent.EXTRA_TEXT, body)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(smsIntent)
            PluginExecutionResult(
                handled = true,
                message = if (isEs) {
                    if (body.isNotBlank()) "Enseguida te lo preparo. Abriendo la app de SMS para $resolvedName ($phone) con el mensaje listo: \"$body\""
                    else "Enseguida te lo preparo. Abriendo la app de SMS para $resolvedName ($phone)."
                } else {
                    if (body.isNotBlank()) "Preparing it now. Opening Messages for $resolvedName ($phone) with your SMS ready: \"$body\""
                    else "Preparing it now. Opening Messages to text $resolvedName ($phone)."
                },
                toolUsed = "SMS"
            )
        } catch (e: Exception) {
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "No se pudo abrir la app de Mensajes: ${e.message}"
                else "Could not open Messages app: ${e.message}",
                toolUsed = "SMS"
            )
        }
    }

    private data class LauncherAppInfo(
        val label: String,
        val packageName: String,
        val activityName: String
    )

    private fun queryLauncherApps(): List<LauncherAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return resolveInfos.mapNotNull { info ->
            val ai = info.activityInfo ?: return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isBlank()) return@mapNotNull null
            LauncherAppInfo(label = label, packageName = ai.packageName, activityName = ai.name)
        }.distinctBy { "${it.packageName}/${it.activityName}" }
    }

    private fun findBestAppMatch(apps: List<LauncherAppInfo>, query: String): LauncherAppInfo? {
        val q = normalize(query)
        if (q.isBlank()) return null
        return apps.firstOrNull { normalize(it.label) == q }
            ?: apps.firstOrNull { normalize(it.label).startsWith(q) }
            ?: apps.firstOrNull { normalize(it.label).contains(q) }
            ?: apps.firstOrNull { normalize(it.packageName).contains(q) }
    }

    private fun listAppsAction(isEs: Boolean): PluginExecutionResult {
        val apps = queryLauncherApps().sortedBy { it.label.lowercase() }
        val names = apps.take(25).joinToString(", ") { it.label }
        val msg = if (apps.isEmpty()) {
            if (isEs) "No se encontraron aplicaciones lanzables en el dispositivo." else "No launchable apps found on this device."
        } else {
            val extra = if (apps.size > 25) " (+${apps.size - 25})" else ""
            if (isEs) "Aplicaciones disponibles (${apps.size}): $names$extra"
            else "Available apps (${apps.size}): $names$extra"
        }
        return PluginExecutionResult(handled = true, message = msg, toolUsed = "LIST_APPS")
    }

    private fun openAppAction(query: String, isEs: Boolean): PluginExecutionResult {
        val apps = queryLauncherApps()
        val match = findBestAppMatch(apps, query)
            ?: return PluginExecutionResult(
                handled = true,
                message = if (isEs) "No encontré una aplicación instalada llamada \"$query\"."
                else "Couldn't find an installed app named \"$query\".",
                toolUsed = "OPEN_APP"
            )
        val launchIntent = context.packageManager.getLaunchIntentForPackage(match.packageName)
            ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(match.packageName, match.activityName)
            }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launchIntent)
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "Abriendo ${match.label}." else "Opening ${match.label}.",
                toolUsed = "OPEN_APP",
                mediaAction = ChatMediaAction(
                    pluginButtons = listOf(ChatPluginButton(type = "OPEN_APP", label = match.label, arg = match.label))
                )
            )
        } catch (e: Exception) {
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "No se pudo abrir ${match.label}: ${e.message}"
                else "Failed to open ${match.label}: ${e.message}",
                toolUsed = "OPEN_APP"
            )
        }
    }

    fun openYouTubeSearch(query: String, isEs: Boolean = true): PluginExecutionResult {
        val clean = query.trim().ifBlank { "music" }
        val ytSearchIntent = Intent(Intent.ACTION_SEARCH).apply {
            setPackage("com.google.android.youtube")
            putExtra("query", clean)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val canHandleYtApp = ytSearchIntent.resolveActivity(context.packageManager) != null
        val targetIntent = if (canHandleYtApp) {
            ytSearchIntent
        } else {
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(clean)}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(targetIntent)
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "Abriendo YouTube con la búsqueda \"$clean\"."
                else "Opening YouTube search for \"$clean\".",
                toolUsed = "YOUTUBE"
            )
        } catch (e: Exception) {
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "No se pudo abrir YouTube."
                else "Could not open YouTube.",
                toolUsed = "YOUTUBE"
            )
        }
    }

    private suspend fun playYouTube(query: String, isEs: Boolean): PluginExecutionResult {
        val clean = query.trim().ifBlank { "music" }
        val bestVideoId = withContext(Dispatchers.IO) {
            resolveBestYouTubeVideoId(clean, isEs)
        }
        if (bestVideoId != null) {
            val watchUri = Uri.parse("https://www.youtube.com/watch?v=$bestVideoId")
            val ytAppIntent = Intent(Intent.ACTION_VIEW, watchUri).apply {
                setPackage("com.google.android.youtube")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val browserIntent = Intent(Intent.ACTION_VIEW, watchUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launched = runCatching {
                if (ytAppIntent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(ytAppIntent)
                } else {
                    context.startActivity(browserIntent)
                }
            }.isSuccess
            if (launched) {
                return PluginExecutionResult(
                    handled = true,
                    message = if (isEs) "Reproduciendo el video más popular de \"$clean\" en YouTube."
                    else "Playing the top result for \"$clean\" on YouTube.",
                    toolUsed = "YOUTUBE"
                )
            }
        }
        return openYouTubeSearch(clean, isEs)
    }

    private fun resolveBestYouTubeVideoId(query: String, isEs: Boolean): String? {
        val encoded = Uri.encode(query)
        val lang = if (isEs) "es" else "en"
        val url = "https://www.youtube.com/results?search_query=$encoded&hl=$lang"
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .header("Accept-Language", if (isEs) "es-ES,es;q=0.9,en;q=0.6" else "en-US,en;q=0.9")
            .get()
            .build()
        return runCatching {
            youtubeHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val html = resp.body?.string().orEmpty()
                if (html.isBlank()) return@use null
                MediaSearchHelper.parseAndRankYouTubeCandidates(html, query)
            }
        }.getOrNull()
    }

    fun openMediaExternally(match: MediaFileMatch, isEs: Boolean = true): PluginExecutionResult {
        val uri = runCatching { Uri.parse(match.uriString) }.getOrNull()
            ?: return PluginExecutionResult(
                handled = true,
                message = if (isEs) "No se pudo abrir el archivo seleccionado."
                else "Could not open the selected file.",
                toolUsed = "MUSIC_LOCAL"
            )
        val mime = match.mimeType.ifBlank { if (match.isVideo) "video/*" else "audio/*" }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            context.startActivity(viewIntent)
            val kind = if (match.isVideo) {
                if (isEs) "video" else "video"
            } else {
                if (isEs) "audio" else "audio"
            }
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "Reproduciendo el $kind \"${match.name}\" en una app externa."
                else "Playing $kind \"${match.name}\" in an external app.",
                toolUsed = "MUSIC_LOCAL"
            )
        } catch (e: Exception) {
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "No hay una aplicación compatible para reproducir \"${match.name}\"."
                else "No compatible app found to play \"${match.name}\".",
                toolUsed = "MUSIC_LOCAL"
            )
        }
    }

    private suspend fun handleLocalMediaRequest(
        query: String,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        val matches = searchLocalMedia(cleanQuery, settings)
        if (matches.isEmpty()) {
            setPendingYouTube(cleanQuery.ifBlank { "music" })
            val targetLabel = if (cleanQuery.isNotBlank()) "\"$cleanQuery\"" else if (isEs) "ese nombre" else "that name"
            val msg = if (isEs) {
                "No aparece ningún archivo con $targetLabel. ¿Quieres buscarlo en YouTube?"
            } else {
                "No local audio or video file matches $targetLabel. Would you like to search for it on YouTube?"
            }
            PluginExecutionResult(
                handled = true,
                message = msg,
                toolUsed = "YOUTUBE_PROMPT",
                mediaAction = ChatMediaAction(
                    query = cleanQuery.ifBlank { "music" },
                    matches = emptyList(),
                    showYouTubePrompt = true
                )
            )
        } else {
            setPendingMatches(matches)
            val audioCount = matches.count { !it.isVideo }
            val videoCount = matches.count { it.isVideo }
            val msg = buildFoundMediaSummary(matches.size, audioCount, videoCount, isEs)
            PluginExecutionResult(
                handled = true,
                message = msg,
                toolUsed = "MUSIC_LOCAL",
                mediaAction = ChatMediaAction(
                    query = cleanQuery,
                    matches = matches,
                    showYouTubePrompt = false
                )
            )
        }
    }

    private fun buildFoundMediaSummary(
        total: Int,
        audioCount: Int,
        videoCount: Int,
        isEs: Boolean
    ): String {
        if (isEs) {
            val typePhrase = when {
                audioCount > 0 && videoCount > 0 ->
                    "$total archivos de audio y video"
                videoCount == 1 -> "1 archivo de video"
                videoCount > 1 -> "$videoCount archivos de video"
                audioCount == 1 -> "1 archivo de audio"
                else -> "$audioCount archivos de audio"
            }
            val verb = if (total == 1) "Se ha encontrado" else "Se han encontrado"
            return "$verb $typePhrase con ese nombre, dime cuál te interesa reproducir:"
        } else {
            val typePhrase = when {
                audioCount > 0 && videoCount > 0 -> "$total audio and video files"
                videoCount == 1 -> "1 video file"
                videoCount > 1 -> "$videoCount video files"
                audioCount == 1 -> "1 audio file"
                else -> "$audioCount audio files"
            }
            val verb = if (total == 1) "Found" else "Found"
            return "$verb $typePhrase matching that name. Tell me which one you'd like to play:"
        }
    }

    private fun searchLocalMedia(
        query: String,
        settings: AppSettings
    ): List<MediaFileMatch> {
        val scored = mutableListOf<Pair<MediaFileMatch, Int>>()
        val seenKeys = HashSet<String>()
        val isBlankQuery = query.isBlank()

        fun addIfMatches(match: MediaFileMatch, searchableText: String) {
            val dedupKey = "${match.name.lowercase(Locale.ROOT)}|${match.sizeBytes}"
            val score = if (isBlankQuery) 100 else MediaSearchHelper.mediaMatchScore(searchableText, query)
            if (score <= 0) return
            if (seenKeys.add(dedupKey)) {
                scored.add(match to score)
            }
        }

        // 1. All configured SAF folders recursively (including all subfolders)
        for (folder in settings.effectiveSearchFolders()) {
            scanSafFolderRecursively(
                treeUriString = folder.uri,
                rootLabel = folder.label.ifBlank { "Carpeta" },
                onFile = { childDocId, treeUri, name, mime, size, relPath ->
                    val isVideo = MediaSearchHelper.isVideoFile(name, mime)
                    val isAudio = MediaSearchHelper.isAudioFile(name, mime)
                    if (!isAudio && !isVideo) return@scanSafFolderRecursively
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childDocId)
                    val resolvedMime = MediaSearchHelper.inferMimeType(name, mime, isVideo)
                    addIfMatches(
                        MediaFileMatch(
                            id = docUri.toString(),
                            name = name,
                            uriString = docUri.toString(),
                            mimeType = resolvedMime,
                            isVideo = isVideo,
                            source = relPath,
                            sizeBytes = size
                        ),
                        name
                    )
                }
            )
        }

        // 2. MediaStore Audio
        runCatching {
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.SIZE
            )
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                val titleIdx = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val artistIdx = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val nameIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
                while (cursor.moveToNext()) {
                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val title = if (titleIdx >= 0) cursor.getString(titleIdx).orEmpty() else ""
                    val artist = if (artistIdx >= 0) cursor.getString(artistIdx).orEmpty() else ""
                    val fileName = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else "audio/*"
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    val displayName = fileName.ifBlank {
                        listOf(title, artist).filter { it.isNotBlank() && it != "<unknown>" }.joinToString(" - ")
                    }.ifBlank { continue }
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    val resolvedMime = MediaSearchHelper.inferMimeType(displayName, mime, isVideo = false)
                    val searchable = "$displayName $title $artist"
                    addIfMatches(
                        MediaFileMatch(
                            id = "ms_audio_$id",
                            name = displayName,
                            uriString = uri.toString(),
                            mimeType = resolvedMime,
                            isVideo = false,
                            source = "Audio",
                            sizeBytes = size
                        ),
                        searchable
                    )
                }
            }
        }

        // 3. MediaStore Video
        runCatching {
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.TITLE,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.MIME_TYPE,
                MediaStore.Video.Media.SIZE
            )
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Video.Media._ID)
                val titleIdx = cursor.getColumnIndex(MediaStore.Video.Media.TITLE)
                val nameIdx = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                while (cursor.moveToNext()) {
                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val title = if (titleIdx >= 0) cursor.getString(titleIdx).orEmpty() else ""
                    val fileName = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else "video/*"
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    val displayName = fileName.ifBlank { title }.ifBlank { continue }
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    val resolvedMime = MediaSearchHelper.inferMimeType(displayName, mime, isVideo = true)
                    addIfMatches(
                        MediaFileMatch(
                            id = "ms_video_$id",
                            name = displayName,
                            uriString = uri.toString(),
                            mimeType = resolvedMime,
                            isVideo = true,
                            source = "Video",
                            sizeBytes = size
                        ),
                        "$displayName $title"
                    )
                }
            }
        }

        return scored
            .sortedWith(compareByDescending<Pair<MediaFileMatch, Int>> { it.second }.thenBy { it.first.name.lowercase(Locale.ROOT) })
            .take(MAX_MEDIA_RESULTS)
            .map { it.first }
    }

    private fun scanSafFolderRecursively(
        treeUriString: String,
        rootLabel: String,
        onFile: (childDocId: String, treeUri: Uri, name: String, mime: String, size: Long, relPath: String) -> Unit
    ) {
        if (treeUriString.isBlank()) return
        runCatching {
            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            data class QueueNode(val docId: String, val depth: Int, val pathLabel: String)
            val queue = ArrayDeque<QueueNode>()
            queue.add(QueueNode(rootDocId, 0, rootLabel))
            var visited = 0
            while (queue.isNotEmpty() && visited < MAX_SAF_VISITED) {
                val node = queue.removeFirst()
                visited++
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, node.docId)
                context.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE
                    ),
                    null,
                    null,
                    null
                )?.use { c ->
                    val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    while (c.moveToNext()) {
                        val childId = if (idIdx >= 0) c.getString(idIdx).orEmpty() else continue
                        val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else ""
                        val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                        val size = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L
                        if (name.isBlank()) continue
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (node.depth < MAX_SAF_DEPTH) {
                                queue.add(QueueNode(childId, node.depth + 1, "${node.pathLabel}/$name"))
                            }
                        } else {
                            onFile(childId, treeUri, name, mime, size, node.pathLabel)
                        }
                    }
                }
            }
        }
    }

    private suspend fun searchFilesAction(
        query: String,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult = withContext(Dispatchers.IO) {
        val results = mutableListOf<FoundFileMatch>()
        val seen = HashSet<String>()
        val configuredFolders = settings.effectiveSearchFolders()

        // 1. All user-added SAF folders recursively (including subfolders)
        for (folder in configuredFolders) {
            if (results.size >= MAX_FILE_RESULTS) break
            scanSafFolderRecursively(
                treeUriString = folder.uri,
                rootLabel = folder.label.ifBlank { "Carpeta" },
                onFile = { _, _, name, _, size, relPath ->
                    if (results.size < MAX_FILE_RESULTS &&
                        MediaSearchHelper.matchesMediaQuery(name, query) &&
                        seen.add("$relPath|$name")
                    ) {
                        results.add(FoundFileMatch(name, relPath, size))
                    }
                }
            )
        }

        // 2. MediaStore Downloads (API 29+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && results.size < MAX_FILE_RESULTS) {
            runCatching {
                val cols = arrayOf(
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.MediaColumns.SIZE
                )
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    cols,
                    null,
                    null,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { c ->
                    val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val pathIdx = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    while (c.moveToNext() && results.size < MAX_FILE_RESULTS) {
                        val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else ""
                        val relPath = if (pathIdx >= 0) c.getString(pathIdx).orEmpty() else "Downloads/"
                        val size = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L
                        if (name.isNotBlank() &&
                            MediaSearchHelper.matchesMediaQuery(name, query) &&
                            seen.add("$relPath|$name")
                        ) {
                            results.add(FoundFileMatch(name, relPath.trimEnd('/'), size))
                        }
                    }
                }
            }
        }

        // 3. App-local files
        if (results.size < MAX_FILE_RESULTS) {
            listOfNotNull(context.filesDir, context.getExternalFilesDir(null)).forEach { root ->
                root.walkTopDown().maxDepth(6).take(600).forEach { file ->
                    if (file.isFile &&
                        MediaSearchHelper.matchesMediaQuery(file.name, query) &&
                        seen.add("${file.parent}|${file.name}")
                    ) {
                        if (results.size < MAX_FILE_RESULTS) {
                            results.add(FoundFileMatch(file.name, file.parentFile?.name ?: "App", file.length()))
                        }
                    }
                }
            }
        }

        val msg = if (results.isEmpty()) {
            val folderHint = if (configuredFolders.isEmpty()) {
                if (isEs) "\nConsejo: añade carpetas en Modelos → Plugins → Super Permisos para buscar también en sus subcarpetas."
                else "\nTip: add folders in Models → Plugins → Super Permissions to scan custom folders and subfolders."
            } else ""
            if (isEs) "No encontré archivos llamados \"$query\".$folderHint"
            else "No files found matching \"$query\".$folderHint"
        } else {
            val lines = results.joinToString("\n") { f ->
                "• ${f.name} (${f.source}, ${formatBytes(f.sizeBytes)})"
            }
            if (isEs) "Archivos encontrados para \"$query\":\n$lines"
            else "Files found for \"$query\":\n$lines"
        }
        PluginExecutionResult(handled = true, message = msg, toolUsed = "FIND_FILE")
    }

    internal fun isTimeOrDateQuery(norm: String): Boolean {
        if (norm.isBlank() || norm.length > 68) return false
        val exact = setOf("hora", "la hora", "time", "the time", "fecha", "la fecha", "fecha hoy", "today", "hoy")
        if (norm in exact) return true
        // Exclude future event questions ("a que hora es el partido", "a que hora abre")
        if (norm.contains("a que hora") || norm.contains("what time does") || norm.contains("what time is the")) {
            return false
        }
        // If user explicitly asked about another city/country ("en madrid", "in tokyo"), let cloud/web answer
        if (!norm.contains("en que fecha") && !norm.contains("en que dia") &&
            com.example.agent.SpeechTextNormalizer.hasExternalPlaceQualifier(norm)
        ) {
            return false
        }
        val phrases = listOf(
            "que hora es",
            "que hora son",
            "que hora tienes",
            "que hora tenemos",
            "que hora marca",
            "dime la hora",
            "me dices la hora",
            "sabes la hora",
            "tienes la hora",
            "hora actual",
            "hora del celular",
            "hora del telefono",
            "hora y fecha",
            "que dia es hoy",
            "que dia es",
            "que fecha es hoy",
            "que fecha es",
            "en que fecha estamos",
            "en que dia estamos",
            "fecha de hoy",
            "fecha actual",
            "cual es la fecha",
            "cual es la hora",
            "what time is it",
            "current time",
            "tell me the time",
            "what date is it",
            "what day is today",
            "what day is it",
            "today's date",
            "current date"
        )
        return phrases.any { it in norm }
    }

    private fun getDeviceTime(languageCode: String): PluginExecutionResult {
        val now = ZonedDateTime.now()
        val locale = when (languageCode.lowercase()) {
            "es" -> Locale("es", "ES")
            "fr" -> Locale.FRENCH
            "de" -> Locale.GERMAN
            "pt" -> Locale("pt", "BR")
            "it" -> Locale.ITALIAN
            "zh" -> Locale.SIMPLIFIED_CHINESE
            "ja" -> Locale.JAPANESE
            else -> Locale.getDefault()
        }
        val isEs = languageCode.lowercase().startsWith("es")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm", locale)
        val dateFmt = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM 'de' yyyy", locale)
        val dateFmtGeneric = DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy", locale)
        val timeStr = now.format(timeFmt)
        val dateStr = if (isEs) now.format(dateFmt) else now.format(dateFmtGeneric)
        val msg = if (isEs) {
            "Son las $timeStr ($dateStr, zona ${now.zone.id})."
        } else {
            "It is $timeStr ($dateStr, ${now.zone.id})."
        }
        return PluginExecutionResult(handled = true, message = msg, toolUsed = "TIME")
    }

    private fun handleConnectivity(openPanel: Boolean, isEs: Boolean): PluginExecutionResult {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = if (net != null) cm.getNetworkCapabilities(net) else null
        val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiHardwareEnabled = runCatching { wifiMgr?.isWifiEnabled }.getOrNull()

        val hasWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

        val statusText = when {
            hasWifi && hasCellular -> if (isEs) "Wi-Fi y Datos Móviles activos" else "Wi-Fi and Mobile Data active"
            hasWifi -> if (isEs) "Conectado por Wi-Fi" else "Connected via Wi-Fi"
            hasCellular -> if (isEs) "Conectado por Datos Móviles" else "Connected via Mobile Data"
            wifiHardwareEnabled == true -> if (isEs) "Wi-Fi encendido (sin conexión activa)" else "Wi-Fi is on (no active connection)"
            else -> if (isEs) "Sin conexión de Wi-Fi ni Datos Móviles activa" else "No active Wi-Fi or Mobile Data connection"
        } + if (caps != null) {
            if (validated) (if (isEs) " (con acceso a Internet)" else " (Internet verified)")
            else (if (isEs) " (sin validación de Internet)" else " (unvalidated)")
        } else ""

        if (openPanel) {
            val panelIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            } else {
                Intent(Settings.ACTION_WIRELESS_SETTINGS)
            }.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(panelIntent) }
            val msg = if (isEs) {
                "Estado actual: $statusText. Abriendo el panel de Wi-Fi y Datos Móviles para que ajustes la conexión."
            } else {
                "Current status: $statusText. Opening the Wi-Fi & Mobile Data panel so you can toggle it."
            }
            return PluginExecutionResult(
                handled = true,
                message = msg,
                toolUsed = "NETWORK",
                mediaAction = ChatMediaAction(
                    pluginButtons = listOf(ChatPluginButton(type = "NETWORK_PANEL"))
                )
            )
        }

        val msg = if (isEs) "Estado de red del celular: $statusText." else "Phone network status: $statusText."
        return PluginExecutionResult(
            handled = true,
            message = msg,
            toolUsed = "NETWORK",
            mediaAction = ChatMediaAction(
                pluginButtons = listOf(ChatPluginButton(type = "NETWORK_PANEL"))
            )
        )
    }

    private suspend fun getDeviceWeather(languageCode: String): PluginExecutionResult {
        val isEs = languageCode.lowercase().startsWith("es")
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasCoarse && !hasFine) {
            return PluginExecutionResult(
                handled = true,
                message = if (isEs) {
                    "Necesito el permiso de Ubicación para consultar el clima actual de tu zona. Actívalo en Modelos → Plugins → Super Permisos."
                } else {
                    "Location permission is required to check local weather. Grant it in Models → Plugins → Super Permissions."
                },
                toolUsed = "WEATHER"
            )
        }

        val location = resolveCoarseLocation()
            ?: return PluginExecutionResult(
                handled = true,
                message = if (isEs) {
                    "No pude obtener la ubicación actual del celular. Asegúrate de tener activada la Ubicación del teléfono."
                } else {
                    "Could not read the phone's current location. Make sure device Location is turned on."
                },
                toolUsed = "WEATHER"
            )

        if (!HybridModelRouter.isNetworkConnected(context)) {
            return PluginExecutionResult(
                handled = true,
                message = if (isEs) "El celular está sin conexión a Internet para consultar el clima actual."
                else "The phone is offline and cannot fetch live weather data.",
                toolUsed = "WEATHER"
            )
        }

        return withContext(Dispatchers.IO) {
            val url = String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m&timezone=auto",
                location.latitude,
                location.longitude
            )
            val req = Request.Builder().url(url).get().build()
            runCatching {
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val bodyStr = resp.body?.string().orEmpty()
                    val root = jsonParser.parseToJsonElement(bodyStr).jsonObject
                    val current = root["current"]?.jsonObject ?: error("No weather payload")
                    val temp = current["temperature_2m"]?.jsonPrimitive?.doubleOrNull
                    val feels = current["apparent_temperature"]?.jsonPrimitive?.doubleOrNull
                    val humidity = current["relative_humidity_2m"]?.jsonPrimitive?.intOrNull
                    val wind = current["wind_speed_10m"]?.jsonPrimitive?.doubleOrNull
                    val code = current["weather_code"]?.jsonPrimitive?.intOrNull ?: -1
                    val cond = describeWmoWeatherCode(code, isEs)
                    val msg = if (isEs) {
                        "Clima actual en tu ubicación: $cond, ${temp?.let { "%.1f°C".format(it) } ?: "--"} " +
                            "(sensación ${feels?.let { "%.1f°C".format(it) } ?: "--"}), " +
                            "humedad ${humidity ?: 0}%, viento ${wind?.let { "%.0f km/h".format(it) } ?: "--"}."
                    } else {
                        "Current weather at your location: $cond, ${temp?.let { "%.1f°C".format(it) } ?: "--"} " +
                            "(feels like ${feels?.let { "%.1f°C".format(it) } ?: "--"}), " +
                            "humidity ${humidity ?: 0}%, wind ${wind?.let { "%.0f km/h".format(it) } ?: "--"}."
                    }
                    PluginExecutionResult(handled = true, message = msg, toolUsed = "WEATHER")
                }
            }.getOrElse { err ->
                PluginExecutionResult(
                    handled = true,
                    message = if (isEs) "No se pudo consultar el clima ahora (${err.message})."
                    else "Could not fetch weather right now (${err.message}).",
                    toolUsed = "WEATHER"
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun resolveCoarseLocation(): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.GPS_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        val bestLast = providers.mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }

        if (bestLast != null && System.currentTimeMillis() - bestLast.time < 30 * 60 * 1000L) {
            return bestLast
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val activeProvider = providers.firstOrNull { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) }
            if (activeProvider != null) {
                val fresh = withTimeoutOrNull(5000L) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        val signal = CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        runCatching {
                            lm.getCurrentLocation(
                                activeProvider,
                                signal,
                                ContextCompat.getMainExecutor(context)
                            ) { loc ->
                                if (cont.isActive) cont.resume(loc)
                            }
                        }.onFailure {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
                if (fresh != null) return fresh
            }
        }
        return bestLast
    }

    private fun describeWmoWeatherCode(code: Int, isEs: Boolean): String = when (code) {
        0 -> if (isEs) "Cielo despejado" else "Clear sky"
        1, 2 -> if (isEs) "Parcialmente nublado" else "Partly cloudy"
        3 -> if (isEs) "Nublado" else "Overcast"
        45, 48 -> if (isEs) "Niebla" else "Foggy"
        51, 53, 55 -> if (isEs) "Llovizna" else "Drizzle"
        61, 63, 65 -> if (isEs) "Lluvia" else "Rain"
        71, 73, 75 -> if (isEs) "Nieve" else "Snow"
        80, 81, 82 -> if (isEs) "Chubascos" else "Rain showers"
        95, 96, 99 -> if (isEs) "Tormenta eléctrica" else "Thunderstorm"
        else -> if (isEs) "Condición variable" else "Variable conditions"
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024f)
        else -> "$bytes B"
    }

    private fun normalize(input: String): String = MediaSearchHelper.normalize(input)
}
