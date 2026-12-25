// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.data

import android.content.Context
import org.json.JSONArray

internal const val MAX_SEARCH_HISTORY_ITEMS = 16

/** 规范化并合并一条新的搜索词：去除首尾空白、不区分大小写去重并置顶，裁剪至最大容量。 */
internal fun mergeSearchHistory(
    existing: List<String>,
    query: String,
    maxItems: Int = MAX_SEARCH_HISTORY_ITEMS,
): List<String> {
    val trimmed = query.trim()
    if (trimmed.isEmpty() || maxItems <= 0) return existing.take(maxItems.coerceAtLeast(0))
    val filtered = existing.filterNot { it.equals(trimmed, ignoreCase = true) }
    return (listOf(trimmed) + filtered).take(maxItems)
}

/** 从搜索历史中删除指定条目（忽略大小写匹配）。 */
internal fun removeSearchHistoryEntry(existing: List<String>, query: String): List<String> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return existing
    return existing.filterNot { it.equals(trimmed, ignoreCase = true) }
}

internal fun encodeSearchHistory(entries: List<String>): String =
    JSONArray().apply { entries.forEach(::put) }.toString()

internal fun decodeSearchHistory(raw: String?, maxItems: Int = MAX_SEARCH_HISTORY_ITEMS): List<String> {
    if (raw.isNullOrBlank() || maxItems <= 0) return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        val result = ArrayList<String>(array.length().coerceAtMost(maxItems))
        val seen = HashSet<String>()
        for (index in 0 until array.length()) {
            val item = array.optString(index).trim()
            if (item.isNotEmpty() && seen.add(item.lowercase())) {
                result.add(item)
                if (result.size >= maxItems) break
            }
        }
        result
    }.getOrDefault(emptyList())
}

/** 本地搜索历史持久化仓库，独立存储于 SharedPreferences，不含任何账号或隐私敏感信息。 */
class SearchHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("aura.search_history", Context.MODE_PRIVATE)

    fun read(): List<String> = decodeSearchHistory(prefs.getString(KEY_HISTORY, null))

    fun record(query: String): List<String> {
        val current = read()
        val updated = mergeSearchHistory(current, query)
        if (updated != current) {
            prefs.edit().putString(KEY_HISTORY, encodeSearchHistory(updated)).apply()
        }
        return updated
    }

    fun remove(query: String): List<String> {
        val current = read()
        val updated = removeSearchHistoryEntry(current, query)
        if (updated != current) {
            prefs.edit().putString(KEY_HISTORY, encodeSearchHistory(updated)).apply()
        }
        return updated
    }

    fun clear(): List<String> {
        prefs.edit().remove(KEY_HISTORY).apply()
        return emptyList()
    }

    private companion object {
        const val KEY_HISTORY = "recent_queries"
    }
}
