package com.know.owlhud

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** 부엉이 울음의 감정 프리셋. */
enum class Mood { WAKE, THINK, DONE, FAIL, GREET, EXCITED, CALM }

/**
 * 실시간 사인파 + 배음 합성기. TTS도, 고정 MP3 반복도 쓰지 않는다.
 * 매번 음높이(±10%)·길이·억양을 살짝 바꿔 살아 있는 느낌을 만든다.
 * 0.35초 이내로 짧게 재생하며 오디오 포커스를 요청하지 않아 게임·영상 소리를 방해하지 않는다.
 */
class OwlSynth {

    @Volatile
    var enabled: Boolean = true

    private val rate = 44100

    private class Seg(
        val f0: Float,
        val f1: Float,
        val dur: Float,
        val amp: Float,
        val harm: Float = 0.22f,
        val vibHz: Float = 6f,
        val vibDepth: Float = 0.03f,
        val attack: Float = 0.12f,
        val release: Float = 0.45f
    )

    fun play(mood: Mood) {
        if (!enabled) return
        val job = Runnable { runCatching { render(mood) } }
        Thread(job, "owl-synth").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
    }

    private fun segments(mood: Mood): List<Seg> = when (mood) {
        // "뿌-잉?" 궁금한 상승
        Mood.WAKE -> listOf(
            Seg(520f, 790f, 0.15f, 0.22f, vibHz = 7f, vibDepth = 0.04f),
            Seg(700f, 570f, 0.11f, 0.16f, release = 0.55f)
        )
        // "삐로로" 잔잔한 반복
        Mood.THINK -> listOf(
            Seg(430f, 475f, 0.09f, 0.14f, vibHz = 9f, vibDepth = 0.06f),
            Seg(475f, 430f, 0.09f, 0.12f),
            Seg(440f, 505f, 0.09f, 0.12f, release = 0.5f)
        )
        // "삐용~!" 밝은 상승
        Mood.DONE -> listOf(
            Seg(660f, 1040f, 0.18f, 0.23f, harm = 0.3f),
            Seg(1040f, 1170f, 0.08f, 0.11f, release = 0.6f)
        )
        // "우웅…" 조용한 하강
        Mood.FAIL -> listOf(
            Seg(520f, 335f, 0.24f, 0.19f, harm = 0.12f, vibHz = 4f, vibDepth = 0.05f, release = 0.65f)
        )
        // "삐빅!" 두 번
        Mood.GREET -> listOf(
            Seg(600f, 770f, 0.08f, 0.20f),
            Seg(0f, 0f, 0.05f, 0f),
            Seg(770f, 910f, 0.09f, 0.17f, release = 0.55f)
        )
        // 신남
        Mood.EXCITED -> listOf(
            Seg(720f, 1150f, 0.06f, 0.20f),
            Seg(930f, 1330f, 0.06f, 0.18f),
            Seg(1120f, 1520f, 0.07f, 0.15f, release = 0.6f)
        )
        // 나긋나긋
        Mood.CALM -> listOf(
            Seg(385f, 360f, 0.26f, 0.13f, harm = 0.10f, vibHz = 4f, vibDepth = 0.03f, release = 0.6f)
        )
    }

    private fun envelope(p: Float, attack: Float, release: Float): Float {
        val a = if (attack <= 0f) 1f else (p / attack).coerceAtMost(1f)
        val r = if (release <= 0f) 1f else ((1f - p) / release).coerceAtMost(1f)
        return (a * r).coerceIn(0f, 1f)
    }

    private fun render(mood: Mood) {
        val rnd = Random(System.nanoTime())
        val pitch = 0.9f + rnd.nextFloat() * 0.2f     // ±10%
        val speed = 0.92f + rnd.nextFloat() * 0.16f    // 길이 변주
        val segs = segments(mood)

        var totalSamples = rate * 30 / 1000
        for (seg in segs) totalSamples += (seg.dur * speed * rate).toInt() + 1

        val buf = FloatArray(totalSamples)
        var i = 0
        for (seg in segs) {
            val len = (seg.dur * speed * rate).toInt().coerceAtLeast(1)
            var phase = 0.0
            for (k in 0 until len) {
                if (i >= totalSamples) break
                val p = k.toFloat() / len
                val f = (seg.f0 + (seg.f1 - seg.f0) * p) * pitch
                phase += 2.0 * PI * f / rate
                val vib = 1.0 + seg.vibDepth * sin(2.0 * PI * seg.vibHz * k / rate)
                val s = sin(phase * vib) +
                    sin(phase * 2.0 * vib) * seg.harm +
                    sin(phase * 3.0 * vib) * seg.harm * 0.3
                val env = envelope(p, seg.attack, seg.release)
                // 아주 낮은 레벨의 공기감(노이즈)을 살짝 더해 월-E 느낌을 준다
                val air = if (seg.amp > 0f) (rnd.nextFloat() - 0.5f) * 0.012f * env else 0f
                buf[i] = ((s * env * seg.amp).toFloat() + air).coerceIn(-0.9f, 0.9f)
                i++
            }
        }

        val pcm = ShortArray(totalSamples)
        for (k in 0 until totalSamples) pcm[k] = (buf[k] * 32767f).toInt().toShort()

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()

        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((pcm.size * 1000L / rate) + 90L)
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}
