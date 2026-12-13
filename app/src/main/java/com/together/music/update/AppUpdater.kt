package com.together.music.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.together.music.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

private const val GITHUB_LATEST_RELEASE_API =
    "https://api.github.com/repos/Tamizharuvi2006/TOGETHER/releases/latest"
private const val GITHUB_LATEST_RELEASE_WEB =
    "https://github.com/Tamizharuvi2006/TOGETHER/releases/latest"
private const val GITHUB_LATEST_APK_DIRECT =
    "https://github.com/Tamizharuvi2006/TOGETHER/releases/latest/download/TOGETHER.apk"
private const val UPDATES_DIR_NAME = "updates"
private const val MIN_VALID_APK_BYTES = 1_000_000L

data class AppReleaseInfo(
    val versionName: String,
    val tagName: String,
    val notes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val htmlUrl: String
)

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    NEEDS_INSTALL_PERMISSION,
    READY_TO_INSTALL,
    ERROR
}

data class AppUpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val availableRelease: AppReleaseInfo? = null,
    val progressPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedFilePath: String? = null,
    val error: String? = null,
    val dismissed: Boolean = false
)

enum class InstallLaunchResult {
    LAUNCHED,
    NEEDS_PERMISSION,
    INVALID_APK
}

fun normalizeVersionParts(raw: String): List<Int> {
    val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
    if (cleaned.isBlank()) return emptyList()
    return cleaned.split('.').map { part ->
        part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
    }
}

fun isRemoteVersionNewer(currentVersion: String, remoteTagOrVersion: String): Boolean {
    val currentParts = normalizeVersionParts(currentVersion)
    val remoteParts = normalizeVersionParts(remoteTagOrVersion)
    if (remoteParts.isEmpty()) return false
    val maxLen = maxOf(currentParts.size, remoteParts.size)
    for (i in 0 until maxLen) {
        val c = currentParts.getOrElse(i) { 0 }
        val r = remoteParts.getOrElse(i) { 0 }
        if (r != c) return r > c
    }
    return false
}

fun parseLatestReleaseJson(jsonText: String, currentVersion: String): AppReleaseInfo? {
    val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
    if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) return null
    val tagName = obj.optString("tag_name").trim()
    if (tagName.isBlank() || !isRemoteVersionNewer(currentVersion, tagName)) return null

    val assets = obj.optJSONArray("assets") ?: return null
    var preferredUrl = ""
    var preferredSize = 0L
    var fallbackUrl = ""
    var fallbackSize = 0L

    for (i in 0 until assets.length()) {
        val asset = assets.optJSONObject(i) ?: continue
        val name = asset.optString("name").trim()
        val downloadUrl = asset.optString("browser_download_url").trim()
        if (!name.endsWith(".apk", ignoreCase = true) || downloadUrl.isBlank()) continue
        val size = asset.optLong("size", 0L)
        if (name.equals("TOGETHER.apk", ignoreCase = true)) {
            preferredUrl = downloadUrl
            preferredSize = size
            break
        } else if (fallbackUrl.isBlank()) {
            fallbackUrl = downloadUrl
            fallbackSize = size
        }
    }

    val apkUrl = preferredUrl.ifBlank { fallbackUrl }
    if (apkUrl.isBlank()) return null

    val cleanVersion = tagName.removePrefix("v").removePrefix("V")
    return AppReleaseInfo(
        versionName = cleanVersion,
        tagName = tagName,
        notes = obj.optString("body").trim(),
        apkUrl = apkUrl,
        apkSizeBytes = if (preferredUrl.isNotBlank()) preferredSize else fallbackSize,
        htmlUrl = obj.optString("html_url").trim()
    )
}

fun parseReleaseTagFromRedirectUrl(finalUrl: String): String? {
    val clean = finalUrl.substringBefore('?').substringBefore('#').trimEnd('/')
    val marker = "/releases/tag/"
    val idx = clean.indexOf(marker)
    if (idx < 0) return null
    return clean.substring(idx + marker.length).substringBefore('/').takeIf { it.isNotBlank() }
}

object AppUpdater {
    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun checkForUpdate(currentVersion: String = BuildConfig.VERSION_NAME): AppReleaseInfo? =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(GITHUB_LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "TOGETHER-Android/$currentVersion")
                .build()
            apiClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body.string()
                    return@withContext parseLatestReleaseJson(body, currentVersion)
                }
                if (response.code == 403 || response.code == 429) {
                    return@withContext checkForUpdateViaWebRedirect(currentVersion)
                }
                error("Update check failed (${response.code}).")
            }
        }

    private fun checkForUpdateViaWebRedirect(currentVersion: String): AppReleaseInfo? {
        val tagReq = Request.Builder()
            .url(GITHUB_LATEST_RELEASE_WEB)
            .head()
            .header("User-Agent", "TOGETHER-Android/$currentVersion")
            .build()
        val tagName = apiClient.newCall(tagReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Update check failed (${resp.code}).")
            parseReleaseTagFromRedirectUrl(resp.request.url.toString())
        } ?: return null

        if (!isRemoteVersionNewer(currentVersion, tagName)) return null
        val apkUrl = "https://github.com/Tamizharuvi2006/TOGETHER/releases/download/$tagName/TOGETHER.apk"
        val apkReq = Request.Builder()
            .url(apkUrl)
            .head()
            .header("User-Agent", "TOGETHER-Android/$currentVersion")
            .build()
        val size = apiClient.newCall(apkReq).execute().use { resp ->
            if (!resp.isSuccessful) 0L else resp.header("Content-Length")?.toLongOrNull() ?: 0L
        }
        val finalUrl = if (size > 0L) apkUrl else GITHUB_LATEST_APK_DIRECT
        return AppReleaseInfo(
            versionName = tagName.removePrefix("v").removePrefix("V"),
            tagName = tagName,
            notes = "",
            apkUrl = finalUrl,
            apkSizeBytes = size,
            htmlUrl = "$GITHUB_LATEST_RELEASE_WEB"
        )
    }

    suspend fun downloadUpdateApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
        val safeTag = release.tagName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val targetFile = File(dir, "TOGETHER-$safeTag.apk")
        val tempFile = File(dir, "TOGETHER-$safeTag.apk.part")

        // Remove older cached APK files before storing the new download.
        dir.listFiles()?.forEach { child ->
            if (child.name != targetFile.name) child.delete()
        }

        if (isValidApkFile(targetFile) &&
            (release.apkSizeBytes <= 0L || targetFile.length() == release.apkSizeBytes)
        ) {
            onProgress(targetFile.length(), targetFile.length(), 100)
            return@withContext targetFile
        }

        val request = Request.Builder()
            .url(release.apkUrl)
            .header("User-Agent", "TOGETHER-Android/${BuildConfig.VERSION_NAME}")
            .build()

        downloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("Could not download update (${response.code}).")
            }
            val body = response.body
            val expectedTotal = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
            var downloaded = 0L
            var lastReportedPct = -1

            body.byteStream().use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val pct = if (expectedTotal > 0L) {
                            ((downloaded * 100L) / expectedTotal).toInt().coerceIn(0, 99)
                        } else 0
                        if (pct != lastReportedPct || downloaded == expectedTotal) {
                            lastReportedPct = pct
                            onProgress(downloaded, expectedTotal, pct)
                        }
                    }
                    output.flush()
                }
            }
        }

        if (!isValidApkFile(tempFile)) {
            tempFile.delete()
            error("Downloaded update file is incomplete.")
        }
        if (targetFile.exists()) targetFile.delete()
        if (!tempFile.renameTo(targetFile)) {
            tempFile.copyTo(targetFile, overwrite = true)
            tempFile.delete()
        }
        val finalSize = targetFile.length()
        onProgress(finalSize, finalSize, 100)
        targetFile
    }

    fun isValidApkFile(file: File): Boolean {
        if (!file.isFile || file.length() < MIN_VALID_APK_BYTES) return false
        return runCatching {
            file.inputStream().use { input ->
                val header = ByteArray(4)
                val count = input.read(header)
                count == 4 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()
            }
        }.getOrDefault(false)
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun launchInstallUnknownAppsSettings(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } else {
            false
        }
    }.getOrDefault(false)

    fun launchApkInstaller(context: Context, apkFile: File): InstallLaunchResult {
        if (!isValidApkFile(apkFile)) return InstallLaunchResult.INVALID_APK
        if (!canRequestPackageInstalls(context)) return InstallLaunchResult.NEEDS_PERMISSION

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
        context.startActivity(installIntent)
        return InstallLaunchResult.LAUNCHED
    }
}
