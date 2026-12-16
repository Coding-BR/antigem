package ai.antigem.data.jarvis

import java.util.Locale

/** Resolves the Jarvis recognition language independently of the app's interface language. */
object JarvisLanguage {
    fun resolveTag(preference: String, deviceLocale: Locale = Locale.getDefault()): String {
        val requested = preference.trim()
        val locale = if (requested.isEmpty() || requested.equals("auto", ignoreCase = true)) {
            deviceLocale
        } else {
            Locale.forLanguageTag(requested.replace('_', '-'))
        }
        return if (locale.language.isBlank() || locale.language == "und") "en-US" else locale.toLanguageTag()
    }

    fun recognitionTag(): String = resolveTag(JarvisPreferences.sttLanguage.value)
}
