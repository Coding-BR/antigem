package ai.antigem.ui.codex

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import ai.antigem.data.agent.codex.McpRepoImport
import ai.antigem.i18n.L
import kotlinx.coroutines.launch

/** Preview a checkout and its declared MCP servers before changing Codex's configuration. */
@Composable
internal fun CodexGithubMcpDialog(onDismiss: () -> Unit, onSelect: (McpRepoImport.Server) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf("") }
    var inspection by remember { mutableStateOf<McpRepoImport.Inspection?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmPrepare by remember { mutableStateOf(false) }
    var confirmRuntime by remember { mutableStateOf<String?>(null) }
    var prepared by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var log by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(L.codex.mcp.importFromGithub) },
        text = {
            Column(Modifier.heightIn(max = 530.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(L.codex.mcp.githubRepoHint, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(source, { source = it; inspection = null; prepared = false; error = null; log = "" },
                    label = { Text("GitHub") }, placeholder = { Text("owner/repo") }, singleLine = true,
                    enabled = !busy, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    busy = true; error = null; inspection = null; prepared = false; log = ""
                    scope.launch {
                        McpRepoImport.inspect(context, source).onSuccess { inspection = it }
                            .onFailure { error = it.message ?: L.common.failed }
                        busy = false
                    }
                }, enabled = !busy && McpRepoImport.source(source) != null) { Text(L.codex.mcp.inspectRepository) }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                inspection?.let { info ->
                    Text(info.root, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Text(info.commit.take(12), style = MaterialTheme.typography.labelSmall)
                    info.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (info.canInstallRuntime) info.missingRuntimes.forEach { kind ->
                        OutlinedButton(onClick = { confirmRuntime = kind }, enabled = !busy) {
                            Text(if (kind == "node") "Install Node.js / npm" else "Install uv / uvx")
                        }
                    }
                    if (info.prepare.isNotEmpty()) {
                        OutlinedButton(onClick = { confirmPrepare = true }, enabled = !busy && !prepared && info.missingRuntimes.isEmpty()) {
                            Text(if (prepared) L.codex.mcp.repositoryPrepared else L.codex.mcp.prepareRepository)
                        }
                    }
                    if (log.isNotBlank()) Text(log, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    info.servers.forEach { server ->
                        HorizontalDivider()
                        Text(server.name, style = MaterialTheme.typography.titleSmall)
                        Text(if (server.url.isNotBlank()) server.url else server.command.joinToString(" "),
                            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        if (server.env.isNotEmpty()) Text("ENV: " + server.env.keys.joinToString(), style = MaterialTheme.typography.bodySmall)
                        if (server.headers.isNotEmpty()) Text("Headers: " + server.headers.keys.joinToString(), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { onSelect(server) }, enabled = !busy && info.missingRuntimes.isEmpty()) { Text(L.codex.mcp.reviewServer) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(L.common.close) } }
    )
    confirmRuntime?.let { kind ->
        AlertDialog(
            onDismissRequest = { confirmRuntime = null },
            title = { Text(L.codex.mcp.prepareRepository) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(L.codex.mcp.prepareRepositoryWarning)
                    Text(McpRepoImport.runtimePlan(kind).joinToString("\n"), fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                Button(onClick = {
                    confirmRuntime = null; busy = true; error = null
                    scope.launch {
                        McpRepoImport.installRuntime(context, kind).onSuccess {
                            McpRepoImport.inspect(context, source).onSuccess { inspection = it }
                                .onFailure { error = it.message ?: L.common.failed }
                        }.onFailure { error = it.message ?: L.common.failed }
                        busy = false
                    }
                }) { Text(L.common.continueText) }
            },
            dismissButton = { TextButton(onClick = { confirmRuntime = null }) { Text(L.common.cancel) } }
        )
    }
    if (confirmPrepare) {
        val info = inspection
        if (info != null) AlertDialog(
            onDismissRequest = { confirmPrepare = false },
            title = { Text(L.codex.mcp.prepareRepository) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(L.codex.mcp.prepareRepositoryWarning)
                    Text(info.prepare.joinToString("\n"), fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                Button(onClick = {
                    confirmPrepare = false; busy = true; error = null
                    scope.launch {
                        McpRepoImport.prepare(context, info).onSuccess { prepared = true; log = it }
                            .onFailure { error = it.message ?: L.common.failed }
                        busy = false
                    }
                }) { Text(L.common.continueText) }
            },
            dismissButton = { TextButton(onClick = { confirmPrepare = false }) { Text(L.common.cancel) } }
        )
    }
}