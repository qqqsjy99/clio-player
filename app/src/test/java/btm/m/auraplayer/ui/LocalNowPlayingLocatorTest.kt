package btm.m.auraplayer.ui

import btm.m.auraplayer.data.PROVIDER_NETEASE
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.SongArtist
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalNowPlayingLocatorTest {
    private fun local(id: Long, title: String, artist: String, duration: Long = 240_000L) = Song(
        id = id,
        title = title,
        artist = artist,
        album = "Album",
        duration = duration,
        uri = "content://music/$id",
    )

    private fun cloud(id: Long, title: String, artist: String, duration: Long = 240_000L) = Song(
        id = id,
        title = title,
        artist = artist,
        album = "Album",
        duration = duration,
        uri = "aura://netease/$id",
        cloud = true,
        provider = PROVIDER_NETEASE,
        artists = listOf(SongArtist(0L, artist)),
    )

    @Test
    fun prefersTheExactLocalMediaKey() {
        val songs = listOf(local(1, "Same", "Artist"), local(2, "Same", "Artist"))
        assertEquals(1, localIndexForNowPlaying(songs, songs[1]))
    }

    @Test
    fun matchesADownloadedCloudSongByTitleArtistAndDuration() {
        val songs = listOf(
            local(1, "Unrelated", "Other", 180_000L),
            local(2, "相见恨晚", "彭佳慧", 264_000L),
        )
        assertEquals(1, localIndexForNowPlaying(songs, cloud(9, "相见恨晚", "彭佳慧", 264_500L)))
    }

    @Test
    fun ignoresCaseSpacingAndPunctuationWhenMatching() {
        val songs = listOf(local(1, "Hello, World!", "Adele", 295_000L))
        assertEquals(1, localIndexForNowPlaying(songs, cloud(9, "hello world", "adele", 295_000L)))
    }

    @Test
    fun returnsMinusOneWhenNothingMatches() {
        val songs = listOf(local(1, "Alpha", "One"))
        assertEquals(-1, localIndexForNowPlaying(songs, cloud(9, "Beta", "Two")))
    }
}
