package btm.m.auraplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderSongKeyTest {
    @Test
    fun cloudKeysIncludeEveryNonDefaultProvider() {
        val netease = Song(1, "A", "", "", uri = "aura://netease/1", cloud = true)
        val qq = Song(1, "A", "", "", uri = "aura://qqmusic/mid", cloud = true, provider = PROVIDER_QQ)
        val kuwo = Song(1, "A", "", "", uri = "aura://kuwo/1", cloud = true, provider = PROVIDER_KUWO)
        val kugou = Song(1, "A", "", "", uri = "aura://kugou/hash", cloud = true, provider = PROVIDER_KUGOU)

        assertEquals("cloud:1", netease.key)
        assertEquals("cloud:qq:1", qq.key)
        assertEquals("cloud:kuwo:1", kuwo.key)
        assertEquals("cloud:kugou:1", kugou.key)
        assertNotEquals(kuwo.key, netease.key)
        assertTrue(netease.netease)
        assertTrue(!kuwo.netease)
        assertTrue(kuwo.isAdditionalProvider)
    }
}
