package btm.m.auraplayer.provider

import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.data.PROVIDER_KUGOU
import btm.m.auraplayer.data.PROVIDER_KUWO
import btm.m.auraplayer.data.PROVIDER_NETEASE
import btm.m.auraplayer.data.PROVIDER_QQ
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.SongArtist
import btm.m.auraplayer.data.decodeSongArtists
import btm.m.auraplayer.data.qqMid
import btm.m.auraplayer.provider.core.MusicProvider
import btm.m.auraplayer.provider.core.ProviderCapability
import btm.m.auraplayer.provider.core.ProviderQuality
import btm.m.auraplayer.provider.core.ProviderRegistry
import btm.m.auraplayer.provider.core.ProviderSearchRequest
import btm.m.auraplayer.provider.core.ProviderStream
import btm.m.auraplayer.provider.core.ProviderTrack
import btm.m.auraplayer.provider.core.SmartSourceResolver
import btm.m.auraplayer.provider.core.SourceResolution
import btm.m.auraplayer.provider.core.SourceTarget
import btm.m.auraplayer.provider.http.KugouProvider
import btm.m.auraplayer.provider.http.KuwoProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class AuraProviderRuntime(private val app: AuraApplication) {
    val lxSources = LxSourceManager(app)

    @Volatile
    private var activeRegistry: ProviderRegistry = buildRegistry()

    val registry: ProviderRegistry get() = activeRegistry

    val resolver: SmartSourceResolver
        get() = SmartSourceResolver(
            registry = activeRegistry,
            providerPriority = listOf(PROVIDER_NETEASE, PROVIDER_QQ, PROVIDER_KUWO, PROVIDER_KUGOU) +
                activeRegistry.all.map(MusicProvider::id),
            fallbackStream = { track, quality ->
                resolveLxStream(
                    providerId = track.providerId,
                    trackId = track.trackId,
                    qualityLevel = quality.level,
                    title = track.title,
                    artists = track.artists,
                    album = track.album,
                    durationMs = track.durationMs,
                )
            },
            onDiagnostic = { message -> android.util.Log.d("AuraProvider", message) },
        )

    fun reload() {
        activeRegistry = buildRegistry()
        selectedStream = null
        streamCache.clear()
        lxStreamCache.clear()
    }

    private fun buildRegistry(): ProviderRegistry {
        val store = CustomSourceStore(app)
        val enabled = store.enabled()
        val builtIns = listOf(
            NeteaseMusicProvider(app),
            QqMusicProvider(app),
            KuwoProvider(),
            KugouProvider(),
        ).filter { it.id in enabled }
        val custom = store.load().map { JsonHttpProvider(it) }
        return ProviderRegistry(builtIns + custom)
    }

    private data class CachedStream(val stream: ProviderStream, val fetchedAtMs: Long)

    private val streamCache = ConcurrentHashMap<String, CachedStream>()
    private val lxStreamCache = ConcurrentHashMap<String, CachedStream>()
    @Volatile private var selectedStream: Pair<String, CachedStream>? = null

    fun playbackSong(song: Song, stream: ProviderStream): Song {
        val token = java.util.UUID.randomUUID().toString()
        selectedStream = token to CachedStream(stream, System.currentTimeMillis())
        val base = android.net.Uri.parse(song.uri)
        val uri = base.buildUpon().clearQuery().apply {
            base.queryParameterNames.filterNot { it == "sourceSwitch" }.forEach { name ->
                base.getQueryParameters(name).forEach { appendQueryParameter(name, it) }
            }
            appendQueryParameter("sourceSwitch", token)
        }.build()
        return song.copy(uri = uri.toString())
    }

    fun selectedPlaybackStream(token: String): ProviderStream? {
        val (key, cached) = selectedStream ?: return null
        val now = System.currentTimeMillis()
        return cached.stream.takeIf {
            key == token && now - cached.fetchedAtMs < 5 * 60_000L &&
                (it.expiresAtEpochMs <= 0L || it.expiresAtEpochMs > now + 15_000L)
        }
    }

    fun supports(providerId: String): Boolean =
        registry[providerId] != null || lxSources.supports(providerId)

    fun lxAvailable(providerId: String): Boolean = lxSources.supports(providerId)

    fun providerName(providerId: String): String = registry[providerId]?.displayName ?: providerId

    suspend fun search(providerId: String, query: String, limit: Int = 20): List<ProviderTrack> {
        val provider = registry[providerId] ?: return emptyList()
        return provider.search(ProviderSearchRequest(query, limit))
    }

    suspend fun searchAll(query: String, limitPerProvider: Int = 8) =
        registry.searchAll(ProviderSearchRequest(query, limitPerProvider))

    suspend fun resolveSource(song: Song, qualityLevel: String, preferAlternate: Boolean = false): SourceResolution? {
        val artists = song.artists.map(SongArtist::name).filter(String::isNotBlank)
            .ifEmpty { song.artist.split('/', '&', '、').map(String::trim).filter(String::isNotBlank) }
        val sourceProvider = song.provider.ifBlank { PROVIDER_NETEASE }
        val sourceTrackId = when (sourceProvider) {
            PROVIDER_QQ -> song.qqMid()
            PROVIDER_NETEASE -> song.id.toString()
            else -> song.uri.substringAfter("aura://$sourceProvider/", "").substringBefore('?').trim('/')
                .ifBlank { song.id.toString() }
        }
        val target = SourceTarget(song.title, artists, song.album, song.duration)
        if (preferAlternate && song.cloud) {
            val alternate = withTimeoutOrNull(22_000L) {
                withContext(Dispatchers.IO) {
                    resolver.resolve(target, ProviderQuality(qualityLevel), excludedProviderId = sourceProvider)
                }
            }
            if (alternate != null) {
                ProviderDiagnostics.log(app, "PROVIDER", "跨平台匹配 ${alternate.track.key}")
                return alternate
            }
        }
        if (song.cloud && sourceTrackId.isNotBlank()) {
            ProviderDiagnostics.log(
                app,
                "PROVIDER",
                "切换 ${song.title} / ${song.artist} source=$sourceProvider:$sourceTrackId q=$qualityLevel",
            )
            val direct = resolveLxStream(
                providerId = sourceProvider,
                trackId = sourceTrackId,
                qualityLevel = qualityLevel,
                title = song.title,
                artists = artists,
                album = song.album,
                durationMs = song.duration,
            )
            if (direct != null) {
                ProviderDiagnostics.log(app, "PROVIDER", "切换直接命中 LX $sourceProvider:$sourceTrackId")
                return SourceResolution(
                    track = ProviderTrack(
                        providerId = sourceProvider,
                        trackId = sourceTrackId,
                        title = song.title,
                        artists = artists,
                        album = song.album,
                        durationMs = song.duration,
                        artworkUrl = song.artwork,
                        vip = song.vip,
                    ),
                    stream = direct,
                    score = btm.m.auraplayer.provider.core.MatchScore(
                        title = 1.0, artist = 1.0, album = 1.0, duration = 1.0, total = 1.0, accepted = true,
                    ),
                )
            }
            ProviderDiagnostics.log(app, "PROVIDER", "直接 LX 未命中 $sourceProvider:$sourceTrackId")
        } else {
            ProviderDiagnostics.log(
                app,
                "PROVIDER",
                "切换缺少平台 ID：cloud=${song.cloud} provider=$sourceProvider uri=${song.uri}",
            )
        }
        val resolved = if (preferAlternate && song.cloud) null else withContext(Dispatchers.IO) {
            resolver.resolve(
                target = target,
                quality = ProviderQuality(qualityLevel),
                excludedTrackKeys = if (song.cloud) setOf("$sourceProvider:$sourceTrackId") else emptySet(),
            )
        }
        ProviderDiagnostics.log(
            app,
            "PROVIDER",
            if (resolved == null) "跨平台匹配无结果" else
                "跨平台匹配 ${resolved.track.providerId}:${resolved.track.trackId} score=${"%.3f".format(resolved.score.total)}",
        )
        return resolved
    }

    suspend fun resolveByMetadata(
        title: String,
        artists: List<String>,
        album: String,
        durationMs: Long,
        qualityLevel: String,
        excludedTrackKeys: Set<String> = emptySet(),
    ): SourceResolution? = resolver.resolve(
        target = SourceTarget(title, artists, album, durationMs),
        quality = ProviderQuality(qualityLevel),
        excludedTrackKeys = excludedTrackKeys,
    )

    fun streamBlocking(providerId: String, trackId: String, qualityLevel: String, useImportedSource: Boolean = true): ProviderStream? {
        val cacheKey = if (useImportedSource) "$providerId:$trackId:$qualityLevel" else "direct:$providerId:$trackId:$qualityLevel"
        val now = System.currentTimeMillis()
        streamCache[cacheKey]?.let { cached ->
            val stillValid = cached.stream.expiresAtEpochMs <= 0L || cached.stream.expiresAtEpochMs > now + 15_000L
            if (stillValid && now - cached.fetchedAtMs < 8 * 60_000L) return cached.stream
            streamCache.remove(cacheKey)
        }
        val provider = registry[providerId]
        val lx = if (useImportedSource && lxAvailable(providerId)) {
            resolveLxBlocking(providerId, trackId, qualityLevel)
        } else {
            null
        }
        val stream = lx ?: if (provider != null) {
            val track = ProviderTrack(
                providerId = providerId,
                trackId = trackId,
                title = "",
                metadata = mapOf("hash" to trackId, "rid" to trackId, "songmid" to trackId),
            )
            runBlocking {
                runCatching { provider.stream(track, ProviderQuality(qualityLevel)) }.getOrNull()
            }
        } else {
            null
        } ?: return null
        streamCache[cacheKey] = CachedStream(stream, now)
        return stream
    }

    suspend fun resolveLxStream(
        providerId: String,
        trackId: String,
        qualityLevel: String,
        title: String = "",
        artists: List<String> = emptyList(),
        album: String = "",
        durationMs: Long = 0L,
        forceRefresh: Boolean = false,
    ): ProviderStream? {
        val cacheKey = "lx:$providerId:$trackId:$qualityLevel"
        val now = System.currentTimeMillis()
        lxStreamCache[cacheKey]?.let { cached ->
            val stillValid = cached.stream.expiresAtEpochMs <= 0L || cached.stream.expiresAtEpochMs > now + 15_000L
            if (!forceRefresh && stillValid && now - cached.fetchedAtMs < 8 * 60_000L) return cached.stream
            lxStreamCache.remove(cacheKey)
        }
        val url = lxSources.resolve(providerId, trackId, qualityLevel, title, artists, album, durationMs) ?: return null
        val stream = ProviderStream(secureMusicUrl(url), expiresAtEpochMs = now + 10 * 60_000L)
        lxStreamCache[cacheKey] = CachedStream(stream, now)
        return stream
    }

    fun resolveLxBlocking(
        providerId: String,
        trackId: String,
        qualityLevel: String,
        title: String = "",
        artists: List<String> = emptyList(),
        album: String = "",
        durationMs: Long = 0L,
    ): ProviderStream? = runBlocking {
        runCatching {
            resolveLxStream(providerId, trackId, qualityLevel, title, artists, album, durationMs)
        }.getOrNull()
    }

    fun toSong(track: ProviderTrack): Song {
        val provider = if (track.providerId == PROVIDER_NETEASE) "" else track.providerId
        val uri = when (track.providerId) {
            PROVIDER_NETEASE -> "aura://netease/${track.trackId}"
            PROVIDER_QQ -> "aura://qqmusic/${track.trackId}"
            else -> "aura://${track.providerId}/${track.trackId}"
        }
        val numericId = track.trackId.toLongOrNull()?.takeIf { it > 0L }
            ?: (track.trackId.hashCode().toLong() and 0x7fff_ffffL)
        return Song(
            id = numericId,
            title = track.title,
            artist = track.artistLine,
            album = track.album,
            albumId = track.metadata["albumId"]?.toLongOrNull() ?: 0L,
            artistId = track.metadata["artistId"]?.toLongOrNull() ?: 0L,
            duration = track.durationMs,
            uri = uri,
            artwork = track.artworkUrl,
            cloud = true,
            provider = provider,
            vip = track.vip,
            artists = track.metadata["artists"]?.let(::decodeSongArtists)
                .orEmpty().ifEmpty { track.artists.map { SongArtist(0L, it) } },
        )
    }
}

private class NeteaseMusicProvider(private val app: AuraApplication) : MusicProvider {
    override val id: String = PROVIDER_NETEASE
    override val displayName: String = "网易云音乐"
    override val capabilities: Set<ProviderCapability> =
        setOf(ProviderCapability.SEARCH, ProviderCapability.STREAM)

    override suspend fun search(request: ProviderSearchRequest): List<ProviderTrack> =
        app.api.search(request.query, offset = 0)
            .take(request.limit.coerceAtLeast(1))
            .map { song ->
                ProviderTrack(
                    providerId = id,
                    trackId = song.id.toString(),
                    title = song.title,
                    artists = song.artists.map(SongArtist::name).filter(String::isNotBlank)
                        .ifEmpty { song.artist.split('/', '&', '、').map(String::trim).filter(String::isNotBlank) },
                    album = song.album,
                    durationMs = song.duration,
                    artworkUrl = song.artwork,
                    vip = song.vip,
                    metadata = mapOf(
                        "albumId" to song.albumId.toString(),
                        "artistId" to song.artistId.toString(),
                        "artists" to btm.m.auraplayer.data.encodeSongArtists(song.artists),
                    ),
                )
            }

    override suspend fun stream(track: ProviderTrack, quality: ProviderQuality): ProviderStream? {
        val id = track.trackId.toLongOrNull() ?: return null
        val url = app.api.resolveBlocking(id, quality.level)
        val info = btm.m.auraplayer.playback.PlaybackStreams.records[id]
        return ProviderStream(
            url,
            mimeType = if (info?.codec?.contains("flac", true) == true) "audio/flac" else "",
            expiresAtEpochMs = System.currentTimeMillis() + 5 * 60_000L,
            isTrial = info?.isTrial == true,
        )
    }
}

private class QqMusicProvider(private val app: AuraApplication) : MusicProvider {
    override val id: String = PROVIDER_QQ
    override val displayName: String = "QQ音乐"
    override val capabilities: Set<ProviderCapability> =
        setOf(ProviderCapability.SEARCH, ProviderCapability.STREAM)

    override suspend fun search(request: ProviderSearchRequest): List<ProviderTrack> =
        app.qq.search(request.query, offset = 0, pageSize = request.limit.coerceIn(1, 30))
            .items
            .map { song ->
                ProviderTrack(
                    providerId = id,
                    trackId = song.qqMid(),
                    title = song.title,
                    artists = song.artists.map(SongArtist::name).filter(String::isNotBlank)
                        .ifEmpty { song.artist.split('/', '&', '、').map(String::trim).filter(String::isNotBlank) },
                    album = song.album,
                    durationMs = song.duration,
                    artworkUrl = song.artwork,
                    vip = song.vip,
                )
            }

    override suspend fun stream(track: ProviderTrack, quality: ProviderQuality): ProviderStream? {
        if (track.trackId.isBlank()) return null
        val url = app.qq.resolveBlocking(track.trackId, quality.level)
        val info = btm.m.auraplayer.playback.PlaybackStreams.qqRecords[track.trackId]
        return ProviderStream(
            url,
            mimeType = if (info?.codec?.contains("flac", true) == true) "audio/flac" else "",
            expiresAtEpochMs = System.currentTimeMillis() + 5 * 60_000L,
            isTrial = info?.isTrial == true,
        )
    }
}
