package com.know.owlhud

/** 사용자 발화가 뜻하는 일. 단순 제어는 즉시 실행하고, 복잡한 질문만 클라우드 AI로 보낸다. */
sealed class Intent {
    object Greet : Intent()
    object Sleep : Intent()
    object Mute : Intent()
    data class Volume(val delta: Int) : Intent()
    data class SetVolume(val percent: Int) : Intent()
    data class Media(val action: String) : Intent()
    data class Timer(val seconds: Int, val label: String) : Intent()
    data class Search(val query: String, val engine: String) : Intent()
    data class Memo(val text: String) : Intent()
    data class Ai(val prompt: String) : Intent()
}

/**
 * 온디바이스 경량 의도 파서. 모델 없이 규칙·키워드 점수로 0.1초 안에 분류한다.
 */
object IntentParser {

    private val UP = listOf("올려", "높여", "크게", "키워", "올리", "업시켜", "볼륨업")
    private val DOWN = listOf("줄여", "낮춰", "작게", "내려", "다운", "줄이")
    private val SEARCH_VERBS = listOf("검색해줘", "검색해", "검색", "찾아줘", "찾아봐", "쳐줘", "서치해줘", "열어줘", "보여줘")
    private val TIMER_HINTS = listOf("타이머", "알려", "뒤", "후", "남았", "맞춰")

    fun parse(raw: String): Intent {
        val text = raw.trim()
        if (text.isEmpty()) return Intent.Ai(text)
        val c = text.replace(Regex("\\s+"), "")

        // 인사
        if (listOf("안녕", "반가", "잘잤", "좋은아침", "고마워").any { c.contains(it) }) return Intent.Greet()
        if (listOf("잘자", "쉬어", "절전", "자리비움").any { c.contains(it) }) return Intent.Sleep()

        // 볼륨
        Regex("볼륨\\s*(\\d{1,3})").find(text)?.let {
            val v = it.groupValues[1].toIntOrNull() ?: return@let
            return Intent.SetVolume(v.coerceIn(0, 100))
        }
        if (c.contains("음소거") || c.contains("무음으로") || c.contains("소리꺼")) return Intent.Mute()
        if (c.contains("볼륨") || c.contains("음량") || c.contains("소리")) {
            if (UP.any { c.contains(it) }) return Intent.Volume(1)
            if (DOWN.any { c.contains(it) }) return Intent.Volume(-1)
        }

        // 미디어 (다음/이전을 재생보다 먼저 본다)
        if (c.contains("다음") || c.contains("넘겨") || c.contains("넥스트")) return Intent.Media("next")
        if (c.contains("이전") || c.contains("앞으로") || c.contains("프리비어스")) return Intent.Media("prev")
        if (listOf("일시정지", "멈춰", "멈춰줘", "정지", "재생", "틀어", "플레이", "계속재생", "재생해").any { c.contains(it) }) {
            return Intent.Media("play_pause")
        }

        // 타이머
        val hasTimerHint = TIMER_HINTS.any { c.contains(it) }
        if (hasTimerHint) {
            Regex("(\\d{1,3})\\s*분").find(text)?.let { m ->
                val min = m.groupValues[1].toIntOrNull() ?: return@let
                if (min in 1..600) return Intent.Timer(min * 60, "${min}분")
            }
            Regex("(\\d{1,3})\\s*초").find(text)?.let { m ->
                val sec = m.groupValues[1].toIntOrNull() ?: return@let
                if (sec in 1..3600) return Intent.Timer(sec, "${sec}초")
            }
        }

        // 검색 / 열기
        val verb = SEARCH_VERBS.firstOrNull { text.contains(it) }
        if (verb != null) {
            var q = text.substringBefore(verb).trim()
            q = q.replace(Regex("^(유튜브|네이버|구글|지도|크롬|브라우저)(에서|으로|로|에)?\\s*"), "").trim()
            q = q.trimEnd('를', '을', '좀', ' ')
            if (q.length >= 1 && q != "이거" && q != "그거") {
                val engine = when {
                    c.contains("유튜브") -> "youtube"
                    c.contains("지도") || c.contains("맵") -> "map"
                    c.contains("네이버") -> "naver"
                    else -> "google"
                }
                return Intent.Search(q, engine)
            }
        }

        // 메모
        if (c.startsWith("메모") || c.contains("적어줘") || c.contains("기록해")) {
            val t = text
                .removePrefix("메모")
                .removeSuffix("적어줘")
                .removeSuffix("적어")
                .trim()
                .trim(',', '.', ' ')
            if (t.isNotEmpty()) return Intent.Memo(t)
        }

        return Intent.Ai(text)
    }
}
