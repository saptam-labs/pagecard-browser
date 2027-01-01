package dev.saptam.sightsmith

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Speech in and speech out, both optional and both honest when they are missing.
 *
 * The phone's own recogniser and its own voice are used. Nothing is sent anywhere by
 * this file; the recogniser's own privacy is the phone's business, and if the phone has
 * no recogniser the app says so in one line instead of pretending to listen.
 */

/** The wording work, kept away from Android so it can be tested. */
object Spoken {

    /** What the recogniser hands back, tidied into one line a person would type. */
    fun clean(raw: String?): String = (raw ?: "")
        .replace(Regex("[\\u200B-\\u200D\\uFEFF]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trimEnd('.', ',', ';', '!', '?', ' ')

    /** A reply read out loud is cut short: nobody wants a paragraph in their ear. */
    fun forSpeech(sentence: String, limit: Int = 240): String {
        val flat = sentence.replace(Regex("\\s+"), " ").trim()
        if (flat.length <= limit) return flat
        val cut = flat.take(limit)
        val stop = cut.lastIndexOf(' ')
        return (if (stop > 40) cut.take(stop) else cut).trimEnd('.', ',', ';', ' ') + "."
    }

    /** One plain line for each way listening can fail. */
    fun problem(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I did not catch that. Try again."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is off for Sightsmith."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "The phone's speech service needs a network for that."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The speech service is busy. Try again in a moment."
        SpeechRecognizer.ERROR_AUDIO -> "The microphone gave nothing. Try again."
        else -> "I could not listen just now. Type it instead."
    }
}

/** A spoken yes or no, in the words people actually use. Anything else fails closed. */
object YesNo {

    private val YES = listOf("yes", "yeah", "yep", "ok", "okay", "sure", "go ahead", "do it", "confirm")
    private val NO = listOf("no", "nope", "stop", "cancel", "don't", "do not", "not now", "leave it")

    fun yes(said: String): Boolean {
        val words = said.lowercase().trim()
        if (NO.any { words == it || words.startsWith("$it ") }) return false
        return YES.any { words == it || words.startsWith("$it ") }
    }
}

/** Listens once, then stops. One press, one sentence. */
class Listener(private val context: Context) {

    private var recognizer: SpeechRecognizer? = null

    fun available(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(context)
    } catch (exc: Exception) {
        false
    }

    fun allowed(): Boolean = try {
        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    } catch (exc: Exception) {
        false
    }

    fun listen(onHeard: (String) -> Unit, onProblem: (String) -> Unit, onEnd: () -> Unit) {
        close()
        val made = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (exc: Exception) {
            null
        }
        if (made == null) {
            onProblem("This phone has no speech recogniser. Type the command instead.")
            onEnd()
            return
        }
        recognizer = made
        made.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                onProblem(Spoken.problem(error))
                onEnd()
            }

            override fun onResults(results: Bundle?) {
                val best = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                val cleaned = Spoken.clean(best)
                if (cleaned.isEmpty()) onProblem("I did not catch that. Try again.") else onHeard(cleaned)
                onEnd()
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            made.startListening(intent)
        } catch (exc: Exception) {
            onProblem("The speech service would not start. Type it instead.")
            onEnd()
        }
    }

    fun close() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (exc: Exception) {
            // Nothing to do: the recogniser is already gone.
        }
        recognizer = null
    }
}

/** Reads the answer out. Silent when the phone has no voice installed. */
class Speaker(private val context: Context) {

    private var engine: TextToSpeech? = null
    var ready: Boolean = false
        private set

    fun start() {
        engine = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
        }
    }

    fun say(sentence: String) {
        if (!ready) return
        val line = Spoken.forSpeech(sentence)
        if (line.isBlank()) return
        try {
            engine?.speak(line, TextToSpeech.QUEUE_FLUSH, null, "sightsmith")
        } catch (exc: Exception) {
            // A voice that fails is not worth interrupting the person over.
        }
    }

    fun stop() {
        try {
            engine?.stop()
        } catch (exc: Exception) {
        }
    }

    fun close() {
        try {
            engine?.stop()
            engine?.shutdown()
        } catch (exc: Exception) {
        }
        engine = null
        ready = false
    }
}
