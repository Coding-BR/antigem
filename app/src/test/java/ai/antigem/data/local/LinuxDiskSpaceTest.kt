package ai.antigem.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinuxDiskSpaceTest {
    @Test fun readsContainerFilesystemInsteadOfHost() {
        val output = listOf("Filesystem 1024-blocks Used Available Capacity Mounted on",
            "/dev/block/loop43 8191416 8175032 0 100% /")
        assertEquals(0L, LinuxDiskSpace.availableBytes(output))
    }

    @Test fun readsAvailableBlocksAndHandlesWrappedDeviceNames() {
        val output = listOf("Filesystem 1024-blocks Used Available Capacity Mounted on",
            "/dev/mapper/long-name", "  10000 4000 6000 40% /")
        assertEquals(6_144_000L, LinuxDiskSpace.availableBytes(output))
    }

    @Test fun rejectsInvalidOrOverflowingOutput() {
        assertNull(LinuxDiskSpace.availableBytes(listOf("df: not found")))
        assertNull(LinuxDiskSpace.availableBytes(listOf("/dev/x 100 2 bad 2% /")))
        assertNull(LinuxDiskSpace.availableBytes(listOf("/dev/x 100 2 9223372036854775807 2% /")))
        assertEquals(0L, LinuxDiskSpace.availableBytes(listOf("/dev/x 100 101 -1 101% /")))
    }
}
