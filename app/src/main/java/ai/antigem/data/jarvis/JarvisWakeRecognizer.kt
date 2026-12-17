package ai.antigem.data.jarvis

import android.content.Context
import android.util.Log
import java.util.concurrent.atomic.AtomicLong

/** Local detection for supported phrases, finalized Android speech recognition for other names. */
internal class JarvisWakeRecognizer(context: Context, allowSystemFallback: Boolean = true) {
    private val local = LocalJarvisWakeRecognizer(context)
    private val android = AndroidWakeRecognizer(context, allowSystemFallback)
    private val generation = AtomicLong()

    @Synchronized
    fun start(
        config: JarvisWakeConfig,
        onMatch: () -> Unit,
        onFailure: (String) -> Unit,
        onFallback: () -> Unit,
        onRejected: (String) -> Unit = {}
    ) {
        val id = generation.incrementAndGet()
        fun legacy() {
            synchronized(this) {
                if (generation.get() != id) return
                android.start(
                    language = config.languageTag,
                    matches = config::matchesFinal,
                    onMatch = { if (generation.get() == id) onMatch() },
                    onRejected = { if (generation.get() == id) onRejected(it) },
                    onFailure = { if (generation.get() == id) onFailure(it) }
                )
            }
            if (generation.get() == id) onFallback()
        }
        val policy = JarvisLocalWakePolicy.forPhrases(config.accepted)
        if (policy != null) {
            local.start(policy,
                onMatch = { if (generation.get() == id) onMatch() },
                onFailure = {
                    if (generation.get() == id) {
                        Log.w("JarvisWake", "Local wake detector unavailable: $it")
                        legacy()
                    }
                })
        } else if (config.accepted.isNotEmpty()) {
            legacy()
        }
    }

    @Synchronized
    fun stop() {
        generation.incrementAndGet()
        local.stop()
        android.stop()
    }
}
