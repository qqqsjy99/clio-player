package btm.m.auraplayer.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import btm.m.auraplayer.folderscan.SelectedFolderStore
import java.io.IOException

internal object DownloadFolder {
    fun selected(context: Context): Uri? = SelectedFolderStore(context).list().firstOrNull()?.let { Uri.parse(it.uri) }

    fun writable(context: Context, tree: Uri): Boolean = context.contentResolver.persistedUriPermissions.any {
        it.uri == tree && it.isReadPermission && it.isWritePermission
    }

    fun persist(context: Context, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    fun label(tree: Uri): String = DocumentsContract.getTreeDocumentId(tree).substringAfter(':').trim('/')
        .ifBlank { DocumentsContract.getTreeDocumentId(tree) }

    fun create(context: Context, tree: Uri, mime: String, name: String): Uri {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return DocumentsContract.createDocument(context.contentResolver, root, mime, name)
            ?: throw IOException("DOWNLOAD_FILE_CREATE_FAILED")
    }

    fun displayName(context: Context, document: Uri): String {
        val column = DocumentsContract.Document.COLUMN_DISPLAY_NAME
        return context.contentResolver.query(document, arrayOf(column), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: throw IOException("DOWNLOAD_FILE_NAME_UNAVAILABLE")
    }
}
