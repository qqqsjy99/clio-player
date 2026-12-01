package btm.m.auraplayer.provider.http

import btm.m.auraplayer.provider.core.MusicProvider
import btm.m.auraplayer.provider.core.ProviderCapability
import btm.m.auraplayer.provider.core.ProviderQuality
import btm.m.auraplayer.provider.core.ProviderSearchRequest
import btm.m.auraplayer.provider.core.ProviderStream
import btm.m.auraplayer.provider.core.ProviderTrack
import okhttp3.OkHttpClient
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
        val body = client.getText(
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
        return parseSearch(body)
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

    internal fun parseSearch(body: String): List<ProviderTrack> {
        val objects = Regex("\\{[^{}]*'MUSICRID':'[^{}]*?}").findAll(body)
        return objects.mapNotNull { match ->
            val objectBody = match.value
            val rid = field(objectBody, "MUSICRID") ?: return@mapNotNull null
            val title = field(objectBody, "NAME") ?: field(objectBody, "SONGNAME") ?: return@mapNotNull null
            val artist = field(objectBody, "ARTIST").orEmpty()
            val album = field(objectBody, "ALBUM").orEmpty()
            val durationSeconds = field(objectBody, "DURATION")?.toLongOrNull() ?: 0L
            val artwork = field(objectBody, "web_albumpic_short")
                ?: field(objectBody, "PICPATH").orEmpty()
            val numericId = rid.substringAfterLast('_').takeIf(String::isNotBlank) ?: rid
            ProviderTrack(
                providerId = id,
                trackId = numericId,
                title = htmlDecode(title),
                artists = artist.split('/', '&', '、')
                    .map(::htmlDecode)
                    .filter(String::isNotBlank),
                album = htmlDecode(album),
                durationMs = durationSeconds.coerceAtLeast(0L) * 1000L,
                artworkUrl = artwork.https(),
                metadata = mapOf("rid" to rid),
            )
        }.distinctBy { it.trackId }.toList()
    }

    private fun field(body: String, key: String): String? {
        val pattern = Regex("'" + Regex.escape(key) + "':'((?:\\\\.|[^'])*)'")
        val raw = pattern.find(body)?.groupValues?.getOrNull(1) ?: return null
        return runCatching { URLDecoder.decode(raw.replace("\\'", "'"), "UTF-8") }
            .getOrDefault(raw.replace("\\'", "'"))
    }

    companion object {
        const val ID = "kuwo"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
    }
}
