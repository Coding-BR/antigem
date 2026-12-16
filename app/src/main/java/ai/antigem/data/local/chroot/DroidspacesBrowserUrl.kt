package ai.antigem.data.local.chroot

import java.net.URI

/** Only explicit loopback HTTP(S) URLs may request a container port. */
internal object DroidspacesBrowserUrl {
    fun port(url: String): Int? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.rawUserInfo != null) return null
        if (uri.host?.lowercase() !in setOf("localhost", "127.0.0.1")) return null
        return uri.port.takeIf { it in 1024..65535 }
    }
}
