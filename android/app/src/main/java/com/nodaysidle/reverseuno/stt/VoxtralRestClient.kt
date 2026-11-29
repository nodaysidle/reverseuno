package com.nodaysidle.reverseuno.stt

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File

internal const val VOXTRAL_REST_URL = "https://api.mistral.ai/v1/audio/transcriptions"

internal fun parseVoxtralRestResponse(payload: String, fallbackLanguage: String): SttResult {
    val root = JSONObject(payload)
    val text = root.optString("text").trim()
    val detected = root.optString("language").takeIf { it.isNotBlank() && it != "null" }
    return SttResult(text, detected ?: fallbackLanguage)
}

/**
 * Direct one-shot transcription via Mistral Voxtral 3 `/v1/audio/transcriptions` multipart endpoint.
 * Used for retries, dropped-stream recovery, and cross-provider fallback.
 */
class VoxtralRestClient(
    private val apiKey: String,
    private val model: String = "voxtral-small-transcribe-3-0",
    private val client: OkHttpClient = DeepgramRestClient.HTTP,
) {
    suspend fun transcribe(
        audio: File,
        language: String,
        keyterms: List<String>,
        compressed: File? = null,
    ): SttResult = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) { "Mistral API key is missing" }
        require(audio.length() > 0) { "No audio to transcribe" }

        var (code, payload) = sendWithRetry(compressed ?: audio, language, keyterms)
        if (compressed != null && shouldResendAsWav(code)) {
            Log.w(TAG, "Mistral rejected .${compressed.extension} ($code); sending the WAV")
            val wav = sendWithRetry(audio, language, keyterms)
            code = wav.first
            payload = wav.second
        }
        check(code in 200..299) { "Mistral $code: ${payload.take(240)}" }
        parseVoxtralRestResponse(payload, language)
    }

    private fun sendWithRetry(file: File, language: String, keyterms: List<String>): Pair<Int, String> {
        var attempt = 0
        while (true) {
            val result = try {
                sendOnce(file, language, keyterms)
            } catch (e: java.io.InterruptedIOException) {
                if (attempt >= RETRY_MAX_ATTEMPTS) throw e
                attempt++
                Log.w(TAG, "Mistral REST timed out; retrying ($attempt/$RETRY_MAX_ATTEMPTS)")
                continue
            }
            val (code, payload, retryAfterSeconds) = result
            val decision = retryDecision(code, attempt, retryAfterSeconds)
            if (!decision.retry) return code to payload
            attempt++
            try {
                Thread.sleep(decision.delayMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return code to payload
            }
        }
    }

    private fun sendOnce(file: File, language: String, keyterms: List<String>): Triple<Int, String, Long?> {
        val contentType = when (file.extension.lowercase()) {
            "ogg", "opus" -> "audio/ogg"
            else -> "audio/wav"
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("file", file.name, file.asRequestBody(contentType.toMediaType()))
            .apply {
                pinnedIsoLanguage(language)?.let { addFormDataPart("language", it) }
                keyterms.asSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .forEach { addFormDataPart("context_bias", it) }
            }
            .build()

        val request = Request.Builder()
            .url(VOXTRAL_REST_URL)
            .header("Authorization", "Bearer $apiKey")
            .post(body)
            .build()
        return client.newCall(request).execute().use { response ->
            Triple(
                response.code,
                response.body?.string().orEmpty(),
                response.header("Retry-After")?.trim()?.toLongOrNull(),
            )
        }
    }

    private companion object {
        const val TAG = "VoxtralRest"
    }
}
