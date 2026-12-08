package com.thinkoff.tensorfold.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class VoiceUiState(
    val listening: Boolean = false,
    val speaking: Boolean = false,
    val handsFree: Boolean = false,
    val partialTranscript: String = "",
    val ttsReady: Boolean = false,
    val lastError: String? = null,
)

class VoiceChat(
    context: Context,
    private val onTranscriptReady: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val chunker = SentenceChunker()
    private val queuedUtterances = AtomicInteger(0)

    private val _state = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    private var tts: TextToSpeech? = null
    private var generationFinished = true

    private val speechCapture = SpeechCapture(
        context = appContext,
        onPartial = { text ->
            _state.value = _state.value.copy(listening = true, partialTranscript = text, lastError = null)
        },
        onFinal = { text ->
            _state.value = _state.value.copy(listening = false, partialTranscript = "")
            onTranscriptReady(text)
        },
        onError = { msg ->
            _state.value = _state.value.copy(listening = false, handsFree = false, partialTranscript = "", lastError = msg)
        },
    )

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                engine.language = Locale.getDefault()
                SpokenLanguage.bestOfflineVoice(engine)?.let { engine.voice = it }
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _state.value = _state.value.copy(speaking = true)
                    }
                    override fun onDone(utteranceId: String?) {
                        onUtteranceCompleted()
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        onUtteranceCompleted()
                    }
                })
                _state.value = _state.value.copy(ttsReady = true)
            }
        }
    }

    private fun onUtteranceCompleted() {
        val left = queuedUtterances.decrementAndGet().coerceAtLeast(0)
        if (left == 0) {
            _state.value = _state.value.copy(speaking = false)
            if (generationFinished && _state.value.handsFree) {
                mainHandler.postDelayed({
                    if (_state.value.handsFree && !_state.value.speaking && !_state.value.listening) {
                        startListening(handsFree = true)
                    }
                }, 350L)
            }
        }
    }

    fun startListening(handsFree: Boolean = true) {
        stopSpeaking()
        _state.value = _state.value.copy(handsFree = handsFree, listening = true, partialTranscript = "", lastError = null)
        mainHandler.post { speechCapture.start() }
    }

    fun stopAll() {
        _state.value = _state.value.copy(handsFree = false, listening = false, speaking = false, partialTranscript = "")
        mainHandler.post { speechCapture.stop() }
        stopSpeaking()
    }

    fun onAssistantTurnStarted() {
        generationFinished = false
        chunker.reset()
    }

    fun onAssistantPiece(piece: String) {
        if (!_state.value.handsFree || !_state.value.ttsReady) return
        for (sentence in chunker.push(piece)) {
            speakSentence(sentence)
        }
    }

    fun onAssistantTurnFinished() {
        generationFinished = true
        if (!_state.value.handsFree || !_state.value.ttsReady) return
        chunker.flush()?.let { speakSentence(it) }
        if (queuedUtterances.get() == 0 && !_state.value.speaking) {
            mainHandler.postDelayed({
                if (_state.value.handsFree && !_state.value.listening) startListening(handsFree = true)
            }, 350L)
        }
    }

    private fun speakSentence(sentence: String) {
        val engine = tts ?: return
        queuedUtterances.incrementAndGet()
        _state.value = _state.value.copy(speaking = true)
        engine.speak(sentence, TextToSpeech.QUEUE_ADD, null, UUID.randomUUID().toString())
    }

    private fun stopSpeaking() {
        queuedUtterances.set(0)
        chunker.reset()
        runCatching { tts?.stop() }
        _state.value = _state.value.copy(speaking = false)
    }

    fun shutdown() {
        stopAll()
        runCatching { tts?.shutdown() }
        tts = null
    }
}
