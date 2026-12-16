package ai.antigem.data.remote

/** MCP paths reachable through the authenticated, container-restricted Droidspaces relay. */
internal object DroidspacesMcpAccess {
    fun allows(path: String): Boolean = path == "/jarvis" || path == "/android"
}
