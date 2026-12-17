package ai.antigem.data.jarvis

import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/** Consumes 16 kHz mono PCM. The second pass runs only after a complete wake candidate. */
internal class JarvisLocalWakeDecoder(private val model: Model, private val policy: JarvisLocalWakePolicy) : AutoCloseable {
    private val detector = Recognizer(model, SAMPLE_RATE.toFloat(), JSONArray(policy.grammar).toString()).apply {
        setWords(true)
    }
    private val recentAudio = ShortArray(4 * SAMPLE_RATE)
    private var audioSize = 0
    private var writeAt = 0

    fun accept(samples: ShortArray, count: Int): Boolean {
        val first = minOf(count, recentAudio.size - writeAt)
        samples.copyInto(recentAudio, writeAt, endIndex = first)
        samples.copyInto(recentAudio, startIndex = first, endIndex = count)
        writeAt = (writeAt + count) % recentAudio.size
        audioSize = minOf(audioSize + count, recentAudio.size)
        if (!detector.acceptWaveForm(samples, count)) return false
        return try {
            val result = JSONObject(detector.result)
            val text = result.optString("text")
            val words = result.optJSONArray("result") ?: return false
            val name = words.optJSONObject(words.length() - 1) ?: return false
            val nameDuration = name.optDouble("end") - name.optDouble("start")
            if (!policy.acceptsCandidate(text, name.optDouble("conf"), nameDuration)) return false
            confirm(text)
        } finally {
            writeAt = 0
            audioSize = 0
        }
    }

    private fun confirm(candidate: String): Boolean {
        val audio = ShortArray(audioSize)
        val start = (writeAt - audioSize + recentAudio.size) % recentAudio.size
        val first = minOf(audioSize, recentAudio.size - start)
        recentAudio.copyInto(audio, startIndex = start, endIndex = start + first)
        recentAudio.copyInto(audio, destinationOffset = first, endIndex = audioSize - first)
        return Recognizer(model, SAMPLE_RATE.toFloat()).use { verifier ->
            verifier.setMaxAlternatives(2)
            verifier.acceptWaveForm(audio, audio.size)
            val alternatives = JSONObject(verifier.finalResult).optJSONArray("alternatives") ?: return false
            fun hypothesis(index: Int) = alternatives.optJSONObject(index)?.let {
                JarvisLocalWakePolicy.Hypothesis(it.optString("text"), it.optDouble("confidence"))
            }
            val best = hypothesis(0) ?: return false
            policy.confirms(candidate, best, hypothesis(1))
        }
    }

    override fun close() = detector.close()

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}
