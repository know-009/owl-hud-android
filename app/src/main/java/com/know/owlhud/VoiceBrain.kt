package com.know.owlhud

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * 상시 다시 시작하는 음성 인식 + 호출어 감지.
 * "부엉아 / 비서야 / 헤드위그 / 딸랑아 / 올빼미" 로 부르면 깨어나고,
 * 그 뒤에 이어 말한 문장을 명령으로 넘긴다. 마이크가 막히면 조용히 멈춘다.
 */
class VoiceBrain(
    private val context: Context,
    private val onWake: () -> Unit,
    private val onCommand: (String) -> Unit
) {

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var awake = false
    private var restartPending = false
    private var lastCommand = ""
    private var lastCommandAt = 0L

    @Volatile
    var muted = false

    private val wakeWords = listOf("부엉", "비서", "헤드위그", "딸랑", "올빼미")

    private val awakeTimeout = Runnable { awake = false }

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
            handle(text, final = false)
        }

        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (text.isNotBlank()) handle(text, final = true)
            scheduleRestart(220L)
        }

        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleRestart(280L)
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> scheduleRestart(1400L)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> running = false
                SpeechRecognizer.ERROR_CLIENT -> scheduleRestart(500L)
                SpeechRecognizer.ERROR_AUDIO -> scheduleRestart(1200L)
                else -> scheduleRestart(800L)
            }
        }
    }

    fun start() {
        if (running) return
        if (!available) return
        running = true
        main.post {
            ensureRecognizer()
            listen()
        }
    }

    fun stop() {
        running = false
        awake = false
        restartPending = false
        main.removeCallbacksAndMessages(null)
        val r = recognizer
        recognizer = null
        main.post {
            runCatching { r?.cancel() }
            runCatching { r?.destroy() }
        }
    }

    /** 화면의 마이크 버튼: 바로 한 번 듣는다. */
    fun listenOnce() {
        awake = true
        main.removeCallbacks(awakeTimeout)
        main.postDelayed(awakeTimeout, 9000L)
        if (!running) {
            running = true
            main.post {
                ensureRecognizer()
                listen()
            }
        } else {
            restartPending = false
            main.removeCallbacks(awakeTimeout)
            main.postDelayed(awakeTimeout, 9000L)
            main.post { listen() }
        }
    }

    private fun ensureRecognizer() {
        if (recognizer == null) {
            recognizer = runCatching {
                SpeechRecognizer.createSpeechRecognizer(context).also { it.setRecognitionListener(listener) }
            }.getOrNull()
        }
    }

    private fun listen() {
        if (!running || muted) return
        val r = recognizer ?: return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000)
        }
        runCatching { r.startListening(intent) }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!running || restartPending || muted) return
        restartPending = true
        main.postDelayed({
            restartPending = false
            listen()
        }, delayMs)
    }

    private fun handle(raw: String, final: Boolean) {
        val text = raw.trim()
        if (text.isEmpty()) return

        val wake = wakeWords.firstOrNull { text.contains(it) }
        if (wake != null) {
            val rest = text.substringAfter(wake).trim().trim(',', '.', '?', '!', '~', ' ')
            if (!awake) {
                awake = true
                onWake()
                main.removeCallbacks(awakeTimeout)
                main.postDelayed(awakeTimeout, 7000L)
            }
            if (rest.length >= 2) {
                awake = false
                main.removeCallbacks(awakeTimeout)
                fireCommand(rest)
            }
            return
        }

        if (awake && final) {
            awake = false
            main.removeCallbacks(awakeTimeout)
            fireCommand(text)
        }
    }

    private fun fireCommand(text: String) {
        val now = System.currentTimeMillis()
        if (text == lastCommand && now - lastCommandAt < 2500L) return
        lastCommand = text
        lastCommandAt = now
        onCommand(text)
    }
}
