package btm.m.auraplayer.data

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Installs an optional device-local preconfiguration bundle shipped under assets/preset by
 * private builds. Public builds do not contain the directory, so this is a no-op there.
 *
 * A bundle is only applied to a clean install. Existing preferences always win, which keeps
 * updates from overwriting settings the user has changed on the device.
 */
internal object PresetInstaller {
    private const val TAG = "ClioPreset"
    private const val ASSET_ROOT = "preset"
    private const val MARKER = ".clio-preset-installed"
    private const val CRAFT_DATA_PREFIX = "/data/user/0/btm.m.auraplayer.craft/"
    private const val LEGACY_CRAFT_DATA_PREFIX = "/data/data/btm.m.auraplayer.craft/"

    fun installIfNeeded(context: Context) {
        val app = context.applicationContext
        val dataDir = File(app.applicationInfo.dataDir)
        val marker = File(dataDir, MARKER)
        if (marker.exists()) return
        val assets = app.assets
        val bundlePresent = runCatching { assets.list(ASSET_ROOT) }.getOrNull().orEmpty().isNotEmpty()
        if (!bundlePresent) return

        val prefsDir = File(dataDir, "shared_prefs")
        if (File(prefsDir, "aura.settings.xml").exists()) {
            runCatching { marker.createNewFile() }
            return
        }
        runCatching {
            prefsDir.mkdirs()
            copyPreferences(app, prefsDir, dataDir)
            copyTree(app, "$ASSET_ROOT/files", File(dataDir, "files"))
            marker.createNewFile()
            Log.i(TAG, "Installed the bundled preconfiguration")
        }.onFailure { Log.w(TAG, "Could not install the bundled preconfiguration", it) }
    }

    private fun copyPreferences(context: Context, prefsDir: File, dataDir: File) {
        val assets = context.assets
        val names = assets.list("$ASSET_ROOT/shared_prefs").orEmpty()
        for (name in names) {
            if (!name.endsWith(".xml")) continue
            val text = assets.open("$ASSET_ROOT/shared_prefs/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
                .replace(CRAFT_DATA_PREFIX, "${dataDir.absolutePath}/")
                .replace(LEGACY_CRAFT_DATA_PREFIX, "${dataDir.absolutePath}/")
            File(prefsDir, name).writeText(text, Charsets.UTF_8)
        }
    }

    private fun copyTree(context: Context, assetPath: String, target: File) {
        val assets = context.assets
        val children = assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            assets.open(assetPath).use { input -> target.outputStream().use(input::copyTo) }
            return
        }
        target.mkdirs()
        for (child in children) copyTree(context, "$assetPath/$child", File(target, child))
    }
}
