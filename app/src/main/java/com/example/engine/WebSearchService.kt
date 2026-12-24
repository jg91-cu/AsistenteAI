package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.TimeUnit

data class WebSearchResult(
    val title: String,
    val snippet: String,
    val url: String
)

object WebSearchLogic {
    private val json = Json { ignoreUnknownKeys = true }

    private val ddgResultBlockRegex = Regex(
        """<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val ddgSnippetRegex = Regex(
        """class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</(?:a|div|span)>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val multiSpaceRegex = Regex("""\s+""")
    private val recentYearRegex = Regex("""\b(202[5-9]|203\d)\b""")

    private val webTriggerPhrases = listOf(
        "busca en internet",
        "buscar en internet",
        "busca en google",
        "buscar en google",
        "busca en la web",
        "buscar en la web",
        "en internet",
        "ultimas noticias",
        "ultima noticia",
        "noticias de",
        "noticia de",
        "noticias hoy",
        "ultima version",
        "version actual",
        "precio actual",
        "precio de",
        "cuanto cuesta",
        "cuanto vale",
        "cotizacion",
        "tasa de cambio",
        "tipo de cambio",
        "como esta el dolar",
        "a cuanto esta el dolar",
        "a cuanto esta el euro",
        "a cuanto esta el",
        "clima en",
        "tiempo en",
        "pronostico del tiempo",
        "va a llover",
        "temperatura en",
        "quien gano",
        "resultado del partido",
        "resultados de",
        "marcador de",
        "cuando juega",
        "cuando sale",
        "fecha de estreno",
        "hoy en",
        "actualmente",
        "al dia de hoy",
        "esta semana",
        "este mes",
        "en vivo",
        "search the web",
        "search online",
        "look up",
        "latest news",
        "latest version",
        "current price",
        "exchange rate",
        "weather in",
        "forecast for",
        "who won",
        "score of",
        "right now",
        "today's"
    )

    private val nonWebCodeTerms = listOf(
        "kotlin", "python", "javascript", "typescript", "stacktrace",
        "compile", "regex", "sql ", "compose", "refactor"
    )

    fun needsWebSearch(prompt: String): Boolean {
        val norm = normalize(prompt)
        if (norm.length < 6) return false
        if (norm in setOf("hola", "buenos dias", "buenas tardes", "buenas noches", "gracias", "ok", "hello", "hi", "thanks")) {
            return false
        }
        val explicitSearchRequest = norm.contains("busca en internet") ||
            norm.contains("buscar en internet") ||
            norm.contains("busca en google") ||
            norm.contains("buscar en google") ||
            norm.contains("busca en la web") ||
            norm.contains("buscar en la web") ||
            norm.contains("search the web") ||
            norm.contains("search online")
        if (!explicitSearchRequest && nonWebCodeTerms.any { it in norm }) {
            return false
        }
        if (webTriggerPhrases.any { it in norm }) return true
        if (recentYearRegex.containsMatchIn(norm) &&
            (norm.contains("?") || norm.contains("cual") || norm.contains("quien") ||
                norm.contains("cuanto") || norm.contains("que ") || norm.contains("when") ||
                norm.contains("what") || norm.contains("who") || norm.contains("how much"))
        ) {
            return true
        }
        return false
    }

    fun parseDuckDuckGoHtml(html: String, maxResults: Int = 4): List<WebSearchResult> {
        if (html.isBlank()) return emptyList()
        val matches = ddgResultBlockRegex.findAll(html).toList()
        if (matches.isEmpty()) return emptyList()
        val snippets = ddgSnippetRegex.findAll(html).map { cleanHtml(it.groupValues[1]) }.toList()

        return matches.take(maxResults).mapIndexedNotNull { idx, match ->
            val rawHref = match.groupValues[1]
            val title = cleanHtml(match.groupValues[2])
            val url = unwrapDuckDuckGoUrl(rawHref)
            val snippet = snippets.getOrNull(idx).orEmpty()
            if (title.isBlank() || url.isBlank()) null
            else WebSearchResult(title = title, snippet = snippet, url = url)
        }
    }

    fun parseDuckDuckGoInstantJson(rawJson: String, maxResults: Int = 3): List<WebSearchResult> {
        if (rawJson.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val out = mutableListOf<WebSearchResult>()

        val abstractText = root["AbstractText"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val abstractUrl = root["AbstractURL"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val heading = root["Heading"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        if (abstractText.isNotBlank()) {
            out += WebSearchResult(
                title = heading.ifBlank { "Resumen" },
                snippet = abstractText.take(320),
                url = abstractUrl
            )
        }

        val topics = root["RelatedTopics"]?.jsonArray.orEmpty()
        for (el in topics) {
            if (out.size >= maxResults) break
            val obj = runCatching { el.jsonObject }.getOrNull() ?: continue
            val text = obj["Text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val firstUrl = obj["FirstURL"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            if (text.isNotBlank()) {
                out += WebSearchResult(
                    title = text.substringBefore(" - ").take(80),
                    snippet = text.take(260),
                    url = firstUrl
                )
            }
        }
        return out
    }

    fun parseWikipediaSearchJson(rawJson: String, lang: String = "es", maxResults: Int = 3): List<WebSearchResult> {
        if (rawJson.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val items = root["query"]?.jsonObject?.get("search")?.jsonArray ?: return emptyList()
        val hostLang = if (lang.startsWith("en", ignoreCase = true)) "en" else "es"
        return items.take(maxResults).mapNotNull { el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
            val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val snippet = cleanHtml(obj["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty())
            if (title.isBlank() || snippet.isBlank()) null
            else {
                val slug = title.replace(' ', '_')
                WebSearchResult(
                    title = title,
                    snippet = snippet.take(300),
                    url = "https://$hostLang.wikipedia.org/wiki/$slug"
                )
            }
        }
    }

    fun formatResultsForPrompt(
        query: String,
        results: List<WebSearchResult>,
        todayIso: String
    ): String {
        if (results.isEmpty()) return ""
        val sb = StringBuilder()
        sb.appendLine("[WEB_SEARCH_RESULTS | Date: $todayIso | Query: ${query.take(120)}]")
        sb.appendLine("Usa estos resultados recientes de internet para responder con precisión y brevedad. Cita brevemente la fuente o enlace si resulta útil. Si los resultados no contienen la respuesta exacta, dilo con honestidad.")
        results.take(4).forEachIndexed { idx, r ->
            sb.appendLine("${idx + 1}. ${r.title}")
            if (r.snippet.isNotBlank()) sb.appendLine("   ${r.snippet.take(280)}")
            if (r.url.isNotBlank()) sb.appendLine("   Fuente: ${r.url}")
        }
        sb.append("[/WEB_SEARCH_RESULTS]")
        return sb.toString().take(1500)
    }

    private fun unwrapDuckDuckGoUrl(rawHref: String): String {
        val decodedHref = decodeEntities(rawHref).trim()
        val normalized = if (decodedHref.startsWith("//")) "https:$decodedHref" else decodedHref
        val uddgIndex = normalized.indexOf("uddg=")
        if (uddgIndex >= 0) {
            val encoded = normalized.substring(uddgIndex + 5).substringBefore('&')
            return runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(normalized)
        }
        return normalized
    }

    private fun cleanHtml(raw: String): String {
        if (raw.isBlank()) return ""
        val stripped = htmlTagRegex.replace(raw, " ")
        return multiSpaceRegex.replace(decodeEntities(stripped), " ").trim()
    }

    private fun decodeEntities(text: String): String {
        return text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&#x27;", "'")
            .replace("&#x2F;", "/")
    }

    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return multiSpaceRegex.replace(
            decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").lowercase(),
            " "
        ).trim()
    }
}

class WebSearchService(baseClient: OkHttpClient) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    private val userAgent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    suspend fun search(
        query: String,
        languageCode: String = "es",
        maxResults: Int = 4
    ): List<WebSearchResult> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim().take(180)
        if (cleanQuery.isBlank()) return@withContext emptyList()
        val encoded = runCatching { URLEncoder.encode(cleanQuery, "UTF-8") }.getOrNull()
            ?: return@withContext emptyList()

        val collected = mutableListOf<WebSearchResult>()

        // 1. Primary: DuckDuckGo HTML web search (no API key required)
        runCatching {
            val req = Request.Builder()
                .url("https://html.duckduckgo.com/html/?q=$encoded")
                .header("User-Agent", userAgent)
                .header("Accept-Language", if (languageCode.startsWith("en", true)) "en-US,en;q=0.9" else "es-ES,es;q=0.9,en;q=0.7")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    collected += WebSearchLogic.parseDuckDuckGoHtml(body, maxResults)
                }
            }
        }

        // 2. Secondary: DuckDuckGo Instant Answer API
        if (collected.size < 2) {
            runCatching {
                val req = Request.Builder()
                    .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
                    .header("User-Agent", userAgent)
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        collected += WebSearchLogic.parseDuckDuckGoInstantJson(body, maxResults)
                    }
                }
            }
        }

        // 3. Fallback: Wikipedia search API (localized)
        if (collected.isEmpty()) {
            val wikiLang = if (languageCode.startsWith("en", true)) "en" else "es"
            runCatching {
                val req = Request.Builder()
                    .url("https://$wikiLang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=3&utf8=&format=json")
                    .header("User-Agent", "AsistenteAI-Android/1.0")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        collected += WebSearchLogic.parseWikipediaSearchJson(body, wikiLang, 3)
                    }
                }
            }
        }

        collected
            .distinctBy { it.url.ifBlank { it.title } }
            .take(maxResults)
    }
}
