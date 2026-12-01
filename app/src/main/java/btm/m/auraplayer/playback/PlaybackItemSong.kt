package btm.m.auraplayer.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import btm.m.auraplayer.data.PROVIDER_QQ
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.decodeSongArtists

@UnstableApi
internal fun MediaItem.toPlaybackSong(): Song {
    val metadata = mediaMetadata
    val cloud = mediaId.startsWith("cloud:")
    val cloudKey = mediaId.removePrefix("cloud:")
    val keyHead = cloudKey.substringBefore(':')
    val provider = keyHead.takeIf { it.toLongOrNull() == null && it != cloudKey }.orEmpty()
    val trackId = if (provider.isBlank()) cloudKey else cloudKey.substringAfter(':')
    val itemUri = localConfiguration?.uri
    val cleanUri = when {
        !cloud -> mediaId.removePrefix("local:")
        itemUri != null && itemUri.scheme == "aura" -> itemUri.buildUpon().clearQuery().build().toString()
        provider == PROVIDER_QQ -> "aura://qqmusic/$trackId"
        provider.isNotBlank() -> "aura://$provider/$trackId"
        else -> "aura://netease/$trackId"
    }
    return Song(
        id = trackId.toLongOrNull() ?: mediaId.hashCode().toLong(),
        title = metadata.title?.toString().orEmpty(),
        artist = metadata.artist?.toString().orEmpty(),
        album = metadata.albumTitle?.toString().orEmpty(),
        albumId = metadata.extras?.getLong("albumId") ?: 0L,
        artistId = metadata.extras?.getLong("artistId") ?: 0L,
        duration = metadata.durationMs ?: 0L,
        uri = cleanUri,
        artwork = metadata.artworkUri?.toString().orEmpty(),
        cloud = cloud,
        artists = decodeSongArtists(metadata.extras?.getString("artists")),
        provider = provider,
    )
}
