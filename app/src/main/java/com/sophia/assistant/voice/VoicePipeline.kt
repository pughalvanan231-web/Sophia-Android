package com.sophia.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

enum class AssistantState {
    IDLE,
    LISTENING,
    RECOGNIZING,
    THINKING,
    EXECUTING,
    SPEAKING
}

class VoicePipeline(
    private val context: Context,
    private val onStateChange: (AssistantState) -> Unit,
    private val onUtterance: (rawText: String) -> Unit,
    private val onError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var continuousListening = false
    private var isDestroyed = false
    private var isSpeaking = false
    private var pendingSpeakCallback: (() -> Unit)? = null

    private val recognizerIntent: Intent by lazy {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 15000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 15000L)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
    }

    init {
        initTts()
    }

    private fun initTts() {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                tts?.setSpeechRate(1.0f)
                ttsReady = true
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        isSpeaking = true
                        onStateChange(AssistantState.SPEAKING)
                    }

                    override fun onDone(utteranceId: String?) {
                        isSpeaking = false
                        mainHandler.post {
                            pendingSpeakCallback?.invoke()
                            pendingSpeakCallback = null
                            if (continuousListening && !isDestroyed) {
                                startListeningInternal()
                            } else {
                                onStateChange(AssistantState.IDLE)
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        isSpeaking = false
                        mainHandler.post {
                            pendingSpeakCallback?.invoke()
                            pendingSpeakCallback = null
                            if (continuousListening && !isDestroyed) {
                                startListeningInternal()
                            } else {
                                onStateChange(AssistantState.IDLE)
                            }
                        }
                    }
                })
            } else {
                onError("TextToSpeech initialization failed.")
            }
        }
    }

    fun startContinuousListening() {
        mainHandler.post {
            if (isDestroyed) return@post
            continuousListening = true
            if (!isSpeaking) {
                startListeningInternal()
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            continuousListening = false
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (_: Throwable) {
            }
            if (!isSpeaking) {
                onStateChange(AssistantState.IDLE)
            }
        }
    }

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            onDone?.invoke()
            return
        }
        mainHandler.post {
            if (!ttsReady || isDestroyed) {
                onDone?.invoke()
                return@post
            }
            try {
                speechRecognizer?.cancel()
            } catch (_: Throwable) {
            }
            isSpeaking = true
            pendingSpeakCallback = onDone
            onStateChange(AssistantState.SPEAKING)
            val utteranceId = UUID.randomUUID().toString()
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
    }

    fun containsWakeWord(rawText: String): Boolean {
        val lower = rawText.lowercase()
        return Regex("\\b(?:sofia|sophia)\\b").containsMatchIn(lower)
    }

    private fun startListeningInternal() {
        if (isDestroyed || !continuousListening || isSpeaking) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("Speech recognition service is not available on this device.")
            continuousListening = false
            onStateChange(AssistantState.IDLE)
            return
        }

        ensureRecognizer()
        try {
            onStateChange(AssistantState.LISTENING)
            speechRecognizer?.startListening(recognizerIntent)
        } catch (t: Throwable) {
            onError("Failed to start SpeechRecognizer: ${t.message}")
            scheduleRestart(1000L)
        }
    }

    private fun ensureRecognizer() {
        if (speechRecognizer != null) return
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    onStateChange(AssistantState.LISTENING)
                }

                override fun onBeginningOfSpeech() {
                    onStateChange(AssistantState.RECOGNIZING)
                }

                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    onStateChange(AssistantState.THINKING)
                }

                override fun onError(error: Int) {
                    if (isDestroyed) return
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                        SpeechRecognizer.ERROR_AUDIO,
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                            // Graceful restart on silence/timeout without crashing
                            if (continuousListening && !isSpeaking) {
                                scheduleRestart(350L)
                            } else if (!isSpeaking) {
                                onStateChange(AssistantState.IDLE)
                            }
                        }
                        SpeechRecognizer.ERROR_CLIENT -> {
                            // MIUI/HyperOS occasionally throws ERROR_CLIENT (5) on reuse; recreate cleanly
                            try {
                                speechRecognizer?.destroy()
                            } catch (_: Throwable) {
                            }
                            speechRecognizer = null
                            if (continuousListening && !isSpeaking) {
                                scheduleRestart(600L)
                            } else if (!isSpeaking) {
                                onStateChange(AssistantState.IDLE)
                            }
                        }
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            continuousListening = false
                            onError("Microphone permission is required for voice listening.")
                            onStateChange(AssistantState.IDLE)
                        }
                        else -> {
                            onError("SpeechRecognizer error code: $error")
                            if (continuousListening && !isSpeaking) {
                                scheduleRestart(800L)
                            } else {
                                onStateChange(AssistantState.IDLE)
                            }
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val raw = matches?.firstOrNull()?.trim().orEmpty()
                    if (raw.isEmpty()) {
                        if (continuousListening && !isSpeaking) {
                            scheduleRestart(250L)
                        } else {
                            onStateChange(AssistantState.IDLE)
                        }
                        return
                    }
                    onUtterance(raw)
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.postDelayed({
            if (continuousListening && !isDestroyed && !isSpeaking) {
                startListeningInternal()
            }
        }, delayMs)
    }

    fun destroy() {
        isDestroyed = true
        continuousListening = false
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
            } catch (_: Throwable) {
            }
            speechRecognizer = null
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Throwable) {
            }
            tts = null
        }
    }
}
