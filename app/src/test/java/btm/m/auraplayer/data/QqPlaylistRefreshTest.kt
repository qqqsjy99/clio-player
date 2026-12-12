package btm.m.auraplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class QqPlaylistRefreshTest {
    private val existing = listOf(
        CloudPlaylist(1, "我喜欢的音乐", 12, "", specialType = 5, provider = PROVIDER_QQ),
        CloudPlaylist(2, "通勤", 8, "", provider = PROVIDER_QQ),
    )

    @Test
    fun failedRefreshKeepsTheLastSuccessfulPlaylists() {
        // A transient network / session failure must not turn a populated list into "no playlists".
        assertEquals(existing, refreshQqPlaylistList(existing, fetched = null, loggedIn = true))
        assertEquals(existing, refreshQqPlaylistList(existing, fetched = null, loggedIn = false))
    }

    @Test
    fun emptyResultOnlyReplacesTheListForALoggedInSuccessfulRequest() {
        assertEquals(emptyList<CloudPlaylist>(), refreshQqPlaylistList(existing, emptyList(), loggedIn = true))
        // No logged-in account means the empty result carries no information about the account.
        assertEquals(existing, refreshQqPlaylistList(existing, emptyList(), loggedIn = false))
    }

    @Test
    fun successfulRefreshReplacesTheList() {
        val refreshed = listOf(CloudPlaylist(3, "新歌单", 4, "", provider = PROVIDER_QQ))
        assertSame(refreshed, refreshQqPlaylistList(existing, refreshed, loggedIn = true))
    }
}
