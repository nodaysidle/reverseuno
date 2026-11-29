package com.nodaysidle.reverseuno.stt

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.Base64

internal sealed interface VoxtralEvent {
    data object SessionCreated : VoxtralEvent
    data object SessionUpdated : VoxtralEvent
    data class Delta(val text: String) : VoxtralEvent
    data class Done(val text: String, val language: String?) : VoxtralEvent
    data class Error(val message: String) : VoxtralEvent
    data object Ignored : VoxtralEvent
}

/** Returns a 2-letter ISO 639-1 code when explicitly pinned; null for "auto", "multi", or blank. */
internal fun pinnedIsoLanguage(language: String): String? {
    val clean = language.trim().lowercase()
    if (clean.isEmpty() || clean == "auto" || clean == "multi") return null
    return clean.takeIf { it.length == 2 && it.all(Char::isLetter) }
}

internal fun voxtralRequestUrl(model: String): String =
    "https://api.mistral.ai/v1/audio/transcriptions/realtime".toHttpUrl().newBuilder()
        .addQueryParameter("model", model)
        .build()
        .toString()
        .replaceFirst("https://", "wss://")

internal fun voxtralSessionUpdatePayload(
    language: String,
    keyterms: List<String>,
    sampleRate: Int = WAV_SAMPLE_RATE,
    delayMs: Int = DEFAULT_STREAMING_DELAY_MS,
): String {
    val audioFormat = JSONObject()
        .put("encoding", "pcm_s16le")
        .put("sample_rate", sampleRate)
    val session = JSONObject()
        .put("audio_format", audioFormat)
        .put("target_streaming_delay_ms", delayMs)
    pinnedIsoLanguage(language)?.let { session.put("language", it) }
    val bias = keyterms.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .toList()
    if (bias.isNotEmpty()) {
        val arr = JSONArray()
        bias.forEach { arr.put(it) }
        session.put("context_bias", arr)
    }
    return JSONObject()
        .put("type", "session.update")
        .put("session", session)
        .toString()
}

internal fun voxtralAudioAppendPayload(pcm: ByteArray): String =
    JSONObject()
        .put("type", "input_audio.append")
        .put("audio", Base64.getEncoder().encodeToString(pcm))
        .toString()

internal fun parseVoxtralMessage(raw: String): VoxtralEvent = runCatching {
    val json = JSONObject(raw)
    when (json.optString("type")) {
        "session.created" -> VoxtralEvent.SessionCreated
        "session.updated" -> VoxtralEvent.SessionUpdated
        "transcription.text.delta" -> VoxtralEvent.Delta(json.optString("text"))
        "transcription.done" -> VoxtralEvent.Done(
            text = json.optString("text"),
            language = json.optString("language").takeIf { it.isNotBlank() },
        )
        "error" -> {
            val errObj = json.optJSONObject("error")
            val msg = errObj?.optString("message")?.ifBlank { null }
                ?: json.optString("message").ifBlank { null }
                ?: json.optString("detail").ifBlank { null }
                ?: "stream error"
            VoxtralEvent.Error(msg)
        }
        else -> VoxtralEvent.Ignored
    }
}.getOrDefault(VoxtralEvent.Ignored)

private const val TAG = "VoxtralStream"
private const val DEFAULT_STREAMING_DELAY_MS = 480
private const val FINISH_TIMEOUT_MS = 3_500L
private const val INPUT_AUDIO_END = """{"type":"input_audio.end"}"""

private fun logI(msg: String) { runCatching { Log.i(TAG, msg) } }
private fun logW(msg: String) { runCatching { Log.w(TAG, msg) } }

/**
 * Live transcription over Mistral Voxtral 3 Realtime WebSocket API.
 * Queues PCM16 mono 16 kHz frames until `session.updated`, then streams `input_audio.append`
 * base64 frames and accumulates `transcription.text.delta` until `transcription.done`.
 */
class VoxtralStreamingClient(
    apiKey: String,
    private val language: String,
    private val keyterms: List<String>,
    private val model: String = "voxtral-mini-transcribe-realtime-3",
    connect: (Request, WebSocketListener) -> WebSocket = { request, listener ->
        DeepgramStreamingClient.HTTP.newWebSocket(request, listener)
    },
) : StreamingStt {
    private val _interim = MutableStateFlow("")
    override val interim: StateFlow<String> = _interim
    @Volatile override var droppedAudio = false
        private set

    private val lock = Any()
    private val queued = ArrayDeque<ByteArray>()
    private val deltas = StringBuilder()
    private var doneText: String? = null
    private var detectedLanguage: String? = null
    private var sessionReady = false
    private var endSent = false
    @Volatile private var failure: String? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile private var finishing = false
    private val createdAt = System.currentTimeMillis()
    private val closed = CompletableDeferred<Unit>()

    init {
        require(apiKey.isNotBlank()) { "Mistral API key is missing" }
        val request = Request.Builder()
            .url(voxtralRequestUrl(model))
            .header("Authorization", "Bearer $apiKey")
            .build()
        socket = connect(request, Listener())
    }

    override fun send(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val ws = socket ?: return
        val readyToSend = synchronized(lock) {
            if (!sessionReady) {
                if (queued.size >= MAX_PENDING_FRAMES) {
                    queued.removeFirst()
                    droppedAudio = true
                }
                queued.addLast(pcm)
                false
            } else {
                true
            }
        }
        if (readyToSend) {
            if (!ws.send(voxtralAudioAppendPayload(pcm))) {
                droppedAudio = true
            }
        }
    }

    override suspend fun finish(): SttResult? {
        val ws = socket ?: return null
        val finishStarted = System.currentTimeMillis()
        finishing = true
        val shouldSendEndNow = synchronized(lock) {
            if (sessionReady && !endSent) {
                endSent = true
                true
            } else {
                false
            }
        }
        if (shouldSendEndNow) {
            runCatching { ws.send(INPUT_AUDIO_END) }
        }
        val timedOut = withTimeoutOrNull(FINISH_TIMEOUT_MS) { closed.await() } == null
        val text = synchronized(lock) {
            (doneText?.takeIf { it.isNotBlank() } ?: deltas.toString()).trim()
        }
        if (timedOut) {
            droppedAudio = true
            logW("finish timed out after ${FINISH_TIMEOUT_MS}ms (textLen=${text.length}, failure=$failure)")
            runCatching { ws.cancel() }
        } else {
            logI("finish completed in ${System.currentTimeMillis() - finishStarted}ms (dropped=$droppedAudio, failure=$failure)")
            runCatching { ws.close(1000, "done") }
        }
        failure?.let { reason ->
            if (text.isBlank()) {
                runCatching { ws.cancel() }
                error("Mistral: $reason")
            }
        }
        if (text.isBlank()) return null
        return SttResult(text, detectedLanguage ?: language)
    }

    override fun cancel() {
        runCatching { socket?.cancel() }
        closed.complete(Unit)
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            logI("ws opened in ${System.currentTimeMillis() - createdAt}ms")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            when (val event = parseVoxtralMessage(text)) {
                VoxtralEvent.SessionCreated -> {
                    webSocket.send(voxtralSessionUpdatePayload(language, keyterms))
                }
                VoxtralEvent.SessionUpdated -> {
                    val pending: List<ByteArray>
                    val sendEnd: Boolean
                    synchronized(lock) {
                        sessionReady = true
                        pending = queued.toList()
                        queued.clear()
                        sendEnd = finishing && !endSent
                        if (sendEnd) endSent = true
                    }
                    pending.forEach { chunk ->
                        if (!webSocket.send(voxtralAudioAppendPayload(chunk))) {
                            droppedAudio = true
                        }
                    }
                    if (sendEnd) {
                        runCatching { webSocket.send(INPUT_AUDIO_END) }
                    }
                }
                is VoxtralEvent.Delta -> {
                    if (event.text.isNotEmpty()) {
                        synchronized(lock) { deltas.append(event.text) }
                    }
                }
                is VoxtralEvent.Done -> {
                    synchronized(lock) {
                        if (event.text.isNotBlank()) doneText = event.text
                        if (event.language != null) detectedLanguage = event.language
                    }
                    closed.complete(Unit)
                }
                is VoxtralEvent.Error -> {
                    droppedAudio = true
                    failure = event.message
                    closed.complete(Unit)
                }
                VoxtralEvent.Ignored -> Unit
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            droppedAudio = true
            val http = response?.let { "HTTP ${it.code} " }.orEmpty()
            failure = "$http${t.message ?: "socket failure"}".trim()
            logW("ws failure after ${System.currentTimeMillis() - createdAt}ms: $failure")
            closed.complete(Unit)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            if (!finishing) droppedAudio = true
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (!finishing) droppedAudio = true
            closed.complete(Unit)
        }
    }
}
