package com.example

import com.example.data.local.CloudProviderEntity
import com.example.data.local.CloudProviderType
import com.example.engine.CloudConnectionStatus
import com.example.engine.CloudProbeLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class CloudConnectivityProbeTest {

    @Test
    fun buildWorkerHealthUrl_validatesHttpsAndAppendsHealthPath() {
        assertEquals(
            "https://my-proxy.workers.dev/health",
            CloudProbeLogic.buildWorkerHealthUrl("https://my-proxy.workers.dev/")
        )
        assertNull(CloudProbeLogic.buildWorkerHealthUrl(""))
        assertNull(CloudProbeLogic.buildWorkerHealthUrl("http://insecure.example.com"))
    }

    @Test
    fun buildProviderOriginUrl_stripsApiPathAndDetectsLan() {
        val remote = CloudProviderEntity(
            id = "openai",
            type = CloudProviderType.OPENAI.name,
            displayName = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-test",
            selectedModel = "gpt-4o-mini",
            availableModelsCsv = "gpt-4o-mini"
        )
        val lan = CloudProviderEntity(
            id = "ollama",
            type = CloudProviderType.OLLAMA.name,
            displayName = "Ollama",
            baseUrl = "http://192.168.1.25:11434/v1",
            apiKey = "",
            selectedModel = "llama3.2",
            availableModelsCsv = "llama3.2"
        )

        assertEquals("https://api.openai.com/", CloudProbeLogic.buildProviderOriginUrl(remote))
        assertFalse(CloudProbeLogic.isLanProvider(remote))
        assertEquals("http://192.168.1.25:11434/", CloudProbeLogic.buildProviderOriginUrl(lan))
        assertTrue(CloudProbeLogic.isLanProvider(lan))
    }

    @Test
    fun isCacheFresh_usesLongerTtlWhenReachableAndShorterWhenOffline() {
        val now = 100_000L
        val online = CloudConnectionStatus(isReachable = true, lastCheckedAtMs = now - 30_000L)
        val staleOnline = CloudConnectionStatus(isReachable = true, lastCheckedAtMs = now - 65_000L)
        val offline = CloudConnectionStatus(isReachable = false, lastCheckedAtMs = now - 10_000L)
        val staleOffline = CloudConnectionStatus(isReachable = false, lastCheckedAtMs = now - 20_000L)

        assertTrue(CloudProbeLogic.isCacheFresh(online, now))
        assertFalse(CloudProbeLogic.isCacheFresh(staleOnline, now))
        assertTrue(CloudProbeLogic.isCacheFresh(offline, now))
        assertFalse(CloudProbeLogic.isCacheFresh(staleOffline, now))
    }

    @Test
    fun reprobeDecisions_distinguishConnectivityFailuresFromClientErrors() {
        assertTrue(CloudProbeLogic.isConnectivityThrowable(UnknownHostException("no host")))
        assertTrue(CloudProbeLogic.isConnectivityThrowable(SocketTimeoutException("timeout")))
        assertTrue(CloudProbeLogic.shouldReprobeAfterCloudError("HTTP 502 Bad Gateway", httpStatus = 502))
        assertTrue(CloudProbeLogic.shouldReprobeAfterCloudError("failed to connect to api.openai.com"))
        assertFalse(CloudProbeLogic.shouldReprobeAfterCloudError("HTTP 401 Unauthorized", httpStatus = 401))
        assertFalse(CloudProbeLogic.shouldReprobeAfterCloudError("HTTP 429 Too Many Requests", httpStatus = 429))
    }
}
