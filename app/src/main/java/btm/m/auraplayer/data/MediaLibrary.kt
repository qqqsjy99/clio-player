package btm.m.auraplayer.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import btm.m.auraplayer.folderscan.SafFolderIndexer
import btm.m.auraplayer.locallibrary.AudioFileRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class PartialScanResult(
    val volume: String,
    val relativePrefix: String,
    val folderSongs: List<Song>,
)

class MediaLibrary(private val context: Context) {
    /**
     * 多目录扫描期间共享的不可变上下文，避免对每个目录重复构建 previousByUri 索引与文件名规则编译。
     */
    internal class ScanContext(
        val settings: Appearance,
        val previousByUri: Map<String, Song>,
        val blockedUris: Set<String> = emptySet(),
        val pendingDownloads: Set<String> = emptySet(),
        val filenameMatcher: FilenameBlockMatcher = settings.filenameBlockRules.compile(),
    )

    suspend fun scanTree(
        treeUri: Uri,
        settings: Appearance,
        blockedUris: Set<String> = emptySet(),
        previous: List<Song> = emptyList(),
        pendingDownloads: Set<String> = emptySet(),
    ): PartialScanResult = scanTree(
        treeUri = treeUri,
        scanContext = ScanContext(
            settings = settings,
            previousByUri = previous.associateBy { it.uri },
            blockedUris = blockedUris,
            pendingDownloads = pendingDownloads,
        ),
    )

    internal suspend fun scanTree(
        treeUri: Uri,
        scanContext: ScanContext,
    ): PartialScanResult = withContext(Dispatchers.IO) {
        val started = android.os.SystemClock.elapsedRealtime()
        val settings = scanContext.settings
        val blockedUris = scanContext.blockedUris
        val pendingDownloads = scanContext.pendingDownloads
        val treeId = DocumentsContract.getTreeDocumentId(treeUri)
        val external = treeUri.authority == "com.android.externalstorage.documents" && treeId.contains(':')
        val volume = if (external) SafFolderIndexer.storageVolume(treeId) else ""
        val relativePrefix = if (external) LibraryFilter.normalize(treeId.substringAfter(':')) else ""
        val filenameMatcher = scanContext.filenameMatcher
        val previousByUri = scanContext.previousByUri
        val mediaStoreByPath = if (external) {
            try {
                queryMediaStore(volume, relativePrefix).associateBy { it.relativePath + it.fileName }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyMap()
            }
        } else {
            emptyMap()
        }
        val reused = mutableMapOf<String, Song>()
        val indexed = SafFolderIndexer(context, maxFiles = Int.MAX_VALUE).scan(treeUri) { entry ->
            val mediaStore = mediaStoreByPath[entry.relativePath + entry.displayName]
            if (entry.uri in pendingDownloads || entry.uri in blockedUris || mediaStore?.uri in blockedUris ||
                filenameMatcher.blocks(entry.displayName)
            ) return@scan entry
            val cached = previousByUri[entry.uri]?.takeIf {
                it.size == entry.size && entry.modified > 0L && it.modified == entry.modified
            } ?: mediaStore?.takeIf {
                it.size == entry.size && entry.modified > 0L && it.modified == entry.modified / 1000L
            }
            if (cached == null) null else entry.copy(durationMs = cached.duration).also { reused[entry.uri] = cached }
        }
        val nowSec = System.currentTimeMillis() / 1000L
        val songs = indexed.audios.mapNotNull { doc ->
            currentCoroutineContext().ensureActive()
            val mediaStoreSong = mediaStoreByPath[doc.relativePath + doc.displayName]
            if (doc.uri in pendingDownloads || doc.uri in blockedUris ||
                mediaStoreSong?.uri in blockedUris ||
                filenameMatcher.blocks(doc.displayName)
            ) return@mapNotNull null
            if (!acceptsFolderSong(doc.relativePath, doc.durationMs, volume, settings)) return@mapNotNull null
            val added = mediaStoreSong?.added?.takeIf { it > 0L }
                ?: previousByUri[doc.uri]?.added?.takeIf { it > 0L }
                ?: nowSec
            val cached = reused[doc.uri]
            if (cached != null) return@mapNotNull if (cached.added == added) cached else cached.copy(added = added)
            Song(
                id = doc.stableId,
                title = doc.title,
                artist = doc.artist,
                album = doc.album,
                duration = doc.durationMs,
                uri = doc.uri,
                artwork = LocalAudioArtwork.uriFor(songUri = doc.uri, version = doc.modified),
                relativePath = doc.relativePath,
                added = added,
                track = doc.track,
                volume = volume,
                year = doc.year,
                modified = doc.modified,
                fileName = doc.displayName,
                size = doc.size,
            )
        }
        android.util.Log.d("ClioMediaLibrary", "Folder refresh ${android.os.SystemClock.elapsedRealtime() - started} ms, ${songs.size} songs, ${reused.size} reused")
        PartialScanResult(volume, relativePrefix, songs)
    }

    private suspend fun queryMediaStore(targetVolume: String, relativePrefix: String): List<Song> {
        val columns = arrayOf(
            Audio._ID, Audio.TITLE, Audio.ARTIST, Audio.ALBUM, Audio.ALBUM_ID, Audio.ARTIST_ID,
            Audio.DURATION, Audio.RELATIVE_PATH, Audio.DATE_ADDED, Audio.TRACK, Audio.VOLUME_NAME,
            Audio.YEAR, Audio.DATE_MODIFIED, Audio.COMPOSER, Audio.ALBUM_ARTIST, Audio.DISPLAY_NAME,
            Audio.SIZE,
        )
        val songs = mutableListOf<Song>()
        val collection = Audio.getContentUri(targetVolume)
        val pathPattern = relativePrefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        context.contentResolver.query(
            collection,
            columns,
            "${Audio.IS_PENDING} = 0 AND ${Audio.IS_TRASHED} = 0 AND ${Audio.RELATIVE_PATH} LIKE ? ESCAPE '\\'",
            arrayOf(pathPattern),
            null,
        )?.use { cursor ->
            val ix = columns.map(cursor::getColumnIndexOrThrow)
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val volume = cursor.getString(ix[10]) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                val path = cursor.getString(ix[7]).orEmpty()
                val normalizedPath = LibraryFilter.normalize(path)
                if (AudioFileRules.hasHiddenSegment(normalizedPath)) continue
                if (!normalizedPath.startsWith(relativePrefix, ignoreCase = true)) {
                    continue
                }
                val duration = cursor.getLong(ix[6])
                val displayName = cursor.getString(ix[15]).orEmpty()
                val size = cursor.getLong(ix[16])
                if (!AudioFileRules.isLargeEnough(size)) continue
                val id = cursor.getLong(ix[0])
                val albumId = cursor.getLong(ix[4])
                val modified = cursor.getLong(ix[12])
                val songCollection = Audio.getContentUri(volume)
                val songUri = ContentUris.withAppendedId(songCollection, id).toString()
                val albumArtUri = ContentUris.withAppendedId(Uri.parse("content://media/$volume/audio/albumart"), albumId).toString()
                songs += Song(
                    id = id,
                    title = cursor.getString(ix[1]).orEmpty(),
                    artist = cursor.getString(ix[2]).orEmpty(),
                    album = cursor.getString(ix[3]).orEmpty(),
                    albumId = albumId,
                    artistId = cursor.getLong(ix[5]),
                    duration = duration,
                    uri = songUri,
                    artwork = LocalAudioArtwork.uriFor(songUri = songUri, albumArtUri = albumArtUri, version = modified),
                    relativePath = normalizedPath,
                    added = cursor.getLong(ix[8]),
                    track = cursor.getInt(ix[9]),
                    volume = volume,
                    year = cursor.getInt(ix[11]),
                    modified = modified,
                    composer = cursor.getString(ix[13]).orEmpty(),
                    albumArtist = cursor.getString(ix[14]).orEmpty(),
                    fileName = displayName,
                    size = size,
                )
            }
        }
        return songs
    }

}

internal fun acceptsFolderSong(path: String, duration: Long, volume: String, settings: Appearance): Boolean =
    if (volume.isBlank()) LibraryFilter.acceptsDuration(duration, settings.durationFilter, settings.minimumSeconds)
    else LibraryFilter.accepts(path, duration, settings.whitelist, settings.blacklist, settings.durationFilter, settings.minimumSeconds, volume)
