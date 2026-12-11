package ro.personalmedia.pms.cast

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaProtocolTest {
    private val description = """<?xml version="1.0"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>Living room TV</friendlyName>
            <UDN>uuid:1234</UDN>
            <serviceList>
              <service>
                <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                <controlURL>/rc/control</controlURL>
              </service>
              <service>
                <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                <controlURL>/avt/control</controlURL>
              </service>
            </serviceList>
          </device>
        </root>"""

    @Test fun `reads the name and the AVTransport control address`() {
        val d = DlnaProtocol.parseDescription(description, "http://192.168.1.50:49152/desc.xml")
        assertNotNull(d)
        assertEquals("Living room TV", d!!.name)
        assertEquals("uuid:1234", d.udn)
        assertEquals("http://192.168.1.50:49152/avt/control", d.controlUrl)
        assertEquals("urn:schemas-upnp-org:service:AVTransport:1", d.serviceType)
    }

    @Test fun `a device without AVTransport is not a renderer`() {
        val xml = description.replace("AVTransport", "ConnectionManager")
        assertNull(DlnaProtocol.parseDescription(xml, "http://192.168.1.50:49152/desc.xml"))
    }

    @Test fun `a DOCTYPE is refused`() {
        val xml = "<?xml version=\"1.0\"?><!DOCTYPE root [<!ENTITY x \"y\">]>" + description.substringAfter("?>")
        assertNull(DlnaProtocol.parseDescription(xml, "http://192.168.1.50:49152/desc.xml"))
    }

    @Test fun `SSDP answer gives its location, other packets do not`() {
        val answer = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: http://192.168.1.50:49152/desc.xml\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
        assertEquals("http://192.168.1.50:49152/desc.xml", DlnaProtocol.locationOf(answer))
        assertNull(DlnaProtocol.locationOf("NOTIFY * HTTP/1.1\r\nLOCATION: http://x/\r\n\r\n"))
    }

    @Test fun `time text round trips and junk is ignored`() {
        assertEquals(5_025_500L, DlnaProtocol.parseTime("1:23:45.5"))
        assertEquals(0L, DlnaProtocol.parseTime("0:00:00"))
        assertNull(DlnaProtocol.parseTime("NOT_IMPLEMENTED"))
        assertNull(DlnaProtocol.parseTime(null))
        assertEquals("1:23:45", DlnaProtocol.formatTime(5_025_500))
    }

    @Test fun `the SOAP body escapes what it carries and the metadata survives a round trip`() {
        val url = "http://192.168.1.10:8091/stream/abc/file?x=1&y=2"
        val body = DlnaProtocol.envelope("urn:schemas-upnp-org:service:AVTransport:1", "SetAVTransportURI",
            listOf("InstanceID" to "0", "CurrentURI" to url, "CurrentURIMetaData" to DlnaProtocol.didl("Tom & Jerry <1>", url, "video/mp4")))
        assertTrue(body.contains("x=1&amp;y=2"))
        // Parsed back, the metadata argument is the DIDL text, and its own title is still escaped.
        val meta = DlnaProtocol.field(body, "CurrentURIMetaData")
        assertNotNull(meta)
        assertTrue(meta!!.startsWith("<DIDL-Lite"))
        assertTrue(meta.contains("Tom &amp; Jerry &lt;1&gt;"))
        assertEquals(url, DlnaProtocol.field(body, "CurrentURI"))
    }

    @Test fun `only private addresses count as a television at home`() {
        assertTrue(DlnaDiscovery.isPrivateHost("http://192.168.1.5/".toHttpUrl()))
        assertTrue(DlnaDiscovery.isPrivateHost("http://10.0.0.7:80/".toHttpUrl()))
        assertTrue(DlnaDiscovery.isPrivateHost("http://172.20.1.1/".toHttpUrl()))
        assertFalse(DlnaDiscovery.isPrivateHost("http://172.32.1.1/".toHttpUrl()))
        assertFalse(DlnaDiscovery.isPrivateHost("http://8.8.8.8/".toHttpUrl()))
        assertFalse(DlnaDiscovery.isPrivateHost("http://example.com/".toHttpUrl()))
    }

    @Test fun `receivers are described conservatively`() {
        val g = receiverCapabilities(CastKind.Google)
        assertEquals(listOf("mp4"), g.containers)
        assertTrue(g.nativeHls)
        assertFalse(receiverCapabilities(CastKind.Dlna).nativeHls)
    }
}
