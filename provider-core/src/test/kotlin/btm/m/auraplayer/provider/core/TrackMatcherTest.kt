package btm.m.auraplayer.provider.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackMatcherTest {
    @Test
    fun punctuationAndVersionSuffixesDoNotBlockExactMatch() {
        val target = SourceTarget("七里香 (Live)", listOf("周杰伦"), "七里香", 299_000)
        val candidate = ProviderTrack(
            providerId = "kuwo",
            trackId = "1",
            title = "七里香",
            artists = listOf("周杰伦"),
            album = "七里香",
            durationMs = 299_400,
        )

        val score = TrackMatcher.score(target, candidate)

        assertTrue(score.accepted)
        assertTrue(score.total > 0.94)
        assertEquals(1.0, score.title, 0.001)
    }

    @Test
    fun differentArtistAndLargeDurationDeltaAreRejected() {
        val target = SourceTarget("晴天", listOf("周杰伦"), durationMs = 269_000)
        val candidate = ProviderTrack(
            providerId = "kugou",
            trackId = "2",
            title = "晴天",
            artists = listOf("其他歌手"),
            durationMs = 210_000,
        )

        assertFalse(TrackMatcher.score(target, candidate).accepted)
    }

    @Test
    fun artistAliasesAndSeparatorsAreNormalized() {
        assertEquals(
            listOf("周杰伦", "温岚"),
            TrackMatcher.splitArtists("周杰伦 / 温岚"),
        )
    }
}
