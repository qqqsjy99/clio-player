package btm.m.auraplayer.data

import android.icu.text.Transliterator
import btm.m.auraplayer.locallibrary.NaturalText
import java.text.Normalizer
import java.util.Locale

/**
 * One ordering key shared by the song list and the A–Z rail.
 *
 * English titles keep their own letters; Han titles are romanised so that
 * "阿楚姑娘" belongs in A instead of after every Latin title. Using the same
 * key for sorting and for [section] keeps the rail's target rows in sync with
 * what the list actually displays.
 */
object TitleSortKey {
    private const val CACHE_LIMIT = 8192
    private val transliterator by lazy {
        runCatching { Transliterator.getInstance("Han-Latin; Latin-ASCII") }.getOrNull()
    }
    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > CACHE_LIMIT
    }

    fun of(title: String): String {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return ""
        synchronized(cache) { cache[trimmed] }?.let { return it }
        val transliterated = runCatching { transliterator?.transliterate(trimmed) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: trimmed
        val key = Normalizer.normalize(transliterated, Normalizer.Form.NFD)
            .filter { it.code !in 0x0300..0x036F }
            .lowercase(Locale.ROOT)
        synchronized(cache) { cache[trimmed] = key }
        return key
    }

    fun section(title: String): String {
        val first = of(title).firstOrNull { it.isLetterOrDigit() } ?: return "#"
        val upper = first.uppercaseChar()
        return if (upper in 'A'..'Z') upper.toString() else "#"
    }

    /**
     * Sorts by the romanised key. Digit/symbol buckets stay after Z in both
     * directions, matching the rail's position for "#".
     */
    fun compareTitles(left: String, right: String, descending: Boolean = false): Int {
        val leftSection = section(left)
        val rightSection = section(right)
        if (leftSection != rightSection) {
            if (leftSection == "#") return 1
            if (rightSection == "#") return -1
            val bySection = if (descending) rightSection.compareTo(leftSection)
            else leftSection.compareTo(rightSection)
            if (bySection != 0) return bySection
        }
        val leftKey = of(left)
        val rightKey = of(right)
        val byKey = if (descending) NaturalText.compare(rightKey, leftKey)
        else NaturalText.compare(leftKey, rightKey)
        if (byKey != 0) return byKey
        return NaturalText.compare(left, right)
    }
}
