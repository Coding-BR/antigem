package ai.antigem.data.jarvis

/** Wake-phrase matching is independent of the recognition service and its result order. */
internal object JarvisWakePhrases {
    private val aliases = mapOf("jarvis" to listOf("jarvis", "járvis", "jervis", "jérvis", "jarvas", "jarves", "jarvys", "javis", "jarviss", "jarvi"))
    private fun normalize(s: String) = s.lowercase()
        .replace(Regex("[^\\p{L}0-9' ]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun phrases(raw: String) = raw.split(',', '|').map(::normalize)
        .filter { it.isNotBlank() }.ifEmpty { listOf("hey jarvis") }

    private fun variants(phrase: String): List<String> {
        val greetings = listOf("hey", "hei", "ei", "oi", "olá", "ola")
        val bases = if (phrase.startsWith("hey ")) greetings.map { it + " " + phrase.substringAfter(' ') } else listOf(phrase)
        return bases.flatMap { base ->
            val result = mutableListOf(base)
            aliases.forEach { (name, forms) -> if (base.contains(name)) forms.forEach { result += base.replace(name, it) } }
            result
        }.distinct()
    }

    private fun names(raw: String) = phrases(raw).flatMap { variants(it.substringAfterLast(' ')) }.distinct()

    /** Recognition hints are suggestions for Android speech services that support biasing. */
    fun recognitionHints(raw: String, includeName: Boolean = false): List<String> {
        val configured = phrases(raw)
        val hints = configured.flatMap { phrase ->
            if (phrase.startsWith("hey ")) {
                val name = phrase.substringAfter(' ')
                listOf(phrase, "ei " + name, "oi " + name, "olá " + name)
            } else listOf(phrase)
        } + if (includeName) configured.map { it.substringAfterLast(' ') } else emptyList()
        return hints.distinct().take(12)
    }

    fun regex(raw: String, matchName: Boolean, allowIsolatedName: Boolean = false): Regex {
        val candidates = (phrases(raw).flatMap(::variants) + if (matchName) names(raw) else emptyList()).distinct()
        val alternatives = candidates.sortedByDescending { it.length }.joinToString("|") { phrase ->
            phrase.split(' ').joinToString("[\\s,.!?]+") { Regex.escape(it) }
        }
        // Portuguese recognizers sometimes render the initial "ei" as a single vowel.
        val portugueseStart = phrases(raw).filter { it.startsWith("hey ") }.flatMap { names(it) }
            .distinct().joinToString("|") { Regex.escape(it) }
        val phonetic = if (portugueseStart.isNotEmpty()) {
            "|^\\s*(?:e|é|ê|aí)[\\s,.!?]+(?:" + portugueseStart + ")(?![\\p{L}0-9])"
        } else ""
        val isolated = if (allowIsolatedName) {
            val nameVariants = names(raw).joinToString("|") { Regex.escape(it) }
            "|^\\s*(?:" + nameVariants + ")[\\s,.!?]*$"
        } else ""
        return Regex("(?<![\\p{L}0-9])(?:" + alternatives + ")(?![\\p{L}0-9])" + phonetic + isolated, RegexOption.IGNORE_CASE)
    }

    fun mentionsName(raw: String, text: String): Boolean {
        val normalized = normalize(text)
        return names(raw).any { Regex("(^| )" + Regex.escape(it) + "( |$)").containsMatchIn(normalized) }
    }

    fun firstMatch(candidates: List<String>, pattern: Regex): String? =
        candidates.firstOrNull { pattern.containsMatchIn(it) }
}
