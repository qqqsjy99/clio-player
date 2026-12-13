// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.update

/**
 * 跟踪一次 DownloadManager 任务的进度：检测「一段时间没有新增字节」的停滞，并估算速度。
 * 与 Android API 无关，便于单元测试。
 */
internal class DownloadProgressTracker(
    private val stallTimeoutMs: Long = 15_000L,
    private val idleSpeedResetMs: Long = 2_000L,
) {
    private var lastBytes = 0L
    private var lastProgressAt = 0L
    private var lastSampleAt = 0L
    private var bytesPerSecond = 0L

    data class Snapshot(
        val stalled: Boolean,
        val bytesPerSecond: Long,
    )

    fun reset(now: Long) {
        lastBytes = 0L
        lastProgressAt = now
        lastSampleAt = now
        bytesPerSecond = 0L
    }

    fun sample(now: Long, bytes: Long): Snapshot {
        if (bytes > lastBytes) {
            if (lastSampleAt > 0L && now > lastSampleAt) {
                val instant = (bytes - lastBytes) * 1000L / (now - lastSampleAt)
                bytesPerSecond = if (bytesPerSecond == 0L) instant else (bytesPerSecond * 3L + instant) / 4L
            }
            lastBytes = bytes
            lastProgressAt = now
        } else if (now - lastProgressAt >= stallTimeoutMs) {
            // 停滞判定优先于速度清零：超过预算没有新增字节，交给上层换源。
            return Snapshot(stalled = true, bytesPerSecond = 0L)
        }
        if (now - lastProgressAt >= idleSpeedResetMs) bytesPerSecond = 0L
        lastSampleAt = now
        return Snapshot(stalled = false, bytesPerSecond = bytesPerSecond)
    }
}
