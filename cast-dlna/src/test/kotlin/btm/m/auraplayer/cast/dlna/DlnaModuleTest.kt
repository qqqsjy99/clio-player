package btm.m.auraplayer.cast.dlna

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class DlnaModuleTest {
    private val description = """
        <?xml version="1.0"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>Living Room Speaker</friendlyName>
            <manufacturer>Aura Test</manufacturer>
            <modelName>Render 1</modelName>
            <UDN>uuid:render-1</UDN>
            <serviceList>
              <service>
                <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                <controlURL>/upnp/control/avt</controlURL>
              </service>
            </serviceList>
          </device>
        </root>
    """.trimIndent()

    @Test
    fun parsesRendererDescriptionAndResolvesRelativeControlUrl() {
        val device = SsdpDiscovery.parseDeviceDescription(description, "http://192.168.1.8:49152/description.xml")
        assertNotNull(device)
        assertEquals("Living Room Speaker", device?.friendlyName)
        assertEquals("http://192.168.1.8:49152/upnp/control/avt", device?.avTransportControlUrl)
    }

    @Test
    fun relayServesWholeFileAndByteRange() {
        LocalMediaRelay(advertisedAddress = "127.0.0.1").use { relay ->
            val media = relay.serve(LocalMediaRelay.byteArrayResource("abcdefgh".toByteArray(), displayName = "song.mp3"))
            val whole = (URL(media.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 2_000
                readTimeout = 2_000
            }
            assertEquals(200, whole.responseCode)
            assertEquals("abcdefgh", whole.inputStream.buffered().readBytes().toString(Charsets.UTF_8))
            whole.disconnect()

            val range = (URL(media.url).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Range", "bytes=2-4")
                connectTimeout = 2_000
                readTimeout = 2_000
            }
            assertEquals(206, range.responseCode)
            assertEquals("cde", range.inputStream.buffered().readBytes().toString(Charsets.UTF_8))
            assertEquals("bytes 2-4/8", range.getHeaderField("Content-Range"))
            range.disconnect()
        }
    }
}
