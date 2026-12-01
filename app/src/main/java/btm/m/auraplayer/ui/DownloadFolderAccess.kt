package btm.m.auraplayer.ui

import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.download.DownloadFolder

@Composable
internal fun rememberDownloadFolderAccess(model: AuraViewModel): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val action = pending
        pending = null
        if (tree == null || action == null) return@rememberLauncherForActivityResult
        val selected = DownloadFolder.selected(context)
        if (selected != null && selected != tree) {
            Toast.makeText(context, "请授权本地扫描文件夹 ${DownloadFolder.label(selected)}", Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        if (runCatching { DownloadFolder.persist(context, tree) }.isFailure) {
            Toast.makeText(context, "无法保存文件夹写入权限，请重新授权", Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        model.saveSelectedFolder(tree)
        action()
    }
    return { action ->
        val selected = DownloadFolder.selected(context)
        if (selected != null && DownloadFolder.writable(context, selected)) {
            action()
        } else if (pending == null) {
            pending = action
            val initial = selected?.let { DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it)) }
            Toast.makeText(context, selected?.let { "请允许 Clio 保存到 ${DownloadFolder.label(it)}" }
                ?: "请选择用于本地扫描和下载的音乐文件夹", Toast.LENGTH_LONG).show()
            picker.launch(initial)
        }
    }
}
