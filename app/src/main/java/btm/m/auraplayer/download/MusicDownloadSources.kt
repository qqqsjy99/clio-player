package btm.m.auraplayer.download

import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.data.PROVIDER_NETEASE
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.isQq
import btm.m.auraplayer.data.netease
import btm.m.auraplayer.data.qqMid
import btm.m.auraplayer.playback.DownloadSource
import btm.m.auraplayer.playback.StreamQuality
import btm.m.auraplayer.provider.core.ProviderStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull

internal fun downloadSources(app: AuraApplication, song: Song, quality: StreamQuality): Flow<DownloadSource> = flow {
    val provider = if (song.netease) PROVIDER_NETEASE else song.provider
    val track = when {
        song.netease -> song.id.toString()
        song.isQq -> song.qqMid()
        else -> song.uri.substringBefore('?').substringAfterLast('/').ifBlank { song.id.toString() }
    }
    val artists = song.artists.map { it.name }.filter(String::isNotBlank).ifEmpty {
        song.artist.split('/', '&', '、').map(String::trim).filter(String::isNotBlank)
    }
    val seen = mutableSetOf<Pair<String, Map<String, String>>>()
    suspend fun offer(source: DownloadSource?) {
        if (source != null && source.url.isNotBlank() && seen.add(source.url to source.requestHeaders)) emit(source)
    }
    if (track.isNotBlank() && app.providers.lxAvailable(provider)) {
        offer(attemptSource {
            app.providers.resolveLxStream(provider, track, quality.level, song.title, artists, song.album, song.duration, forceRefresh = true)
                ?.asDownload(quality)
        })
    }
    if (song.netease) offer(attemptSource { app.api.downloadSource(song.id, quality) })
    if (track.isNotBlank()) {
        offer(attemptSource { app.providers.streamBlocking(provider, track, quality.level, useImportedSource = false)?.asDownload(quality) })
    }
    offer(attemptSource { app.providers.resolveSource(song, quality.level, preferAlternate = true)?.stream?.asDownload(quality) })
}

private suspend fun attemptSource(resolve: suspend () -> DownloadSource?): DownloadSource? = withTimeoutOrNull(25_000L) {
    try {
        resolve()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

private fun ProviderStream.asDownload(quality: StreamQuality): DownloadSource? =
    takeUnless { it.isTrial }?.let { DownloadSource(it.url, "", quality, it.requestHeaders) }
