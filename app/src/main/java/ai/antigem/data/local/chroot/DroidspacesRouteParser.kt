package ai.antigem.data.local.chroot

import java.net.InetAddress

/** Parses Linux's little-endian IPv4 route table without resolving host names. */
internal object DroidspacesRouteParser {
    fun privateIpv4(value: String): InetAddress? {
        val parts = value.split('.')
        if (parts.size != 4 || parts.any { it.isEmpty() || it.length > 3 || it.any { c -> c !in '0'..'9' } }) return null
        val octets = parts.map { it.toIntOrNull() ?: return null }
        if (octets.any { it !in 0..255 }) return null
        val address = InetAddress.getByAddress(octets.map { it.toByte() }.toByteArray())
        return address.takeIf { it.isSiteLocalAddress }
    }

    fun defaultGateway(table: String): InetAddress? = table.lineSequence().mapNotNull { line ->
        val f = line.trim().split(Regex("\\s+"))
        if (f.size < 8 || f[1] != "00000000" || f[7] != "00000000") return@mapNotNull null
        val flags = f[3].toIntOrNull(16) ?: return@mapNotNull null
        if ((flags and 3) != 3 || f[2].length != 8) return@mapNotNull null
        val raw = f[2].toLongOrNull(16) ?: return@mapNotNull null
        val bytes = ByteArray(4) { i -> ((raw shr (8 * i)) and 255).toByte() }
        val address = InetAddress.getByAddress(bytes).takeIf { it.isSiteLocalAddress } ?: return@mapNotNull null
        val metric = f[6].toLongOrNull() ?: return@mapNotNull null
        metric to address
    }.minByOrNull { it.first }?.second
}
