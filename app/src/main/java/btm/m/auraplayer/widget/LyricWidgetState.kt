// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.widget

import btm.m.auraplayer.lyrics.LyricLine

/**
 * 播放服务解析出的当前歌曲歌词，供桌面逐字歌词小组件在任意更新路径读取。
 * 只在存在歌词小组件实例时由 [LyricWidgetController] 填充；实例移除即清空，避免常驻占用。
 */
internal object LyricWidgetState {

    data class Snapshot(
        val songKey: String?,
        val lines: List<LyricLine>,
        val loading: Boolean,
    )

    private val lock = Any()
    private var songKey: String? = null
    private var lines: List<LyricLine> = emptyList()
    private var loading = false

    fun publish(songKey: String?, lines: List<LyricLine>, loading: Boolean) {
        synchronized(lock) {
            this.songKey = songKey
            this.lines = lines
            this.loading = loading
        }
    }

    fun clear() = publish(null, emptyList(), false)

    fun snapshot(): Snapshot = synchronized(lock) { Snapshot(songKey, lines, loading) }
}
