#!/usr/bin/env python3
"""Minimal DLNA renderer used by SsdpDiscoveryNetworkTest.

Usage: python3 tools/dlna_mock.py <lan-ip>
Then: DLNA_E2E=1 ./gradlew :cast-dlna:test --tests '*SsdpDiscoveryNetworkTest'
"""

import http.server
import socket
import sys
import threading

LAN_IP = sys.argv[1] if len(sys.argv) > 1 else "127.0.0.1"
HTTP_PORT = 18080

DEVICE_XML = f"""<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
 <specVersion><major>1</major><minor>0</minor></specVersion>
 <device>
  <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
  <friendlyName>Aura Test Renderer</friendlyName>
  <manufacturer>Codex Local Test</manufacturer>
  <modelName>MockRenderer</modelName>
  <UDN>uuid:aura-codex-test-1</UDN>
  <serviceList>
   <service>
    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
    <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
    <controlURL>/avt</controlURL><eventSubURL>/avt/evt</eventSubURL><SCPDURL>/avt.xml</SCPDURL>
   </service>
   <service>
    <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
    <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
    <controlURL>/rc</controlURL><eventSubURL>/rc/evt</eventSubURL><SCPDURL>/rc.xml</SCPDURL>
   </service>
  </serviceList>
 </device>
</root>"""


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def do_GET(self):
        if self.path == "/device.xml":
            body = DEVICE_XML.encode()
            self.send_response(200)
            self.send_header("Content-Type", 'text/xml; charset="utf-8"')
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        self.send_response(404)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        self.rfile.read(length)
        soap_action = self.headers.get("SOAPACTION", "").strip('"')
        action = soap_action.split("#")[-1] or "Unknown"
        service = soap_action.split("#")[0] or "urn:schemas-upnp-org:service:AVTransport:1"
        print(f"SOAP {action}", flush=True)
        inner = (
            "<CurrentTransportState>PLAYING</CurrentTransportState>"
            "<CurrentTransportStatus>OK</CurrentTransportStatus>"
            if action == "GetTransportInfo" else ""
        )
        document = (
            '<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
            's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>'
            f'<u:{action}Response xmlns:u="{service}">{inner}</u:{action}Response>'
            "</s:Body></s:Envelope>"
        )
        body = document.encode()
        self.send_response(200)
        self.send_header("Content-Type", 'text/xml; charset="utf-8"')
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def serve_http():
    http.server.ThreadingHTTPServer(("0.0.0.0", HTTP_PORT), Handler).serve_forever()


def serve_ssdp():
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.bind(("", 1900))
    membership = socket.inet_aton("239.255.255.250") + socket.inet_aton(LAN_IP)
    sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, membership)
    print("SSDP listening on 1900", flush=True)
    while True:
        data, address = sock.recvfrom(8192)
        request = data.decode("utf-8", "ignore")
        if "M-SEARCH" not in request:
            continue
        targets = [
            line.split(":", 1)[1].strip()
            for line in request.splitlines()
            if line.lower().startswith("st:")
        ]
        if targets and targets[0] not in (
            "ssdp:all",
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "upnp:rootdevice",
        ):
            continue
        response = (
            "HTTP/1.1 200 OK\r\n"
            "CACHE-CONTROL: max-age=1800\r\n"
            "EXT:\r\n"
            f"LOCATION: http://{LAN_IP}:{HTTP_PORT}/device.xml\r\n"
            "SERVER: CodexMock/1.0 UPnP/1.1 MockRenderer/1.0\r\n"
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n"
            "USN: uuid:aura-codex-test-1::urn:schemas-upnp-org:device:MediaRenderer:1\r\n"
            "\r\n"
        ).encode()
        sock.sendto(response, address)


threading.Thread(target=serve_http, daemon=True).start()
serve_ssdp()
