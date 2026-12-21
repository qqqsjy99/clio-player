package btm.m.auraplayer.playback

import android.content.Context
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import btm.m.auraplayer.R

/**
 * Projects the current lyric line into the media notification title.
 *
 * ColorOS lock screen / AOD media cards and AOSP's media card render the
 * notification content title, not MediaSession DISPLAY_TITLE or lyricInfo.
 * Media3 rebuilds the notification through this provider whenever
 * PlaybackService calls triggerNotificationUpdate(), so the session's
 * TITLE / ARTIST stay untouched as the track identity.
 */
@UnstableApi
internal class LyricMediaNotificationProvider(context: Context) :
    DefaultMediaNotificationProvider(context) {

    init {
        setSmallIcon(R.drawable.ic_clio)
    }

    @Volatile
    private var liveLine: String? = null

    @Volatile
    private var identity: String = ""

    @Volatile
    private var paused: Boolean = false

    fun hasLiveLine(): Boolean = liveLine != null

    /** Returns true when the notification content changed and needs a rebuild. */
    fun setLiveLine(line: String?, songTitle: String, songArtist: String): Boolean {
        val newIdentity = identityOf(songTitle, songArtist)
        if (line == liveLine && newIdentity == identity && !paused) return false
        liveLine = line
        identity = newIdentity
        paused = false
        return true
    }

    /** Keeps the last projected line visible and marks the notification as paused. */
    fun setPaused(paused: Boolean, songTitle: String, songArtist: String): Boolean {
        val newIdentity = identityOf(songTitle, songArtist)
        if (this.paused == paused && newIdentity == identity) return false
        this.paused = paused
        identity = newIdentity
        return true
    }

    private fun identityOf(songTitle: String, songArtist: String): String =
        listOf(songTitle, songArtist).filter { it.isNotBlank() }.joinToString(" · ")

    override fun getNotificationContentTitle(metadata: MediaMetadata): CharSequence? {
        return liveLine ?: super.getNotificationContentTitle(metadata)
    }

    override fun getNotificationContentText(metadata: MediaMetadata): CharSequence? {
        val base = identity.ifBlank {
            super.getNotificationContentText(metadata)?.toString().orEmpty()
        }
        return when {
            paused && base.isNotBlank() -> "已暂停 · $base"
            paused -> "已暂停"
            base.isNotBlank() -> base
            else -> super.getNotificationContentText(metadata)
        }
    }
}
