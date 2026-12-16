package ai.antigem.data.local.chroot

import android.content.Context
import ai.antigem.data.preferences.AuthPreferences
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Connects Android loopback to the selected container's loopback over the Droidspaces CLI.
 * The container keeps its network and the bridge keeps listening on its own loopback.
 */
object DroidspacesProxy {
    private val workers = Executors.newCachedThreadPool { task ->
        Thread(task, "droidspaces-proxy").apply { isDaemon = true }
    }
    private val slots = Semaphore(24)
    private val connections = ConcurrentHashMap.newKeySet<Connection>()
    private var listeners = emptyList<ServerSocket>()
    private var currentKey: String? = null
    private var activeInstall: ChrootInstall? = null
    private val callbackListeners = mutableMapOf<Int, ServerSocket>()

    private class Connection(val socket: Socket) {
        val closed = AtomicBoolean(false)
        @Volatile var process: Process? = null

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { socket.close() }
            process?.let { runCatching { it.destroy() } }
        }
    }

    suspend fun configure(context: Context): String? {
        val install = ChrootManager.activeInstall(context)
        if (install == null || !DroidspacesManager.isExternal(install.path)) {
            stop()
            return null
        }
        val mode = DroidspacesManager.networkMode(context, install)
            ?: return "Cannot determine the Droidspaces network mode"
        if (mode.equals("host", ignoreCase = true)) {
            stop()
            return null
        }
        val bridge = runCatching { URI(AuthPreferences.currentBridgeHttpUrl) }.getOrNull()
        val hub = runCatching { URI(AuthPreferences.currentHubUrl) }.getOrNull()
        if (bridge == null || hub == null || bridge.scheme != "http" || hub.scheme != "http" ||
            !AuthPreferences.isLoopbackHost(bridge.host.orEmpty()) || !AuthPreferences.isLoopbackHost(hub.host.orEmpty())) {
            return "Droidspaces requires local HTTP bridge and hub addresses"
        }
        return start(context, install, bridge.port, hub.port)
    }

    @Synchronized
    fun start(context: Context, install: ChrootInstall, bridgePort: Int, hubPort: Int): String? {
        if (bridgePort !in 1024..65535 || hubPort !in 1024..65535 || bridgePort == hubPort) {
            return "Invalid bridge or hub port"
        }
        val key = listOf(install.path, install.user, bridgePort, hubPort).joinToString("|")
        if (currentKey == key && listeners.size == 2 && listeners.none { it.isClosed }) return null
        val lines = try {
            listOf(bridgePort, hubPort).associateWith { port ->
                ChrootManager.ctlLine(context, listOf("droidspaces-connect", "--root", install.path,
                    "--user", install.user, "--port", port.toString()))
            }
        } catch (e: Exception) {
            return e.message ?: "Cannot prepare Droidspaces connection"
        }
        stop()
        val opened = mutableListOf<ServerSocket>()
        try {
            for (port in lines.keys) {
                val listener = ServerSocket()
                opened.add(listener)
                listener.reuseAddress = true
                listener.bind(InetSocketAddress("127.0.0.1", port), 32)
            }
        } catch (e: IOException) {
            opened.forEach { runCatching { it.close() } }
            return "Cannot open Droidspaces loopback ports: " + (e.message ?: "address unavailable")
        }
        listeners = opened
        currentKey = key
        activeInstall = install
        opened.zip(lines.values).forEach { (listener, line) ->
            workers.execute { acceptConnections(listener, line) }
        }
        return null
    }

    /** A private container needs a temporary loopback listener for the browser's OAuth return. */
    @Synchronized
    fun isTunneling(): Boolean = activeInstall != null

    @Synchronized
    fun openLoginCallback(context: Context, port: Int): Boolean {
        val install = activeInstall ?: return false
        if (port !in 1024..65535 || listeners.any { it.localPort == port }) return false
        callbackListeners[port]?.let { if (!it.isClosed) return true }
        val line = runCatching {
            ChrootManager.ctlLine(context, listOf("droidspaces-connect", "--root", install.path,
                "--user", install.user, "--port", port.toString()))
        }.getOrNull() ?: return false
        val listener = try { ServerSocket() } catch (_: IOException) { return false }
        try {
            listener.reuseAddress = true
            listener.bind(InetSocketAddress("127.0.0.1", port), 8)
        } catch (_: IOException) {
            runCatching { listener.close() }
            return false
        }
        callbackListeners[port] = listener
        workers.execute { acceptConnections(listener, line) }
        return true
    }

    @Synchronized
    fun closeLoginCallback(port: Int) {
        callbackListeners.remove(port)?.let { runCatching { it.close() } }
    }

    private fun acceptConnections(listener: ServerSocket, line: String) {
        while (!listener.isClosed) {
            val socket = try { listener.accept() } catch (_: IOException) { return }
            if (listener.isClosed || !slots.tryAcquire()) {
                runCatching { socket.close() }
                continue
            }
            val connection = Connection(socket)
            connections.add(connection)
            workers.execute {
                try {
                    forward(connection, line)
                } finally {
                    connection.close()
                    connections.remove(connection)
                    slots.release()
                }
            }
        }
    }

    private fun forward(connection: Connection, line: String) {
        if (connection.closed.get()) return
        val process = try { ProcessBuilder("su", "-c", line).start() } catch (_: IOException) { return }
        connection.process = process
        if (connection.closed.get()) {
            process.destroy()
            return
        }
        workers.execute {
            runCatching {
                process.errorStream.use { stream ->
                    val buffer = ByteArray(4096)
                    while (stream.read(buffer) != -1) { }
                }
            }
        }
        workers.execute {
            runCatching {
                process.outputStream.use { output ->
                    val input = connection.socket.getInputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        // Process streams may be buffered. Forward requests immediately
                        // while the client keeps the HTTP or WebSocket connection open.
                        output.flush()
                    }
                }
            }
        }
        runCatching {
            process.inputStream.use { input -> input.copyTo(connection.socket.getOutputStream()) }
        }
    }

    @Synchronized
    fun stop() {
        DroidspacesJarvisBridge.stop()
        listeners.forEach { runCatching { it.close() } }
        callbackListeners.values.forEach { runCatching { it.close() } }
        callbackListeners.clear()
        listeners = emptyList()
        currentKey = null
        activeInstall = null
        connections.forEach { it.close() }
    }
}
