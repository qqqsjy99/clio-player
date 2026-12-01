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

    fun publish(trackKey: String, lyricInfo: String?) {
        lastTrackKey = trackKey
        lastPayload = lyricInfo?.takeIf { it.isNotBlank() }
        apply(lastPayload)
    }

    /** Restores the payload only if Media3 or another lyric module overwrote it. */
    fun reapplyIfMissing(trackKey: String) {
        if (trackKey != lastTrackKey || lastPayload == null) return
        apply(lastPayload)
    }

    private fun apply(payload: String?) {
        val session = sessionProvider() ?: return
        if (session !== resolvedSession || platformSession == null) {
            resolvedSession = session
            platformSession = resolvePlatformSession(session)
        }
        val platform = platformSession ?: return
        if (payload != null && payload.length > MAX_PAYLOAD_CHARS) {
            Log.w(TAG, "lyricInfo too large (${payload.length} chars); skipped")
            return
        }
        runCatching {
            if (!platform.isActive) return
            val current = platform.controller.metadata ?: return
            if (current.getString(ColorOsLyrics.LYRIC_INFO_KEY) == payload) return
            val builder = MediaMetadata.Builder(current)
            builder.putString(ColorOsLyrics.LYRIC_INFO_KEY, payload)
            val updated = builder.build()
            platform.setMetadata(updated)
            Log.i(TAG, "published lyricInfo ${payload?.length ?: 0} chars")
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
