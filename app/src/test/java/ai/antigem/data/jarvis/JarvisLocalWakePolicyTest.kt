package ai.antigem.data.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisLocalWakePolicyTest {
    private val policy = requireNotNull(JarvisLocalWakePolicy.forPhrases(setOf("ei jarvis", "jarvis")))

    @Test fun selectsLocalDecoderOnlyWhenItSupportsEveryConfiguredPhrase() {
        assertNotNull(JarvisLocalWakePolicy.forPhrases(setOf("jarvis")))
        assertNull(JarvisLocalWakePolicy.forPhrases(setOf("jarvis", "olá nova")))
        assertNull(JarvisLocalWakePolicy.forPhrases(emptySet()))
    }

    @Test fun rejectsShortSoundsAndWordsAroundTheWakeName() {
        assertTrue(policy.acceptsCandidate("a jarvis", 0.99, 0.6))
        assertFalse(policy.acceptsCandidate("jarvis", 0.99, 0.06))
        assertFalse(policy.acceptsCandidate("jarvis", 0.50, 0.6))
        assertFalse(policy.acceptsCandidate("[unk] jarvis", 0.99, 0.6))
        assertFalse(policy.acceptsCandidate("jarvis [unk]", 0.99, 0.6))
        assertFalse(policy.acceptsCandidate("hi jarvis", 0.99, 0.6))
    }

    @Test fun isolatedNameMustAlsoWinWithTheFullVocabulary() {
        val name = JarvisLocalWakePolicy.Hypothesis("jarvis", 98.0)
        assertTrue(policy.confirms("jarvis", name, null))
        assertFalse(policy.confirms("jarvis", JarvisLocalWakePolicy.Hypothesis("xavi", 98.1), name))
        assertFalse(policy.confirms("jarvis", JarvisLocalWakePolicy.Hypothesis("it is jarvis", 100.0), null))
    }

    @Test fun aGreetingAllowsACloselyScoredCompletePronunciation() {
        val greeting = JarvisLocalWakePolicy.Hypothesis("hey jarvis", 98.0)
        assertTrue(policy.confirms("a jarvis", greeting, null))
        assertTrue(policy.confirms("a jarvis", JarvisLocalWakePolicy.Hypothesis("page out of his", 98.6), greeting))
        assertFalse(policy.confirms("a jarvis", JarvisLocalWakePolicy.Hypothesis("he said jarvis", 101.0), greeting))
    }
}
