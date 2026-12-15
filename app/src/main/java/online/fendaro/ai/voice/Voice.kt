package online.fendaro.ai.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Push-to-talk speech-to-text using Android's recognizer (on-device when the phone supports it). */
class SpeechInput(private val context: Context) {
    sealed interface State {
        data object Idle : State
        data class Listening(val partial: String, val level: Float) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var recognizer: SpeechRecognizer? = null
    private var onFinal: ((String) -> Unit)? = null

    fun available(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(languageTag: String, onResult: (String) -> Unit) {
        stopInternal()
        onFinal = onResult
        val r = if (android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { _state.value = State.Listening("", 0f) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                val cur = _state.value
                if (cur is State.Listening) _state.value = cur.copy(level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                _state.value = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> State.Idle
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> State.Error("Microphone permission is needed for voice input.")
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> State.Error("Speech recognition needs a network connection for this language on your phone.")
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> State.Error("This language isn't available for speech recognition on your phone.")
                    else -> State.Error("Voice input stopped (code $error).")
                }
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                _state.value = State.Idle
                if (text.isNotBlank()) onFinal?.invoke(text)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                val cur = _state.value
                _state.value = State.Listening(text, (cur as? State.Listening)?.level ?: 0f)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        r.startListening(intent)
        _state.value = State.Listening("", 0f)
    }

    /** Push-to-talk release: stop listening and deliver the final result. */
    fun finish() { recognizer?.stopListening() }

    fun cancel() { stopInternal(); _state.value = State.Idle }

    private fun stopInternal() {
        recognizer?.let { runCatching { it.cancel(); it.destroy() } }
        recognizer = null
    }
}

/** Text-to-speech with speed control; English and Urdu when the phone has the voices installed. */
class TtsPlayer(context: Context) {
    private var ready = false
    private val _speakingId = MutableStateFlow<Long?>(null)
    val speakingId: StateFlow<Long?> = _speakingId.asStateFlow()
    private val tts = TextToSpeech(context.applicationContext) { status -> ready = status == TextToSpeech.SUCCESS }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId?.endsWith("#last") == true) _speakingId.value = null }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { _speakingId.value = null }
        })
    }

    /** Returns null on success or a human-readable problem. */
    fun speak(id: Long, markdown: String, language: String, speed: Float): String? {
        if (!ready) return "Text-to-speech is still starting. Try again in a moment."
        val locale = if (language == "ur") Locale("ur", "PK") else Locale.US
        val r = tts.setLanguage(locale)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            return if (language == "ur") "No Urdu voice is installed. Install one in Android Settings → Text-to-speech (Google Speech Services → Urdu)." else "English voice not available on this phone."
        }
        tts.setSpeechRate(speed.coerceIn(0.5f, 2.5f))
        tts.stop()
        val plain = toSpeech(markdown)
        val parts = plain.chunked(3500)
        parts.forEachIndexed { i, p ->
            tts.speak(p, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "$id-$i" + if (i == parts.lastIndex) "#last" else "")
        }
        _speakingId.value = id
        return null
    }

    fun stop() { tts.stop(); _speakingId.value = null }

    fun shutdown() = tts.shutdown()

    companion object {
        /** Strips Markdown, code blocks and reasoning so the voice reads naturally. */
        fun toSpeech(md: String): String = md
            .replace(Regex("<think>.*?(</think>|$)", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), " (code block omitted) ")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("[*_#>|]"), "")
            .replace(Regex("-{3,}"), " ")
            .replace(Regex("\n{2,}"), ". ")
            .trim()
    }
}
