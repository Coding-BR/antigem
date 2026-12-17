package ai.antigem.data.jarvis

import java.text.Normalizer

internal data class JarvisWakeConfig(val phrase: String, val mode: String, val languageTag: String) {
    val accepted: Set<String> by lazy {
        val configured = JarvisWakePhrases.configured(phrase)
        val names = configured.map { it.substringAfterLast(' ') }
        val phrases = configured.flatMap {
            if (it == "hey jarvis" && languageTag.substringBefore('-').equals("pt", ignoreCase = true)) {
                listOf("ei jarvis", it)
            } else listOf(it)
        }
        when (mode) {
            "name" -> names
            "short" -> phrases + names
            else -> phrases
        }.toSet()
    }
    val example: String? get() = accepted.firstOrNull()

    /** Android recognizers may omit confidence or return -1 to indicate that it is unavailable. */
    fun matchesFinal(text: String, confidence: Float?): Boolean =
        (confidence == null || confidence == -1f || confidence in 0.8f..1.0f) &&
            JarvisWakePhrases.normalize(text) in accepted
}

internal object JarvisWakePhrases {
    private val separators = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    fun normalize(text: String): String =
        separators.replace(Normalizer.normalize(text.lowercase(), Normalizer.Form.NFC), " ").trim()

    fun configured(raw: String): List<String> = raw.split(',', '|').map(::normalize).filter { it.isNotEmpty() }

    fun mentionsName(raw: String, text: String): Boolean {
        val words = normalize(text).split(' ').toSet()
        return configured(raw).any { it.substringAfterLast(' ') in words }
    }
}
