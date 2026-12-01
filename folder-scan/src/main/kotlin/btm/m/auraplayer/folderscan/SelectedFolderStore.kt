package btm.m.auraplayer.folderscan

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

class SelectedFolderStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("aura.selected-folders", Context.MODE_PRIVATE)

    fun list(): List<SavedFolder> {
        val raw = prefs.getString(KEY_FOLDERS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (index in 0 until arr.length()) {
                    val item = arr.optJSONObject(index) ?: continue
                    val uri = item.optString("uri").takeIf(String::isNotBlank) ?: continue
                    add(
                        SavedFolder(
                            id = uri,
                            uri = uri,
                            displayName = item.optString("displayName", uri),
                            addedAt = item.optLong("addedAt"),
                            lastScanAt = item.optLong("lastScanAt"),
                            lastCount = item.optInt("lastCount"),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun add(uri: Uri, displayName: String = ""): List<SavedFolder> {
        val value = uri.toString()
        val current = list()
        if (current.any { it.id == value }) return current
        val label = displayName.ifBlank {
            runCatching { Uri.decode(value.substringAfterLast('/')) }.getOrDefault(value).ifBlank { value }
        }
        val next = current + SavedFolder(
            id = value,
            uri = value,
            displayName = label,
            addedAt = System.currentTimeMillis(),
        )
        save(next)
        return next
    }

    fun remove(id: String): List<SavedFolder> {
        val next = list().filterNot { it.id == id }
        save(next)
        return next
    }

    fun markScanned(id: String, count: Int): List<SavedFolder> {
        val now = System.currentTimeMillis()
        val next = list().map {
            if (it.id == id) it.copy(lastScanAt = now, lastCount = count.coerceAtLeast(0)) else it
        }
        save(next)
        return next
    }

    private fun save(folders: List<SavedFolder>) {
        val arr = JSONArray()
        folders.forEach { folder ->
            arr.put(
                JSONObject()
                    .put("uri", folder.uri)
                    .put("displayName", folder.displayName)
                    .put("addedAt", folder.addedAt)
                    .put("lastScanAt", folder.lastScanAt)
                    .put("lastCount", folder.lastCount),
            )
        }
        prefs.edit().putString(KEY_FOLDERS, arr.toString()).apply()
    }

    private companion object {
        const val KEY_FOLDERS = "folders"
    }
}
