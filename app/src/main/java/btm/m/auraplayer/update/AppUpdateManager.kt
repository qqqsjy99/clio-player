// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import btm.m.auraplayer.BuildConfig
import org.json.JSONObject
import java.io.File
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

/** 拉起系统安装器的结果。UI 需要区分「权限缺失」并跳转设置，不能静默失败。 */
internal sealed interface InstallLaunchResult {
    data object Launched : InstallLaunchResult
    data object PermissionRequired : InstallLaunchResult
    data class Failed(val message: String) : InstallLaunchResult
}

internal object AppUpdateManager {
    private const val CONNECT_TIMEOUT_MS = 3_000
    private const val READ_TIMEOUT_MS = 5_000
    // 单源受 connect/read 超时约束，但 DNS 解析不受它们控制；给整轮竞速一个总预算，
    // 保证所有源都不可达时（含 DNS 卡住）也在个位数秒内失败，而不是无限等待。
    private const val TOTAL_BUDGET_MS = 9_000L
    /** 两个镜像 + 直连，最多尝试三个源。 */
    const val DOWNLOAD_MAX_SOURCES = 3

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

    /**
     * APK 下载候选源：镜像优先、直连兜底，最多三个。
     * 与 update.json 共用 [ClioGitHub.mirrors]。
     */
    fun downloadCandidates(apkUrl: String): List<String> {
        check(ClioGitHub.isReleaseAsset(apkUrl)) { "Refusing to download from untrusted URL: $apkUrl" }
        return ClioGitHub.downloadCandidates(apkUrl).take(DOWNLOAD_MAX_SOURCES)
    }

    fun downloadPercent(bytes: Long, total: Long): Int? =
        if (total > 0L) ((bytes.coerceAtLeast(0L) * 100L) / total).toInt().coerceIn(0, 100) else null

    fun formatDownloadSpeed(bytesPerSecond: Long): String = when {
        bytesPerSecond >= 1024L * 1024L ->
            String.format(Locale.US, "%.1f MB/s", bytesPerSecond / (1024f * 1024f))
        bytesPerSecond >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSecond / 1024f)
        bytesPerSecond > 0L -> "$bytesPerSecond B/s"
        else -> ""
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

    /** Root 静默安装：直接用下载完成的文件路径。 */
    fun installApkSilently(path: String): Boolean = runCatching {
        val file = File(path)
        if (!file.isFile || file.length() == 0L) return@runCatching false
        val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "pm install -r ${file.absolutePath}"))
        process.inputStream.close()
        process.errorStream.close()
        process.waitFor() == 0
    }.getOrDefault(false)

    fun hasInstallPermission(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** 跳转「安装未知应用」授权页；厂商系统没有对应页面时退回通用的应用详情页。 */
    fun openInstallPermissionSettings(context: Context) {
        val packageUri = Uri.parse("package:${context.packageName}")
        val direct = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri)
        if (runCatching { context.startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
        runCatching { context.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /**
     * 用 FileProvider 暴露下载目录里的 APK 并拉起系统安装器。
     * DownloadManager 的 content:// URI 只授权给本应用，直接交给安装器在 Android 17 上会读不到文件；
     * 这里改为把 getExternalFilesDir/Download 下的真实文件经 FileProvider 授权给安装器。
     */
    fun launchInstaller(context: Context, apk: File): InstallLaunchResult {
        if (!apk.isFile || apk.length() == 0L) {
            return InstallLaunchResult.Failed("安装包不存在或为空")
        }
        if (!hasInstallPermission(context)) return InstallLaunchResult.PermissionRequired
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.preset-files", apk)
        }.getOrElse { error ->
            Log.w("ClioUpdate", "FileProvider cannot expose ${apk.absolutePath}", error)
            return InstallLaunchResult.Failed("无法读取安装包（FileProvider 配置错误）")
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            clipData = ClipData.newRawUri("", uri)
        }
        return try {
            context.startActivity(intent)
            InstallLaunchResult.Launched
        } catch (error: android.content.ActivityNotFoundException) {
            Log.w("ClioUpdate", "No package installer activity", error)
            InstallLaunchResult.Failed("未找到系统安装器")
        } catch (error: SecurityException) {
            Log.w("ClioUpdate", "Installer intent denied", error)
            InstallLaunchResult.Failed("系统拒绝了安装请求")
        }
    }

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
