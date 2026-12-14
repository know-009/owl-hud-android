package com.know.owlhud

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 캐릭터 애니메이션 상태. 매 프레임 갱신되고 Canvas 그리기에서 읽힌다.
 */
class OwlAnimator {

    var px by mutableStateOf(0.50f)          // 화면 대비 위치
    var py by mutableStateOf(0.48f)
    var bob by mutableStateOf(0f)            // 총총 hopping 오프셋
    var alpha by mutableStateOf(1f)
    var tilt by mutableStateOf(0f)           // 고개 갸웃(rad)
    var lean by mutableStateOf(0f)
    var blink by mutableStateOf(1f)          // 1=뜬 눈, 0=감은 눈
    var pupilX by mutableStateOf(0f)         // -1..1
    var pupilY by mutableStateOf(0f)
    var flap by mutableStateOf(0f)
    var wandSpin by mutableStateOf(0f)       // rad
    var wandRaise by mutableStateOf(0f)      // 0..1
    var glow by mutableStateOf(0f)           // 지팡이 끝 발광
    var sparkle by mutableStateOf(0f)        // 완료 반짝임 0..1

    private var t = 0f
    private var targetX = 0.50f
    private var targetY = 0.48f
    private var wanderTimer = 1.2f
    private var blinkTimer = 1.8f
    private var blinkHold = 0f
    private var gazeSX = 0f
    private var gazeSY = 0f
    private var lastState = OwlState.IDLE
    private var hopDir = 1f
    private val rnd = Random(17)

    fun update(dt: Float, state: OwlState, gazeX: Float, gazeY: Float, facePresent: Boolean) {
        t += dt
        if (state != lastState) {
            when (state) {
                OwlState.DONE -> sparkle = 1f
                OwlState.GREET -> blinkHold = 0.22f
                OwlState.IDLE -> wanderTimer = 0.4f
                else -> {}
            }
            lastState = state
        }

        when (state) {
            OwlState.IDLE, OwlState.GREET -> {
                wanderTimer -= dt
                if (wanderTimer <= 0f) {
                    targetX = 0.24f + rnd.nextFloat() * 0.52f
                    targetY = 0.38f + rnd.nextFloat() * 0.20f
                    wanderTimer = 2.0f + rnd.nextFloat() * 2.8f
                    hopDir = if (targetX > px) 1f else -1f
                }
                bob = -abs(sin(t * 3.6f)) * 0.016f
                lean = sin(t * 3.6f) * 0.06f * hopDir
            }
            OwlState.SLEEP -> {
                targetX = 0.14f
                targetY = 0.28f
                bob = sin(t * 1.1f) * 0.004f
                lean = 0f
            }
            OwlState.LISTENING -> {
                targetX = 0.50f; targetY = 0.46f
                bob = sin(t * 2.0f) * 0.004f; lean = 0f
            }
            OwlState.THINKING -> {
                targetX = 0.50f; targetY = 0.46f
                bob = sin(t * 1.4f) * 0.003f; lean = 0f
            }
            OwlState.DONE -> {
                targetX = 0.50f; targetY = 0.46f
                bob = -abs(sin(t * 4.4f)) * 0.011f; lean = 0f
            }
            OwlState.ERROR -> {
                targetX = 0.50f; targetY = 0.46f
                bob = sin(t * 2.6f) * 0.004f; lean = 0f
            }
        }

        val speed = when (state) {
            OwlState.IDLE, OwlState.GREET -> 1.4f
            OwlState.SLEEP -> 1.0f
            else -> 5.0f
        }
        val k = min(1f, dt * speed)
        px += (targetX - px) * k
        py += (targetY - py) * k

        val flying = abs(targetX - px) > 0.004f || abs(targetY - py) > 0.004f
        flap += dt * if (flying) 16f else 2.0f

        val targetAlpha = if (state == OwlState.SLEEP) 0.45f else 1f
        alpha += (targetAlpha - alpha) * min(1f, dt * 2.6f)

        // 시선
        val tgx = if (facePresent) gazeX.coerceIn(-1f, 1f) else 0f
        val tgy = if (facePresent) gazeY.coerceIn(-1f, 1f) else 0f
        gazeSX += (tgx - gazeSX) * min(1f, dt * 5f)
        gazeSY += (tgy - gazeSY) * min(1f, dt * 5f)

        when (state) {
            OwlState.THINKING -> {
                pupilX = cos(t * 3.4f)
                pupilY = sin(t * 3.4f) * 0.8f
                tilt += (sin(t * 1.6f) * 0.10f - tilt) * min(1f, dt * 3f)
            }
            OwlState.ERROR -> {
                pupilX = 0.15f; pupilY = -0.35f
                tilt += (0.26f - tilt) * min(1f, dt * 4f)
            }
            OwlState.SLEEP -> {
                pupilX = 0f; pupilY = 0f
                tilt += (0.18f - tilt) * min(1f, dt * 3f)
            }
            else -> {
                pupilX = gazeSX
                pupilY = gazeSY
                tilt += (gazeSX * 0.09f - tilt) * min(1f, dt * 3.5f)
            }
        }

        // 깜빡임
        blinkTimer -= dt
        if (blinkHold > 0f) {
            blinkHold -= dt
            blink = if (blinkHold > 0.07f) 0.06f else 0.55f
        } else {
            blink = 1f
        }
        if (blinkTimer <= 0f) {
            blinkTimer = 2.2f + rnd.nextFloat() * 3.2f
            blinkHold = 0.17f
        }
        if (state == OwlState.SLEEP) blink = 0f

        // 지팡이
        val wantRaise = when (state) {
            OwlState.LISTENING, OwlState.THINKING, OwlState.DONE, OwlState.ERROR -> 1f
            else -> 0f
        }
        wandRaise += (wantRaise - wandRaise) * min(1f, dt * 4f)
        if (state == OwlState.THINKING) wandSpin += dt * 6.5f else wandSpin += (0f - wandSpin) * min(1f, dt * 6f)

        val wantGlow = when (state) {
            OwlState.LISTENING -> 0.55f + 0.45f * sin(t * 4.2f)
            OwlState.THINKING -> 0.35f
            OwlState.DONE -> 0.85f
            else -> 0f
        }
        glow += (wantGlow - glow) * min(1f, dt * 6f)

        if (sparkle > 0f) sparkle = (sparkle - dt * 1.1f).coerceAtLeast(0f)
    }
}

@Composable
fun OwlStage(
    state: OwlState,
    gazeX: Float,
    gazeY: Float,
    facePresent: Boolean,
    modifier: Modifier = Modifier
) {
    val anim = remember { OwlAnimator() }
    val curState by rememberUpdatedState(state)
    val curGazeX by rememberUpdatedState(gazeX)
    val curGazeY by rememberUpdatedState(gazeY)
    val curFace by rememberUpdatedState(facePresent)

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000.0).toFloat().coerceIn(0.002f, 0.05f)
                    anim.update(dt, curState, curGazeX, curGazeY, curFace)
                }
                last = now
            }
        }
    }

    val questionPaint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        drawOwlScene(anim, state, questionPaint)
    }
}

private fun starPath(cx: Float, cy: Float, r: Float): Path {
    val p = Path()
    val points = 5
    for (i in 0 until points * 2) {
        val ang = (-PI / 2.0 + i * PI / points).toFloat()
        val rr = if (i % 2 == 0) r else r * 0.42f
        val x = cx + cos(ang) * rr
        val y = cy + sin(ang) * rr
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    return p
}

private fun sparkPath(cx: Float, cy: Float, r: Float): Path {
    val p = Path()
    p.moveTo(cx, cy - r)
    p.quadraticBezierTo(cx + r * 0.18f, cy - r * 0.18f, cx + r, cy)
    p.quadraticBezierTo(cx + r * 0.18f, cy + r * 0.18f, cx, cy + r)
    p.quadraticBezierTo(cx - r * 0.18f, cy + r * 0.18f, cx - r, cy)
    p.quadraticBezierTo(cx - r * 0.18f, cy - r * 0.18f, cx, cy - r)
    p.close()
    return p
}

private fun DrawScope.drawOwlScene(a: OwlAnimator, state: OwlState, qPaint: android.graphics.Paint) {
    val s = min(size.width, size.height) * 0.33f
    val cx = size.width * a.px
    val cy = size.height * a.py + size.height * a.bob
    val al = a.alpha

    // 바닥 그림자
    drawOval(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x66000000), Color(0x00000000)),
            center = Offset(cx, cy + s * 0.54f),
            radius = s * 0.44f
        ),
        topLeft = Offset(cx - s * 0.40f, cy + s * 0.44f),
        size = Size(s * 0.80f, s * 0.20f),
        alpha = al
    )

    val rotation = (a.tilt + a.lean) * 180f / PI.toFloat()

    translate(cx, cy) {
        rotate(rotation, pivot = Offset(0f, -s * 0.16f)) {

            val flapLift = sin(a.flap) * 0.030f

            // 귀깃 (뒤)
            val tuft = Path().apply {
                moveTo(-s * 0.25f, -s * 0.43f)
                lineTo(-s * 0.33f, -s * 0.57f)
                lineTo(-s * 0.08f, -s * 0.49f)
                close()
            }
            val tuftR = Path().apply {
                moveTo(s * 0.25f, -s * 0.43f)
                lineTo(s * 0.33f, -s * 0.57f)
                lineTo(s * 0.08f, -s * 0.49f)
                close()
            }
            drawPath(tuft, Color(0xFFC9BCF0), alpha = al)
            drawPath(tuftR, Color(0xFFC9BCF0), alpha = al)

            // 날개 (몸 뒤)
            rotate(-15f, pivot = Offset(-s * 0.26f, -s * 0.02f)) {
                drawOval(
                    brush = Brush.linearGradient(listOf(Color(0xFFDCCFF8), Color(0xFFBFACE9))),
                    topLeft = Offset(-s * 0.375f, -s * 0.17f + flapLift * s),
                    size = Size(s * 0.16f, s * 0.38f),
                    alpha = al
                )
            }
            rotate(15f, pivot = Offset(s * 0.26f, -s * 0.02f)) {
                drawOval(
                    brush = Brush.linearGradient(listOf(Color(0xFFDCCFF8), Color(0xFFBFACE9))),
                    topLeft = Offset(s * 0.215f, -s * 0.17f - flapLift * s),
                    size = Size(s * 0.16f, s * 0.38f),
                    alpha = al
                )
            }

            // 몸통
            drawOval(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFFFEFCFF), Color(0xFFEBE3FA), Color(0xFFCFC0F0)),
                    startY = -s * 0.50f,
                    endY = s * 0.50f
                ),
                topLeft = Offset(-s * 0.31f, -s * 0.50f),
                size = Size(s * 0.62f, s * 1.0f),
                alpha = al
            )

            // 배
            drawOval(
                brush = Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF2ECFF))),
                topLeft = Offset(-s * 0.20f, -s * 0.02f),
                size = Size(s * 0.40f, s * 0.50f),
                alpha = al * 0.92f
            )

            // 불광 빰
            drawOval(
                color = Color(0xFFFFAABE),
                topLeft = Offset(-s * 0.245f, s * 0.005f),
                size = Size(s * 0.070f, s * 0.050f),
                alpha = al * 0.27f
            )
            drawOval(
                color = Color(0xFFFFAABE),
                topLeft = Offset(s * 0.175f, s * 0.005f),
                size = Size(s * 0.070f, s * 0.050f),
                alpha = al * 0.27f
            )

            val eyeY = -s * 0.175f
            val eyeDx = s * 0.155f
            val eyeR = s * 0.138f * (if (state == OwlState.LISTENING) 1.05f else 1f)
            val blinkK = a.blink.coerceIn(0f, 1f)

            // 눈
            for (sgn in listOf(-1f, 1f)) {
                val ex = sgn * eyeDx
                when (state) {
                    OwlState.SLEEP -> drawArc(
                        color = Color(0xFF2A2340),
                        startAngle = 15f, sweepAngle = 150f, useCenter = false,
                        topLeft = Offset(ex - eyeR * 0.62f, eyeY - eyeR * 0.30f),
                        size = Size(eyeR * 1.24f, eyeR * 0.95f),
                        style = Stroke(width = s * 0.022f, cap = StrokeCap.Round),
                        alpha = al
                    )
                    OwlState.DONE -> drawArc(
                        color = Color(0xFF2A2340),
                        startAngle = 195f, sweepAngle = 150f, useCenter = false,
                        topLeft = Offset(ex - eyeR * 0.62f, eyeY - eyeR * 0.55f),
                        size = Size(eyeR * 1.24f, eyeR * 1.05f),
                        style = Stroke(width = s * 0.024f, cap = StrokeCap.Round),
                        alpha = al
                    )
                    else -> {
                        drawOval(
                            color = Color(0xFFFFFFFF),
                            topLeft = Offset(ex - eyeR, eyeY - eyeR * blinkK),
                            size = Size(eyeR * 2f, eyeR * 2f * blinkK),
                            alpha = al
                        )
                        if (blinkK > 0.45f) {
                            val pupX = ex + a.pupilX * s * 0.048f
                            val pupY = eyeY + a.pupilY * s * 0.042f
                            val pr = s * 0.076f
                            drawCircle(Color(0xFF2A2340), pr, Offset(pupX, pupY), alpha = al)
                            drawCircle(
                                color = Color(0xFFFFFFFF),
                                radius = pr * 0.34f,
                                center = Offset(pupX - pr * 0.36f, pupY - pr * 0.40f),
                                alpha = al * 0.95f
                            )
                        }
                    }
                }
            }

            // 금테 안경
            val gold = Color(0xFFE8B33A)
            val gR = s * 0.160f
            for (sgn in listOf(-1f, 1f)) {
                drawCircle(gold, gR, Offset(sgn * eyeDx, eyeY), style = Stroke(width = s * 0.015f), alpha = al)
            }
            drawLine(gold, Offset(-eyeDx + gR * 0.90f, eyeY), Offset(eyeDx - gR * 0.90f, eyeY), strokeWidth = s * 0.014f, alpha = al)
            drawLine(gold, Offset(-eyeDx - gR, eyeY - s * 0.005f), Offset(-s * 0.30f, eyeY - s * 0.03f), strokeWidth = s * 0.012f, alpha = al)
            drawLine(gold, Offset(eyeDx + gR, eyeY - s * 0.005f), Offset(s * 0.30f, eyeY - s * 0.03f), strokeWidth = s * 0.012f, alpha = al)

            // 부리
            val beak = Path().apply {
                moveTo(0f, -s * 0.020f)
                lineTo(s * 0.046f, s * 0.032f)
                lineTo(0f, s * 0.080f)
                lineTo(-s * 0.046f, s * 0.032f)
                close()
            }
            drawPath(beak, Color(0xFFE8A54A), alpha = al)

            // 마법 지팡이
            val wandPivot = Offset(-s * 0.30f, s * 0.02f)
            val raised = a.wandRaise
            val tipX = wandPivot.x - s * (0.06f + 0.11f * raised)
            val tipY = wandPivot.y - s * (0.10f + 0.26f * raised)
            rotate(a.wandSpin * 180f / PI.toFloat(), pivot = wandPivot) {
                drawLine(
                    color = Color(0xFF8A6A46),
                    start = wandPivot,
                    end = Offset(tipX, tipY),
                    strokeWidth = s * 0.024f,
                    cap = StrokeCap.Round,
                    alpha = al
                )
                drawPath(starPath(tipX, tipY, s * (0.052f + 0.014f * raised)), Color(0xFFFFD766), alpha = al)

                if (a.glow > 0.02f) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFFFE9A8).copy(alpha = (0.60f * a.glow).coerceIn(0f, 1f) * al),
                                Color(0x00FFE9A8)
                            ),
                            center = Offset(tipX, tipY),
                            radius = s * 0.24f
                        ),
                        radius = s * 0.24f,
                        center = Offset(tipX, tipY)
                    )
                }

                // 완료 반짝임
                if (a.sparkle > 0.02f) {
                    val k = a.sparkle
                    val spots = listOf(
                        Offset(tipX - s * 0.10f, tipY - s * 0.06f),
                        Offset(tipX + s * 0.09f, tipY - s * 0.10f),
                        Offset(tipX + s * 0.02f, tipY + s * 0.10f),
                        Offset(tipX - s * 0.13f, tipY + s * 0.05f)
                    )
                    spots.forEachIndexed { idx, o ->
                        val rr = s * (0.018f + 0.020f * k) * (if (idx % 2 == 0) 1f else 0.7f)
                        drawPath(sparkPath(o.x, o.y, rr), Color(0xFFFFF3C4), alpha = (k * al).coerceIn(0f, 1f))
                    }
                }
            }

            // 오류 물음표
            if (state == OwlState.ERROR) {
                qPaint.color = android.graphics.Color.argb((255 * al).toInt(), 232, 179, 58)
                qPaint.textSize = s * 0.30f
                drawContext.canvas.nativeCanvas.drawText("?", 0f, -s * 0.62f, qPaint)
            }

            // 잠자는 표시
            if (state == OwlState.SLEEP) {
                qPaint.color = android.graphics.Color.argb((170 * al).toInt(), 210, 200, 245)
                qPaint.textSize = s * 0.16f
                drawContext.canvas.nativeCanvas.drawText("z", s * 0.30f, -s * 0.50f, qPaint)
                qPaint.textSize = s * 0.12f
                drawContext.canvas.nativeCanvas.drawText("z", s * 0.40f, -s * 0.60f, qPaint)
            }
        }
    }
}
