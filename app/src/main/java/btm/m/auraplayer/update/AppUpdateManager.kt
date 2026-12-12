// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import btm.m.auraplayer.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class UpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val releaseNoteUrl: String,
    val apkUrl: String,
    val apkSize: Long,
    val feedSource: String = "",
)

/** 直连与所有镜像都失败。UI 用它区分网络不可达和「已是最新」。 */
internal class UpdateSourceException(
    val attempted: List<String>,
    cause: Throwable?,
) : Exception("All update sources failed: ${attempted.joinToString()}", cause)

internal object AppUpdateManager {
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 8_000

    @Volatile
    var startupUpdateChecked: Boolean = false

    @Volatile
    var startupUpdatePending: UpdateInfo? = null

    fun fetchUpdateInfo(): UpdateInfo {
        val feedUrl = BuildConfig.CLIO_UPDATE_FEED_URL
        check(feedUrl.isNotBlank()) {
            "Update feed URL is not configured; build with -PclioGithubRepository=owner/repository"
        }
        val (raw, source) = fetchFirstAvailable(feedUrl, acceptJson = true)
        return parseUpdateInfo(raw).also {
            check(ClioGitHub.isReleaseAsset(it.apkUrl) && it.apkUrl.endsWith(".apk", ignoreCase = true))
        }.copy(feedSource = source)
    }

    fun parseUpdateInfo(raw: String): UpdateInfo {
        val json = JSONObject(raw)
        val versionCode = json.optString("VersionCode").toLongOrNull() ?: json.optLong("VersionCode", 0L)
        return UpdateInfo(
            versionCode = versionCode,
            versionName = json.getString("VersionName"),
            releaseNoteUrl = json.getString("ReleaseNoteURL"),
            apkUrl = json.getString("APKURL"),
            apkSize = json.optLong("APKSize", 0L),
        )
    }

    fun fetchReleaseNote(url: String): String {
        check(ClioGitHub.isReleaseAsset(url))
        return runCatching { fetchFirstAvailable(url, acceptJson = false).first.trim() }.getOrDefault("")
    }

    /** 依次探测直连/镜像，返回第一个可用的下载地址和来源 host。 */
    fun resolveDownloadUrl(apkUrl: String): Pair<String, String> {
        check(ClioGitHub.isReleaseAsset(apkUrl)) { "Refusing to download from untrusted URL: $apkUrl" }
        val attempted = mutableListOf<String>()
        var lastError: Throwable? = null
        for (candidate in ClioGitHub.candidates(apkUrl)) {
            attempted += candidate
            try {
                probe(candidate)
                return candidate to ClioGitHub.sourceLabel(candidate)
            } catch (error: Throwable) {
                lastError = error
            }
        }
        throw UpdateSourceException(attempted, lastError)
    }

    fun stripMarkdown(value: String): String = value
        .replace(Regex("^\\s{0,3}#{1,6}\\s*", RegexOption.MULTILINE), "")
        .replace(Regex("[*_~`]+"), "")
        .replace(Regex("!\\[([^]]*)]\\([^)]*\\)"), "$1")
        .replace(Regex("\\[([^]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("^\\s*[-+*]\\s+", RegexOption.MULTILINE), "")
        .replace(Regex("^\\s*\\d+[.)]\\s+", RegexOption.MULTILINE), "")

    fun formatApkSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024f)
        else -> "$bytes B"
    }

    fun hasRootAccess(): Boolean = runCatching {
        Runtime.getRuntime().exec(arrayOf("su", "-c", "id")).let { process ->
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.errorStream.close()
            process.waitFor(2, TimeUnit.SECONDS) && output.contains("uid=0")
        }
    }.getOrDefault(false)

    fun installDownloadedApk(context: Context, downloadId: Long): Boolean = runCatching {
        val manager = context.getSystemService(DownloadManager::class.java) ?: return@runCatching false
        val cursor = manager.query(DownloadManager.Query().setFilterById(downloadId)) ?: return@runCatching false
        val uri = cursor.use {
            if (!it.moveToFirst()) return@use null
            it.getString(it.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
        } ?: return@runCatching false
        val path = Uri.parse(uri).path ?: return@runCatching false
        val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "pm install -r $path"))
        process.inputStream.close()
        process.errorStream.close()
        process.waitFor() == 0
    }.getOrDefault(false)

    private fun fetchFirstAvailable(url: String, acceptJson: Boolean): Pair<String, String> {
        val attempted = mutableListOf<String>()
        var lastError: Throwable? = null
        for (candidate in ClioGitHub.candidates(url)) {
            attempted += candidate
            try {
                return httpGet(candidate, acceptJson = acceptJson) to ClioGitHub.sourceLabel(candidate)
            } catch (error: Throwable) {
                lastError = error
            }
        }
        throw UpdateSourceException(attempted, lastError)
    }

    private fun probe(url: String) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=0-0")
            instanceFollowRedirects = true
        }
        try {
            check(connection.responseCode in 200..299) {
                "HTTP ${connection.responseCode} for $url"
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun httpGet(url: String, acceptJson: Boolean): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            if (acceptJson) setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "ClioPlayer/${BuildConfig.VERSION_NAME}")
        }
        return try {
            check(connection.responseCode in 200..299) {
                "HTTP ${connection.responseCode} for $url"
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
