package btm.m.auraplayer.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class StatusBarLyricConfig(
    val enabled: Boolean = false,
    val showTranslation: Boolean = true,
    val onlyWhenPlaying: Boolean = true,
)

internal enum class LyriconConnection { IDLE, CONNECTING, CONNECTED, UNAVAILABLE }

class StatusBarLyricSettings(context: Context) {
    private val prefs = context.getSharedPreferences("aura.status_bar_lyrics", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(decode(prefs.getString("config", null)))
    val state: StateFlow<StatusBarLyricConfig> = mutable.asStateFlow()
    private val mutableConnection = MutableStateFlow(LyriconConnection.IDLE)
    internal val connection = mutableConnection.asStateFlow()

    internal fun updateConnection(connection: LyriconConnection) {
        mutableConnection.value = connection
    }

    fun update(transform: (StatusBarLyricConfig) -> StatusBarLyricConfig) {
        val next = transform(mutable.value)
        mutable.value = next
        prefs.edit().putString("config", encode(next)).apply()
    }
}

private fun encode(config: StatusBarLyricConfig): String = JSONObject()
    .put("enabled", config.enabled)
    .put("showTranslation", config.showTranslation)
    .put("onlyWhenPlaying", config.onlyWhenPlaying)
    .toString()

private fun decode(raw: String?): StatusBarLyricConfig {
    if (raw.isNullOrBlank()) return StatusBarLyricConfig()
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return StatusBarLyricConfig()
    val defaults = StatusBarLyricConfig()
    return StatusBarLyricConfig(
        enabled = json.optBoolean("enabled", defaults.enabled),
        showTranslation = json.optBoolean("showTranslation", defaults.showTranslation),
        onlyWhenPlaying = json.optBoolean("onlyWhenPlaying", defaults.onlyWhenPlaying),
    )
}
