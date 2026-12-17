package ai.antigem.data.jarvis

/** Acoustic spellings in the bundled English Vosk model for supported wake phrases. */
internal class JarvisLocalWakePolicy private constructor(private val forms: Set<String>) {
    val grammar: List<String> = forms.toList() + "[unk]"

    fun acceptsCandidate(text: String, nameConfidence: Double, nameSeconds: Double): Boolean =
        text in forms && nameConfidence in 0.85..1.0 && nameSeconds in 0.25..1.6

    data class Hypothesis(val text: String, val score: Double)

    /**
     * Decode the same audio with the full vocabulary to catch sounds the small grammar forced into a wake phrase.
     * The isolated name must be the best result. With a greeting, a nearly tied second result also accounts for
     * accents whose greeting or name was split into other words by the English model.
     */
    fun confirms(candidate: String, best: Hypothesis, alternate: Hypothesis?): Boolean {
        fun sameForm(text: String) = text in forms && (' ' in text) == (' ' in candidate)
        if (sameForm(best.text)) return true
        return ' ' in candidate && alternate != null && sameForm(alternate.text) &&
            best.score - alternate.score in 0.0..1.5
    }

    companion object {
        private val portugueseGreeting = setOf("a jarvis", "hey jarvis", "he jarvis", "hei jarvis")
        private val modelForms = mapOf(
            "jarvis" to setOf("jarvis"),
            "hey jarvis" to setOf("hey jarvis", "he jarvis"),
            "hi jarvis" to setOf("hi jarvis"),
            "ei jarvis" to portugueseGreeting,
            "hei jarvis" to portugueseGreeting
        )

        fun forPhrases(phrases: Set<String>): JarvisLocalWakePolicy? {
            if (phrases.isEmpty() || phrases.any { it !in modelForms }) return null
            return JarvisLocalWakePolicy(phrases.flatMap { modelForms.getValue(it) }.toSet())
        }
    }
}
