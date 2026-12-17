package ai.antigem.data.jarvis

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import ai.antigem.BuildConfig
import ai.antigem.R
import java.util.concurrent.atomic.AtomicLong

/**
 * Short recognition sessions for the wake phrase. Prefer the Android on-device service and keep all
 * recognizer operations on the main thread. Each start/stop invalidates older callbacks and retries.
 */
internal class AndroidWakeRecognizer(
    context: Context,
    private val allowSystemFallback: Boolean
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicLong()
    private var recognizer: SpeechRecognizer? = null
    private var epoch = 0L

    private data class Callbacks(
        val language: String,
        val matches: (String, Float?) -> Boolean,
        val matched: () -> Unit,
        val rejected: (String) -> Unit,
        val failure: (String) -> Unit
    )

    fun start(
        language: String,
        matches: (String, Float?) -> Boolean,
        onMatch: () -> Unit,
        onRejected: (String) -> Unit,
        onFailure: (String) -> Unit
    ) {
        val id = generation.incrementAndGet()
        val callbacks = Callbacks(language, matches, onMatch, onRejected, onFailure)
        main.post { if (generation.get() == id) open(id, callbacks, 0) }
    }

    fun stop() {
        val id = generation.incrementAndGet()
        main.post { if (generation.get() == id) close() }
    }

    private fun close() {
        epoch++
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun fail(id: Long, callbacks: Callbacks, message: String) {
        if (!generation.compareAndSet(id, id + 1)) return
        close()
        callbacks.failure(message)
    }

    private fun open(id: Long, callbacks: Callbacks, failures: Int) {
        if (generation.get() != id) return
        close()
        val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(app) }.getOrDefault(false)
        val service = try {
            if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
            } else {
                if (!allowSystemFallback) {
                    fail(id, callbacks, app.getString(R.string.jarvis_wake_local_unavailable))
                    return
                }
                if (!SpeechRecognizer.isRecognitionAvailable(app)) {
                    fail(id, callbacks, app.getString(R.string.jarvis_wake_no_recognizer))
                    return
                }
                SpeechRecognizer.createSpeechRecognizer(app)
            }
        } catch (e: Exception) {
            fail(id, callbacks, app.getString(R.string.jarvis_wake_error, e.message ?: e.javaClass.simpleName))
            return
        }
        recognizer = service
        val current = epoch
        var errorCount = failures
        var readyLogged = false
        fun valid() = generation.get() == id && epoch == current
        fun listen() {
            if (!valid()) return
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, callbacks.language)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
                if (!onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            try {
                service.startListening(intent)
            } catch (e: Exception) {
                fail(id, callbacks, app.getString(R.string.jarvis_wake_error, e.message ?: e.javaClass.simpleName))
            }
        }
        service.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (valid() && !readyLogged && BuildConfig.DEBUG) {
                    readyLogged = true
                    Log.d("JarvisWake", "recognizer_ready on_device=$onDevice")
                }
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {}

            override fun onResults(results: Bundle?) {
                if (!valid()) return
                val top = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                val confidence = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull()
                errorCount = 0
                if (!top.isNullOrBlank() && callbacks.matches(top, confidence)) {
                    if (generation.compareAndSet(id, id + 1)) {
                        close()
                        callbacks.matched()
                    }
                } else {
                    if (!top.isNullOrBlank()) callbacks.rejected(top)
                    main.postDelayed({ listen() }, 120)
                }
            }

            override fun onError(error: Int) {
                if (!valid()) return
                if (BuildConfig.DEBUG) {
                    Log.d("JarvisWake", "session_error code=$error")
                }
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        errorCount = 0
                        main.postDelayed({ listen() }, 120)
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        fail(id, callbacks, app.getString(R.string.jarvis_wake_mic_missing))
                    }
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                        fail(id, callbacks, app.getString(R.string.jarvis_wake_language_missing, callbacks.language))
                    }
                    else -> {
                        if (++errorCount > 3) {
                            fail(id, callbacks, app.getString(R.string.jarvis_wake_error, error.toString()))
                        } else {
                            close()
                            main.postDelayed({ open(id, callbacks, errorCount) }, 300L shl (errorCount - 1))
                        }
                    }
                }
            }
        })
        listen()
    }
}
