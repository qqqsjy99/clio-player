package btm.m.auraplayer.data

import android.content.Context
import android.util.Log
import btm.m.auraplayer.provider.LxSourceScript
import btm.m.auraplayer.provider.LxSourceStore
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Seeds the car edition's embedded LX Music source on first launch.
 *
 * The script itself lives in an external build asset directory supplied through
 * `-PclioCarSourceAssetsDir` and is never committed to the repository. Only the script and its
 * registration metadata are written; no personal preferences or account data are embedded.
 */
internal object CarBuiltinSourceInstaller {
    private const val TAG = "ClioCarSource"
    private const val ASSET_PATH = "car-source/lx-source.js"
    private const val MARKER = ".clio-car-source-installed"

    fun installIfNeeded(context: Context) {
        val app = context.applicationContext
        val dataDir = app.applicationInfo.dataDir
        val marker = java.io.File(dataDir, MARKER)
        if (marker.exists()) return
        val content = runCatching {
            app.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return

        runCatching {
            val store = LxSourceStore(app)
            val id = store.idFor(content)
            val existing = store.load()
            if (existing.none { it.id == id }) {
                val fileName = "lx-$id.js"
                store.saveScript(content, fileName)
                val script = LxSourceScript(
                    id = id,
                    name = parseName(content),
                    version = parseVersion(content),
                    fileName = fileName,
                    sourceIds = parseSourceIds(content),
                    enabled = true,
                    importedAt = System.currentTimeMillis(),
                )
                store.save(existing.filterNot { it.id == id } + script)
            }
            marker.createNewFile()
            Log.i(TAG, "Installed the embedded car audio source")
        }.onFailure { Log.w(TAG, "Could not install the embedded car audio source", it) }
    }

    private fun parseName(content: String): String =
        Regex("""@name\s+(.+)""").find(content)?.groupValues?.getOrNull(1)?.trim()
            ?.substringBefore('[')?.trim()
            .orEmpty().ifBlank { "内置音源" }

    private fun parseVersion(content: String): String =
        Regex("""@version\s+(.+)""").find(content)?.groupValues?.getOrNull(1)?.trim().orEmpty()

    private fun parseSourceIds(content: String): List<String> {
        val mapped = setOf("wy", "tx", "kw", "kg")
        val fromQualityMap = runCatching {
            val json = Regex("""MUSIC_QUALITY\s*=\s*(\{[^\n;]*\})""").find(content)
                ?.groupValues?.getOrNull(1) ?: return@runCatching emptyList()
            val keys = JSONObject(json).keys()
            buildList { while (keys.hasNext()) add(keys.next()) }
        }.getOrDefault(emptyList())
        val ids = fromQualityMap.filter { it in mapped }.ifEmpty {
            mapped.filter { key -> content.contains("\"$key\"") }
        }
        return ids.sorted()
    }
}
