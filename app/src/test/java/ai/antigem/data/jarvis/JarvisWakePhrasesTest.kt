package ai.antigem.data.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisWakePhrasesTest {
    @Test fun recognizesBrazilianGreetingsAndCommonTranscriptions() {
        val p = JarvisWakePhrases.regex("hey jarvis", false)
        assertTrue(p.containsMatchIn("Ei Jervis, abra o projeto"))
        assertTrue(p.containsMatchIn("Oi, Jarvis!"))
        assertTrue(p.containsMatchIn("Ei, Járvis!"))
        assertTrue(p.containsMatchIn("Hey Jarvis"))
        assertFalse(p.containsMatchIn("Jarvis"))
        assertFalse(p.containsMatchIn("Oi Jarvison"))
    }

    @Test fun respectsCustomPhraseAndNameSetting() {
        val p = JarvisWakePhrases.regex("olá assistente", true)
        assertTrue(p.containsMatchIn("assistente, ajude"))
        assertFalse(p.containsMatchIn("Olá assistentes"))
        assertTrue(JarvisWakePhrases.mentionsName("hey jarvis", "Jarvis, ajude"))
    }

    @Test fun selectsMatchingAlternative() {
        val p = JarvisWakePhrases.regex("hey jarvis", false)
        assertEquals("Ei Jarvis", JarvisWakePhrases.firstMatch(listOf("Ei jardins", "Ei Jarvis"), p))
    }
}
