package btm.m.auraplayer.provider.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartSourceResolverTest {
    private class FakeProvider(
        override val id: String,
        private val candidates: List<ProviderTrack>,
        private val playable: Set<String> = candidates.mapTo(hashSetOf()) { it.trackId },
    ) : MusicProvider {
        override val displayName: String = id.uppercase()
        override val capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.STREAM)

        override suspend fun search(request: ProviderSearchRequest): List<ProviderTrack> = candidates

        override suspend fun stream(track: ProviderTrack, quality: ProviderQuality): ProviderStream? =
            if (track.trackId in playable) ProviderStream("https://cdn.example/${track.trackId}.mp3") else null
    }

    @Test
    fun resolverFallsBackToPlayableCandidate() = runBlocking {
        val unavailable = ProviderTrack("broken", "1", "夜曲", listOf("周杰伦"), durationMs = 226_000)
        val playable = ProviderTrack("good", "2", "夜曲", listOf("周杰伦"), durationMs = 226_500)
        val registry = ProviderRegistry(
            listOf(
                FakeProvider("broken", listOf(unavailable), playable = emptySet()),
                FakeProvider("good", listOf(playable)),
            ),
        )

        val resolved = SmartSourceResolver(registry).resolve(
            SourceTarget("夜曲", listOf("周杰伦"), durationMs = 226_000),
        )

        assertEquals("good", resolved?.track?.providerId)
        assertEquals("https://cdn.example/2.mp3", resolved?.stream?.url)
    }

    @Test
    fun resolverReturnsNullWhenNothingMatches() = runBlocking {
        val candidate = ProviderTrack("kuwo", "9", "完全不同的歌", listOf("其他歌手"), durationMs = 100_000)
        val registry = ProviderRegistry(listOf(FakeProvider("kuwo", listOf(candidate))))

        assertNull(SmartSourceResolver(registry).resolve(SourceTarget("夜曲", listOf("周杰伦"), durationMs = 226_000)))
    }
}
