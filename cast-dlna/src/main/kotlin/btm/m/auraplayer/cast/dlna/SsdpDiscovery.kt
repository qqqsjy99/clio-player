package btm.m.auraplayer.cast.dlna

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import javax.xml.parsers.DocumentBuilderFactory

class SsdpDiscovery(
    private val discoveryTimeoutMs: Int = 3_500,
    private val searchTarget: String = "urn:schemas-upnp-org:device:MediaRenderer:1",
) {
    fun discover(): List<DlnaDevice> {
        val deadline = System.currentTimeMillis() + discoveryTimeoutMs
        val locations = linkedSetOf<String>()
        val group = InetAddress.getByName("239.255.255.250")
        DatagramSocket().use { socket ->
            socket.soTimeout = 450
            socket.broadcast = true
            val message = buildString {
                append("M-SEARCH * HTTP/1.1\r\n")
                append("HOST: 239.255.255.250:1900\r\n")
                append("MAN: \"ssdp:discover\"\r\n")
                append("MX: 2\r\n")
                append("ST: $searchTarget\r\n")
                append("\r\n")
            }.toByteArray(Charsets.UTF_8)
            socket.send(DatagramPacket(message, message.size, InetSocketAddress(group, 1900)))
            val buffer = ByteArray(8_192)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val response = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    parseHeaders(response)["location"]?.takeIf(String::isNotBlank)?.let(locations::add)
                } catch (_: SocketTimeoutException) {
                    // Keep listening until the discovery deadline.
                } catch (_: Exception) {
                    // A malformed response must not abort discovery of other devices.
                }
            }
        }
        return locations.mapNotNull(::describe).distinctBy(DlnaDevice::id)
    }

    private fun describe(location: String): DlnaDevice? {
        val xml = runCatching {
            val connection = URL(location).openConnection().apply {
                connectTimeout = 2_500
                readTimeout = 3_000
                setRequestProperty("User-Agent", USER_AGENT)
            }
            (connection.getInputStream() ?: return null).buffered().use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull() ?: return null
        return parseDeviceDescription(xml, location)
    }

    companion object {
        private const val USER_AGENT = "AuraPlayer-DLNA/1.0 UPnP/1.1"

        internal fun parseHeaders(raw: String): Map<String, String> = raw.lineSequence()
            .drop(1)
            .mapNotNull { line ->
                val separator = line.indexOf(':')
                if (separator <= 0) null
                else line.substring(0, separator).trim().lowercase() to line.substring(separator + 1).trim()
            }
            .toMap()

        internal fun parseDeviceDescription(xml: String, location: String): DlnaDevice? {
            val document = runCatching {
                DocumentBuilderFactory.newInstance().apply {
                    isNamespaceAware = true
                    setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                    setFeature("http://xml.org/sax/features/external-general-entities", false)
                    setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                }.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
            }.getOrNull() ?: return null
            val device = document.getElementsByTagName("device").item(0) as? Element ?: return null
            val udn = childText(device, "UDN").ifBlank { location }
            val friendlyName = childText(device, "friendlyName").ifBlank { "DLNA 设备" }
            val modelName = childText(device, "modelName")
            val manufacturer = childText(device, "manufacturer")
            val services = device.getElementsByTagName("service")
            var avTransport = ""
            var renderingControl = ""
            for (index in 0 until services.length) {
                val service = services.item(index) as? Element ?: continue
                val type = childText(service, "serviceType")
                val control = childText(service, "controlURL")
                if (control.isBlank()) continue
                val absolute = runCatching { URI(location).resolve(control).toString() }.getOrDefault(control)
                if (type.contains(":service:AVTransport:")) avTransport = absolute
                if (type.contains(":service:RenderingControl:")) renderingControl = absolute
            }
            if (avTransport.isBlank()) return null
            return DlnaDevice(
                id = udn,
                friendlyName = friendlyName,
                modelName = modelName,
                manufacturer = manufacturer,
                location = location,
                avTransportControlUrl = avTransport,
                renderingControlUrl = renderingControl,
            )
        }

        private fun childText(parent: Element, tag: String): String {
            val nodes = parent.getElementsByTagName(tag)
            for (index in 0 until nodes.length) {
                val node = nodes.item(index)
                if (node.parentNode === parent || node.parentNode?.nodeType == Node.ELEMENT_NODE) {
                    return node.textContent?.trim().orEmpty()
                }
            }
            return ""
        }
    }
}
