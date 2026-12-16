package ai.antigem.ui.settings

import ai.antigem.data.local.LocalServerManager
import ai.antigem.data.local.LocalTerminalManager
import ai.antigem.data.local.chroot.ChrootInstall
import ai.antigem.data.local.chroot.ChrootManager
import ai.antigem.data.local.chroot.DroidspacesManager
import ai.antigem.i18n.L
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Select an existing container without taking ownership of its root filesystem. */
@Composable
fun DroidspacesCard(cardBg: Color, cardBorder: BorderStroke, onOpenTerminal: () -> Unit, onSelected: (ChrootInstall) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val discovery by DroidspacesManager.discovery.collectAsState()
    val activePath by ChrootManager.activePath.collectAsState()
    var connect by remember { mutableStateOf<DroidspacesManager.Container?>(null) }
    var start by remember { mutableStateOf<DroidspacesManager.Container?>(null) }
    var user by remember { mutableStateOf("ubuntu") }
    var busy by remember { mutableStateOf(false) }
    var shareFolders by remember { mutableStateOf(true) }
    var terminalOnly by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    fun showContainerDialog(container: DroidspacesManager.Container, terminal: Boolean) {
        scope.launch {
            busy = true
            try {
                user = DroidspacesManager.selected(context)?.takeIf { it.name == container.name }?.user
                    ?: DroidspacesManager.defaultUser(context, container.name)
                terminalOnly = terminal
                connect = container
            } catch (e: Exception) {
                message = e.message ?: e.toString()
            } finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { DroidspacesManager.refresh(context) }

    SearchableSetting(SettingsSection.SERVERS, L.settings.droidspacesCard.title, keywords = "linux containers root runtime") {
        Card(Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(L.settings.droidspacesCard.title)
                Text(L.settings.droidspacesCard.description)
                if (discovery.loading || busy) CircularProgressIndicator()
                discovery.error?.let { Text(it) }
                message?.let { Text(it) }
                if (discovery.loaded && discovery.error == null && discovery.containers.isEmpty()) {
                    Text(L.settings.droidspacesCard.noContainers)
                }
                discovery.containers.forEach { container ->
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(container.name + if (activePath == "droidspaces:${container.name}") " · " + L.settings.droidspacesCard.selected else "")
                            Text((if (container.running) L.settings.droidspacesCard.running else L.settings.droidspacesCard.stopped) +
                                " · " + container.network.ifBlank { "?" })
                        }
                        if (!container.running) {
                            Column {
                                OutlinedButton(enabled = !busy, onClick = {
                                    busy = true
                                    message = null
                                    scope.launch {
                                        try {
                                            val r = DroidspacesManager.startConfigured(context, container.name)
                                            message = if (r.ok) null else r.message()
                                            DroidspacesManager.refresh(context)
                                        } finally { busy = false }
                                    }
                                }) { Text(L.common.start) }
                                TextButton(enabled = !busy, onClick = { start = container }) {
                                    Text(L.settings.droidspacesCard.startHost)
                                }
                            }
                        } else {
                            OutlinedButton(enabled = !busy, onClick = { showContainerDialog(container, false) }) {
                                Text(L.settings.droidspacesCard.connect)
                            }
                        }
                    }
                    if (container.running) {
                        TextButton(enabled = !busy, onClick = { showContainerDialog(container, true) }) {
                            Text(L.common.terminal)
                        }
                    }
                    if (container.running && !container.network.equals("host", ignoreCase = true)) {
                        Text(L.settings.droidspacesCard.hostRequired)
                    }
                }
                TextButton(enabled = !busy && !discovery.loading, onClick = {
                    message = null
                    scope.launch { DroidspacesManager.refresh(context) }
                }, modifier = Modifier.searchableSetting(SettingsSection.SERVERS, L.settings.droidspacesCard.refresh, keywords = "scan discover list")) {
                    Text(L.settings.droidspacesCard.refresh)
                }
            }
        }
    }

    start?.let { container ->
        AlertDialog(onDismissRequest = { start = null },
            title = { Text(L.settings.droidspacesCard.startHost) },
            text = {
                Column {
                    Text(L.settings.droidspacesCard.hostWarning)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = shareFolders, onCheckedChange = { shareFolders = it })
                        Text(L.settings.droidspacesCard.shareFolders)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    start = null; busy = true; message = null
                    scope.launch {
                        try {
                            val r = DroidspacesManager.startHost(context, container.name, shareFolders)
                            message = if (r.ok) null else r.message()
                            DroidspacesManager.refresh(context)
                        } finally { busy = false }
                    }
                }) { Text(L.common.ok) }
            }, dismissButton = { TextButton(onClick = { start = null }) { Text(L.common.cancel) } })
    }
    connect?.let { container ->
        AlertDialog(onDismissRequest = { connect = null },
            title = { Text(if (terminalOnly) L.common.terminal else L.settings.droidspacesCard.connect) },
            text = {
                Column {
                    if (!terminalOnly) Text(L.settings.droidspacesCard.connectWarning)
                    if (user == "root") Text(L.settings.droidspacesCard.rootWarning)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = user, onValueChange = { user = it.trim() }, singleLine = true,
                        label = { Text(L.settings.droidspacesCard.linuxUser) })
                }
            },
            confirmButton = {
                TextButton(enabled = DroidspacesManager.validUser(user), onClick = {
                    connect = null; busy = true; message = null
                    scope.launch {
                        try {
                            val checked = DroidspacesManager.checkUser(context, container.name, user)
                            if (!checked.ok) { message = checked.message(); return@launch }
                            if (terminalOnly) {
                                val line = ChrootManager.ctlLine(context, listOf("exec", "--root", "droidspaces:" + container.name,
                                    "--user", user, "--term", "xterm-256color", "--interactive"))
                                LocalTerminalManager.createNewSession(context, sessionTitle = container.name,
                                    rawShellArgs = arrayOf("sh", "-c", "exec su -c '$line'"))
                                onOpenTerminal()
                                return@launch
                            }
                            val install = DroidspacesManager.install(container, user)
                            LocalServerManager.stopServerCompletely()
                            ChrootManager.activate(context, install)
                            onSelected(install)
                        } catch (e: Exception) { message = e.message ?: e.toString() }
                        finally { busy = false }
                    }
                }) { Text(L.common.ok) }
            }, dismissButton = { TextButton(onClick = { connect = null }) { Text(L.common.cancel) } })
    }
}
