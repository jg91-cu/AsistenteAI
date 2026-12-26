package com.example.engine

import com.example.BuildConfig
import okhttp3.Request
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object CloudProxyHelper {
    const val HEADER_TARGET = "X-Proxy-Target"
    const val HEADER_TIMESTAMP = "X-Proxy-Timestamp"
    const val HEADER_SIGNATURE = "X-Proxy-Signature"

    /**
     * Providers that commonly restrict access in Cuba and other sanctioned/limited regions.
     * Requests to these hosts go through the configured Cloudflare Worker automatically.
     */
    val geoRestrictedHosts: Set<String> = setOf(
        "api.openai.com",
        "api.anthropic.com",
        "generativelanguage.googleapis.com",
        "openrouter.ai",
        "api.groq.com",
        "api.mistral.ai",
        "api.x.ai",
        "api.cohere.com",
        "api.perplexity.ai",
        "api.together.xyz",
        "api.fireworks.ai",
        "api.cerebras.ai"
    )

    /**
     * Full allowlist matching cloudflare-worker/worker.js.
     * Includes providers that normally work directly (e.g. DeepSeek, Kimi) so automatic
     * fallback can kick in if a regional block error is ever returned.
     */
    val allowedHosts: Set<String> = geoRestrictedHosts + setOf(
        "api.deepseek.com",
        "api.moonshot.ai",
        "api.moonshot.cn",
        "api.siliconflow.cn",
        "api.siliconflow.com",
        "image.pollinations.ai"
    )

    private val detectedGeoBlockedHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val serverClockOffsetMs = AtomicLong(0L)
    private val serverTimeJsonRegex = Regex(""""serverTimeSec"\s*:\s*(\d{9,12})""")
    private val expiredTimestampIndicators: List<String> = listOf(
        "marca de tiempo",
        "timestamp",
        "expirada",
        "expired",
        "clock skew"
    )

    private val geoBlockIndicators: List<String> = listOf(
        "unsupported_country",
        "unsupported_country_region_territory",
        "country, region, or territory",
        "country not supported",
        "region not supported",
        "location is not supported",
        "user location is not supported",
        "not available in your country",
        "not available in your region",
        "not supported in your country",
        "not supported in your region",
        "geo_blocked",
        "geoblocked",
        "geo-blocked",
        "restricted country",
        "restricted region",
        "sanctioned",
        "embargo",
        "blocked in your country",
        "blocked in your region"
    )

    fun isConfigured(
        workerUrl: String = BuildConfig.PROXY_WORKER_URL,
        appSecret: String = BuildConfig.PROXY_APP_SECRET
    ): Boolean {
        val cleanUrl = workerUrl.trim().trimEnd('/')
        if (!cleanUrl.startsWith("https://", ignoreCase = true)) return false
        val host = runCatching { URI(cleanUrl).host?.lowercase().orEmpty() }.getOrDefault("")
        return host.isNotBlank() && appSecret.isNotBlank()
    }

    fun isAllowedHost(targetUrl: String): Boolean {
        val uri = runCatching { URI(targetUrl) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.userInfo.isNullOrEmpty()) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase().orEmpty()
        return host in allowedHosts
    }

    fun shouldAutoUseProxy(
        targetUrl: String,
        workerUrl: String = BuildConfig.PROXY_WORKER_URL,
        appSecret: String = BuildConfig.PROXY_APP_SECRET,
        detectedBlockedOverride: Set<String> = detectedGeoBlockedHosts
    ): Boolean {
        if (!isConfigured(workerUrl, appSecret)) return false
        if (!isAllowedHost(targetUrl)) return false
        val host = runCatching { URI(targetUrl).host?.lowercase().orEmpty() }.getOrDefault("")
        return host in geoRestrictedHosts || host in detectedBlockedOverride
    }

    fun shouldUseProxy(
        targetUrl: String,
        proxyEnabled: Boolean,
        workerUrl: String = BuildConfig.PROXY_WORKER_URL,
        appSecret: String = BuildConfig.PROXY_APP_SECRET
    ): Boolean {
        if (!proxyEnabled || !isConfigured(workerUrl, appSecret)) return false
        return isAllowedHost(targetUrl)
    }

    fun isGeoBlockedError(statusCode: Int, errorBody: String): Boolean {
        if (statusCode == 451) return true
        if (statusCode != 403) return false
        val lower = errorBody.lowercase()
        return geoBlockIndicators.any { it in lower }
    }

    fun markHostGeoBlocked(host: String) {
        val clean = host.trim().lowercase()
        if (clean in allowedHosts) {
            detectedGeoBlockedHosts.add(clean)
        }
    }

    fun clearDetectedGeoBlocksForTesting() {
        detectedGeoBlockedHosts.clear()
    }

    fun isHostMarkedGeoBlocked(host: String): Boolean {
        return host.trim().lowercase() in detectedGeoBlockedHosts
    }

    fun getClockOffsetSeconds(): Long = serverClockOffsetMs.get() / 1000L

    fun clearClockOffsetForTesting() {
        serverClockOffsetMs.set(0L)
    }

    fun adjustedEpochSec(localNowMs: Long = System.currentTimeMillis()): Long {
        return (localNowMs + serverClockOffsetMs.get()) / 1000L
    }

    fun calibrateClockFromServerEpochSec(
        serverTimeSec: Long,
        localNowMs: Long = System.currentTimeMillis()
    ): Boolean {
        // Sanity check: ignore clearly bogus timestamps (outside 2020..2100)
        if (serverTimeSec !in 1_577_836_800L..4_102_444_800L) return false
        val newOffsetMs = (serverTimeSec * 1000L) - localNowMs
        serverClockOffsetMs.set(newOffsetMs)
        return true
    }

    fun calibrateClockFromDateHeader(
        dateHeader: String?,
        localNowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val raw = dateHeader?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val parsedMs = parseHttpDateMs(raw) ?: return false
        return calibrateClockFromServerEpochSec(parsedMs / 1000L, localNowMs)
    }

    fun calibrateClockFromResponse(
        dateHeader: String?,
        serverTimeHeader: String? = null,
        responseBody: String? = null,
        localNowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val fromHeaderSec = serverTimeHeader?.trim()?.toLongOrNull()
        if (fromHeaderSec != null && calibrateClockFromServerEpochSec(fromHeaderSec, localNowMs)) {
            return true
        }
        if (!responseBody.isNullOrBlank()) {
            val fromBodySec = serverTimeJsonRegex.find(responseBody)?.groupValues?.getOrNull(1)?.toLongOrNull()
            if (fromBodySec != null && calibrateClockFromServerEpochSec(fromBodySec, localNowMs)) {
                return true
            }
        }
        return calibrateClockFromDateHeader(dateHeader, localNowMs)
    }

    fun isExpiredTimestampError(statusCode: Int, errorBody: String): Boolean {
        if (statusCode != 401) return false
        val lower = errorBody.lowercase()
        return expiredTimestampIndicators.any { it in lower }
    }

    private fun parseHttpDateMs(headerValue: String): Long? {
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy"
        )
        for (pattern in patterns) {
            val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val parsed = runCatching { sdf.parse(headerValue)?.time }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    fun computeSignature(
        secret: String,
        timestampSec: Long,
        method: String,
        targetUrl: String
    ): String {
        val message = "$timestampSec:${method.uppercase()}:$targetUrl"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val hex = (b.toInt() and 0xFF).toString(16)
                if (hex.length == 1) append('0')
                append(hex)
            }
        }
    }

    fun rewriteRequest(
        request: Request,
        proxyEnabled: Boolean,
        workerUrl: String = BuildConfig.PROXY_WORKER_URL,
        appSecret: String = BuildConfig.PROXY_APP_SECRET,
        nowEpochSec: Long = adjustedEpochSec()
    ): Request {
        val targetUrl = request.url.toString()
        if (!shouldUseProxy(targetUrl, proxyEnabled, workerUrl, appSecret)) {
            return request
        }
        val cleanWorkerUrl = workerUrl.trim().trimEnd('/')
        val method = request.method.uppercase()
        val signature = computeSignature(appSecret.trim(), nowEpochSec, method, targetUrl)
        return request.newBuilder()
            .url(cleanWorkerUrl)
            .header(HEADER_TARGET, targetUrl)
            .header(HEADER_TIMESTAMP, nowEpochSec.toString())
            .header(HEADER_SIGNATURE, signature)
            .build()
    }

    /**
     * Builds an HMAC-SHA256 signed POST request targeting a route directly on the
     * configured Cloudflare Worker (e.g. `/image` backed by free Workers AI).
     */
    fun buildSignedWorkerPostRequest(
        path: String,
        body: okhttp3.RequestBody,
        workerUrl: String = BuildConfig.PROXY_WORKER_URL,
        appSecret: String = BuildConfig.PROXY_APP_SECRET,
        nowEpochSec: Long = adjustedEpochSec()
    ): Request? {
        if (!isConfigured(workerUrl, appSecret)) return null
        val cleanWorkerUrl = workerUrl.trim().trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val signature = computeSignature(appSecret.trim(), nowEpochSec, "POST", cleanPath)
        return Request.Builder()
            .url("$cleanWorkerUrl$cleanPath")
            .header(HEADER_TARGET, cleanPath)
            .header(HEADER_TIMESTAMP, nowEpochSec.toString())
            .header(HEADER_SIGNATURE, signature)
            .post(body)
            .build()
    }
}
