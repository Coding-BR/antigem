package ai.antigem.data.jarvis

/** Maps the English wake model's output to the user's configured phrase. */
internal object JarvisLocalWakePolicy {
    private val defaultPhrases = setOf("hey jarvis", "hi jarvis", "hei jarvis", "ei jarvis")
    private val greetings = setOf("hey jarvis", "hi jarvis", "a jarvis")

    fun supports(phrase: String, mode: String): Boolean =
        phrase.trim().lowercase() in defaultPhrases && mode in setOf("phrase", "short", "name")

    fun candidate(text: String, phrase: String, mode: String): String? {
        val normalized = text.trim().lowercase().replace(Regex("\\s+"), " ")
        return when {
            normalized in greetings -> phrase.trim()
            normalized == "jarvis" && mode in setOf("short", "name") -> "jarvis"
            else -> null
        }
    }

    fun grammar(mode: String): String = if (mode in setOf("short", "name")) {
        "[\"hey jarvis\",\"hi jarvis\",\"a jarvis\",\"jarvis\",\"[unk]\"]"
    } else {
        "[\"hey jarvis\",\"hi jarvis\",\"a jarvis\",\"[unk]\"]"
    }

    /** Ignore transient partial hypotheses. A final result may use its word confidence instead. */
    class Stability(private val durationMs: Long = 250) {
        private var previous: String? = null
        private var since = 0L

        fun update(candidate: String?, now: Long): Boolean {
            if (candidate == null || candidate != previous) {
                previous = candidate
                since = now
                return false
            }
            return now - since >= durationMs
        }
    }
}
