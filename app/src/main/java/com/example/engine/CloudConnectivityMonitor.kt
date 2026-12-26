package com.example.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.BuildConfig
import com.example.data.local.CloudProviderEntity
import com.example.data.local.CloudProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

data class CloudConnectionStatus(
    val isReachable: Boolean? = null,
    val isChecking: Boolean = false,
    val sourceLabel: String = "Comprobando...",
    val lastCheckedAtMs: Long = 0L
)

object CloudProbeLogic {
    const val CLOUDFLARE_TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace"
    const val REACHABLE_TTL_MS = 60_000L
    const val UNREACHABLE_TTL_MS = 15_000L

    fun buildWorkerHealthUrl(workerUrl: String = BuildConfig.PROXY_WORKER_URL): String? {
        val clean = workerUrl.trim().trimEnd('/')
        if (!clean.startsWith("https://", ignoreCase = true)) return null
        val host = runCatching { URI(clean).host?.lowercase().orEmpty() }.getOrDefault("")
        if (host.isBlank()) return null
        return "$clean/health"
    }

    fun buildProviderOriginUrl(provider: CloudProviderEntity): String? {
        val raw = provider.baseUrl.trim()
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$portPart/"
    }

    fun isLanProvider(provider: CloudProviderEntity): Boolean {
        val base = provider.baseUrl.lowercase()
        return base.contains("192.168.") ||
            base.contains("10.") ||
            base.contains("127.0.0.1") ||
            base.contains("localhost")
    }

    fun isCacheFresh(
        status: CloudConnectionStatus,
        nowMs: Long
    ): Boolean {
        val known = status.isReachable ?: return false
        if (status.lastCheckedAtMs <= 0L) return false
        val ttl = if (known) REACHABLE_TTL_MS else UNREACHABLE_TTL_MS
        return (nowMs - status.lastCheckedAtMs) in 0 until ttl
    }

    fun isConnectivityThrowable(throwable: Throwable?): Boolean {
        var current = throwable
        var depth = 0
        while (current != null && depth < 6) {
            if (current is UnknownHostException ||
                current is ConnectException ||
                current is NoRouteToHostException ||
                current is SocketTimeoutException ||
                current is java.io.InterruptedIOException ||
                current is javax.net.ssl.SSLException
            ) {
                return true
            }
            val msg = current.message.orEmpty().lowercase()
            if ("failed to connect" in msg ||
                "unable to resolve host" in msg ||
                "timeout" in msg ||
                "timed out" in msg ||
                "network is unreachable" in msg ||
                "connection reset" in msg ||
                "software caused connection abort" in msg
            ) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    fun shouldReprobeAfterCloudError(
        errorMessage: String,
        httpStatus: Int? = null
    ): Boolean {
        if (httpStatus != null) {
            if (httpStatus in 500..599 || httpStatus == 522 || httpStatus == 523 || httpStatus == 524) {
                return true
            }
            // 401/403/404/429 mean the server actually answered, so cloud is reachable
            if (httpStatus in 400..499) {
                return false
            }
        }
        val lower = errorMessage.lowercase()
        if ("http 401" in lower || "http 403" in lower || "http 404" in lower || "http 429" in lower) {
            return false
        }
        return "http 5" in lower ||
            "timeout" in lower ||
            "timed out" in lower ||
            "failed to connect" in lower ||
            "unable to resolve host" in lower ||
            "unknownhost" in lower ||
            "connection" in lower ||
            "network" in lower ||
            "red" in lower ||
            "sin conexión" in lower ||
            "sin conexion" in lower ||
            "offline" in lower ||
            "unreachable" in lower ||
            "eof" in lower
    }
}

class CloudConnectivityMonitor(
    private val context: Context,
    baseOkHttpClient: OkHttpClient
) {
    private val probeClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val probeMutex = Mutex()
    private val _status = MutableStateFlow(CloudConnectionStatus())
    val status: StateFlow<CloudConnectionStatus> = _status.asStateFlow()

    val isReachableNow: Boolean
        get() = _status.value.isReachable == true

    fun hasAnyNetworkTransport(): Boolean {
        return HybridModelRouter.isNetworkConnected(context)
    }

    fun markReachable(sourceLabel: String = "Nube activa") {
        _status.value = CloudConnectionStatus(
            isReachable = true,
            isChecking = false,
            sourceLabel = sourceLabel,
            lastCheckedAtMs = System.currentTimeMillis()
        )
    }

    fun markUnreachable(sourceLabel: String = "Sin conexión") {
        _status.value = CloudConnectionStatus(
            isReachable = false,
            isChecking = false,
            sourceLabel = sourceLabel,
            lastCheckedAtMs = System.currentTimeMillis()
        )
    }

    suspend fun probe(
        enabledProviders: List<CloudProviderEntity> = emptyList(),
        force: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val current = _status.value
        if (!force && CloudProbeLogic.isCacheFresh(current, now)) {
            return@withContext current.isReachable == true
        }

        probeMutex.withLock {
            val afterLockNow = System.currentTimeMillis()
            val afterLockState = _status.value
            if (!force && CloudProbeLogic.isCacheFresh(afterLockState, afterLockNow)) {
                return@withLock afterLockState.isReachable == true
            }

            if (!hasAnyNetworkTransport()) {
                markUnreachable("Sin red")
                return@withLock false
            }

            _status.value = afterLockState.copy(isChecking = true)

            // 1. Primary probe: Cloudflare Worker /health (zero auth, zero API quota)
            val workerHealthUrl = CloudProbeLogic.buildWorkerHealthUrl()
            if (workerHealthUrl != null) {
                if (pingUrl(workerHealthUrl, expectOk = true, method = "GET")) {
                    markReachable("Cloudflare")
                    return@withLock true
                }
            }

            // 2. Fallback probe: lightweight origin HEAD/GET on first enabled cloud provider (no API key sent)
            val directProviders = enabledProviders
                .filter { it.isEnabled && it.hasConfiguredParameters() }
                .sortedBy { provider ->
                    val type = runCatching { CloudProviderType.valueOf(provider.type) }
                        .getOrDefault(CloudProviderType.CUSTOM)
                    if (CloudProbeLogic.isLanProvider(provider)) 1
                    else if (type == CloudProviderType.DEEPSEEK || type == CloudProviderType.KIMI) 0
                    else 2
                }
            for (provider in directProviders.take(2)) {
                val originUrl = CloudProbeLogic.buildProviderOriginUrl(provider) ?: continue
                if (pingUrl(originUrl, expectOk = false, method = "HEAD") ||
                    pingUrl(originUrl, expectOk = false, method = "GET")
                ) {
                    val label = if (CloudProbeLogic.isLanProvider(provider)) "Red local" else "Cloud API"
                    markReachable(label)
                    return@withLock true
                }
            }

            // 3. Final fallback: Cloudflare global edge trace (works when Worker URL isn't set in local builds)
            if (pingUrl(CloudProbeLogic.CLOUDFLARE_TRACE_URL, expectOk = false, method = "GET")) {
                markReachable("Cloudflare")
                return@withLock true
            }

            markUnreachable("Sin conexión")
            false
        }
    }

    private fun pingUrl(url: String, expectOk: Boolean, method: String): Boolean {
        val builder = Request.Builder()
            .url(url)
            .header("Cache-Control", "no-store")
        val request = if (method.equals("HEAD", ignoreCase = true)) {
            builder.head().build()
        } else {
            builder.get().build()
        }
        return try {
            probeClient.newCall(request).execute().use { response ->
                val dateHeader = response.header("Date")
                val serverTimeHeader = response.header("X-Proxy-Server-Time")
                val bodySnippet = if (expectOk && method.equals("GET", ignoreCase = true)) {
                    runCatching { response.peekBody(512).string() }.getOrNull()
                } else {
                    null
                }
                CloudProxyHelper.calibrateClockFromResponse(
                    dateHeader = dateHeader,
                    serverTimeHeader = serverTimeHeader,
                    responseBody = bodySnippet
                )
                if (expectOk) {
                    response.isSuccessful
                } else {
                    response.code in 100..599
                }
            }
        } catch (_: IOException) {
            false
        } catch (_: Throwable) {
            false
        }
    }
}
