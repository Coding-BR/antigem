package ai.antigem.data.jarvis

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream

/** Continuous local wake detection. The microphone is released before command dictation starts. */
internal class LocalJarvisWakeRecognizer(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicLong()
    @Volatile private var record: AudioRecord? = null

    @SuppressLint("MissingPermission") // The controller and test screen check RECORD_AUDIO first.
    fun start(phrase: String, mode: String, onMatch: (String) -> Unit, onFailure: (String) -> Unit) {
        val id = generation.incrementAndGet()
        worker.execute {
            var audio: AudioRecord? = null
            var decoder: Recognizer? = null
            var match: String? = null
            var failure: String? = null
            try {
                if (generation.get() != id) return@execute
                val model = getModel(app)
                if (generation.get() != id) return@execute
                decoder = Recognizer(model, RATE.toFloat(), JarvisLocalWakePolicy.grammar(mode))
                decoder.setWords(true)
                val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                check(minimum > 0) { "Microphone buffer unavailable" }
                audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, CHUNK * 4))
                check(audio.state == AudioRecord.STATE_INITIALIZED) { "Microphone initialization failed" }
                record = audio
                if (generation.get() != id) return@execute
                audio.startRecording()
                check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone start failed" }
                val samples = ShortArray(CHUNK)
                val stability = JarvisLocalWakePolicy.Stability()
                while (generation.get() == id) {
                    val count = audio.read(samples, 0, samples.size)
                    if (count <= 0) {
                        if (generation.get() == id) error("Microphone read failed ($count)")
                        break
                    }
                    val final = decoder.acceptWaveForm(samples, count)
                    val result = JSONObject(if (final) decoder.result else decoder.partialResult)
                    val text = result.optString(if (final) "text" else "partial")
                    val candidate = JarvisLocalWakePolicy.candidate(text, phrase, mode)
                    val confident = if (final && candidate != null) {
                        val words = result.optJSONArray("result")
                        words != null && words.length() > 0 && (0 until words.length()).all {
                            words.optJSONObject(it)?.optDouble("conf", 0.0)?.let { c -> c >= 0.75 } == true
                        }
                    } else false
                    if (confident || (!final && stability.update(candidate, SystemClock.elapsedRealtime()))) {
                        match = candidate
                        break
                    }
                    if (final) stability.update(null, SystemClock.elapsedRealtime())
                }
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
            } catch (e: LinkageError) {
                failure = e.message ?: e.javaClass.simpleName
            } finally {
                runCatching { audio?.stop() }
                runCatching { audio?.release() }
                if (record === audio) record = null
                runCatching { decoder?.close() }
            }
            val found = match
            val problem = failure
            main.post {
                if (generation.get() == id) {
                    if (found != null) onMatch(found) else if (problem != null) onFailure(problem)
                }
            }
        }
    }

    fun stop() {
        generation.incrementAndGet()
        runCatching { record?.stop() }
    }

    companion object {
        private const val RATE = 16000
        private const val CHUNK = 1600
        private const val MODEL = "vosk-model-small-en-us-0.15"
        private const val ASSET = "jarvis/$MODEL.zip"
        private const val SHA256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
        private val worker = Executors.newSingleThreadExecutor()
        private var cachedModel: Model? = null

        @Synchronized
        private fun getModel(context: Context): Model {
            cachedModel?.let { return it }
            val root = File(context.noBackupFilesDir, "jarvis-wake")
            check(root.mkdirs() || root.isDirectory) { "Cannot create wake model directory" }
            val target = File(root, MODEL)
            val marker = File(target, ".verified-$SHA256")
            if (!marker.isFile || !File(target, "am/final.mdl").isFile) {
                val digest = MessageDigest.getInstance("SHA-256")
                context.assets.open(ASSET).use { input ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                    }
                }
                check(digest.digest().joinToString("") { "%02x".format(it) } == SHA256) { "Wake model checksum mismatch" }
                val temporary = File(root, "extract-${UUID.randomUUID()}")
                check(temporary.mkdir()) { "Cannot create temporary model directory" }
                try {
                    context.assets.open(ASSET).use { input ->
                        ZipInputStream(input).use { zip ->
                            while (true) {
                                val entry = zip.nextEntry ?: break
                                val out = File(temporary, entry.name)
                                check(out.canonicalPath.startsWith(temporary.canonicalPath + File.separator)) { "Invalid model path" }
                                if (entry.isDirectory) check(out.mkdirs() || out.isDirectory)
                                else {
                                    check(out.parentFile!!.mkdirs() || out.parentFile!!.isDirectory)
                                    out.outputStream().use { zip.copyTo(it) }
                                }
                            }
                        }
                    }
                    val extracted = File(temporary, MODEL)
                    check(File(extracted, "am/final.mdl").isFile) { "Incomplete wake model" }
                    File(extracted, ".verified-$SHA256").createNewFile()
                    if (target.exists()) check(target.deleteRecursively()) { "Cannot replace wake model" }
                    check(extracted.renameTo(target)) { "Cannot install wake model" }
                } finally {
                    temporary.deleteRecursively()
                }
            }
            return Model(target.absolutePath).also { cachedModel = it }
        }
    }
}
