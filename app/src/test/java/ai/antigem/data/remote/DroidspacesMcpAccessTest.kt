package ai.antigem.data.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DroidspacesMcpAccessTest {
    @Test
    fun permitsOnlySelectedMcpPaths() {
        assertTrue(DroidspacesMcpAccess.allows("/jarvis"))
        assertTrue(DroidspacesMcpAccess.allows("/android"))
        listOf("/", "/terminal", "/api/device/exec", "/android/", "/android/../terminal", "/ANDROID").forEach {
            assertFalse(it, DroidspacesMcpAccess.allows(it))
        }
    }
}
