package com.smartnotes.tablet.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.smartnotes.tablet.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@Serializable
data class GitHubReleaseAsset(
    val name: String,
    @SerialName("browser_download_url") val browserDownloadUrl: String,
    val size: Long = 0L,
)

@Serializable
data class GitHubReleaseResponse(
    @SerialName("tag_name") val tagName: String,
    val name: String = "",
    val body: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubReleaseAsset> = emptyList(),
)

data class UpdateCheckResult(
    val updateAvailable: Boolean,
    val currentVersion: String,
    val latestVersion: String,
    val changelog: String,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long = 0L,
    val releaseUrl: String = "",
    val noReleasePublishedYet: Boolean = false,
)

enum class InstallLaunchResult {
    LAUNCHED_INSTALLER,
    NEEDS_UNKNOWN_SOURCES_PERMISSION,
    DISABLED,
    FILE_MISSING,
}

/**
 * Self-update client using GitHub Releases (/repos/{owner}/{repo}/releases/latest).
 * Active ONLY in the `github` productFlavor (BuildConfig.ENABLE_GITHUB_UPDATER == true).
 */
class GitHubUpdater(
    private val context: Context,
    private val ownerRepo: String = BuildConfig.GITHUB_REPO,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun isEnabled(): Boolean = BuildConfig.ENABLE_GITHUB_UPDATER

    suspend fun checkForUpdate(): Result<UpdateCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            val currentClean = BuildConfig.VERSION_NAME.removePrefix("v").trim()
            val req = Request.Builder()
                .url("https://api.github.com/repos/$ownerRepo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "SmartNotes-Android/$currentClean")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    return@runCatching UpdateCheckResult(
                        updateAvailable = false,
                        currentVersion = currentClean,
                        latestVersion = currentClean,
                        changelog = "Nu există încă niciun release publicat pe GitHub.",
                        apkDownloadUrl = null,
                        releaseUrl = "https://github.com/$ownerRepo/releases",
                        noReleasePublishedYet = true,
                    )
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("GitHub API a returnat HTTP ${resp.code}")
                }
                val body = resp.body?.string() ?: throw IllegalStateException("Răspuns gol de la GitHub")
                val release = json.decodeFromString<GitHubReleaseResponse>(body)
                val latestClean = release.tagName.removePrefix("v").trim()
                val apkAsset = selectBestApkAsset(release.assets)

                UpdateCheckResult(
                    updateAvailable = !release.draft &&
                        compareSemVer(latestClean, currentClean) > 0 &&
                        apkAsset != null,
                    currentVersion = currentClean,
                    latestVersion = latestClean,
                    changelog = release.body.ifBlank { release.name.ifBlank { "Actualizare nouă disponibilă." } },
                    apkDownloadUrl = apkAsset?.browserDownloadUrl,
                    apkSizeBytes = apkAsset?.size ?: 0L,
                    releaseUrl = release.htmlUrl.ifBlank { "https://github.com/$ownerRepo/releases/tag/${release.tagName}" },
                )
            }
        }
    }

    suspend fun downloadApk(
        url: String,
        onProgress: (Float) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Clean up any stale update files before downloading
            dir.listFiles()?.forEach { it.delete() }
            val tempFile = File(dir, "smartnotes-update.apk.tmp")
            val finalFile = File(dir, "smartnotes-update.apk")

            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "SmartNotes-Android/${BuildConfig.VERSION_NAME}")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Descărcare eșuată (HTTP ${resp.code})")
                }
                val respBody = resp.body ?: throw IllegalStateException("Fișier APK gol")
                val totalBytes = respBody.contentLength()
                var downloadedBytes = 0L
                val buffer = ByteArray(16 * 1024)

                respBody.byteStream().use { input ->
                    FileOutputStream(tempFile).use { fos ->
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            fos.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0L) {
                                onProgress((downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                        fos.flush()
                    }
                }
            }

            if (!tempFile.exists() || tempFile.length() < 50_000L) {
                tempFile.delete()
                throw IllegalStateException("Fișierul APK descărcat este incomplet sau invalid.")
            }
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(1f)
            finalFile
        }
    }

    fun installApk(apkFile: File): InstallLaunchResult {
        if (!isEnabled()) return InstallLaunchResult.DISABLED
        if (!apkFile.exists() || apkFile.length() < 50_000L) return InstallLaunchResult.FILE_MISSING

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return InstallLaunchResult.NEEDS_UNKNOWN_SOURCES_PERMISSION
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return InstallLaunchResult.LAUNCHED_INSTALLER
    }

    companion object {
        fun selectBestApkAsset(assets: List<GitHubReleaseAsset>): GitHubReleaseAsset? {
            val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
            if (apks.isEmpty()) return null
            return apks.firstOrNull { it.name.contains("github", ignoreCase = true) }
                ?: apks.firstOrNull { !it.name.contains("play", ignoreCase = true) }
                ?: apks.first()
        }

        fun compareSemVer(a: String, b: String): Int {
            val cleanA = a.removePrefix("v").trim().substringBefore("-")
            val cleanB = b.removePrefix("v").trim().substringBefore("-")
            val pa = cleanA.split(".").map { it.toIntOrNull() ?: 0 }
            val pb = cleanB.split(".").map { it.toIntOrNull() ?: 0 }
            val len = maxOf(pa.size, pb.size)
            for (i in 0 until len) {
                val va = pa.getOrElse(i) { 0 }
                val vb = pb.getOrElse(i) { 0 }
                if (va != vb) return va.compareTo(vb)
            }
            return 0
        }
    }
}
