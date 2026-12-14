package com.know.owlhud

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private lateinit var store: SettingsStore
    private val synth = OwlSynth()
    private val ai = AiClient()
    private var gaze: GazeTracker? = null
    private var voice: VoiceBrain? = null
    private var pc: PcLinkClient? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var timerJob: Job? = null
    private var sleepJob: Job? = null

    private var settings by mutableStateOf(OwlSettings())
    private var owlState by mutableStateOf(OwlState.IDLE)
    private var facePresent by mutableStateOf(false)
    private var gazeX by mutableStateOf(0f)
    private var gazeY by mutableStateOf(0f)
    private var statusText by mutableStateOf("부엉아, 하고 불러 보세요")
    private var pcOnline by mutableStateOf(false)
    private var muted by mutableStateOf(false)
    private var showSettings by mutableStateOf(false)
    private var lastFaceAt = System.currentTimeMillis()

    // 지금 화면에 떠 있는 대화 자막(최신이 맨 아래)과 듣는 중인 말
    private var chat by mutableStateOf<List<ChatLine>>(emptyList())
    private var partialText by mutableStateOf("")
    // 버튼·배지는 평소 숨기고, 화면을 누르면 5초만 보여 준다.
    private var showControls by mutableStateOf(false)
    private var controlsTick by mutableStateOf(0)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        startCamera()
        startVoice()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SettingsStore(this)
        settings = store.load()
        synth.enabled = settings.soundEnabled
        statusText = if (!settings.hasAiKey && settings.pcUrl.isBlank()) {
            "화면을 한 번 누르면 ⚙ 설정이 나와요 · PC 주소와 AI 키를 넣어 주세요"
        } else {
            "부엉아, 하고 불러 보세요"
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFE8B33A),
                    background = Color.Black,
                    surface = Color(0xFF121729)
                )
            ) {
                // 버튼은 누른 뒤 5초 동안만 보이고 다시 숨는다(설정 창이 열려 있으면 유지).
                LaunchedEffect(showControls, controlsTick, showSettings) {
                    if (showControls && !showSettings) {
                        delay(5000)
                        showControls = false
                    }
                }
                HudScreen(
                    state = owlState,
                    gazeX = gazeX,
                    gazeY = gazeY,
                    facePresent = facePresent,
                    hint = statusText,
                    chat = chat,
                    partial = partialText,
                    pcOnline = pcOnline,
                    muted = muted,
                    showControls = showControls,
                    onMic = { onMicTap() },
                    onMute = { toggleMute() },
                    onSettings = {
                        showControls = true
                        showSettings = true
                    },
                    onTapScreen = { revealControls() }
                )
                if (showSettings) {
                    SettingsDialog(
                        initial = settings,
                        onDismiss = { showSettings = false },
                        onSave = { s ->
                            settings = s
                            store.save(s)
                            synth.enabled = s.soundEnabled && !muted
                            showSettings = false
                            applySettings()
                        }
                    )
                }
            }
        }

        requestPermissions()
        setupPc()
        startCamera()
        startVoice()
        startSleepWatcher()
    }

    // ---------------------------------------------------------------- 권한

    private fun requestPermissions() {
        val wanted = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.RECORD_AUDIO)
        }
        if (wanted.isNotEmpty()) permissionLauncher.launch(wanted.toTypedArray())
    }

    private fun hasPermission(perm: String) =
        ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED

    // ---------------------------------------------------------------- 서비스

    private fun startCamera() {
        if (muted || !settings.cameraEnabled) return
        if (!hasPermission(Manifest.permission.CAMERA)) return
        if (gaze != null) return
        val tracker = GazeTracker(this) { x, y, present ->
            gazeX = x
            gazeY = y
            val wasPresent = facePresent
            facePresent = present
            if (present) {
                lastFaceAt = System.currentTimeMillis()
                if (owlState == OwlState.SLEEP) greetOnReturn()
            } else if (wasPresent) {
                // 잠깐 고개를 돌린 정도는 무시한다.
            }
        }
        tracker.start(this)
        gaze = tracker
    }

    private fun startVoice() {
        if (muted || !settings.wakeEnabled) return
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) return
        if (voice != null) return
        val brain = VoiceBrain(
            context = this,
            onWake = { onWake() },
            onCommand = { text -> handleUserText(text) },
            onPartialText = { text -> partialText = text.take(120) },
            onAwakeChanged = { on -> onVoiceAwake(on) },
            onDebug = { msg -> statusText = msg }
        )
        if (!brain.available) {
            statusText = "이 기기에서 음성 인식을 쓸 수 없어요"
            return
        }
        brain.start()
        voice = brain
    }

    private fun setupPc() {
        pc = PcLinkClient(
            onState = { on -> pcOnline = on },
            onEvent = { text ->
                reply(text)
                lastFaceAt = System.currentTimeMillis()
                pulse(OwlState.DONE, Mood.GREET, 2200)
            }
        )
        if (settings.pcUrl.isNotBlank()) pc?.connect(settings.pcUrl)
    }

    private fun applySettings() {
        pc?.disconnect()
        pc?.connect(settings.pcUrl)

        gaze?.release()
        gaze = null
        voice?.stop()
        voice = null

        if (!settings.cameraEnabled) {
            facePresent = false
            gazeX = 0f
            gazeY = 0f
        }
        startCamera()
        startVoice()
        statusText = if (settings.hasAiKey) "부엉아, 하고 불러 보세요" else "화면을 눌러 ⚙ 에서 AI 키를 넣어 주세요"
    }

    private fun startSleepWatcher() {
        sleepJob?.cancel()
        sleepJob = scope.launch {
            while (true) {
                delay(700)
                val camRunning = gaze?.isCameraRunning == true
                if (muted || !camRunning) continue
                val idleMs = System.currentTimeMillis() - lastFaceAt
                if (idleMs > 10_000L && !facePresent && owlState == OwlState.IDLE) {
                    owlState = OwlState.SLEEP
                    synth.play(Mood.CALM)
                }
            }
        }
    }

    private fun greetOnReturn() {
        lastFaceAt = System.currentTimeMillis()
        owlState = OwlState.GREET
        synth.play(Mood.GREET)
        scope.launch {
            delay(1300)
            if (owlState == OwlState.GREET) owlState = OwlState.IDLE
        }
    }

    // ---------------------------------------------------------------- 반응

    private fun onWake() {
        lastFaceAt = System.currentTimeMillis()
        owlState = OwlState.LISTENING
        synth.play(Mood.WAKE)
        partialText = ""
        statusText = "듣고 있어요…"
    }

    /**
     * 호출어를 듣기 시작/그만두는 순간. 10초가 지나면 반드시 IDLE 로 풀어
     * 화면이 "듣고 있어요…" 에 얼어붙지 않게 한다.
     */
    private fun onVoiceAwake(on: Boolean) {
        if (on) {
            if (owlState == OwlState.SLEEP) owlState = OwlState.LISTENING
            statusText = "듣고 있어요…"
        } else {
            partialText = ""
            if (owlState == OwlState.LISTENING) {
                owlState = OwlState.IDLE
                statusText = "부엉아, 하고 불러 보세요"
            }
        }
    }

    private fun revealControls() {
        showControls = true
        controlsTick++
    }

    // ---------------------------------------------------------------- 대화 자막

    private fun pushChat(fromUser: Boolean, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val next = chat + ChatLine(fromUser, t)
        chat = if (next.size > 7) next.takeLast(7) else next
    }

    /** 부엉이의 대답을 화면 자막에 한 줄 올린다. */
    private fun reply(text: String) {
        pushChat(fromUser = false, text = text)
    }

    private fun onMicTap() {
        if (muted) {
            reply("무음 모드예요. 오른쪽 버튼으로 켜 주세요.")
            return
        }
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            reply("마이크 권한을 허용해 주세요.")
            requestPermissions()
            return
        }
        onWake()
        if (voice == null) startVoice()
        voice?.listenOnce()
    }

    private fun applyMute(on: Boolean) {
        if (muted == on) return
        muted = on
        synth.enabled = settings.soundEnabled && !on
        voice?.muteEnabled(on)
        if (on) {
            voice?.stop()
            voice = null
            gaze?.release()
            gaze = null
            facePresent = false
            owlState = OwlState.SLEEP
            partialText = ""
            statusText = "무음 모드 · 마이크와 카메라를 껐어요"
        } else {
            owlState = OwlState.IDLE
            statusText = "부엉아, 하고 불러 보세요"
            startCamera()
            startVoice()
        }
    }

    private fun toggleMute() = applyMute(!muted)

    private fun pulse(state: OwlState, mood: Mood, holdMs: Long = 1400) {
        owlState = state
        synth.play(mood)
        scope.launch {
            delay(holdMs)
            if (owlState == state) owlState = OwlState.IDLE
        }
    }

    private fun sendPc(action: String, args: JSONObject = JSONObject()): Boolean =
        pc?.send(action, args) ?: false

    private fun offline() {
        reply("PC가 연결되지 않았어요. 화면을 눌러 ⚙ 설정에서 PC 주소를 확인하고, PC에서 에이전트를 켜 주세요.")
        owlState = OwlState.ERROR
        synth.play(Mood.FAIL)
        scope.launch {
            delay(2200)
            if (owlState == OwlState.ERROR) owlState = OwlState.IDLE
        }
    }

    private fun handleUserText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        lastFaceAt = System.currentTimeMillis()
        partialText = ""
        pushChat(fromUser = true, text = text)

        when (val intent = IntentParser.parse(text)) {
            is Intent.Greet -> {
                reply("네, 부엉! 부르셨어요?")
                pulse(OwlState.GREET, Mood.GREET, 1200)
            }

            is Intent.Sleep -> {
                owlState = OwlState.SLEEP
                synth.play(Mood.CALM)
                reply("조용히 있을게요. 부르면 바로 갈게요.")
            }

            is Intent.Mute -> {
                applyMute(true)
            }

            is Intent.Volume -> {
                if (sendPc("volume", JSONObject().put("delta", intent.delta))) {
                    reply(if (intent.delta > 0) "볼륨 올렸어요" else "볼륨 내렸어요")
                    pulse(OwlState.DONE, Mood.DONE, 900)
                } else {
                    offline()
                }
            }

            is Intent.SetVolume -> {
                if (sendPc("set_volume", JSONObject().put("percent", intent.percent))) {
                    reply("볼륨 ${intent.percent}%로 맞췄어요")
                    pulse(OwlState.DONE, Mood.DONE, 900)
                } else {
                    offline()
                }
            }

            is Intent.Media -> {
                if (sendPc("media", JSONObject().put("act", intent.action))) {
                    reply(
                        when (intent.action) {
                            "next" -> "다음 곡으로 넘겼어요"
                            "prev" -> "이전 곡으로 돌아갔어요"
                            else -> "재생/일시정지를 눌렀어요"
                        }
                    )
                    pulse(OwlState.DONE, Mood.DONE, 900)
                } else {
                    offline()
                }
            }

            is Intent.Timer -> {
                timerJob?.cancel()
                reply("${intent.label} 타이머를 걸었어요")
                pulse(OwlState.DONE, Mood.GREET, 900)
                timerJob = scope.launch {
                    delay(intent.seconds * 1000L)
                    reply("⏰ ${intent.label} 지났어요!")
                    owlState = OwlState.DONE
                    synth.play(Mood.EXCITED)
                    vibrate()
                    pc?.send("timer_done", JSONObject().put("label", intent.label))
                    delay(4500)
                    if (owlState == OwlState.DONE) owlState = OwlState.IDLE
                }
            }

            is Intent.Search -> {
                if (sendPc(
                        "search",
                        JSONObject().put("query", intent.query).put("engine", intent.engine)
                    )
                ) {
                    reply("'${intent.query}' 찾는 중이에요")
                    pulse(OwlState.DONE, Mood.GREET, 1200)
                } else {
                    offline()
                }
            }

            is Intent.Memo -> {
                store.appendMemo(intent.text)
                pc?.send("memo", JSONObject().put("text", intent.text))
                reply("메모 저장 · ${intent.text}")
                pulse(OwlState.DONE, Mood.DONE, 1600)
            }

            is Intent.Ai -> askAi(intent.prompt)
        }
    }

    private fun askAi(prompt: String) {
        if (!settings.hasAiKey) {
            reply("AI 키가 없어요. 화면을 눌러 ⚙ 설정에서 Groq 또는 Gemini 키를 넣어 주세요.")
            owlState = OwlState.ERROR
            synth.play(Mood.FAIL)
            scope.launch {
                delay(2600)
                if (owlState == OwlState.ERROR) owlState = OwlState.IDLE
            }
            return
        }
        owlState = OwlState.THINKING
        synth.play(Mood.THINK)
        statusText = "생각 중…"
        scope.launch {
            val started = System.currentTimeMillis()
            val result = runCatching { ai.ask(settings, prompt) }
            val spent = System.currentTimeMillis() - started
            if (spent < 900L) delay(900L - spent)
            result.onSuccess { replyText ->
                reply(replyText)
                owlState = OwlState.DONE
                synth.play(Mood.DONE)
                delay(3200)
                if (owlState == OwlState.DONE) owlState = OwlState.IDLE
            }.onFailure { e ->
                reply(e.message ?: "AI 응답을 못 받았어요")
                owlState = OwlState.ERROR
                synth.play(Mood.FAIL)
                delay(2600)
                if (owlState == OwlState.ERROR) owlState = OwlState.IDLE
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        val v = getSystemService(Vibrator::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(450L, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            v.vibrate(450L)
        }
    }

    // ---------------------------------------------------------------- 생명주기

    override fun onResume() {
        super.onResume()
        if (muted) return
        startCamera()
        if (voice == null) startVoice()
    }

    override fun onPause() {
        super.onPause()
        voice?.stop()
        voice = null
    }

    override fun onDestroy() {
        super.onDestroy()
        voice?.stop()
        gaze?.release()
        pc?.disconnect()
        sleepJob?.cancel()
        timerJob?.cancel()
        scope.cancel()
    }
}

// -------------------------------------------------------------------- 화면

/** 화면에 남는 대화 한 줄. fromUser=false 면 부엉이의 말. */
data class ChatLine(val fromUser: Boolean, val text: String)

@Composable
private fun HudScreen(
    state: OwlState,
    gazeX: Float,
    gazeY: Float,
    facePresent: Boolean,
    hint: String,
    chat: List<ChatLine>,
    partial: String,
    pcOnline: Boolean,
    muted: Boolean,
    showControls: Boolean,
    onMic: () -> Unit,
    onMute: () -> Unit,
    onSettings: () -> Unit,
    onTapScreen: () -> Unit
) {
    // 밤에 거슬리지 않는 완전 검정 바탕. 부엉이와 아래 자막만 남긴다.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onTapScreen() })
            }
    ) {
        OwlStage(
            state = state,
            gazeX = gazeX,
            gazeY = gazeY,
            facePresent = facePresent,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 88.dp)
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom
        ) {
            AnimatedVisibility(visible = showControls, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    modifier = Modifier.padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RoundButton(
                        label = if (muted) "🔇" else "🎤",
                        active = state == OwlState.LISTENING,
                        onClick = onMic,
                        size = 58
                    )
                    Spacer(Modifier.width(16.dp))
                    RoundButton2(if (muted) "🙈" else "🔊", muted, onMute)
                }
            }
            Transcript(chat = chat, partial = partial, hint = hint)
        }

        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusBadge(if (pcOnline) "PC ONLINE" else "PC OFFLINE", pcOnline)
                Spacer(Modifier.width(10.dp))
                RoundButton("⚙", false, onSettings, 44)
            }
        }
    }
}

/**
 * 화면 아래에서 위로 쌓이는 대화 자막.
 * 오래된 줄은 위로 밀리며 흐려지고, 지금 듣고 있는 말은 맨 아래에 파랗게 보인다.
 */
@Composable
private fun Transcript(chat: List<ChatLine>, partial: String, hint: String) {
    val shadow = Shadow(color = Color(0xFF000000), blurRadius = 14f)
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Bottom) {
        if (chat.isEmpty() && partial.isBlank()) {
            Text(
                text = hint,
                color = Color(0x59FFFFFF),
                fontSize = 13.sp,
                style = TextStyle(shadow = shadow)
            )
        } else {
            val n = chat.size
            chat.forEachIndexed { i, line ->
                val fade = if (n <= 1) 1f else 0.28f + 0.72f * ((i + 1).toFloat() / n)
                Text(
                    text = if (line.fromUser) "나 · ${line.text}" else "🦉 ${line.text}",
                    color = if (line.fromUser) Color(0xFFA9C9FF) else Color(0xFFF4EDDA),
                    fontSize = if (line.fromUser) 15.sp else 16.sp,
                    lineHeight = 22.sp,
                    style = TextStyle(shadow = shadow),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .alpha(fade)
                )
            }
            if (partial.isNotBlank()) {
                Text(
                    text = "🎤 $partial",
                    color = Color(0xFF7FB6FF),
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    style = TextStyle(shadow = shadow),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun StatusBadge(text: String, online: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x33101528))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (online) Color(0xFF54E08A) else Color(0xFF8A7AA8))
        )
        Spacer(Modifier.width(7.dp))
        Text(text, color = Color(0xFFCFC6EC), fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun RoundButton(label: String, active: Boolean, onClick: () -> Unit, size: Int = 46) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(if (active) Color(0x55E8B33A) else Color(0x22FFFFFF))
            .border(1.dp, if (active) Color(0xAAE8B33A) else Color(0x33FFFFFF), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color(0xFFF2EEFF), fontSize = (size * 0.40f).sp)
    }
}

@Composable
private fun RoundButton2(label: String, active: Boolean, onClick: () -> Unit) {
    RoundButton(label, active, onClick, 54)
}

@Composable
private fun SettingsDialog(
    initial: OwlSettings,
    onDismiss: () -> Unit,
    onSave: (OwlSettings) -> Unit
) {
    var provider by remember { mutableStateOf(initial.provider) }
    var groq by remember { mutableStateOf(initial.groqKey) }
    var gemini by remember { mutableStateOf(initial.geminiKey) }
    var pcUrl by remember { mutableStateOf(initial.pcUrl) }
    var wake by remember { mutableStateOf(initial.wakeEnabled) }
    var sound by remember { mutableStateOf(initial.soundEnabled) }
    var camera by remember { mutableStateOf(initial.cameraEnabled) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("부엉이 설정", fontSize = 19.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("AI 제공자", fontSize = 13.sp, color = Color(0xFF9C93C4))
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (provider == "groq") {
                        Button(onClick = { provider = "groq" }) { Text("Groq") }
                    } else {
                        OutlinedButton(onClick = { provider = "groq" }) { Text("Groq") }
                    }
                    Spacer(Modifier.width(10.dp))
                    if (provider == "gemini") {
                        Button(onClick = { provider = "gemini" }) { Text("Gemini") }
                    } else {
                        OutlinedButton(onClick = { provider = "gemini" }) { Text("Gemini") }
                    }
                }

                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = groq,
                    onValueChange = { groq = it },
                    label = { Text("Groq API 키") },
                    placeholder = { Text("gsk_...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = gemini,
                    onValueChange = { gemini = it },
                    label = { Text("Gemini API 키") },
                    placeholder = { Text("AIza...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = pcUrl,
                    onValueChange = { pcUrl = it },
                    label = { Text("PC 주소") },
                    placeholder = { Text("ws://192.168.0.12:8765") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "PC 에이전트를 켜면 검은 창에 표시되는 주소를 그대로 넣으면 돼요.",
                    fontSize = 11.sp,
                    color = Color(0xFF9C93C4)
                )

                Spacer(Modifier.height(16.dp))
                SwitchRow("호출어 상시 듣기 (부엉아)", wake) { wake = it }
                SwitchRow("부엉이 울음 소리", sound) { sound = it }
                SwitchRow("카메라 시선 추적", camera) { camera = it }

                Spacer(Modifier.height(12.dp))
                Text(
                    "API 키는 이 태블릿의 앱 저장소에만 저장돼요. 깃허브나 코드에는 절대 올라가지 않아요.",
                    fontSize = 11.sp,
                    color = Color(0xFF8A7AA8)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    OwlSettings(
                        provider = provider,
                        groqKey = groq.trim(),
                        geminiKey = gemini.trim(),
                        pcUrl = pcUrl.trim(),
                        wakeEnabled = wake,
                        soundEnabled = sound,
                        cameraEnabled = camera
                    )
                )
            }) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } }
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, color = Color(0xFFD9D2F2))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
