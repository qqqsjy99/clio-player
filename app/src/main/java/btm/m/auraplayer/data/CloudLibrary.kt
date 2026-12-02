package btm.m.auraplayer.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

data class CloudLibraryAlbum(
    val key: String,
    val albumId: Long,
    val title: String,
    val artist: String,
    val artwork: String,
    val provider: String,
    val addedAt: Long = 0L,
)

data class CloudLibraryArtist(
    val key: String,
    val artistId: Long,
    val name: String,
    val artwork: String,
    val provider: String,
    val addedAt: Long = 0L,
)

data class CloudLibraryPlaylist(
    val id: String,
    val name: String,
    val songs: List<Song>,
    val createdAt: Long = 0L,
)

/**
 * Unified cloud-side library that is independent of the active provider.
 * Recently played / liked songs, favourited albums and artists, and user
 * playlists all keep the complete [Song] metadata so they still render and
 * play after a restart, whichever source originally produced them.
 */
class CloudLibraryStore(context: Context) {
    private val prefs = context.getSharedPreferences("aura.cloud_library", Context.MODE_PRIVATE)
    var revision by mutableStateOf(0)
        private set

    fun recentSongs(limit: Int = 60): List<Song> = readSongEntries("recent").take(limit).map { it.first }

    fun recordRecent(song: Song) {
        if (!song.cloud) return
        val previous = readSongEntries("recent")
        if (previous.firstOrNull()?.first == song) return
        val entries = previous.filterNot { it.first.key == song.key }
        writeSongEntries("recent", (listOf(song to System.currentTimeMillis()) + entries).take(60))
    }

    fun clearRecent() = writeObjectArray("recent", emptyList())

    fun favoriteSongs(): List<Song> = readSongEntries("favorites").map { it.first }

    fun isFavorite(songKey: String): Boolean = readSongEntries("favorites").any { it.first.key == songKey }

    fun setFavorite(song: Song, favorite: Boolean) {
        if (!song.cloud) return
        val entries = readSongEntries("favorites").filterNot { it.first.key == song.key }
        writeSongEntries(
            "favorites",
            if (favorite) listOf(song to System.currentTimeMillis()) + entries else entries,
        )
    }

    fun albums(): List<CloudLibraryAlbum> = readObjectArray("albums").mapNotNull { item ->
        val key = item.optString("key").takeIf(String::isNotBlank) ?: return@mapNotNull null
        CloudLibraryAlbum(
            key = key,
            albumId = item.optLong("albumId"),
            title = item.optString("title"),
            artist = item.optString("artist"),
            artwork = item.optString("artwork"),
            provider = item.optString("provider"),
            addedAt = item.optLong("addedAt"),
        )
    }

    fun setAlbum(album: CloudLibraryAlbum, favorite: Boolean) {
        val entries = albums().filterNot { it.key == album.key }
        val updated = if (favorite) listOf(album.copy(addedAt = System.currentTimeMillis())) + entries else entries
        writeObjectArray("albums", updated.map { it.toJson() })
    }

    fun artists(): List<CloudLibraryArtist> = readObjectArray("artists").mapNotNull { item ->
        val key = item.optString("key").takeIf(String::isNotBlank) ?: return@mapNotNull null
        CloudLibraryArtist(
            key = key,
            artistId = item.optLong("artistId"),
            name = item.optString("name"),
            artwork = item.optString("artwork"),
            provider = item.optString("provider"),
            addedAt = item.optLong("addedAt"),
        )
    }

    fun setArtist(artist: CloudLibraryArtist, favorite: Boolean) {
        val entries = artists().filterNot { it.key == artist.key }
        val updated = if (favorite) listOf(artist.copy(addedAt = System.currentTimeMillis())) + entries else entries
        writeObjectArray("artists", updated.map { it.toJson() })
    }

    fun playlists(): List<CloudLibraryPlaylist> = readObjectArray("playlists").mapNotNull { item ->
        val id = item.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
        val songs = item.optJSONArray("songs")?.let { array ->
            buildList {
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.toLibrarySong()?.let(::add)
                }
            }
        }.orEmpty()
        CloudLibraryPlaylist(
            id = id,
            name = item.optString("name"),
            songs = songs,
            createdAt = item.optLong("createdAt"),
        )
    }

    fun savePlaylists(playlists: List<CloudLibraryPlaylist>) {
        writeObjectArray("playlists", playlists.map { playlist ->
            JSONObject()
                .put("id", playlist.id)
                .put("name", playlist.name)
                .put("createdAt", playlist.createdAt)
                .put("songs", JSONArray().apply { playlist.songs.forEach { put(it.toLibraryJson()) } })
        })
    }

    private fun readSongEntries(key: String): List<Pair<Song, Long>> = readObjectArray(key).mapNotNull { item ->
        val song = item.optJSONObject("song")?.toLibrarySong() ?: return@mapNotNull null
        song to item.optLong("at")
    }

    private fun writeSongEntries(key: String, entries: List<Pair<Song, Long>>) {
        writeObjectArray(key, entries.map { (song, at) ->
            JSONObject().put("song", song.toLibraryJson()).put("at", at)
        })
    }

    private fun readObjectArray(key: String): List<JSONObject> = runCatching {
        val array = JSONArray(prefs.getString(key, "[]"))
        List(array.length()) { index -> array.optJSONObject(index) }.filterNotNull()
    }.getOrDefault(emptyList())

    private fun writeObjectArray(key: String, values: List<JSONObject>) {
        prefs.edit().putString(key, JSONArray(values).toString()).apply()
        revision++
    }
}

private fun CloudLibraryAlbum.toJson(): JSONObject = JSONObject()
    .put("key", key).put("albumId", albumId).put("title", title).put("artist", artist)
    .put("artwork", artwork).put("provider", provider).put("addedAt", addedAt)

private fun CloudLibraryArtist.toJson(): JSONObject = JSONObject()
    .put("key", key).put("artistId", artistId).put("name", name)
    .put("artwork", artwork).put("provider", provider).put("addedAt", addedAt)

internal fun Song.toLibraryJson(): JSONObject = JSONObject()
    .put("id", id).put("title", title).put("artist", artist).put("album", album)
    .put("albumId", albumId).put("artistId", artistId).put("duration", duration)
    .put("uri", uri).put("artwork", artwork).put("relativePath", relativePath)
    .put("added", added).put("track", track).put("cloud", cloud).put("volume", volume)
    .put("year", year).put("modified", modified).put("composer", composer)
    .put("albumArtist", albumArtist).put("artists", encodeSongArtists(artists))
    .put("playCount", playCount).put("provider", provider).put("fileName", fileName)
    .put("vip", vip).put("size", size)

private fun JSONObject.toLibrarySong(): Song? {
    val uri = optString("uri").takeIf(String::isNotBlank) ?: return null
    val title = optString("title").takeIf(String::isNotBlank) ?: return null
    return Song(
        id = optLong("id"),
        title = title,
        artist = optString("artist"),
        album = optString("album"),
        albumId = optLong("albumId"),
        artistId = optLong("artistId"),
        duration = optLong("duration"),
        uri = uri,
        artwork = optString("artwork"),
        relativePath = optString("relativePath"),
        added = optLong("added"),
        track = optInt("track"),
        cloud = optBoolean("cloud", true),
        volume = optString("volume", "external_primary"),
        year = optInt("year"),
        modified = optLong("modified"),
        composer = optString("composer"),
        albumArtist = optString("albumArtist"),
        artists = decodeSongArtists(optString("artists")),
        playCount = optInt("playCount"),
        provider = optString("provider"),
        fileName = optString("fileName"),
        vip = optBoolean("vip"),
        size = optLong("size"),
    )
}
