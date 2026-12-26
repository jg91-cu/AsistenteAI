package com.example.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@Serializable
data class RemoteAppVersion(
    val versionCode: Int = 0,
    val versionName: String = "",
    val commitSha: String = "",
    val publishedAt: String = "",
    val downloadUrl: String = AppUpdateLogic.DEFAULT_APK_URL,
    val notes: String = ""
)

sealed class AppUpdateState {
    data object Idle : AppUpdateState()
    data object Checking : AppUpdateState()
    data class UpdateAvailable(val remote: RemoteAppVersion) : AppUpdateState()
    data class UpToDate(val currentVersionName: String, val checkedAtMs: Long = System.currentTimeMillis()) : AppUpdateState()
    data object Offline : AppUpdateState()
    data class Error(val message: String) : AppUpdateState()
}

object AppUpdateLogic {
    const val REPO_SLUG = "jg91-cu/AsistenteAI"
    const val DEFAULT_APK_URL = "https://github.com/$REPO_SLUG/releases/latest/download/AsistenteAI.apk"
    const val VERSION_JSON_URL = "https://github.com/$REPO_SLUG/releases/latest/download/version.json"
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$REPO_SLUG/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    fun parseVersionJson(rawJson: String): RemoteAppVersion? {
        if (rawJson.isBlank()) return null
        val parsed = runCatching { json.decodeFromString<RemoteAppVersion>(rawJson) }.getOrNull() ?: return null
        return parsed.copy(
            downloadUrl = parsed.downloadUrl.ifBlank { DEFAULT_APK_URL }
        )
    }

    fun parseGitHubReleaseApiJson(rawJson: String): RemoteAppVersion? {
        if (rawJson.isBlank()) return null
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val assets = root["assets"]?.jsonArray.orEmpty()
        val apkUrl = assets.firstNotNullOfOrNull { el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@firstNotNullOfOrNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (name.endsWith(".apk", ignoreCase = true)) {
                obj["browser_download_url"]?.jsonPrimitive?.contentOrNull
            } else null
        } ?: DEFAULT_APK_URL

        val commitFull = root["target_commitish"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val commitShort = if (commitFull.length >= 7 && commitFull != "main" && commitFull != "master") {
            commitFull.take(7)
        } else {
            ""
        }
        val tagName = root["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val publishedAt = root["published_at"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val body = root["body"]?.jsonPrimitive?.contentOrNull.orEmpty()

        val extractedVersionCode = Regex("""versionCode[\"']?\s*[:=]\s*(\d+)""")
            .find(body)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val extractedVersionName = Regex("""v?(\d+\.\d+(?:\.\d+)?)""")
            .find(tagName)?.groupValues?.getOrNull(1)
            ?: if (commitShort.isNotBlank()) "latest ($commitShort)" else "latest"

        return RemoteAppVersion(
            versionCode = extractedVersionCode,
            versionName = extractedVersionName,
            commitSha = commitShort,
            publishedAt = publishedAt,
            downloadUrl = apkUrl,
            notes = body.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("- ") }
                .take(4)
                .joinToString("\n")
        )
    }

    fun isUpdateAvailable(
        currentVersionCode: Int,
        currentCommitSha: String,
        remote: RemoteAppVersion
    ): Boolean {
        if (remote.versionCode > 0 && remote.versionCode > currentVersionCode) {
            return true
        }
        val cleanRemoteSha = remote.commitSha.trim().lowercase().take(7)
        val cleanCurrentSha = currentCommitSha.trim().lowercase().take(7)
        if (remote.versionCode > 0 && remote.versionCode < currentVersionCode) {
            return false
        }
        if (cleanRemoteSha.isNotBlank() &&
            cleanCurrentSha.isNotBlank() &&
            cleanCurrentSha != "dev" &&
            cleanRemoteSha != cleanCurrentSha
        ) {
            return true
        }
        // Local dev build (versionCode == 1, sha == "dev") compared against a published GitHub release without version.json
        if (currentVersionCode <= 1 && cleanCurrentSha == "dev" && remote.publishedAt.isNotBlank()) {
            return true
        }
        return false
    }

    fun isConnectivityError(throwable: Throwable): Boolean {
        return throwable is UnknownHostException ||
            throwable is ConnectException ||
            throwable is NoRouteToHostException ||
            throwable is SocketTimeoutException ||
            throwable.cause?.let { isConnectivityError(it) } == true
    }

    fun extractNotesFromReleaseMetadata(rawJson: String): String {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return ""
        val vc = root["versionCode"]?.jsonPrimitive?.intOrNull
        val notes = root["notes"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        return if (notes.isNotBlank()) notes else if (vc != null) "Build #$vc" else ""
    }
}

class AppUpdateChecker(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private fun hasActiveInternet(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    suspend fun checkForUpdate(
        currentVersionCode: Int,
        currentVersionName: String,
        currentCommitSha: String
    ): AppUpdateState = withContext(Dispatchers.IO) {
        if (!hasActiveInternet()) {
            return@withContext AppUpdateState.Offline
        }

        try {
            val versionReq = Request.Builder()
                .url(AppUpdateLogic.VERSION_JSON_URL)
                .header("Cache-Control", "no-cache")
                .get()
                .build()

            val remoteFromVersionJson = okHttpClient.newCall(versionReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    AppUpdateLogic.parseVersionJson(resp.body?.string().orEmpty())
                } else if (resp.code == 404) {
                    null
                } else {
                    error("HTTP ${resp.code}")
                }
            }

            val remote = remoteFromVersionJson ?: run {
                val apiReq = Request.Builder()
                    .url(AppUpdateLogic.LATEST_RELEASE_API_URL)
                    .header("Accept", "application/vnd.github+json")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                okHttpClient.newCall(apiReq).execute().use { resp ->
                    when {
                        resp.isSuccessful -> AppUpdateLogic.parseGitHubReleaseApiJson(resp.body?.string().orEmpty())
                        resp.code == 404 -> null
                        else -> error("HTTP ${resp.code}")
                    }
                }
            }

            if (remote == null) {
                return@withContext AppUpdateState.UpToDate(currentVersionName)
            }

            if (AppUpdateLogic.isUpdateAvailable(currentVersionCode, currentCommitSha, remote)) {
                AppUpdateState.UpdateAvailable(remote)
            } else {
                AppUpdateState.UpToDate(currentVersionName)
            }
        } catch (t: Throwable) {
            if (AppUpdateLogic.isConnectivityError(t) || (t is IOException && !hasActiveInternet())) {
                AppUpdateState.Offline
            } else {
                AppUpdateState.Error(t.message?.take(140) ?: "Error al comprobar actualizaciones.")
            }
        }
    }
}
