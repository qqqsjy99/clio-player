// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/** APK 下载状态。UI 直接按这些状态渲染文案与按钮。 */
internal sealed interface ApkDownloadState {
    data object Idle : ApkDownloadState

    data class Preparing(
        val source: String,
        val attempt: Int,
        val totalSources: Int,
        /** 连接阶段已经等待的秒数，UI 用它显示「已等待 Ns」。 */
        val elapsedSeconds: Long = 0L,
    ) : ApkDownloadState

    data class Downloading(
        val source: String,
        val attempt: Int,
        val totalSources: Int,
        val bytes: Long,
        val total: Long,
        val bytesPerSecond: Long,
    ) : ApkDownloadState {
        val percent: Int? get() = AppUpdateManager.downloadPercent(bytes, total)
    }

    data class Switching(
        val nextSource: String,
        val attempt: Int,
        val totalSources: Int,
    ) : ApkDownloadState

    data class Completed(
        val source: String,
        val file: File,
    ) : ApkDownloadState

    data class Failed(
        val attempted: List<String>,
    ) : ApkDownloadState
}

/**
 * 在应用内用 OkHttp 按「镜像优先、直连兜底」流式下载 APK。
 *
 * 不用系统 DownloadManager：它在部分厂商系统上从 enqueue 到真正开始下载会排队很久，
 * 用户点完按钮后长时间没有任何反馈。这里由应用自己持有连接，点击当帧就同步把状态
 * 置为 [ApkDownloadState.Preparing]，随后每 500ms 刷新「已等待 Ns」，第一字节到达后
 * 每 ~300ms 回调真实字节数与速度。
 *
 * 单个源停滞（15s 没有收到任何字节）或校验失败时关闭连接、删除半成品，换下一个候选源；
 * 三个源都失败后进入 [ApkDownloadState.Failed]，UI 必须给出错误与重试入口。
 */
internal class UpdateDownloadCoordinator(
    context: Context,
    private val info: UpdateInfo,
    private val scope: CoroutineScope,
    /** 通知栏描述由 UI 传入，避免在 IO 线程读取 Compose 国际化状态。 */
    private val notificationDescription: String,
    private val onState: (ApkDownloadState) -> Unit,
) {
    private val appContext = context.applicationContext

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        // 单次 read 超过 15s 没有任何数据即视为停滞，触发换源。
        .readTimeout(STALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .writeTimeout(STALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        // 换源由本类负责，避免 OkHttp 在同一个失败源上反复重试拖慢反馈。
        .retryOnConnectionFailure(false)
        .build()

    private val notifications = DownloadNotification(appContext, info, notificationDescription)

    private var job: Job? = null

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var activeFile: File? = null

    val isRunning: Boolean get() = job?.isActive == true

    fun start() {
        if (isRunning) return
        val candidates = runCatching { AppUpdateManager.downloadCandidates(info.apkUrl) }
            .getOrElse { error ->
                Log.w(TAG, "Cannot build download candidates", error)
                emptyList()
            }
        if (candidates.isEmpty()) {
            onState(ApkDownloadState.Failed(emptyList()))
            return
        }
        // 关键：在调用线程（Compose 点击回调所在的主线程）同步置为 Preparing，
        // 绝不等待协程调度，保证点击后下一帧 UI 就有变化。
        val source = ClioGitHub.sourceLabel(candidates.first())
        notifications.reset()
        onState(ApkDownloadState.Preparing(source, 1, candidates.size, 0L))
        Log.i(
            TAG,
            "Preparing emitted synchronously source=$source attempt=1/${candidates.size} " +
                "at=${SystemClock.elapsedRealtime()}",
        )
        job = scope.launch { run(candidates) }
    }

    /** 取消是真实取消：取消协程、关闭连接、删除半成品并清空状态。 */
    fun cancel() {
        Log.i(TAG, "Download cancelled by user at=${SystemClock.elapsedRealtime()}")
        job?.cancel()
        job = null
        activeCall?.cancel()
        activeCall = null
        activeFile?.let { file -> runCatching { file.delete() } }
        activeFile = null
        notifications.cancel()
        onState(ApkDownloadState.Idle)
    }

    private suspend fun run(candidates: List<String>) {
        val attempted = mutableListOf<String>()
        for ((index, url) in candidates.withIndex()) {
            val source = ClioGitHub.sourceLabel(url)
            attempted += source
            if (index > 0) {
                onState(ApkDownloadState.Switching(source, index + 1, candidates.size))
                Log.i(
                    TAG,
                    "Switching to source ${index + 1}/${candidates.size}: $source " +
                        "at=${SystemClock.elapsedRealtime()}",
                )
                delay(SWITCH_PAUSE_MS)
            }
            when (val result = attempt(url, source, index + 1, candidates.size)) {
                is AttemptResult.Success -> {
                    activeFile = result.file
                    Log.i(
                        TAG,
                        "Download completed via $source: ${result.file.absolutePath} " +
                            "(${result.file.length()} bytes) at=${SystemClock.elapsedRealtime()}",
                    )
                    notifications.cancel()
                    onState(ApkDownloadState.Completed(source, result.file))
                    return
                }
                is AttemptResult.Failed -> {
                    Log.w(TAG, "Download failed via $source: ${result.reason}; trying next source")
                    result.file?.let { file ->
                        withContext(NonCancellable + Dispatchers.IO) {
                            runCatching { file.delete() }
                        }
                    }
                }
                AttemptResult.Cancelled -> throw CancellationException("download cancelled")
            }
        }
        activeFile = null
        notifications.cancel()
        Log.w(TAG, "All ${candidates.size} download sources failed: ${attempted.joinToString()}")
        onState(ApkDownloadState.Failed(attempted))
    }

    private suspend fun attempt(
        url: String,
        source: String,
        attempt: Int,
        totalSources: Int,
    ): AttemptResult = coroutineScope {
        val file = destinationFile()
            ?: return@coroutineScope AttemptResult.Failed("外部下载目录不可用", null)
        // 换源前先删掉上一个源的半成品，避免旧文件被误当成新文件。
        withContext(Dispatchers.IO) {
            if (file.exists() && !file.delete()) {
                Log.w(TAG, "Could not delete stale partial file ${file.name}")
            }
        }

        val call = runCatching {
            client.newCall(
                Request.Builder()
                    .url(url)
                    .header("User-Agent", "ClioPlayer/${BuildConfig.VERSION_NAME}")
                    .header(
                        "Accept",
                        "application/vnd.android.package-archive,application/octet-stream,*/*",
                    )
                    .build(),
            )
        }.getOrElse { error ->
            return@coroutineScope AttemptResult.Failed(
                "无法创建下载请求：${error.message ?: error.javaClass.simpleName}",
                file,
            )
        }
        activeCall = call
        activeFile = file
        val startedAt = SystemClock.elapsedRealtime()
        val connected = AtomicBoolean(false)
        val connectTimedOut = AtomicBoolean(false)

        // 连接阶段每秒（500ms 采样）刷新「正在连接 <源> … 已等待 Ns」，让用户始终看到动作。
        val ticker = launch {
            while (isActive && !connected.get()) {
                val waited = SystemClock.elapsedRealtime() - startedAt
                if (waited >= CONNECT_TIMEOUT_MS) {
                    connectTimedOut.set(true)
                    Log.w(TAG, "Connect timeout after ${waited}ms via $source; cancelling call")
                    call.cancel()
                    return@launch
                }
                onState(ApkDownloadState.Preparing(source, attempt, totalSources, waited / 1000L))
                delay(CONNECT_TICK_MS)
            }
        }

        try {
            withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    connected.set(true)
                    ticker.cancel()
                    if (response.code != 200) {
                        throw DownloadFailure("HTTP ${response.code}")
                    }
                    val body = response.body ?: throw DownloadFailure("响应体为空")
                    val declared = body.contentLength()
                    if (info.apkSize > 0L && declared > 0L && !sizeMatches(declared, info.apkSize)) {
                        throw DownloadFailure(
                            "Content-Length ${declared}B 与 APKSize ${info.apkSize}B 相差超过 1%",
                        )
                    }
                    val total = if (declared > 0L) declared else info.apkSize
                    body.byteStream().use { input ->
                        file.outputStream().buffered().use { output ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            var bytes = 0L
                            var lastEmitAt = 0L
                            var sampleAt = startedAt
                            var sampleBytes = 0L
                            var speed = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                val now = SystemClock.elapsedRealtime()
                                if (bytes == 0L) {
                                    if (read < 2 ||
                                        buffer[0].toInt() != ZIP_MAGIC_P ||
                                        buffer[1].toInt() != ZIP_MAGIC_K
                                    ) {
                                        throw DownloadFailure("响应不是 APK（缺少 ZIP 魔数）")
                                    }
                                    Log.i(
                                        TAG,
                                        "First byte via $source after ${now - startedAt} ms at=$now",
                                    )
                                }
                                output.write(buffer, 0, read)
                                bytes += read
                                if (now - lastEmitAt >= PROGRESS_INTERVAL_MS) {
                                    val elapsed = (now - sampleAt).coerceAtLeast(1L)
                                    speed = ((bytes - sampleBytes) * 1000L / elapsed).coerceAtLeast(0L)
                                    sampleAt = now
                                    sampleBytes = bytes
                                    lastEmitAt = now
                                    emitProgress(source, attempt, totalSources, bytes, total, speed, now)
                                }
                            }
                            output.flush()
                            val finishedAt = SystemClock.elapsedRealtime()
                            val finalSpeed = if (finishedAt > startedAt) {
                                bytes * 1000L / (finishedAt - startedAt)
                            } else {
                                speed
                            }
                            emitProgress(
                                source,
                                attempt,
                                totalSources,
                                bytes,
                                total,
                                finalSpeed,
                                finishedAt,
                            )
                            if (info.apkSize > 0L && !sizeMatches(bytes, info.apkSize)) {
                                throw DownloadFailure(
                                    "实际大小 ${bytes}B 与 APKSize ${info.apkSize}B 相差超过 1%",
                                )
                            }
                            Log.i(
                                TAG,
                                "Body received via $source: $bytes bytes in " +
                                    "${finishedAt - startedAt} ms",
                            )
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (!currentCoroutineContext().isActive) {
                throw CancellationException("download cancelled")
            }
            val reason = when {
                connectTimedOut.get() || (error is SocketTimeoutException && !connected.get()) ->
                    "连接超时（${CONNECT_TIMEOUT_MS / 1000}s）"
                error is SocketTimeoutException -> "停滞 ${STALL_TIMEOUT_MS / 1000}s 无数据"
                else -> error.message ?: error.javaClass.simpleName
            }
            return@coroutineScope AttemptResult.Failed(reason, file)
        } finally {
            ticker.cancel()
            activeCall = null
        }
        AttemptResult.Success(file)
    }

    private fun emitProgress(
        source: String,
        attempt: Int,
        totalSources: Int,
        bytes: Long,
        total: Long,
        speed: Long,
        at: Long,
    ) {
        onState(
            ApkDownloadState.Downloading(
                source = source,
                attempt = attempt,
                totalSources = totalSources,
                bytes = bytes,
                total = total,
                bytesPerSecond = speed,
            ),
        )
        notifications.progress(bytes, total, speed)
        Log.i(
            TAG,
            "Progress via $source: $bytes/$total B ${speed} B/s at=$at",
        )
    }

    private fun destinationFile(): File? {
        val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
        val name = "ClioPlayer-v${info.versionName.replace(' ', '-')}.apk"
        return File(dir, name)
    }

    private fun sizeMatches(actual: Long, expected: Long): Boolean {
        if (expected <= 0L) return true
        return abs(actual - expected) * 100L <= expected
    }

    private sealed interface AttemptResult {
        data class Success(val file: File) : AttemptResult
        data class Failed(val reason: String, val file: File?) : AttemptResult
        data object Cancelled : AttemptResult
    }

    private class DownloadFailure(message: String) : IOException(message)

    /** 常驻进度通知；没有通知权限时静默跳过，不影响下载。 */
    private class DownloadNotification(
        private val context: Context,
        private val info: UpdateInfo,
        private val description: String,
    ) {
        private val manager = NotificationManagerCompat.from(context)
        private val enabled: Boolean = canPost()
        private var lastPercent = -1

        init {
            if (enabled) {
                runCatching {
                    val nm = context.getSystemService(NotificationManager::class.java)
                    if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                        nm.createNotificationChannel(
                            NotificationChannel(
                                CHANNEL_ID,
                                "App updates",
                                NotificationManager.IMPORTANCE_LOW,
                            ).apply {
                                setShowBadge(false)
                                setSound(null, null)
                            },
                        )
                    }
                }
            }
        }

        private fun canPost(): Boolean {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            return granted && manager.areNotificationsEnabled()
        }

        fun progress(bytes: Long, total: Long, speed: Long) {
            if (!enabled) return
            val percent = AppUpdateManager.downloadPercent(bytes, total)
            if (percent != null && percent == lastPercent) return
            lastPercent = percent ?: -1
            val text = buildString {
                append(description)
                percent?.let { append(" · ").append(it).append('%') }
                val formatted = AppUpdateManager.formatDownloadSpeed(speed)
                if (formatted.isNotEmpty()) append(" · ").append(formatted)
            }
            val builder = baseBuilder()
                .setContentText(text)
                .setOnlyAlertOnce(true)
            if (percent != null) {
                builder.setProgress(100, percent, false)
            } else {
                builder.setProgress(0, 0, true)
            }
            runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
        }

        fun reset() {
            lastPercent = -1
        }

        fun cancel() {
            if (!enabled) return
            runCatching { manager.cancel(NOTIFICATION_ID) }
        }

        private fun baseBuilder(): NotificationCompat.Builder =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_clio)
                .setContentTitle("Clio Player v${info.versionName}")
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)

        private companion object {
            const val CHANNEL_ID = "app-updates"
            const val NOTIFICATION_ID = 0x0C10
        }
    }

    private companion object {
        const val TAG = "ClioUpdate"
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val STALL_TIMEOUT_MS = 15_000L
        const val CONNECT_TICK_MS = 500L
        const val PROGRESS_INTERVAL_MS = 300L
        const val SWITCH_PAUSE_MS = 300L
        const val BUFFER_SIZE = 64 * 1024
        const val ZIP_MAGIC_P = 0x50
        const val ZIP_MAGIC_K = 0x4B
    }
}
