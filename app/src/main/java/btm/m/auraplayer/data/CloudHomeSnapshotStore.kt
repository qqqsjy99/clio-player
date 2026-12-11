// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class NeteaseHomeSnapshot(
    val userId: Long,
    val homeItems: List<CloudHomeItem>,
    val discoverAlbums: List<CloudHomeItem>,
    val recommendedPlaylists: List<CloudHomeItem>,
    val followedAlbums: List<CloudHomeItem>,
    val publicBanners: List<CloudHomeItem>,
    val recentSongs: List<Song>,
    val dailySongs: List<Song>,
)

internal data class QqHomeSnapshot(
    val userId: Long,
    val recommended: List<CloudPlaylist>,
    val hotPlaylists: List<CloudPlaylist>,
    val newSongs: List<Song>,
    val newAlbums: List<CatalogAlbum>,
    val charts: List<QqChart>,
    val publicBanners: List<CloudHomeItem>,
)

/** 持久化云端主页轻量快照，冷启动时优先展示上次固定布局并后台静默刷新。 */
internal class CloudHomeSnapshotStore(context: Context) {
    private val dir = File(context.filesDir, "cloud_home_snapshots").apply { mkdirs() }
    private val neteaseFile = File(dir, "netease_home.json")
    private val qqFile = File(dir, "qq_home.json")

    fun loadNetease(): NeteaseHomeSnapshot? = runCatching {
        if (!neteaseFile.isFile) return null
        val root = JSONObject(neteaseFile.readText())
        NeteaseHomeSnapshot(
            userId = root.optLong("userId", 0L),
            homeItems = root.optJSONArray("homeItems").toHomeItems(),
            discoverAlbums = root.optJSONArray("discoverAlbums").toHomeItems(),
            recommendedPlaylists = root.optJSONArray("recommendedPlaylists").toHomeItems(),
            followedAlbums = root.optJSONArray("followedAlbums").toHomeItems(),
            publicBanners = root.optJSONArray("publicBanners").toHomeItems(),
            recentSongs = root.optJSONArray("recentSongs").toSongs(),
            dailySongs = root.optJSONArray("dailySongs").toSongs(),
        )
    }.getOrNull()

    fun saveNetease(snapshot: NeteaseHomeSnapshot) {
        runCatching {
            val root = JSONObject().apply {
                put("userId", snapshot.userId)
                put("homeItems", snapshot.homeItems.toHomeItemJson())
                put("discoverAlbums", snapshot.discoverAlbums.toHomeItemJson())
                put("recommendedPlaylists", snapshot.recommendedPlaylists.toHomeItemJson())
                put("followedAlbums", snapshot.followedAlbums.toHomeItemJson())
                put("publicBanners", snapshot.publicBanners.toHomeItemJson())
                put("recentSongs", snapshot.recentSongs.take(24).toSongJson())
                put("dailySongs", snapshot.dailySongs.take(12).toSongJson())
            }
            writeAtomically(neteaseFile, root.toString())
        }
    }

    fun loadQq(): QqHomeSnapshot? = runCatching {
        if (!qqFile.isFile) return null
        val root = JSONObject(qqFile.readText())
        QqHomeSnapshot(
            userId = root.optLong("userId", 0L),
            recommended = root.optJSONArray("recommended").toPlaylists(),
            hotPlaylists = root.optJSONArray("hotPlaylists").toPlaylists(),
            newSongs = root.optJSONArray("newSongs").toSongs(),
            newAlbums = root.optJSONArray("newAlbums").toAlbums(),
            charts = root.optJSONArray("charts").toQqCharts(),
            publicBanners = root.optJSONArray("publicBanners").toHomeItems(),
        )
    }.getOrNull()

    fun saveQq(snapshot: QqHomeSnapshot) {
        runCatching {
            val root = JSONObject().apply {
                put("userId", snapshot.userId)
                put("recommended", snapshot.recommended.toPlaylistJson())
                put("hotPlaylists", snapshot.hotPlaylists.toPlaylistJson())
                put("newSongs", snapshot.newSongs.take(24).toSongJson())
                put("newAlbums", snapshot.newAlbums.take(16).toAlbumJson())
                put("charts", snapshot.charts.toQqChartJson())
                put("publicBanners", snapshot.publicBanners.toHomeItemJson())
            }
            writeAtomically(qqFile, root.toString())
        }
    }

    fun clearAll() {
        runCatching { neteaseFile.delete() }
        runCatching { qqFile.delete() }
    }

    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
    }
}

private fun List<CloudHomeItem>.toHomeItemJson(): JSONArray = JSONArray().apply {
    for (item in this@toHomeItemJson) {
        put(
            JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("subtitle", item.subtitle)
                put("artwork", item.artwork)
                put("kind", item.kind)
                put("sourceId", item.sourceId)
                put("section", item.section)
                put("actionType", item.actionType)
                put("actionId", item.actionId)
                put("actionKey", item.actionKey)
            },
        )
    }
}

private fun JSONArray?.toHomeItems(): List<CloudHomeItem> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            add(
                CloudHomeItem(
                    id = o.optLong("id"),
                    title = o.optString("title"),
                    subtitle = o.optString("subtitle"),
                    artwork = o.optString("artwork"),
                    kind = o.optString("kind", "playlist"),
                    sourceId = o.optLong("sourceId", o.optLong("id")),
                    section = o.optString("section"),
                    actionType = o.optString("actionType"),
                    actionId = o.optLong("actionId", o.optLong("id")),
                    actionKey = o.optString("actionKey"),
                ),
            )
        }
    }
}

private fun List<CloudPlaylist>.toPlaylistJson(): JSONArray = JSONArray().apply {
    for (item in this@toPlaylistJson) {
        put(
            JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("count", item.count)
                put("artwork", item.artwork)
                put("specialType", item.specialType)
                put("creatorId", item.creatorId)
                put("provider", item.provider)
            },
        )
    }
}

private fun JSONArray?.toPlaylists(): List<CloudPlaylist> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            add(
                CloudPlaylist(
                    id = o.optLong("id"),
                    name = o.optString("name"),
                    count = o.optInt("count"),
                    artwork = o.optString("artwork"),
                    specialType = o.optInt("specialType"),
                    creatorId = o.optLong("creatorId"),
                    provider = o.optString("provider"),
                ),
            )
        }
    }
}

private fun List<CatalogAlbum>.toAlbumJson(): JSONArray = JSONArray().apply {
    for (item in this@toAlbumJson) {
        put(
            JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("artwork", item.artwork)
                put("artistId", item.artistId)
                put("artist", item.artist)
                put("published", item.published)
                put("count", item.count)
                put("type", item.type)
                put("subType", item.subType)
                put("provider", item.provider)
            },
        )
    }
}

private fun JSONArray?.toAlbums(): List<CatalogAlbum> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            add(
                CatalogAlbum(
                    id = o.optLong("id"),
                    title = o.optString("title"),
                    artwork = o.optString("artwork"),
                    artistId = o.optLong("artistId"),
                    artist = o.optString("artist"),
                    published = o.optLong("published"),
                    count = o.optInt("count"),
                    type = o.optString("type"),
                    subType = o.optString("subType"),
                    provider = o.optString("provider"),
                ),
            )
        }
    }
}

private fun List<QqChart>.toQqChartJson(): JSONArray = JSONArray().apply {
    for (item in this@toQqChartJson) {
        put(
            JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("subtitle", item.subtitle)
                put("artwork", item.artwork)
            },
        )
    }
}

private fun JSONArray?.toQqCharts(): List<QqChart> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            add(
                QqChart(
                    id = o.optInt("id"),
                    title = o.optString("title"),
                    subtitle = o.optString("subtitle"),
                    artwork = o.optString("artwork"),
                ),
            )
        }
    }
}

private fun List<Song>.toSongJson(): JSONArray = JSONArray().apply {
    for (song in this@toSongJson) {
        put(
            JSONObject().apply {
                put("id", song.id)
                put("title", song.title)
                put("artist", song.artist)
                put("album", song.album)
                put("albumId", song.albumId)
                put("artistId", song.artistId)
                put("duration", song.duration)
                put("uri", song.uri)
                put("artwork", song.artwork)
                put("cloud", song.cloud)
                put("provider", song.provider)
                put("vip", song.vip)
            },
        )
    }
}

private fun JSONArray?.toSongs(): List<Song> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            add(
                Song(
                    id = o.optLong("id"),
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    album = o.optString("album"),
                    albumId = o.optLong("albumId"),
                    artistId = o.optLong("artistId"),
                    duration = o.optLong("duration"),
                    uri = o.optString("uri"),
                    artwork = o.optString("artwork"),
                    cloud = o.optBoolean("cloud", true),
                    provider = o.optString("provider"),
                    vip = o.optBoolean("vip"),
                ),
            )
        }
    }
}
