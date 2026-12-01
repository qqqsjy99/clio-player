package btm.m.auraplayer.locallibrary

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Where a local track was discovered. Mirrors the three sources the reference player keeps separate. */
enum class MediaOrigin { MEDIA_STORE, DOCUMENT_FILE, USB_STORAGE }

/**
 * Behaviour recovered from the reference local player's scanner.
 *
 * Aura keeps its existing, wider format support; [SALT_EXTENSIONS] is the exact observed whitelist and
 * is exposed for tests/compatibility instead of replacing formats Aura already indexes.
 */
object AudioFileRules {
    const val MIN_SIZE_BYTES = 1000L
    const val SHORT_AUDIO_SECONDS = 60

    /** Exact extension whitelist observed in the reference player (lower case, no dot). */
    val SALT_EXTENSIONS: Set<String> = setOf(
        "mp3", "aac", "wma", "flac", "wav", "opus", "wv", "ape",
        "ogg", "m4a", "alac", "aiff", "aif",
    )

    fun extensionOf(displayName: String): String =
        displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun hasSupportedExtension(displayName: String): Boolean = extensionOf(displayName) in SALT_EXTENSIONS

    fun isHiddenDirectory(name: String): Boolean = name.startsWith(".")

    fun hasHiddenSegment(path: String): Boolean =
        path.replace('\\', '/').split('/').any { it.isNotEmpty() && it.startsWith(".") }

    fun isLargeEnough(sizeBytes: Long): Boolean = sizeBytes >= MIN_SIZE_BYTES

    fun meetsMinimumDuration(durationMs: Long, minimumSeconds: Int): Boolean =
        durationMs >= minimumSeconds.coerceAtLeast(0) * 1000L

    /**
     * Full rule set used for a file that is about to enter the local library.
     * [minimumSeconds] null/0 disables the short-audio filter.
     */
    fun accepts(
        displayName: String,
        sizeBytes: Long,
        durationMs: Long,
        minimumSeconds: Int? = null,
        folderPath: String = "",
        extensions: Set<String> = SALT_EXTENSIONS,
    ): Boolean {
        if (!isLargeEnough(sizeBytes)) return false
        if (extensionOf(displayName) !in extensions) return false
        if (hasHiddenSegment(folderPath)) return false
        if (minimumSeconds != null && minimumSeconds > 0 && !meetsMinimumDuration(durationMs, minimumSeconds)) return false
        return true
    }
}

/**
 * Natural, digit-aware text ordering.
 *
 * Latin runs are compared by their A–Z form before anything else. That keeps a
 * mixed title such as "One Night In 北京" in the same place as a pure English
 * title instead of letting a Chinese collator re-order the Latin prefix. Han
 * runs still use the Chinese collator, so Chinese-only titles remain in pinyin
 * order like Salt's library.
 */
object NaturalText {
    private val collator: Collator = Collator.getInstance(Locale.CHINA).apply {
        strength = Collator.PRIMARY
    }

    fun compare(left: String, right: String): Int {
        if (left == right) return 0
        var i = 0
        var j = 0
        while (true) {
            while (i < left.length && !left[i].isLetterOrDigit()) i++
            while (j < right.length && !right[j].isLetterOrDigit()) j++
            if (i >= left.length || j >= right.length) break
            val leftKind = kindOf(left[i])
            val rightKind = kindOf(right[j])
            if (leftKind == TextKind.DIGIT && rightKind == TextKind.DIGIT) {
                val startLeft = i
                val startRight = j
                while (i < left.length && left[i].isDigit()) i++
                while (j < right.length && right[j].isDigit()) j++
                val result = compareNumber(left.substring(startLeft, i), right.substring(startRight, j))
                if (result != 0) return result
            } else {
                val startLeft = i
                val startRight = j
                while (i < left.length && kindOf(left[i]) == leftKind) i++
                while (j < right.length && kindOf(right[j]) == rightKind) j++
                val leftRun = left.substring(startLeft, i)
                val rightRun = right.substring(startRight, j)
                val result = when {
                    leftKind == TextKind.LATIN && rightKind == TextKind.LATIN ->
                        foldLatin(leftRun).compareTo(foldLatin(rightRun))
                    leftKind == TextKind.LATIN -> -1
                    rightKind == TextKind.LATIN -> 1
                    leftKind == TextKind.DIGIT -> -1
                    rightKind == TextKind.DIGIT -> 1
                    else -> collator.compare(leftRun, rightRun)
                }
                if (result != 0) return result
            }
        }
        val leftRemaining = hasMeaningfulText(left, i)
        val rightRemaining = hasMeaningfulText(right, j)
        return leftRemaining.compareTo(rightRemaining)
    }

    private enum class TextKind { DIGIT, LATIN, OTHER }

    private fun kindOf(char: Char): TextKind = when {
        char.isDigit() -> TextKind.DIGIT
        isLatinBase(char) -> TextKind.LATIN
        else -> TextKind.OTHER
    }

    private fun isLatinBase(char: Char): Boolean {
        if (char in 'A'..'Z' || char in 'a'..'z') return true
        if (char.code < 0x00C0) return false
        val base = Normalizer.normalize(char.toString(), Normalizer.Form.NFD).firstOrNull() ?: return false
        return base in 'A'..'Z' || base in 'a'..'z'
    }

    private fun foldLatin(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .filter { it.code !in 0x0300..0x036F }
            .lowercase(Locale.ROOT)

    private fun hasMeaningfulText(value: String, from: Int): Boolean {
        for (index in from until value.length) {
            if (value[index].isLetterOrDigit()) return true
        }
        return false
    }

    private fun compareNumber(left: String, right: String): Int {
        val trimmedLeft = left.trimStart('0').ifEmpty { "0" }
        val trimmedRight = right.trimStart('0').ifEmpty { "0" }
        if (trimmedLeft.length != trimmedRight.length) return trimmedLeft.length.compareTo(trimmedRight.length)
        val lexical = trimmedLeft.compareTo(trimmedRight)
        if (lexical != 0) return lexical
        return left.length.compareTo(right.length)
    }

    val comparator: Comparator<String> = Comparator(::compare)
}

/**
 * Section helpers for the local-library A–Z rail. Callers translate non-Latin
 * titles (for example Chinese to pinyin) before asking for a bucket.
 */
object AlphabetIndex {
    val letters: List<String> = ('A'..'Z').map(Char::toString) + "#"

    fun bucket(text: String): String {
        val first = text.trim().firstOrNull() ?: return "#"
        val upper = first.uppercaseChar()
        return if (upper in 'A'..'Z') upper.toString() else "#"
    }

    /** Returns the requested section, the next populated one, or the final section. */
    fun nearestAvailable(section: String, available: Set<String>): String? {
        if (available.isEmpty()) return null
        val start = letters.indexOf(section).let { if (it < 0) letters.lastIndex else it }
        return letters.drop(start).firstOrNull { it in available } ?: letters.lastOrNull { it in available }
    }

    /** Maps each section to its first LazyColumn row for the given column count. */
    fun rowTargets(sectionsInDisplayOrder: List<String>, columns: Int): Map<String, Int> {
        if (columns < 1) return emptyMap()
        val targets = linkedMapOf<String, Int>()
        sectionsInDisplayOrder.forEachIndexed { index, section ->
            targets.putIfAbsent(section, index / columns)
        }
        return targets
    }
}

/** A flat, UI-independent track record. The app maps its own Song into this shape. */
data class LocalTrack(
    val key: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val trackNumber: Int = 0,
    val year: Int = 0,
    val durationMs: Long = 0,
    val sizeBytes: Long = 0,
    val addedAt: Long = 0,
    val modifiedAt: Long = 0,
    val fileName: String = "",
    val folderPath: String = "",
    val playCount: Int = 0,
    val origin: MediaOrigin = MediaOrigin.MEDIA_STORE,
)

/**
 * The fifteen sort modes observed in the reference player, plus stable title tie-breaking.
 * All comparisons are stable and fall back to [LocalTrack.key] so results are deterministic.
 */
enum class LocalSort(val key: String) {
    NONE("none"),
    TITLE("title"),
    ARTIST("artist"),
    ALBUM("album"),
    ADDED_DESC("added_desc"),
    SIZE_DESC("size_desc"),
    MODIFIED_DESC("modified_desc"),
    YEAR_DESC("year_desc"),
    FILE_NAME("file_name"),
    MODIFIED_ASC("modified_asc"),
    ADDED_ASC("added_asc"),
    DURATION_ASC("duration_asc"),
    DURATION_DESC("duration_desc"),
    FOLDER("folder"),
    TIMES_PLAYED_DESC("times_played_desc");

    fun comparator(): Comparator<LocalTrack> {
        val titleThenKey = Comparator<LocalTrack> { a, b ->
            val byTitle = NaturalText.compare(a.title, b.title)
            if (byTitle != 0) byTitle else NaturalText.compare(a.key, b.key)
        }
        val base: Comparator<LocalTrack> = when (this) {
            NONE -> Comparator<LocalTrack> { _, _ -> 0 }
            TITLE -> titleThenKey
            ARTIST -> compareBy<LocalTrack>({ natural(it.artist) }, { natural(it.album) }).then(titleThenKey)
            ALBUM -> compareBy<LocalTrack>({ natural(it.album) }, { it.trackNumber }).then(titleThenKey)
            ADDED_DESC -> compareByDescending<LocalTrack> { it.addedAt }.then(titleThenKey)
            SIZE_DESC -> compareByDescending<LocalTrack> { it.sizeBytes }.then(titleThenKey)
            MODIFIED_DESC -> compareByDescending<LocalTrack> { it.modifiedAt }.then(titleThenKey)
            YEAR_DESC -> compareByDescending<LocalTrack> { it.year }.then(titleThenKey)
            FILE_NAME -> Comparator<LocalTrack> { a, b ->
                val byName = NaturalText.compare(a.fileName, b.fileName)
                if (byName != 0) byName else NaturalText.compare(a.title, b.title)
            }.then(Comparator<LocalTrack> { a, b -> NaturalText.compare(a.key, b.key) })
            MODIFIED_ASC -> compareBy<LocalTrack> { it.modifiedAt }.then(titleThenKey)
            ADDED_ASC -> compareBy<LocalTrack> { it.addedAt }.then(titleThenKey)
            DURATION_ASC -> compareBy<LocalTrack> { it.durationMs }.then(titleThenKey)
            DURATION_DESC -> compareByDescending<LocalTrack> { it.durationMs }.then(titleThenKey)
            FOLDER -> compareBy<LocalTrack>({ natural(it.folderPath) }).then(titleThenKey)
            TIMES_PLAYED_DESC -> compareByDescending<LocalTrack> { it.playCount }.then(titleThenKey)
        }
        return base
    }

    fun apply(tracks: List<LocalTrack>): List<LocalTrack> = tracks.sortedWith(comparator())

    companion object {
        fun fromKey(key: String): LocalSort = entries.firstOrNull { it.key == key } ?: NONE

        private fun natural(value: String): ComparableString = ComparableString(value)

        private class ComparableString(private val value: String) : Comparable<ComparableString> {
            override fun compareTo(other: ComparableString): Int = NaturalText.compare(value, other.value)
            override fun equals(other: Any?): Boolean = other is ComparableString && value == other.value
            override fun hashCode(): Int = value.hashCode()
        }
    }
}

