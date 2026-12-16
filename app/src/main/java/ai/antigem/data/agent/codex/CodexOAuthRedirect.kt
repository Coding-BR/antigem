package ai.antigem.data.agent.codex

import java.net.URI
import java.net.URLDecoder

/** Returns the local callback port requested by Codex's browser sign-in. */
internal object CodexOAuthRedirect {
    fun loopbackPort(authUrl: String): Int? = runCatching {
        val query = URI(authUrl).rawQuery ?: return@runCatching null
        val encoded = query.split('&').firstOrNull { it.substringBefore('=') == "redirect_uri" }
            ?.substringAfter('=', "") ?: return@runCatching null
        val redirect = URI(URLDecoder.decode(encoded, "UTF-8"))
        if (redirect.scheme != "http" || redirect.userInfo != null ||
            redirect.host?.lowercase() !in setOf("127.0.0.1", "localhost") ||
            redirect.path != "/auth/callback") return@runCatching null
        redirect.port.takeIf { it in 1024..65535 }
    }.getOrNull()
}
