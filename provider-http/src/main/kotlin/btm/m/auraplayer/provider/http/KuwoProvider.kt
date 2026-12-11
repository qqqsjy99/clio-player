package btm.m.auraplayer.provider.http

import btm.m.auraplayer.provider.core.MusicProvider
import btm.m.auraplayer.provider.core.ProviderCapability
import btm.m.auraplayer.provider.core.ProviderQuality
import btm.m.auraplayer.provider.core.ProviderSearchRequest
import btm.m.auraplayer.provider.core.ProviderStream
import btm.m.auraplayer.provider.core.ProviderTrack
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

/**
 * Kuwo provider backed by Kuwo's public web search and URL conversion endpoints.
 * Paid/regional tracks that do not return a public URL are reported as unavailable.
 */
class KuwoProvider(
    private val client: OkHttpClient = ProviderHttp.client,
    private val searchUrl: String = "https://search.kuwo.cn/r.s",
    private val streamUrl: String = "https://antiserver.kuwo.cn/anti.s",
) : MusicProvider {
    override val id: String = ID
    override val displayName: String = "酷我音乐"
    override val capabilities: Set<ProviderCapability> =
        setOf(ProviderCapability.SEARCH, ProviderCapability.STREAM)

    override suspend fun search(request: ProviderSearchRequest): List<ProviderTrack> {
        if (request.query.isBlank()) return emptyList()
        val response = client.getJson(
            searchUrl,
            mapOf(
                "all" to request.query,
                "ft" to "music",
                "itemset" to "web_2013",
                "client" to "kt",
                "pn" to "0",
                "rn" to request.limit.coerceIn(1, 50).toString(),
                "rformat" to "json",
                "encoding" to "utf8",
            ),
            mapOf("User-Agent" to USER_AGENT, "Referer" to "https://www.kuwo.cn/"),
        )
        val parsed = parseSearch(response.optJSONArray("abslist") ?: JSONArray())
        return resolveReachableArtworks(parsed)
    }

    override suspend fun stream(track: ProviderTrack, quality: ProviderQuality): ProviderStream? {
        val rawRid = track.metadata["rid"] ?: track.trackId
        if (rawRid.isBlank()) return null
        val rid = if (rawRid.startsWith("MUSIC_", ignoreCase = true)) rawRid else "MUSIC_$rawRid"
        val body = client.getText(
            streamUrl,
            mapOf(
                "type" to "convert_url",
                "format" to "mp3",
                "response" to "url",
                "rid" to rid,
            ),
            mapOf("User-Agent" to USER_AGENT, "Referer" to "https://www.kuwo.cn/"),
        ).trim()
        if (!body.startsWith("http", ignoreCase = true)) return null
        return ProviderStream(
            url = body.https(),
            mimeType = "audio/mpeg",
            expiresAtEpochMs = System.currentTimeMillis() + 10 * 60_000L,
        )
    }

    private fun parseSearch(items: JSONArray): List<ProviderTrack> = buildList {
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val rid = item.optString("MUSICRID").trim()
            val title = item.decodedField("NAME").ifBlank { item.decodedField("SONGNAME") }
            if (rid.isBlank() || title.isBlank()) continue
            val artist = item.decodedField("ARTIST").replace(escapedArtistSeparator, "&")
            val albumCover = normalizeArtworkUrl(
                item.decodedField("web_albumpic_short").ifBlank { item.decodedField("PICPATH") },
                prefix = "https://img2.kuwo.cn/star/albumcover/",
            )
            val artistCover = normalizeArtworkUrl(
                item.decodedField("web_artistpic_short"),
                prefix = "https://img1.kuwo.cn/star/starheads/",
            )
            val mvCover = normalizeArtworkUrl(
                item.decodedField("hts_MVPIC"),
                prefix = "https://img4.kuwo.cn/wmvpic/",
            )
            val artwork = albumCover.ifBlank { artistCover }.ifBlank { mvCover }
            val numericId = rid.substringAfterLast('_').takeIf(String::isNotBlank) ?: rid
            add(
                ProviderTrack(
                    providerId = id,
                    trackId = numericId,
                    title = htmlDecode(title),
                    artists = artist.split('/', '&', '、')
                        .map(::htmlDecode)
                        .filter(String::isNotBlank),
                    album = htmlDecode(item.decodedField("ALBUM")),
                    durationMs = item.optLong("DURATION").coerceAtLeast(0L) * 1000L,
                    artworkUrl = artwork.https(),
                    metadata = buildMap {
                        put("rid", rid)
                        if (artistCover.isNotBlank() && artistCover != artwork) put("artistCover", artistCover)
                        if (mvCover.isNotBlank() && mvCover != artwork) put("mvCover", mvCover)
                    },
                ),
            )
        }
    }.distinctBy { it.trackId }

    private fun JSONObject.decodedField(key: String): String {
        val raw = optString(key)
        return runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
    }

    private fun normalizeArtworkUrl(
        raw: String,
        prefix: String = "https://img2.kuwo.cn/star/albumcover/",
    ): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed.https()
        }
        val clean = trimmed.trimStart('/').let { path ->
            if (path.startsWith("120/")) "500/" + path.removePrefix("120/") else path
        }
        return "$prefix$clean"
    }

    private suspend fun resolveReachableArtworks(tracks: List<ProviderTrack>): List<ProviderTrack> =
        coroutineScope {
            tracks.map { track ->
                async(Dispatchers.IO) {
                    val candidates = listOfNotNull(
                        track.artworkUrl.takeIf(String::isNotBlank),
                        track.metadata["artistCover"]?.takeIf(String::isNotBlank),
                        track.metadata["mvCover"]?.takeIf(String::isNotBlank),
                    ).distinct()
                    if (candidates.size <= 1) return@async track
                    val reachable = candidates.firstOrNull { isImageReachable(it) } ?: track.artworkUrl
                    if (reachable == track.artworkUrl) track else track.copy(artworkUrl = reachable)
                }
            }.awaitAll()
        }

    private fun isImageReachable(url: String): Boolean = runCatching {
        val req = Request.Builder().url(url).head().build()
        client.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    companion object {
        const val ID = "kuwo"
        private val escapedArtistSeparator = Regex("""\\+u0026""")
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
    }
}
