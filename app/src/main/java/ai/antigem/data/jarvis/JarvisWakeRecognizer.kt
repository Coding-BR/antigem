package ai.antigem.data.jarvis

import android.content.Context
import android.util.Log
import java.util.concurrent.atomic.AtomicLong

/** Use the silent local detector for Jarvis; retain Android recognition for custom phrases. */
internal class JarvisWakeRecognizer(
    context: Context,
    private val allowSystemFallback: Boolean = true,
    private val language: () -> String
) {
    private val local = LocalJarvisWakeRecognizer(context)
    private val android = AndroidWakeRecognizer(context, allowSystemFallback, language)
    private val generation = AtomicLong()
    @Volatile private var localFailed = false

    @Synchronized
    fun start(
        onCandidates: (List<String>, Boolean) -> Unit,
        onFailure: (String) -> Unit,
        onFallback: () -> Unit
    ) {
        val id = generation.incrementAndGet()
        val phrase = JarvisPreferences.wakePhrase.value
        val mode = JarvisPreferences.wakeMatch.value
        fun legacy() {
            if (generation.get() != id) return
            onFallback()
            android.start(
                onCandidates = { words, final -> if (generation.get() == id) onCandidates(words, final) },
                onFailure = { error -> if (generation.get() == id) onFailure(error) },
                onFallback = {}
            )
        }
        if (!localFailed && JarvisLocalWakePolicy.supports(phrase, mode)) {
            local.start(phrase, mode,
                onMatch = { if (generation.get() == id) onCandidates(listOf(it), true) },
                onFailure = {
                    if (generation.get() == id) {
                        Log.w("JarvisWake", "Local wake detector unavailable: $it")
                        localFailed = true
                        legacy()
                    }
                })
        } else legacy()
    }

    @Synchronized
    fun stop() {
        generation.incrementAndGet()
        local.stop()
        android.stop()
    }
}
