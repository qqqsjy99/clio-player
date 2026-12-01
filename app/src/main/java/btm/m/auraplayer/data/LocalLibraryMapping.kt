package btm.m.auraplayer.data

import btm.m.auraplayer.locallibrary.LocalTrack
import btm.m.auraplayer.locallibrary.MediaOrigin

internal fun Song.toLocalTrack(): LocalTrack {
    val folder = relativePath.replace('\\', '/').trim('/')
    return LocalTrack(
        key = key,
        title = title.ifBlank { fileName.substringBeforeLast('.').ifBlank { fileName } },
        artist = artist,
        album = album,
        albumArtist = albumArtist,
        trackNumber = track,
        year = year,
        durationMs = duration,
        sizeBytes = size,
        addedAt = added,
        modifiedAt = modified,
        fileName = fileName,
        folderPath = folder,
        playCount = playCount,
        origin = MediaOrigin.MEDIA_STORE,
    )
}
