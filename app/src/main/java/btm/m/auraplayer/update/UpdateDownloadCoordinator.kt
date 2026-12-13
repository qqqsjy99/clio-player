// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import btm.m.auraplayer.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** APK 下载状态。UI 直接按这些状态渲染文案与按钮。 */
internal sealed interface ApkDownloadState {
    data object Idle : ApkDownloadState

    data class Preparing(
        val source: String,
        val attempt: Int,
        val totalSources: Int,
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
 * 用 DownloadManager 按「镜像优先、直连兜底」依次下载 APK。
 *
 * 单条 URL 一个任务，任务停滞（15s 内已下载字节数没有增长）或失败时移除任务、
 * 清掉半成品，换下一个候选源；三个源都失败后进入 [ApkDownloadState.Failed]，
 * UI 必须给出错误与重试入口，绝不允许停在 0%。
 */
internal class UpdateDownloadCoordinator(
    private val context: Context,
    private val info: UpdateInfo,
    private val scope: CoroutineScope,
    /** 通知栏描述由 UI 传入，避免在 IO 线程读取 Compose 国际化状态。 */
    private val notificationDescription: String,
    private val onState: (ApkDownloadState) -> Unit,
) {
    private val manager = context.getSystemService(DownloadManager::class.java)

    private var job: Job? = null

    @Volatile
    private var activeDownloadId: Long? = null

    @Volatile
    private var activeFile: File? = null

    val isRunning: Boolean get() = job?.isActive == true

    fun start() {
        if (isRunning) return
        job = scope.launch { run() }
    }

    /** 取消是真实取消：移除 DownloadManager 任务、删除半成品并清空状态。 */
    fun cancel() {
        val id = activeDownloadId
        activeDownloadId = null
        job?.cancel()
        job = null
        Log.i(TAG, "Download cancelled by user (id=$id)")
        if (id != null) quietly { manager?.remove(id) }
        activeFile?.let { file -> quietly { file.delete() } }
        activeFile = null
        onState(ApkDownloadState.Idle)
    }

    private suspend fun run() {
        val downloadManager = manager
        if (downloadManager == null) {
            onState(ApkDownloadState.Failed(emptyList()))
            return
        }
        val candidates = AppUpdateManager.downloadCandidates(info.apkUrl)
        val attempted = mutableListOf<String>()
        for ((index, url) in candidates.withIndex()) {
            val source = ClioGitHub.sourceLabel(url)
            attempted += source
            if (index == 0) {
                onState(ApkDownloadState.Preparing(source, index + 1, candidates.size))
            } else {
                onState(ApkDownloadState.Switching(source, index + 1, candidates.size))
                delay(SWITCH_PAUSE_MS)
            }
            val file = destinationFile() ?: run {
                Log.w(TAG, "External files dir unavailable; cannot download APK")
                continue
            }
            val id = try {
                // NonCancellable：即使这一瞬间用户取消，也要拿到任务 id 才能把它移除。
                withContext(NonCancellable + Dispatchers.IO) {
                    if (file.exists() && !file.delete()) {
                        Log.w(TAG, "Could not delete stale partial file ${file.name}")
                    }
                    enqueue(downloadManager, url, source, file)
                }
            } catch (error: Throwable) {
                Log.w(TAG, "Failed to enqueue download via $source", error)
                continue
            }
            if (!currentCoroutineContext().isActive) {
                // cancel() 与 enqueue 竞态：任务可能已经排入队列，必须一并移除。
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { downloadManager.remove(id) }
                    runCatching { file.delete() }
                }
                throw CancellationException("download cancelled during enqueue")
            }
            activeDownloadId = id
            activeFile = file
            Log.i(TAG, "Download attempt ${index + 1}/${candidates.size} via $source (id=$id, url=$url)")
            onState(ApkDownloadState.Downloading(source, index + 1, candidates.size, 0L, info.apkSize, 0L))

            val result = try {
                monitor(downloadManager, id, source, index + 1, candidates.size)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                AttemptResult.Failed(error.message ?: error.javaClass.simpleName)
            }
            activeDownloadId = null

            when (result) {
                is AttemptResult.Success -> {
                    activeFile = file
                    Log.i(TAG, "Download completed via $source: ${file.absolutePath} (${file.length()} bytes)")
                    onState(ApkDownloadState.Completed(source, file))
                    return
                }
                is AttemptResult.Failed -> {
                    Log.w(TAG, "Download failed via $source: ${result.reason}; trying next source")
                    withContext(Dispatchers.IO) {
                        runCatching { downloadManager.remove(id) }
                        runCatching { file.delete() }
                    }
                }
            }
        }
        activeFile = null
        Log.w(TAG, "All ${candidates.size} download sources failed: ${attempted.joinToString()}")
        onState(ApkDownloadState.Failed(attempted))
    }

    private suspend fun monitor(
        downloadManager: DownloadManager,
        id: Long,
        source: String,
        attempt: Int,
        totalSources: Int,
    ): AttemptResult {
        val tracker = DownloadProgressTracker(STALL_TIMEOUT_MS)
        val startedAt = SystemClock.elapsedRealtime()
        tracker.reset(startedAt)
        var lastLoggedPercent = -1
        while (currentCoroutineContext().isActive) {
            delay(POLL_INTERVAL_MS)
            val snapshot = withContext(Dispatchers.IO) { query(downloadManager, id) }
                ?: return AttemptResult.Failed("下载任务丢失")
            when (snapshot.status) {
                DownloadManager.STATUS_SUCCESSFUL -> return AttemptResult.Success
                DownloadManager.STATUS_FAILED -> return AttemptResult.Failed("下载失败（reason=${snapshot.reason}）")
                else -> Unit
            }
            val now = SystemClock.elapsedRealtime()
            val total = if (snapshot.total > 0L) snapshot.total else info.apkSize
            val progress = tracker.sample(now, snapshot.bytes)
            if (progress.stalled) {
                return AttemptResult.Failed(
                    "停滞 ${STALL_TIMEOUT_MS / 1000}s 无进度（${snapshot.bytes} B）",
                )
            }
            onState(
                ApkDownloadState.Downloading(
                    source = source,
                    attempt = attempt,
                    totalSources = totalSources,
                    bytes = snapshot.bytes,
                    total = total,
                    bytesPerSecond = progress.bytesPerSecond,
                ),
            )
            AppUpdateManager.downloadPercent(snapshot.bytes, total)?.let { percent ->
                if (percent >= lastLoggedPercent + 10) {
                    lastLoggedPercent = percent
                    Log.i(TAG, "Progress via $source: $percent% (${snapshot.bytes}/${total} B, ${progress.bytesPerSecond} B/s)")
                }
            }
        }
        throw CancellationException("download monitor cancelled")
    }

    private fun enqueue(
        downloadManager: DownloadManager,
        url: String,
        source: String,
        file: File,
    ): Long {
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle("Clio Player v${info.versionName}")
            setDescription("$notificationDescription · $source")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, file.name)
            setMimeType("application/vnd.android.package-archive")
            addRequestHeader("User-Agent", "ClioPlayer/${BuildConfig.VERSION_NAME}")
        }
        return downloadManager.enqueue(request)
    }

    private fun destinationFile(): File? {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
        val name = "ClioPlayer-v${info.versionName.replace(' ', '-')}.apk"
        return File(dir, name)
    }

    private data class Snapshot(
        val status: Int,
        val reason: Int,
        val bytes: Long,
        val total: Long,
    )

    private fun query(downloadManager: DownloadManager, id: Long): Snapshot? {
        val cursor = downloadManager.query(DownloadManager.Query().setFilterById(id)) ?: return null
        return cursor.use {
            if (!it.moveToFirst()) return null
            Snapshot(
                status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                bytes = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
            )
        }
    }

    private inline fun quietly(block: () -> Unit) {
        runCatching { block() }
    }

    private sealed interface AttemptResult {
        data object Success : AttemptResult
        data class Failed(val reason: String) : AttemptResult
    }

    private companion object {
        const val TAG = "ClioUpdate"
        const val POLL_INTERVAL_MS = 500L
        const val STALL_TIMEOUT_MS = 15_000L
        const val SWITCH_PAUSE_MS = 400L
    }
}
