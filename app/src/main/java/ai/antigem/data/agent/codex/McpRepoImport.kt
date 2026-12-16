package ai.antigem.data.agent.codex

import android.content.Context
import ai.antigem.data.local.LocalEnvironmentManager
import ai.antigem.data.local.chroot.ChrootManager
import ai.antigem.data.preferences.AuthPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.security.MessageDigest
import java.util.Base64

/** Imports declarative MCP configurations from a GitHub checkout in the agent's runtime. */
internal object McpRepoImport {
    data class Source(val owner: String, val repo: String, val ref: String?) {
        val url get() = "https://github.com/$owner/$repo.git"
        val directory get() = "$repo-" + MessageDigest.getInstance("SHA-256")
            .digest(("$url@" + ref.orEmpty()).toByteArray()).take(5).joinToString("") { "%02x".format(it) }
    }
    data class Server(
        val name: String,
        val command: List<String> = emptyList(),
        val url: String = "",
        val env: Map<String, String> = emptyMap(),
        val headers: Map<String, String> = emptyMap(),
        val cwd: String = ""
    )
    data class Inspection(
        val root: String, val commit: String, val servers: List<Server>,
        val prepare: List<String>, val notes: List<String>,
        val missingRuntimes: List<String> = emptyList(), val canInstallRuntime: Boolean = false
    )

    private val slug = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,99}")
    private val refPattern = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,127}")
    private val files = listOf(".mcp.json", "mcp.json", ".cursor/mcp.json", ".vscode/mcp.json", "server.json", "package.json")
    private val markers = listOf("package-lock.json", "npm-shrinkwrap.json", "pyproject.toml", "uv.lock")

    fun source(input: String): Source? {
        val s = input.trim().removeSuffix("/")
        val short = when {
            s.startsWith("https://github.com/", true) -> s.substringAfter("://").substringAfter('/')
            s.startsWith("github.com/", true) -> s.substringAfter('/')
            else -> s
        }
        val parts = short.substringBefore('@').removeSuffix(".git").split('/')
        if (parts.size != 2 || parts.any { !slug.matches(it) || it == "." || it == ".." }) return null
        val ref = short.substringAfter('@', "").takeIf { it.isNotEmpty() }
        if (short.contains('@') && (ref == null || !refPattern.matches(ref) || ".." in ref || ref.endsWith("/"))) return null
        return Source(parts[0], parts[1], ref)
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** Clone without running repository scripts. Existing checkouts are never overwritten. */
    suspend fun inspect(context: Context, input: String): Result<Inspection> = runCatching {
        val source = source(input) ?: error("Use a GitHub repository URL or owner/repo[@ref].")
        val branch = source.ref?.let { "--branch " + quote(it) }.orEmpty()
        val script = """
            set -eu
            export GIT_TERMINAL_PROMPT=0 GIT_LFS_SKIP_SMUDGE=1
            command -v git >/dev/null || { echo 'Git is not installed in the agent environment.' >&2; exit 1; }
            base="${d}HOME/.local/share/antigem/mcp/github/${source.owner}"
            root="${d}base/${source.directory}"
            mkdir -p -- "${d}base"
            if [ -e "${d}root" ]; then
              [ -d "${d}root/.git" ] || { echo 'The checkout path already exists and is not a Git repository.' >&2; exit 1; }
              origin=${d}(git -C "${d}root" remote get-url origin)
              [ "${d}{origin%.git}" = ${quote(source.url.removeSuffix(".git"))} ] || { echo 'Existing checkout has a different origin.' >&2; exit 1; }
            else
              git -c core.hooksPath=/dev/null clone --depth 1 --no-recurse-submodules $branch -- ${quote(source.url)} "${d}root" >&2
            fi
            printf 'AGMCP_ROOT|%s\n' "${d}root"
            printf 'AGMCP_COMMIT|%s\n' "${d}(git -C "${d}root" rev-parse HEAD)"
            for f in ${files.joinToString(" ") { quote(it) }}; do
              size=${d}(git -C "${d}root" cat-file -s "HEAD:${d}f" 2>/dev/null) || continue
              [ "${d}size" -le 262144 ] || continue
              printf 'AGMCP_FILE|%s|' "${d}f"
              git -C "${d}root" show "HEAD:${d}f" | base64 | tr -d '\n'
              printf '\n'
            done
            for tool in node npm npx uvx; do
              path=${d}(command -v "${d}tool" 2>/dev/null) || continue
              printf 'AGMCP_TOOL|%s|%s\n' "${d}tool" "${d}path"
            done
            home_uv="${d}HOME/.local/share/antigem/mcp/runtime/uv/bin/uvx"
            [ ! -x "${d}home_uv" ] || printf 'AGMCP_TOOL|uvx|%s\n' "${d}home_uv"
            command -v apt-get >/dev/null && printf 'AGMCP_APT|1\n' || :
            for f in ${markers.joinToString(" ") { quote(it) }}; do
              git -C "${d}root" cat-file -e "HEAD:${d}f" 2>/dev/null && printf 'AGMCP_MARK|%s\n' "${d}f" || :
            done
        """.trimIndent()
        val output = runInRuntime(context, script, 240)
        parse(output).let { it.copy(canInstallRuntime = it.canInstallRuntime && ChrootManager.isActive(context)) }
    }

    private const val d = '$'

    suspend fun nodeVersion(context: Context): String? = runCatching {
        runInRuntime(context, "command -v node >/dev/null && command -v npm >/dev/null && node --version && npm --version", 30)
            .trim().takeIf { it.isNotBlank() }
    }.getOrNull()

    fun runtimePlan(kind: String): List<String> = when (kind) {
        "node" -> listOf("apt-get update", "apt-get install -y --no-install-recommends nodejs npm")
        "uv" -> listOf("apt-get update", "apt-get install -y --no-install-recommends python3-venv",
            "python3 -m venv ~/.local/share/antigem/mcp/runtime/uv",
            "~/.local/share/antigem/mcp/runtime/uv/bin/pip install uv")
        else -> emptyList()
    }

    suspend fun installRuntime(context: Context, kind: String): Result<Unit> = runCatching {
        val plan = runtimePlan(kind)
        require(plan.isNotEmpty())
        val install = ChrootManager.activeInstall(context)?.takeIf { ChrootManager.isActive(context) }
            ?: error("Runtime installation requires the active Linux container.")
        val rootCommands = if (kind == "node") plan else plan.take(2)
        val script = "set -e\nexport DEBIAN_FRONTEND=noninteractive\n" + rootCommands.joinToString("\n")
        val result = ChrootManager.runCtl(context, listOf("exec", "--root", install.path, "--as-root",
            "--term", "dumb", "--cmd", ChrootManager.b64(script)), timeoutMs = 900_000L)
        check(result.ok) { result.message().takeLast(1000) }
        if (kind == "uv") {
            runInRuntime(context, "set -e\nmkdir -p ~/.local/share/antigem/mcp/runtime\n" + plan.drop(2).joinToString("\n"), 900)
        }
        Unit
    }

    /** Only these commands are offered, and only after the user confirms them in the UI. */
    suspend fun prepare(context: Context, inspection: Inspection): Result<String> = runCatching {
        require(inspection.root.startsWith("/") && inspection.prepare.isNotEmpty())
        val allowed = setOf("npm ci --ignore-scripts", "npm install --ignore-scripts", "npm run build --ignore-scripts",
            "uv sync --frozen --no-dev", "uv sync --no-dev")
        require(inspection.prepare.all { it in allowed })
        runInRuntime(context, "set -e\ncd -- ${quote(inspection.root)}\n" + inspection.prepare.joinToString("\n"), 900).takeLast(4000)
    }

    private suspend fun runInRuntime(context: Context, script: String, seconds: Long): String {
        check(!AuthPreferences.currentRemoteMode) { "GitHub import is available in the phone's local runtime." }
        val install = if (ChrootManager.isActive(context)) ChrootManager.activeInstall(context) else null
        if (install != null) {
            val result = ChrootManager.runCtl(context, listOf("exec", "--root", install.path, "--user", install.user,
                "--term", "dumb", "--cmd", ChrootManager.b64(script)), timeoutMs = seconds * 1000)
            check(result.ok) { result.message().takeLast(1000) }
            return result.out.joinToString("\n")
        }
        check(LocalEnvironmentManager.isInstalled(context)) { "The local agent environment is not installed." }
        val result = LocalEnvironmentManager.executeCommand(script, context = context, timeoutSeconds = seconds)
        check(result.exitCode == 0) { result.output.takeLast(1000) }
        return result.output
    }

    private fun JsonObject.text(key: String): String = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.obj(key: String) = get(key) as? JsonObject
    private fun JsonObject.arr(key: String) = (get(key) as? JsonArray).orEmpty()
    private fun JsonObject.strings(key: String): Map<String, String> =
        obj(key)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
    private fun name(s: String) = s.replace(Regex("[^A-Za-z0-9_-]"), "_").trim('_').take(64).ifBlank { "mcp" }
    private fun expand(s: String, root: String): String {
        var out = s
        listOf("workspaceFolder", "workspaceRoot", "CLAUDE_PLUGIN_ROOT", "CURSOR_PROJECT_DIR", "PWD").forEach {
            out = out.replace("${d}{$it}", root)
        }
        return out
    }

    /** Parse only declared server configurations. README commands and install scripts are never inferred. */
    internal fun parse(output: String): Inspection {
        val lines = output.lineSequence().toList()
        val root = lines.firstOrNull { it.startsWith("AGMCP_ROOT|") }?.substringAfter('|')
            ?.takeIf { it.startsWith("/") } ?: error("The runtime did not return a checkout path.")
        val commit = lines.firstOrNull { it.startsWith("AGMCP_COMMIT|") }?.substringAfter('|').orEmpty()
        val marks = lines.filter { it.startsWith("AGMCP_MARK|") }.map { it.substringAfter('|') }.toSet()
        val tools = lines.filter { it.startsWith("AGMCP_TOOL|") }.mapNotNull {
            val p = it.split('|', limit = 3)
            if (p.size == 3) p[1] to p[2] else null
        }.toMap()
        val data = lines.filter { it.startsWith("AGMCP_FILE|") }.mapNotNull { line ->
            val parts = line.split('|', limit = 3)
            if (parts.size != 3 || parts[1] !in files) return@mapNotNull null
            val json = runCatching {
                Json.parseToJsonElement(String(Base64.getDecoder().decode(parts[2]), Charsets.UTF_8)) as? JsonObject
            }.getOrNull() ?: return@mapNotNull null
            parts[1] to json
        }.toMap()
        val servers = mutableListOf<Server>()
        val notes = mutableListOf<String>()
        fun absolute(s: String): String = when {
            s.isBlank() -> root
            s == "." -> root
            s.startsWith("./") && !s.split('/').contains("..") -> root + "/" + s.removePrefix("./")
            else -> expand(s, root)
        }
        for (file in files.take(4)) {
            val json = data[file] ?: continue
            val entries = json.obj("mcpServers") ?: json.obj("servers") ?: continue
            entries.forEach { (key, value) ->
                val cfg = value as? JsonObject ?: return@forEach
                if (cfg.text("type").equals("sse", true)) {
                    notes.add("$key: SSE is not supported by Codex.")
                    return@forEach
                }
                val url = expand(cfg.text("url"), root)
                val command = expand(cfg.text("command"), root).let { if (it.startsWith("./")) absolute(it) else it }
                if (url.startsWith("https://") || url.startsWith("http://")) {
                    servers.add(Server(name(key), url = url, headers = cfg.strings("headers").mapValues { expand(it.value, root) }))
                } else if (command.isNotBlank()) {
                    val args = cfg.arr("args").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.map {
                        val v = expand(it, root)
                        if (v.startsWith("./")) absolute(v) else v
                    }
                    servers.add(Server(name(key), listOf(command) + args,
                        env = cfg.strings("env").mapValues { expand(it.value, root) },
                        cwd = absolute(cfg.text("cwd"))))
                } else notes.add("$key: no supported command or HTTP URL.")
            }
            if (servers.isNotEmpty()) break
        }
        if (servers.isEmpty()) data["server.json"]?.let { json ->
            json.arr("packages").forEach { item ->
                val pkg = item as? JsonObject ?: return@forEach
                val type = pkg.text("registryType")
                val id = pkg.text("identifier")
                val version = pkg.text("version")
                if (!Regex("(@[A-Za-z0-9._-]+/)?[A-Za-z0-9][A-Za-z0-9._-]*").matches(id) ||
                    (version.isNotEmpty() && !Regex("[A-Za-z0-9.+_-]+").matches(version))) {
                    notes.add("Unsupported package identifier.")
                    return@forEach
                }
                if ((pkg.obj("transport")?.text("type") ?: "stdio") != "stdio" || pkg.arr("runtimeArguments").isNotEmpty()) {
                    notes.add("Unsupported transport or runtime arguments for $id.")
                    return@forEach
                }
                val args = mutableListOf<String>()
                var valid = true
                for (arg in pkg.arr("packageArguments")) {
                    val a = arg as? JsonObject
                    val value = a?.text("value").orEmpty()
                    when (a?.text("type")) {
                        "positional" -> if (value.isNotEmpty()) args.add(value) else valid = false
                        "named" -> if (a.text("name").isNotEmpty() && value.isNotEmpty()) { args.add(a.text("name")); args.add(value) } else valid = false
                        else -> valid = false
                    }
                }
                val command = when (type) {
                    "npm" -> listOf("npx", "-y", id + if (version.isNotEmpty()) "@$version" else "")
                    "pypi" -> listOf("uvx", id + if (version.isNotEmpty()) "==$version" else "")
                    else -> emptyList()
                }
                if (!valid || command.isEmpty()) {
                    notes.add("Unsupported package configuration for $id.")
                    return@forEach
                }
                val env = pkg.arr("environmentVariables").mapNotNull { v ->
                    val e = v as? JsonObject ?: return@mapNotNull null
                    e.text("name").takeIf { it.isNotBlank() }?.let { it to e.text("value").ifBlank { e.text("default") } }
                }.toMap()
                servers.add(Server(name(json.text("name").substringAfterLast('/')), command + args, env = env, cwd = root))
            }
            json.arr("remotes").forEach { item ->
                val remote = item as? JsonObject ?: return@forEach
                val url = remote.text("url")
                if (remote.text("type") == "streamable-http" && (url.startsWith("https://") || url.startsWith("http://"))) {
                    val headers = remote.arr("headers").mapNotNull { h ->
                        val o = h as? JsonObject ?: return@mapNotNull null
                        o.text("name").takeIf { it.isNotBlank() }?.let { it to o.text("value").ifBlank { o.text("default") } }
                    }.toMap()
                    servers.add(Server(name(json.text("name").substringAfterLast('/')) + "_http", url = url, headers = headers))
                } else notes.add("Unsupported remote transport or URL.")
            }
        }
        if (servers.isEmpty()) data["package.json"]?.let { pkg ->
            val id = pkg.text("name")
            val version = pkg.text("version")
            if (pkg.text("mcpName").isNotBlank() && Regex("(@[A-Za-z0-9._-]+/)?[A-Za-z0-9][A-Za-z0-9._-]*").matches(id) &&
                Regex("[A-Za-z0-9.+_-]+").matches(version)) {
                notes.add("Package entry point inferred from mcpName. Verify arguments before saving.")
                servers.add(Server(name(id.substringAfterLast('/')), listOf("npx", "-y", "$id@$version"), cwd = root))
            }
        }
        val build = data["package.json"]?.obj("scripts")?.text("build").orEmpty()
        val prepare = when {
            data.containsKey("package.json") -> buildList {
                add(if ("package-lock.json" in marks || "npm-shrinkwrap.json" in marks) "npm ci --ignore-scripts" else "npm install --ignore-scripts")
                if (build.isNotBlank()) add("npm run build --ignore-scripts")
            }
            "pyproject.toml" in marks -> listOf(if ("uv.lock" in marks) "uv sync --frozen --no-dev" else "uv sync --no-dev")
            else -> emptyList()
        }
        if (servers.isEmpty()) notes.add("No supported MCP manifest found. Use Custom server with the command from the repository documentation.")
        if (servers.any { (it.command + it.env.values + it.headers.values + it.url).any { v -> "${d}{" in v } })
            notes.add("Replace unresolved variables and provide required credentials before saving.")
        val resolved = servers.distinctBy { it.name to (it.url + it.command.joinToString()) }.map { server ->
            if (server.command.firstOrNull() == "uvx" && tools["uvx"] != null)
                server.copy(command = listOf(tools.getValue("uvx")) + server.command.drop(1))
            else server
        }
        val commands = servers.mapNotNull { it.command.firstOrNull() }.toSet()
        val missing = buildList {
            val node = commands.intersect(setOf("node", "npm", "npx"))
            if (node.isNotEmpty() && !tools.keys.containsAll(node)) add("node")
            if ("uvx" in commands && "uvx" !in tools) add("uv")
        }
        if (missing.isNotEmpty()) notes.add("Missing runtime: " + missing.joinToString())
        return Inspection(root, commit, resolved, prepare, notes, missing, "AGMCP_APT|1" in lines)
    }
}