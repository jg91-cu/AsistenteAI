package com.example.engine

import java.util.concurrent.ConcurrentHashMap

enum class CircuitFailureKind {
    AUTH,
    RATE_LIMIT,
    SERVER_OR_NETWORK,
    NONE
}

data class ProviderCircuitState(
    val consecutiveServerFailures: Int = 0,
    val openUntilMs: Long = 0L,
    val reason: String = ""
)

/**
 * Lightweight per-provider circuit breaker that pauses failing cloud providers temporarily
 * so broken API keys, rate limits, or unreachable hosts do not add timeout delays to every message.
 */
class CloudProviderHealthTracker(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val states = ConcurrentHashMap<String, ProviderCircuitState>()

    fun recordSuccess(providerId: String) {
        states.remove(providerId)
    }

    fun recordFailure(
        providerId: String,
        errorMessage: String,
        httpStatus: Int? = extractHttpStatus(errorMessage)
    ) {
        val now = clockMs()
        val kind = classifyFailure(errorMessage, httpStatus)
        if (kind == CircuitFailureKind.NONE) return

        states.compute(providerId) { _, existing ->
            val prev = existing ?: ProviderCircuitState()
            when (kind) {
                CircuitFailureKind.AUTH -> ProviderCircuitState(
                    consecutiveServerFailures = prev.consecutiveServerFailures,
                    openUntilMs = now + AUTH_COOLDOWN_MS,
                    reason = "Error de autenticación ($httpStatus)"
                )
                CircuitFailureKind.RATE_LIMIT -> ProviderCircuitState(
                    consecutiveServerFailures = prev.consecutiveServerFailures,
                    openUntilMs = now + RATE_LIMIT_COOLDOWN_MS,
                    reason = "Límite de peticiones (429)"
                )
                CircuitFailureKind.SERVER_OR_NETWORK -> {
                    val failures = prev.consecutiveServerFailures + 1
                    if (failures >= SERVER_FAILURE_THRESHOLD) {
                        val multiplier = (1L shl (failures - SERVER_FAILURE_THRESHOLD).coerceAtMost(3))
                        val cooldown = (BASE_SERVER_COOLDOWN_MS * multiplier).coerceAtMost(MAX_SERVER_COOLDOWN_MS)
                        ProviderCircuitState(
                            consecutiveServerFailures = failures,
                            openUntilMs = now + cooldown,
                            reason = "Proveedor temporalmente inaccesible"
                        )
                    } else {
                        prev.copy(consecutiveServerFailures = failures)
                    }
                }
                CircuitFailureKind.NONE -> prev
            }
        }
    }

    fun isPaused(providerId: String, nowMs: Long = clockMs()): Boolean {
        val state = states[providerId] ?: return false
        if (state.openUntilMs <= nowMs) {
            return false
        }
        return true
    }

    fun getPausedProviderIds(nowMs: Long = clockMs()): Set<String> {
        return states.entries
            .filter { it.value.openUntilMs > nowMs }
            .map { it.key }
            .toSet()
    }

    fun getState(providerId: String): ProviderCircuitState? = states[providerId]

    fun clearProvider(providerId: String) {
        states.remove(providerId)
    }

    fun clearAll() {
        states.clear()
    }

    companion object {
        const val AUTH_COOLDOWN_MS = 10 * 60_000L
        const val RATE_LIMIT_COOLDOWN_MS = 60_000L
        const val BASE_SERVER_COOLDOWN_MS = 45_000L
        const val MAX_SERVER_COOLDOWN_MS = 5 * 60_000L
        const val SERVER_FAILURE_THRESHOLD = 2

        private val statusRegex = Regex("""(?:API Error\s*\((\d{3})\)|HTTP\s+(\d{3}))""", RegexOption.IGNORE_CASE)

        fun extractHttpStatus(errorMessage: String): Int? {
            val match = statusRegex.find(errorMessage) ?: return null
            val raw = match.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: match.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
            return raw?.toIntOrNull()
        }

        fun classifyFailure(
            errorMessage: String,
            httpStatus: Int? = extractHttpStatus(errorMessage)
        ): CircuitFailureKind {
            // Proxy clock skew is auto-calibrated and retried; never pause the provider for it.
            if (httpStatus == 401 && CloudProxyHelper.isExpiredTimestampError(401, errorMessage)) {
                return CircuitFailureKind.NONE
            }
            if (httpStatus == 401 || httpStatus == 403) {
                return CircuitFailureKind.AUTH
            }
            if (httpStatus == 429) {
                return CircuitFailureKind.RATE_LIMIT
            }
            if (httpStatus != null && httpStatus in 500..599) {
                return CircuitFailureKind.SERVER_OR_NETWORK
            }
            if (httpStatus != null && httpStatus in 400..499) {
                return CircuitFailureKind.NONE
            }
            val lower = errorMessage.lowercase()
            return if ("timeout" in lower ||
                "timed out" in lower ||
                "failed to connect" in lower ||
                "unable to resolve host" in lower ||
                "unknownhost" in lower ||
                "connection" in lower ||
                "unreachable" in lower ||
                "network" in lower ||
                "eof" in lower
            ) {
                CircuitFailureKind.SERVER_OR_NETWORK
            } else {
                CircuitFailureKind.NONE
            }
        }
    }
}
