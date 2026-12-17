package ai.antigem.data.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisLocalWakePolicyTest {
    @Test fun selectsLocalDetectorOnlyForSupportedPhrases() {
        assertTrue(JarvisLocalWakePolicy.supports("Ei Jarvis", "short"))
        assertTrue(JarvisLocalWakePolicy.supports("hey jarvis", "phrase"))
        assertFalse(JarvisLocalWakePolicy.supports("Olá assistente", "phrase"))
        assertFalse(JarvisLocalWakePolicy.supports("hey jarvis", "push"))
    }

    @Test fun acceptsOnlyConfiguredWakeForms() {
        assertEquals("Ei Jarvis", JarvisLocalWakePolicy.candidate("hey jarvis", "Ei Jarvis", "phrase"))
        assertNull(JarvisLocalWakePolicy.candidate("jarvis", "hey jarvis", "phrase"))
        assertEquals("jarvis", JarvisLocalWakePolicy.candidate("jarvis", "hey jarvis", "short"))
        assertNull(JarvisLocalWakePolicy.candidate("[unk] jarvis", "hey jarvis", "short"))
        assertNull(JarvisLocalWakePolicy.candidate("[unk]", "hey jarvis", "short"))
    }

    @Test fun requiresStablePartialAndResetsOnChanges() {
        val stability = JarvisLocalWakePolicy.Stability(250)
        assertFalse(stability.update("hey jarvis", 100))
        assertFalse(stability.update("hey jarvis", 300))
        assertTrue(stability.update("hey jarvis", 350))
        assertFalse(stability.update(null, 400))
        assertFalse(stability.update("hey jarvis", 500))
        assertFalse(stability.update("jarvis", 800))
        assertTrue(stability.update("jarvis", 1050))
    }
}
