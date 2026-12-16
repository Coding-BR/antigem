package ai.antigem.data.agent.codex

import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class McpRepoImportTest {
    private fun inspection(vararg files: Pair<String, String>): McpRepoImport.Inspection {
        val output = buildString {
            appendLine("AGMCP_ROOT|/home/user/mcp/example")
            appendLine("AGMCP_COMMIT|abc123")
            files.forEach { (name, body) ->
                appendLine("AGMCP_FILE|$name|${Base64.getEncoder().encodeToString(body.toByteArray())}")
            }
        }
        return McpRepoImport.parse(output)
    }

    @Test fun validatesGithubSources() {
        assertEquals("https://github.com/morluto/rea.git", McpRepoImport.source("https://github.com/morluto/rea")?.url)
        assertEquals("main", McpRepoImport.source("morluto/rea@main")?.ref)
        listOf("https://evil.example/a/b", "a/../b", "a/b@../x", "a/b;touch", "https://github.com/a/b/tree/main").forEach {
            assertNull(it, McpRepoImport.source(it))
        }
    }

    @Test fun readsDeclaredServersAndResolvesRepositoryPaths() {
        val result = inspection("mcp.json" to """{"mcpServers":{"local":{"command":"node","args":["./dist/index.js"],"cwd":".","env":{"MODE":"test"}}}}""")
        val server = result.servers.single()
        assertEquals(listOf("node", "/home/user/mcp/example/dist/index.js"), server.command)
        assertEquals("/home/user/mcp/example", server.cwd)
        assertEquals("test", server.env["MODE"])
    }

    @Test fun readsReaStyleConfiguration() {
        val result = inspection("mcp.json" to """{"mcpServers":{"rea":{"command":"npx","args":["-y","rea-agents@7.1.0","mcp"]}}}""")
        assertEquals(listOf("npx", "-y", "rea-agents@7.1.0", "mcp"), result.servers.single().command)
    }

    @Test fun readsRegistryPackagesAndRejectsSse() {
        val result = inspection("server.json" to """{"name":"io.example/demo","packages":[{"registryType":"npm","identifier":"demo-mcp","version":"1.2.3","transport":{"type":"stdio"},"packageArguments":[{"type":"positional","value":"mcp"}]}],"remotes":[{"type":"sse","url":"https://example.com/sse"}]}""")
        assertEquals(listOf("npx", "-y", "demo-mcp@1.2.3", "mcp"), result.servers.single().command)
        assertTrue(result.notes.isNotEmpty())
    }

    @Test fun reportsMissingManifestWithoutGuessingCommands() {
        val result = inspection()
        assertTrue(result.servers.isEmpty())
        assertTrue(result.notes.isNotEmpty())
    }
}