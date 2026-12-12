// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import btm.m.auraplayer.BuildConfig
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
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
    private const val CONNECT_TIMEOUT_MS = 3_000
    private const val READ_TIMEOUT_MS = 5_000
    // 单源受 connect/read 超时约束，但 DNS 解析不受它们控制；给整轮竞速一个总预算，
    // 保证所有源都不可达时（含 DNS 卡住）也在个位数秒内失败，而不是无限等待。
    private const val TOTAL_BUDGET_MS = 9_000L

    @Volatile
    var startupUpdateChecked: Boolean = false

    @Volatile
    var startupUpdatePending: UpdateInfo? = null

    /** 最近一次成功解析的 update.json，供「了解更多」复用，避免重复请求。 */
    @Volatile
    var lastUpdateInfo: UpdateInfo? = null

    fun fetchUpdateInfo(): UpdateInfo {
        val feedUrl = BuildConfig.CLIO_UPDATE_FEED_URL
        check(feedUrl.isNotBlank()) {
            "Update feed URL is not configured; build with -PclioGithubRepository=owner/repository"
        }
        val (raw, source) = fetchFirstAvailable(feedUrl, acceptJson = true)
        return parseUpdateInfo(raw).also {
            check(ClioGitHub.isReleaseAsset(it.apkUrl) && it.apkUrl.endsWith(".apk", ignoreCase = true))
        }.copy(feedSource = source).also { lastUpdateInfo = it }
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

    fun fetchReleaseNote(url: String): String? {
        check(ClioGitHub.isReleaseAsset(url))
        return try {
            fetchFirstAvailable(url, acceptJson = false).first.trim().ifEmpty { null }
        } catch (_: UpdateSourceException) {
            null
        }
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
        val candidates = ClioGitHub.candidates(url)
        val executor = Executors.newFixedThreadPool(candidates.size.coerceAtLeast(1)) { runnable ->
            Thread(runnable, "clio-update-fetch").apply { isDaemon = true }
        }
        val completion = ExecutorCompletionService<Pair<String, String>>(executor)
        val attempts = candidates.map { candidate ->
            HttpAttempt(candidate, acceptJson).also { completion.submit(it) }
        }
        var lastError: Throwable? = null
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TOTAL_BUDGET_MS)
        try {
            for (index in attempts.indices) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) break
                val future = completion.poll(remaining, TimeUnit.NANOSECONDS) ?: break
                try {
                    return future.get()
                } catch (error: ExecutionException) {
                    lastError = error.cause ?: error
                }
            }
        } finally {
            attempts.forEach(HttpAttempt::cancel)
            executor.shutdownNow()
        }
        throw UpdateSourceException(candidates, lastError)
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

    private class HttpAttempt(
        private val url: String,
        private val acceptJson: Boolean,
    ) : Callable<Pair<String, String>> {
        @Volatile
        private var connection: HttpURLConnection? = null

        @Volatile
        private var cancelled = false

        override fun call(): Pair<String, String> {
            val active = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                if (acceptJson) setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "ClioPlayer/${BuildConfig.VERSION_NAME}")
            }
            connection = active
            if (cancelled) {
                active.disconnect()
                throw IOException("Cancelled $url")
            }
            return try {
                check(active.responseCode in 200..299) {
                    "HTTP ${active.responseCode} for $url"
                }
                active.inputStream.bufferedReader().use { it.readText() } to ClioGitHub.sourceLabel(url)
            } finally {
                connection = null
                active.disconnect()
            }
        }

        fun cancel() {
            cancelled = true
            runCatching { connection?.disconnect() }
        }
    }
}
