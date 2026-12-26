package com.example

import com.example.engine.CloudInferenceService
import com.example.engine.CloudProxyHelper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudProxyHelperTest {

    private val workerUrl = "https://asistenteai-proxy.example.workers.dev"
    private val appSecret = "super-secret-test-key"

    @After
    fun tearDown() {
        CloudProxyHelper.clearDetectedGeoBlocksForTesting()
    }

    @Test
    fun isConfigured_requiresHttpsUrlAndNonBlankSecret() {
        assertTrue(CloudProxyHelper.isConfigured(workerUrl, appSecret))
        assertFalse(CloudProxyHelper.isConfigured("", appSecret))
        assertFalse(CloudProxyHelper.isConfigured("http://insecure.workers.dev", appSecret))
        assertFalse(CloudProxyHelper.isConfigured(workerUrl, ""))
    }

    @Test
    fun shouldAutoUseProxy_routesOnlyGeoRestrictedOrDetectedHosts() {
        assertTrue(
            CloudProxyHelper.shouldAutoUseProxy(
                "https://generativelanguage.googleapis.com/v1beta/models",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )
        assertTrue(
            CloudProxyHelper.shouldAutoUseProxy(
                "https://api.openai.com/v1/chat/completions",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )
        assertTrue(
            CloudProxyHelper.shouldAutoUseProxy(
                "https://api.anthropic.com/v1/messages",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )
        assertTrue(
            CloudProxyHelper.shouldAutoUseProxy(
                "https://openrouter.ai/api/v1/chat/completions",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )
        assertFalse(
            CloudProxyHelper.shouldAutoUseProxy(
                "https://api.deepseek.com/v1/chat/completions",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )
        assertTrue(CloudProxyHelper.isAllowedHost("https://api.moonshot.ai/v1/chat/completions"))
        assertTrue(CloudProxyHelper.isAllowedHost("https://api.moonshot.cn/v1/chat/completions"))
        assertFalse(
            CloudProxyHelper.shouldAutoUseProxy(
                "https://api.moonshot.ai/v1/chat/completions",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )
        assertFalse(
            CloudProxyHelper.shouldAutoUseProxy(
                "https://api.moonshot.cn/v1/chat/completions",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )
        assertFalse(
            CloudProxyHelper.shouldAutoUseProxy(
                "http://192.168.1.100:11434/v1/chat/completions",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )
        assertFalse(
            CloudProxyHelper.shouldAutoUseProxy(
                "https://evil.example.com/steal",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )

        // Once a normally direct allowlisted host returns a regional block, it switches automatically.
        CloudProxyHelper.markHostGeoBlocked("api.deepseek.com")
        assertTrue(
            CloudProxyHelper.shouldAutoUseProxy(
                "https://api.deepseek.com/v1/chat/completions",
                workerUrl = workerUrl,
                appSecret = appSecret
            )
        )
        // Non-allowlisted hosts can never be marked as proxied.
        CloudProxyHelper.markHostGeoBlocked("evil.example.com")
        assertFalse(CloudProxyHelper.isHostMarkedGeoBlocked("evil.example.com"))
    }

    @Test
    fun isGeoBlockedError_matchesOnlyRegionalBlocks() {
        assertTrue(CloudProxyHelper.isGeoBlockedError(451, "Unavailable for legal reasons"))
        assertTrue(
            CloudProxyHelper.isGeoBlockedError(
                403,
                """{"error":{"code":"unsupported_country_region_territory","message":"Country, region, or territory not supported"}}"""
            )
        )
        assertTrue(
            CloudProxyHelper.isGeoBlockedError(
                403,
                """{"error":{"message":"User location is not supported for the API use."}}"""
            )
        )
        assertFalse(CloudProxyHelper.isGeoBlockedError(401, "unsupported_country_region_territory"))
        assertFalse(CloudProxyHelper.isGeoBlockedError(429, "Quota exceeded"))
        assertFalse(CloudProxyHelper.isGeoBlockedError(403, """{"error":{"message":"Invalid API key"}}"""))
    }

    @Test
    fun rewriteRequest_routesToWorkerAndSignsHeaders() {
        val target = "https://api.openai.com/v1/chat/completions"
        val original = Request.Builder()
            .url(target)
            .addHeader("Authorization", "Bearer sk-user-key")
            .post("""{"model":"gpt-4o-mini"}""".toRequestBody("application/json".toMediaType()))
            .build()

        val ts = 1766590000L
        val rewritten = CloudProxyHelper.rewriteRequest(
            request = original,
            proxyEnabled = true,
            workerUrl = "$workerUrl/",
            appSecret = appSecret,
            nowEpochSec = ts
        )

        assertEquals(workerUrl, rewritten.url.toString().trimEnd('/'))
        assertEquals("POST", rewritten.method)
        assertEquals("Bearer sk-user-key", rewritten.header("Authorization"))
        assertEquals(target, rewritten.header(CloudProxyHelper.HEADER_TARGET))
        assertEquals(ts.toString(), rewritten.header(CloudProxyHelper.HEADER_TIMESTAMP))
        val expectedSig = CloudProxyHelper.computeSignature(appSecret, ts, "POST", target)
        assertEquals(64, expectedSig.length)
        assertEquals(expectedSig, rewritten.header(CloudProxyHelper.HEADER_SIGNATURE))
    }

    @Test
    fun rewriteRequest_leavesLocalLanAndDisabledRequestsUntouched() {
        val lanUrl = "http://192.168.1.100:11434/v1/models"
        val lanReq = Request.Builder().url(lanUrl).get().build()
        val afterLan = CloudProxyHelper.rewriteRequest(
            request = lanReq,
            proxyEnabled = true,
            workerUrl = workerUrl,
            appSecret = appSecret
        )
        assertEquals(lanUrl, afterLan.url.toString())
        assertEquals(null, afterLan.header(CloudProxyHelper.HEADER_TARGET))

        val cloudUrl = "https://api.anthropic.com/v1/messages"
        val cloudReq = Request.Builder().url(cloudUrl).get().build()
        val afterDisabled = CloudProxyHelper.rewriteRequest(
            request = cloudReq,
            proxyEnabled = false,
            workerUrl = workerUrl,
            appSecret = appSecret
        )
        assertEquals(cloudUrl, afterDisabled.url.toString())
        assertEquals(null, afterDisabled.header(CloudProxyHelper.HEADER_TARGET))
    }

    @Test
    fun alternateKimiBaseUrl_swapsGlobalAndChinaHostsOnly() {
        assertEquals(
            "https://api.moonshot.cn/v1",
            CloudInferenceService.alternateKimiBaseUrl("https://api.moonshot.ai/v1")
        )
        assertEquals(
            "https://api.moonshot.ai/v1",
            CloudInferenceService.alternateKimiBaseUrl("https://api.moonshot.cn/v1/")
        )
        assertEquals(
            null,
            CloudInferenceService.alternateKimiBaseUrl("https://api.deepseek.com/v1")
        )
    }

    @Test
    fun swapRequestHost_preservesPathQueryMethodAndAuthHeader() {
        val original = Request.Builder()
            .url("https://api.moonshot.ai/v1/models?foo=bar")
            .addHeader("Authorization", "Bearer sk-kimi-test")
            .get()
            .build()

        val swapped = CloudInferenceService.swapRequestHost(original, "api.moonshot.cn")
        assertEquals("https://api.moonshot.cn/v1/models?foo=bar", swapped.url.toString())
        assertEquals("GET", swapped.method)
        assertEquals("Bearer sk-kimi-test", swapped.header("Authorization"))
    }

    @Test
    fun pollinationsAndWorkerImage_areAllowedAndSignedCorrectly() {
        assertTrue(CloudProxyHelper.isAllowedHost("https://image.pollinations.ai/prompt/cat"))
        assertFalse(
            CloudProxyHelper.shouldAutoUseProxy(
                targetUrl = "https://image.pollinations.ai/prompt/cat",
                workerUrl = "https://proxy.example.workers.dev",
                appSecret = "secret123"
            )
        )

        val body = """{"prompt":"gato"}""".toRequestBody("application/json; charset=utf-8".toMediaType())
        val signed = CloudProxyHelper.buildSignedWorkerPostRequest(
            path = "/image",
            body = body,
            workerUrl = "https://proxy.example.workers.dev/",
            appSecret = "secret123",
            nowEpochSec = 1_750_000_000L
        )
        assertNotNull(signed)
        assertEquals("https://proxy.example.workers.dev/image", signed!!.url.toString())
        assertEquals("/image", signed.header(CloudProxyHelper.HEADER_TARGET))
        assertEquals("1750000000", signed.header(CloudProxyHelper.HEADER_TIMESTAMP))
        assertEquals(
            CloudProxyHelper.computeSignature("secret123", 1_750_000_000L, "POST", "/image"),
            signed.header(CloudProxyHelper.HEADER_SIGNATURE)
        )
    }
}
