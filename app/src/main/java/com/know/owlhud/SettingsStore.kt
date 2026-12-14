package com.know.owlhud

import android.content.Context

/**
 * 앱 설정. API 키와 PC 주소는 오직 이 기기의 앱 전용 저장소(SharedPreferences)에만 둔다.
 * 저장소나 코드에는 어떤 키도 하드코딩하지 않는다.
 */
data class OwlSettings(
    val provider: String = "groq",      // "groq" | "gemini"
    val groqKey: String = "",
    val geminiKey: String = "",
    val pcUrl: String = "",             // 예: ws://192.168.0.12:8765
    val wakeEnabled: Boolean = true,    // 호출어 상시 감지
    val soundEnabled: Boolean = true,   // 부엉이 울음 합성
    val cameraEnabled: Boolean = true   // 시선 추적
) {
    val hasAiKey: Boolean get() = groqKey.isNotBlank() || geminiKey.isNotBlank()
}

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("owl_hud_settings", Context.MODE_PRIVATE)

    fun load(): OwlSettings = OwlSettings(
        provider = prefs.getString("provider", "groq") ?: "groq",
        groqKey = prefs.getString("groqKey", "") ?: "",
        geminiKey = prefs.getString("geminiKey", "") ?: "",
        pcUrl = prefs.getString("pcUrl", "") ?: "",
        wakeEnabled = prefs.getBoolean("wakeEnabled", true),
        soundEnabled = prefs.getBoolean("soundEnabled", true),
        cameraEnabled = prefs.getBoolean("cameraEnabled", true)
    )

    fun save(s: OwlSettings) {
        prefs.edit()
            .putString("provider", s.provider)
            .putString("groqKey", s.groqKey.trim())
            .putString("geminiKey", s.geminiKey.trim())
            .putString("pcUrl", s.pcUrl.trim())
            .putBoolean("wakeEnabled", s.wakeEnabled)
            .putBoolean("soundEnabled", s.soundEnabled)
            .putBoolean("cameraEnabled", s.cameraEnabled)
            .apply()
    }

    /** 음성 메모. 기기에만 짧게 남긴다. */
    fun appendMemo(text: String) {
        val old = prefs.getString("memos", "") ?: ""
        val stamp = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.KOREA).format(java.util.Date())
        val line = "[$stamp] $text"
        prefs.edit().putString("memos", if (old.isBlank()) line else "$old\n$line").apply()
    }

    fun memos(): String = prefs.getString("memos", "") ?: ""
}
