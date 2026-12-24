package com.example.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min

@Serializable
data class MediaFileMatch(
    val id: String,
    val name: String,
    val uriString: String,
    val mimeType: String,
    val isVideo: Boolean,
    val source: String,
    val sizeBytes: Long = 0L
)

@Serializable
data class ChatPluginButton(
    val type: String,
    val label: String = "",
    val arg: String = ""
)

@Serializable
data class ChatMediaAction(
    val query: String = "",
    val matches: List<MediaFileMatch> = emptyList(),
    val showYouTubePrompt: Boolean = false,
    val pluginButtons: List<ChatPluginButton> = emptyList()
)

enum class TorchCommand {
    ON, OFF, TOGGLE
}

data class YouTubeCandidate(
    val videoId: String,
    val title: String,
    val viewCount: Long,
    val isLive: Boolean = false
)

object MediaSearchHelper {
    private val jsonParser = Json { ignoreUnknownKeys = true }

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "m4a", "wav", "flac", "ogg", "opus", "aac", "wma", "amr", "3gp", "mid"
    )
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "wmv", "flv", "m4v", "3gpp", "mpeg", "mpg", "ts"
    )

    private val QUERY_STOP_WORDS = setOf(
        "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "en", "mi", "mis",
        "the", "a", "an", "of", "in", "my", "on", "to", "y", "and"
    )

    fun normalize(input: String): String {
        val decomposed = Normalizer.normalize(input.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Parses natural Spanish & English flashlight commands including infinitives
     * ("encender linterna", "apagar linterna"), imperatives ("enciende", "prende"),
     * and bare toggle requests ("linterna", "toggle flashlight").
     */
    fun parseTorchCommand(rawInput: String): TorchCommand? {
        val norm = normalize(rawInput)
        if (norm.isBlank()) return null

        val turnOffRegex = Regex("""\b(apaga|apagar|apagame|apagala|desactiva|desactivar|desactivame|quita|quitar|cierra|cerrar|turn off|switch off|disable|off)\b""")
        val turnOnRegex = Regex("""\b(enciende|encender|encendeme|enciendela|prende|prender|prendeme|prendela|activa|activar|activame|pon|poner|ponme|abre|abrir|turn on|switch on|enable|on)\b""")
        val hasOff = turnOffRegex.containsMatchIn(norm)
        val hasOn = turnOnRegex.containsMatchIn(norm)

        val mentionsFlashWord = norm.contains("linterna") || norm.contains("flashlight") ||
            norm.contains("torch") || (norm.contains("flash") && !norm.contains("flashcard"))
        val mentionsPhoneLight = (norm.contains("luz") || norm.contains("light")) &&
            (hasOn || hasOff || norm.contains("telefono") || norm.contains("celular") ||
                norm.contains("movil") || norm.contains("phone") || norm.contains("trasera"))

        if (!mentionsFlashWord && !mentionsPhoneLight) return null
        // Avoid matching unrelated long questions about what a flashlight is
        val isQuestion = Regex("""^(que es|como funciona|para que sirve|what is|how does)\b""").containsMatchIn(norm)
        if (isQuestion) return null

        return when {
            hasOff -> TorchCommand.OFF
            hasOn -> TorchCommand.ON
            norm in setOf("linterna", "la linterna", "flash", "el flash", "flashlight", "the flashlight", "torch", "the torch") ||
                norm.contains("alterna") || norm.contains("cambia") || norm.contains("toggle") -> TorchCommand.TOGGLE
            else -> null
        }
    }

    fun isAudioFile(name: String, mimeType: String): Boolean {
        val mime = mimeType.lowercase(Locale.ROOT)
        if (mime.startsWith("audio/")) return true
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in AUDIO_EXTENSIONS
    }

    fun isVideoFile(name: String, mimeType: String): Boolean {
        val mime = mimeType.lowercase(Locale.ROOT)
        if (mime.startsWith("video/")) return true
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in VIDEO_EXTENSIONS
    }

    fun inferMimeType(name: String, mimeType: String, isVideo: Boolean): String {
        if (mimeType.startsWith("audio/") || mimeType.startsWith("video/")) return mimeType
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "ogg", "opus" -> "audio/ogg"
            "aac" -> "audio/aac"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            else -> if (isVideo) "video/*" else "audio/*"
        }
    }

    /**
     * Scores how well a local media filename/title matches the user's query (0 = no match).
     * Accent-insensitive, handles single-word and multi-word queries, and allows light typos.
     */
    fun mediaMatchScore(fileNameOrTitle: String, query: String): Int {
        val baseTitle = fileNameOrTitle.substringBeforeLast('.')
        val normTitle = normalize(baseTitle.ifBlank { fileNameOrTitle })
        val normQuery = normalize(query)
        if (normTitle.isBlank() || normQuery.isBlank()) return 0

        if (normTitle == normQuery) return 1000
        if (normTitle.contains(normQuery)) {
            return if (normTitle.startsWith(normQuery)) 850 else 720
        }

        val queryTokens = tokenizeMeaningful(normQuery)
        val titleTokens = normTitle.split(' ').filter { it.isNotBlank() }
        if (queryTokens.isEmpty() || titleTokens.isEmpty()) return 0

        var matchedCount = 0
        var tokenScoreSum = 0
        for (qt in queryTokens) {
            var bestForToken = 0
            for (tt in titleTokens) {
                val score = when {
                    tt == qt -> 120
                    tt.contains(qt) && qt.length >= 3 -> 95
                    qt.contains(tt) && tt.length >= 4 -> 75
                    isFuzzyTokenMatch(qt, tt) -> 65
                    else -> 0
                }
                if (score > bestForToken) bestForToken = score
            }
            if (bestForToken > 0) {
                matchedCount++
                tokenScoreSum += bestForToken
            }
        }

        if (matchedCount == 0) return 0
        // Single-token queries must match that token. Multi-token queries need at least half (or all if 2).
        val required = when (queryTokens.size) {
            1 -> 1
            2 -> 2
            else -> (queryTokens.size + 1) / 2
        }
        if (matchedCount < required) return 0
        return tokenScoreSum + (matchedCount * 40) - (if (matchedCount < queryTokens.size) 50 else 0)
    }

    fun matchesMediaQuery(fileNameOrTitle: String, query: String): Boolean {
        return mediaMatchScore(fileNameOrTitle, query) > 0
    }

    private fun tokenizeMeaningful(norm: String): List<String> {
        val raw = norm.split(' ').filter { it.isNotBlank() }
        val filtered = raw.filter { it !in QUERY_STOP_WORDS }
        return if (filtered.isNotEmpty()) filtered else raw
    }

    private fun isFuzzyTokenMatch(a: String, b: String): Boolean {
        if (a.length < 4 || b.length < 4) return false
        val maxDist = if (min(a.length, b.length) >= 7) 2 else 1
        if (abs(a.length - b.length) > maxDist) return false
        return levenshtein(a, b) <= maxDist
    }

    private fun levenshtein(a: String, b: String): Int {
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            for (j in 0..b.length) prev[j] = curr[j]
        }
        return prev[b.length]
    }

    /**
     * Parses short affirmative follow-up replies (e.g., "sí", "si", "claro", "dale", "yes", "ok").
     */
    fun isAffirmativeReply(rawInput: String): Boolean {
        val norm = normalize(rawInput)
        if (norm.isBlank() || norm.length > 36) return false
        val exactAffirmatives = setOf(
            "si", "sii", "siii", "sip", "claro", "vale", "dale", "ok", "okay", "okey",
            "por favor", "si por favor", "claro que si", "si buscalo", "buscalo", "buscala",
            "si buscar", "buscar", "buscarlo", "buscar en youtube", "abre youtube", "abrir youtube",
            "abrelo", "abrela", "ponlo", "ponla", "hazlo", "de acuerdo", "perfecto", "adelante",
            "yes", "yeah", "yep", "sure", "please", "yes please", "search it", "open youtube",
            "go ahead", "do it"
        )
        if (norm in exactAffirmatives) return true
        return Regex("""^(?:si|claro|dale|yes|sure)\s+(?:por favor|buscalo|buscala|en youtube|abre youtube|open youtube|please)$""")
            .matches(norm)
    }

    /**
     * Parses short negative follow-up replies to clear pending prompts.
     */
    fun isNegativeReply(rawInput: String): Boolean {
        val norm = normalize(rawInput)
        if (norm.isBlank() || norm.length > 24) return false
        return norm in setOf("no", "nope", "no gracias", "no thanks", "cancelar", "cancel", "dejalo", "nada", "olvidalo")
    }

    /**
     * Parses user selection from a numbered list of local media matches.
     * Supports "1", "el 2", "la primera", "el segundo", etc. (returns 0-based index).
     */
    fun parseSelectionIndex(rawInput: String, count: Int): Int? {
        if (count <= 0) return null
        val norm = normalize(rawInput)
        if (norm.isBlank() || norm.length > 32) return null

        val wordToIndex = mapOf(
            "uno" to 0, "primero" to 0, "primera" to 0, "first" to 0, "one" to 0,
            "dos" to 1, "segundo" to 1, "segunda" to 1, "second" to 1, "two" to 1,
            "tres" to 2, "tercero" to 2, "tercera" to 2, "third" to 2, "three" to 2,
            "cuatro" to 3, "cuarto" to 3, "cuarta" to 3, "fourth" to 3, "four" to 3,
            "cinco" to 4, "quinto" to 4, "quinta" to 4, "fifth" to 4, "five" to 4,
            "seis" to 5, "sexto" to 5, "sexta" to 5, "sixth" to 5, "six" to 5
        )
        val stripped = norm
            .replace(Regex("""^(?:el|la|los|opcion|option|numero|number|reproduce|reproducir|pon|ponme|play|abre|abrir)\s+"""), "")
            .trim()
        wordToIndex[stripped]?.let { idx ->
            if (idx in 0 until count) return idx
        }
        Regex("""^(\d{1,2})$""").find(stripped)?.let { m ->
            val oneBased = m.groupValues[1].toIntOrNull() ?: return null
            val idx = oneBased - 1
            if (idx in 0 until count) return idx
        }
        if (stripped in setOf("ultimo", "ultima", "last")) return count - 1
        return null
    }

    /**
     * Resolves which pending media match the user picked via index or title phrase.
     */
    fun findSelectedMediaMatch(rawInput: String, matches: List<MediaFileMatch>): MediaFileMatch? {
        if (matches.isEmpty()) return null
        parseSelectionIndex(rawInput, matches.size)?.let { return matches[it] }

        val norm = normalize(rawInput)
            .replace(Regex("""^(?:el|la|quiero|reproduce|reproducir|pon|ponme|play|abre|abrir|escuchar)\s+"""), "")
            .trim()
        if (norm.length < 3 || norm.length > 60) return null

        val scored = matches.map { match ->
            match to mediaMatchScore(match.name, norm)
        }.filter { it.second >= 95 }
            .sortedByDescending { it.second }
        return scored.firstOrNull()?.first
    }

    /**
     * Parses YouTube view counts across English and Spanish formats:
     * e.g. "1,234,567 views", "1.2M views", "2,4 M de visualizaciones", "850 mil vistas", "450K".
     */
    fun parseYouTubeViewCount(raw: String): Long {
        if (raw.isBlank()) return 0L
        val norm = normalize(raw)
            .replace("de visualizaciones", "")
            .replace("visualizaciones", "")
            .replace("reproducciones", "")
            .replace("vistas", "")
            .replace("views", "")
            .replace("view", "")
            .trim()
        if (norm.isBlank()) return 0L

        val rawLower = raw.lowercase(Locale.ROOT)
        // Check abbreviated multiplier formats (preserve decimal separator from rawLower)
        val abbrRegex = Regex("""(\d+(?:[.,]\d+)?)\s*(b|bn|billon|billones|m|mm|millon|millones|k|mil)\b""")
        val abbrMatch = abbrRegex.find(rawLower)
        if (abbrMatch != null) {
            val numStr = abbrMatch.groupValues[1].replace(',', '.')
            val base = numStr.toDoubleOrNull() ?: 0.0
            val suffix = abbrMatch.groupValues[2]
            val mult = when (suffix) {
                "b", "bn", "billon", "billones" -> 1_000_000_000.0
                "m", "mm", "millon", "millones" -> 1_000_000.0
                "k", "mil" -> 1_000.0
                else -> 1.0
            }
            return (base * mult).toLong()
        }

        // Plain integer with optional thousands separators ("," or "." or space)
        val digitsOnly = Regex("""\d[\d.,\s]*""").find(raw)?.value
            ?.replace(Regex("""[.,\s]"""), "")
            ?.toLongOrNull()
        return digitsOnly ?: 0L
    }

    /**
     * Extracts YouTube search candidates from YouTube results HTML (`ytInitialData`)
     * and returns the best-matching `videoId` favoring accurate title match + high views.
     */
    fun parseAndRankYouTubeCandidates(html: String, query: String): String? {
        val candidates = extractYouTubeCandidates(html)
        return rankYouTubeCandidates(candidates, query)?.videoId
    }

    fun rankYouTubeCandidates(candidates: List<YouTubeCandidate>, query: String): YouTubeCandidate? {
        if (candidates.isEmpty()) return null
        val normQuery = normalize(query)
        val queryTokens = tokenizeMeaningful(normQuery)

        return candidates
            .filter { it.videoId.matches(Regex("""^[A-Za-z0-9_-]{6,20}$""")) && it.title.isNotBlank() }
            .maxByOrNull { cand ->
                val normTitle = normalize(cand.title)
                val titleScore = when {
                    normTitle == normQuery -> 600.0
                    normTitle.contains(normQuery) -> 420.0
                    else -> {
                        val titleTokens = normTitle.split(' ').filter { it.isNotBlank() }.toSet()
                        if (queryTokens.isEmpty()) 0.0
                        else {
                            val hits = queryTokens.count { qt ->
                                titleTokens.any { tt -> tt == qt || tt.contains(qt) || isFuzzyTokenMatch(qt, tt) }
                            }
                            (hits.toDouble() / queryTokens.size.toDouble()) * 360.0
                        }
                    }
                }
                // Strong view count tie-breaker/boost so popular official versions win among good matches.
                val viewBoost = if (cand.viewCount > 0L) log10(cand.viewCount.toDouble() + 1.0) * 32.0 else 0.0
                val officialBoost = if (
                    normTitle.contains("official") || normTitle.contains("oficial") ||
                    normTitle.contains("video oficial") || normTitle.contains("audio")
                ) 22.0 else 0.0
                val livePenalty = if (cand.isLive) -80.0 else 0.0
                val coverPenalty = if (
                    (normTitle.contains("karaoke") && !normQuery.contains("karaoke")) ||
                    (normTitle.contains("tutorial") && !normQuery.contains("tutorial")) ||
                    (normTitle.contains("reaction") && !normQuery.contains("reaction")) ||
                    (normTitle.contains("reaccion") && !normQuery.contains("reaccion"))
                ) -140.0 else 0.0
                titleScore + viewBoost + officialBoost + livePenalty + coverPenalty
            }
    }

    internal fun extractYouTubeCandidates(html: String): List<YouTubeCandidate> {
        val jsonText = extractYtInitialDataJson(html) ?: return emptyList()
        val root = runCatching { jsonParser.parseToJsonElement(jsonText) }.getOrNull() ?: return emptyList()
        val results = mutableListOf<YouTubeCandidate>()
        collectVideoRenderers(root, results)
        return results.distinctBy { it.videoId }
    }

    private fun extractYtInitialDataJson(html: String): String? {
        val markers = listOf(
            "var ytInitialData = ",
            "window[\"ytInitialData\"] = ",
            "ytInitialData = "
        )
        for (marker in markers) {
            val idx = html.indexOf(marker)
            if (idx < 0) continue
            val start = html.indexOf('{', idx + marker.length)
            if (start < 0) continue
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until html.length) {
                val c = html[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                return html.substring(start, i + 1)
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    private fun collectVideoRenderers(element: JsonElement, out: MutableList<YouTubeCandidate>) {
        if (out.size >= 30) return
        when (element) {
            is JsonObject -> {
                val vr = element["videoRenderer"] as? JsonObject
                if (vr != null) {
                    val videoId = vr["videoId"]?.jsonPrimitive?.content.orEmpty()
                    val title = vr["title"]?.jsonObject?.get("runs")?.jsonArray
                        ?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
                        ?: vr["title"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.content
                        ?: ""
                    val viewRaw = vr["viewCountText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.content
                        ?: vr["viewCountText"]?.jsonObject?.get("runs")?.jsonArray
                            ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.content.orEmpty() }
                        ?: vr["shortViewCountText"]?.jsonObject?.get("simpleText")?.jsonPrimitive?.content
                        ?: ""
                    val isLive = viewRaw.lowercase(Locale.ROOT).let {
                        it.contains("watching") || it.contains("viendo") || it.contains("en directo")
                    }
                    if (videoId.isNotBlank() && title.isNotBlank()) {
                        out.add(
                            YouTubeCandidate(
                                videoId = videoId,
                                title = title,
                                viewCount = parseYouTubeViewCount(viewRaw),
                                isLive = isLive
                            )
                        )
                    }
                } else {
                    for ((_, value) in element) {
                        collectVideoRenderers(value, out)
                        if (out.size >= 30) return
                    }
                }
            }
            is JsonArray -> {
                for (item in element) {
                    collectVideoRenderers(item, out)
                    if (out.size >= 30) return
                }
            }
            else -> Unit
        }
    }
}
