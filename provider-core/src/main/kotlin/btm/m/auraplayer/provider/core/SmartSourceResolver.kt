package btm.m.auraplayer.provider.core

import kotlinx.coroutines.CancellationException

class SmartSourceResolver(
    private val registry: ProviderRegistry,
    private val providerPriority: List<String> = registry.all.map(MusicProvider::id),
    private val minimumScore: Double = 0.70,
    private val maximumStreamAttempts: Int = 8,
    private val fallbackStream: (suspend (ProviderTrack, ProviderQuality) -> ProviderStream?)? = null,
    private val onDiagnostic: ((String) -> Unit)? = null,
) {
    suspend fun resolve(
        source: ProviderTrack,
        quality: ProviderQuality = ProviderQuality(),
    ): SourceResolution? = resolve(SourceTarget.from(source), quality)

    suspend fun resolve(
        target: SourceTarget,
        quality: ProviderQuality = ProviderQuality(),
        excludedTrackKeys: Set<String> = emptySet(),
        excludedProviderId: String? = null,
    ): SourceResolution? {
        if (target.title.isBlank()) return null
        val keyword = buildSearchKeyword(target)
        val batches = registry.searchAll(
            ProviderSearchRequest(keyword, limit = 12),
            providerIds = (providerPriority + registry.all.map(MusicProvider::id)).filterNot { it == excludedProviderId },
        )
        onDiagnostic?.invoke(
            "keyword=$keyword batches=" + batches.joinToString { batch ->
                "${batch.providerId}:${batch.tracks.size}" + (batch.error?.let { ":error=$it" } ?: "")
            },
        )
        val ranked = batches.flatMap { batch ->
            batch.tracks.mapNotNull { track ->
                if (track.key in excludedTrackKeys) return@mapNotNull null
                val score = TrackMatcher.score(target, track)
                if (!score.accepted || score.total < minimumScore) null else ScoredTrack(track, score)
            }
        }.sortedWith(
            compareByDescending<ScoredTrack> { it.score.total }
                .thenBy { priorityIndex(it.track.providerId) },
        )
        onDiagnostic?.invoke(
            "candidates=" + ranked.size + " top=" + ranked.take(5).joinToString { scored ->
                "${scored.track.providerId}:${scored.track.trackId}:${"%.3f".format(scored.score.total)}"
            },
        )

        var attempts = 0
        for (candidate in ranked) {
            if (attempts++ >= maximumStreamAttempts) break
            var stream = try {
                registry[candidate.track.providerId]?.stream(candidate.track, quality)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (stream?.isTrial == true) {
                onDiagnostic?.invoke("trial stream rejected ${candidate.track.providerId}:${candidate.track.trackId}")
                stream = null
            }
            if (stream == null) {
                stream = try {
                    fallbackStream?.invoke(candidate.track, quality)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            if (stream?.url?.isNotBlank() == true && !stream.isTrial) {
                return SourceResolution(candidate.track, stream, candidate.score)
            }
            onDiagnostic?.invoke("stream unavailable ${candidate.track.providerId}:${candidate.track.trackId}")
        }
        return null
    }

    private fun buildSearchKeyword(target: SourceTarget): String {
        val title = TrackMatcher.normalizeTitle(target.title).ifBlank { target.title }
        val artist = target.artists.firstOrNull()?.let(TrackMatcher::normalizeArtist).orEmpty()
        return listOf(title, artist).filter(String::isNotBlank).joinToString(" ")
    }

    private fun priorityIndex(providerId: String): Int =
        providerPriority.indexOf(providerId).let { if (it < 0) Int.MAX_VALUE else it }
}
