package btm.m.auraplayer.provider.http

import btm.m.auraplayer.provider.core.ProviderSearchRequest
import btm.m.auraplayer.provider.core.ProviderQuality
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class HttpProvidersTest {
    @Test
    fun kuwoParsesLegacySearchAndResolvesPublicUrl() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{'abslist':[{'MUSICRID':'MUSIC_474678847','NAME':'花海&nbsp;(Live)',
                    'ARTIST':'周杰伦\\u0026张惠妹','ALBUM':'魔杰座','DURATION':'210',
                    'payInfo':{'feeType':{'song':'0'}},'web_albumpic_short':'https://img.example/cover.jpg'}]}""".trimIndent(),
            ),
        )
        server.enqueue(MockResponse().setBody("https://cdn.example/song.mp3"))
        server.start()
        try {
            val callerThread = Thread.currentThread()
            val requestThread = AtomicReference<Thread>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                requestThread.set(Thread.currentThread())
                chain.proceed(chain.request())
            }.build()
            val provider = KuwoProvider(client, searchUrl = server.url("/search").toString(), streamUrl = server.url("/stream").toString())
            val tracks = provider.search(ProviderSearchRequest("花海", 5))

            assertNotSame(callerThread, requestThread.get())
            assertEquals(1, tracks.size)
            assertEquals("花海 (Live)", tracks.single().title)
            assertEquals(listOf("周杰伦", "张惠妹"), tracks.single().artists)
            assertEquals(210_000L, tracks.single().durationMs)
            assertEquals("https://img.example/cover.jpg", tracks.single().artworkUrl)
            assertEquals("https://cdn.example/song.mp3", provider.stream(tracks.single(), quality = ProviderQuality("exhigh"))?.url)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun kugouParsesSearchAndSkipsMissingPaidUrl() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"status":1,"data":{"info":[{"hash":"ABC","songname":"夜曲","singername":"周杰伦","album_name":"十一月的萧邦","duration":226,"album_id":"1","album_audio_id":"2"}]}}""",
            ),
        )
        server.enqueue(MockResponse().setBody("""{"errcode":0,"error":"需要付费","url":""}"""))
        server.start()
        try {
            val provider = KugouProvider(searchUrl = server.url("/search").toString(), streamUrl = server.url("/stream").toString())
            val tracks = provider.search(ProviderSearchRequest("夜曲", 5))

            assertEquals("夜曲", tracks.single().title)
            assertTrue(provider.stream(tracks.single(), ProviderQuality()) == null)
        } finally {
            server.shutdown()
        }
    }
}
