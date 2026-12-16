package ai.antigem.data.local.chroot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DroidspacesBrowserUrlTest {
    @Test fun acceptsExplicitLoopbackPreviewPorts() {
        assertEquals(8080, DroidspacesBrowserUrl.port("http://localhost:8080/"))
        assertEquals(5173, DroidspacesBrowserUrl.port("http://127.0.0.1:5173/assets/app.js?x=1"))
        assertEquals(8443, DroidspacesBrowserUrl.port("https://LOCALHOST:8443/"))
    }

    @Test fun rejectsExternalAmbiguousAndPrivilegedAddresses() {
        listOf(
            "https://localhost.example.org:8080/", "http://localhost@evil.example:8080/",
            "http://user@localhost:8080/", "http://127.0.0.2:8080/", "http://192.168.1.1:8080/",
            "http://localhost/", "http://localhost:80/", "http://localhost:65536/",
            "file://localhost:8080/", "http://[::1]:8080/", "localhost:8080"
        ).forEach { assertNull(it, DroidspacesBrowserUrl.port(it)) }
    }
}
