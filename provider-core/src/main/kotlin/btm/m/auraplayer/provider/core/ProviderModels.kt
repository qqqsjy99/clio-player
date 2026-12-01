package btm.m.auraplayer.provider.core

enum class ProviderCapability {
    SEARCH,
    STREAM,
    LYRICS,
    ALBUM,
    ARTIST,
}

data class ProviderTrack(
    val providerId: String,
    val trackId: String,
    val title: String,
    val artists: List<String> = emptyList(),
    val album: String = "",
    val durationMs: Long = 0L,
    val artworkUrl: String = "",
    val vip: Boolean = false,
    val metadata: Map<String, String> = emptyMap(),
) {
    val artistLine: String get() = artists.filter(String::isNotBlank).joinToString(" / ")
    val key: String get() = "$providerId:$trackId"
}

data class ProviderSearchRequest(
    val query: String,
    val limit: Int = 20,
)

data class ProviderQuality(val level: String = "standard")

data class ProviderStream(
    val url: String,
    val mimeType: String = "",
    val expiresAtEpochMs: Long = 0L,
    val requestHeaders: Map<String, String> = emptyMap(),
    val isTrial: Boolean = false,
)

interface MusicProvider {
    val id: String
    val displayName: String
    val capabilities: Set<ProviderCapability>

    suspend fun search(request: ProviderSearchRequest): List<ProviderTrack>

    suspend fun stream(track: ProviderTrack, quality: ProviderQuality): ProviderStream?
}

data class ProviderSearchBatch(
    val providerId: String,
    val providerName: String,
    val tracks: List<ProviderTrack>,
    val error: String? = null,
)

data class SourceTarget(
    val title: String,
    val artists: List<String> = emptyList(),
    val album: String = "",
    val durationMs: Long = 0L,
) {
    companion object {
        fun from(track: ProviderTrack): SourceTarget =
            SourceTarget(track.title, track.artists, track.album, track.durationMs)
    }
}

data class MatchScore(
    val title: Double,
    val artist: Double,
    val album: Double,
    val duration: Double,
    val total: Double,
    val accepted: Boolean,
)

data class ScoredTrack(
    val track: ProviderTrack,
    val score: MatchScore,
)

data class SourceResolution(
    val track: ProviderTrack,
    val stream: ProviderStream,
    val score: MatchScore,
)
