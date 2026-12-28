package com.pixelreveal.elevenlabs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.elevenlabs.ElevenLabsClient.AudioResult;
import com.pixelreveal.elevenlabs.ElevenLabsClient.Response;
import com.pixelreveal.elevenlabs.ElevenLabsClient.SfxRequest;
import com.pixelreveal.elevenlabs.ElevenLabsClient.TtsRequest;
import com.pixelreveal.elevenlabs.ElevenLabsClient.VoiceSettings;
import com.pixelreveal.narration.NarrationTextUtil;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ElevenLabsClientTest {
    private static final String SECRET_KEY = "sk_test_super_secret_key_12345";
    private final ObjectMapper mapper = new ObjectMapper();

    private ElevenLabsProperties props(String apiKey, int maxRetries) {
        return new ElevenLabsProperties(
                "https://api.elevenlabs.io",
                apiKey,
                5,
                10,
                maxRetries,
                50,
                "eleven_multilingual_v2",
                "eleven_text_to_sound_v2",
                "mp3_44100_128",
                Map.of("en-US", "voice-en", "pt-BR", "voice-pt")
        );
    }

    private static byte[] mockAudioBytes() {
        byte[] b = new byte[64];
        for (int i = 0; i < b.length; i++) b[i] = (byte) (i + 1);
        return b;
    }

    @Test
    void ttsSucceedsAndRespectsAudioTagModelSupport() {
        List<String> capturedBodies = new ArrayList<>();
        List<String> capturedUrls = new ArrayList<>();
        ElevenLabsClient client = new ElevenLabsClient(
                props(SECRET_KEY, 2),
                mapper,
                (method, uri, headers, body, timeout) -> {
                    assertEquals(SECRET_KEY, headers.get("xi-api-key"));
                    capturedUrls.add(uri.toString());
                    capturedBodies.add(new String(body, StandardCharsets.UTF_8));
                    return new Response(200,
                            Map.of("request-id", List.of("req-1"), "character-cost", List.of("22")),
                            mockAudioBytes());
                },
                ms -> {}
        );

        // eleven_v3 preserves expressive audio tags
        AudioResult v3 = client.textToSpeech(new TtsRequest(
                "[excited] It's a turtle!", "en-US", "voice-en", "eleven_v3", null, VoiceSettings.defaults()));
        assertEquals("req-1", v3.requestId());
        assertEquals(22, v3.characterCost());
        assertTrue(capturedUrls.get(0).contains("/v1/text-to-speech/voice-en"));
        assertTrue(capturedBodies.get(0).contains("[excited] It's a turtle!"));

        // eleven_multilingual_v2 strips expressive tags so they are never read aloud
        client.textToSpeech(new TtsRequest(
                "[curious] É uma tartaruga!", "pt-BR", "voice-pt", "eleven_multilingual_v2", null, VoiceSettings.defaults()));
        assertFalse(capturedBodies.get(1).contains("[curious]"));
        assertTrue(capturedBodies.get(1).contains("É uma tartaruga!"));
        assertEquals(2, client.recentUsage().size());
    }

    @Test
    void soundEffectsEndpointWorks() {
        List<String> urls = new ArrayList<>();
        ElevenLabsClient client = new ElevenLabsClient(
                props(SECRET_KEY, 1),
                mapper,
                (method, uri, headers, body, timeout) -> {
                    urls.add(uri.toString());
                    String payload = new String(body, StandardCharsets.UTF_8);
                    assertTrue(payload.contains("bubble pop"));
                    return new Response(200, Map.of("request-id", List.of("sfx-1")), mockAudioBytes());
                },
                ms -> {}
        );

        AudioResult res = client.textToSoundEffects(new SfxRequest(
                "A single short, soft cartoon bubble pop.", 0.6, 0.5, null, null));
        assertEquals(64, res.audioBytes().length);
        assertTrue(urls.getFirst().contains("/v1/sound-generation"));
    }

    @Test
    void retriesOnHttp429HonoringRetryAfterHeader() {
        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        ElevenLabsClient client = new ElevenLabsClient(
                props(SECRET_KEY, 2),
                mapper,
                (method, uri, headers, body, timeout) -> {
                    if (calls.incrementAndGet() == 1) {
                        return new Response(429,
                                Map.of("retry-after", List.of("2")),
                                "{\"detail\":\"rate limited\"}".getBytes(StandardCharsets.UTF_8));
                    }
                    return new Response(200, Map.of("request-id", List.of("req-retry-ok")), mockAudioBytes());
                },
                sleeps::add
        );

        AudioResult result = client.textToSpeech(new TtsRequest(
                "Three!", "en-US", "voice-en", "eleven_multilingual_v2", null, VoiceSettings.defaults()));
        assertEquals(2, calls.get());
        assertEquals(List.of(2_000L), sleeps);
        assertEquals("req-retry-ok", result.requestId());
    }

    @Test
    void stopsRetryingAfterMaxRetriesOnServerError() {
        AtomicInteger calls = new AtomicInteger();
        ElevenLabsClient client = new ElevenLabsClient(
                props(SECRET_KEY, 2),
                mapper,
                (method, uri, headers, body, timeout) -> {
                    calls.incrementAndGet();
                    return new Response(503, Map.of(), "unavailable".getBytes(StandardCharsets.UTF_8));
                },
                ms -> {}
        );

        ElevenLabsException ex = assertThrows(ElevenLabsException.class, () ->
                client.textToSpeech(new TtsRequest("One!", "en-US", "voice-en", null, null, null)));
        assertEquals(503, ex.statusCode());
        assertTrue(ex.retryable());
        assertEquals(3, calls.get()); // 1 initial + 2 retries
    }

    @Test
    void doesNotRetryOnUnauthorizedAndNeverExposesApiKey() {
        AtomicInteger calls = new AtomicInteger();
        ElevenLabsProperties properties = props(SECRET_KEY, 3);
        assertFalse(properties.toString().contains(SECRET_KEY));

        ElevenLabsClient client = new ElevenLabsClient(
                properties,
                mapper,
                (method, uri, headers, body, timeout) -> {
                    calls.incrementAndGet();
                    return new Response(401, Map.of(), ("invalid key " + SECRET_KEY).getBytes(StandardCharsets.UTF_8));
                },
                ms -> {}
        );

        ElevenLabsException ex = assertThrows(ElevenLabsException.class, () ->
                client.textToSpeech(new TtsRequest("Two!", "en-US", "voice-en", null, null, null)));
        assertEquals(401, ex.statusCode());
        assertFalse(ex.retryable());
        assertEquals(1, calls.get());
        assertFalse(ex.getMessage().contains(SECRET_KEY), "API key must never leak in error message");
    }

    @Test
    void failsFastWhenApiKeyMissing() {
        ElevenLabsClient client = new ElevenLabsClient(props("", 1), mapper);
        assertFalse(client.isConfigured());
        ElevenLabsException ex = assertThrows(ElevenLabsException.class, () ->
                client.textToSpeech(new TtsRequest("Hello", "en-US", "voice-en", null, null, null)));
        assertEquals(401, ex.statusCode());
        assertEquals("It's a turtle!", NarrationTextUtil.stripAudioTags("[excited] It's a turtle!"));
    }
}
