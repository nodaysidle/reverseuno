package com.nodaysidle.reverseuno.stt

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class VoxtralProtocolTest {
    @Test
    fun requestUrlUsesRealtimeEndpointAndModel() {
        val url = voxtralRequestUrl("voxtral-mini-transcribe-realtime-3")
        assertEquals(
            "wss://api.mistral.ai/v1/audio/transcriptions/realtime?model=voxtral-mini-transcribe-realtime-3",
            url,
        )
    }

    @Test
    fun sessionUpdateEncodesAudioFormatDelayLanguageAndContextBias() {
        val pinned = JSONObject(
            voxtralSessionUpdatePayload("sl", listOf("reverseuno", "Kurek", "reverseuno", "  ")),
        )
        assertEquals("session.update", pinned.getString("type"))
        val session = pinned.getJSONObject("session")
        assertEquals(480, session.getInt("target_streaming_delay_ms"))
        assertEquals("sl", session.getString("language"))
        val fmt = session.getJSONObject("audio_format")
        assertEquals("pcm_s16le", fmt.getString("encoding"))
        assertEquals(16000, fmt.getInt("sample_rate"))
        val bias = session.getJSONArray("context_bias")
        assertEquals(2, bias.length())
        assertEquals("reverseuno", bias.getString(0))
        assertEquals("Kurek", bias.getString(1))

        val multi = JSONObject(voxtralSessionUpdatePayload("multi", emptyList())).getJSONObject("session")
        assertFalse(multi.has("language"))
        assertFalse(multi.has("context_bias"))

        val auto = JSONObject(voxtralSessionUpdatePayload("auto", emptyList())).getJSONObject("session")
        assertFalse(auto.has("language"))
    }

    @Test
    fun audioAppendBase64EncodesPcmChunk() {
        val pcm = byteArrayOf(0x01, 0x02, 0x7F, -1)
        val json = JSONObject(voxtralAudioAppendPayload(pcm))
        assertEquals("input_audio.append", json.getString("type"))
        val decoded = Base64.getDecoder().decode(json.getString("audio"))
        assertTrue(pcm.contentEquals(decoded))
    }

    @Test
    fun parsesSessionDeltasDoneAndErrors() {
        assertEquals(
            VoxtralEvent.SessionCreated,
            parseVoxtralMessage("""{"type":"session.created","session":{"id":"s1"}}"""),
        )
        assertEquals(
            VoxtralEvent.SessionUpdated,
            parseVoxtralMessage("""{"type":"session.updated"}"""),
        )
        assertEquals(
            VoxtralEvent.Delta("Hello "),
            parseVoxtralMessage("""{"type":"transcription.text.delta","text":"Hello "}"""),
        )
        assertEquals(
            VoxtralEvent.Done("Hello world.", "en"),
            parseVoxtralMessage("""{"type":"transcription.done","text":"Hello world.","language":"en"}"""),
        )
        assertEquals(
            VoxtralEvent.Error("invalid audio"),
            parseVoxtralMessage("""{"type":"error","error":{"message":"invalid audio"}}"""),
        )
        assertEquals(VoxtralEvent.Ignored, parseVoxtralMessage("not json"))
    }

    @Test
    fun parsesRestResponseWithFallbackLanguage() {
        val withLang = parseVoxtralRestResponse("""{"text":"  Živjo svet  ","language":"sl"}""", "en")
        assertEquals(SttResult("Živjo svet", "sl"), withLang)

        val nullLang = parseVoxtralRestResponse("""{"text":"Hello world","language":null}""", "multi")
        assertEquals(SttResult("Hello world", "multi"), nullLang)

        assertNull(pinnedIsoLanguage("auto"))
        assertNull(pinnedIsoLanguage("multi"))
        assertEquals("sl", pinnedIsoLanguage("SL"))
    }

    @Test
    fun deepgramRestUrlSupportsMultiLanguageHintsAndMipOptOut() {
        val url = deepgramRestUrl("nova-3", "multi", listOf("reverseuno"), listOf("en", "sl"))
        assertTrue(url.contains("language=multi"))
        assertTrue(url.contains("language_hint=en"))
        assertTrue(url.contains("language_hint=sl"))
        assertTrue(url.contains("mip_opt_out=true"))
        assertTrue(url.contains("keyterm=reverseuno"))
    }
}
