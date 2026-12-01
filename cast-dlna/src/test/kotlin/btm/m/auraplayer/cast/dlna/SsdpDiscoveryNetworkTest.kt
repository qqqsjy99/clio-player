package btm.m.auraplayer.cast.dlna

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Optional LAN test against the local mock renderer started by tools/dlna_mock.py. */
class SsdpDiscoveryNetworkTest {
    @Test
    fun discoversMockRendererAndControlsTransport() {
        assumeTrue(System.getenv("DLNA_E2E") == "1")

        val device = SsdpDiscovery(discoveryTimeoutMs = 3_000)
            .discover()
            .firstOrNull { it.friendlyName == "Aura Test Renderer" }
        assertNotNull("mock renderer was not discovered", device)

        val controller = DlnaController(device!!)
        controller.setAvTransportUri("http://127.0.0.1:18080/sample.mp3", "Codex Test")
        controller.play()
        assertEquals("PLAYING", controller.transportInfo().state)
    }
}
