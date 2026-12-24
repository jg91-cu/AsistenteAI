package com.example

import com.example.engine.AppUpdateLogic
import com.example.engine.RemoteAppVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AppUpdateLogicTest {

    @Test
    fun parseVersionJson_readsFieldsAndDefaultsUrl() {
        val json = """
            {
              "versionCode": 5,
              "versionName": "1.0.4",
              "commitSha": "abc1234",
              "publishedAt": "2026-12-24T15:00:00Z",
              "downloadUrl": "",
              "notes": "- Mejora en chat\n- Auto actualización"
            }
        """.trimIndent()

        val parsed = AppUpdateLogic.parseVersionJson(json)
        assertNotNull(parsed)
        assertEquals(5, parsed?.versionCode)
        assertEquals("1.0.4", parsed?.versionName)
        assertEquals("abc1234", parsed?.commitSha)
        assertEquals(AppUpdateLogic.DEFAULT_APK_URL, parsed?.downloadUrl)
        assertTrue(parsed?.notes?.contains("Mejora en chat") == true)
    }

    @Test
    fun parseVersionJson_returnsNullForInvalidJson() {
        assertNull(AppUpdateLogic.parseVersionJson("not-json"))
        assertNull(AppUpdateLogic.parseVersionJson(""))
    }

    @Test
    fun isUpdateAvailable_comparesVersionCodeAndCommitSha() {
        val newerCode = RemoteAppVersion(versionCode = 5, versionName = "1.0.4", commitSha = "aaaa111")
        assertTrue(AppUpdateLogic.isUpdateAvailable(currentVersionCode = 4, currentCommitSha = "aaaa111", remote = newerCode))

        val olderCode = RemoteAppVersion(versionCode = 3, versionName = "1.0.2", commitSha = "bbbb222")
        assertFalse(AppUpdateLogic.isUpdateAvailable(currentVersionCode = 4, currentCommitSha = "aaaa111", remote = olderCode))

        val sameCodeSameSha = RemoteAppVersion(versionCode = 4, versionName = "1.0.3", commitSha = "aaaa111")
        assertFalse(AppUpdateLogic.isUpdateAvailable(currentVersionCode = 4, currentCommitSha = "aaaa111", remote = sameCodeSameSha))

        val sameCodeDifferentSha = RemoteAppVersion(versionCode = 4, versionName = "1.0.3", commitSha = "cccc333")
        assertTrue(AppUpdateLogic.isUpdateAvailable(currentVersionCode = 4, currentCommitSha = "aaaa111", remote = sameCodeDifferentSha))
    }

    @Test
    fun isUpdateAvailable_devBuildDetectsPublishedGitHubRelease() {
        val release = RemoteAppVersion(
            versionCode = 0,
            versionName = "latest (999abcd)",
            commitSha = "999abcd",
            publishedAt = "2026-12-24T15:00:00Z"
        )
        assertTrue(AppUpdateLogic.isUpdateAvailable(currentVersionCode = 1, currentCommitSha = "dev", remote = release))
    }

    @Test
    fun parseGitHubReleaseApiJson_extractsApkAssetAndNotes() {
        val apiJson = """
            {
              "tag_name": "latest",
              "target_commitish": "1234567890abcdef",
              "published_at": "2026-12-24T15:00:00Z",
              "body": "versionCode: 9\n- Fix 1\n- Fix 2",
              "assets": [
                {
                  "name": "AsistenteAI.apk",
                  "browser_download_url": "https://github.com/jg91-cu/AsistenteAI/releases/download/latest/AsistenteAI.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = AppUpdateLogic.parseGitHubReleaseApiJson(apiJson)
        assertNotNull(parsed)
        assertEquals(9, parsed?.versionCode)
        assertEquals("1234567", parsed?.commitSha)
        assertEquals(
            "https://github.com/jg91-cu/AsistenteAI/releases/download/latest/AsistenteAI.apk",
            parsed?.downloadUrl
        )
        assertTrue(parsed?.notes?.contains("- Fix 1") == true)
    }

    @Test
    fun isConnectivityError_identifiesNetworkExceptions() {
        assertTrue(AppUpdateLogic.isConnectivityError(UnknownHostException("offline")))
        assertTrue(AppUpdateLogic.isConnectivityError(SocketTimeoutException("timeout")))
        assertTrue(AppUpdateLogic.isConnectivityError(RuntimeException(UnknownHostException("wrapped"))))
        assertFalse(AppUpdateLogic.isConnectivityError(IOException("disk full")))
    }
}
