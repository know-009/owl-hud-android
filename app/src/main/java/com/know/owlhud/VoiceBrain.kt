package com.know.owlhud

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * 상시 다시 시작하는 음성 인식 + 호출어 감지.
 *
 * "부엉아 / 비서야 / 헤드위그(야) / 딸랑아 / 올빼미야" 로 부르면 깨어나고,
 * 그 뒤에 이어 말한 **최종 문장**을 명령으로 넘긴다.
 *
 * v1.0.2 변경점
 *  - 호출어 뒤의 호격 조사(아/야/이)를 떼어 내고 남은 문장으로 판단한다.
 *  - 중간 인식 결과(onPartialResults)로는 명령을 실행하지 않는다. 화면에 보여 주기만 한다.
 *  - 인식기가 ERROR_CLIENT / ERROR_RECOGNIZER_BUSY 로 멈추면 destroy → 새로 생성한다.
 *  - 호출어 대기 10초가 지나면 onAwakeChanged(false) 로 알려 화면이 LISTENING 에 얼어붙지 않게 한다.
 *  - 듣기 시작 뒤 8.5초 동안 아무 콜백도 없으면 스스로 인식기를 새로 만든다(워치독).
 */
class VoiceBrain(
    private val context: Context,
    private val onWake: () -> Unit,
    private val onCommand: (String) -> Unit,
    private val onPartialText: (String) -> Unit = {},
    private val onAwakeChanged: (Boolean) -> Unit = {},
    private val onDebug: (String) -> Unit = {}
) {

    companion object {
        private const val TAG = "OwlVoice"
        /** 호출어 뒤 명령을 기다리는 시간. */
        private const val AWAKE_MS = 10_000L
        /** 말이 끝난 뒤 최종 결과를 기다리는 침묵 길이(자연스럽게 말할 여유). */
        private const val SILENCE_MS = 1700L
        /** 듣기 시작 뒤 콜백이 하나도 없으면 멈춘 것으로 보고 인식기를 새로 만든다. */
        private const val WATCHDOG_MS = 8_500L
    }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var awake = false
    /** 인식기 세대. 새로 만들 때마다 올리고, 옛 리스너의 늦은 콜백은 전부 무시한다. */
    private var generation = 0
    private var gotCallback = false
    private var errorStreak = 0
    private var cancelling = false
    private var lastCommand = ""
    private var lastCommandAt = 0L

    @Volatile
    var muted = false

    private val wakeWords = listOf("헤드위그", "올빼미", "비서", "부엉", "딸랑")

    // ------------------------------------------------------------ 타이머

    private val awakeTimeout = Runnable {
        if (awake) {
            awake = false
            onPartialText("")
            onAwakeChanged(false)
            debug("호출어 대기 ${AWAKE_MS / 1000}초가 지나 대기 상태로 돌아갑니다")
        }
    }

    private val watchdog = Runnable {
        if (!running || muted) return@Runnable
        if (!gotCallback) {
            debug("인식기 응답 없음 → 새로 만듭니다")
            rebuild(300L)
        }
    }

    private val restartRunnable = Runnable { listen() }

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    // ------------------------------------------------------------ 리스너

    private fun makeListener(gen: Int) = object : RecognitionListener {

        override fun onReadyForSpeech(params: Bundle?) {
            if (gen != generation) return
            gotCallback = true
            errorStreak = 0
        }

        override fun onBeginningOfSpeech() {
            if (gen != generation) return
            gotCallback = true
            errorStreak = 0
        }

        override fun onRmsChanged(rmsdB: Float) {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            if (gen != generation) return
            gotCallback = true
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (gen != generation) return
            gotCallback = true
            errorStreak = 0
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull() ?: return
            // 중간 결과로는 절대 실행하지 않는다. 화면 표시만.
            handle(text, final = false)
        }

        override fun onResults(results: Bundle?) {
            if (gen != generation) return
            gotCallback = true
            errorStreak = 0
            main.removeCallbacks(watchdog)
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty()
            if (text.isNotBlank()) handle(text, final = true) else onPartialText("")
            restartSoon(240L)
        }

        override fun onError(error: Int) {
            if (gen != generation) return
            gotCallback = true
            main.removeCallbacks(watchdog)
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    running = false
                    debug("마이크 권한이 없어 듣기를 멈춥니다")
                }

                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    errorStreak = 0
                    restartSoon(260L)
                }

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    if (cancelling) {
                        restartSoon(280L)
                    } else if (++errorStreak >= 2) {
                        debug("인식기가 계속 사용 중 → 새로 만듭니다")
                        rebuild(400L)
                    } else {
                        restartSoon(900L)
                    }
                }

                SpeechRecognizer.ERROR_CLIENT -> {
                    if (cancelling) {
                        restartSoon(280L)
                    } else if (++errorStreak >= 2) {
                        debug("인식기 연결이 끊겨 새로 만듭니다")
                        rebuild(350L)
                    } else {
                        restartSoon(450L)
                    }
                }

                SpeechRecognizer.ERROR_AUDIO -> restartSoon(1000L)
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> restartSoon(1500L)
                SpeechRecognizer.ERROR_SERVER -> restartSoon(1200L)
                else -> restartSoon(700L)
            }
        }
    }

    // ------------------------------------------------------------ 공개 API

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
        restartAwake(false)
        generation++
        val r = recognizer
        recognizer = null
        main.removeCallbacksAndMessages(null)
        main.post {
            runCatching { r?.cancel() }
            runCatching { r?.destroy() }
        }
    }

    /** 화면의 마이크 버튼: 호출어 없이 바로 한 번 듣는다. */
    fun listenOnce() {
        if (!available) return
        restartAwake(true)
        if (!running) {
            running = true
            main.post {
                ensureRecognizer()
                listen()
            }
            return
        }
        main.post {
            cancelling = true
            runCatching { recognizer?.cancel() }
            cancelling = false
            restartSoon(260L)
        }
    }

    /** 마이크 음소거. 켜면 듣기를 멈추고 끄면 다시 시작한다. */
    fun muteEnabled(on: Boolean) {
        muted = on
        if (on) {
            main.removeCallbacksAndMessages(null)
            cancelling = true
            runCatching { recognizer?.cancel() }
            cancelling = false
            restartAwake(false)
        } else if (running) {
            main.removeCallbacksAndMessages(null)
            restartSoon(200L)
        }
    }

    // ------------------------------------------------------------ 내부

    private fun ensureRecognizer() {
        if (recognizer != null) return
        recognizer = runCatching {
            SpeechRecognizer.createSpeechRecognizer(context).also { it.setRecognitionListener(makeListener(generation)) }
        }.getOrNull()
        if (recognizer == null) debug("음성 인식기를 만들지 못했습니다")
    }

    private fun listen() {
        if (!running || muted) return
        main.removeCallbacks(restartRunnable)
        if (recognizer == null) ensureRecognizer()
        val r = recognizer ?: return
        gotCallback = false
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            // 말이 끝난 걸 조금 늦게 판단해서, 문장 중간에 잘리지 않게 한다.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200L)
        }
        val ok = runCatching { r.startListening(intent) }.isSuccess
        if (!ok) {
            debug("듣기 시작에 실패해 인식기를 새로 만듭니다")
            rebuild(320L)
            return
        }
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, WATCHDOG_MS)
    }

    private fun restartSoon(delayMs: Long) {
        if (!running || muted) return
        main.removeCallbacks(restartRunnable)
        main.postDelayed(restartRunnable, delayMs)
    }

    /** 인식기를 버리고 새로 만든 뒤 다시 듣는다. */
    private fun rebuild(delayMs: Long) {
        if (!running || muted) return
        main.removeCallbacks(watchdog)
        main.removeCallbacks(restartRunnable)
        generation++
        errorStreak = 0
        val old = recognizer
        recognizer = null
        // 콜백 안에서 곧바로 destroy 하면 인식기 상태가 꼬일 수 있어 다음 루프에서 버린다.
        main.post {
            runCatching { old?.cancel() }
            runCatching { old?.destroy() }
        }
        main.postDelayed({
            if (!running || muted) return@postDelayed
            ensureRecognizer()
            listen()
        }, delayMs)
    }

    private fun restartAwake(on: Boolean) {
        awake = on
        main.removeCallbacks(awakeTimeout)
        if (on) main.postDelayed(awakeTimeout, AWAKE_MS) else onPartialText("")
        onAwakeChanged(on)
    }

    /**
     * 호출어 뒤에 붙은 호격 조사(아/야/이)를 떼어 낸다.
     * "부엉아" → "", "비서야 볼륨 올려" → "볼륨 올려", "부엉이 볼륨" → "볼륨".
     * '이' 는 뒤에 띄어쓰기가 있을 때만 조사로 본다("부엉 이거 뭐야" 를 망가뜨리지 않기 위해).
     */
    private fun stripVocative(tail: String): String {
        var rest = tail.trim().trimStart(',', '.', '?', '!', '~')
        rest = rest.trim()
        if (rest.isEmpty()) return ""
        val first = rest[0]
        if (first == '아' || first == '야' || first == '이') {
            val after = rest.substring(1)
            val isParticle = first != '이' || after.isEmpty() || after[0].isWhitespace() || after[0].isPunctuation()
            if (isParticle) rest = after.trim().trimStart(',', '.', '?', '!', '~').trim()
        }
        return rest
    }

    private fun Char.isPunctuation() = !isLetterOrDigit() && !isWhitespace()

    private fun matchWake(text: String): Pair<String, String>? {
        for (w in wakeWords) {
            val i = text.indexOf(w)
            if (i >= 0) return w to text.substring(i + w.length)
        }
        return null
    }

    private fun handle(raw: String, final: Boolean) {
        val text = raw.trim().replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return

        val woke = matchWake(text)
        if (woke != null) {
            val rest = stripVocative(woke.second)
            if (!awake) {
                restartAwake(true)
                onWake()
            } else {
                main.removeCallbacks(awakeTimeout)
                main.postDelayed(awakeTimeout, AWAKE_MS)
            }
            if (!final) {
                onPartialText(rest)
                return
            }
            onPartialText("")
            if (rest.length >= 2) {
                restartAwake(false)
                fireCommand(rest)
            } else {
                // 호출어만 들렸다. 10초 동안 이어 말하기를 기다린다.
                debug("호출어만 들렸습니다 (${woke.first})")
            }
            return
        }

        if (!final) {
            if (awake) onPartialText(text)
            return
        }

        onPartialText("")
        if (awake) {
            restartAwake(false)
            if (text.length >= 2) fireCommand(text)
        }
    }

    private fun fireCommand(text: String) {
        val now = System.currentTimeMillis()
        if (text == lastCommand && now - lastCommandAt < 2500L) return
        lastCommand = text
        lastCommandAt = now
        onCommand(text)
    }

    private fun debug(msg: String) {
        Log.d(TAG, msg)
        onDebug(msg)
    }
}
