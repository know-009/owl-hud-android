package com.know.owlhud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 복잡한 질문만 클라우드로 보낸다. 키는 설정 화면에서 사용자가 넣은 값만 쓴다.
 * Groq(무료·빠름)를 우선하고, 없으면 Gemini를 쓴다.
 */
class AiClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val systemPrompt =
        "너는 레노버 Y700 태블릿 아래쪽 HUD 카드에 표시되는 음성 비서 '부엉이'다. " +
            "한국어로만, 두 문장 이내(최대 120자)로 핵심만 답한다. 목록·마크다운·이모지 금지. " +
            "모르면 모른다고 짧게 말한다."

    suspend fun ask(settings: OwlSettings, prompt: String): String = withContext(Dispatchers.IO) {
        when {
            settings.provider == "gemini" && settings.geminiKey.isNotBlank() -> gemini(settings.geminiKey, prompt)
            settings.groqKey.isNotBlank() -> groq(settings.groqKey, prompt)
            settings.geminiKey.isNotBlank() -> gemini(settings.geminiKey, prompt)
            else -> throw IllegalStateException("AI 키가 없어요. 설정(⚙)에서 넣어 주세요.")
        }
    }

    private fun groq(key: String, prompt: String): String {
        val body = JSONObject().apply {
            put("model", "llama-3.3-70b-versatile")
            put("temperature", 0.4)
            put("max_tokens", 320)
            put(
                "messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", prompt))
                }
            )
        }
        val req = Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        http.newCall(req).execute().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw RuntimeException(if (res.code == 401) "Groq 키가 올바르지 않아요" else "Groq 오류 ${res.code}")
            }
            val content = JSONObject(text)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
            return content.trim().take(400)
        }
    }

    private fun gemini(key: String, prompt: String): String {
        val models = listOf("gemini-2.0-flash", "gemini-1.5-flash")
        var lastError = "Gemini 오류"
        for (model in models) {
            val body = JSONObject().apply {
                put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                )
                put(
                    "contents", JSONArray().put(
                        JSONObject().apply {
                            put("role", "user")
                            put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                        }
                    )
                )
                put("generationConfig", JSONObject().put("temperature", 0.4).put("maxOutputTokens", 320))
            }
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody(jsonType))
                .build()
            http.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (res.code == 404) {
                    lastError = "Gemini 모델을 찾을 수 없어요"
                    return@use
                }
                if (!res.isSuccessful) {
                    throw RuntimeException(
                        when (res.code) {
                            400 -> "Gemini 요청이 거절됐어요 (키 확인)"
                            403 -> "Gemini 키 권한이 없어요"
                            else -> "Gemini 오류 ${res.code}"
                        }
                    )
                }
                val candidates = JSONObject(text).optJSONArray("candidates") ?: JSONArray()
                if (candidates.length() == 0) throw RuntimeException("Gemini 응답이 비었어요")
                val parts = candidates.getJSONObject(0)
                    .optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
                if (parts.length() == 0) throw RuntimeException("Gemini 응답이 비었어요")
                return parts.getJSONObject(0).optString("text").trim().take(400)
            }
        }
        throw RuntimeException(lastError)
    }
}
