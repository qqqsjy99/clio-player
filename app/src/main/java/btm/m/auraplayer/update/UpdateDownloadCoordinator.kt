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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** APK 下载状态。UI 直接按这些状态渲染文案与按钮。 */
internal sealed interface ApkDownloadState {
    data object Idle : ApkDownloadState

    data class Preparing(
        /** 连接阶段可能是多个并行竞速的源，用 " / " 连接后展示。 */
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
        /** 重新竞速的剩余源，用 " / " 连接后展示。 */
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
 * 在应用内用 OkHttp 并行竞速下载 APK。
 *
 * 不用系统 DownloadManager：它在部分厂商系统上从 enqueue 到真正开始下载会排队很久，
 * 用户点完按钮后长时间没有任何反馈。这里由应用自己持有连接，点击当帧就同步把状态
 * 置为 [ApkDownloadState.Preparing]，随后每 500ms 刷新「已等待 Ns」。
 *
 * 点击后同时向所有候选源发起连接，每个源写自己的 `.part` 文件；第一个返回 HTTP 200
 * 且前两个字节是 ZIP 魔数（PK）的源赢得本轮，其余 Call 立即取消并删除半成品。赢家
 * 传输中 15s 没有新字节时取消它，用剩余源再并行抢一轮；所有源都失败才进入
 * [ApkDownloadState.Failed]。第一字节到达后每 ~300ms 回调真实字节数与速度。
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
        // 单次 read 超过 15s 没有任何数据即视为停滞：赢家被取消并重新竞速。
        .readTimeout(STALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .writeTimeout(STALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        // 换源由本类负责，避免 OkHttp 在同一个失败源上反复重试拖慢反馈。
        .retryOnConnectionFailure(false)
        .build()

    private val notifications = DownloadNotification(appContext, info, notificationDescription)

    private var job: Job? = null

    /** 当前所有活跃的 Call（并行竞速时最多三个）；取消时全部 cancel。 */
    private val activeCalls = ConcurrentHashMap.newKeySet<Call>()

    /** 本次下载创建过的 .part 文件；取消时全部删除。 */
    private val activeParts = ConcurrentHashMap.newKeySet<File>()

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
        val startedAt = SystemClock.elapsedRealtime()
        val labels = candidates.joinToString(RACE_SEPARATOR) { ClioGitHub.sourceLabel(it) }
        // 关键：在调用线程（Compose 点击回调所在的主线程）同步置为 Preparing，
        // 绝不等待协程调度，保证点击后下一帧 UI 就有变化。
        notifications.reset()
        onState(ApkDownloadState.Preparing(labels, 1, candidates.size, 0L))
        Log.i(
            TAG,
            "Preparing emitted synchronously sources=$labels attempt=1/${candidates.size} " +
                "at=$startedAt",
        )
        job = scope.launch { run(candidates, startedAt) }
    }

    /** 取消是真实取消：取消协程、关闭所有连接、删除所有半成品并清空状态。 */
    fun cancel() {
        Log.i(TAG, "Download cancelled by user at=${SystemClock.elapsedRealtime()}")
        job?.cancel()
        job = null
        activeCalls.forEach { call -> runCatching { call.cancel() } }
        activeCalls.clear()
        deleteAllParts()
        activeParts.clear()
        notifications.cancel()
        onState(ApkDownloadState.Idle)
    }

    private suspend fun run(candidates: List<String>, startedAt: Long) {
        withContext(Dispatchers.IO) { deleteAllParts() }
        val total = candidates.size
        val attempted = linkedSetOf<String>()
        var pool = candidates.mapIndexed { index, url ->
            Candidate(index = index, url = url, source = ClioGitHub.sourceLabel(url))
        }
        var round = 0
        while (pool.isNotEmpty()) {
            round++
            if (round > 1) {
                val labels = pool.joinToString(RACE_SEPARATOR) { it.source }
                onState(ApkDownloadState.Switching(labels, round, total))
                Log.i(
                    TAG,
                    "Re-racing remaining sources=$labels round=$round " +
                        "at=${SystemClock.elapsedRealtime()}",
                )
                delay(SWITCH_PAUSE_MS)
            }
            when (val outcome = raceRound(pool, round, total, startedAt)) {
                is RoundOutcome.Success -> {
                    Log.i(
                        TAG,
                        "Download completed via ${outcome.candidate.source}: " +
                            "${outcome.file.absolutePath} (${outcome.file.length()} bytes) " +
                            "at=${SystemClock.elapsedRealtime()}",
                    )
                    notifications.cancel()
                    onState(ApkDownloadState.Completed(outcome.candidate.source, outcome.file))
                    return
                }
                is RoundOutcome.WinnerFailed -> {
                    attempted += outcome.candidate.source
                    Log.w(
                        TAG,
                        "Winner ${outcome.candidate.source} failed: ${outcome.reason}; " +
                            "re-racing with remaining sources",
                    )
                    pool = pool.filterNot { it.url == outcome.candidate.url }
                }
                is RoundOutcome.AllFailed -> {
                    attempted += outcome.failed.map { it.source }
                    pool = emptyList()
                }
            }
        }
        notifications.cancel()
        Log.w(TAG, "All ${candidates.size} download sources failed: ${attempted.joinToString()}")
        onState(ApkDownloadState.Failed(attempted.toList()))
    }

    /**
     * 一轮并行竞速：所有候选源同时连接，先完成 HTTP 200 + PK 校验的源获胜，
     * 其余 Call 立刻取消。返回赢家的最终结果（成功或传输中失败）。
     */
    private suspend fun raceRound(
        pool: List<Candidate>,
        round: Int,
        total: Int,
        startedAt: Long,
    ): RoundOutcome = coroutineScope {
        val labels = pool.joinToString(RACE_SEPARATOR) { it.source }
        onState(ApkDownloadState.Preparing(labels, round, total, 0L))
        Log.i(
            TAG,
            "Race started round=$round sources=$labels at=${SystemClock.elapsedRealtime()}",
        )

        val signals = Channel<Signal>(Channel.UNLIMITED)
        val winnerSlot = AtomicReference<Candidate?>(null)
        val calls = ConcurrentHashMap<Candidate, Call>()

        // 连接阶段每 500ms 刷新一次「已等待 Ns」，赢家确定后停止。
        val ticker = launch {
            var waitedMs = 0L
            while (isActive && winnerSlot.get() == null) {
                delay(CONNECT_TICK_MS)
                waitedMs += CONNECT_TICK_MS
                if (winnerSlot.get() == null) {
                    onState(ApkDownloadState.Preparing(labels, round, total, waitedMs / 1000L))
                }
            }
        }

        val jobs = pool.associateWith { candidate ->
            launch(Dispatchers.IO) {
                attemptSource(candidate, winnerSlot, round, total, startedAt, signals, calls)
            }
        }

        var failed = 0
        var outcome: RoundOutcome? = null
        try {
            while (outcome == null) {
                when (val signal = signals.receive()) {
                    is Signal.Won -> {
                        ticker.cancel()
                        Log.i(
                            TAG,
                            "Race winner=${signal.candidate.source} round=$round " +
                                "at=${SystemClock.elapsedRealtime()}",
                        )
                        // 立刻取消其余 Call；它们的协程会在 finally 里删除各自的 .part。
                        jobs.forEach { (candidate, attemptJob) ->
                            if (candidate != signal.candidate) {
                                calls[candidate]?.let { call -> runCatching { call.cancel() } }
                                attemptJob.cancel()
                            }
                        }
                        outcome = when (val result = signal.final.await()) {
                            is AttemptOutcome.WonSuccess ->
                                RoundOutcome.Success(result.candidate, result.file)
                            is AttemptOutcome.WonFailed ->
                                RoundOutcome.WinnerFailed(result.candidate, result.reason)
                            else -> RoundOutcome.WinnerFailed(signal.candidate, "下载中断")
                        }
                    }
                    is Signal.Failed -> {
                        failed++
                        Log.w(
                            TAG,
                            "Race attempt failed via ${signal.candidate.source}: ${signal.reason}",
                        )
                        if (failed >= pool.size) {
                            outcome = RoundOutcome.AllFailed(pool)
                        }
                    }
                }
            }
        } finally {
            ticker.cancel()
        }
        outcome
    }

    /**
     * 单个源的竞速尝试。连接、校验 HTTP 200 / Content-Length / ZIP 魔数；通过后
     * 抢占赢家位置并继续把整个响应流写入自己的 `.part`，失败时返回原因。
     */
    private suspend fun attemptSource(
        candidate: Candidate,
        winnerSlot: AtomicReference<Candidate?>,
        round: Int,
        total: Int,
        startedAt: Long,
        signals: Channel<Signal>,
        calls: MutableMap<Candidate, Call>,
    ): AttemptOutcome {
        val part = partFile(candidate)
        if (part == null) {
            signals.trySend(Signal.Failed(candidate, "外部下载目录不可用"))
            return AttemptOutcome.Failed
        }
        runCatching { if (part.exists()) part.delete() }
        activeParts += part

        val call = try {
            client.newCall(buildRequest(candidate.url))
        } catch (error: Throwable) {
            signals.trySend(
                Signal.Failed(
                    candidate,
                    "无法创建下载请求：${error.message ?: error.javaClass.simpleName}",
                ),
            )
            activeParts -= part
            runCatching { part.delete() }
            return AttemptOutcome.Failed
        }
        calls[candidate] = call
        activeCalls += call
        var won = false
        var deferred: CompletableDeferred<AttemptOutcome>? = null
        try {
            currentCoroutineContext().ensureActive()
            call.execute().use { response ->
                if (response.code != 200) {
                    return failOrLose(candidate, winnerSlot, signals, "HTTP ${response.code}")
                }
                val body = response.body
                    ?: return failOrLose(candidate, winnerSlot, signals, "响应体为空")
                val declared = body.contentLength()
                if (info.apkSize > 0L && declared > 0L && !sizeMatches(declared, info.apkSize)) {
                    return failOrLose(
                        candidate,
                        winnerSlot,
                        signals,
                        "Content-Length ${declared}B 与 APKSize ${info.apkSize}B 相差超过 1%",
                    )
                }
                val totalBytes = if (declared > 0L) declared else info.apkSize
                body.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    val firstRead = input.read(buffer)
                    val firstByteAt = SystemClock.elapsedRealtime()
                    if (firstRead < 2 ||
                        buffer[0].toInt() != ZIP_MAGIC_P ||
                        buffer[1].toInt() != ZIP_MAGIC_K
                    ) {
                        return failOrLose(
                            candidate,
                            winnerSlot,
                            signals,
                            "响应不是 APK（缺少 ZIP 魔数）",
                        )
                    }
                    // 先完成 HTTP 200 + PK 校验的源才是赢家；CAS 保证只有一个。
                    if (!winnerSlot.compareAndSet(null, candidate)) {
                        Log.i(
                            TAG,
                            "Lost race via ${candidate.source} at=$firstByteAt; cancelling",
                        )
                        return AttemptOutcome.Lost
                    }
                    won = true
                    val final = CompletableDeferred<AttemptOutcome>()
                    deferred = final
                    Log.i(
                        TAG,
                        "First byte via ${candidate.source} after " +
                            "${firstByteAt - startedAt} ms (from click) at=$firstByteAt",
                    )
                    signals.trySend(Signal.Won(candidate, final))
                    val result = streamToPart(
                        candidate = candidate,
                        input = input,
                        buffer = buffer,
                        firstRead = firstRead,
                        part = part,
                        totalBytes = totalBytes,
                        round = round,
                        total = total,
                        startedAt = startedAt,
                        firstByteAt = firstByteAt,
                    )
                    final.complete(result)
                    return result
                }
            }
        } catch (cancelled: CancellationException) {
            deferred?.completeExceptionally(cancelled)
            throw cancelled
        } catch (error: Throwable) {
            if (!currentCoroutineContext().isActive) {
                deferred?.completeExceptionally(CancellationException("download cancelled"))
                throw CancellationException("download cancelled")
            }
            // 已经有人赢了：本次失败只是落败方的收尾，不要再报给竞速调度。
            if (!won && winnerSlot.get() != null && winnerSlot.get() !== candidate) {
                return AttemptOutcome.Lost
            }
            val reason = reasonFor(error, afterHandshake = won)
            Log.w(TAG, "Attempt via ${candidate.source} failed: $reason")
            if (won) {
                val result = AttemptOutcome.WonFailed(candidate, reason)
                deferred?.complete(result)
                return result
            }
            signals.trySend(Signal.Failed(candidate, reason))
            return AttemptOutcome.Failed
        } finally {
            calls.remove(candidate)
            activeCalls -= call
            activeParts -= part
            // 成功时 part 已被重命名为最终 APK，这里的删除是空操作。
            runCatching { part.delete() }
        }
    }

    private fun streamToPart(
        candidate: Candidate,
        input: java.io.InputStream,
        buffer: ByteArray,
        firstRead: Int,
        part: File,
        totalBytes: Long,
        round: Int,
        total: Int,
        startedAt: Long,
        firstByteAt: Long,
    ): AttemptOutcome {
        part.outputStream().buffered().use { output ->
            output.write(buffer, 0, firstRead)
            var bytes = firstRead.toLong()
            var lastEmitAt = 0L
            var sampleAt = startedAt
            var sampleBytes = 0L
            var speed = 0L

            fun maybeEmit(now: Long) {
                if (now - lastEmitAt < PROGRESS_INTERVAL_MS) return
                val elapsed = (now - sampleAt).coerceAtLeast(1L)
                speed = ((bytes - sampleBytes) * 1000L / elapsed).coerceAtLeast(0L)
                sampleAt = now
                sampleBytes = bytes
                lastEmitAt = now
                emitProgress(candidate.source, round, total, bytes, totalBytes, speed, now)
            }

            maybeEmit(SystemClock.elapsedRealtime())
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                bytes += read
                maybeEmit(SystemClock.elapsedRealtime())
            }
            output.flush()

            val finishedAt = SystemClock.elapsedRealtime()
            val finalSpeed = if (finishedAt > startedAt) {
                bytes * 1000L / (finishedAt - startedAt)
            } else {
                speed
            }
            emitProgress(candidate.source, round, total, bytes, totalBytes, finalSpeed, finishedAt)
            if (info.apkSize > 0L && !sizeMatches(bytes, info.apkSize)) {
                return AttemptOutcome.WonFailed(
                    candidate,
                    "实际大小 ${bytes}B 与 APKSize ${info.apkSize}B 相差超过 1%",
                )
            }
            Log.i(
                TAG,
                "Body received via ${candidate.source}: $bytes bytes in " +
                    "${finishedAt - firstByteAt} ms (body)",
            )
            val finalFile = destinationFile()
                ?: return AttemptOutcome.WonFailed(candidate, "外部下载目录不可用")
            if (!promote(part, finalFile)) {
                return AttemptOutcome.WonFailed(candidate, "无法保存安装包")
            }
            return AttemptOutcome.WonSuccess(candidate, finalFile)
        }
    }

    private fun failOrLose(
        candidate: Candidate,
        winnerSlot: AtomicReference<Candidate?>,
        signals: Channel<Signal>,
        reason: String,
    ): AttemptOutcome {
        if (winnerSlot.get() != null) {
            Log.i(TAG, "Dropping late failure via ${candidate.source}: $reason")
            return AttemptOutcome.Lost
        }
        signals.trySend(Signal.Failed(candidate, reason))
        return AttemptOutcome.Failed
    }

    private fun reasonFor(error: Throwable, afterHandshake: Boolean): String = when {
        error is SocketTimeoutException && !afterHandshake ->
            "连接超时（${CONNECT_TIMEOUT_MS / 1000}s）"
        error is SocketTimeoutException -> "停滞 ${STALL_TIMEOUT_MS / 1000}s 无数据"
        else -> error.message ?: error.javaClass.simpleName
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
        Log.i(TAG, "Progress via $source: $bytes/$total B ${speed} B/s at=$at")
    }

    private fun buildRequest(url: String): Request =
        Request.Builder()
            .url(url)
            .header("User-Agent", "ClioPlayer/${BuildConfig.VERSION_NAME}")
            .header(
                "Accept",
                "application/vnd.android.package-archive,application/octet-stream,*/*",
            )
            .build()

    private fun destinationFile(): File? {
        val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
        val name = "ClioPlayer-v${info.versionName.replace(' ', '-')}.apk"
        return File(dir, name)
    }

    /** 每个源一个独立的 .part，避免并行写入互相覆盖。 */
    private fun partFile(candidate: Candidate): File? {
        val finalFile = destinationFile() ?: return null
        val dir = finalFile.parentFile ?: return null
        return File(dir, "${finalFile.name}.part${candidate.index}")
    }

    /** 删除下载目录里所有本版本的 .part（包括上一次崩溃残留）。 */
    private fun deleteAllParts() {
        val finalFile = destinationFile() ?: return
        val dir = finalFile.parentFile ?: return
        val prefix = finalFile.name + ".part"
        dir.listFiles()?.forEach { file ->
            if (file.name.startsWith(prefix)) runCatching { file.delete() }
        }
    }

    /** 把赢家的 .part 提升为最终 APK；rename 失败时退化为复制。 */
    private fun promote(part: File, finalFile: File): Boolean {
        if (finalFile.exists() && !finalFile.delete()) {
            Log.w(TAG, "Could not delete previous APK ${finalFile.name}")
        }
        if (part.renameTo(finalFile)) return true
        return runCatching {
            part.inputStream().use { input ->
                finalFile.outputStream().use { output -> input.copyTo(output, BUFFER_SIZE) }
            }
            part.delete()
            true
        }.getOrElse { error ->
            Log.w(TAG, "Could not move ${part.name} to ${finalFile.name}", error)
            false
        }
    }

    private fun sizeMatches(actual: Long, expected: Long): Boolean {
        if (expected <= 0L) return true
        return abs(actual - expected) * 100L <= expected
    }

    private data class Candidate(
        val index: Int,
        val url: String,
        val source: String,
    )

    private sealed interface Signal {
        data class Won(
            val candidate: Candidate,
            val final: Deferred<AttemptOutcome>,
        ) : Signal

        data class Failed(
            val candidate: Candidate,
            val reason: String,
        ) : Signal
    }

    private sealed interface AttemptOutcome {
        data class WonSuccess(val candidate: Candidate, val file: File) : AttemptOutcome
        data class WonFailed(val candidate: Candidate, val reason: String) : AttemptOutcome
        data object Lost : AttemptOutcome
        data object Failed : AttemptOutcome
    }

    private sealed interface RoundOutcome {
        data class Success(val candidate: Candidate, val file: File) : RoundOutcome
        data class WinnerFailed(val candidate: Candidate, val reason: String) : RoundOutcome
        data class AllFailed(val failed: List<Candidate>) : RoundOutcome
    }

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
        const val RACE_SEPARATOR = " / "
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
