package btm.m.auraplayer.folderscan

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import btm.m.auraplayer.locallibrary.AudioFileRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Read-only SAF folder indexer. It deliberately avoids MANAGE_EXTERNAL_STORAGE:
 * persisted tree grants are the only folders read.
 */
class SafFolderIndexer(
    private val context: Context,
    private val maxFiles: Int = 8_000,
) {
    suspend fun scan(treeUri: Uri, reuse: (IndexedAudio) -> IndexedAudio? = { null }): FolderScanResult = withContext(Dispatchers.IO) {
        val treeId = DocumentsContract.getTreeDocumentId(treeUri)
        val isExternal = treeUri.authority == "com.android.externalstorage.documents" && treeId.contains(':')
        val volume = if (isExternal) {
            storageVolume(treeId)
        } else {
            ""
        }
        val relativePrefix = if (isExternal) normalizePath(treeId.substringAfter(':', "")) else ""
        val queue = ArrayDeque<DocNode>()
        val visited = hashSetOf<String>()
        val audios = mutableListOf<IndexedAudio>()
        var truncated = false
        if (treeId.isNotBlank()) queue.addLast(DocNode(treeId, relativePrefix))
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val parent = queue.removeFirst()
            if (!visited.add(parent.documentId)) continue
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parent.documentId)
            val children = context.contentResolver.query(childrenUri, projection, null, null, null)
                ?: throw java.io.IOException("Unable to list the selected folder")
            children.use { cursor ->
                val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modifiedIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    if (audios.size >= maxFiles) {
                        truncated = true
                        break
                    }
                    val id = if (idIndex >= 0) cursor.getString(idIndex).orEmpty() else ""
                    if (id.isBlank()) continue
                    val name = if (nameIndex >= 0) cursor.getString(nameIndex).orEmpty() else ""
                    val mime = if (mimeIndex >= 0) cursor.getString(mimeIndex).orEmpty() else ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (AudioFileRules.isHiddenDirectory(name)) continue
                        queue.addLast(DocNode(id, if (name.isBlank()) parent.relativePath else "${parent.relativePath}$name/"))
                        continue
                    }
                    val size = if (sizeIndex >= 0) cursor.getLong(sizeIndex) else 0L
                    if (!AudioFileRules.isLargeEnough(size)) continue
                    if (!AudioFileTypes.isAudio(mime, name)) continue
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                    val externalRelativePath = if (id.contains(':')) {
                        id.substringAfter(':').trimStart('/')
                    } else {
                        "${parent.relativePath}$name".trimStart('/')
                    }
                    val modified = if (modifiedIndex >= 0) cursor.getLong(modifiedIndex) else 0L
                    val entry = IndexedAudio(
                        stableId(docUri.toString()), docUri.toString(), name, name.substringBeforeLast('.'),
                        "", "", 0L, 0, 0, parent.relativePath, externalRelativePath, modified, size,
                    )
                    audios += reuse(entry) ?: readMetadata(entry, docUri)
                }
            }
        }
        FolderScanResult(
            volume = volume,
            relativePrefix = relativePrefix,
            audios = audios,
            truncated = truncated,
        )
    }

    private fun readMetadata(entry: IndexedAudio, uri: Uri): IndexedAudio {
        var title = ""
        var artist = ""
        var album = ""
        var duration = 0L
        var track = 0
        var year = 0
        val retriever = MediaMetadataRetriever()
        runCatching {
            retriever.setDataSource(context, uri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim()
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim()
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            track = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                ?.substringBefore('/')?.toIntOrNull() ?: 0
            year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                ?.take(4)?.toIntOrNull() ?: 0
        }
        runCatching { retriever.release() }
        return entry.copy(
            title = title.ifBlank { entry.title },
            artist = artist,
            album = album,
            durationMs = duration,
            track = track,
            year = year,
        )
    }

    private data class DocNode(val documentId: String, val relativePath: String)

    companion object {
        fun storageVolume(treeId: String): String =
            treeId.substringBefore(':').let { if (it == "primary") "external_primary" else it.lowercase() }

        fun normalizePath(path: String): String =
            path.replace('\\', '/').trim('/').let { if (it.isEmpty()) "" else "$it/" }

        fun stableId(value: String): Long {
            var hash = 1125899906842597L
            for (char in value) hash = 31L * hash + char.code
            return hash and Long.MAX_VALUE
        }
    }
}
