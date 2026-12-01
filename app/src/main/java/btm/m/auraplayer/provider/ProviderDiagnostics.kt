package btm.m.auraplayer.provider

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small on-device ring log for source resolution and download preparation.
 *
 * Release builds on some ROMs suppress app logcat output, which made an LX
 * failure look like a silent "not found". Keeping the last 256 KiB on disk lets
 * the settings screen (and adb run-as) explain what actually failed.
 */
object ProviderDiagnostics {
    private const val MAX_BYTES = 256L * 1024L
    private const val MAX_LINES = 400
    private val lock = Any()
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun file(context: Context): File =
        File(context.applicationContext.filesDir, "diagnostics/provider.log")

    fun log(context: Context, tag: String, message: String) {
        runCatching {
            synchronized(lock) {
                val target = file(context)
                target.parentFile?.mkdirs()
                if (target.length() > MAX_BYTES) {
                    val lines = target.readLines().takeLast(MAX_LINES)
                    target.writeText(lines.joinToString("\n", postfix = "\n"))
                }
                target.appendText("${stamp.format(Date())} [$tag] ${message.replace('\n', ' ')}\n")
            }
        }
    }

    fun read(context: Context): String =
        runCatching { file(context).takeIf(File::isFile)?.readText().orEmpty() }.getOrDefault("")

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
