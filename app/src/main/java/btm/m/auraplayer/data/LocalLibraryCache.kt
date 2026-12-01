package btm.m.auraplayer.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persists the last successful local scan so a cold start can show the library
 * immediately instead of flashing an empty page while SAF is re-indexed.
 */
class LocalLibraryCache(context: Context) {
    private val file = File(context.applicationContext.filesDir, "local-library-cache.json")

    data class Snapshot(
        val songs: List<Song>,
        val folderUris: Set<String> = emptySet(),
        val scannedAt: Long = 0L,
    )

    fun loadSnapshot(): Snapshot = runCatching {
        if (!file.isFile) return Snapshot(emptyList())
        val raw = file.readText(Charsets.UTF_8)
        val trimmed = raw.trimStart()
        if (!trimmed.startsWith("{")) {
            return Snapshot(decodeSongs(JSONArray(raw)))
        }
        val root = JSONObject(raw)
        val foldersJson = root.optJSONArray("folders") ?: JSONArray()
        val folders = buildSet {
            for (index in 0 until foldersJson.length()) {
                foldersJson.optString(index).takeIf(String::isNotBlank)?.let(::add)
            }
        }
        Snapshot(
            songs = decodeSongs(root.optJSONArray("songs") ?: JSONArray()),
            folderUris = folders,
            scannedAt = root.optLong("scannedAt"),
        )
    }.getOrDefault(Snapshot(emptyList()))

    fun load(): List<Song> = loadSnapshot().songs

    fun save(
        songs: List<Song>,
        folderUris: Collection<String> = emptyList(),
        scannedAt: Long = System.currentTimeMillis(),
    ) {
        runCatching {
            val array = JSONArray()
            songs.asSequence().filterNot { it.cloud }.distinctBy { it.key }.forEach { array.put(it.toJson()) }
            val root = JSONObject()
                .put("version", 2)
                .put("scannedAt", scannedAt)
                .put("folders", JSONArray(folderUris.distinct()))
                .put("songs", array)
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(root.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.writeText(root.toString(), Charsets.UTF_8)
                temp.delete()
            }
        }
    }

    private fun decodeSongs(array: JSONArray): List<Song> =
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                item.toSong()?.let(::add)
            }
        }.distinctBy { it.key }

    private fun Song.toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("artist", artist)
        .put("album", album)
        .put("albumId", albumId)
        .put("artistId", artistId)
        .put("duration", duration)
        .put("uri", uri)
        .put("artwork", artwork)
        .put("relativePath", relativePath)
        .put("added", added)
        .put("track", track)
        .put("volume", volume)
        .put("year", year)
        .put("modified", modified)
        .put("composer", composer)
        .put("albumArtist", albumArtist)
        .put("artists", encodeSongArtists(artists))
        .put("playCount", playCount)
        .put("fileName", fileName)
        .put("size", size)

    private fun JSONObject.toSong(): Song? {
        val uri = optString("uri").takeIf(String::isNotBlank) ?: return null
        return Song(
            id = optLong("id"),
            title = optString("title"),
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
            volume = optString("volume", "external_primary"),
            year = optInt("year"),
            modified = optLong("modified"),
            composer = optString("composer"),
            albumArtist = optString("albumArtist"),
            artists = decodeSongArtists(optString("artists")),
            playCount = optInt("playCount"),
            fileName = optString("fileName"),
            size = optLong("size"),
        )
    }
}
