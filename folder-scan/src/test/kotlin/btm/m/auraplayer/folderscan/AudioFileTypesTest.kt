package btm.m.auraplayer.folderscan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFileTypesTest {
    @Test
    fun recognizesAudioMimeAndExtensionFallback() {
        assertTrue(AudioFileTypes.isAudio("audio/flac", "unknown.bin"))
        assertTrue(AudioFileTypes.isAudio("application/octet-stream", "song.DSF"))
        assertFalse(AudioFileTypes.isAudio("application/octet-stream", "cover.jpg"))
    }
}
