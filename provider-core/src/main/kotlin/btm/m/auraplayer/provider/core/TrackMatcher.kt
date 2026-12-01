package btm.m.auraplayer.provider.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

object TrackMatcher {
    private val bracketGroups = Regex("[\\(（\\[【].*?[\\)）\\]】]")
    private val versionWords = Regex(
        "(?i)\\b(feat|featuring|ft|with|prod|remaster(?:ed)?|live|demo|instrumental|karaoke|acoustic|radio edit|version|edit)\\b|" +
            "(伴奏|纯音乐|现场|重制|翻唱|试听|片段)",
    )
    private val separator = Regex("[\\s\\p{Punct}，。·、：；！？]+")
    private val artistSeparators = Regex("\\s*(?:/|,|，|、|;|；|&|＆|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bwith\\b)\\s*", RegexOption.IGNORE_CASE)

    fun normalizeTitle(raw: String): String {
        val decoded = decodeEntities(raw)
        val withoutBrackets = bracketGroups.replace(decoded) { match ->
            if (versionWords.containsMatchIn(match.value)) " " else match.value
        }
        val withoutVersion = versionWords.replace(withoutBrackets, " ")
        return clean(withoutVersion).ifBlank { clean(decoded) }
    }

    fun normalizeArtist(raw: String): String = clean(decodeEntities(raw))

    fun splitArtists(raw: String): List<String> =
        raw.split(artistSeparators).map(::normalizeArtist).filter { it.isNotBlank() }.distinct()

    fun clean(raw: String): String {
        val normalized = Normalizer.normalize(decodeEntities(raw), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace("&nbsp;", " ")
        return separator.replace(normalized, " ").trim()
    }

    fun similarity(left: String, right: String): Double {
        val a = left.trim()
        val b = right.trim()
        if (a == b) return if (a.isEmpty()) 0.0 else 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a.contains(b) || b.contains(a)) {
            return minOf(a.length, b.length).toDouble() / maxOf(a.length, b.length).coerceAtLeast(1)
        }
        val distance = levenshtein(a, b)
        return (1.0 - distance.toDouble() / maxOf(a.length, b.length).coerceAtLeast(1)).coerceIn(0.0, 1.0)
    }

    fun score(target: SourceTarget, candidate: ProviderTrack): MatchScore {
        val targetTitle = normalizeTitle(target.title)
        val candidateTitle = normalizeTitle(candidate.title)
        val title = similarity(targetTitle, candidateTitle)

        val targetArtists = target.artists.flatMap(::splitArtists).map(::normalizeArtist).filter(String::isNotBlank)
        val candidateArtists = candidate.artists.flatMap(::splitArtists).map(::normalizeArtist).filter(String::isNotBlank)
        val artist = when {
            targetArtists.isEmpty() || candidateArtists.isEmpty() -> 0.55
            else -> {
                val pairBest = targetArtists.maxOf { expected ->
                    candidateArtists.maxOf { actual -> similarity(expected, actual) }
                }
                val overlap = targetArtists.count { expected ->
                    candidateArtists.any { actual -> similarity(expected, actual) >= 0.82 }
                }.toDouble() / targetArtists.size
                maxOf(pairBest, overlap)
            }
        }

        val targetAlbum = clean(target.album)
        val candidateAlbum = clean(candidate.album)
        val album = if (targetAlbum.isBlank() || candidateAlbum.isBlank()) 0.5 else similarity(targetAlbum, candidateAlbum)

        val duration = when {
            target.durationMs <= 0L || candidate.durationMs <= 0L -> 0.5
            else -> {
                val deltaSeconds = abs(target.durationMs - candidate.durationMs) / 1000.0
                (1.0 - deltaSeconds / 45.0).coerceIn(0.0, 1.0)
            }
        }

        val total = title * 0.62 + artist * 0.26 + duration * 0.08 + album * 0.04
        val exactDurationOrUnknown = target.durationMs <= 0L || candidate.durationMs <= 0L ||
            abs(target.durationMs - candidate.durationMs) <= 30_000L
        val accepted = title >= 0.62 &&
            total >= 0.66 &&
            (targetArtists.isEmpty() || artist >= 0.45) &&
            exactDurationOrUnknown
        return MatchScore(title, artist, album, duration, total, accepted)
    }

    private fun decodeEntities(raw: String): String = raw
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")

    private fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in a.indices) {
            current[0] = i + 1
            for (j in b.indices) {
                val substitution = previous[j] + if (a[i] == b[j]) 0 else 1
                current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, substitution)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
