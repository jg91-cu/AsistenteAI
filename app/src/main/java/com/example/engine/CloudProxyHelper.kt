package com.example.engine

import com.example.BuildConfig
import okhttp3.Request
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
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
        "api.moonshot.cn",
        "api.siliconflow.cn",
        "api.siliconflow.com"
    )

    private val detectedGeoBlockedHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()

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
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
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
}
