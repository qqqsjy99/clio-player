package btm.m.auraplayer.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import btm.m.auraplayer.folderscan.SafFolderIndexer
import btm.m.auraplayer.locallibrary.AudioFileRules

internal fun Context.readDownloadedLibrarySong(song: Song, selectedTrees: Set<String>): Song? {
    if (song.treeUri() !in selectedTrees) return null
    val uri = Uri.parse(song.uri)
    val treeId = DocumentsContract.getTreeDocumentId(uri)
    val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    return runCatching {
        contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val size = cursor.getLong(1)
            if (!AudioFileRules.isLargeEnough(size)) return@use null
            val modified = cursor.getLong(2)
            val external = uri.authority == "com.android.externalstorage.documents"
            song.copy(
                id = SafFolderIndexer.stableId(song.uri),
                artwork = LocalAudioArtwork.uriFor(songUri = song.uri, version = modified),
                relativePath = if (external) LibraryFilter.normalize(treeId.substringAfter(':', "")) else "",
                added = song.added.takeIf { it > 0L } ?: modified / 1000L,
                modified = modified,
                volume = if (external) SafFolderIndexer.storageVolume(treeId) else "",
                provider = "",
                fileName = cursor.getString(0).orEmpty(),
                size = size,
            )
        }
    }.getOrNull()
}

internal fun sameLibraryFile(first: Song, second: Song): Boolean = first.uri == second.uri ||
    first.volume.isNotBlank() && first.volume == second.volume && first.relativePath == second.relativePath &&
    first.fileName.isNotBlank() && first.fileName == second.fileName

internal fun Song.treeUri(): String? = runCatching {
    val document = Uri.parse(uri)
    val authority = document.authority ?: return null
    if (!DocumentsContract.isTreeUri(document)) return null
    DocumentsContract.buildTreeDocumentUri(authority, DocumentsContract.getTreeDocumentId(document)).toString()
}.getOrNull()
