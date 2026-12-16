package ai.antigem.data.local.chroot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DroidspacesRouteParserTest {
    @Test fun parsesPrivateNatGatewayWithoutDns() {
        val routes = """
            Iface Destination Gateway Flags RefCnt Use Metric Mask MTU Window IRTT
            eth0 00000000 01001CAC 0003 0 0 100 00000000 0 0 0
            docker0 000011AC 00000000 0001 0 0 0 0000FFFF 0 0 0
            eth0 00001CAC 00000000 0001 0 0 100 0000FFFF 0 0 0
        """.trimIndent()
        assertEquals("172.28.0.1", DroidspacesRouteParser.defaultGateway(routes)?.hostAddress)
        assertEquals("172.28.135.82", DroidspacesRouteParser.privateIpv4("172.28.135.82")?.hostAddress)
    }

    @Test fun rejectsInvalidOrPublicAddressesAndNonGatewayRoutes() {
        listOf("localhost", "127.0.0.1", "8.8.8.8", "172.28.999.1", "172.28.0").forEach {
            assertNull(DroidspacesRouteParser.privateIpv4(it))
        }
        assertNull(DroidspacesRouteParser.defaultGateway("eth0 00000000 01001CAC 0001 0 0 100 00000000"))
        assertNull(DroidspacesRouteParser.defaultGateway("eth0 00000000 08080808 0003 0 0 100 00000000"))
    }

    @Test fun selectsLowestMetricDefaultRoute() {
        val routes = """
            eth1 00000000 0100A8C0 0003 0 0 200 00000000
            eth0 00000000 01001CAC 0003 0 0 100 00000000
        """.trimIndent()
        assertEquals("172.28.0.1", DroidspacesRouteParser.defaultGateway(routes)?.hostAddress)
    }
}
