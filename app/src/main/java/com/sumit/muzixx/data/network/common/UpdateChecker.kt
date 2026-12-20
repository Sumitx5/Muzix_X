package com.sumit.muzixx.data.network.common

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object UpdateChecker {
    private const val TAG = "UpdateChecker"
    private const val GITHUB_USER = "Sumitx5"
    private const val REPO_NAME = "Muzix_X"

    var isUpdateChecking by mutableStateOf(false)
        private set

    var updateStatusMessage by mutableStateOf("")
        private set

    var latestChangelogPoints by mutableStateOf<List<String>>(emptyList())
        private set

    var latestTagName by mutableStateOf("")
        private set

    var showUpdateDialog by mutableStateOf(false)

    var isUpdateAvailable by mutableStateOf(false)
        private set

    fun dismissDialog() {
        showUpdateDialog = false
    }

    private fun extractVersionNumbers(versionStr: String): String {
        val match = Regex("""\d+(?:\.\d+)+""").find(versionStr)
        return match?.value ?: versionStr.filter { it.isDigit() || it == '.' }.trim('.')
    }

    private fun isNewerVersion(local: String, latest: String): Boolean {
        val localParts = local.split(".").map { it.toIntOrNull() ?: 0 }
        val latestParts = latest.split(".").map { it.toIntOrNull() ?: 0 }

        val maxLength = maxOf(localParts.size, latestParts.size)
        for (i in 0 until maxLength) {
            val localPart = localParts.getOrElse(i) { 0 }
            val latestPart = latestParts.getOrElse(i) { 0 }
            if (latestPart > localPart) return true
            if (localPart > latestPart) return false
        }
        return false
    }

    private fun extractUpdatesSection(rawBody: String): List<String> {
        if (rawBody.isBlank()) return emptyList()

        val lines = rawBody.lines()
        val updatesList = mutableListOf<String>()
        var isUnderUpdates = false

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("### Updates", ignoreCase = true) ||
                trimmed.startsWith("## Updates", ignoreCase = true)
            ) {
                isUnderUpdates = true
                continue
            }

            if (isUnderUpdates && trimmed.startsWith("#")) {
                break
            }

            if (isUnderUpdates && (trimmed.startsWith("-") || trimmed.startsWith("+") || trimmed.startsWith("*"))) {
                val cleanedText = trimmed
                    .removePrefix("-")
                    .removePrefix("+")
                    .removePrefix("*")
                    .trim()
                if (cleanedText.isNotEmpty()) {
                    updatesList.add(cleanedText)
                }
            }
        }
        return updatesList
    }

    private sealed class FetchResult {
        data class Success(val tag: String, val body: String) : FetchResult()
        data class HttpError(val code: Int) : FetchResult()
        data class NetworkError(val message: String) : FetchResult()
    }

    suspend fun check(context: Context, isManualCheck: Boolean = false) {
        val localVersionNumbers = try {
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            extractVersionNumbers(packageInfo.versionName ?: "1.0.0")
        } catch (_: Exception) {
            "1.0.0"
        }

        isUpdateChecking = true
        isUpdateAvailable = false
        latestChangelogPoints = emptyList()
        updateStatusMessage = "Checking GitHub for updates..."

        if (isManualCheck) {
            showUpdateDialog = true
        }

        try {
            val result = withContext(Dispatchers.IO) {
                var connection: HttpURLConnection? = null
                try {
                    val url = URL("https://api.github.com/repos/$GITHUB_USER/$REPO_NAME/releases/latest")
                    connection = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        setRequestProperty("Accept", "application/vnd.github.v3+json")
                        setRequestProperty("User-Agent", "MuzixX-App-Updater")
                        connectTimeout = 8000
                        readTimeout = 8000
                        doInput = true
                    }

                    val code = connection.responseCode
                    if (code == 200) {
                        val responseText = connection.inputStream.bufferedReader().use { it.readText() }
                        val json = JSONObject(responseText)
                        val tag = json.optString("tag_name", "").trim()
                        val body = json.optString("body", "").trim()
                        if (tag.isNotBlank()) FetchResult.Success(tag, body) else FetchResult.HttpError(404)
                    } else {
                        Log.w(TAG, "GitHub API returned HTTP $code")
                        FetchResult.HttpError(code)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Update check network error", e)
                    FetchResult.NetworkError(e.localizedMessage ?: "Connection failed")
                } finally {
                    connection?.disconnect()
                }
            }

            when (result) {
                is FetchResult.Success -> {
                    latestTagName = result.tag
                    val latestVersionNumbers = extractVersionNumbers(result.tag)

                    if (isNewerVersion(localVersionNumbers, latestVersionNumbers)) {
                        isUpdateAvailable = true
                        latestChangelogPoints = extractUpdatesSection(result.body)
                        updateStatusMessage = "v$latestVersionNumbers is now available!"
                        showUpdateDialog = true
                    } else {
                        isUpdateAvailable = false
                        updateStatusMessage = "MuzixX is up to date!\n\nYou are using the latest stable build (v$localVersionNumbers)."
                        if (isManualCheck) showUpdateDialog = true
                    }
                }
                is FetchResult.HttpError -> {
                    isUpdateAvailable = false
                    updateStatusMessage = when (result.code) {
                        404 -> "No releases found on GitHub."
                        403 -> "GitHub API rate limit reached. Try again later."
                        else -> "Server returned error ${result.code}."
                    }
                    if (isManualCheck) showUpdateDialog = true
                }
                is FetchResult.NetworkError -> {
                    isUpdateAvailable = false
                    updateStatusMessage = "Failed to reach server."
                    if (isManualCheck) showUpdateDialog = true
                }
            }
        } finally {
            isUpdateChecking = false
        }
    }
}