package btm.m.auraplayer.playback

import android.media.MediaMetadata
import android.media.session.MediaSession as PlatformMediaSession
import android.util.Log
import androidx.media3.session.MediaSession

/**
 * Publishes ColorOS `lyricInfo` through the platform MediaSession metadata.
 *
 * Media3 owns the platform session that SystemUI reads. Replacing the current
 * MediaItem to update its metadata makes the player rebuild the active playlist
 * entry, which shows up as the mini player jumping between tracks. Writing the
 * metadata on the existing platform session keeps the player and queue intact.
 */
internal class SystemLyricPublisher(private val sessionProvider: () -> MediaSession?) {
    private companion object {
        const val TAG = "ClioSystemLyric"
        const val MAX_PAYLOAD_CHARS = 200_000
    }

    private var resolvedSession: MediaSession? = null
    private var platformSession: PlatformMediaSession? = null
    private var lastTrackKey: String? = null
    private var lastPayload: String? = null
    private var lastBaseTitle: String? = null
    private var lastBaseArtist: String? = null
    private var lastLiveLine: String? = null
    private var lastLiveSubtitle: String? = null

    fun publish(trackKey: String, lyricInfo: String?) {
        if (trackKey != lastTrackKey) {
            lastTrackKey = trackKey
            lastLiveLine = null
            lastLiveSubtitle = null
            // A new track owns new identity fields; never re-apply the previous track's
            // title/artist when the live-line bridge is off.
            lastBaseTitle = null
            lastBaseArtist = null
        }
        lastPayload = lyricInfo?.takeIf { it.isNotBlank() }
        apply()
    }

    /**
     * 向系统媒体通道（锁屏 / 息屏 AOD / 媒体空间 / 蓝牙）同步当前实时歌词行。
     *
     * 只改展示字段（DISPLAY_TITLE / DISPLAY_SUBTITLE），TITLE / ARTIST 仍是稳定的歌曲身份，
     * 这样只渲染歌名+歌手的息屏媒体卡也能把当前歌词行当成标题显示；避免 SystemUI 把
     * 「标题变了」误判成换曲。仅更新平台 MediaSession 的展示元数据，绝不改写 Media3
     * 内部 MediaItem，不影响队列、迷你栏与小组件。
     */
    fun publishLiveLine(
        trackKey: String,
        songTitle: String,
        songArtist: String,
        lyricLine: String?,
        secondaryLine: String? = null,
    ) {
        val cleaned = lyricLine?.trim()?.takeIf { it.isNotEmpty() }
        val cleanedSecondary = secondaryLine?.trim()?.takeIf { it.isNotEmpty() }
        val sameTrack = trackKey == lastTrackKey
        if (sameTrack && lastLiveLine == cleaned && lastLiveSubtitle == cleanedSecondary &&
            lastBaseTitle == songTitle && lastBaseArtist == songArtist
        ) {
            return
        }
        if (!sameTrack) {
            lastTrackKey = trackKey
            lastPayload = null
        }
        lastBaseTitle = songTitle
        lastBaseArtist = songArtist
        lastLiveLine = cleaned
        lastLiveSubtitle = if (cleaned != null) cleanedSecondary else null
        apply()
    }

    /** Restores the payload and active live lyric if Media3 or another lyric module overwrote metadata. */
    fun reapplyIfMissing(trackKey: String) {
        if (trackKey != lastTrackKey) return
        if (lastPayload == null && lastLiveLine == null) return
        apply()
    }

    private fun apply() {
        val session = sessionProvider() ?: return
        if (session !== resolvedSession || platformSession == null) {
            resolvedSession = session
            platformSession = resolvePlatformSession(session)
        }
        val platform = platformSession ?: run {
            if (lastPayload != null || lastLiveLine != null) {
                Log.w(TAG, "platform session unavailable; media channel lyrics not published")
            }
            return
        }
        val payload = lastPayload?.takeIf { it.length <= MAX_PAYLOAD_CHARS }
        if (lastPayload != null && payload == null) {
            Log.w(TAG, "lyricInfo too large (${lastPayload?.length} chars); skipped")
        }
        runCatching {
            if (!platform.isActive) return
            val current = platform.controller.metadata ?: return
            val baseTitle = lastBaseTitle?.takeIf { it.isNotBlank() }
                ?: current.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
            val baseArtist = lastBaseArtist ?: current.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()

            val displayTitle = lastLiveLine ?: baseTitle
            val displaySubtitle = if (lastLiveLine != null) {
                lastLiveSubtitle?.takeIf { it.isNotBlank() }
                    ?: listOf(baseTitle, baseArtist).filter { it.isNotBlank() }.joinToString(" · ")
            } else {
                baseArtist
            }

            val sameLyricInfo = current.getString(ColorOsLyrics.LYRIC_INFO_KEY) == payload
            val sameTitle = current.getString(MediaMetadata.METADATA_KEY_TITLE) == baseTitle &&
                current.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) == displayTitle
            val sameArtist = current.getString(MediaMetadata.METADATA_KEY_ARTIST) == baseArtist &&
                current.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) == displaySubtitle
            if (sameLyricInfo && sameTitle && sameArtist) return

            val builder = MediaMetadata.Builder(current)
            builder.putString(ColorOsLyrics.LYRIC_INFO_KEY, payload)
            // TITLE / ARTIST stay on the real track so SystemUI identity, media history and
            // Bluetooth metadata keep matching; only the display fields carry the live line.
            if (baseTitle.isNotBlank()) {
                builder.putString(MediaMetadata.METADATA_KEY_TITLE, baseTitle)
            }
            if (baseArtist.isNotBlank()) {
                builder.putString(MediaMetadata.METADATA_KEY_ARTIST, baseArtist)
            }
            if (displayTitle.isNotBlank()) {
                builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, displayTitle)
            }
            // ColorOS AOD/lock media cards consume TITLE for the song line; project the
            // live lyric there while a line is active and restore the song on pause/stop.
            if (lastLiveLine != null && displayTitle.isNotBlank()) {
                builder.putString(MediaMetadata.METADATA_KEY_TITLE, displayTitle)
            }
            if (displaySubtitle.isNotBlank()) {
                builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, displaySubtitle)
            }
            platform.setMetadata(builder.build())
            Log.d(TAG, "published lyricInfo ${payload?.length ?: 0} chars")
        }.onFailure {
            Log.w(TAG, "Unable to publish system lyric metadata", it)
        }
    }

    /**
     * Media3 1.9 keeps the legacy MediaSessionCompat on its private legacy stub.
     * There is no public API for writing a single MediaSession metadata field, so
     * this is intentionally defensive and silently degrades if the field moves.
     */
    private fun resolvePlatformSession(session: MediaSession): PlatformMediaSession? = runCatching {
        val implField = MediaSession::class.java.getDeclaredField("impl").apply { isAccessible = true }
        val impl = implField.get(session)
        val stubField = impl.javaClass.getDeclaredField("sessionLegacyStub").apply { isAccessible = true }
        val stub = stubField.get(impl)
        val compatSession = stub.javaClass.getMethod("getSessionCompat").invoke(stub) ?: return null
        compatSession.javaClass.getMethod("getMediaSession").invoke(compatSession) as? PlatformMediaSession
    }.onFailure {
        Log.w(TAG, "Unable to access Android platform media session", it)
    }.getOrNull()
}
