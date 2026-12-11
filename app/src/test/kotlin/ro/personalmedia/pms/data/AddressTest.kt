package ro.personalmedia.pms.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTest {
    @Test fun `bare host gets https and a trailing slash`() {
        assertEquals("https://nas.local:8443/", Api.normalize("nas.local:8443")?.toString())
    }

    @Test fun `scheme and path are kept, query and fragment dropped`() {
        assertEquals("http://192.168.1.10:8091/pms/", Api.normalize(" http://192.168.1.10:8091/pms?x=1#y ")?.toString())
    }

    @Test fun `plain http fallback scheme can be requested`() {
        assertEquals("http://10.0.2.2:8099/", Api.normalize("10.0.2.2:8099", "http")?.toString())
    }

    @Test fun `empty and non web addresses are refused`() {
        assertNull(Api.normalize("   "))
        assertNull(Api.normalize("ftp://server/"))
        assertNull(Api.normalize("http://"))
    }

    @Test fun `private hosts allow cleartext, public ones do not`() {
        listOf("localhost", "10.0.2.2", "192.168.1.5", "172.16.0.9", "169.254.1.1", "100.64.0.7", "nas", "pms.local", "box.lan", "[fd00::1]", "127.0.0.1")
            .forEach { assertTrue("$it should be private", Tls.isPrivateHost(it)) }
        listOf("media.example.com", "8.8.8.8", "100.128.0.1", "172.32.0.1", "pms.dev")
            .forEach { assertFalse("$it should be public", Tls.isPrivateHost(it)) }
    }
}
