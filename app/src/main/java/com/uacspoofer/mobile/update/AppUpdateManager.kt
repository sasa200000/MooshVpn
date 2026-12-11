package com.uacspoofer.mobile.update

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import com.uacspoofer.mobile.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

internal data class AppRelease(
    val version: String,
    val tagName: String,
    val title: String,
    val notes: String,
    val apkName: String,
    val apkUrl: String,
    val releaseUrl: String,
)

internal sealed interface UpdateCheckResult {
    data object Current : UpdateCheckResult
    data class Available(val release: AppRelease) : UpdateCheckResult
}

internal sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data class Available(val release: AppRelease) : UpdateUiState
    data class Downloading(val release: AppRelease, val progress: Int?) : UpdateUiState
    data class Ready(val release: AppRelease, val message: String) : UpdateUiState
    data class Error(val message: String, val release: AppRelease? = null) : UpdateUiState
}

internal class AppUpdateManager(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    /**
     * Latest release from the GitHub API; when the API is unreachable (rate limit 403, or
     * api.github.com blocked) the tag is read from the /releases/latest redirect instead.
     * Only a version newer than the installed one is ever offered.
     */
    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val variant = resolveInstalledApkVariant()
        val release = try {
            fetchFromApi(variant)
        } catch (apiError: Throwable) {
            if (apiError is kotlinx.coroutines.CancellationException) throw apiError
            if (apiError is ReleaseNotUsable) throw apiError
            runCatching { fetchFromRedirect(variant) }.getOrElse { throw UpdateCheckException(UPDATE_UNREACHABLE) }
        }
        decideUpdate(release, BuildConfig.VERSION_NAME)
    }

    private fun fetchFromApi(variant: String): AppRelease? {
        val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = NETWORK_TIMEOUT_MS
            readTimeout = NETWORK_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "MooshVpn/${BuildConfig.VERSION_NAME}")
        }
        try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) error("GitHub Releases returned HTTP $status")
            return parseReleaseJson(connection.inputStream.bufferedReader().use { it.readText() }, variant)
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchFromRedirect(variant: String): AppRelease {
        val connection = (URL("$RELEASES_URL/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = NETWORK_TIMEOUT_MS
            readTimeout = NETWORK_TIMEOUT_MS
            instanceFollowRedirects = false
            requestMethod = "HEAD"
            setRequestProperty("User-Agent", "MooshVpn/${BuildConfig.VERSION_NAME}")
        }
        try {
            connection.responseCode
            val tag = tagFromLatestRedirect(connection.getHeaderField("Location"))
                ?: error("No release tag in the latest-release redirect")
            return releaseFromTag(tag, variant) ?: error("The latest release has no readable version")
        } finally {
            connection.disconnect()
        }
    }

    suspend fun downloadAndInstall(
        release: AppRelease,
        onProgress: (Int?) -> Unit,
    ) {
        require(Uri.parse(release.apkUrl).scheme.equals("https", ignoreCase = true)) {
            "The release APK does not use HTTPS"
        }
        val downloadManager = appContext.getSystemService(DownloadManager::class.java)
            ?: error("Android Download Manager is unavailable")
        val safeVersion = release.version.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val fileName = "MooshVpn-$safeVersion-${System.currentTimeMillis()}.apk"
        val request = DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle("MooshVpn ${release.version}")
            .setDescription("Downloading the verified GitHub release")
            .setMimeType(APK_MIME_TYPE)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(appContext, Environment.DIRECTORY_DOWNLOADS, fileName)

        val downloadId = downloadManager.enqueue(request)
        withContext(Dispatchers.Main.immediate) { onProgress(0) }

        var lastProgress: Int? = -1
        while (true) {
            val snapshot = queryDownload(downloadManager, downloadId)
            when (snapshot.status) {
                DownloadManager.STATUS_SUCCESSFUL -> return
                DownloadManager.STATUS_FAILED -> error("Download failed (code ${snapshot.reason})")
                DownloadManager.STATUS_PENDING,
                DownloadManager.STATUS_PAUSED,
                DownloadManager.STATUS_RUNNING -> {
                    if (snapshot.progress != lastProgress) {
                        lastProgress = snapshot.progress
                        withContext(Dispatchers.Main.immediate) { onProgress(snapshot.progress) }
                    }
                }
                else -> error("Download stopped unexpectedly")
            }
            delay(DOWNLOAD_POLL_MS)
        }
    }

    /** The release APK that matches this device's ABIs (arm64-v8a preferred, else armeabi-v7a). */
    private fun resolveInstalledApkVariant(): String {
        if (BuildConfig.TV_MODE) return APK_VARIANT_TV
        return deviceApkVariant(Build.SUPPORTED_ABIS)
    }

    private data class DownloadSnapshot(val status: Int, val reason: Int, val progress: Int?)

    private fun queryDownload(downloadManager: DownloadManager, downloadId: Long): DownloadSnapshot {
        downloadManager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
            check(cursor != null && cursor.moveToFirst()) { "Downloaded file is no longer available" }
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            val received = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            val progress = if (total > 0L) ((received * 100L) / total).toInt().coerceIn(0, 100) else null
            return DownloadSnapshot(status, reason, progress)
        }
    }

    companion object {
        internal const val REPOSITORY_URL = "https://github.com/sasa200000/MooshVpn"
        internal const val RELEASES_URL = "$REPOSITORY_URL/releases"
        private const val LATEST_RELEASE_API = "https://api.github.com/repos/sasa200000/MooshVpn/releases/latest"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val PREFERENCES_NAME = "app_update_state"
        private const val NETWORK_TIMEOUT_MS = 12_000
        private const val DOWNLOAD_POLL_MS = 450L

    }
}

internal fun isVersionNewer(candidate: String, current: String): Boolean {
    val candidateParts = versionParts(candidate)
    val currentParts = versionParts(current)
    if (candidateParts.isEmpty() || currentParts.isEmpty()) return false
    for (index in 0 until max(candidateParts.size, currentParts.size)) {
        val candidatePart = candidateParts.getOrElse(index) { 0 }
        val currentPart = currentParts.getOrElse(index) { 0 }
        if (candidatePart != currentPart) return candidatePart > currentPart
    }
    return false
}

private fun versionParts(raw: String): List<Int> =
    extractVersion(raw)?.split('.')?.mapNotNull(String::toIntOrNull).orEmpty()

private fun extractVersion(raw: String): String? =
    Regex("\\d+(?:\\.\\d+)+").find(raw)?.value

/** A release that must not be offered (draft, prerelease or without an APK for this phone). */
internal class ReleaseNotUsable(message: String) : IllegalStateException(message)

/** Every update source failed; the message is a key the UI turns into Persian. */
internal class UpdateCheckException(message: String) : IllegalStateException(message)

internal const val UPDATE_UNREACHABLE = "Update server unreachable"

/** Null for a draft or prerelease: those are never offered. */
internal fun parseReleaseJson(jsonText: String, installedVariant: String): AppRelease? {
    val root = JSONObject(jsonText)
    if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) return null
    val tagName = root.getString("tag_name")
    val version = extractVersion(tagName)
        ?: extractVersion(root.optString("name"))
        ?: throw ReleaseNotUsable("The latest release has no readable version")
    val assets = root.optJSONArray("assets") ?: org.json.JSONArray()
    val apkAssets = buildList {
        for (index in 0 until assets.length()) {
            val asset = assets.getJSONObject(index)
            val name = asset.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            add(ReleaseApkAsset(name = name, url = asset.getString("browser_download_url")))
        }
    }
    val apk = selectReleaseApk(apkAssets, installedVariant)
        ?: throw ReleaseNotUsable("Release $tagName does not include a signed APK for $installedVariant")
    return AppRelease(
        version = version,
        tagName = tagName,
        title = root.optString("name").ifBlank { "MooshVpn $version" },
        notes = root.optString("body"),
        apkName = apk.name,
        apkUrl = apk.url,
        releaseUrl = root.optString("html_url").ifBlank { "${AppUpdateManager.RELEASES_URL}/tag/$tagName" },
    )
}

/** Release built from a tag alone (API unreachable): the asset follows the published name pattern. */
internal fun releaseFromTag(tag: String, installedVariant: String): AppRelease? {
    val version = extractVersion(tag) ?: return null
    val name = mooshvpnApkName(version, installedVariant)
    return AppRelease(
        version = version,
        tagName = tag,
        title = "MooshVpn $version",
        notes = "",
        apkName = name,
        apkUrl = releaseDownloadUrl(AppUpdateManager.REPOSITORY_URL, tag, name),
        releaseUrl = "${AppUpdateManager.RELEASES_URL}/tag/$tag",
    )
}

internal fun decideUpdate(release: AppRelease?, installedVersion: String): UpdateCheckResult =
    if (release != null && isVersionNewer(release.version, installedVersion)) {
        UpdateCheckResult.Available(release)
    } else {
        UpdateCheckResult.Current
    }
