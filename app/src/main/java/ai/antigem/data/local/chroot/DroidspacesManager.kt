package ai.antigem.data.local.chroot

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

/** A Droidspaces container is owned and managed by Droidspaces, not by AntiGem. */
object DroidspacesManager {
    private const val PREFIX = "droidspaces:"
    private const val PREFS = "antigem_droidspaces"
    private val namePattern = Regex("^[A-Za-z0-9._-]{1,40}$")
    private val userPattern = Regex("^[A-Za-z_][A-Za-z0-9_-]{0,31}$")
    private val mutex = Mutex()

    data class Container(val name: String, val running: Boolean, val os: String, val network: String, val pid: Int?)
    data class Discovery(val loading: Boolean = false, val loaded: Boolean = false,
        val containers: List<Container> = emptyList(), val error: String? = null)

    private val _discovery = MutableStateFlow(Discovery())
    val discovery = _discovery.asStateFlow()

    fun validName(name: String) = namePattern.matches(name) && name != "." && name != ".."
    fun validUser(user: String) = userPattern.matches(user)
    fun isExternal(path: String) = path.startsWith(PREFIX) && validName(path.removePrefix(PREFIX))
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun selected(context: Context): ChrootInstall? {
        val p = prefs(context)
        val name = p.getString("name", null) ?: return null
        val user = p.getString("user", null) ?: return null
        if (!validName(name) || !validUser(user)) return null
        return ChrootInstall(PREFIX + name, name, p.getString("os", "Linux") ?: "Linux",
            ChrootManager.defaultArch(), user, -1, "droidspaces", 0L, false)
    }

    internal fun save(context: Context, install: ChrootInstall) {
        require(isExternal(install.path) && validUser(install.user))
        selected(context)?.takeIf { it.path != install.path || it.user != install.user }
            ?.let { DroidspacesBrowserProxy.stop() }
        prefs(context).edit().putString("name", install.name).putString("user", install.user)
            .putString("os", install.os).commit()
    }

    internal fun clear(context: Context) {
        DroidspacesBrowserProxy.stop()
        prefs(context).edit().clear().commit()
    }

    fun install(container: Container, user: String): ChrootInstall {
        require(validName(container.name) && validUser(user))
        return ChrootInstall(PREFIX + container.name, container.name, container.os.ifBlank { "Linux" },
            ChrootManager.defaultArch(), user, -1, "droidspaces", 0L, false)
    }

    @Synchronized
    fun ctlFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "chroot").apply { mkdirs() }
        val file = File(dir, "droidspacesctl.sh")
        val bytes = context.assets.open("chroot/droidspacesctl.sh").use { it.readBytes() }
        if (!file.exists() || !file.readBytes().contentEquals(bytes)) {
            val tmp = File(dir, "droidspacesctl.sh.tmp")
            tmp.writeBytes(bytes)
            tmp.setReadable(true, false)
            check(tmp.renameTo(file)) { "Cannot install Droidspaces adapter" }
        }
        return file
    }

    suspend fun refresh(context: Context) = mutex.withLock {
        _discovery.value = _discovery.value.copy(loading = true, error = null)
        val result = ChrootManager.runCtl(context, listOf("droidspaces-discover"), timeoutMs = 30_000L)
        if (!result.ok) {
            _discovery.value = Discovery(loaded = true, error = result.message())
            return@withLock
        }
        try {
            val running = JSONObject(result.out.first { it.startsWith("RUNNING=") }.removePrefix("RUNNING="))
                .getJSONArray("running")
            val byName = (0 until running.length()).map { running.getJSONObject(it) }.associateBy { it.optString("name") }
            val containers = result.out.filter { it.startsWith("CONFIG|") }.mapNotNull { line ->
                val fields = line.split('|')
                val name = fields.getOrNull(1) ?: return@mapNotNull null
                if (!validName(name)) return@mapNotNull null
                val live = byName[name]
                Container(name, live != null, live?.optString("os")?.takeIf { it.isNotBlank() } ?: "Linux",
                    fields.getOrNull(2).orEmpty(), live?.optInt("pid")?.takeIf { it > 0 })
            }
            _discovery.value = Discovery(loaded = true, containers = containers)
        } catch (e: Exception) {
            _discovery.value = Discovery(loaded = true, error = "Cannot read Droidspaces status: ${e.message}")
        }
    }

    suspend fun startHost(context: Context, name: String, shareFolders: Boolean): ChrootManager.SuResult {
        require(validName(name))
        val args = mutableListOf("droidspaces-start-host", "--root", PREFIX + name)
        if (shareFolders) {
            val base = context.applicationContext.filesDir
            val x = File(base, "x11/tmp/.X11-unix")
            if (!x.isDirectory && !x.mkdirs()) {
                return ChrootManager.SuResult(-1, emptyList(), "Cannot prepare AntiGem shared folders")
            }
            args += listOf("--share", "--path", base.absolutePath)
        }
        return ChrootManager.runCtl(context, args, timeoutMs = 120_000L)
    }

    suspend fun startConfigured(context: Context, name: String): ChrootManager.SuResult {
        require(validName(name))
        return ChrootManager.runCtl(context, listOf("droidspaces-start", "--root", PREFIX + name), timeoutMs = 120_000L)
    }

    suspend fun networkMode(context: Context, install: ChrootInstall): String? {
        val r = ChrootManager.runCtl(context, listOf("droidspaces-info", "--root", install.path, "--user", install.user), timeoutMs = 30_000L)
        if (!r.ok) return null
        return runCatching { JSONObject(r.out.joinToString("\n")).getString("networking_mode") }.getOrNull()
    }

    data class JarvisRoute(val gateway: java.net.InetAddress, val client: java.net.InetAddress)

    suspend fun jarvisRoute(context: Context, install: ChrootInstall): JarvisRoute? {
        val args = listOf("--root", install.path, "--user", install.user)
        val info = ChrootManager.runCtl(context, listOf("droidspaces-info") + args, timeoutMs = 30_000L)
        if (!info.ok) return null
        val json = runCatching { JSONObject(info.out.joinToString("\n")) }.getOrNull() ?: return null
        if (!json.optString("networking_mode").equals("nat", ignoreCase = true)) return null
        val client = DroidspacesRouteParser.privateIpv4(json.optString("nat_ip").substringBefore('/')) ?: return null
        val routes = ChrootManager.runCtl(context, listOf("droidspaces-routes") + args, timeoutMs = 30_000L)
        if (!routes.ok) return null
        val gateway = DroidspacesRouteParser.defaultGateway(routes.out.joinToString("\n")) ?: return null
        return JarvisRoute(gateway, client)
    }

    suspend fun defaultUser(context: Context, name: String): String {
        require(validName(name))
        val r = ChrootManager.runCtl(context, listOf("droidspaces-default-user", "--root", PREFIX + name), timeoutMs = 30_000L)
        return r.out.lastOrNull()?.takeIf { r.ok && validUser(it) } ?: "root"
    }

    suspend fun checkUser(context: Context, name: String, user: String): ChrootManager.SuResult {
        require(validName(name) && validUser(user))
        return ChrootManager.runCtl(context, listOf("droidspaces-check-user", "--root", PREFIX + name, "--user", user), timeoutMs = 30_000L)
    }
}
