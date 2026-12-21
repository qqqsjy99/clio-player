package btm.m.auraplayer.playback

import android.content.Context

enum class StreamQuality(val level: String) { STANDARD("standard"), HIGHER("higher"), HIGH("exhigh"), LOSSLESS("lossless"), HIRES("hires"), SPATIAL("jyeffect"), SURROUND("sky"), DOLBY("dolby"), VIVID("vivid"), MASTER("jymaster") }
enum class LyricTranslationSource { LLM, NETWORK }

/** Kept separate from appearance/library preferences; shared with the playback service. */
class PlaybackPreferences(context: Context) {
    companion object {
        const val CELLULAR_QUALITY_FOLLOW = "follow"
        const val DEFAULT_AUDIO_CACHE_MAX_MB = 2048
        const val KEY_MEDIA_CARD_LIVE_LYRIC = "media_card_live_lyric"
        val AUDIO_CACHE_LIMIT_OPTIONS_MB = listOf(512, 1024, 2048, 4096, 8192)
        // 进程内共享缓存，避免 AuraViewModel 100ms 轮询在主线程高频查询 SharedPreferences。
        @Volatile
        private var cachedSleepDeadline: Long = Long.MIN_VALUE
        @Volatile
        private var cachedSleepBootCount: Int = Int.MIN_VALUE
    }

    private val prefs = context.getSharedPreferences("aura.playback", Context.MODE_PRIVATE)
    private val bootCount = android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
    var quality: StreamQuality
        get() = StreamQuality.entries.firstOrNull { it.level == prefs.getString("quality", "standard") } ?: StreamQuality.STANDARD
        set(value) { prefs.edit().putString("quality", value.level).apply() }
    var neteaseQuality: StreamQuality
        get() {
            val raw = prefs.getString("netease_quality", null) ?: prefs.getString("quality", StreamQuality.STANDARD.level)
            return StreamQuality.entries.firstOrNull { it.level == raw } ?: StreamQuality.STANDARD
        }
        set(value) { prefs.edit().putString("netease_quality", value.level).putString("quality", value.level).apply() }
    var qqQuality: StreamQuality
        get() = StreamQuality.entries.firstOrNull { it.level == prefs.getString("qq_quality", StreamQuality.STANDARD.level) }
            ?: StreamQuality.STANDARD
        set(value) { prefs.edit().putString("qq_quality", value.level).apply() }

    fun defaultQualityFor(isQq: Boolean): StreamQuality = if (isQq) qqQuality else neteaseQuality
    /** Maximum stream quality allowed on metered (cellular) networks; null means follow [quality]. */
    var cellularQuality: StreamQuality?
        get() {
            val raw = prefs.getString("cellular_quality", StreamQuality.STANDARD.level)
            if (raw == CELLULAR_QUALITY_FOLLOW) return null
            return StreamQuality.entries.firstOrNull { it.level == raw } ?: StreamQuality.STANDARD
        }
        set(value) {
            prefs.edit().putString("cellular_quality", value?.level ?: CELLULAR_QUALITY_FOLLOW).apply()
        }
    var wifiOnlyMotionCover: Boolean
        get() = prefs.getBoolean("wifi_only_motion_cover", true)
        set(value) { prefs.edit().putBoolean("wifi_only_motion_cover", value).apply() }
    /**
     * Experimental stock-system fallback for AOD / lockscreen media cards that render only the
     * media title/subtitle: project the current lyric line into the display fields while keeping
     * TITLE/ARTIST (track identity) untouched. Off by default.
     */
    var mediaCardLiveLyric: Boolean
        get() = prefs.getBoolean(KEY_MEDIA_CARD_LIVE_LYRIC, false)
        set(value) { prefs.edit().putBoolean(KEY_MEDIA_CARD_LIVE_LYRIC, value).apply() }
    var audioCacheMaxMb: Int
        get() = prefs.getInt("audio_cache_max_mb", DEFAULT_AUDIO_CACHE_MAX_MB).coerceIn(512, 8192)
        set(value) { prefs.edit().putInt("audio_cache_max_mb", value.coerceIn(512, 8192)).apply() }

    fun effectiveQuality(requested: StreamQuality, metered: Boolean): StreamQuality {
        if (!metered) return requested
        val cap = cellularQuality ?: return requested
        return if (requested.ordinal <= cap.ordinal) requested else cap
    }
    var translation: Boolean
        get() = prefs.getBoolean("translation", true)
        set(value) { prefs.edit().putBoolean("translation", value).apply() }
    var translationSource: LyricTranslationSource
        get() = LyricTranslationSource.entries.firstOrNull { it.name == prefs.getString("translation_source", "LLM") }
            ?: LyricTranslationSource.LLM
        set(value) { prefs.edit().putString("translation_source", value.name).apply() }
    var pronunciation: Boolean
        get() = prefs.getBoolean("pronunciation", true)
        set(value) { prefs.edit().putBoolean("pronunciation", value).apply() }
    var speed: Float
        get() = prefs.getFloat("speed", 1f).coerceIn(.5f, 3f)
        set(value) { prefs.edit().putFloat("speed", value.coerceIn(.5f, 3f)).apply() }
    var sleepDeadline: Long
        get() {
            val cached = cachedSleepDeadline
            if (cached != Long.MIN_VALUE && cachedSleepBootCount == bootCount) return cached
            val resolved = if (prefs.getInt("sleepBootCount", -2) == bootCount) prefs.getLong("sleepDeadline", 0L) else 0L
            cachedSleepBootCount = bootCount
            cachedSleepDeadline = resolved
            return resolved
        }
        set(value) {
            cachedSleepBootCount = bootCount
            cachedSleepDeadline = value
            prefs.edit().putLong("sleepDeadline", value).putInt("sleepBootCount", bootCount).apply()
        }
    var sleepMinutes: Int
        get() = prefs.getInt("sleepMinutes", 0)
        set(value) { prefs.edit().putInt("sleepMinutes", value).apply() }
}


data class StreamInfo(val level: String, val codec: String, val bitrate: Int, val sampleRate: Int, val bits: Int = 0, val isTrial: Boolean = false)
data class CloudQuality(val quality: StreamQuality, val audio: AudioDetails)
data class DownloadSource(
    val url: String,
    val codec: String,
    val quality: StreamQuality,
    val requestHeaders: Map<String, String> = emptyMap(),
)
object PlaybackStreams {
    val records = java.util.concurrent.ConcurrentHashMap<Long, StreamInfo>()
    val qqRecords = java.util.concurrent.ConcurrentHashMap<String, StreamInfo>()
    val providerRecords = java.util.concurrent.ConcurrentHashMap<String, StreamInfo>()

    fun forSong(song: btm.m.auraplayer.data.Song): StreamInfo? =
        if (song.provider == btm.m.auraplayer.data.PROVIDER_QQ) {
            val mid = song.uri.substringAfter("aura://qqmusic/", "").substringBefore('?').trim('/')
            if (mid.isNotEmpty()) qqRecords[mid] else null
        } else if (song.provider.isNotBlank() && song.provider != btm.m.auraplayer.data.PROVIDER_NETEASE) {
            val trackId = song.uri.substringAfter("aura://${song.provider}/", "").substringBefore('?').trim('/')
            if (trackId.isNotEmpty()) providerRecords["${song.provider}:$trackId"] else null
        } else if (song.cloud) {
            records[song.id]
        } else {
            null
        }
}
