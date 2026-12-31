package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val notes: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256: String?
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    data class NotConfigured(val message: String) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

/**
 * Checks GitHub Releases API for a newer APK build, downloads it securely over HTTPS into
 * app cache, verifies optional SHA-256 digest from GitHub metadata, and invokes Android's
 * standard PackageInstaller confirmation flow.
 */
object AppUpdater {
    private val repoRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

    fun isValidRepoSlug(slug: String): Boolean = repoRegex.matches(slug.trim())

    suspend fun checkLatestRelease(
        repoSlug: String,
        currentVersion: String
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanRepo = repoSlug.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trimEnd('/')
        if (cleanRepo.isBlank()) {
            return@withContext UpdateCheckResult.NotConfigured(
                "No update repository configured yet. Enter your GitHub repo (owner/repo) in Settings → App Updates."
            )
        }
        if (!isValidRepoSlug(cleanRepo)) {
            return@withContext UpdateCheckResult.Error(
                "Invalid repository format. Use owner/repo (for example: myname/aio-os)."
            )
        }

        val apiUrl = "https://api.github.com/repos/$cleanRepo/releases/latest"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "AIO-OS-Android-Updater")
            }
            val code = conn.responseCode
            if (code == 404) {
                return@withContext UpdateCheckResult.Error(
                    "No published GitHub release found for $cleanRepo."
                )
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error("GitHub returned HTTP $code.")
            }

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim()
            if (tag.isBlank()) {
                return@withContext UpdateCheckResult.Error("Latest release is missing a tag name.")
            }
            val notes = json.optString("body").trim().ifBlank { "New release available." }

            if (!isNewerVersion(tag, currentVersion)) {
                return@withContext UpdateCheckResult.UpToDate(currentVersion)
            }

            val assets = json.optJSONArray("assets")
            var chosenName: String? = null
            var chosenUrl: String? = null
            var chosenSize = 0L
            var chosenSha256: String? = null

            if (assets != null) {
                // Prefer arm64-v8a / release APK if multiple APKs are uploaded
                var bestScore = -1
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    val url = asset.optString("browser_download_url")
                    if (!name.endsWith(".apk", ignoreCase = true) || !url.startsWith("https://")) continue
                    val score = when {
                        name.contains("arm64", ignoreCase = true) -> 3
                        name.contains("release", ignoreCase = true) -> 2
                        else -> 1
                    }
                    if (score > bestScore) {
                        bestScore = score
                        chosenName = name
                        chosenUrl = url
                        chosenSize = asset.optLong("size", 0L)
                        val digest = asset.optString("digest")
                        chosenSha256 = digest.takeIf { it.startsWith("sha256:", ignoreCase = true) }
                            ?.substringAfter(":")
                            ?.trim()
                    }
                }
            }

            if (chosenUrl == null || chosenName == null) {
                return@withContext UpdateCheckResult.Error(
                    "Release $tag was found, but it does not attach an installable .apk file."
                )
            }

            UpdateCheckResult.UpdateAvailable(
                AppReleaseInfo(
                    tagName = tag,
                    versionName = tag.removePrefix("v").removePrefix("V"),
                    notes = notes.take(1000),
                    apkName = chosenName,
                    apkDownloadUrl = chosenUrl,
                    apkSizeBytes = chosenSize,
                    expectedSha256 = chosenSha256
                )
            )
        } catch (t: Throwable) {
            UpdateCheckResult.Error(t.message ?: "Failed to check for updates.")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeName = release.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(updatesDir, safeName)
        val part = File(updatesDir, "$safeName.part")

        runCatching {
            if (!release.apkDownloadUrl.startsWith("https://")) {
                error("Refusing insecure non-HTTPS update URL.")
            }
            if (part.exists()) part.delete()
            conn = (URL(release.apkDownloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "AIO-OS-Android-Updater")
            }
            val code = conn!!.responseCode
            if (code !in 200..299) {
                error("Download failed with HTTP $code.")
            }
            val total = conn!!.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L

            conn!!.inputStream.use { input ->
                part.outputStream().buffered(64 * 1024).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        downloaded += n
                        if (total > 0L) {
                            onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            }

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!release.expectedSha256.isNullOrBlank() &&
                !actualSha.equals(release.expectedSha256, ignoreCase = true)
            ) {
                part.delete()
                error("Update APK SHA-256 mismatch. Download discarded for safety.")
            }

            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                error("Failed to save downloaded APK.")
            }
            target
        }.onFailure {
            if (part.exists()) part.delete()
        }.also {
            conn?.disconnect()
        }
    }

    /**
     * Returns true if install permission was already granted and installer opened,
     * or false if we redirected the user to enable "Install unknown apps" for this app.
     */
    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remoteParts = parseVersionParts(remoteTag)
        val currentParts = parseVersionParts(currentVersion)
        val len = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until len) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val core = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        return core.split('.')
            .mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
            .ifEmpty { listOf(0) }
    }
}
