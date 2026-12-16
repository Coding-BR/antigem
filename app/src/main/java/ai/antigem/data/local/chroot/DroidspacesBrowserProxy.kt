package ai.antigem.data.local.chroot

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Keeps explicitly opened container previews on Android loopback for the lifetime of their tabs. */
internal object DroidspacesBrowserProxy {
    private const val TAG = "DroidspacesBrowser"
    private val workers = Executors.newCachedThreadPool { task ->
        Thread(task, "droidspaces-browser").apply { isDaemon = true }
    }
    private val timer = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "droidspaces-browser-timeout").apply { isDaemon = true }
    }
    private val slots = Semaphore(32)
    private val endpoints = mutableMapOf<Int, Endpoint>()
    private val tabs = mutableMapOf<String, Int>()

    private class Connection(val socket: Socket) {
        private val closed = AtomicBoolean(false)
        @Volatile var process: Process? = null
        fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { socket.close() }
            process?.let {
                runCatching { it.destroy() }
                runCatching { it.inputStream.close() }
                runCatching { it.outputStream.close() }
            }
        }
        fun isClosed() = closed.get()
    }

    private class Endpoint(val key: String, val listener: ServerSocket, val command: String) {
        val connections = ConcurrentHashMap.newKeySet<Connection>()
        fun close() {
            runCatching { listener.close() }
            connections.forEach { connection -> workers.execute { connection.close() } }
        }
    }

    /** Android's own loopback takes precedence if its port is already in use. */
    suspend fun prepare(context: Context, tabId: String, url: String) {
        val port = DroidspacesBrowserUrl.port(url) ?: return
        if (!ChrootManager.isActive(context)) return
        val install = ChrootManager.activeInstall(context) ?: return
        if (!DroidspacesManager.isExternal(install.path)) return
        val mode = DroidspacesManager.networkMode(context, install) ?: return
        if (mode.equals("host", ignoreCase = true)) return
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            acquire(context.applicationContext, install, tabId, port)
        }
    }

    @Synchronized
    private fun acquire(context: Context, install: ChrootInstall, tabId: String, port: Int) {
        val key = "${install.path}|${install.user}"
        endpoints[port]?.let { existing ->
            if (existing.key == key) {
                releaseUnless(tabId, port)
                tabs[tabId] = port
                return
            }
            return
        }
        val command = runCatching {
            ChrootManager.ctlLine(context, listOf("droidspaces-connect", "--root", install.path,
                "--user", install.user, "--port", port.toString()))
        }.getOrElse { Log.w(TAG, "Cannot prepare preview connection", it); return }
        val listener = try { ServerSocket() } catch (_: IOException) { return }
        try {
            listener.reuseAddress = true
            listener.bind(InetSocketAddress("127.0.0.1", port), 64)
        } catch (_: IOException) {
            runCatching { listener.close() }
            return
        }
        val endpoint = Endpoint(key, listener, command)
        releaseUnless(tabId, port)
        endpoints[port] = endpoint
        tabs[tabId] = port
        workers.execute { accept(endpoint) }
    }

    @Synchronized
    fun owns(tabId: String, port: Int): Boolean = tabs[tabId] == port

    @Synchronized
    fun releaseUnless(tabId: String, port: Int?) {
        val old = tabs[tabId] ?: return
        if (old == port) return
        tabs.remove(tabId)
        if (old !in tabs.values) endpoints.remove(old)?.close()
    }

    @Synchronized
    fun stop() {
        tabs.clear()
        endpoints.values.forEach { it.close() }
        endpoints.clear()
    }

    private fun accept(endpoint: Endpoint) {
        while (!endpoint.listener.isClosed) {
            val socket = try { endpoint.listener.accept() } catch (_: IOException) { return }
            if (!slots.tryAcquire(8, TimeUnit.SECONDS)) {
                runCatching { socket.close() }
                continue
            }
            if (endpoint.listener.isClosed) {
                slots.release()
                runCatching { socket.close() }
                continue
            }
            val connection = Connection(socket)
            endpoint.connections.add(connection)
            workers.execute {
                try { forward(endpoint, connection) }
                finally {
                    connection.close()
                    endpoint.connections.remove(connection)
                    slots.release()
                }
            }
        }
    }

    private fun forward(endpoint: Endpoint, connection: Connection) {
        if (connection.isClosed()) return
        val process = try { ProcessBuilder("su", "-c", endpoint.command).start() }
            catch (_: IOException) { return }
        connection.process = process
        if (connection.isClosed()) { process.destroy(); return }
        workers.execute {
            runCatching { process.errorStream.use { stream ->
                val buffer = ByteArray(4096)
                while (stream.read(buffer) != -1) { }
            } }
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
                        output.flush()
                    }
                }
            }
            // Allow a half-closed client to receive its response, then reclaim stalled tunnels.
            timer.schedule({ workers.execute { connection.close() } }, 30, TimeUnit.SECONDS)
        }
        runCatching { process.inputStream.use { it.copyTo(connection.socket.getOutputStream()) } }
    }
}
