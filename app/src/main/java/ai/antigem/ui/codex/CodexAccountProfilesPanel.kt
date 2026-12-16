package ai.antigem.ui.codex

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import ai.antigem.data.agent.codex.CodexBridgeClient
import ai.antigem.data.agent.codex.CodexChatBackend
import ai.antigem.ui.claude.ClaudeCard
import kotlinx.coroutines.launch

@Composable
private fun profileText(key: String): String {
    val portuguese = LocalConfiguration.current.locales[0].language == "pt"
    return when (key) {
        "codex_account_profiles" -> if (portuguese) "Perfis de conta do Codex" else "Codex account profiles"
        "codex_accounts_retry" -> if (portuguese) "Tentar novamente" else "Retry"
        "codex_account_active" -> if (portuguese) "Ativa" else "Active"
        "codex_account_switch" -> if (portuguese) "Alternar" else "Switch"
        "codex_account_add" -> if (portuguese) "Adicionar conta" else "Add account"
        "codex_account_name" -> if (portuguese) "Nome do perfil" else "Profile name"
        "codex_account_switch_warning" -> if (portuguese) "A troca reinicia o Codex e encerra as respostas em andamento. Após adicionar um perfil, entre com o ChatGPT." else "Switching restarts Codex and ends its running turns. Sign in with ChatGPT after adding a profile."
        "codex_accounts_cancel" -> if (portuguese) "Cancelar" else "Cancel"
        else -> key
    }
}

private class ProfilePanelState(private val backend: CodexChatBackend) {
    var profiles by mutableStateOf<CodexBridgeClient.AccountProfiles?>(null)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var adding by mutableStateOf(false)
    var label by mutableStateOf("")
    var target by mutableStateOf<String?>(null)

    suspend fun load() {
        busy = true
        try {
            profiles = backend.client.accountProfiles().getOrThrow()
            error = null
        } catch (e: Exception) {
            error = e.message ?: "Could not load accounts"
        } finally { busy = false }
    }

    suspend fun switchTo(id: String) {
        busy = true
        try {
            profiles = backend.client.activateAccountProfile(id).getOrThrow()
            error = null
            backend.accountProfileChanged()
        } catch (e: Exception) {
            error = e.message ?: "Could not switch accounts"
        } finally { busy = false }
    }

    suspend fun add() {
        busy = true
        try {
            val id = backend.client.createAccountProfile(label.trim()).getOrThrow()
            profiles = backend.client.accountProfiles().getOrThrow()
            switchTo(id)
        } catch (e: Exception) {
            error = e.message ?: "Could not create account"
        } finally { busy = false }
    }
}

@Composable
fun CodexAccountProfilesPanel(backend: CodexChatBackend) {
    val scope = rememberCoroutineScope()
    val state = remember(backend) { ProfilePanelState(backend) }
    LaunchedEffect(state) { state.load() }
    ClaudeCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(profileText("codex_account_profiles"))
            if (state.busy) CircularProgressIndicator()
            state.error?.let {
                Text(it)
                TextButton(onClick = { scope.launch { state.load() } }, enabled = !state.busy) {
                    Text(profileText("codex_accounts_retry"))
                }
            }
            state.profiles?.let { current ->
                current.profiles.forEach { profile ->
                    Row {
                        Text(profile.label, Modifier.weight(1f))
                        if (current.active == profile.id) Text(profileText("codex_account_active"))
                        else TextButton(onClick = { state.target = profile.id }, enabled = !state.busy) {
                            Text(profileText("codex_account_switch"))
                        }
                    }
                }
                OutlinedButton(onClick = { state.label = ""; state.adding = true }, enabled = !state.busy) {
                    Text(profileText("codex_account_add"))
                }
            }
        }
    }
    if (state.adding) AlertDialog(
        onDismissRequest = { state.adding = false },
        title = { Text(profileText("codex_account_add")) },
        text = {
            Column {
                OutlinedTextField(value = state.label, onValueChange = { state.label = it.take(60) },
                    label = { Text(profileText("codex_account_name")) }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                Text(profileText("codex_account_switch_warning"))
            }
        },
        confirmButton = {
            Button(enabled = state.label.isNotBlank(), onClick = {
                state.adding = false
                scope.launch { state.add() }
            }) { Text(profileText("codex_account_add")) }
        },
        dismissButton = { TextButton(onClick = { state.adding = false }) { Text(profileText("codex_accounts_cancel")) } }
    )
    state.target?.let { id ->
        AlertDialog(
            onDismissRequest = { state.target = null },
            title = { Text(profileText("codex_account_switch")) },
            text = { Text(profileText("codex_account_switch_warning")) },
            confirmButton = {
                Button(onClick = { state.target = null; scope.launch { state.switchTo(id) } }) {
                    Text(profileText("codex_account_switch"))
                }
            },
            dismissButton = { TextButton(onClick = { state.target = null }) { Text(profileText("codex_accounts_cancel")) } }
        )
    }
}
