package btm.m.auraplayer.provider.http

import btm.m.auraplayer.provider.core.MusicProvider
import btm.m.auraplayer.provider.core.ProviderCapability
import btm.m.auraplayer.provider.core.ProviderQuality
import btm.m.auraplayer.provider.core.ProviderSearchRequest
import btm.m.auraplayer.provider.core.ProviderStream
import btm.m.auraplayer.provider.core.ProviderTrack
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * KuGou provider using its public search metadata endpoint. The playback endpoint is
 * consulted only for a URL KuGou already exposes; paid tracks stay unavailable.
 */
class KugouProvider(
    private val client: OkHttpClient = ProviderHttp.client,
    private val searchUrl: String = "https://mobiles.kugou.com/api/v3/search/song",
    private val streamUrl: String = "https://m.kugou.com/app/i/getSongInfo.php",
) : MusicProvider {
    override val id: String = ID
    override val displayName: String = "酷狗音乐"
    override val capabilities: Set<ProviderCapability> =
        setOf(ProviderCapability.SEARCH, ProviderCapability.STREAM)

    override suspend fun search(request: ProviderSearchRequest): List<ProviderTrack> {
        if (request.query.isBlank()) return emptyList()
        val response = client.getJson(
            searchUrl,
            mapOf(
                "format" to "json",
                "keyword" to request.query,
                "page" to "1",
                "pagesize" to request.limit.coerceIn(1, 50).toString(),
                "showtype" to "1",
            ),
            mapOf("User-Agent" to USER_AGENT, "Referer" to "https://www.kugou.com/"),
        )
        return parseSearch(response.optJSONObject("data")?.optJSONArray("info") ?: JSONArray())
    }

    override suspend fun stream(track: ProviderTrack, quality: ProviderQuality): ProviderStream? {
        val hash = track.metadata["hash"] ?: track.trackId
        if (hash.isBlank()) return null
        val response = client.getJson(
            streamUrl,
            mapOf("cmd" to "playInfo", "hash" to hash),
            mapOf("User-Agent" to USER_AGENT, "Referer" to "https://www.kugou.com/"),
        )
        val url = response.optString("url").trim()
        if (!url.startsWith("http", ignoreCase = true)) return null
        return ProviderStream(
            url = url.https(),
            mimeType = if (url.substringBefore('?').endsWith(".flac", ignoreCase = true)) "audio/flac" else "audio/mpeg",
            expiresAtEpochMs = System.currentTimeMillis() + 10 * 60_000L,
            requestHeaders = mapOf("Referer" to "https://www.kugou.com/"),
        )
    }

    internal fun parseSearch(items: JSONArray): List<ProviderTrack> = buildList {
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val hash = item.optString("hash").trim()
            val title = item.optString("songname").ifBlank { item.optString("filename").substringAfter(" - ") }
            if (hash.isBlank() || title.isBlank()) continue
            val cover = item.optJSONObject("trans_param")?.optString("union_cover").orEmpty()
            add(
                ProviderTrack(
                    providerId = id,
                    trackId = hash,
                    title = htmlDecode(title),
                    artists = item.optString("singername").split('/', '&', '、')
                        .map(::htmlDecode)
                        .filter(String::isNotBlank),
                    album = htmlDecode(item.optString("album_name")),
                    durationMs = item.optLong("duration", 0L).coerceAtLeast(0L) * 1000L,
                    artworkUrl = cover.replace("{size}", "500").https(),
                    vip = item.optInt("privilege", 0) == 0 || item.optString("error").contains("付费"),
                    metadata = mapOf(
                        "hash" to hash,
                        "albumId" to item.optString("album_id"),
                        "albumAudioId" to item.optString("album_audio_id"),
                    ),
                ),
            )
        }
    }.distinctBy { it.trackId }

    companion object {
        const val ID = "kugou"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
    }
}
