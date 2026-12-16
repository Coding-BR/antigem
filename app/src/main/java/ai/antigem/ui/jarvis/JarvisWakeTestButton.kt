package ai.antigem.ui.jarvis

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.antigem.R
import ai.antigem.data.jarvis.AndroidWakeRecognizer
import ai.antigem.data.jarvis.JarvisController
import ai.antigem.data.jarvis.JarvisLanguage
import ai.antigem.data.jarvis.JarvisPreferences
import ai.antigem.data.jarvis.JarvisWakePhrases
import kotlinx.coroutines.delay

/** A short, local-only microphone check. Recognized text stays on this screen. */
@Composable
internal fun JarvisWakeTestButton() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val recognizer = remember(context.applicationContext) {
        AndroidWakeRecognizer(context.applicationContext, allowSystemFallback = false) {
            JarvisLanguage.recognitionTag()
        }
    }
    val language by JarvisPreferences.sttLanguage.state.collectAsState()
    val phrase by JarvisPreferences.wakePhrase.state.collectAsState()
    val example = phrase.substringBefore(',').trim().ifBlank { "hey jarvis" }
    val spokenExample = if (JarvisLanguage.recognitionTag().startsWith("pt", ignoreCase = true) &&
        example.equals("hey jarvis", ignoreCase = true)) "Ei Jarvis" else example
    var testing by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    var heard by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun stopTest() {
        if (!testing) return
        testing = false
        recognizer.stop()
        JarvisController.endWakeTest()
    }

    fun startTest() {
        if (testing) return
        heard = ""
        error = null
        if (!JarvisController.beginWakeTest()) {
            status = R.string.jarvis_wake_test_busy
            return
        }
        testing = true
        status = R.string.jarvis_wake_test_listening
        val mode = JarvisPreferences.wakeMatch.value
        val pattern = JarvisWakePhrases.regex(phrase, mode == "name", mode == "short")
        recognizer.start(
            onCandidates = { candidates, final ->
                if (testing) {
                    val match = JarvisWakePhrases.firstMatch(candidates, pattern)
                    heard = (match ?: candidates.firstOrNull().orEmpty()).take(120)
                    if (match != null) {
                        status = R.string.jarvis_wake_test_matched
                        stopTest()
                    } else if (final && heard.isNotBlank()) {
                        status = R.string.jarvis_wake_test_mismatch
                        stopTest()
                    }
                }
            },
            onFailure = {
                if (testing) {
                    error = it
                    status = 0
                    stopTest()
                }
            },
            onFallback = {}
        )
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startTest() else status = R.string.jarvis_wake_test_permission
    }

    DisposableEffect(owner, recognizer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                if (testing) status = R.string.jarvis_wake_test_stopped
                stopTest()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            stopTest()
        }
    }
    LaunchedEffect(testing) {
        if (testing) {
            delay(12_000)
            if (testing) {
                status = R.string.jarvis_wake_test_timeout
                stopTest()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.jarvis_wake_test_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.jarvis_wake_test_language, JarvisLanguage.recognitionTag()),
            style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("auto" to "Auto", "pt-BR" to "Português (Brasil)", "en-US" to "English").forEach { (tag, label) ->
                FilterChip(selected = language.equals(tag, ignoreCase = true), enabled = !testing,
                    onClick = { JarvisPreferences.sttLanguage.set(tag) }, label = { Text(label) })
            }
        }
        Text(stringResource(R.string.jarvis_wake_test_instructions, spokenExample),
            style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = {
            if (testing) {
                status = R.string.jarvis_wake_test_stopped
                stopTest()
            } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startTest()
            } else {
                permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) {
            Text(stringResource(if (testing) R.string.jarvis_wake_test_stop else R.string.jarvis_wake_test_start))
        }
        if (status != 0) Text(stringResource(status), style = MaterialTheme.typography.bodySmall)
        if (heard.isNotBlank()) Text(stringResource(R.string.jarvis_wake_test_heard, heard),
            style = MaterialTheme.typography.bodySmall)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}
