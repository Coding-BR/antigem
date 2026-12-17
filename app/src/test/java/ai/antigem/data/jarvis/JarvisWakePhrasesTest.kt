package ai.antigem.data.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisWakePhrasesTest {
    @Test fun portugueseDefaultAcceptsTheGreetingAndOnlyAllowsIsolatedNamesInTheChosenMode() {
        val phrase = JarvisWakeConfig("hey jarvis", "phrase", "pt-BR")
        assertEquals("ei jarvis", phrase.example)
        assertTrue(phrase.matchesFinal("Ei, Jarvis!", 0.95f))
        assertFalse(phrase.matchesFinal("Jarvis!", 0.95f))
        assertFalse(phrase.matchesFinal("Ei, Jervis!", 0.95f))

        val short = phrase.copy(mode = "short")
        assertTrue(short.matchesFinal("Jarvis.", null))
        assertFalse(short.matchesFinal("Jarvis é um personagem.", null))
        assertFalse(short.matchesFinal("Eu falei com Jarvis.", null))
        assertFalse(short.matchesFinal("Ei Jarvis, abra a calculadora.", null))
    }

    @Test fun customNamesReplaceTheDefaultAndRequireTheWholeUtterance() {
        val names = JarvisWakeConfig("Olá Nova, Ei Lúcia", "name", "pt-BR")
        assertTrue(names.matchesFinal("NOVA!", null))
        assertTrue(names.matchesFinal("Lu\u0301cia", -1f))
        assertFalse(names.matchesFinal("Oi Nova", null))
        assertFalse(names.matchesFinal("Jarvis", null))
        assertFalse(JarvisWakeConfig(" ", "short", "pt-BR").matchesFinal("Jarvis", null))
        assertTrue(JarvisWakePhrases.mentionsName("Olá Nova", "Nova, ajude."))
    }

    @Test fun aLowConfidenceFinalResultCannotTriggerTheAndroidFallback() {
        val config = JarvisWakeConfig("Nova", "phrase", "pt-BR")
        assertTrue(config.matchesFinal("Nova", 0.9f))
        assertFalse(config.matchesFinal("Nova", 0.6f))
        assertFalse(config.matchesFinal("Nova", Float.NaN))
        assertFalse(config.matchesFinal("Novamente", 1f))
    }
}
