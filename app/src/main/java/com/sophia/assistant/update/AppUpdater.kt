package com.sophia.assistant.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

sealed class UpdateCheckResult {
    data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    data class UpdateAvailable(
        val latestVersion: String,
        val downloadUrl: String,
        val releaseNotes: String
    ) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

class AppUpdater(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
) {
    suspend fun checkForUpdate(
        repoSlug: String,
        currentVersionName: String
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanedRepo = repoSlug.trim().removePrefix("https://github.com/").trim('/')
        if (!cleanedRepo.contains('/')) {
            return@withContext UpdateCheckResult.Error("Enter GitHub repo as 'username/repo'.")
        }

        val url = "https://api.github.com/repos/$cleanedRepo/releases/latest"
        val request = Request.Builder()
            .url(url)
            .addHeader("Accept", "application/vnd.github+json")
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckResult.Error("GitHub API HTTP ${response.code}")
                }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").removePrefix("v").trim()
                val notes = json.optString("body", "").take(200)
                val assets = json.optJSONArray("assets")

                var apkUrl = ""
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", "")
                            break
                        }
                    }
                }

                if (apkUrl.isBlank()) {
                    return@withContext UpdateCheckResult.Error("Latest release ($tag) has no .apk asset.")
                }

                if (isNewerVersion(tag, currentVersionName)) {
                    UpdateCheckResult.UpdateAvailable(tag, apkUrl, notes)
                } else {
                    UpdateCheckResult.UpToDate(currentVersionName)
                }
            }
        } catch (t: Throwable) {
            UpdateCheckResult.Error("Update check failed: ${t.message}")
        }
    }

    suspend fun downloadAndInstallApk(context: Context, downloadUrl: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !context.packageManager.canRequestPackageInstalls()
                ) {
                    withContext(Dispatchers.Main) {
                        val permIntent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${context.packageName}")
                        ).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(permIntent)
                    }
                    return@withContext Result.success("Enable 'Allow from this source' in Settings, then tap Update again.")
                }

                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "sophia-update.apk")

                val request = Request.Builder().url(downloadUrl).build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(RuntimeException("Download failed: HTTP ${response.code}"))
                    }
                    val stream = response.body?.byteStream()
                        ?: return@withContext Result.failure(RuntimeException("Empty download body"))
                    apkFile.outputStream().use { out ->
                        stream.copyTo(out)
                    }
                }

                val contentUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile
                )

                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

                withContext(Dispatchers.Main) {
                    context.startActivity(installIntent)
                }
                Result.success("Installer launched.")
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    internal fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = remote.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val cParts = current.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }
}
